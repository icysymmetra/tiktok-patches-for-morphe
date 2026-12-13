/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.app.RemoteAction;
import android.content.Intent;
import android.os.Looper;
import android.os.Parcelable;
import android.service.chooser.ChooserAction;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import com.bytedance.android.live.base.model.user.User;
import com.bytedance.android.livesdkapi.depend.model.live.Room;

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
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * #554, #413: the LIVE's small window gets Share, which opens Android's share sheet with the
 * room's link over the window while it keeps playing, so sharing or saving a LIVE no longer
 * means going back to full screen. On Android 14 the sheet carries Record too, so there Share
 * takes Record's place between the arrows; below 14 Record keeps it. Nothing goes to TikTok.
 * These hold the button set to open the share sheet; the menu it opens by default is
 * LiveWindowMenuTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
@LooperMode(LooperMode.Mode.PAUSED)
public class LivePipShareTest {
    /** The LIVE activity of the arrows test, plus the room page TikTok's player has selected. */
    public static class ShareRoom extends LivePipArrowsTest.Room {
        Object current;

        public Object getCurrentFragment() { return current; }
    }

    /** One room page, as TikTok's pager holds it: its activity and its Room. */
    private static final class RoomPage {
        public Room room = new Room();
        private final Activity activity;

        RoomPage(Activity activity, String id, String host) {
            this.activity = activity;
            room.idStr = id;
            User owner = new User(7_000_000_001L, "Some Host");
            owner.username = host;
            room.owner = owner;
        }

        public Activity getActivity() { return activity; }
    }

