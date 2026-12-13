/*
 * Forked from:
 * https://github.com/ReVanced/revanced-patches/blob/377d4e15016296b45d809697f7f69bce74badd3a/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/cleardisplay/RememberClearDisplayPatch.java
 * Mirror, since GitHub blocks the original: https://gitlab.com/ReVanced/revanced-patches/-/blob/main/extensions/tiktok/src/main/java/app/revanced/extension/tiktok/cleardisplay/RememberClearDisplayPatch.java
 */
package app.morphe.extension.tiktok.cleardisplay;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.feed.ClearDisplayFadeOut;
import app.morphe.extension.tiktok.feed.VideoOverlayHider;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.wellbeing.FeedLock;
import app.morphe.extension.tiktok.wellbeing.SessionBudget;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RememberClearDisplayPatch {
    // Not BooleanSupplier and Consumer: java.util.function arrived at API 24 and D8 cannot
    // supply a missing type, so a payload with a floor of API 23 fails to resolve this class
    // on Android 6 before any of it runs.
    /** Whether the video this was started for is still the one on screen. */
    interface Condition {
        boolean holds();
    }

    /** Where a clear display change is delivered. */
    interface ClearEvent {
        boolean accept(boolean clear);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Clear-mode event types, from TikTok's enum of them (X.0vGX getType on 47.1.4).
    private static final int SCREEN_RECORD = 1;
    private static final int SWITCH_PAGE = 3;
    private static final int OTHER_EXIT = 6;
    private static final int NOTIFY_EXIT = 9;
    private static final int SWITCH_AD = 11;
    private static final int BACK_BUTTON = 12;
    private static String currentId;
    private static Runnable pending;
    private static Runnable onFocus;
    private static volatile long generation;
    private static boolean applied;
    private static boolean manuallyChanged;
    private static volatile boolean awaitingNative;
    /** The carry is for a remembered clear the panel turned down, so the next ask is a retry. */
    private static boolean turnedDownCarry;
    /** The video whose turned-down clear ran out of time; asking again there doesn't carry again. */
    private static String turnedDownEndedOn;
    /**
     * Past the limit the panel may never take the clear, and every progress tick asked: a native
     * clear and a scan of the controls several times a second for the rest of the video. One ask
     * per this long is enough for a clear taken late to still land.
     */
    static final long LATE_ASK_MS = 1000;
    private static long lateAskAt = -LATE_ASK_MS;
    private static WeakReference<Object> currentController = new WeakReference<>(null);
    private static WeakReference<Object> currentModel = new WeakReference<>(null);
    private static Condition activeCondition;
    /** Read by TikTok's clear events, which can come off the main thread. */
    private static volatile String activeId;
    /**
     * Counts each time the first frame moves to another video. A clear event off the main thread
     * ends the carry of the visit it came on, not of a later one to the same video.
     */
    private static volatile long visit;
    /** The video a clear by hand was made on. Focus coming back to it doesn't end that clear (#232). */
    private static String clearedByHandOn;
    private static final AtomicBoolean progressQueued = new AtomicBoolean();
    /** Players that have reported a first frame, or stood one in from progress. */
    private static final Map<Object, Boolean> FRAMED = Collections.synchronizedMap(new WeakHashMap<>());
    private static Object nativeEvent;
    private static Object nativeCell;
    private static boolean nativeWanted;
    private static boolean nativeApplied;
    private static long nativeGeneration;
    private static String nativeId;
    private static Object nativeController;
    private static Object nativeModel;
    private static Condition nativeCondition;
    /**
     * Whether the app is in clear display right now. The persisted setting cannot answer
     * this: {@link #rememberClearDisplayEvent} is the only thing that writes it and it
     * returns early for anything posted from here, which is the whole automatic path.
     */
    private static volatile boolean clearNow;
    /**
     * Whether the controls are hidden because the automatic path hid them, as opposed to TikTok
     * or the user. Only these are brought back when the automatic path is switched off: a clear
     * display the user chose (remembered or not, since a paused process doesn't remember it) is
     * theirs.
     */
    private static volatile boolean automaticHidden;
    /**
     * Whether the live clear state was last set by this patch (remembered or automatic), as
     * opposed to TikTok's own bar. Only a clear this patch made is undone on an item with no id:
     * TikTok's own clear mode is the user's in-TikTok choice, and what TikTok does with it on
     * such an item is TikTok's business.
     */
    private static volatile boolean hushfeedCleared;
    /**
     * Whether the automatic path cleared the last video and nothing has asked for the controls
     * since. It outlives the swipe to the next video, whose own clear lands only after it
     * starts; see {@link #isCarryingClear}.
     */
    private static volatile boolean carrying;
    /**
     * Whether nothing has been decided about carrying yet in this process. The first video of a
     * cold start, and TikTok's spinner before it, showed the tabs, the buttons and the top items
     * for about a second until the saved Clear display landed on it (#84), so a choice that
     * clears each video as it starts is carried from the start. It ends at the first decision,
     * or after {@link #START_LIMIT_MS} so a feed that never loads gets its tabs back.
     */
    private static volatile boolean starting = true;
    private static boolean startLimitArmed;
    static final long START_LIMIT_MS = 10000;
    static final long PAGE_LIMIT_MS = 3000;
    /** The video page whose opening started the window, until it goes; see {@link #onPageOpened}. */
    private static WeakReference<Object> openedPage = new WeakReference<>(null);
    /**
     * The video page in front inside the main window, from its view being made until it pauses,
     * and the page the current video's state was taken on. See {@link #firstFrame}.
     */
    private static WeakReference<Object> frontPage = new WeakReference<>(null);
    private static WeakReference<Object> stateOn = new WeakReference<>(null);
    /**
     * The video page opened last, until a clear lands on it, it goes, or {@link #PAGE_LIMIT_MS}
     * passes. Leaving a cleared video page posts no exit, so the live state still says cleared as
     * the next one opens, and with the clear carried TikTok's top bar on that page showed over its
     * first frames until their state was taken (Favorites, S22 2026-10-27, #84).
     */
    private static WeakReference<Object> unclearedPage = new WeakReference<>(null);
    private static volatile boolean pageUncleared;
    private static final Runnable END_PAGE_HOLD = () -> {
        if (!pageUncleared) return;
        pageUncleared = false;
        unclearedPage.clear();
        VideoOverlayHider.refresh();
    };
    private static final Runnable END_START = () -> {
        if (!starting) return;
        starting = false;
        VideoOverlayHider.refresh();
    };
    /**
     * A remembered clear TikTok's panel turned down and didn't take in time: the controls come
     * back. Progress keeps asking, so a clear that lands later still lands.
     */
    private static final Runnable END_TURNED_DOWN_CARRY = () -> {
        if (!carrying || clearNow || Settings.AUTOMATIC_CLEAR_DISPLAY.get()) return;
        Logger.printDebug(() -> "Clear display: the remembered clear never landed, letting the controls back");
        turnedDownCarry = false;
        turnedDownEndedOn = activeId;
        setCarrying(false);
    };
    private static boolean observingPreferences;
    private static WeakReference<View> window = new WeakReference<>(null);
    private static final SharedPreferences.OnSharedPreferenceChangeListener PREFERENCES = (preferences, key) -> {
        if (key == null || key.equals(Settings.AUTOMATIC_CLEAR_DISPLAY.key)
                || key.equals(Settings.AUTOMATIC_CLEAR_DISPLAY_DELAY.key)
                || key.equals(Settings.CLEAR_DISPLAY_FADE_OUT.key)) cancelOnMain();
    };
    private static final ViewTreeObserver.OnWindowFocusChangeListener FOCUS = focused -> {
        if (!focused) cancel();
        else if (onFocus != null) onFocus.run();
    };
    private static final View.OnAttachStateChangeListener ATTACH = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) { }
        @Override public void onViewDetachedFromWindow(View view) {
            if (window.get() != view) return;
            cancel();
            onFocus = null;
            applied = false;
            currentId = null;
            manuallyChanged = false;
            if (view.getViewTreeObserver().isAlive()) view.getViewTreeObserver().removeOnWindowFocusChangeListener(FOCUS);
            view.removeOnAttachStateChangeListener(this);
            if (window.get() == view) window.clear();
        }
    };

    static void observeWindow(View view) {
        if (window.get() == view) return;
        View old = window.get();
        if (old != null) {
            if (old.getViewTreeObserver().isAlive()) old.getViewTreeObserver().removeOnWindowFocusChangeListener(FOCUS);
            old.removeOnAttachStateChangeListener(ATTACH);
        }
        cancel();
        onFocus = null;
        applied = false;
        // A manual exit belongs to this viewer. Reopening the same video gets a new attempt.
        currentId = null;
        manuallyChanged = false;
        window = new WeakReference<>(view);
        view.getViewTreeObserver().addOnWindowFocusChangeListener(FOCUS);
        view.addOnAttachStateChangeListener(ATTACH);
    }

    private static void cancelOnMain() {
        if (Looper.myLooper() == Looper.getMainLooper()) cancel();
        else MAIN.post(RememberClearDisplayPatch::cancel);
    }

    public static void onFirstFrame(Object controller) {
        if (controller != null) FRAMED.put(controller, Boolean.TRUE);
        WeakReference<Object> owner = new WeakReference<>(controller);
        MAIN.post(() -> {
            Object player = owner.get();
            if (player == null) return;
            Object activity = Reflect.readField(player, "activity");
            if (!(activity instanceof Activity) || ((Activity) activity).isFinishing()
                    || ((Activity) activity).isDestroyed()) {
                Logger.printDebug(() -> "Clear display: first frame with no live activity on the player");
                return;
            }
            observeWindow(((Activity) activity).getWindow().getDecorView());
            fadeWindow = new WeakReference<>((Activity) activity);
            Object aweme = readCurrentAweme(player);
            if (currentController.get() != player || currentModel.get() != aweme) {
                cancel();
                applied = false;
                currentController = new WeakReference<>(player);
            }
            WeakReference<Object> model = new WeakReference<>(aweme);
            currentModel = model;
            String id = Reflect.string(model.get(), "getAid", "aid");
            Logger.printDebug(() -> "Clear display: first frame on " + activity.getClass().getSimpleName()
                    + (id == null ? " with no video id" : id.equals(currentId) ? ", same video" : ", new video"));
            firstFrame(id, () -> {
                Object live = owner.get();
                Object context = Reflect.readField(live, "activity");
                Object item = model.get();
                return live != null && currentController.get() == live && item != null
                        && item == readCurrentAweme(live) && id != null
                        && id.equals(Reflect.string(item, "getAid", "aid"))
                        && context instanceof Activity && !((Activity) context).isFinishing()
                        && !((Activity) context).isDestroyed() && ((Activity) context).hasWindowFocus();
            }, RememberClearDisplayPatch::postClear);
        });
    }

    /**
     * Native progress can arrive after the first frame's panel has become eligible. It also stands
     * in for a first frame that never came: a video opened from search's grid is handed to the
     * detail page already playing, so its player there reports progress but no first frame, and
     * nothing started the automatic clear on it (#84).
     */
    public static void onPlaybackProgress(Object controller, String id) {
        if (controller != null && id != null && controller != currentController.get()
                && !FRAMED.containsKey(controller)) {
            Logger.printDebug(() -> "Clear display: a player started without a first frame");
            onFirstFrame(controller);
            return;
        }
        if (!awaitingNative || !progressQueued.compareAndSet(false, true)) return;
        long observed = generation;
        MAIN.post(() -> {
            progressQueued.set(false);
            if (observed != generation || !awaitingNative || pending != null || applied || manuallyChanged
                    || controller == null || currentController.get() != controller
                    || id == null || !clearStillWanted(id)) return;
            if (id.equals(turnedDownEndedOn)) {
                long now = SystemClock.uptimeMillis();
                if (now - lateAskAt < LATE_ASK_MS) return;
                lateAskAt = now;
            }
            if (onFocus != null) onFocus.run();
        });
    }

    static void firstFrame(String id, Condition stillCurrent, ClearEvent event) {
        // Progress or focus asking again for a clear the panel turned down on this video. Turned
        // down before focus, nothing waits on progress, and the carry says it was asked already.
        boolean retry = (awaitingNative || turnedDownCarry && carrying) && id != null && id.equals(activeId);
        if (id == null || !id.equals(activeId)) {
            turnedDownEndedOn = null;
            visit++;
        }
        activeId = id;
        activeCondition = stillCurrent;
        if (!observingPreferences) {
            Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(PREFERENCES);
            observingPreferences = true;
        }
        if (id == null || id.isEmpty()) {
            // Never cleared by this patch, whose clears are per video id. TikTok brings its
            // controls back on a new item by itself, so the live state, which the tab strip hide
            // reads, follows; left standing it kept TikTok's top bar away on such an item after
            // a remembered or automatic clear. A clear mode the user set through TikTok's own
            // bar is theirs and is left alone here.
            cancel();
            currentId = null;
            onFocus = null;
            applied = false;
            manuallyChanged = false;
            setCarrying(false);
            if (clearNow && hushfeedCleared) emit(event, false);
            return;
        }
        // The production condition holds only a weak reference to the current controller.
        onFocus = () -> firstFrame(id, stillCurrent, event);
        if (!Settings.AUTOMATIC_CLEAR_DISPLAY.get()) {
            cancel();
            currentId = null;
            applied = false;
            manuallyChanged = false;
            boolean remembered = false;
            boolean turnedDown = false;
            // Not under the daily hold, whose panel needs TikTok's tabs back (leaveForHold).
            // Nor under the feed lock, which covers the feed the same way and needs the tabs too.
            if (remembersClearDisplay() && !SessionBudget.isLocked() && !FeedLock.covers()) {
                long asked = generation;
                remembered = emit(event, true);
                // At a cold start the first frame beats TikTok's clear-mode panel, and the first
                // video kept its controls. Progress asks again, as on the automatic path. A video
                // that's already clear refuses too, the panel having nothing to do, and asking
                // it again would undo TikTok's own exits; with no focus, regaining it asks.
                turnedDown = !remembered && !clearNow && asked == generation;
                if (turnedDown && stillCurrent.holds()) {
                    awaitingNative = true;
                }
                if (!remembered) {
                    boolean again = awaitingNative;
                    Logger.printDebug(() -> "Clear display: TikTok's clear-mode panel didn't take the remembered clear"
                            + (again ? ", asking again on progress" : ""));
                }
            }
            // Switched off while it had the controls hidden: TikTok brings them back on the next
            // video by itself, but the live state, which the tab strip hide reads, would say
            // hidden until TikTok's own clear display bar was used (S22, 2026-09-23). The same
            // goes for a clear made by hand with Keep Clear display across videos off (#232).
            // Paused, that switch reads off like every other, and TikTok's own clear is left alone.
            // Focus coming back to the video it was made on, as TikTok's long press panel
            // closes, is not a new video: ended there, its own Clear display undid itself (#232).
            else if (automaticHidden || (clearNow && !Setting.isPaused()
                    && !Settings.REMEMBER_CLEAR_DISPLAY_ON_SCROLL.get() && !id.equals(clearedByHandOn))) {
                emit(event, false);
            }
            if (!id.equals(clearedByHandOn)) clearedByHandOn = null;
            // A remembered clear lands on every video as it starts, the way the automatic path
            // with no delay does, so it carries the same way: a video opened from Favorites
            // showed its controls for about a second until its clear landed (#84). One the panel
            // turned down carries while progress or focus asks again, or a cold start's first
            // video showed its tabs and buttons in between. Its first frame can come before the
            // window has focus, which asks again as it comes, and the panel turned down four more
            // asks before one landed about 0.9 s in (S22, 2026-11-11). Not taken within
            // PAGE_LIMIT_MS of the first refusal, the controls come back for that video.
            boolean carryTurnedDown = turnedDown && (retry ? turnedDownCarry : !id.equals(turnedDownEndedOn));
            turnedDownCarry = carryTurnedDown;
            setCarrying(remembered || carryTurnedDown);
            // Only a first try starts the limit. A retry turned down again keeps the one running.
            if (!retry || !carryTurnedDown) {
                MAIN.removeCallbacks(END_TURNED_DOWN_CARRY);
                if (carryTurnedDown) MAIN.postDelayed(END_TURNED_DOWN_CARRY, PAGE_LIMIT_MS);
            }
            return;
        }
        // A video page opened inside the main window (search on 47.5.3) is a new viewer, the way a
        // new window is: backed out of a result whose controls were brought back by hand, the same
        // result opened again stayed uncleared (#84, S22 2026-10-23).
        Object front = frontPage.get();
        if (front != null && id.equals(currentId) && stateOn.get() != front) {
            Logger.printDebug(() -> "Clear display: same video on a newly opened page");
            currentId = null;
        }
        if (!id.equals(currentId)) {
            cancel();
            currentId = id;
            stateOn = new WeakReference<>(front);
            applied = false;
            manuallyChanged = false;
            emit(event, false);
        }
        if (pending != null || applied || manuallyChanged) {
            Logger.printDebug(() -> "Clear display: automatic clear not started, "
                    + (manuallyChanged ? "changed by hand on this video" : applied ? "already cleared" : "one is pending"));
            // Back on the video whose controls were brought back, through its window's focus
            // coming back, a page's start window that never saw a video of its own ends here.
            if (manuallyChanged && starting) setCarrying(false);
            return;
        }
        armAutomaticClear(id, stillCurrent, event, awaitingNative ? 0 : automaticDelay());
    }

    private static long automaticDelay() {
        return Math.max(0, Math.min(30000, Settings.AUTOMATIC_CLEAR_DISPLAY_DELAY.get()));
    }

    /**
     * The automatic clear of video {@code id}, {@code delay} from now unless something comes first.
     * With Fade the controls out on, the controls fade first and the clear goes out once they're
     * gone, if it still should then (#501).
     */
    private static void armAutomaticClear(String id, Condition stillCurrent, ClearEvent event, long delay) {
        long attempt = generation;
        pending = () -> {
            if (attempt != generation) return;
            if (!automaticClearWanted(id, stillCurrent)) {
                pending = null;
                Logger.printDebug(() -> "Clear display: automatic clear skipped, the video or its window isn't current");
                return;
            }
            // pending stays set while the controls fade, so a new video's start doesn't arm a
            // second clear over it; cancel() ends the fade with the rest.
            if (fadeFirst(attempt, id, stillCurrent, event)) return;
            pending = null;
            landAutomaticClear(attempt, event);
        };
        MAIN.postDelayed(pending, delay);
    }

    /** Whether the automatic clear of video {@code id} should go out now. */
    private static boolean automaticClearWanted(String id, Condition stillCurrent) {
        return Settings.AUTOMATIC_CLEAR_DISPLAY.get() && id.equals(currentId) && stillCurrent.holds()
                && !SessionBudget.isLocked() && !FeedLock.covers();
    }

    private static boolean landAutomaticClear(long attempt, ClearEvent event) {
        if (emit(event, true)) {
            applied = true;
            automaticHidden = true;
            awaitingNative = false;
            setCarrying(true);
            Logger.printDebug(() -> "Clear display: automatic clear landed");
            return true;
        }
        if (attempt == generation) awaitingNative = true;
        Logger.printDebug(() -> "Clear display: TikTok's clear-mode panel didn't take the automatic clear");
        return false;
    }

    /**
     * Fade the controls out (#501): takes the controls to nothing before the clear goes out. False
     * when the switch is off, when the faded Clear display keeps them in sight anyway, or when
     * there's nothing on screen to fade; the clear then goes out at once, as without the switch.
     * When the fade ends the clear's conditions are checked again, so a video that stopped being
     * current gets its controls back instead. A touch during the fade keeps the controls, and the
     * clear waits again as after a tap that brings them back.
     */
    private static boolean fadeFirst(long attempt, String id, Condition stillCurrent, ClearEvent event) {
        if (!Settings.CLEAR_DISPLAY_FADE_OUT.get() || VideoOverlayHider.keepsControlsInClearDisplay()) return false;
        Activity on = fadeWindow.get();
        List<View> views;
        try {
            views = fadeTargets.find(on);
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not find the controls to fade", error);
            return false;
        }
        return ClearDisplayFadeOut.start(on, views, new ClearDisplayFadeOut.Listener() {
            @Override
            public void ended() {
                if (attempt != generation) {
                    ClearDisplayFadeOut.stop();
                    return;
                }
                pending = null;
                if (!automaticClearWanted(id, stillCurrent)) {
                    ClearDisplayFadeOut.stop();
                    Logger.printDebug(() -> "Clear display: the fade ended on a video that isn't current, controls given back");
                    return;
                }
                if (landAutomaticClear(attempt, event)) ClearDisplayFadeOut.restoreAfterClear();
                else ClearDisplayFadeOut.stop();
            }

            @Override
            public void touched() {
                if (attempt != generation) return;
                cancel();
                Logger.printDebug(() -> "Clear display: a touch during the fade kept the controls");
                armAutomaticClear(id, stillCurrent, event, Math.max(TAP_SHOW_MS, automaticDelay()));
            }
        });
    }

    /** The least time controls a tap brought back stay up, whatever the delay (#501). */
    public static final long TAP_SHOW_MS = 3000;

    /**
     * A single tap on a feed video, as TikTok's panel is about to pause or play it ({@code what}
     * 0, BaseListFragmentPanel.handleMsg). With Tap brings the controls back on, a tap on a video
     * whose controls the automatic clear hid brings them back instead of pausing it, and the
     * automatic clear hides them again after its delay, or {@link #TAP_SHOW_MS} if that's longer
     * (#501). True when the tap was taken, so TikTok leaves the video playing. A clear made by
     * hand, or with Hushfeed paused, is left to TikTok's tap.
     */
    public static boolean onFeedTap(int what) {
        if (what != 0 || !Settings.AUTOMATIC_CLEAR_DISPLAY.get() || !Settings.TAP_SHOWS_CLEARED_CONTROLS.get()
                || Setting.isPaused() || !clearNow || !automaticHidden) return false;
        String id = currentId;
        Condition stillCurrent = activeCondition;
        if (id == null || stillCurrent == null || !id.equals(activeId)) return false;
        cancel();
        emit(tapEvent, false);
        applied = false;
        setCarrying(false);
        Logger.printDebug(() -> "Clear display: a tap brought the controls back");
        armAutomaticClear(id, stillCurrent, tapEvent, Math.max(TAP_SHOW_MS, automaticDelay()));
        return true;
    }

    /** Where a tap's change is posted; a test stands in its own. */
    static ClearEvent tapEvent = RememberClearDisplayPatch::postClear;

    /** What Fade the controls out takes down in a window; a test stands in its own views. */
    interface FadeTargets {
        List<View> find(Activity window);
    }

    /** The activity of the player whose first frame came last: where the controls fade (#501). */
    static WeakReference<Activity> fadeWindow = new WeakReference<>(null);
    static FadeTargets fadeTargets = VideoOverlayHider::clearFadeTargets;

    /**
     * The daily hold went up over a cleared screen. Its panel says messages, profiles and search
     * still work, and clear display has taken away the tabs that lead there, so TikTok's controls
     * come back with it. Only a clear display this patch posted or saw TikTok post is undone, and
     * neither the remembered nor the automatic path clears again while the hold runs. The choice
     * itself stays saved, so the next video after the hold clears as before.
     */
    public static void leaveForHold() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(RememberClearDisplayPatch::leaveForHold);
            return;
        }
        cancel();
        applied = false;
        setCarrying(false);
        if (clearNow) emit(RememberClearDisplayPatch::postClear, false);
    }

    /** A fresh process's state, for the test classes that share this one's statics. */
    static void resetForTests() {
        cancel();
        currentId = null;
        onFocus = null;
        applied = false;
        manuallyChanged = false;
        starting = true;
        startLimitArmed = false;
        MAIN.removeCallbacks(END_START);
        MAIN.removeCallbacks(END_TURNED_DOWN_CARRY);
        turnedDownCarry = false;
        turnedDownEndedOn = null;
        lateAskAt = -LATE_ASK_MS;
        endPageHold();
        openedPage.clear();
        frontPage.clear();
        stateOn.clear();
        View old = window.get();
        if (old != null) {
            if (old.getViewTreeObserver().isAlive()) old.getViewTreeObserver().removeOnWindowFocusChangeListener(FOCUS);
            old.removeOnAttachStateChangeListener(ATTACH);
        }
        window.clear();
        clearNow = false;
        hushfeedCleared = false;
        automaticHidden = false;
        carrying = false;
        currentController.clear();
        currentModel.clear();
        FRAMED.clear();
        activeCondition = null;
        activeId = null;
        clearedByHandOn = null;
        nativeEvent = null;
        nativeCell = null;
        nativeController = null;
        nativeModel = null;
        nativeCondition = null;
        progressQueued.set(false);
        readerPost = RememberClearDisplayPatch::postAsReader;
        tapEvent = RememberClearDisplayPatch::postClear;
        fadeWindow = new WeakReference<>(null);
        fadeTargets = VideoOverlayHider::clearFadeTargets;
    }

    /** Whether the controls are hidden right now, automatically or by the user. */
    public static boolean isClearDisplayNow() {
        return clearNow;
    }

    /**
     * Whether the controls should stay away across a swipe: the last video was cleared by the
     * automatic path (no delay chosen) or the remembered choice, the next one is cleared as soon
     * as it starts, and nobody has asked for the controls back. TikTok's clear mode belongs to one
     * video, so until the next one's clear lands it shows its buttons, its progress bar and the
     * tabs, and a slow drag shows them on the incoming video too (#84). The overlay hider keeps
     * them away while this holds. Before the first video of a cold start it holds as well.
     */
    public static boolean isCarryingClear() {
        if (SessionBudget.isLocked() || FeedLock.covers()) return false;
        boolean clearsAsItStarts = Settings.AUTOMATIC_CLEAR_DISPLAY.get()
                ? Settings.AUTOMATIC_CLEAR_DISPLAY_DELAY.get() == 0
                : remembersClearDisplay();
        if (!clearsAsItStarts) return false;
        if (carrying) return true;
        if (!starting || !SettingsStatus.automaticClearDisplayEnabled) return false;
        if (!startLimitArmed) {
            startLimitArmed = true;
            MAIN.postDelayed(END_START, START_LIMIT_MS);
        }
        return true;
    }

    /**
     * A video page opened from search, a profile, a hashtag or a sound (DetailActivity) starts the
     * way a cold start does: with a choice that clears each video as it starts, its first video's
     * controls stay away until its own clear lands. Its player there often reports no first
     * frame, so that clear waits for the first progress report, and after the controls had been
     * brought back by hand on the feed (which a search starts with, since Clear display hides the
     * search button) they showed for about half a second (#84). The page is that activity, or
     * on 47.1.4 the video page fragment search opens inside the main activity. Such a fragment
     * is also a new viewer for the automatic clear, which a new activity already is through its
     * window.
     */
    public static void onPageOpened(Object page) {
        if (page != null && !(page instanceof Activity)) frontPage = new WeakReference<>(page);
        unclearedPage = new WeakReference<>(page);
        pageUncleared = true;
        MAIN.removeCallbacks(END_PAGE_HOLD);
        MAIN.postDelayed(END_PAGE_HOLD, PAGE_LIMIT_MS);
        if (carrying) return;
        Logger.printDebug(() -> "Clear display: video page opened, "
                + (page instanceof Activity ? "its own window" : "in the main window"));
        starting = true;
        // A page's own limit, armed now: the result is usually handed over already playing, and
        // a photo post never reports anything, so its controls come back after a moment.
        startLimitArmed = true;
        MAIN.removeCallbacks(END_START);
        MAIN.postDelayed(END_START, PAGE_LIMIT_MS);
        openedPage = new WeakReference<>(page);
    }

    /**
     * The page that opened a start window is going away. Left before its clear landed, the window
     * would have hidden the controls of the video behind it, which had them brought back by hand.
     */
    public static void onPageLeft(Object page) {
        // Back on it without a new view (a profile opened over it), it is the same viewer.
        if (page != null && frontPage.get() == page) frontPage.clear();
        if (page != null && unclearedPage.get() == page) endPageHold();
        if (page == null || openedPage.get() != page) return;
        openedPage.clear();
        END_START.run();
    }

    /**
     * Whether the video page opened last hasn't had a clear land on it yet. The live state can't
     * say: it may still be the last page's, which ended with no exit.
     */
    public static boolean isPageUncleared() {
        return pageUncleared;
    }

    private static void endPageHold() {
        MAIN.removeCallbacks(END_PAGE_HOLD);
        pageUncleared = false;
        unclearedPage.clear();
    }

    private static void setCarrying(boolean carry) {
        boolean started = starting;
        starting = false;
        if (carrying == carry && !started) return;
        carrying = carry;
        Logger.printDebug(() -> "Clear display: " + (carry ? "carrying the clear" : "not carrying the clear")
                + (started ? ", start window over" : ""));
        MAIN.post(VideoOverlayHider::refresh);
    }

    private static boolean emit(ClearEvent event, boolean clear) {
        long dispatch = generation;
        try {
            boolean accepted = event.accept(clear);
            if (dispatch != generation) return false;
            if (clear && !accepted) return false;
            if (clear) {
                endPageHold();
                MAIN.removeCallbacks(END_TURNED_DOWN_CARRY);
                turnedDownCarry = false;
                // Landed, so a later ask the panel turns down on this video carries again.
                turnedDownEndedOn = null;
            }
            if (clearNow != clear) {
                clearNow = clear;
                MAIN.post(VideoOverlayHider::refresh);
            }
            // Withdrawing our auxiliary hiding is safe even if TikTok already exited and
            // skipped its native no-op. That is not an acknowledgment of a native transition.
            if (accepted || !clear) {
                hushfeedCleared = clear;
                automaticHidden = false;
            }
            return accepted;
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not change clear display", error);
            return false;
        } finally {
            nativeEvent = null;
            nativeCell = null;
            nativeController = null;
            nativeModel = null;
            nativeCondition = null;
        }
    }

    static void cancel() {
        generation++;
        awaitingNative = false;
        if (pending != null) MAIN.removeCallbacks(pending);
        pending = null;
        // A fade going now, or one waiting at 0 for its frame, gives the controls back (#501).
        ClearDisplayFadeOut.stop();
    }

    public static void rememberClearDisplayEvent(Object event) {
        if (event == null) return;
        Object clear = Reflect.readField(event, "LIZ");
        Object type = Reflect.readField(event, "LIZIZ");
        if (!(clear instanceof Boolean) || !(type instanceof Integer)) return;
        if ((Integer) type == SWITCH_PAGE || (Integer) type == NOTIFY_EXIT) return;
        // Before TikTok handles it, ours included: what the faded Clear display keeps (#84).
        if ((Boolean) clear) VideoOverlayHider.beforeClearDisplay(event);
        Logger.printDebug(() -> "Clear display event: type " + type + ", clear " + clear
                + (event == nativeEvent ? ", posted by Metra" : ""));
        if (event == nativeEvent) return;
        if ((Boolean) clear) endPageHold();
        if (clearNow != (Boolean) clear) {
            clearNow = (Boolean) clear;
            MAIN.post(VideoOverlayHider::refresh);
        }
        // TikTok's own change: from here the state is the user's, not this patch's.
        hushfeedCleared = false;
        // TikTok's own change: the state is TikTok's or the user's from here.
        automaticHidden = false;
        // A turned-down clear it ends isn't carried again on that video's next ask, a back press
        // included, even when focus never asked on it and the next ask reads as a first try. A
        // clear that had landed carries again if the panel turns down the ask after it.
        String endedOn = activeId;
        long endedVisit = visit;
        Runnable endCarry = () -> {
            if (endedVisit != visit || !Objects.equals(endedOn, activeId)) return;
            MAIN.removeCallbacks(END_TURNED_DOWN_CARRY);
            if (turnedDownCarry) turnedDownEndedOn = endedOn;
            turnedDownCarry = false;
            setCarrying(false);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) endCarry.run();
        else MAIN.post(endCarry);
        // Exits TikTok makes by itself, not the reader's choice: on an opened video the first back
        // press leaves clear mode before the page (BACK_BUTTON from DetailPageComponent, OTHER_EXIT
        // from the clear-mode panel's Back key handler on 47.1.4), a screen recording or cast
        // starting leaves it, and so does paid series content. OTHER_EXIT also comes from the more
        // button opening the share panel and from background play. The state follows them, but
        // they don't stick to the video or overwrite the remembered choice. Counted, the back
        // press kept a video replayed from search from clearing again (#84).
        int kind = (Integer) type;
        if (kind == BACK_BUTTON || kind == OTHER_EXIT || kind == SCREEN_RECORD || kind == SWITCH_AD) return;
        clearedByHandOn = (Boolean) clear ? activeId : null;
        long observed = generation;
        Runnable changed = () -> {
            if (observed != generation) return;
            manuallyChanged = true;
            cancel();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) changed.run();
        else MAIN.post(changed);
        // Paused, TikTok's own clear mode is not remembered over the choice kept for later.
        if (Setting.isPaused()) return;
        // Not kept for the next video: nothing is remembered, so turning the switch back on
        // later doesn't bring back a Clear display from before (#232).
        Settings.CLEAR_DISPLAY.save((Boolean) clear && Settings.REMEMBER_CLEAR_DISPLAY_ON_SCROLL.get());
    }

    /**
     * TikTok's video pager picked a new video, as a swipe lets go and the pager starts settling on
     * it. With Keep Clear display across videos off, a clear by hand ends here: TikTok carries its
     * Clear display over the swipe, and ended at the next video's first frame, the tabs, the
     * caption and the bottom bar came back after that video had settled, and it jumped (#232).
     * Posted, so TikTok's own listeners have the new video before the exit reaches it. Kept,
     * Automatic or paused, the first frame decides as before.
     */
    public static void onFeedPageSelected(Object pager, int position, boolean dispatch) {
        if (!dispatch) return;
        MAIN.post(RememberClearDisplayPatch::endClearForNewPage);
    }

    static void endClearForNewPage() {
        if (!clearNow || Setting.isPaused() || Settings.AUTOMATIC_CLEAR_DISPLAY.get()
                || Settings.REMEMBER_CLEAR_DISPLAY_ON_SCROLL.get()) return;
        Logger.printDebug(() -> "Clear display: a new video was picked, ending a clear that isn't kept");
        clearedByHandOn = null;
        emit(RememberClearDisplayPatch::postClear, false);
    }

    /** Whether the next video starts cleared because the last one was cleared by hand. */
    private static boolean remembersClearDisplay() {
        return Settings.REMEMBER_CLEAR_DISPLAY_ON_SCROLL.get() && Settings.CLEAR_DISPLAY.get();
    }

    /** Whether a clear TikTok's panel wasn't ready for is still wanted on this video. */
    private static boolean clearStillWanted(String id) {
        return Settings.AUTOMATIC_CLEAR_DISPLAY.get() ? id.equals(currentId)
                : remembersClearDisplay() && id.equals(activeId);
    }

    /** Where a gesture's change is posted; a test stands in its own. */
    interface ReaderPost {
        void post(boolean clear);
    }

    static ReaderPost readerPost = RememberClearDisplayPatch::postAsReader;

    /**
     * Double tap or Long press set to Clear display (#136): on when it's off, off when it's on.
     * The event is the one TikTok's own long press menu posts, left unmarked, so it reaches
     * {@link #rememberClearDisplayEvent} as the reader's change: remembered for the next video,
     * Automatic Clear display done with on this one, and the faded controls set up as for TikTok's
     * button. False when no video took it, a LIVE or an ad, or a bundle without this patch, and
     * for a clear under the daily hold or the feed lock, whose panels need TikTok's tabs.
     */
    public static boolean toggleFromGesture() {
        boolean clear = !clearNow;
        if (clear && (SessionBudget.isLocked() || FeedLock.covers())) return false;
        try {
            readerPost.post(clear);
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not change clear display from a gesture", error);
            return false;
        }
        return clearNow == clear;
    }

    // Resolved from native first-frame code and clear-display event at patch time.
    private static Object readCurrentAweme(Object controller) { return null; }
    private static boolean postClear(boolean clear) { return false; }
    /** postClear's event without the mark that keeps it from counting as the reader's. */
    private static void postAsReader(boolean clear) { }

    static void beginNativeDispatch(Object event, boolean clear) {
        nativeEvent = event;
        nativeCell = null;
        nativeWanted = clear;
        nativeApplied = false;
        nativeGeneration = generation;
        nativeId = activeId;
        nativeController = currentController.get();
        nativeModel = currentModel.get();
        nativeCondition = activeCondition;
    }

    // Resolves the panel's exact PlayerController at patch time.
    public static void onNativePanelApply(Object event, Object cell, Object panel) { }

    /** Called only at the panel's current-holder apply, never its adjacent-cell refresh. */
    public static void beforeNativeApply(Object event, Object cell, Object controller) {
        if (event != nativeEvent || controller != nativeController || !nativeDispatchCurrent()) return;
        if (nativeModel == Reflect.invoke(cell, "getAweme")) {
            if (nativeCell != cell) nativeApplied = false;
            nativeCell = cell;
        }
    }

    /** Reached only after the native cell updated its controls and published completion. */
    public static void onNativeApplied(Object cell, boolean clear) {
        if (nativeDispatchCurrent() && cell == nativeCell && nativeWanted == clear
                && nativeModel == Reflect.invoke(cell, "getAweme")) nativeApplied = true;
    }

    static boolean finishNativeDispatch() {
        return nativeDispatchCurrent() && nativeApplied && nativeCell != null
                && nativeModel == Reflect.invoke(nativeCell, "getAweme");
    }

    private static boolean nativeDispatchCurrent() {
        return nativeEvent != null && nativeGeneration == generation && nativeId != null
                && nativeId.equals(activeId) && nativeController != null
                && nativeController == currentController.get() && nativeModel != null
                && nativeModel == currentModel.get() && nativeCondition != null && nativeCondition.holds();
    }
}
