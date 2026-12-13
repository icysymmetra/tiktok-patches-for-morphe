/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.app.Activity;
import android.app.Application;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.download.LiveRecorder;
import app.morphe.extension.tiktok.download.LiveRecordingSaver;
import app.morphe.extension.tiktok.ghostmode.LiveUnseenButton;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The Record button in a LIVE room (#37). The room's page tells this class it is resuming; while
 * the switch is on a small chip shows on that page. Tapping it starts a recording from that
 * moment, tapping it again stops, and leaving the room stops it too. An opt-in setting can
 * automatically start a stream recording once a LIVE room is confirmed in front. Stream recordings
 * continue while the same LIVE is playing in Android's native picture-in-picture window.
 * A once-a-second check on the main thread notices a room change or the window going away.
 * Screen recordings hide the chip so it isn't filmed, and the notification's Stop ends them (#265).
 */
@SuppressWarnings("unused")
public final class LiveRecordChip {
    private LiveRecordChip() {
    }

    private static final long TICK_MS = 1000;
    private static final long RETRY_FIRST_MS = 5000;
    private static final long RETRY_MAX_MS = 60000;
    /** onPause can run before Android has entered its native PiP window. */
    private static final long PIP_TRANSITION_MS = 1500;
    /** A LIVE activity can be destroyed while TikTok itself remains open (including after PiP). */
    static final LiveRecorder.End LIVE_ACTIVITY_DESTROYED_END = LiveRecorder.End.LEFT_ROOM;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    // Everything below is touched on the main thread only.
    /**
     * Every room page seen resuming. The one in front is picked from these by what is on screen:
     * on 47.1.4 the pager resumes the next room right after the one being watched, so the last
     * page to resume is usually one that isn't shown.
     */
    private static final Map<Object, Boolean> PAGES = new WeakHashMap<>();
    /**
     * The room pagers those pages sat in (#413). In TikTok's small window no new page resumes, and
     * the pager drops pages more than one room from the one shown, so after a few arrow taps every
     * page seen is gone. Its pager still says which room it plays.
     */
    private static final Map<Object, Boolean> PAGERS = new WeakHashMap<>();
    /** Clear-screen controllers can be created before their room page resumes. */
    private static final Map<String, Boolean> CLEAR_ROOM_STATES = new HashMap<>();
    private static WeakReference<Object> page = new WeakReference<>(null);
    private static WeakReference<Activity> host = new WeakReference<>(null);
    private static TextView chip;
    private static LiveRecorder recorder;
    private static boolean saving;
    private static boolean ticking;
    private static boolean callbacksRegistered;
    private static boolean clearScreen;
    private static boolean hostResumed;
    private static long pipTransitionUntil;
    private static int pipTransitionGeneration;
    private static boolean recordingWasPinned;
    private static long pipReturnUntil;
    private static final AutoRecordVisit autoVisit = new AutoRecordVisit();

    /**
     * An adjacent LIVE can resume before its page is visible. Only two consecutive observations
     * of the same frontmost room count as entering it. A manual Stop never retries in that visit.
     */
    static final class AutoRecordVisit {
        private String candidateRoom;
        private String confirmedRoom;
        private boolean attempted;
        private boolean waitingForSave;
        private long retryNotBefore;
        private int consecutiveDrops;

        boolean observe(String visibleRoom, boolean allowed, boolean busy) {
            return observe(visibleRoom, allowed, busy, SystemClock.uptimeMillis());
        }

        boolean observe(String visibleRoom, boolean allowed, boolean busy, long now) {
            if (visibleRoom == null || visibleRoom.isEmpty()) {
                reset();
                return false;
            }
            if (!allowed) return false;
            if (!visibleRoom.equals(candidateRoom)) {
                candidateRoom = visibleRoom;
                return false;
            }
            if (!visibleRoom.equals(confirmedRoom)) {
                confirmedRoom = visibleRoom;
                attempted = false;
                retryNotBefore = 0;
                consecutiveDrops = 0;
            }
            if (busy || attempted || waitingForSave || now < retryNotBefore) return false;
            attempted = true;
            return true;
        }

        /** Retry a dropped stream in the same LIVE, never a manual stop or a safety limit. */
        void streamEnded(String room, LiveRecorder.End reason, long durationMs, long now) {
            if (reason != LiveRecorder.End.DISCONNECTED || room == null
                    || !room.equals(confirmedRoom) || !attempted) return;
            if (durationMs >= 60000) consecutiveDrops = 0;
            long delay = Math.min(RETRY_FIRST_MS << Math.min(consecutiveDrops, 4), RETRY_MAX_MS);
            consecutiveDrops = Math.min(consecutiveDrops + 1, 4);
            retryNotBefore = now + delay;
            attempted = false;
        }

        void waitForSave() {
            waitingForSave = true;
            attempted = false;
        }

        void saveFinished() {
            waitingForSave = false;
        }

        void startedManually(String room) {
            if (room == null || room.isEmpty()) return;
            if (!room.equals(confirmedRoom)) consecutiveDrops = 0;
            candidateRoom = room;
            confirmedRoom = room;
            attempted = true;
            waitingForSave = false;
            retryNotBefore = 0;
        }

        void reset() {
            candidateRoom = null;
            confirmedRoom = null;
            attempted = false;
            waitingForSave = false;
            retryNotBefore = 0;
            consecutiveDrops = 0;
        }
    }

    /** True while the switch is on and Hushfeed isn't paused. */
    public static boolean enabled() {
        return SettingsStatus.liveControlsEnabled && Settings.RECORD_LIVE.get() && !Setting.isPaused();
    }

    /** True while Record is offered in the menu from holding the middle of a LIVE (#359). */
    public static boolean inMenu() {
        return enabled() && buttonsInMenu();
    }

    /**
     * Whether LIVE buttons in the long-press menu has the room's buttons in that menu now. A room
     * Watch LIVEs unseen holds opens with none of TikTok's own widgets, so holding its middle
     * opens nothing, and there they stay on the video until TikTok enters the room (D#359).
     */
    public static boolean buttonsInMenu() {
        return Settings.LIVE_BUTTONS_IN_MENU.get() && !LiveUnseenButton.roomUnbuilt();
    }

    /** What Record's row in that menu says, which is what a tap on it will do. */
    public static String menuLabel() {
        if (saving) return L10n.t("Saving the recording");
        if (recorder != null && recorder.recording()) return L10n.t("Stop recording this LIVE");
        return L10n.t("Record");
    }

    /** Record's row was tapped: the chip's tap, plus word of a save, which no chip is there to show. */
    public static void menuTap() {
        onChipTap();
        if (saving) Utils.showToastShort(L10n.t("Saving the recording"));
    }

    /** Called as a LIVE room's page begins to resume, with that page. */
    public static void noteRoomFragment(Object fragment) {
        try {
            if (fragment == null) return;
            Utils.runOnMainThread(() -> onRoomResumed(fragment));
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not note the LIVE room page", failure);
        }
    }

    private static void onRoomResumed(Object fragment) {
        try {
            Object activityObject = Reflect.invoke(fragment, "getActivity");
            if (!(activityObject instanceof Activity)) return;
            Activity activity = (Activity) activityObject;
            PAGES.put(fragment, Boolean.TRUE);
            notePager(fragment);
            host = new WeakReference<>(activity);
            hostResumed = true;
            registerCallbacks(activity);
            // Auto tap (#335) follows the same pages and keeps its own chip and checks.
            LiveAutoTap.roomResumed(activity);
            // So does listening for your name in the room's sound (#424).
            LiveListen.roomResumed(activity);
            // A PiP room has no full-size resumed page. Its current fragment is selected by
            // TikTok's player, not by whichever adjacent page last received onResume.
            if (nativePip(activity)) {
                removeChip();
                scheduleTick();
                return;
            }
            // A page laid out on screen wins over an adjacent page resuming. During PiP
            // restoration, no full-size page may be shown yet: do not mistake a prefetched
            // neighbor for the recorded room before the layout has settled.
            Object front = pageInFront(activity);
            if (front != null) follow(front);
            else if (!streamRecording()) follow(fragment);
            else {
                removeChip();
                scheduleTick();
                return;
            }
            if (!enabled()) {
                removeChip();
                return;
            }
            showChip(activity);
            refresh();
            scheduleTick();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not set up the LIVE record button", failure);
        }
    }

    private static void registerCallbacks(Activity activity) {
        if (callbacksRegistered) return;
        Application application = activity.getApplication();
        if (application == null) return;
        callbacksRegistered = true;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPaused(Activity paused) {
                if (paused == host.get()) {
                    hostResumed = false;
                    pipReturnUntil = 0;
                    removeChip();
                    if (!streamRecording()) {
                        leave(LiveRecorder.End.LEFT_ROOM);
                        // onStop or the foreground tick clears the visit after a real exit.
                        // Keeping it here also honors manual Stop when the same room enters PiP.
                    } else {
                        // Wait briefly for Android to report native PiP before treating this as
                        // a regular background exit. Never extend a screen capture into Home.
                        pipTransitionUntil = SystemClock.uptimeMillis() + PIP_TRANSITION_MS;
                        int generation = ++pipTransitionGeneration;
                        HANDLER.postDelayed(() -> {
                            if (generation != pipTransitionGeneration || paused != host.get()) return;
                            pipTransitionUntil = 0;
                            if (!nativePip(paused)) leave(LiveRecorder.End.LEFT_ROOM);
                        }, PIP_TRANSITION_MS);
                    }
                }
            }

            @Override public void onActivityDestroyed(Activity destroyed) {
                if (destroyed == host.get()) {
                    hostResumed = false;
                    pipTransitionGeneration++;
                    pipTransitionUntil = 0;
                    recordingWasPinned = false;
                    pipReturnUntil = 0;
                    leave(LIVE_ACTIVITY_DESTROYED_END);
                    autoVisit.reset();
                    removeChip();
                    clearScreen = false;
                    CLEAR_ROOM_STATES.clear();
                    LivePipRecord.forget(destroyed);
                    page = new WeakReference<>(null);
                    host = new WeakReference<>(null);
                }
            }

            @Override public void onActivityCreated(Activity created, Bundle state) { }
            @Override public void onActivityStarted(Activity started) { }
            @Override public void onActivityResumed(Activity resumed) {
                if (resumed == host.get()) {
                    hostResumed = true;
                    pipTransitionGeneration++;
                    pipTransitionUntil = 0;
                    // Returning from PiP can precede the room page becoming visible again.
                    pipReturnUntil = pipReturnDeadline(streamRecording(), recordingWasPinned,
                            pipReturnUntil, SystemClock.uptimeMillis());
                    recordingWasPinned = false;
                    scheduleTick();
                }
            }
            @Override public void onActivityStopped(Activity stopped) {
                if (stopped == host.get() && !nativePip(stopped) && !keepWhileHidden(stopped)) {
                    hostResumed = false;
                    leave(LiveRecorder.End.LEFT_ROOM);
                    autoVisit.reset();
                    removeChip();
                }
            }
            @Override public void onActivitySaveInstanceState(Activity saved, Bundle state) { }
        });
    }

    // ---- the chip -------------------------------------------------------------------------

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    /** The standard size of Hushfeed's LIVE buttons, TikTok's own tap size, in dp. */
    static final int BUTTON_SIZE_DP = 48;
    /** The smallest size `Size of the LIVE buttons` offers, in dp (#359). */
    static final int MIN_BUTTON_SIZE_DP = 32;

    /** The size Hushfeed's LIVE buttons are drawn at (#359), in dp: 48 for anything it doesn't offer. */
    public static int buttonSizeDp() {
        try {
            int size = Integer.parseInt(Settings.LIVE_BUTTON_SIZE.get().trim());
            if (size >= MIN_BUTTON_SIZE_DP && size <= BUTTON_SIZE_DP) return size;
        } catch (RuntimeException ignored) {
            // The standard size below.
        }
        return BUTTON_SIZE_DP;
    }

    /** {@code normalDp}, a measure of a 48 dp LIVE button, at the chosen size (#359). */
    public static int scaledDp(int normalDp) {
        return Math.round(normalDp * buttonSizeDp() / (float) BUTTON_SIZE_DP);
    }

    /** The chips' text size: 13 sp at the standard size, a point less for each 8 dp smaller (#359). */
    static float chipTextSp() {
        return 13f - (BUTTON_SIZE_DP - buttonSizeDp()) / 8f;
    }

    /**
     * Draws a Record or Auto tap chip at the chosen size (#359): a dark pill with white text,
     * 48 dp tall at the standard size.
     */
    static void styleChip(TextView view) {
        float density = view.getResources().getDisplayMetrics().density;
        view.setTextColor(Color.WHITE);
        view.setTextSize(chipTextSp());
        view.setGravity(Gravity.CENTER);
        int least = Math.round(scaledDp(BUTTON_SIZE_DP) * density);
        view.setMinHeight(least);
        view.setMinWidth(least);
        int side = Math.round(scaledDp(14) * density);
        view.setPadding(side, 0, side, 0);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(Math.round(scaledDp(24) * density));
        background.setColor(0xB3000000);
        view.setBackground(background);
    }

    /** True when {@code view}, a chip, was drawn at another size than the one chosen now. */
    static boolean drawnAtOtherSize(TextView view) {
        float density = view.getResources().getDisplayMetrics().density;
        return view.getMinHeight() != Math.round(scaledDp(BUTTON_SIZE_DP) * density);
    }

    private static void showChip(Activity activity) {
        if (buttonsInMenu()) {
            removeChip();
            return;
        }
        if (chip != null && chip.getContext() == activity && chip.getParent() != null
                && !drawnAtOtherSize(chip)) return;
        removeChip();
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        TextView view = buildChip(activity);
        markStacked(view, STACK_RECORD, dp(activity, TOP_DP), dp(activity, GAP_DP));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        params.topMargin = dp(activity, TOP_DP);
        params.rightMargin = dp(activity, 12);
        content.addView(view, params);
        chip = view;
        view.post(() -> stayClear(activity));
    }

    /**
     * The Record chip: a tap starts or stops a recording, and holding it lists what recordings
     * are made from, the stream or the screen (#529).
     */
    static TextView buildChip(Activity activity) {
        TextView view = new TextView(activity);
        styleChip(view);
        view.setOnClickListener(clicked -> onChipTap());
        view.setOnLongClickListener(held -> {
            try {
                LiveRecordSource.pick(held.getContext());
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not list the LIVE recording sources", failure);
            }
            return true;
        });
        return view;
    }

    /** Below the room's top bar, where the chip sits unless something to tap is there. */
    private static final int TOP_DP = 132;
    /** The gap left between the chip and a tap target it moved below. */
    private static final int GAP_DP = 8;

    /**
     * Moves the chip below anything to tap that TikTok draws where it sits, such as the avatar row
     * of the Discover panel when that opens over the room, and back up once it's gone, with the
     * buttons stacked under it following in the same pass.
     */
    private static void stayClear(Activity activity) {
        TextView view = chip;
        if (view != null && view.getParent() instanceof ViewGroup) restack((ViewGroup) view.getParent());
    }

    /**
     * Hushfeed's own buttons over a LIVE room stack top to bottom in this order: the Record chip,
     * Auto tap, the block button, Ghost mode's eye, then the room ID and connection line.
     */
    public static final int STACK_RECORD = 1;
    public static final int STACK_AUTO_TAP = 2;
    public static final int STACK_BLOCK = 3;
    public static final int STACK_UNSEEN = 4;
    public static final int STACK_ROOM_INFO = 5;

    /** A stacked button's place in the stack, the top it asks for and the gap it keeps, in pixels. */
    private static final class StackSlot {
        final int rank;
        final int wantedTop;
        final int gap;

        StackSlot(int rank, int wantedTop, int gap) {
            this.rank = rank;
            this.wantedTop = wantedTop;
            this.gap = gap;
        }
    }

    /**
     * Marks {@code view} as the Hushfeed button at {@code rank} in the room's stack, sitting at
     * {@code wantedTop} unless something to tap is there, and {@code gap} below whatever it moves under.
     */
    public static void markStacked(View view, int rank, int wantedTop, int gap) {
        view.setTag(new StackSlot(rank, wantedTop, gap));
    }

    /** Whether {@code view} is one of Hushfeed's own buttons in a room's stack. */
    public static boolean isStacked(View view) {
        return stackRank(view) > 0;
    }

    private static int stackRank(View view) {
        Object tag = view == null ? null : view.getTag();
        return tag instanceof StackSlot ? ((StackSlot) tag).rank : 0;
    }

    /**
     * Puts every stacked Hushfeed button in {@code content} in its place in one pass, top of the
     * stack first: each below the room's own tap targets and panels ({@link #collectTapTargets}),
     * and below where the shown buttons above it are going, not where they were last drawn. When
     * each button moved on its own tick against the
     * others' last drawn spots, a room opening or the Discover panel sliding in moved them all at
     * once, and they sat on top of each other until later ticks sorted them out. A view a quarter
     * of the screen or bigger is the room's own surface and doesn't count. Main thread only.
     */
    public static void restack(ViewGroup content) {
        Rect area = new Rect();
        if (!content.isShown() || !content.getGlobalVisibleRect(area)) return;
        List<View> stacked = new ArrayList<>();
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (stackRank(child) > 0 && child.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                stacked.add(child);
            }
        }
        if (stacked.isEmpty()) return;
        Collections.sort(stacked, (a, b) -> Integer.compare(stackRank(a), stackRank(b)));
        List<Rect> taken = new ArrayList<>();
        collectTapTargets(content, null, true, area, (long) area.width() * area.height() / 4, taken);
        int lowest = area.height() * 2 / 3;
        for (View view : stacked) {
            StackSlot slot = (StackSlot) view.getTag();
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
            float density = view.getResources().getDisplayMetrics().density;
            int width = view.getWidth() > 0 ? view.getWidth()
                    : params.width > 0 ? params.width : Math.round(96 * density);
            int height = view.getHeight() > 0 ? view.getHeight()
                    : params.height > 0 ? params.height : Math.round(48 * density);
            int right = area.width() - params.rightMargin;
            int top = freeTop(slot.wantedTop, height, right - width, right, taken, slot.gap, lowest);
            if (top != params.topMargin) {
                params.topMargin = top;
                view.setLayoutParams(params);
            }
            // A hidden button keeps no room, so the ones under it move up into its spot.
            if (view.getVisibility() == View.VISIBLE) taken.add(new Rect(right - width, top, right, top + height));
        }
    }

    /** Every visible view under {@code root} that takes a tap, other than {@code skip}, in {@code area}'s coordinates. */
    public static void tapTargets(View root, View skip, Rect area, long largest, List<Rect> out) {
        collectTapTargets(root, skip, false, area, largest, out);
    }

    /**
     * With {@code skipStacked}, for the stack, a panel TikTok shows that takes no tap of its own
     * counts too: a shop room's "LIVE specials" panel on the right isn't clickable, and Auto tap
     * sat on it (#335). Such a panel counts when it's under a sixteenth of the screen and narrower
     * than nine tenths of it, so the room's video, a backdrop or a banner across the room doesn't.
     */
    private static void collectTapTargets(View root, View skip, boolean skipStacked, Rect area, long largest,
            List<Rect> out) {
        if (root == skip || root.getVisibility() != View.VISIBLE || root.getAlpha() == 0f) return;
        if (skipStacked && stackRank(root) > 0) return;
        Rect rect = new Rect();
        boolean taps = root.isClickable() || root.isLongClickable();
        if ((taps || skipStacked && showsSomething(root)) && root.getGlobalVisibleRect(rect)) {
            long size = (long) rect.width() * rect.height();
            if (taps ? size < largest : size < largest / 4 && rect.width() * 10L < area.width() * 9L) {
                rect.offset(-area.left, -area.top);
                out.add(rect);
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTapTargets(group.getChildAt(i), skip, skipStacked, area, largest, out);
            }
        }
    }

    /** Whether {@code view} draws something to read or see: text, a picture or a backdrop. */
    private static boolean showsSomething(View view) {
        if (view instanceof TextView && ((TextView) view).getText().length() > 0) return true;
        if (view instanceof ImageView && ((ImageView) view).getDrawable() != null) return true;
        Drawable backdrop = view.getBackground();
        if (backdrop == null || backdrop.getAlpha() == 0) return false;
        return !(backdrop instanceof ColorDrawable) || Color.alpha(((ColorDrawable) backdrop).getColor()) > 0;
    }

    /**
     * The first top, from {@code wanted} down, where a chip {@code height} tall between {@code left}
     * and {@code right} covers none of {@code taken}. Past {@code lowest} the chip would sit among
     * the room's own controls, so it stays at {@code wanted} then.
     */
    public static int freeTop(int wanted, int height, int left, int right, List<Rect> taken, int gap, int lowest) {
        int top = wanted;
        boolean moved = true;
        while (moved && top <= lowest) {
            moved = false;
            for (Rect rect : taken) {
                if (rect.left < right && rect.right > left && rect.top < top + height && rect.bottom > top) {
                    top = rect.bottom + gap;
                    moved = true;
                }
            }
        }
        return top <= lowest ? top : wanted;
    }

    private static void removeChip() {
        TextView view = chip;
        chip = null;
        if (view != null && view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
    }

    private static void refresh() {
        LivePipRecord.update(host.get());
        TextView view = chip;
        if (view == null) return;
        view.setVisibility(hidesChip(recorder == null ? null : recorder.target(), clearScreen)
                ? View.INVISIBLE : View.VISIBLE);
        // The buttons stacked under the chip keep out of a screen recording too; they check
        // filmingScreen() on their own ticks, and this hides them before the first frame.
        if (filmingScreen() && view.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view.getParent();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View sibling = parent.getChildAt(i);
                if (sibling != view && stackRank(sibling) > 0) sibling.setVisibility(View.INVISIBLE);
            }
        }
        if (saving) {
            view.setText(L10n.t("Saving the recording"));
            view.setContentDescription(L10n.t("Saving the recording"));
            view.setEnabled(false);
            return;
        }
        view.setEnabled(true);
        if (recorder != null && recorder.recording()) {
            view.setText("● " + elapsed(recorder.elapsedMs()) + "  " + L10n.t("Stop"));
            view.setContentDescription(L10n.t("Stop recording this LIVE"));
        } else {
            view.setText(L10n.t("Record"));
            view.setContentDescription(L10n.t("Record this LIVE from now"));
        }
    }

    /** Screen recordings hide the chip to avoid filming it (#265). */
    static boolean hidesChip(LiveRecorder.Target target) {
        return hidesChip(target, false);
    }

    /**
     * Whether a recording of the room's screen is under way, so every Hushfeed button over the
     * room stays out of it (#265). Main thread only.
     */
    public static boolean filmingScreen() {
        LiveRecorder running = recorder;
        return running != null && hidesChip(running.target());
    }

    /**
     * Whether the room in front has LIVE Clear screen on; known only with LIVE controls patched in.
     * Main thread only.
     */
    public static boolean clearScreenOn() {
        return clearScreen;
    }

    /** LIVE Clear screen also hides the chip, without changing recording state. */
    static boolean hidesChip(LiveRecorder.Target target, boolean clearScreen) {
        return clearScreen || (target != null && target.transport == LiveRecorder.Transport.SCREEN);
    }

    /** Called after TikTok's LIVE clear-screen controller changes state. */
    public static void onNativeClearScreenChanged(Object controller, int state) {
        try {
            String roomId = roomKey(roomOf(controller));
            if (roomId == null) return;
            boolean cleared = state != 0;
            Utils.runOnMainThread(() -> {
                CLEAR_ROOM_STATES.put(roomId, cleared);
                if (roomId.equals(roomKey(roomOf(page.get())))) {
                    clearScreen = cleared;
                    refresh();
                    Logger.printDebug(() -> "LIVE record chip: Clear screen " + (cleared ? "on" : "off"));
                }
            });
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not follow LIVE Clear screen", failure);
        }
    }

    /** The controller can inherit Clear screen from the previous room without a new toggle. */
    public static void onNativeClearScreenInitialized(Object controller) {
        try {
            Boolean current = clearStateOf(controller);
            if (current != null) onNativeClearScreenChanged(controller, current ? 1 : 0);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not read LIVE Clear screen state", failure);
        }
    }

    /** The controller's only no-argument boolean is its clear state, and that shape outlives a rename. */
    static Boolean clearStateOf(Object controller) throws ReflectiveOperationException {
        if (controller == null) return null;
        Method getter = null;
        for (Method method : controller.getClass().getDeclaredMethods()) {
            if (method.getReturnType() != boolean.class || method.getParameterTypes().length != 0
                    || method.isSynthetic()) continue;
            if (getter != null) return null;
            getter = method;
        }
        if (getter == null) return null;
        getter.setAccessible(true);
        return (Boolean) getter.invoke(controller);
    }

    static String elapsed(long ms) {
        long seconds = ms / 1000;
        return seconds >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    /**
     * What a LIVE recording is doing, for the Downloads page's list of saves (#27): its time while
     * it records, "Saving the recording" once it's writing the file, and null when there's none.
     * Opening the settings leaves the room, so the page mostly sees one being saved. Main thread only.
     */
    public static String queueStatus() {
        LiveRecorder current = recorder;
        if (current == null) return null;
        if (!saving && current.recording()) return "● " + elapsed(current.elapsedMs());
        return L10n.t("Saving the recording");
    }

    /** For the tests: the recorder the chip holds, and whether it's being saved; null for none. */
    public static void holdForTests(LiveRecorder held, boolean beingSaved) {
        recorder = held;
        saving = beingSaved;
    }

    // ---- start and stop -------------------------------------------------------------------

    private static void onChipTap() {
        try {
            if (saving || stopRecording()) return;
            if (enabled() && (host.get() == null || page.get() == null)) {
                // The small window's Record can outlast the room page it was for (#413).
                boolean noActivity = host.get() == null;
                Logger.printInfo(() -> "LIVE record: the button found no LIVE room "
                        + (noActivity ? "activity" : "page") + " to record");
                Utils.showToastShort(L10n.t("No stream found to record. Reopen the LIVE."));
                return;
            }
            start();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not use the LIVE record button", failure);
            cantStart(failure, true);
        }
    }

    /** #551: says why Record didn't start, in a sentence the toast wrap check measures. */
    private static void cantStart(Throwable reason, boolean longer) {
        String text = LiveRecordingSaver.cantStartText(reason);
        if (longer) Utils.showToastLong(text);
        else Utils.showToastShort(text);
    }

    /** The LIVE room's activity, the one TikTok's picture-in-picture window belongs to. */
    static Activity hostActivity() {
        return host.get();
    }

    /** Which Record button TikTok's own picture-in-picture window shows (#413). */
    static int pipButtonState() {
        return pipButtonState(enabled(), LiveRecordSource.screen(), saving,
                recorder != null && recorder.recording());
    }

    static int pipButtonState(boolean enabled, boolean screen, boolean saving, boolean recording) {
        if (!enabled || screen) return LivePipRecord.HIDDEN;
        if (saving) return LivePipRecord.SAVING;
        return recording ? LivePipRecord.STOP : LivePipRecord.RECORD;
    }

    /**
     * The window's Record button: it records the LIVE playing in the window, which the
     * once-a-second check follows too, and its Stop works like the chip's.
     */
    static void onPipButton() {
        try {
            Activity activity = host.get();
            if (!saving && (recorder == null || !recorder.recording()) && nativePip(activity)) {
                Object shown = pipRecordPage(activity, currentPipPage(activity), page.get());
                if (shown == null) {
                    int pagers = PAGERS.size();
                    int pages = PAGES.size();
                    Logger.printInfo(() -> "LIVE record: the window's room wasn't found ("
                            + pagers + " room pagers, " + pages + " pages seen)");
                    Utils.showToastShort(L10n.t("No stream found to record. Reopen the LIVE."));
                    return;
                }
                follow(shown);
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not find the LIVE in the window", failure);
        }
        onChipTap();
    }

    /**
     * The page the window's Record takes (#413): the one TikTok's pager plays, else the page the
     * button follows while it's still in the window's activity. A page the arrows left behind is
     * never recorded, not even before it's collected.
     */
    static Object pipRecordPage(Activity activity, Object playing, Object remembered) {
        if (playing != null) return playing;
        return remembered != null && Reflect.invoke(remembered, "getActivity") == activity
                ? remembered : null;
    }

    /** The room the window shows now, the one its Record would take, or null (#554). */
    static Object pipRoom(Activity activity) {
        return activity == null ? null : roomOf(pipRecordPage(activity, currentPipPage(activity), page.get()));
    }

    /** Stops a running recording so it's saved; false when none is running. */
    private static boolean stopRecording() {
        if (saving || recorder == null || !recorder.recording()) return false;
        recorder.stop(LiveRecorder.End.STOPPED);
        saving = true;
        refresh();
        return true;
    }

    /**
     * The Stop on the screen recording's notification (#265), the way to end one while the chip
     * is hidden. With nothing recording any more, the projection it still holds is let go.
     */
    static void stopFromNotification() {
        Utils.runOnMainThread(() -> {
            try {
                if (!stopRecording() && !saving) ScreenCapture.discardUnused();
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not stop the screen recording", failure);
            }
        });
    }

    private static void start() throws Exception {
        start(false);
    }

    /**
     * {@code nextVideo}: the room's stream outgrew its last video (#526) and carries on in a new
     * one, from the stream again whatever the source setting now says.
     */
    private static void start(boolean nextVideo) throws Exception {
        Activity activity = host.get();
        Object fragment = page.get();
        if (activity == null || fragment == null || !enabled()) return;
        if (Build.VERSION.SDK_INT < 29
                && activity.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            Utils.showToastLong(L10n.t("Allow storage for TikTok to record LIVEs"));
            return;
        }
        Object room = roomOf(fragment);
        if (!nextVideo && LiveRecordSource.screen()) {
            startScreen(activity, fragment, room);
            return;
        }
        LiveRoomStream.Pick pick = LiveRoomStream.fromPage(fragment, room,
                LiveRoomStream.forRecording(Settings.LIVE_RECORD_QUALITY.get(), LiveControls.lastQualityPick()));
        if (pick.target == null) {
            Logger.printInfo(() -> "LIVE record: no stream to record (" + pick.problem + ", room offers [" + pick.offered + "])");
            Utils.showToastShort(L10n.t("No stream found to record. Reopen the LIVE."));
            return;
        }
        Logger.printInfo(() -> "LIVE record: " + pick.target.quality + " over " + pick.target.transport
                + " (LIVE recording quality " + Settings.LIVE_RECORD_QUALITY.get() + ", room offers [" + pick.offered + "])");
        LiveRecorder[] owned = new LiveRecorder[1];
        LiveRecorder started = LiveRecordingSaver.create(activity, pick.target,
                result -> Utils.runOnMainThread(() -> onFinished(owned[0], result)),
                () -> Utils.runOnMainThread(() -> onSourceClosed(owned[0])));
        owned[0] = started;
        recorder = started;
        saving = false;
        started.start();
        autoVisit.startedManually(roomKey(room));
        Utils.showToastShort(nextVideo
                ? L10n.t("2 GB reached. Recording goes on in a new video.")
                : L10n.t("Recording this LIVE from now"));
        refresh();
        scheduleTick();
    }

    /**
     * Records the screen (#37): Android's consent is asked for every recording, and the recorder
     * starts once the service holding the projection is up. The app's sound comes with it only
     * when TikTok already holds the microphone permission, which playback capture requires.
     */
    private static void startScreen(Activity activity, Object fragment, Object room) throws Exception {
        // Audio only stops the picture, so the screen would record a still frame (#265).
        if (LiveAudioOnly.playing(room)) {
            Utils.showToastLong(L10n.t("Pick a video quality to record the screen"));
            return;
        }
        LiveRoomStream.Pick pick = LiveRoomStream.screenTarget(room);
        if (pick.target == null) {
            Utils.showToastShort(L10n.t("No stream found to record. Reopen the LIVE."));
            return;
        }
        boolean audio = LiveRecordSource.audioAllowed(Build.VERSION.SDK_INT,
                activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED);
        saving = true;
        refresh();
        ScreenCapture.request(activity, granted -> {
            saving = false;
            try {
                if (!granted || page.get() != fragment || !enabled()) {
                    ScreenCapture.discardUnused();
                    if (!granted) Utils.showToastShort(L10n.t("Screen recording wasn't allowed"));
                    refresh();
                    return;
                }
                LiveRecorder[] owned = new LiveRecorder[1];
                LiveRecorder started = LiveRecordingSaver.createScreen(activity, pick.target, audio,
                        result -> Utils.runOnMainThread(() -> onFinished(owned[0], result)),
                        () -> Utils.runOnMainThread(() -> onSourceClosed(owned[0])));
                owned[0] = started;
                recorder = started;
                started.start();
                autoVisit.startedManually(roomKey(room));
                Utils.showToastShort(audio
                        ? L10n.t("Recording this LIVE's screen from now")
                        : L10n.t("Recording this LIVE's screen from now, without sound"));
                refresh();
                scheduleTick();
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not start the screen recording", failure);
                ScreenCapture.discardUnused();
                cantStart(failure, true);
                refresh();
            }
        });
    }

    /** Capture stopped and its source is durable. Saving can continue without holding the chip. */
    private static void onSourceClosed(LiveRecorder owner) {
        if (recorder != owner) return;
        LiveRecorder.End end = owner.sourceEnd();
        streamEnded(owner, end);
        releaseChip();
        if (continuesInNewVideo(end, owner.target().transport, enabled(), sameRoom(owner, page.get()))) {
            try {
                start(true);
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not go on recording the LIVE in a new video", failure);
            }
        }
        if (enabled() && Settings.AUTO_RECORD_LIVE.get()) scheduleTick();
    }

    /**
     * A stream recording that reached the size of one video goes on in the next while its room is
     * still in front, so a long LIVE is saved as a few videos instead of stopping (#526). A screen
     * recording can't: Android asks again before every one.
     */
    static boolean continuesInNewVideo(LiveRecorder.End end, LiveRecorder.Transport transport,
                                       boolean controls, boolean sameRoomInFront) {
        return end == LiveRecorder.End.SIZE_LIMIT && transport != LiveRecorder.Transport.SCREEN
                && controls && sameRoomInFront;
    }

    private static void streamEnded(LiveRecorder owner, LiveRecorder.End reason) {
        if (owner.target().transport != LiveRecorder.Transport.SCREEN) {
            autoVisit.streamEnded(owner.target().room, reason,
                    owner.elapsedMs(), SystemClock.uptimeMillis());
        }
    }

    private static void releaseChip() {
        recorder = null;
        saving = false;
        recordingWasPinned = false;
        pipReturnUntil = 0;
        refresh();
    }

    /** An old save must not clear a newer recording when it eventually completes. */
    private static void onFinished(LiveRecorder owner, LiveRecorder.Result result) {
        if (recorder == owner) {
            if (result.outcome != LiveRecorder.Outcome.FAILED) streamEnded(owner, result.end);
            releaseChip();
        }
        autoVisit.saveFinished();
        LiveRecordingSaver.announce(result);
        if (enabled() && Settings.AUTO_RECORD_LIVE.get()) scheduleTick();
    }

    /** Makes {@code fragment} the page the button belongs to; a recording of another page stops. */
    private static void follow(Object fragment) {
        Object previous = page.get();
        if (previous != null && previous != fragment) {
            LiveRecorder running = recorder;
            if (running != null && running.active()
                    && !sameRoomId(running.target().room, roomKey(roomOf(fragment)))) {
                leave(LiveRecorder.End.LEFT_ROOM);
            }
        }
        if (previous != fragment) {
            clearScreen = Boolean.TRUE.equals(CLEAR_ROOM_STATES.get(roomKey(roomOf(fragment))));
        }
        page = new WeakReference<>(fragment);
        notePager(fragment);
    }

    private static void notePager(Object fragment) {
        Object pager = pagerOf(fragment);
        if (pager != null) PAGERS.put(pager, Boolean.TRUE);
    }

    /** The room pager a room page sits in: its parent, when that reports a current page. */
    static Object pagerOf(Object fragment) {
        Object parent = Reflect.invoke(fragment, "getParentFragment");
        return parent != null && Reflect.method(parent.getClass(), "getCurrentFragment") != null
                ? parent : null;
    }

    /** Stops a running recording because the room is no longer in front. */
    private static void leave(LiveRecorder.End why) {
        LiveRecorder running = recorder;
        if (running != null && running.active()) {
            running.stop(why);
            saving = true;
        }
    }

    /** Only stream sources can follow native PiP; a screen capture would record Home instead. */
    private static boolean streamRecording() {
        LiveRecorder running = recorder;
        return running != null && running.active() && running.target().transport != LiveRecorder.Transport.SCREEN;
    }

    private static boolean automaticStreamRecording(Activity activity) {
        return autoStreamAllowed(hostResumed, enabled(), Settings.AUTO_RECORD_LIVE.get(),
                LiveRecordSource.screen(), nativePip(activity));
    }

    static boolean autoStreamAllowed(boolean resumed, boolean controls, boolean optedIn,
                                     boolean screen, boolean nativePip) {
        return (resumed || nativePip) && controls && optedIn && !screen;
    }

    /** A LIVE page's parent is its room pager, which reports the selected, not preloaded, page. */
    private static Object playingFromParent(Object fragment, Activity activity) {
        if (fragment == null || Reflect.invoke(fragment, "getActivity") != activity) return null;
        return playingIn(Reflect.invoke(fragment, "getParentFragment"), activity);
    }

    private static Object playingIn(Object pager, Activity activity) {
        Object playing = Reflect.invoke(pager, "getCurrentFragment");
        return playing != null && Reflect.invoke(playing, "getActivity") == activity
                && roomKey(roomOf(playing)) != null ? playing : null;
    }

    /** In PiP the activity's getter can return null, although its child room pager is still active. */
    private static Object retainedPipPage(Activity activity, Object remembered, Iterable<?> seenPages,
                                          Iterable<?> pagers) {
        Object unique = playingFromParent(remembered, activity);
        for (Object candidate : seenPages) {
            Object playing = playingFromParent(candidate, activity);
            if (playing == null) continue;
            // The previously seen page may belong to another pager after a tab switch.
            // Never guess between two pagers that point to different rooms.
            if (unique != null && unique != playing) return null;
            unique = playing;
        }
        if (unique != null) return unique;
        // Every page seen is gone once the window's arrows move two rooms past them (#413).
        for (Object pager : pagers) {
            if (Reflect.invoke(pager, "getActivity") != activity) continue;
            Object playing = playingIn(pager, activity);
            if (playing == null) continue;
            if (unique != null && unique != playing) return null;
            unique = playing;
        }
        return unique;
    }

    /** Select only the room that TikTok's current pager is actually playing in native PiP. */
    static Object currentPipPage(Activity activity) {
        return currentPipPage(activity, page.get(), new ArrayList<>(PAGES.keySet()),
                new ArrayList<>(PAGERS.keySet()));
    }

    static Object currentPipPage(Activity activity, Object remembered, Iterable<?> seenPages) {
        return currentPipPage(activity, remembered, seenPages, Collections.emptyList());
    }

    static Object currentPipPage(Activity activity, Object remembered, Iterable<?> seenPages,
                                 Iterable<?> pagers) {
        if (activity == null) return null;
        Object selected = Reflect.invoke(activity, "getCurrentFragment");
        if (selected == null) return retainedPipPage(activity, remembered, seenPages, pagers);
        if (Reflect.invoke(selected, "getActivity") != activity) return null;
        if (roomKey(roomOf(selected)) != null) return selected;

        // The selected fragment can itself be a room pager rather than a room page.
        Object direct = Reflect.invoke(selected, "getCurrentFragment");
        if (direct != null && Reflect.invoke(direct, "getActivity") == activity
                && roomKey(roomOf(direct)) != null) return direct;

        // A multi-tab LIVE activity returns its selected tab, not the room itself. That tab's
        // room pager exposes getCurrentFragment(). Never pick a neighbor by resume order.
        Object playing = null;
        for (Field field : selected.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())
                    || Reflect.method(field.getType(), "getCurrentFragment") == null) continue;
            try {
                field.setAccessible(true);
                Object pager = field.get(selected);
                Object current = pager == null ? null : Reflect.invoke(pager, "getCurrentFragment");
                if (current == null || Reflect.invoke(current, "getActivity") != activity
                        || roomKey(roomOf(current)) == null) continue;
                if (playing != null && playing != current) return null;
                playing = current;
            } catch (IllegalAccessException | RuntimeException ignored) {
                // An inaccessible or unknown pager cannot authorize an automatic recording.
            }
        }
        return playing != null ? playing : retainedPipPage(activity, remembered, seenPages, pagers);
    }

    private static boolean nativePip(Activity activity) {
        return activity != null && Build.VERSION.SDK_INT >= 26 && !activity.isFinishing()
                && !activity.isDestroyed() && activity.isInPictureInPictureMode();
    }

    /** Grace covers only the enter-PiP race, not normal background recording. */
    static boolean keepWhileHidden(boolean streamRecording, boolean nativePip,
                                   long now, long transitionUntil) {
        return streamRecording && (nativePip || (transitionUntil > 0 && now < transitionUntil));
    }

    private static boolean keepWhileHidden(Activity activity) {
        return keepWhileHidden(streamRecording(), nativePip(activity),
                SystemClock.uptimeMillis(), pipTransitionUntil);
    }

    /** A rebuilt page may still represent the same LIVE after returning from native PiP. */
    static boolean sameRoomId(String recorded, String candidate) {
        return recorded != null && candidate != null && recorded.equals(candidate);
    }

    /** The first post-PiP tick can precede onResume; both extend the same brief grace. */
    static long pipReturnDeadline(boolean stream, boolean wasPinned, long previous, long now) {
        return stream && (wasPinned || previous > now) ? now + PIP_TRANSITION_MS : 0;
    }

    // ---- watching the room ----------------------------------------------------------------

    private static void scheduleTick() {
        if (ticking) return;
        ticking = true;
        HANDLER.postDelayed(LiveRecordChip::tick, TICK_MS);
    }

    private static void tick() {
        ticking = false;
        try {
            Activity activity = host.get();
            boolean pip = nativePip(activity);
            if (streamRecording() && pip) {
                recordingWasPinned = true;
                pipReturnUntil = 0;
            } else if (recordingWasPinned && streamRecording()) {
                // Android may drop the PiP flag a moment before onActivityResumed runs.
                pipReturnUntil = pipReturnDeadline(true, true, pipReturnUntil,
                        SystemClock.uptimeMillis());
                recordingWasPinned = false;
            }
            if (pip) {
                Object playing = currentPipPage(activity);
                if (playing != null) {
                    follow(playing);
                    LiveRecorder running = recorder;
                    if (running != null && running.active() && !sameRoom(running, playing)) {
                        leave(LiveRecorder.End.LEFT_ROOM);
                    }
                    if (autoVisit.observe(roomKey(roomOf(playing)), automaticStreamRecording(activity),
                            saving || recorder != null)) {
                        try {
                            start();
                        } catch (Throwable failure) {
                            Logger.printException(() -> "Could not automatically record the PiP LIVE", failure);
                            if (LiveRecordingSaver.backgroundSavesFull(failure)) autoVisit.waitForSave();
                            else cantStart(failure, false);
                        }
                    }
                } else {
                    // An unknown playing page is not permission to record a prefetched neighbor.
                    LiveRecorder running = recorder;
                    Object remembered = page.get();
                    if (running != null && running.active() && remembered != null
                            && !sameRoom(running, remembered)) leave(LiveRecorder.End.LEFT_ROOM);
                }
                removeChip();
                if (recorder != null || (enabled() && Settings.AUTO_RECORD_LIVE.get()
                        && !LiveRecordSource.screen())) scheduleTick();
                return;
            }
            if (keepWhileHidden(activity)) {
                // A pinned LIVE has no full-size resumed page. Keep recording its stream, but
                // still stop if TikTok replaces the recorded room while the window is pinned.
                LiveRecorder running = recorder;
                Object remembered = page.get();
                if (running != null && running.active() && remembered != null
                        && !sameRoom(running, remembered)) leave(LiveRecorder.End.LEFT_ROOM);
                removeChip();
                if (recorder != null) scheduleTick();
                return;
            }
            Object fragment = activity != null && enabled() ? pageInFront(activity) : null;
            boolean showing = fragment != null;
            if (!showing && streamRecording() && pipReturnUntil > SystemClock.uptimeMillis()) {
                removeChip();
                scheduleTick();
                return;
            }
            if (!showing) {
                leave(LiveRecorder.End.LEFT_ROOM);
                autoVisit.reset();
                removeChip();
            } else {
                pipReturnUntil = 0;
                follow(fragment);
                LiveRecorder running = recorder;
                if (running != null && running.active() && !sameRoom(running, fragment)) {
                    leave(LiveRecorder.End.LEFT_ROOM);
                }
                if (autoVisit.observe(roomKey(roomOf(fragment)), automaticStreamRecording(activity),
                        saving || recorder != null)) {
                    try {
                        start();
                    } catch (Throwable failure) {
                        Logger.printException(() -> "Could not automatically record the LIVE", failure);
                        if (LiveRecordingSaver.backgroundSavesFull(failure)) {
                            autoVisit.waitForSave();
                        } else {
                            cantStart(failure, true);
                        }
                    }
                }
                showChip(activity);
                refresh();
                stayClear(activity);
            }
            // Keep watching while a recording runs or the button is offered, on the video or in
            // the menu; a new resume restarts it.
            if (recorder != null || (showing && (chip != null || buttonsInMenu()))) {
                scheduleTick();
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not check the LIVE room", failure);
        }
    }

    /** The resumed room page of {@code activity} with the most of itself on screen, or null. */
    static Object pageInFront(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return null;
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null || !decor.isShown()) return null;
        Object best = null;
        int bestHeight = 0;
        for (Object fragment : new ArrayList<>(PAGES.keySet())) {
            if (fragment == null || Reflect.invoke(fragment, "getActivity") != activity) continue;
            int shown = heightOnScreen(fragment);
            if (shown > bestHeight) {
                best = fragment;
                bestHeight = shown;
            }
        }
        return best;
    }

    /** How much of a room page is on screen, in pixels; 0 unless it is resumed and mostly shown. */
    public static int heightOnScreen(Object fragment) {
        if (Boolean.FALSE.equals(Reflect.invoke(fragment, "isResumed"))) return 0;
        if (Boolean.TRUE.equals(Reflect.invoke(fragment, "isRemoving"))) return 0;
        if (Boolean.TRUE.equals(Reflect.invoke(fragment, "isDetached"))) return 0;
        if (Boolean.TRUE.equals(Reflect.invoke(fragment, "isHidden"))) return 0;
        Object view = Reflect.invoke(fragment, "getView");
        if (!(view instanceof View) || !((View) view).isShown()) return 0;
        Rect rect = new Rect();
        if (!((View) view).getGlobalVisibleRect(rect)) return 0;
        return mostlyShown(rect.height(), ((View) view).getHeight()) ? rect.height() : 0;
    }

    /**
     * Whether a page is in front by how much of it is on screen: at least half, which only one
     * page of a pager can be, even mid-swipe, while the rooms beside it sit off screen.
     */
    static boolean mostlyShown(int visibleHeight, int height) {
        return height > 0 && visibleHeight > 0 && visibleHeight * 2 >= height;
    }

    private static boolean sameRoom(LiveRecorder running, Object fragment) {
        String recorded = running.target().room;
        if (recorded == null) return true;
        Object room = roomOf(fragment);
        Object id = room == null ? null : Reflect.readField(room, "idStr");
        return !(id instanceof String) || recorded.equals(id);
    }

    /** Stable room identity across the native controller and the resumed room page. */
    public static String roomKey(Object room) {
        if (room == null) return null;
        Object text = Reflect.readField(room, "idStr");
        if (text instanceof String && !((String) text).isEmpty()) return (String) text;
        Object numeric = Reflect.readField(room, "id");
        return numeric instanceof Number ? String.valueOf(((Number) numeric).longValue()) : null;
    }

    /** The Room-typed field on a room page or a native clear-screen controller. */
    public static Object roomOf(Object holder) {
        if (holder == null) return null;
        try {
            for (Class<?> type = holder.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType().getName().equals("com.bytedance.android.livesdkapi.depend.model.live.Room")) {
                        field.setAccessible(true);
                        return field.get(holder);
                    }
                }
            }
        } catch (Throwable ignored) {
            // no room readable
        }
        return null;
    }
}
