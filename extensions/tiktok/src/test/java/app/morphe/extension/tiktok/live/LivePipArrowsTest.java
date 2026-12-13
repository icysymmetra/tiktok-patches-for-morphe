/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Looper;
import android.view.TextureView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.bytedance.android.livesdk.pip.PipVideoViewContainDialog;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.playback.PictureInPicture;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

/**
 * #413: TikTok's LIVE window had Record but no way to the next LIVE, while the feed's window has
 * arrows. With Keep watching in a small window on, previous and next sit either side of Record
 * (or of TikTok's own button), move TikTok's pager of rooms the way a swipe does, and dim at the
 * ends. A LIVE outside that pager gets none.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
@LooperMode(LooperMode.Mode.PAUSED)
public class LivePipArrowsTest {
    /** 47.9.3's pager of LIVE rooms, by the methods the window looks for. Its class name is renamed. */
    public static class RoomPager extends ViewGroup {
        int current;
        int count;
        final List<Integer> asked = new ArrayList<>();

        public RoomPager(Context context) {
            super(context);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        }

        public int getCurrentItem() { return current; }
        public void setCurrentItem(int item) { asked.add(item); current = item; }
        public void setCurrentItemWithDefaultVelocity(int item) { setCurrentItem(item); }
        public void setIsCanChangePage(boolean can) { }
        public Pages getAdapter() { return new Pages(count); }
    }

    /** Stands in for the pager's adapter: only its count is read. */
    public static class Pages {
        private final int count;
        Pages(int count) { this.count = count; }
        public int getCount() { return count; }
    }

    /** A LIVE activity holding the pager, keeping the params it was handed as Android's window would. */
    public static class Room extends Activity {
        RoomPager pager;
        PictureInPictureParams last;
        int sent;

        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            FrameLayout root = new FrameLayout(this);
            pager = new RoomPager(this);
            pager.count = 3;
            pager.current = 1;
            root.addView(pager);
            setContentView(root);
        }

        @Override public void setPictureInPictureParams(PictureInPictureParams params) {
            last = params;
            sent++;
        }

        @Override public int getMaxNumPictureInPictureActions() { return 3; }

        boolean inWindow;

        @Override public boolean isInPictureInPictureMode() { return inWindow; }

        /** Lays the activity out at {@code width} by {@code height} px, as Android does as the window opens or is resized. */
        void sized(int width, int height) {
            android.view.View decor = getWindow().getDecorView();
            decor.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, width, height);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        }
    }

    /** A LIVE activity whose current fragment is the room page it shows, as LivePlayActivity's is. */
    public static class PagedRoom extends Room {
        RoomPage current;

        public Object getCurrentFragment() { return current; }
    }

    /** A room page, holding its room and TikTok's window dialog as LivePlayFragment does. */
    public static class RoomPage {
        private final Activity activity;
        final com.bytedance.android.livesdkapi.depend.model.live.Room room =
                new com.bytedance.android.livesdkapi.depend.model.live.Room();
        final PipVideoViewContainDialog window = new PipVideoViewContainDialog();

        RoomPage(Activity activity, String id, boolean dialogUp) {
            this.activity = activity;
            room.idStr = id;
            window.showing = dialogUp;
        }

        public Activity getActivity() { return activity; }
    }

    private Room room;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        SettingsStatus.liveControlsEnabled = true;
        SettingsStatus.pictureInPictureEnabled = true;
        Settings.RECORD_LIVE.save(true);
        Settings.PICTURE_IN_PICTURE.save(true);
        room = Robolectric.buildActivity(Room.class).setup().get();
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(room));
    }

    @After public void tearDown() {
        LiveRecordChip.holdForTests(null, false);
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirs", Collections.emptyList());
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirsOn", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shown", LivePipRecord.HIDDEN);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownRooms", LivePipRecord.NO_ARROWS);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "receiver", null);
        SettingsStatus.liveControlsEnabled = false;
        SettingsStatus.pictureInPictureEnabled = false;
        Settings.RECORD_LIVE.save(Settings.RECORD_LIVE.defaultValue);
        Settings.PICTURE_IN_PICTURE.save(Settings.PICTURE_IN_PICTURE.defaultValue);
    }

    @Test public void recordSitsBetweenTheArrowsInPlaceOfTikToksButton() {
        RemoteAction theirs = LivePipRecord.button(room, LivePipRecord.STOP);
        List<Object> actions = new ArrayList<>(Collections.singletonList(theirs));
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Record", "Next LIVE"), titles(actions));
        assertTrue(((RemoteAction) actions.get(0)).isEnabled());
        assertTrue(((RemoteAction) actions.get(2)).isEnabled());
    }

    @Test public void withoutRecordTikToksButtonStaysInTheMiddleAndTheFirstRoomDimsPrevious() {
        Settings.RECORD_LIVE.save(false);
        room.pager.current = 0;
        RemoteAction theirs = LivePipRecord.button(room, LivePipRecord.STOP);
        List<Object> actions = new ArrayList<>(Collections.singletonList(theirs));
        LivePipRecord.addTo(actions);
        assertEquals(3, actions.size());
        assertSame(theirs, actions.get(1));
        assertFalse("nothing above the first LIVE", ((RemoteAction) actions.get(0)).isEnabled());
        assertTrue(((RemoteAction) actions.get(2)).isEnabled());
    }

    @Test public void withTheSmallWindowSwitchOffOrNoPagerTheWindowKeepsItsOldButtons() {
        Settings.PICTURE_IN_PICTURE.save(false);
        RemoteAction theirs = LivePipRecord.button(room, LivePipRecord.STOP);
        List<Object> actions = new ArrayList<>(Collections.singletonList(theirs));
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Stop", "Record"), titles(actions));

        Settings.PICTURE_IN_PICTURE.save(true);
        ((ViewGroup) room.pager.getParent()).removeView(room.pager);
        assertNull(LivePipRecord.pagerIn(room));
        assertEquals(LivePipRecord.NO_ARROWS, LivePipRecord.rooms(room));
    }

    @Test public void onlyTikToksLivePagerCountsAsOne() {
        assertTrue(LivePipRecord.isPager(RoomPager.class));
        assertFalse(LivePipRecord.isPager(FrameLayout.class));
        assertFalse(LivePipRecord.isPager(android.widget.ListView.class));
    }

    @Test public void nextMovesThePagerAndTheArrowsFollowTheNewRoom() {
        LivePipRecord.addTo(new ArrayList<>());
        LivePipRecord.onMove(1);
        assertEquals(List.of(2), room.pager.asked);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        List<RemoteAction> sent = ReflectionHelpers.callInstanceMethod(room.last, "getActions");
        assertEquals(List.of("Previous LIVE", "Record", "Next LIVE"), titlesOf(sent));
        assertTrue(sent.get(0).isEnabled());
        assertFalse("the last LIVE has none below it", sent.get(2).isEnabled());

        // Nothing below the last room: next does nothing.
        LivePipRecord.onMove(1);
        assertEquals(List.of(2), room.pager.asked);
        LivePipRecord.onMove(-1);
        assertEquals(List.of(2, 1), room.pager.asked);
    }

    /**
     * #554: after Next LIVE and Expand, the first room's window dialog stayed up over the new room
     * as a transparent window holding its last frame, until Back. TikTok takes the dialog down only
     * for the room the window grows back into, so a little after it grows back, the dialog of each
     * room the arrows moved off goes, once, the way that Back took it.
     */
    @Test public void growingBackAfterAnArrowTakesDownTheDialogTheLastRoomLeftUp() {
        PagedRoom paged = pagedRoom();
        try {
            RoomPage first = new RoomPage(paged, "1", true);
            RoomPage second = new RoomPage(paged, "2", false);
            paged.current = first;
            LivePipRecord.addTo(new ArrayList<>());
            paged.inWindow = true;
            LivePipRecord.onMove(1);
            assertEquals(List.of(2), paged.pager.asked);
            paged.current = second;
            idle(1000);
            assertEquals("nothing comes down while the window is small", 0, first.window.dismissed);

            paged.inWindow = false;
            PictureInPicture.onModeChanged(paged, false);
            assertEquals("not as the window grows", 0, first.window.dismissed);
            idle(LivePipRecord.LEFT_DIALOG_CHECKS_MS[0]);
            assertEquals(1, first.window.dismissed);
            assertFalse(first.window.showing);
            idle(3000);
            assertEquals("once", 1, first.window.dismissed);
            assertEquals("the room it grew back into has none to take down", 0, second.window.dismissed);
        } finally {
            LivePipRecord.forget(paged);
        }
    }

    /**
     * #554: the room the window grows back into keeps its dialog, which TikTok takes down itself,
     * and so does every room while the window is small again or can't tell which room it shows.
     */
    @Test public void theRoomItGrewBackIntoAndAWindowSmallAgainKeepTheirDialogs() {
        PagedRoom paged = pagedRoom();
        try {
            RoomPage first = new RoomPage(paged, "1", true);
            RoomPage second = new RoomPage(paged, "2", true);
            paged.current = first;
            LivePipRecord.addTo(new ArrayList<>());
            paged.inWindow = true;
            LivePipRecord.onMove(1);
            paged.current = second;
            LivePipRecord.onMove(-1);
            assertEquals(List.of(2, 1), paged.pager.asked);
            paged.current = first;
            idle(1000);

            paged.inWindow = false;
            PictureInPicture.onModeChanged(paged, false);
            paged.inWindow = true;
            idle(3000);
            assertEquals("small again before the first look", 0, second.window.dismissed);

            paged.inWindow = false;
            paged.current = null;
            PictureInPicture.onModeChanged(paged, false);
            idle(3000);
            assertEquals("no room it can tell it shows", 0, second.window.dismissed);

            paged.current = first;
            PictureInPicture.onModeChanged(paged, false);
            idle(3000);
            assertEquals("the room it grew back into is TikTok's to take down", 0, first.window.dismissed);
            assertTrue(first.window.showing);
            assertEquals(1, second.window.dismissed);
        } finally {
            LivePipRecord.forget(paged);
        }
    }

    private PagedRoom pagedRoom() {
        PagedRoom paged = Robolectric.buildActivity(PagedRoom.class).setup().get();
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(paged));
        return paged;
    }

    private static void idle(long ms) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    /**
     * #413: a portrait LIVE's window opens 108dp wide, and three buttons at 48dp each don't fit
     * it. A tap then had Android grow the window to fit them, sideways (394x222 on the emulator),
     * until the room was turned upright again. As the window takes its size it gets two, Record
     * and Next, and three come back once it's wide enough for them.
     */
    @Test public void aLiveWindowTooNarrowForThreeButtonsGetsTwoUntilItsWideEnough() {
        try {
            RemoteAction theirs = LivePipRecord.button(room, LivePipRecord.STOP);
            List<Object> actions = new ArrayList<>(Collections.singletonList(theirs));
            LivePipRecord.addTo(actions);
            assertEquals(List.of("Previous LIVE", "Record", "Next LIVE"), titles(actions));

            room.inWindow = true;
            room.sized(108, 216);
            assertEquals(List.of("Record", "Next LIVE"), sentTitles());

            room.sized(300, 600);
            assertEquals(List.of("Previous LIVE", "Record", "Next LIVE"), sentTitles());
        } finally {
            LivePipRecord.forget(room);
        }
    }

    /**
     * #413: in that narrow window Hushfeed's menu sits beside Next in the middle's place, and
     * Previous LIVE moves into the menu, which goes up a room the way the arrow does.
     */
    @Test public void inANarrowWindowTheMenuCarriesPreviousLive() {
        Settings.LIVE_WINDOW_SHARE.save(true);
        try {
            LivePipRecord.addTo(new ArrayList<>(Collections.singletonList(LivePipRecord.button(room, LivePipRecord.STOP))));
            room.inWindow = true;
            room.sized(108, 216);
            assertEquals(List.of("Metra menu", "Next LIVE"), sentTitles());
            List<LiveWindowMenu.Row> rows = LiveWindowMenu.rows(new Object(), LivePipRecord.HIDDEN, false, null);
            assertEquals(1, rows.size());
            assertEquals("Previous LIVE", rows.get(0).label);
            assertTrue("there's a room above this one", rows.get(0).enabled);
            LiveWindowMenu.act(room, null, rows.get(0));
            assertEquals("the menu's Previous goes up a room", List.of(0), room.pager.asked);

            room.sized(300, 600);
            assertEquals(List.of("Previous LIVE", "Metra menu", "Next LIVE"), sentTitles());
            assertTrue("Previous has its own button again",
                    LiveWindowMenu.rows(new Object(), LivePipRecord.HIDDEN, false, null).isEmpty());
        } finally {
            LivePipRecord.forget(room);
            Settings.LIVE_WINDOW_SHARE.save(Settings.LIVE_WINDOW_SHARE.defaultValue);
        }
    }

    /**
     * #413: a tap on the narrow window grew it sideways until it was turned upright again, and its
     * buttons were laid out again for that passing width: three in a window with room for two, so
     * it showed Previous LIVE dimmed and the menu, and Next was gone. Around a portrait LIVE the
     * window counts at the width it has upright, so its buttons stay as they were.
     */
    @Test public void aNarrowWindowPassingThroughSidewaysKeepsItsButtons() {
        Settings.LIVE_WINDOW_SHARE.save(true);
        try {
            ((FrameLayout) room.pager.getParent()).addView(new TextureView(room), new FrameLayout.LayoutParams(108, 216));
            // The layout pass the new view asked for, so it can't put the window back later.
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
            LivePipRecord.addTo(new ArrayList<>(Collections.singletonList(LivePipRecord.button(room, LivePipRecord.STOP))));
            room.inWindow = true;
            room.sized(108, 216);
            assertEquals(List.of("Metra menu", "Next LIVE"), sentTitles());
            int sent = room.sent;

            room.sized(216, 108);
            assertEquals(List.of("Metra menu", "Next LIVE"), sentTitles());
            assertEquals("nothing new to send", sent, room.sent);
            room.sized(108, 216);
            assertEquals(sent, room.sent);
        } finally {
            LivePipRecord.forget(room);
            Settings.LIVE_WINDOW_SHARE.save(Settings.LIVE_WINDOW_SHARE.defaultValue);
        }
    }

    /**
     * #413: with Keep watching in a small window off, Home leaves a LIVE with no window, so the
     * LIVE window's Share row and the choice under it wait for that switch in the settings screen,
     * as its other rows do. A build without the small window patch leaves the window to TikTok.
     */
    @Test public void theLiveWindowsShareRowsWaitForKeepWatching() {
        try {
            Settings.LIVE_WINDOW_SHARE.save(true);
            assertTrue(Settings.LIVE_WINDOW_SHARE.isAvailable());
            assertTrue(Settings.LIVE_WINDOW_SHARE_OPENS.isAvailable());

            Settings.PICTURE_IN_PICTURE.save(false);
            assertFalse(Settings.LIVE_WINDOW_SHARE.isAvailable());
            assertEquals(List.of(Settings.PICTURE_IN_PICTURE), Settings.LIVE_WINDOW_SHARE.getParentSettings());
            assertFalse("its choice waits for both", Settings.LIVE_WINDOW_SHARE_OPENS.isAvailable());
            assertEquals(List.of(Settings.PICTURE_IN_PICTURE, Settings.LIVE_WINDOW_SHARE),
                    Settings.LIVE_WINDOW_SHARE_OPENS.getParentSettings());

            Settings.PICTURE_IN_PICTURE.save(true);
            Settings.LIVE_WINDOW_SHARE.save(false);
            assertFalse(Settings.LIVE_WINDOW_SHARE_OPENS.isAvailable());

            SettingsStatus.pictureInPictureEnabled = false;
            Settings.PICTURE_IN_PICTURE.save(false);
            Settings.LIVE_WINDOW_SHARE.save(true);
            assertTrue(Settings.LIVE_WINDOW_SHARE.isAvailable());
            assertTrue(Settings.LIVE_WINDOW_SHARE.getParentSettings().isEmpty());
            assertTrue(Settings.LIVE_WINDOW_SHARE_OPENS.isAvailable());
        } finally {
            Settings.LIVE_WINDOW_SHARE.save(Settings.LIVE_WINDOW_SHARE.defaultValue);
        }
    }

    private List<String> sentTitles() {
        assertTrue("the window's buttons were set", room.last != null);
        List<RemoteAction> sent = ReflectionHelpers.callInstanceMethod(room.last, "getActions");
        return titlesOf(sent);
    }

    @Test public void onlyTheArrowsThemselvesCanChangeTheRoom() {
        Intent next = Shadows.shadowOf(LivePipRecord.arrow(room, LivePipRecord.ACTION_NEXT, true)
                .getActionIntent()).getSavedIntent();
        Intent previous = Shadows.shadowOf(LivePipRecord.arrow(room, LivePipRecord.ACTION_PREVIOUS, true)
                .getActionIntent()).getSavedIntent();
        assertTrue(LivePipRecord.fromTheButton(next));
        assertTrue(LivePipRecord.fromTheButton(previous));
        assertEquals(LivePipRecord.ACTION_NEXT, next.getAction());
        assertFalse(LivePipRecord.fromTheButton(new Intent(LivePipRecord.ACTION_NEXT)));
        assertFalse(LivePipRecord.fromTheButton(new Intent(LivePipRecord.ACTION_NEXT)
                .putExtra(LivePipRecord.EXTRA_TOKEN, "guessed")));
    }

    private static List<String> titles(List<Object> actions) {
        List<String> titles = new ArrayList<>();
        for (Object action : actions) titles.add(((RemoteAction) action).getTitle().toString());
        return titles;
    }

    private static List<String> titlesOf(List<RemoteAction> actions) {
        return titles(new ArrayList<>(actions));
    }
}
