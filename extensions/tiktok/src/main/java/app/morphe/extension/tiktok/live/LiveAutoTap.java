/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Auto tap in LIVE rooms (#335). While the switch is on, a small chip sits in the room under the
 * Record chip. Tapping it starts sending taps to the host's side of the stream at a steady pace
 * with a little jitter, the same way a finger would: each tap goes in through the window as a touch down
 * and up, so the room's own like handling counts and batches them. Tapping it again stops.
 *
 * Taps wait while a real finger is on the screen, while a panel or the keyboard has the window,
 * and never land on anything that takes a tap. Tapping stops on its own when the room closes, a
 * swipe brings another room in front, TikTok goes to the background, the screen turns off or
 * locks, the switch goes off, Hushfeed is paused, or there's been nowhere safe to tap for a few
 * seconds. Main thread only.
 */
@SuppressWarnings("unused")
public final class LiveAutoTap {
    private LiveAutoTap() {
    }

    /** Why tapping ended. */
    enum End { STOPPED, LEFT_ROOM, OTHER_ROOM, BACKGROUND, SCREEN_OFF, SWITCHED_OFF, PANEL, NO_SPOT, FAILED }

    /** Where the diagnostic report says how the taps went: where they landed, or why they didn't. */
    static final String HOOK_FAMILY = "LIVE auto tap";

    static final int MIN_RATE = 1;
    static final int MAX_RATE = 8;
    static final int DEFAULT_RATE = 4;
    /** No two taps are closer than this, whatever the jitter: the 8 a second cap. */
    static final long MIN_GAP_MS = 1000 / MAX_RATE;
    /** How often a held loop looks again; never sooner than {@link #MIN_GAP_MS}. */
    static final long HOLD_CHECK_MS = 250;
    /** The first tap comes this long after the chip is tapped. */
    static final long FIRST_TAP_MS = 300;
    /** A real touch holds the taps until this long after the finger lifts. */
    static final long FINGER_GRACE_MS = 400;
    /** The window losing focus this soon after a tap means the tap opened something. */
    static final long PANEL_AFTER_TAP_MS = 800;
    /** A hold is judged this long after the system's long press, once a menu it opened has the window. */
    static final long HOLD_SETTLE_MS = 150;
    /** With nowhere safe to tap for this long in a row, tapping stops and a toast says so. */
    static final long NO_SPOT_MS = 3000;
    /** Taps held this long in a row get one log line a run saying what holds them. */
    static final long HELD_NOTE_MS = 2000;

    public static final String[] RATE_LABELS = {"2 taps a second", "4 taps a second", "6 taps a second", "8 taps a second"};
    public static final String[] RATE_VALUES = {"2", "4", "6", "8"};

    private static final long TICK_MS = 1000;
    /** Right under the Record chip (132dp plus its 48dp and the 8dp gap), so the two never trade places. */
    private static final int TOP_DP = 188;
    private static final int GAP_DP = 8;
    /** Space kept between a tap and anything that takes one. */
    private static final int CLEAR_DP = 16;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final Random RANDOM = new Random();

    private static WeakReference<Activity> host = new WeakReference<>(null);
    private static WeakReference<Object> tappingPage = new WeakReference<>(null);
    private static String tappingRoom;
    private static TextView chip;
    private static Loop loop;
    private static WeakReference<Application> callbacksOn = new WeakReference<>(null);

    // The finger watch: on the window only while tapping runs.
    private static Window watchedWindow;
    private static Window.Callback watchedInner;
    private static Window.Callback watchProxy;
    private static boolean watching;
    private static boolean injecting;
    private static boolean fingerDown;
    private static long lastFingerAt;
    private static long lastTapAt;
    private static int upGeneration;
    // The injected tap still waiting for its up, so a stop can end it rather than leave it pressed (#335).
    private static WeakReference<View> liftDecor = new WeakReference<>(null);
    private static long liftDownAt;
    private static float liftX;
    private static float liftY;
    // A finger held still in menu mode stops the taps (#359): TikTok won't open its LIVE menu that soon after a like.
    private static int gesture;
    private static boolean fingerMoved;
    private static float downX;
    private static float downY;
    private static int touchSlop;

    // What a run has told the log so far: each note goes out once a run (#335).
    private static boolean tapNoted;
    private static boolean noSpotNoted;
    private static boolean heldNoted;
    private static long heldSince;
    private static String lastNoSpot;

    /** True while the switch is on and Hushfeed isn't paused. */
    static boolean enabled() {
        return SettingsStatus.liveControlsEnabled && Settings.LIVE_AUTO_TAP.get() && !Setting.isPaused();
    }

    /** True while a tap Auto tap made is going through the window, so a touch watcher can skip it. */
    public static boolean isInjecting() {
        return injecting;
    }

    /** True while Auto tap is offered in the menu from holding the middle of a LIVE (#359). */
    public static boolean inMenu() {
        return enabled() && LiveRecordChip.buttonsInMenu();
    }

    /** What Auto tap's row in that menu says, which is what a tap on it will do. */
    public static String menuLabel() {
        return loop != null ? L10n.t("Stop tapping this LIVE") : L10n.t("Auto tap");
    }

    /**
     * Auto tap's row was tapped. With no chip to show it, a toast says what happened. Taps wait for
     * the menu to close, like they wait for any panel, and an earlier run's last tap is forgotten
     * so the menu holding the window isn't taken for something that tap opened.
     */
    public static void menuTap() {
        try {
            if (loop != null) {
                stop(End.STOPPED);
                Utils.showToastShort(L10n.t("Auto tap stopped"));
                return;
            }
            lastTapAt = 0;
            start();
            if (loop != null) Utils.showToastShort(L10n.t("Auto tap started"));
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not use Auto tap from the LIVE menu", failure);
            stop(End.FAILED);
        }
    }

    /** The rate a stored value asks for, held between 1 and 8 taps a second. */
    static int rate(String value) {
        int parsed;
        try {
            parsed = Integer.parseInt(value == null ? "" : value.trim());
        } catch (NumberFormatException unreadable) {
            return DEFAULT_RATE;
        }
        return Math.max(MIN_RATE, Math.min(MAX_RATE, parsed));
    }

    /** Called by the Record chip's room watch as a LIVE room page resumes in {@code activity}. */
    static void roomResumed(Activity activity) {
        try {
            if (activity == null) return;
            host = new WeakReference<>(activity);
            registerCallbacks(activity);
            tick();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not set up LIVE auto tap", failure);
        }
    }

    // ---- the loop ---------------------------------------------------------------------------

    /**
     * Paces the taps. Each step first asks whether tapping must end, then whether it must wait,
     * and only then taps and schedules the next step 1000/rate ms away with plus or minus a
     * quarter of jitter, never under {@link #MIN_GAP_MS}. Steps that find nowhere to tap for
     * {@link #NO_SPOT_MS} in a row end it ({@link End#NO_SPOT}) rather than leave it counting 0.
     * A stop turns every step still queued into nothing.
     */
    static final class Loop {
        interface Host {
            /** Why tapping must end now, or null to carry on. */
            End stopReason();
            /** Whether to skip this tap and look again shortly. */
            boolean holding();
            /** Sends one tap; false when there was nowhere free to tap. */
            boolean tap();
            void post(Runnable step, long delayMs);
            void stopped(End why, int taps);
        }

        private final Host host;
        private final int rate;
        private final Random random;
        private int generation;
        private boolean running;
        private int taps;
        private int misses;

        Loop(Host host, int rate, Random random) {
            this.host = host;
            this.rate = Math.max(MIN_RATE, Math.min(MAX_RATE, rate));
            this.random = random;
        }

        void start() {
            if (running) return;
            running = true;
            taps = 0;
            misses = 0;
            int current = ++generation;
            host.post(() -> step(current), FIRST_TAP_MS);
        }

        void stop(End why) {
            if (!running) return;
            running = false;
            generation++;
            host.stopped(why, taps);
        }

        boolean running() {
            return running;
        }

        int taps() {
            return taps;
        }

        int rate() {
            return rate;
        }

        /** Steps in a row with nowhere to tap before tapping ends: {@link #NO_SPOT_MS} at this rate, at least 3. */
        int missLimit() {
            return (int) Math.max(3, NO_SPOT_MS * rate / 1000);
        }

        long nextGap() {
            long gap = Math.round(1000.0 / rate * (0.75 + 0.5 * random.nextDouble()));
            return Math.max(MIN_GAP_MS, gap);
        }

        private void step(int current) {
            if (!running || current != generation) return;
            End why = host.stopReason();
            if (why != null) {
                stop(why);
                return;
            }
            if (host.holding()) {
                host.post(() -> step(current), HOLD_CHECK_MS);
                return;
            }
            if (host.tap()) {
                taps++;
                misses = 0;
            } else if (++misses >= missLimit()) {
                stop(End.NO_SPOT);
                return;
            }
            if (running && current == generation) host.post(() -> step(current), nextGap());
        }
    }

    private static final Loop.Host LIVE_HOST = new Loop.Host() {
        @Override public End stopReason() {
            return reasonToStop();
        }

        @Override public boolean holding() {
            String why = holdReason();
            noteHeld(why, SystemClock.uptimeMillis());
            return why != null;
        }

        @Override public boolean tap() {
            Activity activity = host.get();
            return activity != null && tapOnce(activity, RANDOM);
        }

        @Override public void post(Runnable step, long delayMs) {
            HANDLER.postDelayed(() -> {
                try {
                    step.run();
                } catch (Throwable failure) {
                    Logger.printException(() -> "LIVE auto tap failed", failure);
                    stop(End.FAILED);
                }
            }, delayMs);
        }

        @Override public void stopped(End why, int taps) {
            loop = null;
            unwatch();
            Logger.printDebug(() -> "LIVE auto tap stopped (" + why + ") after " + taps + " taps");
            if (why == End.PANEL) {
                skipSpots = skipAfterCard(skipSpots, lastSpot);
                Utils.showToastShort(L10n.t("Auto tap stopped"));
            } else if (why == End.NO_SPOT) {
                Utils.showToastShort(L10n.t("Auto tap stopped. No safe spot to tap."));
            }
            refresh();
        }
    };

    private static void start() {
        Activity activity = host.get();
        if (activity == null || !enabled() || loop != null) return;
        Object front = LiveRecordChip.pageInFront(activity);
        if (front == null) return;
        tappingPage = new WeakReference<>(front);
        tappingRoom = LiveRecordChip.roomKey(LiveRecordChip.roomOf(front));
        if (!sameRoom(skipRoom, tappingRoom)) {
            skipRoom = tappingRoom;
            skipSpots = 0;
        }
        lastSpot = -1;
        tapNoted = false;
        noSpotNoted = false;
        heldNoted = false;
        heldSince = 0;
        watch(activity.getWindow());
        Loop started = new Loop(LIVE_HOST, rate(Settings.LIVE_AUTO_TAP_RATE.get()), RANDOM);
        loop = started;
        started.start();
        refresh();
        scheduleTick();
    }

    private static void stop(End why) {
        Loop running = loop;
        if (running != null) running.stop(why);
    }

    /** Why the running loop must end, or null while the room it started in is still in front. */
    private static End reasonToStop() {
        if (!enabled()) return End.SWITCHED_OFF;
        Activity activity = host.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return End.LEFT_ROOM;
        if (!screenOn(activity)) return End.SCREEN_OFF;
        Window window = activity.getWindow();
        View decor = window == null ? null : window.getDecorView();
        if (decor == null || !decor.isShown()) return End.BACKGROUND;
        if (openedSomething(decor.hasWindowFocus(), lastTapAt, lastFingerAt, SystemClock.uptimeMillis())) {
            return End.PANEL;
        }
        Object front = LiveRecordChip.pageInFront(activity);
        if (front == null) return End.LEFT_ROOM;
        if (front != tappingPage.get()) {
            // A page can be rebuilt for the same LIVE; only another room ends the taps.
            if (!sameRoom(tappingRoom, LiveRecordChip.roomKey(LiveRecordChip.roomOf(front)))) return End.OTHER_ROOM;
            tappingPage = new WeakReference<>(front);
        }
        return null;
    }

    /** A window that lost focus right after a tap, with no finger since, was opened by that tap. */
    static boolean openedSomething(boolean focused, long lastTap, long lastFinger, long now) {
        return !focused && lastTap > 0 && lastTap >= lastFinger && now - lastTap < PANEL_AFTER_TAP_MS;
    }

    /** A room whose id can't be read never counts as the same one, so an unreadable swipe still stops. */
    static boolean sameRoom(String started, String now) {
        return started != null && started.equals(now);
    }

    /** What holds the taps: a finger on the screen, a panel holding the window, or typing; null for nothing. */
    private static String holdReason() {
        if (fingerHolds(fingerDown, lastFingerAt, SystemClock.uptimeMillis())) return "finger on the screen";
        Activity activity = host.get();
        Window window = activity == null ? null : activity.getWindow();
        if (window == null) return "no window";
        if (!window.getDecorView().hasWindowFocus()) return "window not focused";
        View focus = activity.getCurrentFocus();
        return focus instanceof EditText && focus.isShown() ? "typing" : null;
    }

    /** Once a run, taps held {@link #HELD_NOTE_MS} in a row say why in the log and the diagnostic report. */
    private static void noteHeld(String why, long now) {
        if (why == null) {
            heldSince = 0;
            return;
        }
        if (heldSince == 0) heldSince = now;
        if (heldNoted || now - heldSince < HELD_NOTE_MS) return;
        heldNoted = true;
        long held = now - heldSince;
        Logger.printDebug(() -> "LIVE auto tap held for " + held + " ms: " + why);
        HookStatus.bound(HOOK_FAMILY, "held: " + why);
    }

    static boolean fingerHolds(boolean down, long lastFinger, long now) {
        return down || (lastFinger > 0 && now - lastFinger < FINGER_GRACE_MS);
    }

    private static boolean screenOn(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (power != null && !power.isInteractive()) return false;
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard == null || !keyguard.isKeyguardLocked();
    }

    // ---- one tap ----------------------------------------------------------------------------

    /**
     * Where the taps go, as fractions of the room's width and height, tried in this order. All five
     * sit on the host's side: in a battle the other creator's half opens their card when tapped
     * (#335). In a room with only the host, the left side likes the same as the middle.
     *
     * In a guest grid the room's like layer opens a seat's card or the gift panel when a tap lands
     * over that seat, the host's seat too, even where none of the seat's own views take it. So the
     * seats are kept clear, and when that rules out all five, the taps go to open room just above
     * the seats ({@link #ABOVE_SEATS}) or, failing that, just below them ({@link #BELOW_SEATS}),
     * which like the room the same as open space does. A seat covering half the room or more is
     * the host's own picture with guests along its edge, and taps on it like as in a solo room.
     *
     * A battle is two seats side by side that split the room ({@link #splitHost}), or any room
     * showing a battle's countdown ({@link #BATTLE_ID}), and a tap on the host's pane, the left
     * one, opens nothing. The rows above and below the panes are the battle's own bars there (the
     * host's name, the score, the top supporters), drawn by a Lynx page whose parts take no tap
     * TikTok lists, so in a battle the taps go to the middle of the host's pane as measured on
     * screen ({@link #PANE_SPOTS}), then to a finer grid across it ({@link #PANE_GRID_SPOTS}),
     * clear of its edges, the other seats and every Lynx part, or don't go out at all. The same
     * page lays a layer over each pane for what it shows on it (the win streak badge); that layer
     * passes taps on, so only what sits on it counts ({@link #paneLayer}).
     */
    private static final float[][] SPOTS = {{0.25f, 0.38f}, {0.25f, 0.30f}, {0.25f, 0.46f}, {0.15f, 0.38f}, {0.36f, 0.38f}};
    /**
     * Where the taps go in a battle, as fractions of the host's pane, tried in this order. Index
     * for index they stand in for {@link #SPOTS}, so a spot skipped after opening a card stays
     * skipped whichever layout the room shows next.
     */
    private static final float[][] PANE_SPOTS = {{0.5f, 0.5f}, {0.5f, 0.38f}, {0.5f, 0.62f}, {0.3f, 0.5f}, {0.7f, 0.5f}};
    /** The spot index for taps in the open row above a guest grid's seats. */
    static final int ABOVE_SEATS = SPOTS.length;
    /** The spot index for taps in the open row between a guest grid's seats and the chat. */
    static final int BELOW_SEATS = SPOTS.length + 1;
    /** The spot index for taps on the finer grid across a battle's host pane. */
    static final int PANE_GRID = BELOW_SEATS + 1;
    /** Every spot a room without a battle tries, skipped. */
    private static final int ROOM_SPOTS = (1 << (BELOW_SEATS + 1)) - 1;
    /** Every spot a battle tries, skipped. */
    private static final int BATTLE_SPOTS = (1 << SPOTS.length) - 1 | 1 << PANE_GRID;
    /**
     * The finer grid across the host's pane, as fractions of it, tried nearest the middle first
     * once something covers all five {@link #PANE_SPOTS}. It keeps to the middle half of the
     * pane's height, well inside the score bar and timer above it and the supporters under it.
     */
    private static final float[][] PANE_GRID_SPOTS = paneGrid();
    /** Across a row by a guest grid, the places tried, from the host's side out, as fractions of the room's width. */
    private static final float[] ROW_SPOTS = {0.25f, 0.15f, 0.36f, 0.06f, 0.45f, 0.55f, 0.65f, 0.75f, 0.85f, 0.94f};
    /** How far into the room's top and bottom a row by a guest grid may go: past it are the room's own bars. */
    private static final float ROW_EDGE = 0.15f;
    /** How far under a guest grid's seats the row below them may go, as a fraction of the room's height. */
    private static final float BELOW_GAP = 0.06f;
    /** A guest grid seat's id name in TikTok's LIVE layouts. */
    private static final String SEAT_ID = "ttlive_link_layout_layer_mic_window";
    /** The seat id once looked up, 0 when TikTok has none; -1 until then. */
    private static int seatId = -1;
    /**
     * A battle's countdown. It's attached to the room (though not always shown) only while a
     * battle runs, whatever shape its panes take.
     */
    private static final String BATTLE_ID = "tv_pk_countdown_value";
    /** The countdown id once looked up, 0 when TikTok has none; -1 until then. */
    private static int battleId = -1;
    /** The view TikTok draws its Lynx pages in, the battle's score bar and name tags among them. */
    private static final String LYNX_VIEW = "com.lynx.tasm.LynxView";

    // A spot whose tap opened a card is skipped the next time tapping starts in that room.
    private static String skipRoom;
    private static int skipSpots;
    private static int lastSpot = -1;

    /**
     * A point in a {@code width} by {@code height} room to tap, kept {@code clear} pixels away from
     * every rect in {@code taken} and every seat smaller than half the room, and off the spots set
     * in {@code skip}, as {x, y, spot index}, or null when every spot is covered. Each spot moves up
     * to 3% of the room each way, and the rows by a guest grid start a little nearer or farther,
     * so the taps don't all hit one pixel.
     */
    static float[] tapPoint(int width, int height, List<Rect> taken, List<Rect> seats, int clear, int skip,
            Random random) {
        return pickPoint(width, height, taken, seats, new ArrayList<>(), false, clear, skip, random);
    }

    /**
     * {@link #tapPoint} for a room that may be in a battle: {@code drawn} holds the room's Lynx
     * parts, and {@code battle} says the room shows a battle's countdown, so it's a battle whatever
     * shape its seats take.
     */
    static float[] pickPoint(int width, int height, List<Rect> taken, List<Rect> seats, List<Rect> drawn,
            boolean battle, int clear, int skip, Random random) {
        if (width <= 0 || height <= 0) return null;
        Rect pane = hostPane(width, height, seats, battle, clear);
        if (pane != null || battle) return inBattle(width, height, pane, taken, seats, drawn, clear, skip, random);
        List<Rect> small = new ArrayList<>();
        int top = height;
        int bottom = 0;
        for (Rect seat : seats) {
            if (background(seat, width, height)) continue;
            small.add(seat);
            top = Math.min(top, seat.top);
            bottom = Math.max(bottom, seat.bottom);
        }
        for (int i = 0; i < SPOTS.length; i++) {
            if ((skip & (1 << i)) != 0) continue;
            float x = width * (SPOTS[i][0] + (random.nextFloat() - 0.5f) * 0.06f);
            float y = height * (SPOTS[i][1] + (random.nextFloat() - 0.5f) * 0.06f);
            if (free(x, y, small, clear) && free(x, y, taken, clear)) return new float[]{x, y, i};
        }
        if (small.isEmpty()) return null;
        // Rows a half clear apart, nearest the seats first, each tried from the host's side out.
        // The first row moves by up to a step, but never out of a band that has room for one.
        int step = Math.max(1, clear / 2);
        if ((skip & (1 << ABOVE_SEATS)) == 0) {
            int edge = Math.round(height * ROW_EDGE);
            int first = top - clear;
            for (int y = Math.max(first - random.nextInt(step), Math.min(first, edge + 1)); y > edge; y -= step) {
                float[] point = alongRow(width, y, taken, small, clear, ABOVE_SEATS, random);
                if (point != null) return point;
            }
        }
        if ((skip & (1 << BELOW_SEATS)) == 0) {
            // Only the gap right under the seats: lower down, the chat's lines take taps without
            // showing it, and tapping them likes nothing.
            int first = bottom + clear;
            int last = Math.min(first + Math.round(height * BELOW_GAP), Math.round(height * (1 - ROW_EDGE)));
            for (int y = Math.min(first + random.nextInt(step), Math.max(first, last)); y <= last; y += step) {
                float[] point = alongRow(width, y, taken, small, clear, BELOW_SEATS, random);
                if (point != null) return point;
            }
        }
        return null;
    }

    /** The host's pane, the left one of a battle's split or, in a room showing a battle's countdown, its biggest seat on the left; else null. */
    private static Rect hostPane(int width, int height, List<Rect> seats, boolean battle, int clear) {
        Rect pane = splitHost(width, height, seats, clear);
        return pane == null && battle ? battlePane(width, height, seats) : pane;
    }

    /**
     * Taps in a battle: the middle of the host's {@code pane}, at least {@code clear} inside its
     * edges, where the bars around it can't be, and clear of what takes a tap, every other seat
     * and every Lynx part in {@code drawn} but the pane's own layer. With all five spots covered,
     * the finer grid across the pane, under the same rules. With no pane measured, the host's
     * side of the room as in a solo room, clear of the same. Never the rows by the seats: there
     * they're the battle's bars, and a tap opens a profile or the ranking.
     */
    private static float[] inBattle(int width, int height, Rect pane, List<Rect> taken, List<Rect> seats,
            List<Rect> drawn, int clear, int skip, Random random) {
        List<Rect> blocked = blockedInBattle(width, height, pane, seats, drawn);
        for (int i = 0; i < SPOTS.length; i++) {
            if ((skip & (1 << i)) != 0) continue;
            float x;
            float y;
            if (pane != null) {
                x = pane.left + pane.width() * (PANE_SPOTS[i][0] + (random.nextFloat() - 0.5f) * 0.06f);
                y = pane.top + pane.height() * (PANE_SPOTS[i][1] + (random.nextFloat() - 0.5f) * 0.06f);
                if (!inside(x, y, pane, clear)) continue;
            } else {
                x = width * (SPOTS[i][0] + (random.nextFloat() - 0.5f) * 0.06f);
                y = height * (SPOTS[i][1] + (random.nextFloat() - 0.5f) * 0.06f);
            }
            if (free(x, y, blocked, clear) && free(x, y, taken, clear)) return new float[]{x, y, i};
        }
        if (pane == null || (skip & (1 << PANE_GRID)) != 0) return null;
        for (float[] spot : PANE_GRID_SPOTS) {
            float x = pane.left + pane.width() * (spot[0] + (random.nextFloat() - 0.5f) * 0.03f);
            float y = pane.top + pane.height() * (spot[1] + (random.nextFloat() - 0.5f) * 0.03f);
            if (inside(x, y, pane, clear) && free(x, y, blocked, clear) && free(x, y, taken, clear)) {
                return new float[]{x, y, PANE_GRID};
            }
        }
        return null;
    }

    /** What a battle's taps keep clear of besides the tap targets: the Lynx parts but the pane's own layer, and every other seat. */
    private static List<Rect> blockedInBattle(int width, int height, Rect pane, List<Rect> seats, List<Rect> drawn) {
        List<Rect> blocked = new ArrayList<>();
        for (Rect part : drawn) {
            if (pane == null || !paneLayer(part, pane)) blocked.add(part);
        }
        for (Rect seat : seats) {
            if (seat != pane && !background(seat, width, height)) blocked.add(seat);
        }
        return blocked;
    }

    /**
     * Whether a Lynx {@code part} covering half or more of the host's {@code pane} is the layer
     * the battle's page lays over it (534x934 over a 537x979 pane on a 1080x2316 S22). It holds
     * what the page shows on the pane, the win streak badge, and passes taps on to the room: taps
     * in the pane's middle liked battles before the layer was measured. What sits on it is
     * listed as parts of its own.
     */
    static boolean paneLayer(Rect part, Rect pane) {
        Rect overlap = new Rect();
        return overlap.setIntersect(part, pane) && area(overlap) * 2 >= area(pane);
    }

    private static boolean inside(float x, float y, Rect pane, int clear) {
        return x >= pane.left + clear && x <= pane.right - clear && y >= pane.top + clear && y <= pane.bottom - clear;
    }

    /** {@link #PANE_GRID_SPOTS}: five across and seven down, nearest the pane's middle first, a pane being about twice as tall as wide. */
    private static float[][] paneGrid() {
        float[] across = {0.5f, 0.35f, 0.65f, 0.2f, 0.8f};
        float[] down = {0.5f, 0.42f, 0.58f, 0.34f, 0.66f, 0.26f, 0.74f};
        float[][] grid = new float[across.length * down.length][];
        int next = 0;
        for (float y : down) {
            for (float x : across) grid[next++] = new float[]{x, y};
        }
        java.util.Arrays.sort(grid, (a, b) -> Float.compare(fromMiddle(a), fromMiddle(b)));
        return grid;
    }

    private static float fromMiddle(float[] spot) {
        float x = spot[0] - 0.5f;
        float y = (spot[1] - 0.5f) * 2;
        return x * x + y * y;
    }

    /** A seat covering half the room or more: the host's own picture behind everything else. */
    private static boolean background(Rect seat, int width, int height) {
        return (long) seat.width() * seat.height() * 2 >= (long) width * height;
    }

    /**
     * The host's pane when the room's two biggest seats are pictures side by side splitting its
     * width between them, each at least two fifths of it and level within {@code clear}, as in a
     * battle, with every other seat inside one of them (a guest on a team) or behind them both;
     * else null. The host's pane is the left one.
     */
    private static Rect splitHost(int width, int height, List<Rect> seats, int clear) {
        Rect first = null;
        Rect second = null;
        for (Rect seat : seats) {
            if (background(seat, width, height)) continue;
            if (first == null || area(seat) > area(first)) {
                second = first;
                first = seat;
            } else if (second == null || area(seat) > area(second)) {
                second = seat;
            }
        }
        if (second == null) return null;
        boolean firstLeft = first.left <= second.left;
        Rect left = firstLeft ? first : second;
        Rect right = firstLeft ? second : first;
        boolean spans = left.left <= clear && right.right >= width - clear && left.right <= right.left + clear;
        boolean level = Math.abs(left.top - right.top) <= clear && Math.abs(left.bottom - right.bottom) <= clear;
        boolean halves = left.width() * 5L >= width * 2L && right.width() * 5L >= width * 2L;
        if (!spans || !level || !halves) return null;
        for (Rect seat : seats) {
            if (seat == left || seat == right || background(seat, width, height)) continue;
            if (!within(seat, left, clear) && !within(seat, right, clear)) return null;
        }
        return left;
    }

    /**
     * The host's pane in a room showing a battle's countdown whose seats don't split it cleanly:
     * the biggest seat on the left half, the top one of two about that size. Null with none there.
     */
    private static Rect battlePane(int width, int height, List<Rect> seats) {
        Rect best = null;
        for (Rect seat : seats) {
            if (background(seat, width, height) || seat.centerX() * 2 >= width) continue;
            if (best == null || area(seat) * 10 > area(best) * 11
                    || (area(seat) * 11 >= area(best) * 10 && seat.top < best.top)) {
                best = seat;
            }
        }
        return best;
    }

    private static long area(Rect rect) {
        return (long) rect.width() * rect.height();
    }

    private static boolean within(Rect inner, Rect outer, int clear) {
        return inner.left >= outer.left - clear && inner.right <= outer.right + clear
                && inner.top >= outer.top - clear && inner.bottom <= outer.bottom + clear;
    }

    /** The first free place across the row at {@code y}, moved up to 1.5% of the room each way, as {x, y, spot}. */
    private static float[] alongRow(int width, int y, List<Rect> taken, List<Rect> seats, int clear, int spot,
            Random random) {
        for (float at : ROW_SPOTS) {
            float x = width * (at + (random.nextFloat() - 0.5f) * 0.03f);
            if (x > 0 && x < width && free(x, y, seats, clear) && free(x, y, taken, clear)) {
                return new float[]{x, y, spot};
            }
        }
        return null;
    }

    /**
     * The spots to skip once the tap at {@code spot} opened a card; when every spot a room or a
     * battle tries has, they all get another go.
     */
    static int skipAfterCard(int skip, int spot) {
        if (spot < 0 || spot > PANE_GRID) return skip;
        int next = skip | (1 << spot);
        return (next & ROOM_SPOTS) == ROOM_SPOTS || (next & BATTLE_SPOTS) == BATTLE_SPOTS ? 0 : next;
    }

    /** Whether ({@code x}, {@code y}) is {@code clear} pixels from every rect in {@code taken}. */
    private static boolean free(float x, float y, List<Rect> taken, int clear) {
        for (Rect rect : taken) {
            if (x > rect.left - clear && x < rect.right + clear && y > rect.top - clear && y < rect.bottom + clear) {
                return false;
            }
        }
        return true;
    }

    // ---- what the log says ------------------------------------------------------------------

    /**
     * Why {@link #pickPoint} found nowhere to tap, as {kind, detail}: the kind names the layout
     * and what covered it, short enough for the diagnostic report, and the detail gives the
     * host's pane and each rect over the place the taps go, in the room's pixels (#335).
     */
    static String[] whyNoSpot(int width, int height, List<Rect> taken, List<Rect> seats, List<Rect> drawn,
            boolean battle, int clear, int skip) {
        Rect pane = hostPane(width, height, seats, battle, clear);
        StringBuilder detail = new StringBuilder().append(width).append('x').append(height)
                .append(battle ? ", battle countdown" : "").append(", ").append(seats.size()).append(" seats")
                .append(", skipped ").append(Integer.toBinaryString(skip));
        String where;
        Rect reach;
        if (pane != null) {
            detail.append(", host pane ").append(pane.toShortString());
            if ((skip & BATTLE_SPOTS) == BATTLE_SPOTS) return new String[]{"battle pane, every spot skipped", detail.toString()};
            where = "battle pane";
            // Where a tap in the pane may go: clear of its edges.
            reach = new Rect(pane);
            reach.inset(clear, clear);
        } else {
            where = battle ? "battle with no host pane, host side" : seats.isEmpty() ? "host side" : "guest grid";
            // Where the room's five spots can move to.
            reach = new Rect(Math.round(width * 0.12f), Math.round(height * 0.27f), Math.round(width * 0.39f),
                    Math.round(height * 0.49f));
        }
        List<Rect> parts = new ArrayList<>();
        List<Rect> layers = new ArrayList<>();
        for (Rect part : drawn) (pane != null && paneLayer(part, pane) ? layers : parts).add(part);
        List<Rect> others = new ArrayList<>();
        for (Rect seat : seats) {
            if (seat != pane && !background(seat, width, height)) others.add(seat);
        }
        List<String> by = new ArrayList<>();
        if (covering("tap target", taken, reach, clear, detail) > 0) by.add("tap targets");
        if (covering("Lynx part", parts, reach, clear, detail) > 0) by.add("Lynx parts");
        if (covering("seat", others, reach, clear, detail) > 0) by.add("seats");
        covering("pane layer (passes taps)", layers, reach, clear, detail);
        String kind = where + " covered by " + (by.isEmpty() ? "nothing listed" : android.text.TextUtils.join(" and ", by));
        return new String[]{kind, detail.toString()};
    }

    /** Adds each of {@code rects} within {@code clear} of {@code reach} to {@code out}, the first six by name; returns how many. */
    private static int covering(String label, List<Rect> rects, Rect reach, int clear, StringBuilder out) {
        int found = 0;
        for (Rect rect : rects) {
            if (rect.right + clear <= reach.left || rect.left - clear >= reach.right
                    || rect.bottom + clear <= reach.top || rect.top - clear >= reach.bottom) {
                continue;
            }
            if (found++ < 6) out.append(", ").append(label).append(' ').append(rect.toShortString());
        }
        if (found > 6) out.append(", ").append(found - 6).append(" more ").append(label).append("(s)");
        return found;
    }

    /** Where a tap at {@code spot} went, as {kind, detail}, for the run's first tap in the log and the diagnostic report. */
    static String[] tapPlace(int width, int height, List<Rect> seats, boolean battle, int clear, int spot) {
        if (spot == ABOVE_SEATS) return new String[]{"row above the seats", seats.size() + " seats"};
        if (spot == BELOW_SEATS) return new String[]{"row below the seats", seats.size() + " seats"};
        Rect pane = hostPane(width, height, seats, battle, clear);
        if (pane != null) {
            return new String[]{spot == PANE_GRID ? "battle pane grid" : "battle pane spot",
                    "spot " + spot + ", host pane " + pane.toShortString() + (battle ? ", battle countdown" : "")};
        }
        return new String[]{battle ? "battle, host side" : "host side", "spot " + spot + ", " + seats.size() + " seats"};
    }

    /**
     * Every visible guest grid seat under {@code root}, in {@code area}'s coordinates. A seat opens
     * a card or the gift panel wherever it's tapped, even where none of its own views take a tap.
     */
    static void seats(View root, int seat, Rect area, List<Rect> out) {
        if (seat == 0 || root.getVisibility() != View.VISIBLE) return;
        if (root.getId() == seat) {
            Rect rect = new Rect();
            if (root.getGlobalVisibleRect(rect)) {
                rect.offset(-area.left, -area.top);
                out.add(rect);
            }
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) seats(group.getChildAt(i), seat, area, out);
        }
    }

    static int seatId(Context context) {
        if (seatId == -1) seatId = context.getResources().getIdentifier(SEAT_ID, "id", context.getPackageName());
        return seatId;
    }

    static int battleId(Context context) {
        if (battleId == -1) battleId = context.getResources().getIdentifier(BATTLE_ID, "id", context.getPackageName());
        return battleId;
    }

    /**
     * Whether the room on screen under {@code root} holds a battle's countdown. It's often hidden
     * itself, so what counts is that the nearest shown view holding it is on screen: a room the
     * pager keeps ready above or below this one holds its own, off screen.
     */
    static boolean battling(View root, int countdown) {
        if (countdown == 0) return false;
        if (root.getId() == countdown) {
            View shown = root;
            while (shown != null && !shown.isShown()) {
                shown = shown.getParent() instanceof View ? (View) shown.getParent() : null;
            }
            return shown != null && shown.getGlobalVisibleRect(new Rect());
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (battling(group.getChildAt(i), countdown)) return true;
            }
        }
        return false;
    }

    /**
     * What TikTok's Lynx pages draw over the room, in {@code area}'s coordinates. Their parts
     * take taps without being clickable views, so the tap target scan never sees them. See
     * {@link #part} for which count whole.
     */
    static void lynxParts(View root, Rect area, long largest, List<Rect> out) {
        if (root.getVisibility() != View.VISIBLE) return;
        if (isLynx(root)) {
            part(root, area, largest, out);
            return;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) lynxParts(group.getChildAt(i), area, largest, out);
        }
    }

    /**
     * A Lynx view or one of its parts. One no bigger than a quarter of {@code largest} counts
     * whole, and so does one up to {@code largest} that holds no view of its own (whatever it
     * draws, it draws itself). A bigger one counts by the parts it holds: it's a page or a layer
     * over the room with nothing of its own to tap in most of it, like the layer a battle lays
     * over each pane (#335), which sat under {@code largest} and once covered the host's pane.
     */
    private static void part(View view, Rect area, long largest, List<Rect> out) {
        Rect rect = new Rect();
        if (!view.getGlobalVisibleRect(rect)) return;
        rect.offset(-area.left, -area.top);
        long size = area(rect);
        ViewGroup group = view instanceof ViewGroup ? (ViewGroup) view : null;
        if (size <= largest / 4 || (size <= largest && !holdsShown(group))) {
            out.add(rect);
            return;
        }
        if (group == null) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE) part(child, area, largest, out);
        }
    }

    private static boolean holdsShown(ViewGroup group) {
        if (group == null) return false;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (group.getChildAt(i).getVisibility() == View.VISIBLE) return true;
        }
        return false;
    }

    private static boolean isLynx(View view) {
        for (Class<?> type = view.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            if (LYNX_VIEW.equals(type.getName())) return true;
        }
        return false;
    }

    /**
     * Sends one tap into {@code activity}'s room: a touch down now and the matching up 40 to 70 ms
     * later at the same point, both dispatched through the window like a finger's. A real touch in
     * between takes over the gesture and the up is dropped. False when nothing free was found.
     */
    static boolean tapOnce(Activity activity, Random random) {
        Window window = activity.getWindow();
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (window == null || content == null) return false;
        View decor = window.getDecorView();
        Rect area = new Rect();
        if (!content.isShown() || !content.getGlobalVisibleRect(area)) return false;
        long quarter = (long) area.width() * area.height() / 4;
        List<Rect> taken = new ArrayList<>();
        LiveRecordChip.tapTargets(content, null, area, quarter, taken);
        List<Rect> seats = new ArrayList<>();
        seats(content, seatId(activity), area, seats);
        List<Rect> drawn = new ArrayList<>();
        lynxParts(content, area, quarter, drawn);
        boolean battle = battling(content, battleId(activity));
        int clear = dp(activity, CLEAR_DP);
        float[] point = pickPoint(area.width(), area.height(), taken, seats, drawn, battle, clear, skipSpots, random);
        if (point == null) {
            if (!noSpotNoted) {
                noSpotNoted = true;
                String[] why = whyNoSpot(area.width(), area.height(), taken, seats, drawn, battle, clear, skipSpots);
                lastNoSpot = why[1];
                Logger.printDebug(() -> "LIVE auto tap found no free spot (" + why[0] + "): " + why[1]);
                HookStatus.bound(HOOK_FAMILY, "no spot: " + why[0]);
            }
            return false;
        }
        lastSpot = (int) point[2];
        if (!tapNoted) {
            tapNoted = true;
            String[] where = tapPlace(area.width(), area.height(), seats, battle, clear, (int) point[2]);
            Logger.printDebug(() -> "LIVE auto tap first tap at " + Math.round(point[0]) + "," + Math.round(point[1])
                    + " of " + area.width() + "x" + area.height() + ": " + where[0] + ", " + where[1]);
            HookStatus.bound(HOOK_FAMILY, "tap: " + where[0]);
        }
        float x = area.left + point[0];
        float y = area.top + point[1];
        long downAt = SystemClock.uptimeMillis();
        inject(decor, downAt, downAt, MotionEvent.ACTION_DOWN, x, y);
        lastTapAt = downAt;
        liftDecor = new WeakReference<>(decor);
        liftDownAt = downAt;
        liftX = x;
        liftY = y;
        int generation = ++upGeneration;
        HANDLER.postDelayed(() -> {
            if (generation != upGeneration) return;
            liftDecor = new WeakReference<>(null);
            try {
                inject(decor, downAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
            } catch (Throwable failure) {
                Logger.printException(() -> "LIVE auto tap could not lift", failure);
            }
        }, 40 + random.nextInt(31));
        return true;
    }

    private static void inject(View decor, long downAt, long at, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downAt, at, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        injecting = true;
        try {
            decor.dispatchTouchEvent(event);
        } finally {
            injecting = false;
            event.recycle();
        }
    }

    // ---- the finger watch -------------------------------------------------------------------

    /** Wraps the window's callback to see real touches; on only while tapping runs. */
    private static void watch(Window window) {
        if (window == null || watching) return;
        Window.Callback inner = window.getCallback();
        if (inner == null) return;
        InvocationHandler watcher = (proxy, method, args) -> {
            if (watching && !injecting && args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName())) {
                finger((MotionEvent) args[0]);
            }
            try {
                return method.invoke(inner, args);
            } catch (InvocationTargetException ex) {
                throw ex.getCause() != null ? ex.getCause() : ex;
            }
        };
        Window.Callback proxy = (Window.Callback) Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(), new Class<?>[]{Window.Callback.class}, watcher);
        window.setCallback(proxy);
        watchedWindow = window;
        watchedInner = inner;
        watchProxy = proxy;
        watching = true;
        fingerDown = false;
        lastFingerAt = 0;
        lastTapAt = 0;
        touchSlop = ViewConfiguration.get(window.getContext()).getScaledTouchSlop();
    }

    /** Puts the window's own callback back; one wrapped over ours since then keeps a dormant pass-through. */
    private static void unwatch() {
        watching = false;
        fingerDown = false;
        cancelLift();
        upGeneration++;
        Window window = watchedWindow;
        if (window != null && window.getCallback() == watchProxy) window.setCallback(watchedInner);
        watchedWindow = null;
        watchedInner = null;
        watchProxy = null;
    }

    /**
     * Ends the injected tap whose up a stop is about to drop. A stop from the LIVE menu or a toggle comes
     * from outside the room's window, so nothing else ends that press, and TikTok reads it as a long
     * press 500 ms later and opens the share sheet (#335).
     */
    private static void cancelLift() {
        View decor = liftDecor.get();
        liftDecor = new WeakReference<>(null);
        if (decor == null) return;
        try {
            inject(decor, liftDownAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, liftX, liftY);
        } catch (Throwable failure) {
            Logger.printException(() -> "LIVE auto tap could not cancel its last tap", failure);
        }
    }

    private static void finger(MotionEvent event) {
        long now = SystemClock.uptimeMillis();
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                fingerDown = true;
                // The new gesture replaces any half-sent tap: its up must not land in this one,
                // and the real down already cancels that press, so a stop has nothing left to end.
                upGeneration++;
                liftDecor = new WeakReference<>(null);
                // Two fingers are a pinch, not the hold that opens the menu.
                if (action == MotionEvent.ACTION_DOWN) watchHold(event);
                else fingerMoved = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (movedPastSlop(downX, downY, event.getX(), event.getY(), touchSlop)) fingerMoved = true;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                fingerDown = false;
                break;
            default:
                break;
        }
        lastFingerAt = now;
    }

    private static void watchHold(MotionEvent down) {
        downX = down.getX();
        downY = down.getY();
        fingerMoved = false;
        int hold = ++gesture;
        if (!LiveRecordChip.buttonsInMenu()) return;
        HANDLER.postDelayed(() -> holdEnds(hold), ViewConfiguration.getLongPressTimeout() + HOLD_SETTLE_MS);
    }

    static boolean movedPastSlop(float fromX, float fromY, float x, float y, int slop) {
        float dx = x - fromX;
        float dy = y - fromY;
        return dx * dx + dy * dy > (float) slop * slop;
    }

    /**
     * With the buttons in the menu, holding the room is how the menu opens, and that's where Stop is.
     * TikTok ignores a hold that comes this soon after a like, so while taps run the hold would do
     * nothing at all. A finger still down and still in place from that gesture stops the taps
     * instead, and the next hold opens the menu. A menu that did open has the window, and its Stop
     * row is left to do the job.
     */
    private static void holdEnds(int hold) {
        try {
            if (hold != gesture || !fingerDown || fingerMoved || loop == null || !inMenu()) return;
            Window window = watchedWindow;
            if (window == null || !window.getDecorView().hasWindowFocus()) return;
            stop(End.STOPPED);
            Utils.showToastShort(L10n.t("Auto tap stopped"));
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not stop LIVE auto tap from a hold", failure);
        }
    }

    // ---- the chip ---------------------------------------------------------------------------

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void showChip(Activity activity) {
        if (LiveRecordChip.buttonsInMenu()) {
            removeChip();
            return;
        }
        if (chip != null && chip.getContext() == activity && chip.getParent() != null
                && !LiveRecordChip.drawnAtOtherSize(chip)) return;
        removeChip();
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        TextView view = new TextView(activity);
        LiveRecordChip.styleChip(view);
        view.setOnClickListener(clicked -> onChipTap());
        LiveRecordChip.markStacked(view, LiveRecordChip.STACK_AUTO_TAP, dp(activity, TOP_DP), dp(activity, GAP_DP));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        params.topMargin = dp(activity, TOP_DP);
        params.rightMargin = dp(activity, 12);
        content.addView(view, params);
        chip = view;
        view.post(() -> stayClear(activity));
    }

    /** Moves the chip below anything to tap where it sits, the Record chip included, with the rest of the stack. */
    private static void stayClear(Activity activity) {
        TextView view = chip;
        if (view != null && view.getParent() instanceof ViewGroup) LiveRecordChip.restack((ViewGroup) view.getParent());
    }

    private static void removeChip() {
        TextView view = chip;
        chip = null;
        if (view != null && view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    private static void refresh() {
        TextView view = chip;
        if (view == null) return;
        Loop running = loop;
        // Clear screen leaves only the stream; a running chip stays so Stop is always in reach.
        // A screen recording hides it even then, so it isn't filmed (#265); it comes back after.
        boolean hidden = LiveRecordChip.filmingScreen() || (running == null && LiveRecordChip.clearScreenOn());
        view.setVisibility(hidden ? View.INVISIBLE : View.VISIBLE);
        if (running != null) {
            view.setText("● " + running.taps() + "  " + L10n.t("Stop"));
            view.setContentDescription(L10n.t("Stop tapping this LIVE"));
        } else {
            view.setText(L10n.t("Auto tap"));
            view.setContentDescription(L10n.t("Start tapping this LIVE"));
        }
    }

    private static void onChipTap() {
        try {
            if (loop != null) stop(End.STOPPED);
            else start();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not use the LIVE auto tap button", failure);
            stop(End.FAILED);
        }
    }

    // ---- watching the room ------------------------------------------------------------------

    private static final Runnable TICK = LiveAutoTap::tick;

    /** One check pending at a time; a room resuming checks at once and starts the count again. */
    private static void scheduleTick() {
        HANDLER.removeCallbacks(TICK);
        HANDLER.postDelayed(TICK, TICK_MS);
    }

    private static void tick() {
        HANDLER.removeCallbacks(TICK);
        try {
            Activity activity = host.get();
            Object front = activity != null && enabled() ? LiveRecordChip.pageInFront(activity) : null;
            if (front == null) {
                stop(enabled() ? End.LEFT_ROOM : End.SWITCHED_OFF);
                removeChip();
                return;
            }
            if (loop != null) {
                End why = reasonToStop();
                if (why != null) stop(why);
            }
            showChip(activity);
            refresh();
            stayClear(activity);
            scheduleTick();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not check the LIVE room for auto tap", failure);
        }
    }

    private static void registerCallbacks(Activity activity) {
        Application application = activity.getApplication();
        if (application == null || callbacksOn.get() == application) return;
        callbacksOn = new WeakReference<>(application);
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPaused(Activity paused) {
                if (paused == host.get()) {
                    // The room's next resume checks again and puts the chip back.
                    HANDLER.removeCallbacks(TICK);
                    stop(End.BACKGROUND);
                    removeChip();
                }
            }

            @Override public void onActivityDestroyed(Activity destroyed) {
                if (destroyed == host.get()) {
                    HANDLER.removeCallbacks(TICK);
                    stop(End.LEFT_ROOM);
                    removeChip();
                    host = new WeakReference<>(null);
                    tappingPage = new WeakReference<>(null);
                }
            }

            @Override public void onActivityCreated(Activity created, Bundle state) { }
            @Override public void onActivityStarted(Activity started) { }
            @Override public void onActivityResumed(Activity resumed) { }
            @Override public void onActivityStopped(Activity stopped) { }
            @Override public void onActivitySaveInstanceState(Activity saved, Bundle state) { }
        });
    }

    // ---- for the tests ----------------------------------------------------------------------

    /** Wraps {@code window} the way a start does, so a test can send real and injected touches. */
    static void watchForTests(Window window) {
        watch(window);
    }

    static void unwatchForTests() {
        unwatch();
    }

    static void forgetSkippedSpotsForTests() {
        skipRoom = null;
        skipSpots = 0;
        lastSpot = -1;
        lastNoSpot = null;
    }

    /** The detail of the last run's note on finding nowhere to tap, or null. */
    static String lastNoSpotForTests() {
        return lastNoSpot;
    }

    /** Stands in for TikTok's seat id, which a test app doesn't have; -1 looks it up again. */
    static void seatIdForTests(int id) {
        seatId = id;
    }

    /** Stands in for TikTok's battle countdown id the same way; -1 looks it up again. */
    static void battleIdForTests(int id) {
        battleId = id;
    }

    /** Whether a real finger is holding the taps right now. */
    static boolean fingerHoldsForTests() {
        return fingerHolds(fingerDown, lastFingerAt, SystemClock.uptimeMillis());
    }
}
