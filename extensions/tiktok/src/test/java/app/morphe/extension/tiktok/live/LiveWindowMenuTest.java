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
import android.app.Dialog;
import android.app.PendingIntent;
import android.app.RemoteAction;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.blockauthor.CurrentVideoAuthor;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.wellbeing.SessionPlaybackHold;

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
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * #413: the button in a LIVE's small window opens Hushfeed's menu by default, in a task of its
 * own so the window keeps playing: the room's stream qualities (a tap switches the player), Record
 * or Stop, Copy username, Share, and the recording quality (a tap saves it). It always carries
 * Record, so it takes Record's place between the arrows on every Android version.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
@LooperMode(LooperMode.Mode.PAUSED)
public class LiveWindowMenuTest {
    /** One of TikTok's quality rows: its name and its key. */
    public static final class Quality {
        public String name;
        public String sdkKey;

        Quality(String sdkKey, String name) {
            this.sdkKey = sdkKey;
            this.name = name;
        }
    }

    public static final class Options {
        public List<Object> qualityList = new ArrayList<>();
    }

    public static final class PullData {
        public String streamData;
        public Options options = new Options();
    }

    public static final class Core {
        public PullData pullData = new PullData();
    }

    public static final class StreamUrl {
        public Core liveCoreSDKData = new Core();
    }

    /** A room with TikTok's stream fields, the path its quality list and stream data sit on. */
    public static class QualityRoom extends Room {
        public StreamUrl streamUrl = new StreamUrl();
    }

    /** One room page, as TikTok's pager holds it. */
    public static final class Page {
        public Room room;
        private final Activity activity;

        Page(Activity activity, Room room) {
            this.activity = activity;
            this.room = room;
        }

        public Activity getActivity() { return activity; }
    }

    /** Stands in for TikTok's LIVE player, by the two methods the menu calls. */
    public static final class Player {
        final List<String> switched = new ArrayList<>();
        String current;

        public String getCurrentResolution() { return current; }

        public void switchResolution(String key) {
            switched.add(key);
            current = key;
        }
    }