    private ShareRoom room;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        SettingsStatus.liveControlsEnabled = true;
        SettingsStatus.pictureInPictureEnabled = true;
        Settings.RECORD_LIVE.save(true);
        Settings.PICTURE_IN_PICTURE.save(true);
        Settings.LIVE_WINDOW_SHARE.save(true);
        Settings.LIVE_WINDOW_SHARE_OPENS.save(LivePipRecord.OPENS_SHEET);
        room = Robolectric.buildActivity(ShareRoom.class).setup().get();
        room.current = new RoomPage(room, "7400000000000000001", "some.host");
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(room));
        ShadowToast.reset();
    }

    @After public void tearDown() {
        LiveRecordChip.holdForTests(null, false);
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirs", Collections.emptyList());
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirsOn", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shown", LivePipRecord.HIDDEN);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownRooms", LivePipRecord.NO_ARROWS);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownShare", false);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownMenu", false);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "receiver", null);
        SettingsStatus.liveControlsEnabled = false;
        SettingsStatus.pictureInPictureEnabled = false;
        Settings.RECORD_LIVE.save(Settings.RECORD_LIVE.defaultValue);
        Settings.PICTURE_IN_PICTURE.save(Settings.PICTURE_IN_PICTURE.defaultValue);
        Settings.LIVE_WINDOW_SHARE.save(Settings.LIVE_WINDOW_SHARE.defaultValue);
        Settings.LIVE_WINDOW_SHARE_OPENS.save(Settings.LIVE_WINDOW_SHARE_OPENS.defaultValue);
    }

    @Test public void withRecordOffShareTakesTheMiddleBetweenTheArrows() {
        Settings.RECORD_LIVE.save(false);
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Share", "Next LIVE"), titles(actions));
        assertEquals("Share this LIVE", ((RemoteAction) actions.get(1)).getContentDescription().toString());
        assertTrue(((RemoteAction) actions.get(1)).isEnabled());
    }

    @Test public void belowAndroid14RecordKeepsTheMiddleSinceTheSheetCantRecord() {
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Record", "Next LIVE"), titles(actions));
    }

    @Test public void withoutArrowsShareGoesAfterRecordWhileThereIsRoom() {
        Settings.PICTURE_IN_PICTURE.save(false);
        List<Object> one = tiktoks();
        LivePipRecord.addTo(one);
        assertEquals(List.of("Stop", "Record", "Share"), titles(one));

        // One spot left: below Android 14 Record keeps it.
        List<Object> two = tiktoks();
        two.add(LivePipRecord.button(room, LivePipRecord.STOP));
        LivePipRecord.addTo(two);
        assertEquals(List.of("Stop", "Stop", "Record"), titles(two));
    }

    @Test public void theLayoutGivesShareRecordsPlaceOnlyWhereTheSheetRecordsAndNeverAStopsPlace() {
        LivePipRecord.Rooms arrows = new LivePipRecord.Rooms(true, true, true);
        assertEquals(List.of(LivePipRecord.SLOT_PREVIOUS, LivePipRecord.SLOT_SHARE, LivePipRecord.SLOT_NEXT),
                LivePipRecord.layout(1, LivePipRecord.RECORD, 3, arrows, true, true));
        assertEquals(List.of(LivePipRecord.SLOT_PREVIOUS, LivePipRecord.SLOT_RECORD, LivePipRecord.SLOT_NEXT),
                LivePipRecord.layout(1, LivePipRecord.STOP, 3, arrows, true, true));
        assertEquals(List.of(LivePipRecord.SLOT_PREVIOUS, LivePipRecord.SLOT_RECORD, LivePipRecord.SLOT_NEXT),
                LivePipRecord.layout(1, LivePipRecord.SAVING, 3, arrows, true, true));
        assertEquals("a window with room for two keeps next",
                List.of(LivePipRecord.SLOT_SHARE, LivePipRecord.SLOT_NEXT),
                LivePipRecord.layout(1, LivePipRecord.HIDDEN, 2, arrows, true, false));
        assertEquals("one spot left and a sheet that records",
                List.of(0, 1, LivePipRecord.SLOT_SHARE),
                LivePipRecord.layout(2, LivePipRecord.RECORD, 3, LivePipRecord.NO_ARROWS, true, true));
        assertEquals("a full window stays TikTok's", List.of(0, 1, 2),
                LivePipRecord.layout(3, LivePipRecord.RECORD, 3, LivePipRecord.NO_ARROWS, true, true));
        assertFalse(LivePipRecord.ours(List.of(0, 1, 2)));
    }

    @Test public void pressingShareOpensTheShareSheetWithTheLiveInTheWindow() throws Exception {
        Settings.RECORD_LIVE.save(false);
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        PendingIntent share = ((RemoteAction) actions.get(1)).getActionIntent();
        assertTrue(LivePipRecord.fromTheButton(Shadows.shadowOf(share).getSavedIntent()));

        share.send();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertNotNull("Share opened nothing", sheet);
        assertEquals(Intent.ACTION_CHOOSER, sheet.getAction());
        assertTrue("its own task, so the window stays", (sheet.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        Intent send = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertEquals("text/plain", send.getType());
        assertEquals("https://www.tiktok.com/@some.host/live", send.getStringExtra(Intent.EXTRA_TEXT));
        assertNull("no Record in a sheet below Android 14",
                sheet.getParcelableArrayExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS));
        // Sharing leaves the room where it is.
        assertEquals(List.of(), room.pager.asked);
    }

    @Test @Config(sdk = 34)
    public void onAndroid14ShareTakesRecordsPlaceAndItsSheetRecordsTheWindowsLive() throws Exception {
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Share", "Next LIVE"), titles(actions));

        ((RemoteAction) actions.get(1)).getActionIntent().send();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertNotNull("Share opened nothing", sheet);
        Parcelable[] custom = sheet.getParcelableArrayExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS);
        assertNotNull("the sheet has no Record", custom);
        assertEquals(1, custom.length);
        ChooserAction record = (ChooserAction) custom[0];
        assertEquals("Record", record.getLabel().toString());
        Intent sent = Shadows.shadowOf(record.getAction()).getSavedIntent();
        assertEquals(LivePipRecord.ACTION, sent.getAction());
        assertTrue("the sheet's Record is the window's own", LivePipRecord.fromTheButton(sent));
    }

    @Test public void turningShareOnReachesAnOpenWindowAndAQuietTickSendsNothing() {
        Settings.LIVE_WINDOW_SHARE.save(false);
        Settings.RECORD_LIVE.save(false);
        RemoteAction theirs = LivePipRecord.button(room, LivePipRecord.STOP);
        LivePipRecord.addTo(new ArrayList<>(Collections.singletonList(theirs)));
        LivePipRecord.update(room);
        assertEquals(0, room.sent);

        Settings.LIVE_WINDOW_SHARE.save(true);
        LivePipRecord.update(room);
        assertEquals(1, room.sent);
        List<RemoteAction> sent = ReflectionHelpers.callInstanceMethod(room.last, "getActions");
        assertEquals(List.of("Previous LIVE", "Share", "Next LIVE"), titles(new ArrayList<>(sent)));
        LivePipRecord.update(room);
        assertEquals(1, room.sent);
    }

    @Test public void onlyTheShareButtonItselfOpensTheSheet() {
        assertFalse(LivePipRecord.fromTheButton(new Intent(LivePipRecord.ACTION_SHARE)));
        assertFalse(LivePipRecord.fromTheButton(new Intent(LivePipRecord.ACTION_SHARE)
                .putExtra(LivePipRecord.EXTRA_TOKEN, "guessed")));
        assertTrue(LivePipRecord.fromTheButton(Shadows.shadowOf(LivePipRecord.shareButton(room)
                .getActionIntent()).getSavedIntent()));
    }

    @Test public void shareWithNoRoomInTheWindowSaysToReopenTheLive() {
        room.current = null;
        LivePipRecord.addTo(tiktoks());
        LivePipRecord.onShare();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity());
        assertEquals("No LIVE found to share. Reopen the LIVE.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void theLinkIsTheHostsLiveAndAHostWithoutAUsernameHasNone() {
        RoomPage page = new RoomPage(room, "1", "some.host");
        assertEquals("https://www.tiktok.com/@some.host/live", LivePipRecord.liveLink(page.room));
        ((User) page.room.owner).username = null;
        assertNull(LivePipRecord.liveLink(page.room));
        assertNull(LivePipRecord.liveLink(null));
    }

    @Test public void theSheetGoesOutAsItsOwnTaskWithoutRecordWhenNothingCanBeRecorded() {
        Intent sheet = LivePipRecord.shareSheet(room, "https://www.tiktok.com/@a/live", LivePipRecord.HIDDEN);
        assertNull(sheet.getParcelableArrayExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS));
        assertTrue((sheet.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertTrue("TikTok takes a launch with no such flag for leaving, and shrinks the room (#554)",
                (sheet.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
    }

    /** TikTok's own button for the window, the one it hands over before setting them. */
    private List<Object> tiktoks() {
        return new ArrayList<>(Collections.singletonList(LivePipRecord.button(room, LivePipRecord.STOP)));
    }

    private static List<String> titles(List<Object> actions) {
        List<String> titles = new ArrayList<>();
        for (Object action : actions) titles.add(((RemoteAction) action).getTitle().toString());
        return titles;
    }
}
