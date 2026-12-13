/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.interaction;

import static org.junit.Assert.*;

import android.content.Context;
import android.os.Looper;
import android.preference.PreferenceActivity;
import android.view.View;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.blockauthor.BlockAuthorPatch;
import app.morphe.extension.tiktok.settings.Settings;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/**
 * #619: the likes and follows sent over the last 24 hours, the reader's own daily limits, and
 * the wait between one like or follow and the next.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LikeFollowCountTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String HOST = "https://api16-normal-c-useast2a.tiktokv.com";
    private static final String LIKE_PATH = "/aweme/v1/commit/item/digg/";
    private static final String FOLLOW_PATH = "/aweme/v1/commit/follow/user/";
    private static final long NOW = 1_780_000_000_000L;

    /** Shaped like TikTok's Request: getPath() leaves the query out, getUrl() keeps it. */
    public static final class UrlRequest {
        private final String url;
        UrlRequest(String url) { this.url = url; }
        public String getPath() { return java.net.URI.create(url).getPath(); }
        public String getUrl() { return url; }
    }

    /** Named like TikTok's in-memory form body, which a follow's type travels in. */
    public static final class FormUrlEncodedTypedOutput {
        private final String body;
        FormUrlEncodedTypedOutput(String body) { this.body = body; }
        public void writeTo(OutputStream out) throws IOException {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static final class FormRequest {
        private final String path;
        private final Object body;
        FormRequest(String path, String form) { this.path = path; this.body = new FormUrlEncodedTypedOutput(form); }
        public String getPath() { return path; }
        public String getUrl() { return HOST + path; }
        public Object getBody() { return body; }
    }

    public static final class TestActivity extends PreferenceActivity {}

    public static final class Params {
        public final Clip aweme;
        Params(Clip clip) { aweme = clip; }
    }

    public static final class Clip {
        public final String aid;
        private final boolean liked;
        Clip(String id, boolean liked) { aid = id; this.liked = liked; }
        public boolean isLike() { return liked; }
    }

    @Before public void setUp() {
        LikeFollowCount.forgetForTests();
        LikeFollowCount.nowForTests = NOW;
        LikeFollowCount.uptimeForTests = 50_000L;
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        LikeFollowCount.forgetForTests();
        LikeFollowCount.nowForTests = null;
        LikeFollowCount.uptimeForTests = null;
        Settings.COUNT_LIKES_FOLLOWS.resetToDefault();
        Settings.DAILY_LIKE_LIMIT.resetToDefault();
        Settings.DAILY_FOLLOW_LIMIT.resetToDefault();
        Settings.LIKE_FOLLOW_WAIT.resetToDefault();
        Settings.CONFIRM_LIKE.resetToDefault();
        GestureActions.forgetDoubleTaps();
        Utils.setContext(RuntimeEnvironment.getApplication());
    }

    private static void like(String type) {
        UrlRequest request = new UrlRequest(HOST + LIKE_PATH + "?aweme_id=7400000000000000001&type=" + type);
        LikeFollowCount.onRequest(request, request.getPath());
    }

    private static void follow(String type) {
        FormRequest request = new FormRequest(FOLLOW_PATH, "user_id=7000000000000000001&type=" + type);
        LikeFollowCount.onRequest(request, request.getPath());
    }

    private static String latestToast() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return ShadowToast.getTextOfLatestToast();
    }

    private static int toasts() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return ShadowToast.shownToastCount();
    }

    @Test public void aLikeAndAFollowAreToldApartByTikToksOwnPaths() {
        assertEquals("like", LikeFollowCount.kindOf(LIKE_PATH));
        assertEquals("follow", LikeFollowCount.kindOf(FOLLOW_PATH));
        assertEquals("follow", LikeFollowCount.kindOf("/aweme/v1/f2f/follow/"));
        assertNull("a comment's heart isn't a video like", LikeFollowCount.kindOf("/aweme/v1/comment/digg/"));
        assertNull(LikeFollowCount.kindOf("/aweme/v1/user/profile/other/"));
        assertNull(LikeFollowCount.kindOf(null));
    }

    @Test public void aSentLikeOrFollowCountsAndAnUnlikeOrUnfollowDoesNot() throws Exception {
        Settings.COUNT_LIKES_FOLLOWS.save(true);

        like("1");
        assertEquals("Likes today: 1, follows: 0", latestToast());
        like("0");
        follow("1");
        assertEquals("Likes today: 1, follows: 1", latestToast());
        follow("0");
        assertEquals("the unlike and the unfollow showed nothing", 2, toasts());

        // A face to face follow has no type: that path only ever follows.
        LikeFollowCount.onRequest(new UrlRequest(HOST + "/aweme/v1/f2f/follow/"), "/aweme/v1/f2f/follow/");
        assertEquals("Likes today: 1, follows: 2", latestToast());

        String line = LikeFollowCount.reportLine();
        assertEquals("likes and follows sent in the last 24 hours: 1 likes, 2 follows", line);
        assertTrue("the report carries the counts", answersLines().contains(line));
    }

    @Test public void theCountCoversTheLastDayAndOutlivesARestart() {
        Settings.COUNT_LIKES_FOLLOWS.save(true);
        like("1");
        LikeFollowCount.nowForTests = NOW + LikeFollowCount.DAY_MS - 1;
        like("1");
        assertEquals("Likes today: 2, follows: 0", latestToast());

        // A restart reads the same file back.
        LikeFollowCount.forgetForTests();
        assertEquals("likes and follows sent in the last 24 hours: 2 likes, 0 follows", LikeFollowCount.reportLine());

        // A day after the first like, it's out of the count.
        LikeFollowCount.nowForTests = NOW + LikeFollowCount.DAY_MS;
        assertEquals("likes and follows sent in the last 24 hours: 1 likes, 0 follows", LikeFollowCount.reportLine());

        // A clock set back drops what now reads as the future rather than counting it forever.
        LikeFollowCount.nowForTests = NOW - 60_000L;
        assertEquals("likes and follows sent in the last 24 hours: 0 likes, 0 follows", LikeFollowCount.reportLine());
    }

    @Test public void pruningKeepsTheLastDayOldestFirstAndNoMoreThanTheCap() {
        List<Long> times = new ArrayList<>(Arrays.asList(
                NOW - LikeFollowCount.DAY_MS, NOW - LikeFollowCount.DAY_MS + 1, NOW, NOW + 1));
        LikeFollowCount.prune(times, NOW);
        assertEquals(Arrays.asList(NOW - LikeFollowCount.DAY_MS + 1, NOW), times);

        List<Long> many = new ArrayList<>();
        for (int index = 0; index < LikeFollowCount.KEEP_AT_MOST + 3; index++) many.add(NOW - 10_000L + index);
        LikeFollowCount.prune(many, NOW);
        assertEquals(LikeFollowCount.KEEP_AT_MOST, many.size());
        assertEquals("the oldest went first", Long.valueOf(NOW - 10_000L + 3), many.get(0));

        assertEquals("a damaged entry is one fewer count", Arrays.asList(1L, 3L), LikeFollowCount.parse("3,x,1"));
        assertTrue(LikeFollowCount.parse(null).isEmpty());
    }

    @Test public void theNoteNamesTheLimitAndHowCloseItIs() {
        assertEquals("Likes today: 5, follows: 2", LikeFollowCount.countMessage("like", 5, 2, 0));
        assertEquals("449 of 500 likes today", LikeFollowCount.countMessage("like", 449, 0, 500));
        assertEquals("450 of 500 likes today. Close to your limit.", LikeFollowCount.countMessage("like", 450, 0, 500));
        assertEquals("499 of 500 likes today. Close to your limit.", LikeFollowCount.countMessage("like", 499, 0, 500));
        assertEquals("500 of 500 likes today. Limit reached.", LikeFollowCount.countMessage("like", 500, 0, 500));
        assertEquals("612 of 500 likes today. Limit reached.", LikeFollowCount.countMessage("like", 612, 0, 500));
        assertEquals("89 of 100 follows today", LikeFollowCount.countMessage("follow", 400, 89, 100));
        assertEquals("90 of 100 follows today. Close to your limit.", LikeFollowCount.countMessage("follow", 400, 90, 100));
        assertEquals("100 of 100 follows today. Limit reached.", LikeFollowCount.countMessage("follow", 0, 100, 100));
    }

    @Test public void aLimitShowsInTheNoteAndTheLikeStillGoesOut() {
        Settings.COUNT_LIKES_FOLLOWS.save(true);
        Settings.DAILY_LIKE_LIMIT.save("100");
        for (int index = 0; index < 89; index++) like("1");
        assertEquals("89 of 100 likes today", latestToast());
        like("1");
        assertEquals("90 of 100 likes today. Close to your limit.", latestToast());
        for (int index = 0; index < 10; index++) like("1");
        assertEquals("100 of 100 likes today. Limit reached.", latestToast());
        like("1");
        assertEquals("counted past the limit: it's a reminder, not a block",
                "101 of 100 likes today. Limit reached.", latestToast());

        // The follow limit is its own; no follow limit, the note names both counts.
        follow("1");
        assertEquals("Likes today: 101, follows: 1", latestToast());
    }

    @Test public void nothingIsKeptWithTheSwitchOffOrHushfeedPaused() {
        like("1");
        follow("1");
        assertEquals(0, toasts());
        assertNull(LikeFollowCount.reportLine());
        assertFalse("nothing was written", RuntimeEnvironment.getApplication()
                .getSharedPreferences(LikeFollowCount.PREFS_NAME, Context.MODE_PRIVATE).contains("likes"));

        Settings.COUNT_LIKES_FOLLOWS.save(true);
        PausedProcess.set(true);
        like("1");
        assertEquals(0, toasts());
        assertNull(LikeFollowCount.reportLine());
        PausedProcess.set(false);
        assertEquals("likes and follows sent in the last 24 hours: 0 likes, 0 follows", LikeFollowCount.reportLine());
    }

    @Test public void theWaitHoldsATapThatComesTooSoon() {
        assertFalse("off, nothing is held", LikeFollowCount.tooSoon());
        Settings.LIKE_FOLLOW_WAIT.save("3");
        assertFalse("nothing went out yet", LikeFollowCount.tooSoon());

        LikeFollowCount.noteTap();
        LikeFollowCount.uptimeForTests = 52_999L;
        assertTrue(LikeFollowCount.tooSoon());
        assertEquals("Wait a moment before your next like or follow", latestToast());
        assertTrue("a held tap doesn't move the wait on", LikeFollowCount.tooSoon());
        LikeFollowCount.uptimeForTests = 53_000L;
        assertFalse(LikeFollowCount.tooSoon());

        // A like sent from elsewhere (a profile, a story) starts the wait too, count off or on.
        like("1");
        LikeFollowCount.uptimeForTests = 54_000L;
        assertTrue(LikeFollowCount.tooSoon());
        // An unlike doesn't.
        LikeFollowCount.uptimeForTests = 60_000L;
        like("0");
        assertFalse(LikeFollowCount.tooSoon());

        LikeFollowCount.noteTap();
        PausedProcess.set(true);
        assertFalse("a paused Metra holds nothing", LikeFollowCount.tooSoon());
        PausedProcess.set(false);
        Settings.LIKE_FOLLOW_WAIT.save("0");
        assertFalse(LikeFollowCount.tooSoon());
    }

    @Test public void theFeedHeartWaitsOutTheGapWithoutArmingOrFlipping() throws Exception {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            Utils.setContext(controller.get());
            Settings.LIKE_FOLLOW_WAIT.save("3");
            View heart = new View(controller.get());
            play(new Clip("one", false));

            assertTrue(TapConfirmation.like(heart));
            LikeFollowCount.uptimeForTests = 51_000L;
            assertFalse("a like a second later is held", TapConfirmation.like(heart));
            assertNull("nothing armed", heart.getForeground());
            assertEquals("Wait a moment before your next like or follow", latestToast());
            assertFalse("a follow is held the same way", TapConfirmation.follow(heart));

            play(new Clip("one", true));
            assertTrue("an unlike is never held", TapConfirmation.like(heart));

            play(new Clip("two", false));
            LikeFollowCount.uptimeForTests = 53_000L;
            assertTrue(TapConfirmation.like(heart));

            // With Confirm before liking on, the first tap arms and the second goes through,
            // and only the one that went through starts the wait again.
            Settings.CONFIRM_LIKE.save(true);
            play(new Clip("three", false));
            LikeFollowCount.uptimeForTests = 60_000L;
            assertFalse(TapConfirmation.like(heart));
            assertNotNull(heart.getForeground());
            LikeFollowCount.uptimeForTests = 60_500L;
            assertTrue(TapConfirmation.like(heart));
            play(new Clip("four", false));
            LikeFollowCount.uptimeForTests = 61_000L;
            assertFalse(TapConfirmation.like(heart));
            assertNull("a held tap leaves no ring", heart.getForeground());
        }
    }

    @Test public void tikToksOwnDoubleTapLikeWaitsOutTheGap() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            Utils.setContext(controller.get());
            play(new Clip("one", false));
            assertFalse("off, TikTok's double tap likes as always", GestureActions.onDoubleTap());

            Settings.LIKE_FOLLOW_WAIT.save("2");
            assertFalse("the first like goes to TikTok", GestureActions.onDoubleTap());
            LikeFollowCount.uptimeForTests = 51_000L;
            assertTrue("a second one a second later is taken and dropped", GestureActions.onDoubleTap());
            assertEquals("Wait a moment before your next like or follow", latestToast());

            play(new Clip("one", true));
            assertFalse("a liked video isn't held", GestureActions.onDoubleTap());
            play(new Clip("two", false));
            LikeFollowCount.uptimeForTests = 52_000L;
            assertFalse(GestureActions.onDoubleTap());
        }
    }

    private static void play(Clip clip) {
        BlockAuthorPatch.setCurrentVideoParams(new Params(clip));
        BlockAuthorPatch.setPlayingAweme(clip.aid);
    }

    @SuppressWarnings("unchecked")
    private static List<String> answersLines() throws Exception {
        Class<?> answers = Class.forName("app.morphe.extension.tiktok.follow.TikTokAnswers");
        java.lang.reflect.Field instance = answers.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        java.lang.reflect.Method lines = answers.getMethod("lines");
        lines.setAccessible(true);
        return (List<String>) lines.invoke(instance.get(null));
    }
}
