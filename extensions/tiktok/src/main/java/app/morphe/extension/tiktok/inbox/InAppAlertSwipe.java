/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Swipe in-app alerts away sideways (#577). TikTok's alert banner ("sent you new messages" and the
 * rest) sits in InnerPushPullUpLayout, which only lets go when it's pushed up. The patch asks
 * {@link #intercept} first in its onInterceptTouchEvent and {@link #touch} first in its onTouchEvent:
 * a drag that's mostly sideways is taken from the banner, the banner follows the finger and fades,
 * and a release far enough out (or a fling) slides it off and hands TikTok's own swipe-up dismiss
 * its turn. A short drag springs back. Upward drags and taps never reach this code's answer, so
 * TikTok's swipe up and tap to open stay as they were.
 */
public final class InAppAlertSwipe {
    /** {@link #touch}'s answers: TikTok runs its own code, the event is used up, or dismiss now. */
    public static final int PASS = 0;
    public static final int CONSUMED = 1;
    public static final int DISMISS = 2;

    /** How far out, as a share of the banner's width, a release dismisses it. */
    static final float DISMISS_SHARE = 0.35f;
    /** A sideways fling at least this fast (dp per second) dismisses it from anywhere past the slop. */
    static final float FLING_DP_PER_SECOND = 400f;
    /** How faint the banner gets at the far edge of a drag. */
    static final float FAINTEST = 0.2f;
    static final long SLIDE_MS = 160L;
    /** When the banner is still up this long after a dismiss, nothing took it down, so it comes back. */
    static final long RESTORE_AFTER_MS = 1000L;

    private static final Map<View, Drag> DRAGS = new WeakHashMap<>();

    private InAppAlertSwipe() {}

    private static final class Drag {
        final float downX;
        final float downY;
        final VelocityTracker velocity = VelocityTracker.obtain();
        boolean sideways;

        Drag(MotionEvent down) {
            downX = down.getRawX();
            downY = down.getRawY();
            velocity.addMovement(down);
        }
    }

    /**
     * Asked first by the banner's onInterceptTouchEvent. True takes the gesture from the banner's
     * content: only a drag past the touch slop that's more sideways than up or down.
     */
    public static boolean intercept(View layout, MotionEvent event) {
        if (layout == null || event == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            end(layout);
            boolean on = Settings.SWIPE_IN_APP_ALERTS_AWAY.get();
            HookStatus.bound("in-app alert swipe", on ? "sideways swipe on" : "sideways swipe off");
            if (on) DRAGS.put(layout, new Drag(event));
            return false;
        }
        Drag drag = DRAGS.get(layout);
        if (drag == null) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            drag.velocity.addMovement(event);
            float dx = event.getRawX() - drag.downX;
            float dy = event.getRawY() - drag.downY;
            int slop = ViewConfiguration.get(layout.getContext()).getScaledTouchSlop();
            if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                drag.sideways = true;
                return true;
            }
            return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) end(layout);
        return false;
    }

    /**
     * Asked first by the banner's onTouchEvent. Anything but a sideways drag {@link #intercept}
     * took passes to TikTok. {@link #DISMISS} means the banner is on its way out sideways and
     * TikTok's own dismiss should run now.
     */
    public static int touch(View layout, MotionEvent event) {
        if (layout == null || event == null) return PASS;
        Drag drag = DRAGS.get(layout);
        if (drag == null || !drag.sideways) return PASS;
        drag.velocity.addMovement(event);
        float dx = event.getRawX() - drag.downX;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                follow(layout, dx);
                return CONSUMED;
            case MotionEvent.ACTION_UP:
                drag.velocity.computeCurrentVelocity(1000);
                float speed = drag.velocity.getXVelocity();
                end(layout);
                if (dismisses(layout, dx, speed)) {
                    slideOut(layout, dx != 0f ? dx : speed);
                    return DISMISS;
                }
                springBack(layout);
                return CONSUMED;
            case MotionEvent.ACTION_CANCEL:
                end(layout);
                springBack(layout);
                return CONSUMED;
            default:
                return CONSUMED;
        }
    }

    /** True when a release at [dx] moving at [speed] px/s should take the banner away. */
    static boolean dismisses(View layout, float dx, float speed) {
        int width = layout.getWidth();
        if (width > 0 && Math.abs(dx) >= width * DISMISS_SHARE) return true;
        float density = layout.getResources().getDisplayMetrics().density;
        return Math.abs(speed) >= FLING_DP_PER_SECOND * density && Math.signum(speed) == Math.signum(dx);
    }

    private static void follow(View layout, float dx) {
        layout.animate().cancel();
        layout.setTranslationX(dx);
        int width = layout.getWidth();
        float share = width > 0 ? Math.min(1f, Math.abs(dx) / width) : 0f;
        layout.setAlpha(1f - share * (1f - FAINTEST));
    }

    private static void springBack(View layout) {
        layout.animate().cancel();
        layout.animate().translationX(0f).alpha(1f).setDuration(SLIDE_MS).start();
    }

    private static void slideOut(View layout, float direction) {
        int width = layout.getWidth();
        float away = Math.signum(direction) * (width > 0 ? width : layout.getResources().getDisplayMetrics().widthPixels);
        layout.animate().cancel();
        layout.animate().translationX(away).alpha(0f).setDuration(SLIDE_MS).start();
        // TikTok may show the next alert in the same view, so put it back once it leaves the
        // window. If nothing takes it down (no dismiss listener yet), bring it back in place.
        layout.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                view.removeOnAttachStateChangeListener(this);
                view.animate().cancel();
                view.setTranslationX(0f);
                view.setAlpha(1f);
            }
        });
        layout.postDelayed(() -> {
            if (layout.isAttachedToWindow() && layout.getTranslationX() != 0f) springBack(layout);
        }, RESTORE_AFTER_MS);
    }

    private static void end(View layout) {
        Drag drag = DRAGS.remove(layout);
        if (drag != null) drag.velocity.recycle();
    }
}
