/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.blockauthor;

import android.app.Activity;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.wellbeing.SessionBudget;
import java.lang.ref.WeakReference;

/** One native pager position, captured before an asynchronous account block. */
public final class BlockFeedAdvance {
    private static final String PAGER = "com.ss.android.ugc.aweme.common.widget.VerticalViewPager";
    private static final String FAMILY = "block feed advance";
    /**
     * How long a block made from the share sheet waits for the sheet to close (#449). The sheet
     * holds the window's focus until it's gone; past this the reader has moved on, so the feed is
     * left where it is.
     */
    static final long SHEET_WAIT_MS = 5000;
    private final WeakReference<View> pager;
    private final String videoId;
    private final int position;
    /** Set for a block made from a sheet over the feed: the advance waits until the feed has focus again. */
    private boolean waitsForFocus;
    private boolean waiting;
    private boolean used;

    private BlockFeedAdvance(View pager, String videoId, int position) {
        this.pager = new WeakReference<>(pager);
        this.videoId = videoId;
        this.position = position;
    }

    static BlockFeedAdvance capture(VideoAuthor author) {
        Activity activity = Utils.getActivity();
        if (!feedAvailable(activity)) return null;
        return captureOn(activity, author);
    }

    /**
     * For a block made from the share sheet over the feed (#449). The sheet still has the window
     * when its Block is tapped, so only the video under it is checked here, and {@link #advance}
     * waits for the sheet to close.
     */
    public static BlockFeedAdvance captureUnderSheet(VideoAuthor author) {
        Activity activity = Utils.getActivity();
        if (!feedUnderSheet(activity)) return null;
        VideoAuthor current = CurrentVideoAuthor.get();
        if (author == null || current == null || !java.util.Objects.equals(author.awemeId, current.awemeId)) return null;
        BlockFeedAdvance captured = captureOn(activity, author);
        if (captured != null) captured.waitsForFocus = true;
        return captured;
    }

    private static BlockFeedAdvance captureOn(Activity activity, VideoAuthor author) {
        if (author == null || author.awemeId == null || author.awemeId.isEmpty()) return null;
        View pager = findPager(activity.findViewById(android.R.id.content));
        if (pager == null) return null;
        Object position = Reflect.required(pager, "getCurrentItem", FAMILY);
        Object state = Reflect.required(pager, "getScrollState", FAMILY);
        if (!(position instanceof Integer) || (Integer) position < 0
                || !Integer.valueOf(0).equals(state)) return null;
        return new BlockFeedAdvance(pager, author.awemeId, (Integer) position);
    }

    /**
     * Moves the feed past the blocked video, once. True when it moved now; a block made from the
     * share sheet answers false while the sheet is still closing, and moves once it's gone.
     */
    public boolean advance() {
        if (used) return false;
        View view = pager.get();
        Activity activity = Utils.getActivity();
        if (waitsForFocus && view != null && activity != null && !activity.hasWindowFocus()) {
            waitForFocus(view);
            return false;
        }
        used = true;
        VideoAuthor current = CurrentVideoAuthor.get();
        if (!feedAvailable(activity) || current == null || !videoId.equals(current.awemeId)
                || view == null || !view.isAttachedToWindow() || !view.isShown()
                || view.getRootView() != activity.getWindow().getDecorView()
                || !view.getGlobalVisibleRect(new Rect())
                || !Integer.valueOf(position).equals(Reflect.required(view, "getCurrentItem", FAMILY))
                || !Integer.valueOf(0).equals(Reflect.required(view, "getScrollState", FAMILY))
                || !view.canScrollVertically(1)) return false;
        try {
            // The native pager clamps to its adapter and performs its own selection callbacks.
            // Never synthesize a gesture or guess an obfuscated field when this contract moves.
            view.getClass().getMethod("setCurrentItem", int.class).invoke(view, position + 1);
            boolean advanced = Integer.valueOf(position + 1)
                    .equals(Reflect.required(view, "getCurrentItem", FAMILY));
            if (advanced) HookStatus.bound(FAMILY, "native next item");
            return advanced;
        } catch (Exception error) {
            HookStatus.missingMember(FAMILY, "method", PAGER, "setCurrentItem(int)");
            Logger.printException(() -> "Could not advance after blocking; swipe remains available", error);
            return false;
        }
    }

    /**
     * Runs the advance once the feed's window has focus again, which is when the share sheet has
     * closed, and drops it when that takes longer than {@link #SHEET_WAIT_MS}.
     */
    private void waitForFocus(View view) {
        if (waiting) return;
        waiting = true;
        long deadline = SystemClock.uptimeMillis() + SHEET_WAIT_MS;
        ViewTreeObserver.OnWindowFocusChangeListener[] listener = new ViewTreeObserver.OnWindowFocusChangeListener[1];
        Runnable[] timeout = new Runnable[1];
        Runnable stop = () -> {
            if (view.getViewTreeObserver().isAlive()) {
                view.getViewTreeObserver().removeOnWindowFocusChangeListener(listener[0]);
            }
        };
        listener[0] = hasFocus -> {
            if (!hasFocus) return;
            stop.run();
            view.removeCallbacks(timeout[0]);
            if (SystemClock.uptimeMillis() > deadline) {
                used = true;
                return;
            }
            waitsForFocus = false;
            // The focus change is handed out before the window settles; take the next frame.
            view.post(this::advance);
        };
        timeout[0] = () -> {
            stop.run();
            used = true;
        };
        view.getViewTreeObserver().addOnWindowFocusChangeListener(listener[0]);
        view.postDelayed(timeout[0], SHEET_WAIT_MS);
    }

    private static boolean feedAvailable(Activity activity) {
        return feedUnderSheet(activity) && activity.hasWindowFocus();
    }

    private static boolean feedUnderSheet(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed()
                && !SessionBudget.isLocked()
                && FeedVisibility.isOnFeed(activity) && !FeedVisibility.isCommentSheetVisible(activity)
                && !FeedVisibility.isStoryVisible(activity);
    }

    private static View findPager(View view) {
        if (view == null || !view.isShown() || !view.getGlobalVisibleRect(new Rect())) return null;
        if (PAGER.equals(view.getClass().getName())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findPager(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
