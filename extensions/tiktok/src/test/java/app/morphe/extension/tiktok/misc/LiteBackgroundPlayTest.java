package app.morphe.extension.tiktok.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.PlaybackPreferenceCategory;

import java.util.ArrayList;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/**
 * Keep playing in the background on TikTok Lite (#611): which of the feed's pauses go through,
 * which are held while Lite leaves the screen, and the notification that takes over then.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LiteBackgroundPlayTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Lite's main screen: its feed pauses the player after the screen's own pause, as a fragment does. */
    public static class FeedActivity extends Activity {
        static Object player;

        @Override protected void onPause() {
            super.onPause();
            LiteBackgroundPlay.pause(player);
        }
    }

    /** Another of Lite's screens: a profile or a video opened over the feed. */
    public static class OtherActivity extends Activity { }

    /** A screen that pauses its player before it calls super.onPause. */
    public static class EarlyPauseActivity extends Activity {
        @Override protected void onPause() {
            LiteBackgroundPlay.pause(FeedActivity.player);
            super.onPause();
        }
    }

    public static final class PageActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    private static final class FakeHost implements LiteBackgroundPlay.Host {
        final List<String> calls = new ArrayList<>();

        @Override public void pause(Object player) { calls.add("pause " + player); }
        @Override public void resume(Object player) { calls.add("resume " + player); }
        @Override public void show(boolean playing) { calls.add(playing ? "show playing" : "show paused"); }
        @Override public void hide() { calls.add("hide"); }
    }

    private static final String PLAYER = "feed player";

    private final FakeHost host = new FakeHost();
    private LiteBackgroundPlay.Host stock;
    private final List<ActivityController<?>> screens = new ArrayList<>();

    @Before public void setUp() {
        LiteBackgroundPlay.reset();
        stock = LiteBackgroundPlay.host;
        LiteBackgroundPlay.host = host;
        FeedActivity.player = PLAYER;
        LiteBackgroundPlayService.starting = false;
        LiteBackgroundPlay.followApp(RuntimeEnvironment.getApplication());
    }

    @After public void tearDown() {
        LiteBackgroundPlay.reset();
        LiteBackgroundPlay.host = stock;
        FeedActivity.player = null;
        LiteBackgroundPlayService.starting = false;
        Settings.BACKGROUND_PLAY.save(false);
        for (ActivityController<?> screen : screens) screen.close();
    }

    private <A extends Activity> ActivityController<A> open(Class<A> type) {
        ActivityController<A> screen = Robolectric.buildActivity(type).setup();
        screens.add(screen);
        return screen;
    }

    @Test public void offEveryPauseGoesThrough() {
        Settings.BACKGROUND_PLAY.save(false);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        LiteBackgroundPlay.pause(PLAYER);
        feed.pause().stop();
        assertEquals(List.of("pause " + PLAYER, "pause " + PLAYER), host.calls);
        assertNull(LiteBackgroundPlay.away);
    }

    @Test public void aPauseWithLiteOnScreenGoesThrough() {
        Settings.BACKGROUND_PLAY.save(true);
        open(FeedActivity.class);
        // The feed's tab hidden, or a dialog: Lite's screen is still in front.
        LiteBackgroundPlay.pause(PLAYER);
        assertEquals(List.of("pause " + PLAYER), host.calls);
    }

    @Test public void leavingLiteKeepsTheVideoPlayingUnderTheNotification() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause();
        assertEquals("held while it isn't clear where the screen went", List.of(), host.calls);
        assertSame(PLAYER, LiteBackgroundPlay.held);
        feed.stop();
        assertEquals(List.of("show playing"), host.calls);
        assertSame(PLAYER, LiteBackgroundPlay.away);
        assertTrue(LiteBackgroundPlay.awayPlaying);
        assertNull(LiteBackgroundPlay.held);
    }

    @Test public void comingBackClosesTheNotificationAndTheVideoPlaysOn() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause().stop();
        host.calls.clear();
        feed.restart().start().resume();
        assertEquals(List.of("hide"), host.calls);
        assertNull(LiteBackgroundPlay.away);
    }

    @Test public void anotherLiteScreenOpeningPausesTheFeed() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause();
        open(OtherActivity.class);
        feed.stop();
        assertEquals(List.of("pause " + PLAYER), host.calls);
        assertNull(LiteBackgroundPlay.away);
        assertNull(LiteBackgroundPlay.held);
    }

    @Test public void backOnAnotherLiteScreenPausesTheVideoThatPlayedOn() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause().stop();
        host.calls.clear();
        open(OtherActivity.class);
        assertEquals(List.of("hide", "pause " + PLAYER), host.calls);
    }

    @Test public void backingOutOfLitePausesInsteadOfPlayingOn() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.get().finish();
        feed.pause().stop();
        assertEquals(List.of("pause " + PLAYER), host.calls);
        assertNull(LiteBackgroundPlay.away);
    }

    @Test public void turnedOffWhileAwayFromTheScreenThePauseGoesThrough() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause();
        Settings.BACKGROUND_PLAY.save(false);
        feed.stop();
        assertEquals(List.of("pause " + PLAYER), host.calls);
    }

    @Test public void theNotificationPausesPlaysAndCloses() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause().stop();
        host.calls.clear();
        assertTrue(LiteBackgroundPlay.toggle());
        assertTrue(LiteBackgroundPlay.toggle());
        assertEquals(List.of("pause " + PLAYER, "show paused", "resume " + PLAYER, "show playing"), host.calls);
        host.calls.clear();
        LiteBackgroundPlay.close();
        assertEquals(List.of("pause " + PLAYER, "hide"), host.calls);
        assertFalse("nothing left for the notification", LiteBackgroundPlay.toggle());
        // The screen it played from coming back after Close leaves it to Lite.
        host.calls.clear();
        feed.restart().start().resume();
        assertEquals(List.of(), host.calls);
    }

    @Test public void theScreenClosingTakesTheNotificationAway() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause().stop();
        host.calls.clear();
        feed.destroy();
        assertEquals(List.of("hide"), host.calls);
        assertNull(LiteBackgroundPlay.away);
    }

    @Test public void aPauseBeforeAnyScreenIsFollowedGoesThroughAndFollowingStarts() {
        LiteBackgroundPlay.reset();
        Settings.BACKGROUND_PLAY.save(true);
        Utils.setContext(RuntimeEnvironment.getApplication());
        LiteBackgroundPlay.pause(PLAYER);
        assertEquals(List.of("pause " + PLAYER), host.calls);
        assertTrue(LiteBackgroundPlay.following());
        LiteBackgroundPlay.pause(null);
        assertEquals("a null player is left alone", 1, host.calls.size());
    }

    @Test @Config(sdk = 29)
    public void aPauseAskedBeforeTheScreensOwnPauseIsHeldToo() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<EarlyPauseActivity> feed = open(EarlyPauseActivity.class);
        feed.pause();
        assertEquals(List.of(), host.calls);
        feed.stop();
        assertEquals(List.of("show playing"), host.calls);
    }

    @Test public void theLiteSwitchIsThePlaybackPagesOnlyBackgroundRow() {
        boolean was = SettingsStatus.backgroundPlayEnabled;
        boolean wasLite = SettingsStatus.liteBackgroundPlayEnabled;
        try (var controller = Robolectric.buildActivity(PageActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.backgroundPlayEnabled = false;
            SettingsStatus.liteBackgroundPlayEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new PlaybackPreferenceCategory(activity, without);
            assertNull(without.findPreference(Settings.BACKGROUND_PLAY.key));

            SettingsStatus.liteBackgroundPlayEnabled = true;
            assertTrue(PlaybackPreferenceCategory.isAvailable());
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new PlaybackPreferenceCategory(activity, with);
            assertNotNull(with.findPreference(Settings.BACKGROUND_PLAY.key));
            assertTrue(String.valueOf(with.findPreference(Settings.BACKGROUND_PLAY.key).getSummary())
                    .contains("TikTok Lite"));
            assertNull("Lite starts a video over itself", with.findPreference(Settings.BACKGROUND_REPLAY.key));
            assertNull("Lite's menu has no row to add", with.findPreference(Settings.BACKGROUND_PLAY_MENU.key));
        } finally {
            SettingsStatus.backgroundPlayEnabled = was;
            SettingsStatus.liteBackgroundPlayEnabled = wasLite;
        }
    }

    private LiteBackgroundPlayService start(String action, boolean playing) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), LiteBackgroundPlayService.class)
                .setAction(action).putExtra(LiteBackgroundPlayService.EXTRA_PLAYING, playing);
        LiteBackgroundPlayService service = Robolectric.buildService(LiteBackgroundPlayService.class, intent).create().get();
        service.onStartCommand(intent, 0, 1);
        return service;
    }

    @Test public void theServiceShowsAMediaNotificationWithPauseAndClose() {
        LiteBackgroundPlay.away = PLAYER;
        LiteBackgroundPlay.awayPlaying = true;
        LiteBackgroundPlayService.starting = true;
        LiteBackgroundPlayService service = start(LiteBackgroundPlayService.ACTION_SHOW, true);
        Notification shown = Shadows.shadowOf(service).getLastForegroundNotification();
        assertNotNull(shown);
        assertEquals(LiteBackgroundPlayService.NOTIFICATION_ID, Shadows.shadowOf(service).getLastForegroundNotificationId());
        assertEquals(2, shown.actions.length);
        assertEquals("Pause", String.valueOf(shown.actions[0].title));
        assertEquals("Close", String.valueOf(shown.actions[1].title));
        assertEquals("Playing in the background", String.valueOf(shown.extras.getCharSequence(Notification.EXTRA_TEXT)));
        assertFalse(Shadows.shadowOf(service).isStoppedBySelf());
        assertFalse("the start reached the foreground", LiteBackgroundPlayService.starting);

        LiteBackgroundPlay.awayPlaying = false;
        Notification paused = notificationOf(start(LiteBackgroundPlayService.ACTION_SHOW, false));
        assertEquals("Play", String.valueOf(paused.actions[0].title));
        assertEquals("Paused", String.valueOf(paused.extras.getCharSequence(Notification.EXTRA_TEXT)));
    }

    private static Notification notificationOf(Service service) {
        return Shadows.shadowOf(service).getLastForegroundNotification();
    }

    @Test public void aStartWithNothingLeftToPlayReachesTheForegroundThenStops() {
        LiteBackgroundPlayService.starting = true;
        LiteBackgroundPlayService service = start(LiteBackgroundPlayService.ACTION_SHOW, true);
        assertNotNull("Android needs the foreground first", notificationOf(service));
        assertTrue(Shadows.shadowOf(service).isStoppedBySelf());
    }

    @Test public void hidingWhileAStartIsOnItsWayLeavesTheStopToTheStart() {
        LiteBackgroundPlayService.starting = true;
        LiteBackgroundPlayService.hide(RuntimeEnvironment.getApplication());
        assertNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStoppedService());
        LiteBackgroundPlayService.starting = false;
        LiteBackgroundPlayService.hide(RuntimeEnvironment.getApplication());
        assertNotNull(Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStoppedService());
    }

    @Test public void theNotificationsButtonsReachThePlayer() {
        Settings.BACKGROUND_PLAY.save(true);
        ActivityController<FeedActivity> feed = open(FeedActivity.class);
        feed.pause().stop();
        host.calls.clear();
        LiteBackgroundPlayService toggled = start(LiteBackgroundPlayService.ACTION_TOGGLE, true);
        assertEquals(List.of("pause " + PLAYER, "show paused"), host.calls);
        assertFalse(Shadows.shadowOf(toggled).isStoppedBySelf());
        host.calls.clear();
        LiteBackgroundPlayService closed = start(LiteBackgroundPlayService.ACTION_CLOSE, true);
        assertEquals("paused already, so Close only takes it away", List.of("hide"), host.calls);
        assertTrue(Shadows.shadowOf(closed).isStoppedBySelf());
    }
}
