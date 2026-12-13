package app.morphe.extension.tiktok.playback;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.util.Rational;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.live.LiveWindowMenuActivity;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.wellbeing.SessionPlaybackHold;

import com.ss.android.ugc.aweme.common.widget.VerticalViewPager;
import com.ss.android.ugc.aweme.feed.model.Aweme;

import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PictureInPictureTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<Activity> owner;
    private View decor;
    private FrameLayout cell;
    private TextureView video;
    private TextView caption;
    private TextView tabs;
    private View alreadyGone;
    private TextureView thumbnail;

    @Before public void setUp() {
        SettingsStatus.pictureInPictureEnabled = true;
        owner = Robolectric.buildActivity(Activity.class).setup().visible();
        Activity activity = owner.get();
        FrameLayout content = new FrameLayout(activity);
        cell = new FrameLayout(activity);
        video = new TextureView(activity);
        caption = new TextView(activity);
        cell.addView(video, new FrameLayout.LayoutParams(400, 700));
        cell.addView(caption, new FrameLayout.LayoutParams(400, 100));
        content.addView(cell, new FrameLayout.LayoutParams(400, 700));
        tabs = new TextView(activity);
        content.addView(tabs, new FrameLayout.LayoutParams(400, 100));
        alreadyGone = new View(activity);
        alreadyGone.setVisibility(View.GONE);
        content.addView(alreadyGone, new FrameLayout.LayoutParams(400, 100));
        // A small surface, like a LIVE preview's or an ad's, that isn't the video on screen.
        thumbnail = new TextureView(activity);
        content.addView(thumbnail, new FrameLayout.LayoutParams(60, 60));
        activity.setContentView(content);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 800);
    }

    @After public void tearDown() {
        PictureInPicture.liveWindowGone(owner.get());
        PictureInPicture.bringBack();
        // A LIVE window check a test left posted is dropped with its looper, and would otherwise
        // keep every later test's checks from being posted.
        ReflectionHelpers.setStaticField(PictureInPicture.class, "surfaceCheckDue", false);
        ReflectionHelpers.setStaticField(PictureInPicture.class, "settleDue", false);
        setPaused(false);
        SettingsStatus.pictureInPictureEnabled = false;
        Settings.PICTURE_IN_PICTURE.save(Settings.PICTURE_IN_PICTURE.defaultValue);
        Settings.PICTURE_IN_PICTURE_MENU.save(Settings.PICTURE_IN_PICTURE_MENU.defaultValue);
        owner.pause().stop().destroy();
    }

    @Test public void onlyTheWindowsOwnButtonCanPauseOrPlay() {
        Activity activity = owner.get();
        Intent sent = sentBy(PictureInPicture.actions(activity, true, false, false, false, 1).get(0));
        assertTrue(PictureInPicture.fromTheButton(sent));
        for (RemoteAction arrow : PictureInPicture.actions(activity, true, true, true, true, 3)) {
            assertTrue("every button carries the token", PictureInPicture.fromTheButton(sentBy(arrow)));
        }

        // Another app sending the action, before Android 13 let a receiver refuse it.
        Intent bare = new Intent(PictureInPicture.ACTION_TOGGLE)
                .setPackage(activity.getPackageName());
        assertFalse(PictureInPicture.fromTheButton(bare));
        assertFalse(PictureInPicture.fromTheButton(
                new Intent(bare).putExtra(PictureInPicture.EXTRA_TOKEN, "guess")));
        assertFalse(PictureInPicture.fromTheButton(null));
    }

    /** #413: TikTok's LIVE window switch goes on with this one, and back off only if Hushfeed turned it on. */
    @Test public void tiktoksLiveWindowSwitchFollowsThisOne() {
        SharedPreferences state = Utils.getContext()
                .getSharedPreferences(PictureInPicture.STATE, Context.MODE_PRIVATE);
        state.edit().clear().commit();

        Settings.PICTURE_IN_PICTURE.save(false);
        assertNull("never turned on here, so TikTok's own choice stands", PictureInPicture.liveWindowSwitch());

        Settings.PICTURE_IN_PICTURE.save(true);
        assertEquals(Boolean.TRUE, PictureInPicture.liveWindowSwitch());
        assertTrue(state.getBoolean(PictureInPicture.LIVE_WINDOW_OURS, false));

        Settings.PICTURE_IN_PICTURE.save(false);
        assertEquals(Boolean.FALSE, PictureInPicture.liveWindowSwitch());
        assertFalse(state.getBoolean(PictureInPicture.LIVE_WINDOW_OURS, true));
        assertNull("turned back off once, then left to TikTok", PictureInPicture.liveWindowSwitch());

        // Left out of the patch: the room page never asks, and the answer leaves TikTok's switch alone.
        SettingsStatus.pictureInPictureEnabled = false;
        Settings.PICTURE_IN_PICTURE.save(true);
        assertNull(PictureInPicture.liveWindowSwitch());
    }

    /** #413: with this switch on, TikTok's LIVE window stops refusing screens it files as tablets. */
    @Test public void theLiveWindowOpensOnScreensTikTokCallsLarge() {
        Settings.PICTURE_IN_PICTURE.save(false);
        assertTrue("off, TikTok's answer stands", PictureInPicture.liveWindowLargeScreen(1));
        assertFalse(PictureInPicture.liveWindowLargeScreen(0));

        Settings.PICTURE_IN_PICTURE.save(true);
        assertFalse(PictureInPicture.liveWindowLargeScreen(1));
        assertFalse(PictureInPicture.liveWindowLargeScreen(0));

        SettingsStatus.pictureInPictureEnabled = false;
        assertTrue("left out of the patch, TikTok's answer stands", PictureInPicture.liveWindowLargeScreen(1));
    }

    /**
     * #413: in the window the feed's activity is paused, and TikTok's page select starts the next
     * video only for a resumed one, so the window's arrows answered "not paused" to it.
     */
    @Test public void thePageSelectPlaysOnOnlyWhileTheWindowIsUp() {
        assertTrue(PictureInPicture.pageSelectPaused(true, false));
        assertFalse(PictureInPicture.pageSelectPaused(true, true));
        assertFalse(PictureInPicture.pageSelectPaused(false, false));
        assertFalse(PictureInPicture.pageSelectPaused(false, true));

        Activity activity = owner.get();
        assertEquals("no window, TikTok's answer stands", 1, PictureInPicture.pageSelectPaused(1));
        assertEquals(0, PictureInPicture.pageSelectPaused(0));
        try {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
            assertEquals("opened, but not in the window yet", 1, PictureInPicture.pageSelectPaused(1));
            activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            assertEquals(0, PictureInPicture.pageSelectPaused(1));
            assertEquals(0, PictureInPicture.pageSelectPaused(0));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
        }
        assertEquals(1, PictureInPicture.pageSelectPaused(1));
    }

    /**
     * #413: the step also skips the start for a feed panel that says it's off screen, which it says
     * as soon as the activity pauses, so the window counts it as on screen.
     */
    @Test public void thePageSelectSeesTheFeedOnlyWhileTheWindowIsUp() {
        assertTrue(PictureInPicture.pageSelectVisible(true, false));
        assertTrue(PictureInPicture.pageSelectVisible(true, true));
        assertFalse(PictureInPicture.pageSelectVisible(false, false));
        assertTrue(PictureInPicture.pageSelectVisible(false, true));

        Activity activity = owner.get();
        assertEquals("no window, TikTok's answer stands", 0, PictureInPicture.pageSelectVisible(0));
        assertEquals(1, PictureInPicture.pageSelectVisible(1));
        try {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
            assertEquals("opened, but not in the window yet", 0, PictureInPicture.pageSelectVisible(0));
            activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            assertEquals(1, PictureInPicture.pageSelectVisible(0));
            assertEquals(1, PictureInPicture.pageSelectVisible(1));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
        }
        assertEquals(0, PictureInPicture.pageSelectVisible(0));
    }

    /**
     * #413: the player's own can-play check refuses a player whose activity isn't in front, and the
     * window pauses the activity, so the window counts it as in front.
     */
    @Test public void thePlayerCountsAsInFrontOnlyWhileTheWindowIsUp() {
        assertTrue(PictureInPicture.playerForeground(true, false));
        assertTrue(PictureInPicture.playerForeground(true, true));
        assertFalse(PictureInPicture.playerForeground(false, false));
        assertTrue(PictureInPicture.playerForeground(false, true));

        Activity activity = owner.get();
        assertEquals("no window, TikTok's answer stands", 0, PictureInPicture.playerForeground(0));
        assertEquals(1, PictureInPicture.playerForeground(1));
        try {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
            assertEquals("opened, but not in the window yet", 0, PictureInPicture.playerForeground(0));
            activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            assertEquals(1, PictureInPicture.playerForeground(0));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
        }
        assertEquals(0, PictureInPicture.playerForeground(0));
    }

    /** #413: previous, play or pause, then next, when the video is in a pager and the window has room. */
    @Test public void theArrowsSitEitherSideOfPlayAndPause() {
        Activity activity = owner.get();
        List<RemoteAction> buttons = PictureInPicture.actions(activity, true, true, false, true, 3);
        assertEquals(3, buttons.size());
        assertEquals(PictureInPicture.ACTION_PREVIOUS, sentBy(buttons.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(buttons.get(1)).getAction());
        assertEquals(PictureInPicture.ACTION_NEXT, sentBy(buttons.get(2)).getAction());
        assertEquals("Previous video", buttons.get(0).getTitle().toString());
        assertEquals("Pause", buttons.get(1).getTitle().toString());
        assertEquals("Next video", buttons.get(2).getTitle().toString());
        assertFalse("nothing before the first video, so the arrow is dimmed", buttons.get(0).isEnabled());
        assertTrue(buttons.get(1).isEnabled());
        assertTrue(buttons.get(2).isEnabled());
        assertEquals("Play", PictureInPicture.actions(activity, false, true, true, true, 3)
                .get(1).getTitle().toString());

        // Each button needs its own PendingIntent, or Android hands every one the last intent.
        assertNotSame(buttons.get(0).getActionIntent(), buttons.get(2).getActionIntent());
    }

    @Test public void withoutAPagerOnlyPlayAndPauseShow() {
        Activity activity = owner.get();
        List<RemoteAction> alone = PictureInPicture.actions(activity, true, false, true, true, 3);
        assertEquals(1, alone.size());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(alone.get(0)).getAction());
        List<RemoteAction> one = PictureInPicture.actions(activity, true, true, true, true, 1);
        assertEquals(1, one.size());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(one.get(0)).getAction());
    }

    /**
     * #413: a tall video's window opens about 108dp wide, and Android cut the next arrow off the
     * end of three. A window that holds two shows play or pause and next, and three come back
     * once the window is wide enough.
     */
    @Test public void aNarrowWindowKeepsPlayAndNext() {
        Activity activity = owner.get();
        List<RemoteAction> narrow = PictureInPicture.actions(activity, true, true, true, false, 2);
        assertEquals(2, narrow.size());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(narrow.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_NEXT, sentBy(narrow.get(1)).getAction());
        assertFalse("nothing after the last video, so next is dimmed", narrow.get(1).isEnabled());

        assertEquals("the emulator's 110dp window", 2, PictureInPicture.room(3, 110f));
        assertEquals(2, PictureInPicture.room(3, 137f));
        assertEquals("a wide video's 197dp window", 3, PictureInPicture.room(3, 197f));
        assertEquals("a window not up yet", 3, PictureInPicture.room(3, 0f));
        assertEquals("never more than Android allows", 1, PictureInPicture.room(1, 110f));
    }

    /**
     * #413: with its switch on, the Hushfeed menu button takes Previous's place in a window of
     * three, and the menu carries Previous. Where Android allows a fourth button it comes after
     * Next instead, and Previous keeps its own.
     */
    @Test public void theMenuButtonTakesPrevioussPlaceInAWindowOfThree() {
        Activity activity = owner.get();
        assertFalse("off by default", Settings.PICTURE_IN_PICTURE_MENU.get());
        assertFalse(PictureInPicture.previousInMenu(true, 3));
        Settings.PICTURE_IN_PICTURE_MENU.save(true);

        List<RemoteAction> three = PictureInPicture.actions(activity, true, true, true, true, 3);
        assertEquals(3, three.size());
        assertEquals(PictureInPicture.ACTION_MENU, sentBy(three.get(0)).getAction());
        assertEquals("Metra menu", three.get(0).getTitle().toString());
        assertTrue("the menu button carries the token", PictureInPicture.fromTheButton(sentBy(three.get(0))));
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(three.get(1)).getAction());
        assertEquals(PictureInPicture.ACTION_NEXT, sentBy(three.get(2)).getAction());
        assertTrue("the menu carries Previous", PictureInPicture.previousInMenu(true, 3));

        List<RemoteAction> four = PictureInPicture.actions(activity, true, true, true, true, 4);
        assertEquals(4, four.size());
        assertEquals(PictureInPicture.ACTION_PREVIOUS, sentBy(four.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(four.get(1)).getAction());
        assertEquals(PictureInPicture.ACTION_NEXT, sentBy(four.get(2)).getAction());
        assertEquals(PictureInPicture.ACTION_MENU, sentBy(four.get(3)).getAction());
        assertFalse("Previous keeps its own button", PictureInPicture.previousInMenu(true, 4));
        assertNotSame(four.get(0).getActionIntent(), four.get(3).getActionIntent());
    }

    /** #413: beside play or pause alone the menu is the second button. */
    @Test public void theMenuButtonSitsBesidePlayAlone() {
        Activity activity = owner.get();
        Settings.PICTURE_IN_PICTURE_MENU.save(true);
        List<RemoteAction> alone = PictureInPicture.actions(activity, true, false, true, true, 3);
        assertEquals(2, alone.size());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(alone.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_MENU, sentBy(alone.get(1)).getAction());
        assertFalse("no arrows, so no Previous to carry", PictureInPicture.previousInMenu(false, 3));
        assertEquals(1, PictureInPicture.actions(activity, true, false, true, true, 1).size());
    }

    /**
     * #413: a feed video's window opens about 110dp wide on a 360dp phone, too narrow for three
     * buttons at 48dp each. With three, a tap had Android grow the window to fit them, and it grew
     * it sideways (394x222 on the emulator) over the menu. Two fit, so the window keeps its shape:
     * the menu, which carries Previous and Next, and play or pause. With the menu off the window
     * keeps play and Next.
     */
    @Test public void aNarrowWindowShowsTheMenuAndPlayWithPreviousAndNextInTheMenu() {
        Activity activity = owner.get();
        Settings.PICTURE_IN_PICTURE_MENU.save(true);
        List<RemoteAction> narrow = PictureInPicture.actions(activity, true, true, true, true, 2);
        assertEquals("two buttons fit the window without Android growing it", 2, narrow.size());
        assertEquals(PictureInPicture.ACTION_MENU, sentBy(narrow.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(narrow.get(1)).getAction());
        assertTrue("the menu carries Previous", PictureInPicture.previousInMenu(true, 2));
        assertTrue("and Next", PictureInPicture.nextInMenu(true, 2));
        assertFalse("not in a window of three", PictureInPicture.nextInMenu(true, 3));

        Settings.PICTURE_IN_PICTURE_MENU.save(false);
        List<RemoteAction> plain = PictureInPicture.actions(activity, true, true, true, true, 2);
        assertEquals(2, plain.size());
        assertEquals(PictureInPicture.ACTION_TOGGLE, sentBy(plain.get(0)).getAction());
        assertEquals(PictureInPicture.ACTION_NEXT, sentBy(plain.get(1)).getAction());
        assertFalse(PictureInPicture.previousInMenu(true, 2));
    }

    /** #413: the menu button opens Hushfeed's menu for the window's video in a task of its own. */
    @Test public void theMenuButtonOpensTheVideoMenuInATaskOfItsOwn() {
        Activity activity = owner.get();
        ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
        try {
            PictureInPicture.onMenu();
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
        }
        Intent opened = Shadows.shadowOf(activity.getApplication()).getNextStartedActivity();
        assertEquals(LiveWindowMenuActivity.class.getName(), opened.getComponent().getClassName());
        assertTrue("its own task, so the window stays", (opened.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertTrue("the video menu, not the LIVE one",
                opened.getBooleanExtra(LiveWindowMenuActivity.EXTRA_FEED, false));
    }

    @Test public void theVideosPagerIsItsNearestVerticalPager() {
        Activity activity = owner.get();
        VerticalViewPager outer = new VerticalViewPager(activity);
        VerticalViewPager inner = new VerticalViewPager(activity);
        FrameLayout pagerCell = new FrameLayout(activity);
        TextureView paged = new TextureView(activity);
        outer.addView(inner);
        inner.addView(pagerCell);
        pagerCell.addView(paged);
        assertSame(inner, PictureInPicture.pagerOf(paged));
        assertNull("the feed setup above has no pager", PictureInPicture.pagerOf(video));
        assertNull(PictureInPicture.pagerOf(null));
    }

    @Test public void anArrowMovesOnlyAnIdlePagerThatHasAVideoThatWay() {
        VerticalViewPager pager = new VerticalViewPager(owner.get());
        assertTrue(PictureInPicture.canMove(pager, 1));
        assertFalse("the first video has nothing before it", PictureInPicture.canMove(pager, -1));
        pager.hasPrevious = true;
        assertTrue(PictureInPicture.canMove(pager, -1));
        pager.hasNext = false;
        assertFalse(PictureInPicture.canMove(pager, 1));
        pager.hasNext = true;
        pager.scrollState = 2;
        assertFalse("mid-slide, a second move would skip a video", PictureInPicture.canMove(pager, 1));
        assertFalse(PictureInPicture.canMove(null, 1));
    }

    /**
     * #413: after Next the feed's player moved to the new video, but play and pause still named
     * the one it left, so the window kept a still frame with no sound. And a LIVE preview never
     * plays in this window, so the arrow steps over it to the next video.
     */
    @Test public void nextPlaysTheVideoThePlayerMovedToAndStepsOverALive() throws Exception {
        Activity activity = owner.get();
        FrameLayout content = new FrameLayout(activity);
        VerticalViewPager pager = new VerticalViewPager(activity);
        FrameLayout pagerCell = new FrameLayout(activity);
        pagerCell.addView(new TextureView(activity), new FrameLayout.LayoutParams(400, 700));
        pager.addView(pagerCell, new FrameLayout.LayoutParams(400, 700));
        content.addView(pager, new FrameLayout.LayoutParams(400, 700));
        activity.setContentView(content);
        decor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 800);

        Player player = new Player(pager, new Clip("a", 0), new Clip("live", 7), new Clip("c", 0));
        pager.current = 0;
        Class<?> controls = Class.forName(SessionPlaybackHold.class.getName() + "$NativeControls");
        Object fake = Proxy.newProxyInstance(controls.getClassLoader(), new Class<?>[] {controls},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "currentAweme": return ((Player) args[0]).clips[pager.current];
                        case "resume": ((Manager) args[0]).resumes++; ((Manager) args[0]).playing = true; return null;
                        case "pause": ((Manager) args[0]).playing = false; return null;
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: return "fake controls";
                    }
                });
        try {
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", fake);
            SessionPlaybackHold.onPlayerProgress(player, "a");
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
            activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            // TikTok doesn't start the next video in the window by itself.
            player.manager.playing = false;

            PictureInPicture.onMove(1);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));

            assertEquals("stepped over the LIVE", 2, pager.current);
            assertEquals(2, pager.advances);
            assertEquals("c", SessionPlaybackHold.currentAwemeId());
            assertEquals("the new video was started once", 1, player.manager.resumes);
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "current", null);
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", null);
        }
    }

    @Test public void anArrowLandsOnTheFirstVideoPastTheLivesOnThePagersList() throws Exception {
        assertEquals(2, PictureInPicture.landing(0, 1, 5, page -> page == 1, 3));
        assertEquals("nothing live, the very next", 1, PictureInPicture.landing(0, 1, 5, page -> false, 3));
        assertEquals("previous steps back past them", 1,
                PictureInPicture.landing(4, -1, 5, page -> page == 3 || page == 2, 3));
        assertEquals("three LIVEs is the most it steps over", 4,
                PictureInPicture.landing(0, 1, 10, page -> page <= 3, 3));
        assertEquals("more than that, the very next", 1,
                PictureInPicture.landing(0, 1, 10, page -> page <= 4, 3));
        assertEquals("only LIVEs to the end, the very next", 4,
                PictureInPicture.landing(3, 1, 5, page -> page == 4, 3));
    }

    /**
     * #413 on the phone: resizing into the window scrolls TikTok's pager with no rest after, so
     * its player still thought a swipe was going and parked the next video's play for the end of
     * it, which never came. Resuming the player can't start a video it never loaded, so the window
     * stayed black (with the LIVE preview after it playing out of sight).
     */
    @Test public void nextPlaysAVideoTikTokWouldHaveParkedForAScrollThatNeverEnds() throws Exception {
        Player[] players = new Player[1];
        VerticalViewPager pager = new VerticalViewPager(owner.get()) {
            @Override public void setCurrentItem(int index) {
                super.setCurrentItem(index);
                players[0].select(index);
            }
        };
        Player player = new Player(pager, new Clip("a", 0), new Clip("live", 7), new Clip("c", 0));
        players[0] = player;
        player.playOnScrollEndController.scrolling = true;
        pager.adapter = new Feed(player.clips);

        moveNextIn(pager, player);

        assertEquals("went straight past the LIVE on the list", 2, pager.current);
        assertEquals(1, pager.advances);
        assertEquals("c", player.prepared);
        assertTrue(player.manager.playing);
    }

    /** A play parked during the slide itself is let go once the pager is at rest. */
    @Test public void aPlayParkedDuringTheSlideStartsOnceThePagerRests() throws Exception {
        Player[] players = new Player[1];
        VerticalViewPager pager = new VerticalViewPager(owner.get()) {
            @Override public void setCurrentItem(int index) {
                super.setCurrentItem(index);
                players[0].playOnScrollEndController.scrolling = true;
                players[0].select(index);
            }
        };
        Player player = new Player(pager, new Clip("a", 0), new Clip("b", 0));
        players[0] = player;

        moveNextIn(pager, player);

        assertEquals(1, pager.current);
        assertEquals("b", player.prepared);
        assertTrue(player.manager.playing);
        assertFalse(player.playOnScrollEndController.scrolling);
    }

    /**
     * Opens the window on the first of the player's clips in {@code pager}, presses Next and lets
     * it settle. Resuming plays only the clip the player has loaded, as TikTok's player does.
     */
    private void moveNextIn(VerticalViewPager pager, Player player) throws Exception {
        Activity activity = owner.get();
        FrameLayout content = new FrameLayout(activity);
        FrameLayout pagerCell = new FrameLayout(activity);
        pagerCell.addView(new TextureView(activity), new FrameLayout.LayoutParams(400, 700));
        pager.addView(pagerCell, new FrameLayout.LayoutParams(400, 700));
        content.addView(pager, new FrameLayout.LayoutParams(400, 700));
        activity.setContentView(content);
        decor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 800);
        pager.current = 0;
        player.prepared = player.clips[0].getAid();

        Class<?> controls = Class.forName(SessionPlaybackHold.class.getName() + "$NativeControls");
        Object fake = Proxy.newProxyInstance(controls.getClassLoader(), new Class<?>[] {controls},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "currentAweme": return ((Player) args[0]).clips[pager.current];
                        case "resume":
                            ((Manager) args[0]).resumes++;
                            if (player.clips[pager.current].getAid().equals(player.prepared)) {
                                ((Manager) args[0]).playing = true;
                            }
                            return null;
                        case "pause": ((Manager) args[0]).playing = false; return null;
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: return "fake controls";
                    }
                });
        try {
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", fake);
            SessionPlaybackHold.onPlayerProgress(player, player.clips[0].getAid());
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(activity));
            activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            player.manager.playing = false;

            PictureInPicture.onMove(1);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "current", null);
            ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", null);
        }
    }

    /** The pager's list of posts, TikTok's feed adapter. */
    public static final class Feed {
        private final Aweme[] posts;

        Feed(Aweme... posts) {
            this.posts = posts;
        }

        public int getCount() { return posts.length; }
        public Aweme getItem(int page) { return posts[page]; }
    }

    /** PlayerController's scroll-end hold: the flag a scroll raises, the play parked under it, its owner. */
    public static final class ScrollEndHold {
        boolean scrolling;
        Parked parked;
        final Player owner;

        ScrollEndHold(Player owner) {
            this.owner = owner;
        }
    }

    public static final class Parked {
        Aweme post;
        boolean fromStart;
        int at;
    }

    /** A feed post; a LIVE preview carries a room id. */
    public static final class Clip extends Aweme {
        private final String aid;
        private final long liveId;

        Clip(String aid, long liveId) {
            this.aid = aid;
            this.liveId = liveId;
        }

        @Override public String getAid() { return aid; }
        @Override public long getLiveId() { return liveId; }
        @Override public boolean isLiveReplay() { return false; }
        @Override public String getLiveType() { return null; }
    }

    public static final class Manager {
        boolean playing = true;
        int resumes;

        public boolean isPlaying() { return playing; }
        public boolean isPaused() { return !playing; }
    }

    /**
     * TikTok's one feed player, whose video is whichever cell the pager is on. A page selected
     * while its scroll flag is up is parked until the pager comes to rest.
     */
    public static final class Player {
        final VerticalViewPager pager;
        final Clip[] clips;
        final Manager manager = new Manager();
        final ScrollEndHold playOnScrollEndController = new ScrollEndHold(this);
        String prepared;

        Player(VerticalViewPager pager, Clip... clips) {
            this.pager = pager;
            this.clips = clips;
            pager.hasNext = true;
        }

        public Manager getPlayerManager() { return manager; }

        public void onPageScrollStateChanged(int state) {
            if (state != 0) return;
            playOnScrollEndController.scrolling = false;
            Parked parked = playOnScrollEndController.parked;
            if (parked != null && parked.post == clips[pager.current]) play(pager.current);
        }

        void select(int page) {
            if (!playOnScrollEndController.scrolling) {
                play(page);
                return;
            }
            Parked parked = new Parked();
            parked.post = clips[page];
            playOnScrollEndController.parked = parked;
        }

        private void play(int page) {
            prepared = clips[page].getAid();
            manager.playing = true;
        }
    }

    @Test public void offByDefault() {
        assertFalse(Settings.PICTURE_IN_PICTURE.defaultValue);
        assertFalse(PictureInPicture.enabled());
    }

    @Test public void onWhenTheSwitchIs() {
        Settings.PICTURE_IN_PICTURE.save(true);
        assertTrue(PictureInPicture.enabled());
    }

    @Test public void pausedLeavesTikTokAsBefore() {
        Settings.PICTURE_IN_PICTURE.save(true);
        setPaused(true);
        assertFalse(PictureInPicture.enabled());
    }

    /** A switch saved on by an earlier build does nothing after a repatch without the patch. */
    @Test public void aSavedSwitchDoesNothingWithoutItsPatch() {
        Settings.PICTURE_IN_PICTURE.save(true);
        SettingsStatus.pictureInPictureEnabled = false;
        assertFalse(PictureInPicture.enabled());
    }

    /** The video's own shape, held inside what Android takes for a picture-in-picture window. */
    @Test public void theWindowTakesTheVideosShapeWithinAndroidsLimits() {
        assertEquals(new Rational(9, 16), PictureInPicture.shape(1080, 1920));
        assertEquals(new Rational(16, 9), PictureInPicture.shape(1920, 1080));
        assertEquals(new Rational(1, 1), PictureInPicture.shape(720, 720));
        assertSame(PictureInPicture.NARROWEST, PictureInPicture.shape(100, 1000));
        assertSame(PictureInPicture.WIDEST, PictureInPicture.shape(3000, 100));
        assertNull(PictureInPicture.shape(0, 1920));
        assertNull(PictureInPicture.shape(1080, -1));
    }

    @Test public void theVideoIsTheLargestSurfaceShowing() {
        assertSame(video, PictureInPicture.videoView(decor));
        video.setVisibility(View.INVISIBLE);
        assertSame("a hidden surface isn't the video", thumbnail, PictureInPicture.videoView(decor));
        thumbnail.setVisibility(View.GONE);
        assertNull(PictureInPicture.videoView(decor));
    }

    @Test public void theWindowShowsOnlyTheVideoAndEverythingComesBack() {
        PictureInPicture.setAside(decor);
        assertEquals(View.VISIBLE, video.getVisibility());
        assertEquals(View.VISIBLE, cell.getVisibility());
        assertEquals(View.INVISIBLE, caption.getVisibility());
        assertEquals(View.INVISIBLE, tabs.getVisibility());
        assertEquals(View.INVISIBLE, thumbnail.getVisibility());
        assertEquals("a view TikTok had hidden stays as it was", View.GONE, alreadyGone.getVisibility());

        PictureInPicture.bringBack();
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
        assertEquals(View.VISIBLE, thumbnail.getVisibility());
        assertEquals(View.GONE, alreadyGone.getVisibility());
    }

    /** What TikTok changed while the window was up is TikTok's: only views still set aside come back. */
    @Test public void bringingBackLeavesTikToksOwnChangesAlone() {
        PictureInPicture.setAside(decor);
        caption.setVisibility(View.GONE);
        PictureInPicture.bringBack();
        assertEquals(View.GONE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
    }

    /**
     * TikTok shows the cell's controls again after the window opens (S22, 47.1.4, 2026-10-08).
     * The next frame sets them aside again, and once the window closes frames leave them alone.
     */
    @Test public void whatTikTokShowsAgainInTheWindowIsSetAsideOnTheNextFrame() {
        PictureInPicture.keepAsideWhileUp(decor);
        assertEquals(View.INVISIBLE, caption.getVisibility());
        caption.setVisibility(View.VISIBLE);
        alreadyGone.setVisibility(View.VISIBLE);
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("shown again, set aside again", View.INVISIBLE, caption.getVisibility());
        assertEquals("one TikTok shows later too", View.INVISIBLE, alreadyGone.getVisibility());
        assertEquals(View.VISIBLE, video.getVisibility());

        PictureInPicture.bringBack();
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, alreadyGone.getVisibility());
        tabs.setVisibility(View.VISIBLE);
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("the window closed, so frames leave TikTok's views alone",
                View.VISIBLE, caption.getVisibility());
    }

    @Test public void nothingIsSetAsideWithoutAVideo() {
        video.setVisibility(View.GONE);
        thumbnail.setVisibility(View.GONE);
        PictureInPicture.setAside(decor);
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
    }

    /** A plain activity isn't a feed window, so leaving it opens nothing, switch on or off. */
    @Test public void leavingAnotherScreenOpensNothing() {
        Settings.PICTURE_IN_PICTURE.save(true);
        PictureInPicture.onUserLeaveHint(owner.get());
        assertFalse(owner.get().isInPictureInPictureMode());
        assertEquals(View.VISIBLE, tabs.getVisibility());
    }

    /**
     * #413: TikTok's own LIVE window, the one window the extension doesn't open, kept the room's
     * chat, gifts and banners over the stream once the room was entered. With the switch on only
     * the room's video stays, and everything comes back as the window closes.
     */
    @Test public void tiktoksLiveWindowKeepsOnlyTheRoomsVideo() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        PictureInPicture.onModeChanged(activity, true);
        assertEquals(View.VISIBLE, video.getVisibility());
        assertEquals(View.VISIBLE, cell.getVisibility());
        assertEquals(View.INVISIBLE, caption.getVisibility());
        assertEquals(View.INVISIBLE, tabs.getVisibility());
        assertEquals("a small preview isn't the room's video", View.INVISIBLE, thumbnail.getVisibility());
        caption.setVisibility(View.VISIBLE);
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("a comment shown later goes too", View.INVISIBLE, caption.getVisibility());

        PictureInPicture.onModeChanged(activity, false);
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
        assertEquals(View.VISIBLE, thumbnail.getVisibility());
        assertEquals(View.GONE, alreadyGone.getVisibility());
        PictureInPicture.onModeChanged(null, true);
    }

    /** With the switch off, TikTok's LIVE window is TikTok's. */
    @Test public void withTheSwitchOffTikToksLiveWindowIsLeftAlone() {
        Settings.PICTURE_IN_PICTURE.save(false);
        PictureInPicture.onModeChanged(owner.get(), true);
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
        PictureInPicture.onModeChanged(owner.get(), false);
        assertEquals(View.VISIBLE, caption.getVisibility());
    }

    /**
     * A gift's animation can play in a surface bigger than a landscape stream, so the LIVE window
     * keeps every video near the largest's size, and Hushfeed's own LIVE line (#554) stays too,
     * even one shown inside something already set aside.
     */
    @Test public void aBigGiftSurfaceAndHushfeedsLiveLineStayInTheLiveWindow() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        TextureView gift = new TextureView(activity);
        content.addView(gift, new FrameLayout.LayoutParams(400, 800));
        FrameLayout banner = new FrameLayout(activity);
        TextView bannerText = new TextView(activity);
        banner.addView(bannerText, new FrameLayout.LayoutParams(400, 50));
        content.addView(banner, new FrameLayout.LayoutParams(400, 50));
        relayout();

        PictureInPicture.onModeChanged(activity, true);
        assertEquals("the stream, smaller than the gift's surface", View.VISIBLE, video.getVisibility());
        assertEquals(View.VISIBLE, gift.getVisibility());
        assertEquals(View.INVISIBLE, banner.getVisibility());
        assertEquals(View.INVISIBLE, caption.getVisibility());

        TextView line = new TextView(activity);
        banner.addView(line, new FrameLayout.LayoutParams(400, 20));
        PictureInPicture.keepInLiveWindow(line);
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.VISIBLE, banner.getVisibility());
        assertEquals(View.VISIBLE, line.getVisibility());
        assertEquals("what's beside the line goes instead", View.INVISIBLE, bannerText.getVisibility());
        assertEquals(View.INVISIBLE, caption.getVisibility());

        PictureInPicture.onModeChanged(activity, false);
        assertEquals(View.VISIBLE, bannerText.getVisibility());
        assertEquals(View.VISIBLE, caption.getVisibility());
    }

    /**
     * #554: a held room's video keeps its full screen size in TikTok's LIVE window, which showed
     * only its top left corner. It's fit into the window whole and centered, a video sized for the
     * window is left alone, and each goes back once TikTok sizes it for the window or the window
     * closes.
     */
    @Test public void aLiveVideoBiggerThanTheWindowIsFitIntoIt() {
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        TextureView held = new TextureView(activity);
        content.addView(held, new FrameLayout.LayoutParams(1000, 1600));
        relayout();

        PictureInPicture.fitLiveVideos(decor);
        assertEquals("sized for the window", 1f, video.getScaleX(), 0f);
        assertEquals(0.4f, held.getScaleX(), 0.0001f);
        assertEquals(0.4f, held.getScaleY(), 0.0001f);
        int[] at = new int[2];
        held.getLocationInWindow(at);
        int[] shownIn = new int[2];
        content.getLocationInWindow(shownIn);
        assertEquals(0, at[0]);
        assertEquals("400 by 640, centered in the content under the action bar",
                Math.round(shownIn[1] + (content.getHeight() - 640) / 2f), at[1]);
        PictureInPicture.fitLiveVideos(decor);
        assertEquals("the next frame leaves it", 0.4f, held.getScaleX(), 0.0001f);

        held.setLayoutParams(new FrameLayout.LayoutParams(400, 800));
        relayout();
        PictureInPicture.fitLiveVideos(decor);
        assertEquals("sized for the window by TikTok", 1f, held.getScaleX(), 0f);

        held.setLayoutParams(new FrameLayout.LayoutParams(1000, 1600));
        relayout();
        PictureInPicture.fitLiveVideos(decor);
        assertEquals(0.4f, held.getScaleX(), 0.0001f);
        PictureInPicture.onModeChanged(activity, false);
        assertEquals("the window closed", 1f, held.getScaleX(), 0f);
        assertEquals(1f, held.getScaleY(), 0f);
    }

    /**
     * #554: an ordinary room's video keeps its full screen size in TikTok's LIVE window too, centered
     * in a player box under the status bar's strip that cuts it, so the window showed the middle of
     * the frame at full size. The window's own layout check fits it whole into that box, no Ghost
     * mode needed, and it goes back as the window closes.
     */
    @Test public void anOrdinaryRoomsFullSizeVideoIsFitIntoTheBoxItShowsIn() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        // Small enough to sit inside the window at any size the settle's traversal lays it out at.
        FrameLayout box = new FrameLayout(activity);
        FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(300, 300);
        under.topMargin = 50;
        content.addView(box, under);
        TextureView live = new TextureView(activity);
        box.addView(live, new FrameLayout.LayoutParams(1080, 1920, Gravity.CENTER));
        relayout();

        PictureInPicture.onModeChanged(activity, true);
        settle();
        float scale = 300 / 1920f;
        assertEquals("300 tall in a 300 by 300 box", scale, live.getScaleX(), 0.0001f);
        assertEquals(scale, live.getScaleY(), 0.0001f);
        int[] boxAt = new int[2];
        box.getLocationInWindow(boxAt);
        int[] at = new int[2];
        live.getLocationInWindow(at);
        assertEquals("169 wide, centered in the box", boxAt[0] + Math.round((300 - 1080 * scale) / 2), at[0]);
        assertEquals("the box's top, not the window's", boxAt[1], at[1]);

        PictureInPicture.onModeChanged(activity, false);
        assertEquals("the window closed", 1f, live.getScaleX(), 0f);
        assertEquals(1f, live.getScaleY(), 0f);
    }

    /**
     * #554: after Next LIVE in the LIVE window, the next room's page was still sliding in when its
     * video was measured, and 20 of the window's rows showed it, so a 452x805 video was fit into a
     * 495x20 strip at 0.025 and stayed a speck. A sliver like that isn't the part it shows in: it
     * keeps its size, and once the page has settled it's fit into its box. The pager clips the
     * page sliding through it, the way TikTok's does, so 20 of its rows show.
     */
    @Test public void aLivePageStillSlidingInIsFitOnceItSettles() {
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        FrameLayout pager = new FrameLayout(activity);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(300, 300);
        at.topMargin = 50;
        content.addView(pager, at);
        FrameLayout page = new FrameLayout(activity);
        pager.addView(page, new FrameLayout.LayoutParams(300, 300));
        TextureView live = new TextureView(activity);
        page.addView(live, new FrameLayout.LayoutParams(1080, 1920, Gravity.CENTER));
        relayout();
        page.setTranslationY(280);

        PictureInPicture.fitLiveVideos(decor);
        assertEquals("not fit into the 20 rows that show yet", 1f, live.getScaleX(), 0f);
        assertEquals(1f, live.getScaleY(), 0f);

        page.setTranslationY(0);
        settle();
        float scale = 300 / 1920f;
        assertEquals("fit into its box once the page has settled", scale, live.getScaleX(), 0.0001f);
        assertEquals(scale, live.getScaleY(), 0.0001f);
        PictureInPicture.unfitLiveVideos();
        assertEquals(1f, live.getScaleX(), 0f);
    }

    /**
     * #554: after Next LIVE, TikTok laid the next room's 495x880 video out 440 rows down a box
     * from row 75 to 990 in the 495x990 window, so its lower part hung under the window and the
     * home screen showed in the rows above it. A video sized for its box but hanging off one end
     * with the other end bare moves into the box's middle, and goes back once TikTok lays it out
     * in the box or the window closes. A move TikTok makes itself is where it goes back to.
     */
    @Test public void aLiveVideoLaidOutLowInItsBoxMovesIntoItsMiddle() {
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        FrameLayout box = new FrameLayout(activity);
        FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(300, 400);
        under.topMargin = 50;
        content.addView(box, under);
        TextureView live = new TextureView(activity);
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(300, 350);
        low.topMargin = 200;
        box.addView(live, low);
        relayout();

        PictureInPicture.fitLiveVideos(decor);
        assertEquals("sized for its box, so not scaled", 1f, live.getScaleX(), 0f);
        assertEquals("25 rows down the 400 row box, not 200", -175f, live.getTranslationY(), 0.01f);
        int[] boxAt = new int[2];
        box.getLocationInWindow(boxAt);
        int[] at = new int[2];
        live.getLocationInWindow(at);
        assertEquals(boxAt[1] + 25, at[1]);
        assertEquals(boxAt[0], at[0]);
        PictureInPicture.fitLiveVideos(decor);
        assertEquals("the next look leaves it", -175f, live.getTranslationY(), 0.01f);
        assertEquals("the room's own video sits where TikTok put it", 0f, video.getTranslationY(), 0f);

        low.topMargin = 25;
        live.setLayoutParams(low);
        relayout();
        PictureInPicture.fitLiveVideos(decor);
        assertEquals("TikTok laid it out in the box", 0f, live.getTranslationY(), 0f);

        low.topMargin = 200;
        live.setLayoutParams(low);
        relayout();
        PictureInPicture.fitLiveVideos(decor);
        assertEquals(-175f, live.getTranslationY(), 0.01f);
        live.setTranslationY(10);
        PictureInPicture.fitLiveVideos(decor);
        assertEquals("moved from where TikTok moved it", -175f, live.getTranslationY(), 0.01f);
        PictureInPicture.unfitLiveVideos();
        assertEquals("the window closed: TikTok's own move", 10f, live.getTranslationY(), 0f);
    }

    /** #554: only a span hanging off one end of its box with the other end bare is moved. */
    @Test public void onlyAVideoHangingOffOneEndWithTheOtherBareIsMoved() {
        assertEquals("the S22's next room", -347.5f, PictureInPicture.misplaced(440, 880, 75, 990), 0.001f);
        assertEquals("off the top, the bottom bare", 255f, PictureInPicture.misplaced(-200, 880, 0, 990), 0.001f);
        assertEquals("laid out from the box's top", 0f, PictureInPicture.misplaced(75, 1000, 75, 990), 0f);
        assertEquals("inside the box", 0f, PictureInPicture.misplaced(100, 500, 75, 990), 0f);
        assertEquals("covering it", 0f, PictureInPicture.misplaced(-10, 1010, 0, 990), 0f);
        assertEquals("within the slack", 0f, PictureInPicture.misplaced(2, 990, 0, 990), 0f);
    }

    /**
     * #554: TikTok's LIVE window is translucent, so a part its room's page left bare showed what's
     * under the window, the home screen after Next LIVE. While it's small it's backed in black, and
     * gets its own background back after. An opaque background, and one TikTok sets while the
     * window is up, stay.
     */
    @Test public void tiktoksTranslucentLiveWindowIsBackedInBlackWhileItsSmall() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        ColorDrawable clear = new ColorDrawable(Color.TRANSPARENT);
        decor.setBackground(clear);
        int format = activity.getWindow().getAttributes().format;
        PictureInPicture.onModeChanged(activity, true);
        assertTrue(decor.getBackground() instanceof ColorDrawable);
        assertEquals(Color.BLACK, ((ColorDrawable) decor.getBackground()).getColor());
        assertEquals("the window stays translucent, so Android keeps its surface",
                format, activity.getWindow().getAttributes().format);
        PictureInPicture.onModeChanged(activity, false);
        assertSame(clear, decor.getBackground());
        assertEquals(format, activity.getWindow().getAttributes().format);

        ColorDrawable white = new ColorDrawable(Color.WHITE);
        decor.setBackground(white);
        PictureInPicture.onModeChanged(activity, true);
        assertSame("opaque already", white, decor.getBackground());
        PictureInPicture.onModeChanged(activity, false);
        assertSame(white, decor.getBackground());

        decor.setBackground(clear);
        PictureInPicture.onModeChanged(activity, true);
        ColorDrawable theirs = new ColorDrawable(Color.RED);
        decor.setBackground(theirs);
        PictureInPicture.onModeChanged(activity, false);
        assertSame("TikTok's own, set while the window was up", theirs, decor.getBackground());
    }

    /** #554: with the switch off, TikTok's LIVE window keeps its own background. */
    @Test public void withTheSwitchOffTheLiveWindowKeepsItsBackground() {
        Settings.PICTURE_IN_PICTURE.save(false);
        ColorDrawable clear = new ColorDrawable(Color.TRANSPARENT);
        decor.setBackground(clear);
        PictureInPicture.onModeChanged(owner.get(), true);
        assertSame(clear, decor.getBackground());
        PictureInPicture.onModeChanged(owner.get(), false);
        assertSame(clear, decor.getBackground());
    }

    /**
     * #554, #413: on a screen TikTok calls large, the LIVE room page drops the room's controls as
     * TikTok's window changes its size and builds them again only outside picture-in-picture, so
     * Expand brought back the video alone. While a LIVE is in that window, or has left it and its
     * room page hasn't come back to the front, the page hears that the screen isn't large.
     */
    @Test public void theRoomPageKeepsItsPhoneLayoutWhileItsLiveIsInTheWindow() {
        Activity activity = owner.get();
        assertTrue("no window: TikTok's answer", PictureInPicture.liveRoomLargeScreen(1));
        assertFalse(PictureInPicture.liveRoomLargeScreen(0));

        Settings.PICTURE_IN_PICTURE.save(true);
        assertTrue("the switch alone changes nothing", PictureInPicture.liveRoomLargeScreen(1));
        PictureInPicture.onModeChanged(activity, true);
        assertFalse("in the window", PictureInPicture.liveRoomLargeScreen(1));
        assertFalse(PictureInPicture.liveRoomLargeScreen(0));
        PictureInPicture.onModeChanged(activity, false);
        assertFalse("Expand: the page's change comes right after the window's",
                PictureInPicture.liveRoomLargeScreen(1));
        PictureInPicture.liveWindowSwitch();
        assertTrue("the room page is in front again", PictureInPicture.liveRoomLargeScreen(1));

        PictureInPicture.onModeChanged(activity, true);
        PictureInPicture.liveWindowGone(activity);
        assertTrue("the LIVE closed with its window", PictureInPicture.liveRoomLargeScreen(1));

        Settings.PICTURE_IN_PICTURE.save(false);
        PictureInPicture.onModeChanged(activity, true);
        assertTrue("with the switch off the window is TikTok's", PictureInPicture.liveRoomLargeScreen(1));
        PictureInPicture.onModeChanged(activity, false);
        assertTrue(PictureInPicture.liveRoomLargeScreen(1));

        assertTrue(PictureInPicture.roomLargeScreen(true, true, false));
        assertFalse(PictureInPicture.roomLargeScreen(true, true, true));
        assertTrue(PictureInPicture.roomLargeScreen(true, false, true));
        assertFalse(PictureInPicture.roomLargeScreen(false, false, false));
    }

    /**
     * #554: TikTok's LIVE player keeps drawing the room at the size it had before the window, so
     * the window showed that frame's top left corner at full size. The room's surface is held at
     * that size, which Android scales into the window whole, and follows its view again once the
     * window closes.
     */
    @Test public void aLiveSurfaceIsHeldAtItsFullScreenSizeInTheWindowAndLetGoAfter() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        LiveSurface live = new LiveSurface(activity);
        content.addView(live, new FrameLayout.LayoutParams(1080, 2160));
        relayout();

        PictureInPicture.onModeChanged(activity, true);
        settle();
        assertNull("the window hasn't shrunk the room yet", live.holder.fixed);

        live.setLayoutParams(new FrameLayout.LayoutParams(400, 800));
        relayout();
        settle();
        assertArrayEquals("the frame it draws, for Android to scale into the window",
                new int[] {1080, 2160}, live.holder.fixed);
        assertEquals("held once, and the checks after leave it", 1, live.holder.fixes);

        PictureInPicture.onModeChanged(activity, false);
        assertNull("the window closed", live.holder.fixed);
        assertEquals(1, live.holder.followed);
    }

    /** A LIVE surface TikTok sized itself, as its GPU experiment does, keeps TikTok's size. */
    @Test public void aLiveSurfaceTikTokSizedItselfIsLeftToTikTok() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        LiveSurface live = new LiveSurface(activity);
        live.getHolder().setFixedSize(720, 1280);
        content.addView(live, new FrameLayout.LayoutParams(1080, 2160));
        relayout();

        PictureInPicture.onModeChanged(activity, true);
        live.setLayoutParams(new FrameLayout.LayoutParams(400, 800));
        relayout();
        settle();
        PictureInPicture.onModeChanged(activity, false);
        assertEquals("only TikTok's own", 1, live.holder.fixes);
        assertEquals(0, live.holder.followed);
        assertArrayEquals(new int[] {720, 1280}, live.holder.fixed);
    }

    /** The held size has the window's shape, so the frame scales evenly and shows whole. */
    @Test public void aHeldLiveSurfaceHasTheWindowsShapeWithTheWholeFrameInIt() {
        assertArrayEquals("the room's frame, scaled to 304 wide",
                new int[] {1080, 2160}, PictureInPicture.heldSize(1080, 2160, 304, 608));
        assertNull("drawn for the window already", PictureInPicture.heldSize(304, 608, 304, 608));
        assertNull("a pixel over is still the window's", PictureInPicture.heldSize(305, 609, 304, 608));
        assertNull("nothing drawn yet", PictureInPicture.heldSize(0, 0, 304, 608));
        assertArrayEquals("a 9:16 frame keeps its shape, with room under it",
                new int[] {1080, 2160}, PictureInPicture.heldSize(1080, 1920, 304, 608));
        assertArrayEquals("a taller frame gets room beside it",
                new int[] {1170, 2340}, PictureInPicture.heldSize(1080, 2340, 304, 608));
    }

    /** TikTok can swap the room's player while the window is up: the window keeps the new one. */
    @Test public void whenTikTokSwapsTheRoomsPlayerTheLiveWindowKeepsTheNewOne() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        PictureInPicture.onModeChanged(activity, true);
        FrameLayout content = (FrameLayout) cell.getParent();
        cell.removeView(video);
        FrameLayout player = new FrameLayout(activity);
        TextureView newVideo = new TextureView(activity);
        player.addView(newVideo, new FrameLayout.LayoutParams(400, 700));
        content.addView(player, new FrameLayout.LayoutParams(400, 700));
        relayout();

        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.VISIBLE, player.getVisibility());
        assertEquals(View.VISIBLE, newVideo.getVisibility());
        assertEquals("the old player's cell is beside the new one now", View.INVISIBLE, cell.getVisibility());
        assertEquals(View.INVISIBLE, tabs.getVisibility());
        PictureInPicture.onModeChanged(activity, false);
        assertEquals(View.VISIBLE, cell.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
    }

    /**
     * #413: the rooms beside the one in the LIVE window were set aside with the rest, so the next
     * arrow slid in a blank room. Moving lets everything in the pager back, and once the room has
     * settled its video is kept alone again.
     */
    @Test public void anArrowLetsTheNextRoomInAndThenKeepsItsVideoAlone() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        View pager = cell;
        assertEquals(View.INVISIBLE, caption.getVisibility());

        PictureInPicture.liveRoomMoving(activity, pager);
        assertEquals("inside the pager comes back", View.VISIBLE, caption.getVisibility());
        assertEquals("outside it stays aside", View.INVISIBLE, tabs.getVisibility());
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("no frame sets it aside while the room moves", View.VISIBLE, caption.getVisibility());

        PictureInPicture.liveRoomSettled(activity);
        assertEquals(View.INVISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, video.getVisibility());

        PictureInPicture.liveWindowGone(activity);
        assertEquals(View.VISIBLE, caption.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
        PictureInPicture.liveRoomSettled(activity);
        assertEquals("gone, so a late settle does nothing", View.VISIBLE, caption.getVisibility());
    }

    /**
     * #554: after an arrow the window froze on the last room's frame, and full screen showed a
     * stale frame in a corner, because the last room's surface stayed held at its old size. The
     * arrow lets it follow its view again, and nothing holds it again from the last room's size.
     */
    @Test public void anArrowLetsGoOfTheLastRoomsHeldSurface() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        LiveSurface live = new LiveSurface(activity);
        content.addView(live, new FrameLayout.LayoutParams(1080, 2160));
        relayout();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        settle();
        live.setLayoutParams(new FrameLayout.LayoutParams(400, 800));
        relayout();
        settle();
        assertArrayEquals(new int[] {1080, 2160}, live.holder.fixed);

        PictureInPicture.liveRoomMoving(activity, content);
        assertNull("the last room's surface follows its view again", live.holder.fixed);
        assertEquals(1, live.holder.followed);
        PictureInPicture.liveRoomSettled(activity);
        relayout();
        settle();
        assertNull("and isn't held again at the last room's size", live.holder.fixed);
        assertEquals(1, live.holder.fixes);
    }

    /**
     * #554: the next room's page can show only after the arrow's room has settled, and every
     * frame then set it aside beside the last room's video, which the window kept showing,
     * frozen. The last room's video stays only until the next room's shows, then goes aside.
     */
    @Test public void afterAnArrowTheNextRoomsVideoTakesOverFromTheLastRooms() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        assertEquals(View.INVISIBLE, tabs.getVisibility());

        PictureInPicture.liveRoomMoving(activity, content);
        PictureInPicture.liveRoomSettled(activity);
        assertEquals("nothing else shows yet, so the last room stays", View.VISIBLE, cell.getVisibility());
        assertEquals(View.INVISIBLE, tabs.getVisibility());

        FrameLayout next = new FrameLayout(activity);
        TextureView nextVideo = new TextureView(activity);
        next.addView(nextVideo, new FrameLayout.LayoutParams(400, 700));
        content.addView(next, new FrameLayout.LayoutParams(400, 700));
        relayout();
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals("the next room shows", View.VISIBLE, next.getVisibility());
        assertTrue(nextVideo.isShown());
        assertEquals("and the last room goes aside", View.INVISIBLE, cell.getVisibility());
        decor.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.VISIBLE, next.getVisibility());
        assertEquals(View.INVISIBLE, cell.getVisibility());

        PictureInPicture.liveWindowGone(activity);
        assertEquals(View.VISIBLE, cell.getVisibility());
        assertEquals(View.VISIBLE, tabs.getVisibility());
    }

    /**
     * #554: on the emulator the first arrow landed on a room whose stream took over half a minute
     * to start, and the window showed the last room's frame, frozen, all that time. The next
     * room's own video is read for a picture; with none after a moment the last room's video
     * goes, view and all, and the window says the room has no picture yet, until it has one.
     */
    @Test public void aNextRoomWithNoPictureYetIsCoveredInsteadOfShowingTheLastRoomsFrame() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        boolean[] picture = {false};
        List<View> read = new ArrayList<>();
        ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures", pictureReader(picture, read));
        try {
            PictureInPicture.liveRoomMoving(activity, content);
            PictureInPicture.liveRoomSettled(activity);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            assertNull("not covered at once", cover(decor));

            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            View cover = cover(decor);
            assertNotNull("the window says the room has no picture yet", cover);
            assertTrue(cover.isShown());
            assertEquals("the last room's frame goes with its own view", View.INVISIBLE, video.getVisibility());

            // The next room's page comes in late, its stream still starting.
            FrameLayout next = new FrameLayout(activity);
            TextureView nextVideo = new TextureView(activity);
            next.addView(nextVideo, new FrameLayout.LayoutParams(400, 700));
            content.addView(next, new FrameLayout.LayoutParams(400, 700));
            relayout();
            decor.getViewTreeObserver().dispatchOnPreDraw();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            assertTrue("its own video is the one read", read.contains(nextVideo));
            assertTrue("still no picture, so still covered", cover.isShown());
            assertEquals(View.INVISIBLE, video.getVisibility());

            picture[0] = true;
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            decor.getViewTreeObserver().dispatchOnPreDraw();
            assertFalse("its picture came, so the cover goes", cover.isShown());
            assertTrue(nextVideo.isShown());
            assertEquals(View.INVISIBLE, video.getVisibility());
            int reads = read.size();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
            assertEquals("and nothing more is read", reads, read.size());

            PictureInPicture.liveWindowGone(activity);
            assertEquals(View.VISIBLE, video.getVisibility());
            assertEquals(View.VISIBLE, cell.getVisibility());
            assertNull(cover(decor));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                    ReflectionHelpers.getStaticField(PictureInPicture.class, "PIXEL_COPY"));
        }
    }

    /** #554: a next room whose picture comes in time is never covered, and an arrow that went nowhere isn't either. */
    @Test public void aNextRoomWithItsPictureIsNeverCovered() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        List<View> read = new ArrayList<>();
        ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                pictureReader(new boolean[] {true}, read));
        try {
            PictureInPicture.liveRoomMoving(activity, content);
            FrameLayout next = new FrameLayout(activity);
            TextureView nextVideo = new TextureView(activity);
            next.addView(nextVideo, new FrameLayout.LayoutParams(400, 700));
            content.addView(next, new FrameLayout.LayoutParams(400, 700));
            relayout();
            PictureInPicture.liveRoomSettled(activity);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
            assertNull(cover(decor));
            assertEquals("the last room's view is left to TikTok", View.VISIBLE, video.getVisibility());
            assertEquals(List.of(nextVideo), read);

            // An arrow whose room never moved keeps the room it's on.
            content.removeView(next);
            relayout();
            PictureInPicture.liveRoomMoving(activity, content);
            ReflectionHelpers.callStaticMethod(PictureInPicture.class, "liveRoomStayed",
                    ClassParameter.from(Activity.class, activity));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
            assertNull(cover(decor));
            assertEquals(View.VISIBLE, video.getVisibility());
            assertTrue(video.isShown());
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                    ReflectionHelpers.getStaticField(PictureInPicture.class, "PIXEL_COPY"));
        }
    }

    /**
     * #554: on the emulator TikTok's main thread was busy for seconds while the next room came in,
     * so the room settled late and every look at it came late. Counting looks, the window said the
     * room had no picture only 5 s after the arrow. The wait is the clock's, from the arrow, so the
     * first look past it covers the window.
     */
    @Test public void aRoomThatSettlesLateIsCoveredAtTheFirstLookPastTheWait() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        List<View> read = new ArrayList<>();
        ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                pictureReader(new boolean[] {false}, read));
        try {
            PictureInPicture.liveRoomMoving(activity, content);
            TextureView nextVideo = nextRoom(activity, content);
            // TikTok's main thread is busy with the next room for nearly 3 s.
            ShadowSystemClock.advanceBy(2900, TimeUnit.MILLISECONDS);
            PictureInPicture.liveRoomSettled(activity);
            View cover = cover(decor);
            assertNotNull("the first look comes 2.9 s after the arrow, so the window says so then", cover);
            assertTrue(cover.isShown());
            assertEquals("after reading the next room's video once", List.of(nextVideo), read);
            assertEquals(View.INVISIBLE, video.getVisibility());
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                    ReflectionHelpers.getStaticField(PictureInPicture.class, "PIXEL_COPY"));
        }
    }

    /**
     * #554: the window's black line was added but never seen on the emulator, which went on
     * showing the last room's frame: a video surface can be composed above the window, or punch
     * its hole through a line drawn before it. The cover is raised above every view beside it and
     * carries a surface of its own set on top of the window, and that surface is never taken for
     * one of the window's videos, nor read for the next room's picture.
     */
    @Test public void theNoPictureCoverIsOnTopOfTheWindowsVideosAndNeverOneOfThem() {
        Settings.PICTURE_IN_PICTURE.save(true);
        Activity activity = owner.get();
        FrameLayout content = (FrameLayout) cell.getParent();
        // TikTok raises the room's page.
        content.setTranslationZ(8);
        activity.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
        PictureInPicture.onModeChanged(activity, true);
        List<View> read = new ArrayList<>();
        ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                pictureReader(new boolean[] {false}, read));
        try {
            PictureInPicture.liveRoomMoving(activity, content);
            TextureView nextVideo = nextRoom(activity, content);
            PictureInPicture.liveRoomSettled(activity);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000));
            View line = cover(decor);
            assertNotNull(line);
            View cover = line;
            while (cover.getParent() instanceof View && ((View) cover.getParent()).getId() != android.R.id.content) {
                cover = (View) cover.getParent();
            }
            ViewGroup host = (ViewGroup) cover.getParent();
            for (int i = 0; i < host.getChildCount(); i++) {
                View beside = host.getChildAt(i);
                if (beside != cover) assertTrue("drawn after every view beside it", cover.getZ() > beside.getZ());
            }
            SurfaceView own = null;
            if (cover instanceof ViewGroup) {
                for (int i = 0; i < ((ViewGroup) cover).getChildCount(); i++) {
                    View child = ((ViewGroup) cover).getChildAt(i);
                    if (child instanceof SurfaceView) own = (SurfaceView) child;
                }
            }
            assertNotNull("the cover carries a surface of its own", own);
            int layer = ReflectionHelpers.getField(own, "mSubLayer");
            assertTrue("set on top of the window", layer > 0);
            assertFalse("never one of the window's videos", PictureInPicture.videoViews(decor).contains(own));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
            assertFalse("nor read for the next room's picture", read.contains(own));
            assertTrue("the next room's own video still is", read.contains(nextVideo));
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "pictures",
                    ReflectionHelpers.getStaticField(PictureInPicture.class, "PIXEL_COPY"));
        }
    }

    /** The next room's page sliding into {@code pager} after an arrow, its video with no picture yet. */
    private TextureView nextRoom(Activity activity, FrameLayout pager) {
        FrameLayout next = new FrameLayout(activity);
        TextureView nextVideo = new TextureView(activity);
        next.addView(nextVideo, new FrameLayout.LayoutParams(400, 700));
        pager.addView(next, new FrameLayout.LayoutParams(400, 700));
        relayout();
        return nextVideo;
    }

    /**
     * Stands in for the window's read of a video's picture: answers {@code picture[0]} and notes
     * each video read. Built by name so the tests compile against a build without the reader.
     */
    private static Object pictureReader(boolean[] picture, List<View> read) {
        try {
            Class<?> reader = Class.forName(PictureInPicture.class.getName() + "$PictureReader");
            java.lang.reflect.Method shows = Class.forName(PictureInPicture.class.getName() + "$Picture")
                    .getMethod("shows", boolean.class);
            shows.setAccessible(true);
            return Proxy.newProxyInstance(reader.getClassLoader(), new Class<?>[] {reader}, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "read":
                        read.add((View) args[0]);
                        shows.invoke(args[1], picture[0]);
                        return null;
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        return "picture reader";
                }
            });
        } catch (ReflectiveOperationException missing) {
            throw new AssertionError("no picture reader", missing);
        }
    }

    /** The window's "no picture yet" line, while it's attached. */
    private static View cover(View root) {
        if (root instanceof TextView && root.isAttachedToWindow()
                && "No picture from this LIVE yet".equals(((TextView) root).getText().toString())) {
            return root;
        }
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = cover(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * #554: a tap on a portrait LIVE's window once turned it sideways, 394x222, with the room
     * frozen in its middle: Android grew it to fit its buttons with a stale shape. The window is
     * asked back to the video's shape, through a nearby one, since Android ignores an ask within
     * 0.05 of the shape it thinks it has. Once per turn.
     */
    @Test public void aLiveWindowTurnedSidewaysForAPortraitLiveIsTurnedBack() {
        Settings.PICTURE_IN_PICTURE.save(true);
        ActivityController<LiveRoom> controller = Robolectric.buildActivity(LiveRoom.class).setup().visible();
        LiveRoom room = controller.get();
        try {
            FrameLayout content = new FrameLayout(room);
            content.addView(new TextureView(room), new FrameLayout.LayoutParams(394, 788));
            room.setContentView(content);
            // The layout pass the new content asked for, so it can't resize the window later.
            settle();
            View root = room.getWindow().getDecorView();
            layOut(root, 216, 432);
            room.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            PictureInPicture.onModeChanged(room, true);
            settle();
            assertEquals("asked once as it opens, so Android sizes it from its own shape",
                    List.of(new Rational(5, 8), new Rational(1, 2)), room.shapes);

            layOut(root, 394, 222);
            settle();
            assertEquals(List.of(new Rational(5, 8), new Rational(1, 2), new Rational(5, 8), new Rational(1, 2)),
                    room.shapes);
            layOut(root, 394, 220);
            settle();
            assertEquals("asked once while it stays sideways", 4, room.shapes.size());

            layOut(root, 216, 432);
            settle();
            layOut(root, 394, 222);
            settle();
            assertEquals("and again the next time", 6, room.shapes.size());
        } finally {
            PictureInPicture.liveWindowGone(room);
            controller.pause().stop().destroy();
        }
    }

    /**
     * #413: Android works out the sizes it keeps for a window, its normal one and the one a tap
     * grows it to, as the window's shape changes. A 9:16 window that opened at that shape kept the
     * ones for Android's 16:9 default, 394x222, so a tap turned it sideways. Once it's up, a
     * portrait window is asked for a nearby shape and then its own, and a landscape one isn't.
     */
    @Test public void aPortraitWindowIsAskedANearbyShapeAndItsOwnOnceItsUp() {
        Settings.PICTURE_IN_PICTURE.save(true);
        ActivityController<LiveRoom> controller = Robolectric.buildActivity(LiveRoom.class).setup().visible();
        LiveRoom window = controller.get();
        try {
            FrameLayout content = new FrameLayout(window);
            content.addView(new TextureView(window), new FrameLayout.LayoutParams(394, 788));
            window.setContentView(content);
            // The layout pass the new content asked for, so it can't resize the window later.
            settle();
            View root = window.getWindow().getDecorView();
            layOut(root, 216, 432);
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(window));
            window.enterPictureInPictureMode(new PictureInPictureParams.Builder().build());
            PictureInPicture.onModeChanged(window, true);
            assertEquals("the video's own shape as it opens", List.of(new Rational(1, 2)), window.shapes);
            settle();
            assertEquals(List.of(new Rational(1, 2), new Rational(5, 8), new Rational(1, 2)), window.shapes);
            PictureInPicture.onModeChanged(window, false);

            window.shapes.clear();
            content.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(788, 394));
            settle();
            layOut(root, 432, 216);
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<>(window));
            PictureInPicture.onModeChanged(window, true);
            settle();
            assertEquals("a landscape video's window keeps its shape", List.of(new Rational(2, 1)), window.shapes);
            PictureInPicture.onModeChanged(window, false);
        } finally {
            ReflectionHelpers.setStaticField(PictureInPicture.class, "opened", new WeakReference<Activity>(null));
            controller.pause().stop().destroy();
        }
    }

    /** A LIVE activity that keeps the window shapes it's asked for. */
    public static class LiveRoom extends Activity {
        final List<Rational> shapes = new ArrayList<>();

        @Override public void setPictureInPictureParams(PictureInPictureParams params) {
            Rational shape = ReflectionHelpers.getField(params, "mAspectRatio");
            if (shape != null) shapes.add(shape);
        }
    }

    private static void layOut(View root, int width, int height) {
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, width, height);
    }

    private void relayout() {
        decor.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 400, 800);
    }

    /** Runs what the LIVE window's checks left for later. */
    private static void settle() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    }

    /** A SurfaceView whose holder keeps the sizes asked of it, which Robolectric's doesn't. */
    private static final class LiveSurface extends SurfaceView {
        final SizedHolder holder = new SizedHolder(this);

        LiveSurface(Context context) {
            super(context);
        }

        @Override public SurfaceHolder getHolder() {
            return holder;
        }
    }

    /** A surface that follows its view's size until one is fixed, as a SurfaceView's does. */
    private static final class SizedHolder implements SurfaceHolder {
        private final View view;
        int[] fixed;
        int fixes;
        int followed;

        SizedHolder(View view) {
            this.view = view;
        }

        @Override public void setFixedSize(int width, int height) {
            fixed = new int[] {width, height};
            fixes++;
        }

        @Override public void setSizeFromLayout() {
            fixed = null;
            followed++;
        }

        @Override public Rect getSurfaceFrame() {
            return fixed != null ? new Rect(0, 0, fixed[0], fixed[1])
                    : new Rect(0, 0, view.getWidth(), view.getHeight());
        }

        @Override public void addCallback(Callback callback) {
        }

        @Override public void removeCallback(Callback callback) {
        }

        @Override public boolean isCreating() {
            return false;
        }

        @Override public void setType(int type) {
        }

        @Override public void setFormat(int format) {
        }

        @Override public void setKeepScreenOn(boolean screenOn) {
        }

        @Override public Canvas lockCanvas() {
            return null;
        }

        @Override public Canvas lockCanvas(Rect dirty) {
            return null;
        }

        @Override public void unlockCanvasAndPost(Canvas canvas) {
        }

        @Override public Surface getSurface() {
            return null;
        }
    }

    private static Intent sentBy(RemoteAction button) {
        return Shadows.shadowOf(button.getActionIntent()).getSavedIntent();
    }

    private static void setPaused(boolean value) {
        ReflectionHelpers.callStaticMethod(Setting.class, "setPausedForProcess",
                ClassParameter.from(boolean.class, value));
    }
}
