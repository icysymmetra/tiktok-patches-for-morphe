package app.morphe.extension.tiktok.live;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Notification;
import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.os.Looper;
import app.morphe.extension.tiktok.SettingsContextRule;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class ScreenCaptureConsentTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    /** MediaProjectionManager's hidden EXTRA_MEDIA_PROJECTION_CONFIG. */
    private static final String PROJECTION_CONFIG =
            "android.media.projection.extra.EXTRA_MEDIA_PROJECTION_CONFIG";

    @After public void clear() {
        ScreenCapture.denied();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        ScreenCapture.release(null);
    }

    /**
     * NO_USER_ACTION in both: without it Android pauses the LIVE with userLeaving, TikTok's own
     * LIVE picture-in-picture takes the room off screen, and the recording stops as it starts.
     */
    @Test @Config(sdk = {34, 35})
    public void appPickerConsentUsesAnotherTaskAndStillRequiresAnAnswer() {
        checkRequest(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NO_USER_ACTION
                | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
    }

    @Test @Config(sdk = {23, 33})
    public void displayOnlyConsentKeepsItsExistingRoute() {
        checkRequest(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
    }

    /** #529: Screen records the whole screen, so Android's "A single app" choice never shows. */
    @Test @Config(sdk = {34, 35})
    public void screenConsentAsksAndroidForTheWholeScreen() {
        Intent asked = consentAsked();
        assertEquals(MediaProjectionConfig.createConfigForDefaultDisplay(),
                asked.getParcelableExtra(PROJECTION_CONFIG));
    }

    /** Before Android 14 the whole screen was the only choice, and the request stays the plain one. */
    @Test @Config(sdk = {23, 33})
    public void olderAndroidAsksForScreenRecordingTheUsualWay() {
        Intent asked = consentAsked();
        assertFalse(asked.hasExtra(PROJECTION_CONFIG));
    }

    /** #265: the Record chip hides while the screen is filmed, so the notification carries the Stop. */
    @Test @Config(sdk = 34)
    public void theRecordingNotificationCarriesAStopForTheService() {
        var owner = Robolectric.buildService(ScreenRecordService.class, new Intent()).create();
        try {
            owner.startCommand(0, 1);
            Notification shown = Shadows.shadowOf(owner.get()).getLastForegroundNotification();
            assertNotNull(shown);
            assertEquals(1, shown.actions.length);
            assertEquals("Stop", String.valueOf(shown.actions[0].title));
            Intent stop = Shadows.shadowOf(shown.actions[0].actionIntent).getSavedIntent();
            assertEquals(ScreenRecordService.ACTION_STOP, stop.getAction());
            assertEquals(ScreenRecordService.class.getName(), stop.getComponent().getClassName());
            assertTrue(Shadows.shadowOf(shown.actions[0].actionIntent).isServiceIntent());
        } finally {
            ScreenCapture.discardUnused();
            owner.destroy();
        }
    }

    /** The notification's Stop reaches the same service, and must not read as a consent answer. */
    @Test @Config(sdk = 34)
    public void aStopFromTheNotificationIsNoConsentAnswer() {
        try (var activityOwner = Robolectric.buildActivity(Activity.class).setup()) {
            AtomicInteger answers = new AtomicInteger();
            ScreenCapture.request(activityOwner.get(), granted -> answers.incrementAndGet());
            var owner = Robolectric.buildService(ScreenRecordService.class,
                    new Intent().setAction(ScreenRecordService.ACTION_STOP)).create();
            owner.startCommand(0, 1);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(0, answers.get());
            assertNull(Shadows.shadowOf(owner.get()).getLastForegroundNotification());
            assertFalse(Shadows.shadowOf(owner.get()).isStoppedBySelf());
            owner.destroy();
        } finally {
            LiveRecordChip.holdForTests(null, false);
        }
    }

    /** What the consent screen hands Android when it opens. */
    private static Intent consentAsked() {
        try (var owner = Robolectric.buildActivity(ScreenRecordConsentActivity.class).setup()) {
            var started = Shadows.shadowOf(owner.get()).getNextStartedActivityForResult();
            assertNotNull(started);
            assertNotNull(started.intent.getComponent());
            return started.intent;
        }
    }

    private void checkRequest(int expectedFlags) {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = owner.get();
            Intent original = activity.getIntent();
            int originalFlags = original.getFlags();
            AtomicInteger answers = new AtomicInteger();
            ScreenCapture.request(activity, granted -> {
                assertFalse(granted);
                answers.incrementAndGet();
            });
            Intent consent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(consent);
            assertEquals(ScreenRecordConsentActivity.class.getName(),
                    consent.getComponent().getClassName());
            assertEquals(expectedFlags, consent.getFlags());
            assertSame(original, activity.getIntent());
            assertEquals(originalFlags, original.getFlags());
            assertEquals(0, answers.get());
            assertNull(ScreenCapture.pending());
            ScreenCapture.denied();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, answers.get());
            assertNull(ScreenCapture.pending());
        }
    }
}
