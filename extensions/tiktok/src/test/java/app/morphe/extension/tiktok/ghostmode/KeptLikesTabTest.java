/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.ghostmode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.FeedItemList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Kept likes on your own Liked tab (#615): the first page of the signed-in account's own Liked
 * list gets the kept videos at the top, newest like first, ahead of what TikTok sent. A video
 * TikTok's list already has stays where it is, and every other list, a later page, a list for
 * another account, a read that failed and a switch that's off leave the list as TikTok sent it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class KeptLikesTabTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private static final long NOW = 1_800_000_000_000L;
    private static final String ME = "111";
    private static final String ME_SEC = "MS4wLjABAAAAme";
    private static final String FIRST = "7570000000000000001";
    private static final String SECOND = "7570000000000000002";
    private static final String TIKTOKS = "7570000000000000101";
    private static final String TIKTOKS_TOO = "7570000000000000102";
    private final List<String> read = Collections.synchronizedList(new ArrayList<>());
    private boolean installed;

    @Before public void setUp() {
        installed = SettingsStatus.ghostModeEnabled;
        SettingsStatus.ghostModeEnabled = true;
        Settings.GHOST_MODE.save(true);
        Settings.GHOST_LOCAL_LIKES.save(true);
        SignedInUser.idForTests = ME;
        SignedInUser.secIdForTests = ME_SEC;
        LocalLikes.clearForTests();
        LocalLikes.nowForTests = NOW;
        KeptLikesTab.resetForTests();
        // The request runs off the main thread on the phone; Robolectric's test thread is the main one.
        KeptLikesTab.mainThreadForTests = false;
        KeptLikesTab.fetcherForTests = id -> {
            read.add(id);
            return new LocalLikesTest.Video(id);
        };
        HookStatus.clear();
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        SettingsStatus.ghostModeEnabled = installed;
        Settings.GHOST_MODE.save(false);
        Settings.GHOST_LOCAL_LIKES.save(false);
        LocalLikes.clearForTests();
        LocalLikes.nowForTests = null;
        KeptLikesTab.resetForTests();
        SignedInUser.idForTests = null;
        SignedInUser.secIdForTests = null;
        HookStatus.clear();
    }

    @Test public void keptLikesGoFirstOnYourOwnLikedTabNewestFirst() {
        LocalLikesTest.Video likedHere = new LocalLikesTest.Video(FIRST);
        LocalLikes.setUserDigg(likedHere, 1);
        keep(FIRST);
        LocalLikes.nowForTests = NOW + 60_000;
        keep(SECOND);

        FeedItemList feed = firstPage(ME, ME_SEC, 1, TIKTOKS, TIKTOKS_TOO);

        assertEquals(Arrays.asList(SECOND, FIRST, TIKTOKS, TIKTOKS_TOO), ids(feed));
        assertSame("the video liked here is TikTok's own model, no read", likedHere, feed.items.get(1));
        assertEquals("only the video this process never had is read", Collections.singletonList(SECOND), read);
        assertEquals("a reload reads nothing again", Arrays.asList(SECOND, FIRST, TIKTOKS),
                ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));
        assertEquals(1, read.size());
    }

    @Test public void aVideoTikToksListAlreadyHasStaysWhereTikTokPutIt() {
        keep(FIRST);
        LocalLikes.nowForTests = NOW + 60_000;
        keep(SECOND);

        FeedItemList feed = firstPage(ME, ME_SEC, 1, TIKTOKS, FIRST);

        assertEquals(Arrays.asList(SECOND, TIKTOKS, FIRST), ids(feed));
        assertEquals("the one TikTok sent isn't read", Collections.singletonList(SECOND), read);
    }

    @Test public void otherAccountsListsAndListsNobodyAskedForAreLeftAlone() {
        keep(FIRST);

        assertUntouched(firstPage("222", "MS4wLjABAAAAother", 0, TIKTOKS));
        assertUntouched(firstPage("222", "", 1, TIKTOKS));
        assertUntouched(firstPage("", "MS4wLjABAAAAother", 1, TIKTOKS));
        assertUntouched(firstPage("", "", 0, TIKTOKS));

        FeedItemList unasked = list(TIKTOKS);
        List<?> sent = unasked.items;
        KeptLikesTab.likedList(unasked);
        assertSame("a list with no request on this thread is TikTok's", sent, unasked.items);
        assertTrue(read.isEmpty());

        assertEquals("your own secure id alone is enough", Arrays.asList(FIRST, TIKTOKS),
                ids(firstPage("", ME_SEC, 0, TIKTOKS)));
        KeptLikesTab.resetForTests();
        KeptLikesTab.mainThreadForTests = false;
        KeptLikesTab.fetcherForTests = id -> new LocalLikesTest.Video(id);
        assertEquals("and with no ids TikTok's word that it's your page", Arrays.asList(FIRST, TIKTOKS),
                ids(firstPage("", "", 1, TIKTOKS)));
    }

    @Test public void anotherAccountSignedInDoesntGetTheKeptLikes() {
        keep(FIRST);
        SignedInUser.idForTests = "222";
        SignedInUser.secIdForTests = "MS4wLjABAAAAother";

        assertUntouched(firstPage("222", "MS4wLjABAAAAother", 1, TIKTOKS));
    }

    @Test public void aFailedReadLeavesTheListAsTikTokSentItAndTriesAgainNextLoad() {
        keep(FIRST);
        KeptLikesTab.fetcherForTests = id -> {
            throw new java.io.IOException("offline");
        };

        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));

        KeptLikesTab.fetcherForTests = id -> new LocalLikesTest.Video(id);
        assertEquals(Arrays.asList(FIRST, TIKTOKS), ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));
    }

    @Test public void aVideoTikTokHasNoPostForIsLeftOutAndNotAskedAgain() {
        keep(FIRST);
        KeptLikesTab.fetcherForTests = id -> {
            read.add(id);
            return null;
        };

        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));
        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));
        assertEquals(Collections.singletonList(FIRST), read);
    }

    @Test public void aSlowReadTurnsUpOnTheNextLoad() throws Exception {
        keep(FIRST);
        CountDownLatch answer = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        KeptLikesTab.fetcherForTests = id -> {
            answer.await(5, TimeUnit.SECONDS);
            done.countDown();
            return new LocalLikesTest.Video(id);
        };
        KeptLikesTab.waitMs = 50;

        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));

        answer.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        KeptLikesTab.waitMs = 4_000;
        assertEquals(Arrays.asList(FIRST, TIKTOKS), ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));
    }

    @Test public void laterPagesComeBackAsTikTokSentThemWithoutRepeatingTheTop() {
        keep(FIRST);
        assertEquals(Arrays.asList(FIRST, TIKTOKS), ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));

        KeptLikesTab.likedListAsked(ME, ME_SEC, 0, 1_700_000_000_000L, 30, 0, 0, 1);
        FeedItemList later = list(TIKTOKS_TOO, FIRST, SECOND);
        KeptLikesTab.likedList(later);
        assertEquals("a later page doesn't show the top again", Arrays.asList(TIKTOKS_TOO, SECOND), ids(later));

        KeptLikesTab.likedListAsked(ME, ME_SEC, 0, 1_700_000_000_000L, 30, 0, 0, 1);
        FeedItemList plain = list(TIKTOKS_TOO, SECOND);
        List<?> sent = plain.items;
        KeptLikesTab.likedList(plain);
        assertSame(sent, plain.items);
        assertEquals(1, read.size());
    }

    @Test public void withTheSwitchOffGhostModeOffOrHushfeedPausedTheListIsTikToks() {
        keep(FIRST);

        Settings.GHOST_LOCAL_LIKES.save(false);
        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));
        Settings.GHOST_LOCAL_LIKES.save(true);

        Settings.GHOST_MODE.save(false);
        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));
        Settings.GHOST_MODE.save(true);

        PausedProcess.set(true);
        assertUntouched(firstPage(ME, ME_SEC, 1, TIKTOKS));
        assertTrue(read.isEmpty());
    }

    @Test public void anUnlikedVideoLeavesTheTab() {
        keep(FIRST);
        assertEquals(Arrays.asList(FIRST, TIKTOKS), ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));

        LocalLikes.setUserDigg(new LocalLikesTest.Video(FIRST), 0);

        assertEquals(Collections.singletonList(TIKTOKS), ids(firstPage(ME, ME_SEC, 1, TIKTOKS)));
    }

    /** A like kept on the phone, the way TikTok's like request is answered. */
    private static void keep(String aid) {
        LocalLikes.answer(new LocalLikesTest.Interceptor(new LocalLikesTest.Request(
                "https://api16-normal-useast5.tiktokv.us" + LocalLikes.LIKE_PATH + "?aweme_id=" + aid + "&type=1",
                null)), "chain");
    }

    /** The Liked list request's first page for a user, run through both hooks. */
    private static FeedItemList firstPage(String userId, String secUserId, int myProfile, String... aids) {
        KeptLikesTab.likedListAsked(userId, secUserId, 0, 0L, 30, 0, 0, myProfile);
        FeedItemList feed = list(aids);
        KeptLikesTab.likedList(feed);
        return feed;
    }

    private static FeedItemList list(String... aids) {
        FeedItemList feed = new FeedItemList();
        List<Aweme> items = new ArrayList<>();
        for (String aid : aids) items.add(new LocalLikesTest.Video(aid));
        feed.items = items;
        return feed;
    }

    private static List<String> ids(FeedItemList feed) {
        List<String> ids = new ArrayList<>();
        for (Object item : feed.items) ids.add(((Aweme) item).getAid());
        return ids;
    }

    private void assertUntouched(FeedItemList feed) {
        assertEquals(Collections.singletonList(TIKTOKS), ids(feed));
    }
}
