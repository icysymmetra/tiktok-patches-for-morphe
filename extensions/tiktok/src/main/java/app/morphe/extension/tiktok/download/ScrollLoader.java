/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * Loads more of a TikTok list the way a person does (#549): it scrolls the list on screen, and
 * TikTok's own scroll listener asks for the next page. Nothing here sends a request.
 *
 * <p>One scroll goes out every {@link #STEP_MS}, so two pages are never asked for closer
 * together than that. It stops at the count asked for, at the bottom of the list once nothing
 * more has come for {@link #QUIET_MS} ({@link #STALL_MS} while it still scrolls), and at once
 * when the screen loses its window focus
 * (a CAPTCHA, a sign-in prompt, a sheet or the notification shade over it) or is left. A list
 * that can say it has no more ({@link AtEnd}) ends one look after it says so, since a list can
 * keep scrolling past its own end (suggested accounts below a short Followers list).
 */
public final class ScrollLoader {
    /** Between scrolls, and so between pages: at least the 1.5 seconds a person takes. */
    public static final long STEP_MS = 1600L;
    /** At the bottom with nothing new for this long, the list has ended or TikTok has stopped. */
    public static final long QUIET_MS = 8000L;
    /**
     * Still scrolling with nothing new for this long: an error row or a stalled page at the
     * bottom, so the load ends rather than scrolling on.
     */
    public static final long STALL_MS = 30_000L;

    /** How a load ended. */
    public enum End {
        /** The count asked for was loaded. */
        ENOUGH,
        /** The list's bottom, with nothing more coming. */
        BOTTOM,
        /** The list said it has no more, and its rows were read again after that. */
        LIST_END,
        /** Something took the screen's window focus: a CAPTCHA, a dialog, a sheet. */
        COVERED,
        /** The screen or the list went away, or another tab took its place. */
        LEFT,
        /** {@link #stop} was called. */
        STOPPED
    }

    /** How many rows of interest the list holds now. Main thread. */
    public interface Rows {
        int count();
    }

    /** Hears the end once, on the main thread. */
    public interface Ended {
        void ended(End end, int count);
    }

    /** Whether the list itself says it has nothing more to load. Main thread. */
    public interface AtEnd {
        boolean reached();
    }

    private final WeakReference<Activity> screen;
    private final WeakReference<View> list;
    private final int wanted;
    private final Rows rows;
    @Nullable private final AtEnd atEnd;
    private final Ended ended;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private int seen = -1;
    private long grewAt;
    private int scrolls;
    private boolean endSeen;
    private boolean finished;
    private volatile boolean stopped;

    private ScrollLoader(Activity screen, View list, int wanted, Rows rows, @Nullable AtEnd atEnd, Ended ended) {
        this.screen = new WeakReference<>(screen);
        this.list = new WeakReference<>(list);
        this.wanted = wanted;
        this.rows = rows;
        this.atEnd = atEnd;
        this.ended = ended;
    }

    /** Starts loading on the main thread; the first look comes at once, the first scroll with it. */
    public static ScrollLoader start(Activity screen, View list, int wanted, Rows rows, Ended ended) {
        return start(screen, list, wanted, rows, null, ended);
    }

    /** As above, for a list that can say it has no more: it ends one look after it says so. */
    public static ScrollLoader start(Activity screen, View list, int wanted, Rows rows,
            @Nullable AtEnd atEnd, Ended ended) {
        ScrollLoader loader = new ScrollLoader(screen, list, wanted, rows, atEnd, ended);
        loader.handler.post(loader.tick);
        return loader;
    }

    /** Ends the load at its next look, which is within {@link #STEP_MS}. */
    public void stop() {
        stopped = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    /** How many scrolls this load has sent. */
    int scrolls() {
        return scrolls;
    }

    private void tick() {
        if (finished) return;
        int count = -1;
        try {
            Activity activity = screen.get();
            View view = list.get();
            if (stopped) {
                finish(End.STOPPED, seen);
                return;
            }
            if (activity == null || activity.isFinishing() || activity.isDestroyed() || view == null
                    || !view.isAttachedToWindow() || !view.isShown() || !mostlyOnScreen(view)) {
                finish(End.LEFT, seen);
                return;
            }
            if (!activity.hasWindowFocus()) {
                finish(End.COVERED, seen);
                return;
            }
            count = rows.count();
            // A stop heard while the rows were counted (an anti-crawler event, Stop) goes before
            // the scroll this look would send.
            if (stopped) {
                finish(End.STOPPED, count);
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (count > seen) {
                seen = count;
                grewAt = now;
            }
            if (count >= wanted) {
                finish(End.ENOUGH, count);
                return;
            }
            // The list says it has no more. Its last page's rows can reach the list a moment after
            // the word, so one more look reads them, with no scroll sent meanwhile.
            if (atEnd != null && atEnd.reached()) {
                if (endSeen) {
                    finish(End.LIST_END, count);
                    return;
                }
                endSeen = true;
                handler.postDelayed(tick, STEP_MS);
                return;
            }
            endSeen = false;
            boolean more = view.canScrollVertically(1);
            if (now - grewAt >= (more ? STALL_MS : QUIET_MS)) {
                finish(End.BOTTOM, count);
                return;
            }
            if (more) {
                view.scrollBy(0, Math.max(1, view.getHeight() * 3 / 4));
                scrolls++;
            }
            handler.postDelayed(tick, STEP_MS);
        } catch (Throwable failure) {
            Logger.printException(() -> "The paced list load stopped on an error", failure);
            finish(End.LEFT, Math.max(seen, count));
        }
    }

    private void finish(End end, int count) {
        if (finished) return;
        finished = true;
        handler.removeCallbacks(tick);
        int loaded = Math.max(0, count);
        int sent = scrolls;
        Logger.printInfo(() -> "Paced list load ended: " + end + " with " + loaded + " rows after " + sent + " scrolls");
        ended.ended(end, loaded);
    }

    /** Whether the view is a RecyclerView, read by name so nothing here needs RecyclerView itself. */
    public static boolean isList(@Nullable View view) {
        for (Class<?> type = view == null ? null : view.getClass(); type != null && type != View.class;
             type = type.getSuperclass()) {
            if ("RecyclerView".equals(type.getSimpleName())) return true;
        }
        return false;
    }

    /**
     * Whether at least half the view's width is on the screen. A pager keeps the pages beside the
     * one shown attached and visible, only moved aside, so a list on a tab swiped away is still
     * shown by every other test. A view not laid out yet has nothing to judge by and passes.
     */
    public static boolean mostlyOnScreen(View view) {
        if (view.getWidth() <= 0 || view.getHeight() <= 0) return true;
        android.graphics.Rect shown = new android.graphics.Rect();
        return view.getGlobalVisibleRect(shown) && shown.width() * 2 >= view.getWidth();
    }

    /** Every list under {@code root} that is on screen now, outermost first. */
    public static List<View> listsShown(@Nullable View root) {
        List<View> lists = new ArrayList<>();
        if (root == null) return lists;
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(root);
        while (!views.isEmpty()) {
            View view = views.poll();
            if (!view.isShown()) continue;
            if (isList(view)) lists.add(view);
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) views.add(group.getChildAt(i));
            }
        }
        return lists;
    }

    /**
     * Runs {@code then} once the screen has its window focus back, which a sheet closing over it
     * gives it, or {@code gaveUp} after {@code waitMs}. A listener hears the focus come back, since
     * a static screen draws nothing new once a sheet has gone.
     */
    public static void whenFocused(Activity activity, long waitMs, Runnable then, Runnable gaveUp) {
        if (activity.hasWindowFocus()) {
            then.run();
            return;
        }
        View root = activity.getWindow().getDecorView();
        android.view.ViewTreeObserver observer = root.getViewTreeObserver();
        Handler handler = new Handler(Looper.getMainLooper());
        boolean[] done = {false};
        android.view.ViewTreeObserver.OnWindowFocusChangeListener[] listener = {null};
        Runnable timeout = () -> {
            if (done[0]) return;
            done[0] = true;
            root.getViewTreeObserver().removeOnWindowFocusChangeListener(listener[0]);
            gaveUp.run();
        };
        listener[0] = hasFocus -> {
            if (!hasFocus || done[0]) return;
            done[0] = true;
            handler.removeCallbacks(timeout);
            // Removed after this call: a listener can't take itself out while the list is read.
            handler.post(() -> root.getViewTreeObserver().removeOnWindowFocusChangeListener(listener[0]));
            then.run();
        };
        observer.addOnWindowFocusChangeListener(listener[0]);
        handler.postDelayed(timeout, waitMs);
    }
}