    private LivePipShareTest.ShareRoom activity;
    private QualityRoom room;
    private Player player;
    private boolean advancedDownloads;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        advancedDownloads = SettingsStatus.advancedDownloadsEnabled;
        SettingsStatus.advancedDownloadsEnabled = false;
        ReflectionHelpers.callStaticMethod(CurrentVideoAuthor.class, "resetForTests");
        SettingsStatus.liveControlsEnabled = true;
        SettingsStatus.pictureInPictureEnabled = true;
        Settings.RECORD_LIVE.save(true);
        Settings.PICTURE_IN_PICTURE.save(true);
        Settings.LIVE_WINDOW_SHARE.save(true);
        activity = Robolectric.buildActivity(LivePipShareTest.ShareRoom.class).setup().get();
        room = new QualityRoom();
        room.idStr = "7400000000000000001";
        User owner = new User(7_000_000_001L, "Some Host");
        owner.username = "some.host";
        room.owner = owner;
        PullData pull = room.streamUrl.liveCoreSDKData.pullData;
        pull.streamData = "{\"data\":{\"origin\":{},\"hd\":{},\"ld\":{},\"ao\":{}}}";
        pull.options.qualityList.add(new Quality("origin", "Original"));
        pull.options.qualityList.add(new Quality("hd", "720p"));
        // TikTok lists it, but this stream doesn't carry it.
        pull.options.qualityList.add(new Quality("sd", "540p"));
        pull.options.qualityList.add(new Quality("ld", "360p"));
        activity.current = new Page(activity, room);
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(activity));
        player = new Player();
        player.current = "hd";
        LiveWindowMenu.playerForTests = player;
        LiveWindowMenu.resetForTests();
        ShadowToast.reset();
    }

    @After public void tearDown() {
        LiveWindowMenu.playerForTests = null;
        LiveWindowMenu.resetForTests();
        LiveRecordChip.holdForTests(null, false);
        ReflectionHelpers.setStaticField(LiveRecordChip.class, "host", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirs", Collections.emptyList());
        ReflectionHelpers.setStaticField(LivePipRecord.class, "theirsOn", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shown", LivePipRecord.HIDDEN);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownRooms", LivePipRecord.NO_ARROWS);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownShare", false);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "shownMenu", false);
        ReflectionHelpers.setStaticField(LivePipRecord.class, "receiver", null);
        ReflectionHelpers.setStaticField(LiveControls.class, "lastQualityPick", null);
        ReflectionHelpers.setStaticField(LiveControls.class, "pickThisRun", null);
        ReflectionHelpers.setStaticField(LiveAudioOnly.class, "pickerRoom", new WeakReference<>(null));
        ReflectionHelpers.setStaticField(LiveAudioOnly.class, "audioOnlyRoom", new WeakReference<>(null));
        SettingsStatus.liveControlsEnabled = false;
        SettingsStatus.pictureInPictureEnabled = false;
        Settings.RECORD_LIVE.save(Settings.RECORD_LIVE.defaultValue);
        Settings.PICTURE_IN_PICTURE.save(Settings.PICTURE_IN_PICTURE.defaultValue);
        Settings.LIVE_WINDOW_SHARE.save(Settings.LIVE_WINDOW_SHARE.defaultValue);
        Settings.LIVE_WINDOW_SHARE_OPENS.save(Settings.LIVE_WINDOW_SHARE_OPENS.defaultValue);
        Settings.LIVE_RECORD_QUALITY.save(Settings.LIVE_RECORD_QUALITY.defaultValue);
        Settings.LIVE_AUDIO_ONLY.save(Settings.LIVE_AUDIO_ONLY.defaultValue);
        Settings.OFFER_LIVE_QUALITY.save(Settings.OFFER_LIVE_QUALITY.defaultValue);
        Settings.REMEMBER_LIVE_QUALITY.save(Settings.REMEMBER_LIVE_QUALITY.defaultValue);
        Settings.REMEMBERED_LIVE_QUALITY.save(Settings.REMEMBERED_LIVE_QUALITY.defaultValue);
        ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "current", null);
        ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", null);
        ReflectionHelpers.callStaticMethod(CurrentVideoAuthor.class, "resetForTests");
        Settings.PICTURE_IN_PICTURE_MENU.save(Settings.PICTURE_IN_PICTURE_MENU.defaultValue);
        BaseSettings.SANITIZE_SHARING_LINKS.resetToDefault();
        SettingsStatus.advancedDownloadsEnabled = advancedDownloads;
    }

    /** A feed video's author, by the field TikTok's model has. */
    public static final class Author {
        public String uniqueId;

        Author(String uniqueId) {
            this.uniqueId = uniqueId;
        }
    }

    /** A feed video, by the fields the window's menu reads. */
    public static final class Post {
        public String aid;
        public Author author;
        public String shareUrl;

        Post(String aid, String username, String shareUrl) {
            this.aid = aid;
            this.author = new Author(username);
            this.shareUrl = shareUrl;
        }
    }

    /** TikTok's feed player, whose video is whichever one the window shows now. */
    public static final class FeedPlayer {
        final Post[] posts;
        int at;

        FeedPlayer(Post... posts) {
            this.posts = posts;
        }
    }

    /** #413: a video's small window has its own rows, each on the video the window plays. */
    @Test public void aVideosWindowShowsSaveCopyShareAndPreviousWhenItTookThatButton() {
        assertEquals(List.of("Save video", "Copy username", "Share"),
                names(LiveWindowMenu.feedRows(true, false, false)));
        assertEquals(List.of("Copy username", "Share", "Previous video"),
                names(LiveWindowMenu.feedRows(false, true, false)));
    }

    /**
     * #413: a window too narrow for three buttons leads with the menu button, so the menu carries
     * Next as well as Previous, after the rest, in the order the window's arrows go.
     */
    @Test public void aNarrowWindowsMenuCarriesPreviousAndNext() {
        List<LiveWindowMenu.Row> rows = LiveWindowMenu.feedRows(true, true, true);
        assertEquals(List.of("Save video", "Copy username", "Share", "Previous video", "Next video"), names(rows));
        assertEquals(LiveWindowMenu.PREVIOUS, rows.get(3).kind);
        assertEquals(LiveWindowMenu.NEXT, rows.get(4).kind);
    }

    /**
     * #413: the window can move on to another video while its menu is up, so a row acts on the
     * video playing there when it's tapped, not the one that played when the menu opened.
     */
    @Test public void aVideoRowActsOnTheVideoPlayingWhenItsTappedNotWhenTheMenuOpened() throws Exception {
        FeedPlayer feed = new FeedPlayer(new Post("1", "first.user", null), new Post("2", "second.user", null));
        playing(feed);
        LiveWindowMenuActivity menu = Robolectric.buildActivity(LiveWindowMenuActivity.class,
                LiveWindowMenuActivity.feedIntent(RuntimeEnvironment.getApplication())).setup().get();
        assertFalse("the menu found the window's video", menu.isFinishing());
        assertEquals(List.of("Copy username", "Share"), names(menu.rows()));

        feed.at = 1;
        tagged(menu.getWindow().getDecorView(), LiveWindowMenu.COPY_POST).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the menu stays open after a tap", menu.isFinishing());
        ClipboardManager clipboard = (ClipboardManager) RuntimeEnvironment.getApplication()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals("second.user", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        assertEquals("Username copied", ShadowToast.getTextOfLatestToast());

        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), null, feedRow(LiveWindowMenu.SHARE_POST));
        Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        Intent send = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals("https://www.tiktok.com/@second.user/video/2", send.getStringExtra(Intent.EXTRA_TEXT));
    }

    /** #413: Share sends the post's link the way every shared link goes, so Clean up shared links applies. */
    @Test public void aVideoShareSendsThePostsLinkCleanedUp() throws Exception {
        BaseSettings.SANITIZE_SHARING_LINKS.save(true);
        playing(new FeedPlayer(new Post("3", "third.user",
                "https://www.tiktok.com/@third.user/video/3?u_code=abc&share_app_id=1233")));
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), null, feedRow(LiveWindowMenu.SHARE_POST));
        Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, sheet.getAction());
        assertTrue((sheet.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        Intent send = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals("https://www.tiktok.com/@third.user/video/3", send.getStringExtra(Intent.EXTRA_TEXT));
    }

    /** #413: with no video in the window, the rows say so rather than doing nothing. */
    @Test public void withNoVideoInTheWindowTheMenuClosesAndTheRowsSaySo() {
        LiveWindowMenuActivity menu = Robolectric.buildActivity(LiveWindowMenuActivity.class,
                LiveWindowMenuActivity.feedIntent(RuntimeEnvironment.getApplication())).setup().get();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(menu.isFinishing());
        assertEquals("No video selected. Open a video first.", ShadowToast.getTextOfLatestToast());

        for (int kind : new int[] {LiveWindowMenu.SAVE, LiveWindowMenu.COPY_POST, LiveWindowMenu.SHARE_POST}) {
            ShadowToast.reset();
            LiveWindowMenu.act(RuntimeEnvironment.getApplication(), null, feedRow(kind));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("row " + kind, "No video selected. Open a video first.", ShadowToast.getTextOfLatestToast());
        }
        assertNull(Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity());
    }

    /** #413: Save video shows only where Hushfeed's downloads are in the build. */
    @Test public void theVideoMenuOffersSaveOnlyWithDownloadsInTheBuild() throws Exception {
        playing(new FeedPlayer(new Post("4", "fourth.user", null)));
        SettingsStatus.advancedDownloadsEnabled = true;
        LiveWindowMenuActivity menu = Robolectric.buildActivity(LiveWindowMenuActivity.class,
                LiveWindowMenuActivity.feedIntent(RuntimeEnvironment.getApplication())).setup().get();
        assertEquals(List.of("Save video", "Copy username", "Share"), names(menu.rows()));
    }

    /** Has the window's hold see {@code feed} as the player reporting progress. */
    private static void playing(FeedPlayer feed) throws Exception {
        Class<?> controls = Class.forName(SessionPlaybackHold.class.getName() + "$NativeControls");
        Object fake = Proxy.newProxyInstance(controls.getClassLoader(), new Class<?>[] {controls},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "currentAweme": return ((FeedPlayer) args[0]).posts[((FeedPlayer) args[0]).at];
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "toString": return "fake controls";
                        default: return null;
                    }
                });
        ReflectionHelpers.setStaticField(SessionPlaybackHold.class, "nativeForTests", fake);
        SessionPlaybackHold.onPlayerProgress(feed, feed.posts[feed.at].aid);
    }

    private static LiveWindowMenu.Row feedRow(int kind) {
        return new LiveWindowMenu.Row(kind, "row", null, null, false, true);
    }

    @Test public void theMenuIsTheDefaultAndTakesRecordsPlaceBetweenTheArrowsBelowAndroid14() {
        assertEquals("menu", Settings.LIVE_WINDOW_SHARE_OPENS.defaultValue);
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Metra menu", "Next LIVE"), titles(actions));
        assertTrue(((RemoteAction) actions.get(1)).isEnabled());

        // A recording's Stop keeps its place, as it does with the share sheet.
        assertEquals(List.of(LivePipRecord.SLOT_PREVIOUS, LivePipRecord.SLOT_RECORD, LivePipRecord.SLOT_NEXT),
                LivePipRecord.layout(1, LivePipRecord.STOP, 3, new LivePipRecord.Rooms(true, true, true), true,
                        LivePipRecord.sheetRecords(LivePipRecord.STOP)));
    }

    @Test public void pressingTheButtonOpensTheMenuInATaskOfItsOwnAndTheRoomStays() throws Exception {
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        PendingIntent button = ((RemoteAction) actions.get(1)).getActionIntent();
        assertTrue(LivePipRecord.fromTheButton(Shadows.shadowOf(button).getSavedIntent()));

        button.send();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Intent opened = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertNotNull("the button opened nothing", opened);
        assertEquals(LiveWindowMenuActivity.class.getName(), opened.getComponent().getClassName());
        assertTrue("its own task, so the window stays", (opened.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertEquals(List.of(), activity.pager.asked);
    }

    @Test public void theShareSheetChoiceStillOpensTheSheet() {
        Settings.LIVE_WINDOW_SHARE_OPENS.save(LivePipRecord.OPENS_SHEET);
        Settings.RECORD_LIVE.save(false);
        List<Object> actions = tiktoks();
        LivePipRecord.addTo(actions);
        assertEquals(List.of("Previous LIVE", "Share", "Next LIVE"), titles(actions));
        LivePipRecord.onShare();
        Intent opened = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, opened.getAction());
    }

    @Test public void switchingTheChoiceReachesAnOpenWindow() {
        Settings.LIVE_WINDOW_SHARE_OPENS.save(LivePipRecord.OPENS_SHEET);
        Settings.RECORD_LIVE.save(false);
        LivePipRecord.addTo(tiktoks());
        Settings.LIVE_WINDOW_SHARE_OPENS.save("menu");
        LivePipRecord.update(activity);
        assertEquals(1, activity.sent);
        List<RemoteAction> sent = ReflectionHelpers.callInstanceMethod(activity.last, "getActions");
        assertEquals(List.of("Previous LIVE", "Metra menu", "Next LIVE"), titles(new ArrayList<>(sent)));
    }

    /**
     * #413: changing what the button opens while a window is up gives that window the new button
     * by itself, its icon included. It kept the three dots until the window was opened again.
     */
    @Test public void changingWhatTheButtonOpensRefreshesAnOpenWindowByItself() {
        Settings.RECORD_LIVE.save(false);
        LivePipRecord.addTo(tiktoks());
        assertEquals(0, activity.sent);

        Settings.LIVE_WINDOW_SHARE_OPENS.save(LivePipRecord.OPENS_SHEET);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the window got its new buttons", 1, activity.sent);
        List<RemoteAction> sheet = ReflectionHelpers.callInstanceMethod(activity.last, "getActions");
        assertEquals(List.of("Previous LIVE", "Share", "Next LIVE"), titles(new ArrayList<>(sheet)));

        Settings.LIVE_WINDOW_SHARE_OPENS.save("menu");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, activity.sent);
        List<RemoteAction> menu = ReflectionHelpers.callInstanceMethod(activity.last, "getActions");
        assertEquals(List.of("Previous LIVE", "Metra menu", "Next LIVE"), titles(new ArrayList<>(menu)));
    }

    @Test public void theButtonWithNoRoomInTheWindowSaysToReopenTheLive() {
        activity.current = null;
        LivePipRecord.addTo(tiktoks());
        LivePipRecord.onShare();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity());
        assertEquals("No LIVE found. Reopen the LIVE.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void theRowsAreTheStreamQualitiesThenRecordCopyShareAndTheRecordingQualities() {
        assertEquals(List.of("# Stream quality", "Original", "720p *", "360p", "Record",
                        "Copy username @some.host", "Share", "# Recording quality", "Same as the room *", "Highest",
                        "Lowest", "Original", "1080p", "720p", "540p", "360p"),
                names(LiveWindowMenu.rows(room, LivePipRecord.RECORD, true, "hd")));

        // Audio only comes last while its switch is on and the stream has it.
        Settings.LIVE_AUDIO_ONLY.save(true);
        Settings.LIVE_RECORD_QUALITY.save("sd");
        List<String> rows = names(LiveWindowMenu.rows(room, LivePipRecord.STOP, true, "ao"));
        assertEquals(List.of("# Stream quality", "Original", "720p", "360p", "Audio only *", "Stop"),
                rows.subList(0, 6));
        assertTrue(rows.contains("540p *"));
    }

    /**
     * #413: with the player on auto, the emulator's menu marked no stream quality at all. Auto is
     * marked, first, and a tap on it closes the menu and switches nothing. #554: once another
     * quality was picked, Auto was gone from the list for good; it stays, unmarked.
     */
    @Test public void aStreamOnAutoShowsAutoMarked() {
        List<LiveWindowMenu.Row> rows = LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, "auto");
        assertEquals(List.of("# Stream quality", "Auto *", "Original", "720p", "360p"), names(rows).subList(0, 5));
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, rows.get(1));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5));
        assertEquals(List.of(), player.switched);
        assertNull(ShadowToast.getTextOfLatestToast());
        assertEquals("one the player names is marked, and Auto stays a choice",
                List.of("# Stream quality", "Auto", "Original", "720p *", "360p"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, "hd")).subList(0, 5));
    }

    /**
     * #554: after picking a quality there was no way back to Auto. A tap on Auto switches the
     * player back to it, says so, and keeps Auto as the pick, so the next room starts at TikTok's
     * own choice.
     */
    @Test public void aTapOnAutoAfterAPickGoesBackToAuto() {
        Settings.OFFER_LIVE_QUALITY.save(true);
        Settings.REMEMBER_LIVE_QUALITY.save(true);
        LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, "auto");
        Context app = RuntimeEnvironment.getApplication();
        LiveWindowMenu.act(app, room, row(LiveWindowMenu.QUALITY, "ld"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("ld", Settings.REMEMBERED_LIVE_QUALITY.get());

        List<LiveWindowMenu.Row> rows = LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, LiveWindowMenu.playing(player));
        assertEquals(List.of("# Stream quality", "Auto", "Original", "720p", "360p *"), names(rows).subList(0, 5));
        LiveWindowMenu.act(app, room, rows.get(1));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(List.of("ld", "auto"), player.switched);
        assertEquals("Switched to Auto", ShadowToast.getTextOfLatestToast());
        assertEquals("auto", LiveControls.lastQualityPick());
        assertEquals("auto", Settings.REMEMBERED_LIVE_QUALITY.get());
        assertEquals(List.of("# Stream quality", "Auto *", "Original", "720p", "360p"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, LiveWindowMenu.playing(player))).subList(0, 5));
    }

    /** #554: a room whose list offers Auto shows it under TikTok's name before anything was picked. */
    @Test public void aListThatOffersAutoShowsItBeforeAnyPick() {
        room.streamUrl.liveCoreSDKData.pullData.options.qualityList.add(0, new Quality("auto", "Automatic"));
        assertEquals(List.of("# Stream quality", "Automatic", "Original", "720p *", "360p"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, "hd")).subList(0, 5));
        Room other = new QualityRoom();
        other.idStr = "7400000000000000002";
        assertFalse("never seen on Auto and not listed", names(LiveWindowMenu.rows(other, LivePipRecord.HIDDEN,
                true, "hd")).contains("Auto"));
    }

    /**
     * #413: with the menu up, the emulator's LIVE window sat over the right half of six rows. The
     * sheet sits above or below the window, wherever it is, and follows it when it moves.
     */
    @Test @Config(qualifiers = "+w360dp-h800dp-xhdpi")
    public void theLiveMenuKeepsItsRowsClearOfTheWindow() {
        LivePipRecord.addTo(tiktoks());
        // The enlarged window where it sat over the menu, its default size there, and moved up.
        menuClearOf(Robolectric.buildActivity(LiveWindowMenuActivity.class), new Rect(400, 944, 688, 1520),
                new Rect(472, 1088, 688, 1520), new Rect(32, 96, 320, 672));
    }

    /** #413: the video window, upright or as Android turned it sideways, sat over Share and Previous. */
    @Test @Config(qualifiers = "+w360dp-h800dp-xhdpi")
    public void theVideoMenuKeepsItsRowsClearOfTheWindow() throws Exception {
        // The window's hold keeps its player weakly, as TikTok owns it, so the test holds it here.
        FeedPlayer feed = new FeedPlayer(new Post("1", "first.user", null));
        playing(feed);
        Settings.PICTURE_IN_PICTURE_MENU.save(true);
        menuClearOf(Robolectric.buildActivity(LiveWindowMenuActivity.class,
                        LiveWindowMenuActivity.feedIntent(RuntimeEnvironment.getApplication())),
                new Rect(467, 1127, 688, 1520), new Rect(294, 1298, 688, 1520), new Rect(32, 96, 253, 489));
        assertEquals("the window kept its video", 0, feed.at);
    }

    /** Opens the menu and moves the window to each of {@code windows}, the menu's rows clear of it each time. */
    private static void menuClearOf(org.robolectric.android.controller.ActivityController<LiveWindowMenuActivity> opening,
                                    Rect... windows) {
        ReflectionHelpers.setStaticField(LiveWindowMenuActivity.class, "windowForTests", windows[0]);
        try {
            LiveWindowMenuActivity menu = opening.setup().visible().get();
            assertFalse("the menu closed, saying " + ShadowToast.getTextOfLatestToast(), menu.isFinishing());
            for (Rect window : windows) {
                ReflectionHelpers.setStaticField(LiveWindowMenuActivity.class, "windowForTests", window);
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300));
                View sheet = first(menu.getWindow().getDecorView(), ScrollView.class);
                assertNotNull(sheet);
                int[] at = new int[2];
                sheet.getLocationOnScreen(at);
                Rect shown = new Rect(at[0], at[1], at[0] + sheet.getWidth(), at[1] + sheet.getHeight());
                assertFalse("the sheet at " + shown + " is under the window at " + window,
                        Rect.intersects(shown, window));
                int rows = ((ViewGroup) sheet).getChildAt(0).getHeight();
                assertTrue("the sheet at " + shown + " has room for rows", shown.height() >= Math.min(rows, 300));
            }
        } finally {
            ReflectionHelpers.setStaticField(LiveWindowMenuActivity.class, "windowForTests", null);
        }
    }

    private static View first(View view, Class<?> type) {
        if (type.isInstance(view)) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = first(group.getChildAt(i), type);
            if (found != null) return found;
        }
        return null;
    }

    @Test public void withoutAPlayerOrAStreamRecordingTheMenuKeepsWhatStillWorks() {
        assertEquals(List.of("Copy username @some.host", "Share"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, false, null)));
        List<LiveWindowMenu.Row> saving = LiveWindowMenu.rows(room, LivePipRecord.SAVING, false, null);
        assertEquals("Saving the recording", saving.get(0).label);
        assertFalse("a recording being saved can't be pressed", saving.get(0).enabled);
        assertEquals(List.of(), LiveWindowMenu.rows(null, LivePipRecord.RECORD, true, "hd"));
    }

    @Test public void aRoomWhoseListCantBeReadOffersItsStreamsKeys() {
        room.streamUrl.liveCoreSDKData.pullData.options = null;
        assertEquals(List.of("# Stream quality", "Original", "720p *", "360p"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true, "hd")).subList(0, 4));
    }

    @Test public void aQualityTapSwitchesThePlayersStreamAndCountsAsAPick() {
        Context app = RuntimeEnvironment.getApplication();
        LiveWindowMenu.act(app, room, row(LiveWindowMenu.QUALITY, "ld"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(List.of("ld"), player.switched);
        assertEquals("ld", LiveControls.lastQualityPick());
        assertEquals("Switched to 360p", ShadowToast.getTextOfLatestToast());
        assertEquals("ld", LiveWindowMenu.playing(player));
    }

    /** The callback TikTok's quality picker hands the player: told whether the switch worked. */
    public interface SwitchAnswer {
        void answered(boolean worked);
    }

    /**
     * Stands in for TikTok's LIVE player with the switch call that reports back, the one its
     * picker makes. It can answer yes, no or nothing, and the stream can take the switch or not,
     * the way the device's player left it at Original whatever it was asked.
     */
    public static final class AnsweringPlayer {
        final List<String> switched = new ArrayList<>();
        String current = "hd";
        Boolean answers;
        boolean takes;

        public String getCurrentResolution() { return current; }

        public void switchResolution(String key) {
            switched.add(key);
            if (takes) current = key;
        }

        public void switchResolution(String key, SwitchAnswer answer) {
            switched.add(key);
            if (takes) current = key;
            if (answers != null) answer.answered(answers);
        }
    }

    private AnsweringPlayer answering(Boolean answers, boolean takes) {
        AnsweringPlayer answering = new AnsweringPlayer();
        answering.answers = answers;
        answering.takes = takes;
        LiveWindowMenu.playerForTests = answering;
        Settings.OFFER_LIVE_QUALITY.save(true);
        Settings.REMEMBER_LIVE_QUALITY.save(true);
        Settings.REMEMBERED_LIVE_QUALITY.save("");
        return answering;
    }

    private static void waitOutTheSwitch() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6));
    }

    @Test public void aQualityTapThePlayerNeverTakesSaysTheLiveStayedAndKeepsNoPick() {
        AnsweringPlayer answering = answering(null, false);
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ld"));
        waitOutTheSwitch();
        assertEquals(List.of("ld"), answering.switched);
        assertEquals("The LIVE stayed at 720p", ShadowToast.getTextOfLatestToast());
        assertEquals("only the one toast, never a Switched before it", 1, ShadowToast.shownToastCount());
        assertNull("a switch that didn't take is no pick", LiveControls.lastQualityPick());
        assertEquals("a switch that didn't take is never kept", "", Settings.REMEMBERED_LIVE_QUALITY.get());
    }

    @Test public void aQualityTapThePlayerRefusesSaysTheLiveStayedRightAway() {
        answering(false, false);
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ld"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("The LIVE stayed at 720p", ShadowToast.getTextOfLatestToast());
        assertNull(LiveControls.lastQualityPick());
    }

    @Test public void aPlayerThatAnswersYesButStillPlaysTheOldQualityHasNotSwitched() {
        answering(true, false);
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ld"));
        waitOutTheSwitch();
        assertEquals("The LIVE stayed at 720p", ShadowToast.getTextOfLatestToast());
        assertEquals("", Settings.REMEMBERED_LIVE_QUALITY.get());
    }

    @Test public void aSwitchTheReadBackConfirmsCountsAsAPickAndIsKept() {
        AnsweringPlayer answering = answering(true, true);
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ld"));
        waitOutTheSwitch();
        assertEquals(List.of("ld"), answering.switched);
        assertEquals("Switched to 360p", ShadowToast.getTextOfLatestToast());
        assertEquals("ld", LiveControls.lastQualityPick());
        assertEquals("ld", Settings.REMEMBERED_LIVE_QUALITY.get());
        assertEquals("the menu's check follows what plays", List.of("Original", "720p", "360p *"),
                names(LiveWindowMenu.rows(room, LivePipRecord.HIDDEN, true,
                        LiveWindowMenu.playing(answering))).subList(1, 4));
    }

    @Test public void anAudioOnlyTapIsTheWindowsRoomsOwn() {
        Settings.LIVE_AUDIO_ONLY.save(true);
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ao"));
        assertEquals(List.of("ao"), player.switched);
        assertTrue("a screen recording of the room should know its picture stopped", LiveAudioOnly.playing(room));
    }

    @Test public void aQualityTapWithNoPlayerSaysToReopenTheLive() {
        LiveWindowMenu.playerForTests = null;
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.QUALITY, "ld"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Couldn't change the quality. Reopen the LIVE.", ShadowToast.getTextOfLatestToast());
        assertNull(LiveControls.lastQualityPick());
    }

    @Test public void aRecordingQualityTapSavesTheSetting() {
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room, row(LiveWindowMenu.RECORD_QUALITY, "hd"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("hd", Settings.LIVE_RECORD_QUALITY.get());
        assertEquals("Recording quality: 720p", ShadowToast.getTextOfLatestToast());
        assertEquals(List.of(), player.switched);
    }

    @Test public void copyPutsTheHostsUsernameOnTheClipboard() {
        Context app = RuntimeEnvironment.getApplication();
        LiveWindowMenu.act(app, room, row(LiveWindowMenu.COPY, "some.host"));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        ClipboardManager clipboard = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals("some.host", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        assertEquals("Username copied", ShadowToast.getTextOfLatestToast());
    }

    @Test public void shareOpensThePhonesSheetWithTheLiveLinkAndNoRecord() {
        LiveWindowMenu.act(RuntimeEnvironment.getApplication(), room,
                row(LiveWindowMenu.SHARE, "https://www.tiktok.com/@some.host/live"));
        Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, sheet.getAction());
        assertTrue((sheet.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertTrue("the sheet coming up isn't leaving the room, so no small window (#554)",
                (sheet.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
        Intent send = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals("https://www.tiktok.com/@some.host/live", send.getStringExtra(Intent.EXTRA_TEXT));
    }

    /**
     * #554: Share in the full-screen room's menu put the room in the small window behind the
     * phone's share sheet. Its sheet goes out the same way, so the room stays as it was.
     */
    @Test public void aFullScreenMenusShareKeepsTheRoomFullScreen() {
        try {
            assertTrue(LiveMenuSheet.showOver(activity, room));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            tagged(LiveMenuSheet.shownForTests().getWindow().getDecorView(), LiveWindowMenu.SHARE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Intent sheet = Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity();
            assertNotNull("Share opened nothing", sheet);
            assertEquals(Intent.ACTION_CHOOSER, sheet.getAction());
            assertTrue((sheet.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
            Intent send = sheet.getParcelableExtra(Intent.EXTRA_INTENT);
            assertEquals("https://www.tiktok.com/@some.host/live", send.getStringExtra(Intent.EXTRA_TEXT));
        } finally {
            LiveMenuSheet.dismiss();
        }
    }

    @Test public void theMenuShowsTheWindowsRoomAndATapActsAndCloses() {
        LivePipRecord.addTo(tiktoks());
        LiveWindowMenuActivity menu = Robolectric.buildActivity(LiveWindowMenuActivity.class).setup().get();
        assertFalse(menu.isFinishing());
        assertEquals("720p *", menu.rows().get(2).toString());

        View copy = tagged(menu.getWindow().getDecorView(), LiveWindowMenu.COPY);
        assertNotNull("no Copy username row", copy);
        copy.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the menu stays open after a tap", menu.isFinishing());
        ClipboardManager clipboard = (ClipboardManager) RuntimeEnvironment.getApplication()
                .getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals("some.host", clipboard.getPrimaryClip().getItemAt(0).getText().toString());

        LiveWindowMenuActivity quality = Robolectric.buildActivity(LiveWindowMenuActivity.class).setup().get();
        tagged(quality.getWindow().getDecorView(), LiveWindowMenu.QUALITY).performClick();
        assertEquals("the first quality row switches the player to it", List.of("origin"), player.switched);
    }

    /**
     * #554: a full-screen LIVE Ghost mode watches unseen opens the same menu over the room, in a
     * dialog of the room's own window. No screen of its own starts, so the room never pauses (a
     * pause stops its recording), Previous LIVE stays the small window's, and a row acts and closes it.
     */
    @Test public void aFullScreenRoomsMenuOpensOverItInItsOwnWindowAndActs() {
        ReflectionHelpers.setStaticField(LivePipRecord.class, "previousInMenu", true);
        try {
            assertTrue(LivePipRecord.menuHasPrevious());
            assertTrue(LiveMenuSheet.showOver(activity, room));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Dialog dialog = LiveMenuSheet.shownForTests();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            assertNull("no screen over the room", Shadows.shadowOf(activity).getNextStartedActivity());
            assertNull(Shadows.shadowOf((Application) RuntimeEnvironment.getApplication()).getNextStartedActivity());
            View decor = dialog.getWindow().getDecorView();
            assertNull("Previous LIVE is the small window's", tagged(decor, LiveWindowMenu.LIVE_PREVIOUS));
            assertEquals(List.of("# Stream quality", "Original", "720p *", "360p", "Record",
                            "Copy username @some.host", "Share"),
                    names(LiveWindowMenu.screenRows(room, LivePipRecord.RECORD, true, "hd")).subList(0, 7));

            tagged(decor, LiveWindowMenu.COPY).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse("a row closes the menu", dialog.isShowing());
            ClipboardManager clipboard = (ClipboardManager) RuntimeEnvironment.getApplication()
                    .getSystemService(Context.CLIPBOARD_SERVICE);
            assertEquals("some.host", clipboard.getPrimaryClip().getItemAt(0).getText().toString());

            assertTrue(LiveMenuSheet.showOver(activity, room));
            tagged(LiveMenuSheet.shownForTests().getWindow().getDecorView(), LiveWindowMenu.QUALITY).performClick();
            assertEquals("the first quality row switches the player to it", List.of("origin"), player.switched);

            // The room leaving the screen closes it.
            assertTrue(LiveMenuSheet.showOver(activity, room));
            Dialog again = LiveMenuSheet.shownForTests();
            LiveMenuSheet.dismiss();
            assertFalse(again.isShowing());
            assertNull(LiveMenuSheet.shownForTests());
        } finally {
            ReflectionHelpers.setStaticField(LivePipRecord.class, "previousInMenu", false);
            LiveMenuSheet.dismiss();
        }
    }

    @Test public void aFullScreenMenuWithNoRoomSaysToReopenTheLive() {
        assertFalse(LiveMenuSheet.showOver(activity, null));
        assertNull(LiveMenuSheet.shownForTests());
        assertEquals("No LIVE found. Reopen the LIVE.", ShadowToast.getTextOfLatestToast());
    }

    @Test public void theMenuWithNoLiveInTheWindowClosesAtOnce() {
        activity.current = null;
        LivePipRecord.addTo(tiktoks());
        LiveWindowMenuActivity menu = Robolectric.buildActivity(LiveWindowMenuActivity.class).setup().get();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(menu.isFinishing());
        assertEquals("No LIVE found. Reopen the LIVE.", ShadowToast.getTextOfLatestToast());
    }

    private static LiveWindowMenu.Row row(int kind, String value) {
        String label = kind == LiveWindowMenu.QUALITY ? LiveWindowMenu.label(value, null) : value;
        if (kind == LiveWindowMenu.QUALITY && "ld".equals(value)) label = "360p";
        if (kind == LiveWindowMenu.RECORD_QUALITY && "hd".equals(value)) label = "720p";
        return new LiveWindowMenu.Row(kind, label, null, value, false, true);
    }

    private static View tagged(View view, int kind) {
        Object tag = view.getTag();
        if (tag instanceof LiveWindowMenu.Row && ((LiveWindowMenu.Row) tag).kind == kind) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = tagged(group.getChildAt(i), kind);
            if (found != null) return found;
        }
        return null;
    }

    private static List<String> names(List<LiveWindowMenu.Row> rows) {
        List<String> names = new ArrayList<>();
        for (LiveWindowMenu.Row row : rows) names.add(row.toString());
        return names;
    }

    /** TikTok's own button for the window, the one it hands over before setting them. */
    private List<Object> tiktoks() {
        return new ArrayList<>(Collections.singletonList(LivePipRecord.button(activity, LivePipRecord.STOP)));
    }

    private static List<String> titles(List<Object> actions) {
        List<String> titles = new ArrayList<>();
        for (Object action : actions) titles.add(((RemoteAction) action).getTitle().toString());
        return titles;
    }
}
