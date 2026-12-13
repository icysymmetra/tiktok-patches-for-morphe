/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.comment;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Remember expanded comments (#558): the comment sheet opens the way its expand button last left
 * it.
 *
 * <p>TikTok's expand chevron ({@code comment_panel_full_page} at 1, or Always show the expand
 * button) stretches the sheet to the window's height and back, and every video's sheet starts at
 * TikTok's own height again ({@code DefaultCommentPageContainerFragment} builds the button's click
 * anew for each video and clears its expanded flag). With the switch on, the click's own write of
 * that flag is kept ({@link #leftExpanded}), and when the container hands a new click to the
 * button while the last one left the comments expanded ({@link #bindExpandButton}), the button is
 * tapped on the sheet's first frame: once the window has laid the sheet out at TikTok's height
 * and before that frame is drawn. The tap stretches the sheet with no animation
 * ({@link #stretchDuration}) and the frame is called off, so the first frame the reader sees
 * already has the sheet at full height. TikTok's click keeps the height it finds on its first run
 * as the one to go back to, which is TikTok's own height there.
 *
 * <p>Off or paused, nothing is kept and nothing is tapped. A sheet that already fills most of the
 * window (Open the comments at full height, or one TikTok left stretched) is left alone, and so is
 * a hidden button, or a sheet the reader expanded or collapsed before its first frame.
 *
 * <p>{@link #expandedNow} tells the video shrink the sheet is on its way to full height (#556):
 * the panel reports a stretch with the height it measured before it, so the one step tap made
 * here would otherwise shrink the video into the room above a sheet that is no longer there.
 */
public final class ExpandedComments {
    static final String FAMILY = "remember expanded comments";
    /**
     * The share of the screen a sheet fills when it counts as stretched already. TikTok's own
     * sheet takes 68 to 73 percent, the expand button the window less 8dp.
     */
    static final float STRETCHED = 0.9f;
    private static final WeakHashMap<ViewGroup, Reopen> PENDING = new WeakHashMap<>();
    /** Moves on with every tap on the button, so a tap set up before it stands down. */
    private static int taps;
    /** True only while the button is tapped for the reader. */
    private static boolean reopening;
    /** The sheet whose click TikTok bound last, and whether that click last stretched it. */
    private static WeakReference<ViewGroup> boundSheet = new WeakReference<>(null);
    private static boolean expanded;

    private ExpandedComments() {
    }

    /** Injection point, just after the expand click writes the container's flag. Never throws. */
    @SuppressWarnings("unused")
    public static void leftExpanded(boolean expanded) {
        try {
            taps++;
            ExpandedComments.expanded = expanded;
            if (!Settings.REMEMBER_COMMENTS_EXPANDED.get()) return;
            if (Settings.COMMENTS_LEFT_EXPANDED.get() != expanded) Settings.COMMENTS_LEFT_EXPANDED.save(expanded);
        } catch (Throwable failure) {
            Logger.printException(() -> "leftExpanded failure", failure);
        }
    }

    /**
     * Injection point, just after the container gives the expand button its click, with the sheet
     * that click grows. Never throws.
     */
    @SuppressWarnings("unused")
    public static void bindExpandButton(View button, ViewGroup sheet) {
        try {
            if (button == null || sheet == null) return;
            // The container cleared its own flag just before it built the click.
            boundSheet = new WeakReference<>(sheet);
            expanded = false;
            Reopen previous = PENDING.remove(sheet);
            if (previous != null) previous.stop();
            if (!Settings.REMEMBER_COMMENTS_EXPANDED.get() || !Settings.COMMENTS_LEFT_EXPANDED.get()
                    || Settings.HIDE_COMMENT_EXPAND_BUTTON.get()) return;
            Reopen reopen = new Reopen(button, sheet, taps);
            PENDING.put(sheet, reopen);
            reopen.watch();
        } catch (Throwable failure) {
            Logger.printException(() -> "bindExpandButton failure", failure);
        }
    }

    /**
     * Injection point, on the length of the expand click's stretch animation (200 ms on 48.1.3).
     * A tap made for the reader takes none, so the comments open at full height in one step
     * instead of showing at TikTok's height and then growing. The reader's own taps keep
     * TikTok's animation. Never throws.
     */
    @SuppressWarnings("unused")
    public static long stretchDuration(long duration) {
        return reopening ? 0L : duration;
    }

    /**
     * Whether the expand button last stretched the sheet that is on screen now, the reader's tap
     * or the one made for the reader. A sheet off screen, or none bound, is not.
     */
    static boolean expandedNow() {
        ViewGroup sheet = boundSheet.get();
        return expanded && sheet != null && sheet.isAttachedToWindow() && sheet.isShown();
    }

    /** Whether a sheet this tall already fills most of a screen that tall. */
    static boolean stretched(int sheet, int screen) {
        return screen > 0 && sheet >= screen * STRETCHED;
    }

    /** One sheet waiting for its first frame before its button is tapped. */
    private static final class Reopen implements Runnable, ViewTreeObserver.OnGlobalLayoutListener,
            ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final WeakReference<View> button;
        final WeakReference<ViewGroup> sheet;
        final int tapsAtStart;
        ViewTreeObserver observer;
        boolean stopped;

        Reopen(View button, ViewGroup sheet, int tapsAtStart) {
            this.button = new WeakReference<>(button);
            this.sheet = new WeakReference<>(sheet);
            this.tapsAtStart = tapsAtStart;
        }

        void watch() {
            ViewGroup view = sheet.get();
            if (view == null) return;
            view.addOnAttachStateChangeListener(this);
            if (view.isAttachedToWindow()) observe(view);
        }

        private void observe(ViewGroup view) {
            if (observer != null && observer.isAlive()) return;
            observer = view.getViewTreeObserver();
            observer.addOnGlobalLayoutListener(this);
            observer.addOnPreDrawListener(this);
            onGlobalLayout();
        }

        /**
         * Laid out: the frame's pre-draw comes next and taps there. A window that lays the sheet
         * out and never draws it still gets the tap, once this frame is done.
         */
        @Override public void onGlobalLayout() {
            ViewGroup view = sheet.get();
            if (stopped || view == null || view.getHeight() <= 0) return;
            view.removeCallbacks(this);
            view.post(this);
        }

        /**
         * The sheet's first frame with a height: tapped before it is drawn, and the frame called
         * off, so the window lays the stretched sheet out and draws that instead (#558).
         */
        @Override public boolean onPreDraw() {
            ViewGroup view = sheet.get();
            if (stopped || view == null || view.getHeight() <= 0) return true;
            return !tap();
        }

        @Override public void run() {
            if (!stopped) tap();
        }

        /** Taps the button for the reader when it still should be. True when it was tapped. */
        private boolean tap() {
            ViewGroup view = sheet.get();
            View chevron = button.get();
            try {
                stop();
                // The reader tapped the button first, and that tap stands.
                if (view == null || chevron == null || taps != tapsAtStart) return false;
                if (!Settings.REMEMBER_COMMENTS_EXPANDED.get() || !Settings.COMMENTS_LEFT_EXPANDED.get()
                        || Settings.HIDE_COMMENT_EXPAND_BUTTON.get()) return false;
                // The display rather than the sheet's own window, which may be no taller than the sheet.
                int screen = view.getResources().getDisplayMetrics().heightPixels;
                if (!chevron.isShown() || stretched(view.getHeight(), screen)) return false;
                HookStatus.bound(FAMILY, "comments opened expanded");
                reopening = true;
                try {
                    chevron.performClick();
                } finally {
                    reopening = false;
                }
                return true;
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not open the comments expanded", failure);
                return false;
            }
        }

        private void unobserve() {
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(this);
                observer.removeOnPreDrawListener(this);
            }
            observer = null;
        }

        void stop() {
            stopped = true;
            ViewGroup view = sheet.get();
            unobserve();
            if (view != null) {
                view.removeCallbacks(this);
                view.removeOnAttachStateChangeListener(this);
                if (PENDING.get(view) == this) PENDING.remove(view);
            }
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (!stopped && view instanceof ViewGroup) observe((ViewGroup) view);
        }

        @Override public void onViewDetachedFromWindow(View view) {
            unobserve();
            view.removeCallbacks(this);
        }
    }
}
