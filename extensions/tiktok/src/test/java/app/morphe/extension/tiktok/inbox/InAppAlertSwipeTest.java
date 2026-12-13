package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.settings.Settings;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Issue #577: the alert TikTok slides in over the app ("sent you new messages") goes with a
 * sideways swipe while its switch is on. The frame asks {@link InAppAlertSwipe} first in both
 * touch methods, the way the patched InnerPushPullUpLayout does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class InAppAlertSwipeTest {
    private static final int WIDTH = 1000;
    private long downTime;

    @Before public void setup() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.SWIPE_IN_APP_ALERTS_AWAY.save(true);
        downTime = SystemClock.uptimeMillis();
    }

    @After public void tearDown() {
        Settings.SWIPE_IN_APP_ALERTS_AWAY.resetToDefault();
        PausedProcess.set(false);
    }

    @Test public void theSwitchStartsOffAndNeedsNoRestart() {
        assertEquals(Boolean.FALSE, Settings.SWIPE_IN_APP_ALERTS_AWAY.defaultValue);
        assertFalse(Settings.SWIPE_IN_APP_ALERTS_AWAY.rebootApp);
    }

    @Test public void aSidewaysDragFollowsTheFingerAndAFarReleaseDismissesThroughTikTok() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            View banner = banner(owner.get());
            assertFalse("a touch down stays with the banner", InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 100, 0)));
            assertTrue("a sideways drag is taken", InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 560, 104, 30)));
            assertEquals(InAppAlertSwipe.CONSUMED, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 700, 106, 300)));
            assertEquals(200f, banner.getTranslationX(), 0.01f);
            assertTrue("the banner fades as it goes", banner.getAlpha() < 1f && banner.getAlpha() > InAppAlertSwipe.FAINTEST);
            assertEquals(InAppAlertSwipe.DISMISS, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_UP, 900, 106, 600)));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(InAppAlertSwipe.SLIDE_MS * 3));
            assertEquals("it slides off the side it was pushed to", WIDTH, banner.getTranslationX(), 0.01f);
            assertEquals(0f, banner.getAlpha(), 0.01f);
            // TikTok's dismiss takes it out of the window; a reused frame comes back in place.
            ((FrameLayout) banner.getParent()).removeView(banner);
            assertEquals(0f, banner.getTranslationX(), 0.01f);
            assertEquals(1f, banner.getAlpha(), 0.01f);
            assertEquals("the gesture is over", InAppAlertSwipe.PASS, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 900, 106, 700)));
        }
    }

    @Test public void aShortSlowDragSpringsBackAndADismissNothingTakesDownComesBack() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            View banner = banner(owner.get());
            InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 100, 0));
            assertTrue(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 440, 102, 400)));
            InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 400, 102, 800));
            assertEquals(-100f, banner.getTranslationX(), 0.01f);
            assertEquals("a short slow release is used up, not a dismiss", InAppAlertSwipe.CONSUMED,
                    InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_UP, 400, 102, 1200)));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(InAppAlertSwipe.SLIDE_MS * 3));
            assertEquals(0f, banner.getTranslationX(), 0.01f);
            assertEquals(1f, banner.getAlpha(), 0.01f);

            // Far out to the left, and TikTok had no listener to take it down: it returns.
            InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 100, 2000));
            assertTrue(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 450, 100, 2030)));
            InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 100, 100, 2300));
            assertEquals(InAppAlertSwipe.DISMISS, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_UP, 100, 100, 2600)));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(InAppAlertSwipe.SLIDE_MS * 3));
            assertEquals(-WIDTH, banner.getTranslationX(), 0.01f);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(InAppAlertSwipe.RESTORE_AFTER_MS + InAppAlertSwipe.SLIDE_MS * 3));
            assertEquals(0f, banner.getTranslationX(), 0.01f);
            assertEquals(1f, banner.getAlpha(), 0.01f);
        }
    }

    @Test public void aQuickFlingDismissesFromNearTheStart() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            View banner = banner(owner.get());
            InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 100, 0));
            assertTrue(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 540, 100, 10)));
            InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 600, 100, 20));
            assertEquals("100 px in 30 ms is a fling", InAppAlertSwipe.DISMISS,
                    InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_UP, 640, 100, 30)));
        }
    }

    @Test public void upwardDragsTapsTheSwitchOffAndPauseAllStayWithTikTok() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup()) {
            View banner = banner(owner.get());
            int slop = ViewConfiguration.get(banner.getContext()).getScaledTouchSlop();
            // Pushed up: TikTok's own swipe up.
            InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 300, 0));
            assertFalse(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 520, 300 - slop * 4, 40)));
            assertEquals(InAppAlertSwipe.PASS, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_MOVE, 520, 100, 80)));
            // A tap never moves past the slop.
            InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 300, 200));
            assertFalse(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 500 + slop - 1, 300, 210)));
            assertFalse(InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_UP, 500 + slop - 1, 300, 220)));
            assertEquals(InAppAlertSwipe.PASS, InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_UP, 500, 300, 220)));
            // Switch off, or Hushfeed paused: sideways drags are TikTok's too.
            Settings.SWIPE_IN_APP_ALERTS_AWAY.save(false);
            sideways(banner, 400, false);
            Settings.SWIPE_IN_APP_ALERTS_AWAY.save(true);
            PausedProcess.set(true);
            sideways(banner, 600, false);
            PausedProcess.set(false);
            sideways(banner, 800, true);
            assertEquals("a cancelled drag springs back", 0f, banner.getTranslationX(), 0.01f);
            assertEquals(1f, banner.getAlpha(), 0.01f);
        }
    }

    private void sideways(View banner, long at, boolean taken) {
        InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_DOWN, 500, 100, at));
        assertEquals(taken, InAppAlertSwipe.intercept(banner, event(MotionEvent.ACTION_MOVE, 700, 100, at + 30)));
        assertEquals(taken ? InAppAlertSwipe.CONSUMED : InAppAlertSwipe.PASS,
                InAppAlertSwipe.touch(banner, event(MotionEvent.ACTION_CANCEL, 700, 100, at + 60)));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(InAppAlertSwipe.SLIDE_MS * 3));
    }

    private View banner(Activity activity) {
        FrameLayout root = new FrameLayout(activity);
        activity.setContentView(root);
        FrameLayout banner = new FrameLayout(activity);
        root.addView(banner, new FrameLayout.LayoutParams(WIDTH, 200));
        banner.layout(0, 0, WIDTH, 200);
        return banner;
    }

    private MotionEvent event(int action, float x, float y, long offset) {
        return MotionEvent.obtain(downTime, downTime + offset, action, x, y, 0);
    }
}
