/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.interaction;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceIdCache;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.CurrentVideoAuthor;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.cleardisplay.RememberClearDisplayPatch;
import app.morphe.extension.tiktok.download.CoverSaver;
import app.morphe.extension.tiktok.download.OriginalSoundDownloads;
import app.morphe.extension.tiktok.download.ExternalDownloader;
import app.morphe.extension.tiktok.download.FrameSaver;
import app.morphe.extension.tiktok.download.OriginalPhotos;
import app.morphe.extension.tiktok.download.ScrollLoader;
import app.morphe.extension.tiktok.share.ShareUrlSanitizer;
import app.morphe.extension.tiktok.feedfilter.SoundIdentity;
import app.morphe.extension.tiktok.notinterested.AlsoFilter;
import app.morphe.extension.tiktok.notinterested.NotInterested;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.speed.PlaybackSpeedPatch;
import app.morphe.extension.tiktok.wellbeing.SleepTimer;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

public final class GestureActions {
    private static final Map<Object, CommentControl> COMMENTS = new WeakHashMap<>();
    private GestureActions() {}

    private static final class CommentControl {
        WeakReference<View> view = new WeakReference<>(null);
        String videoId;
        /** The post bound with the id, for the long press actions that need more than its id. */
        WeakReference<Object> aweme = new WeakReference<>(null);
        /** Where TikTok says the cell's post was opened from, for the collections popup's enter_from. */
        String eventType;
    }

    private static CommentControl commentControl(Object owner) {
        CommentControl control = COMMENTS.get(owner);
        if (control == null) {
            control = new CommentControl();
            COMMENTS.put(owner, control);
        }
        return control;
    }

    public static void registerCommentView(Object owner, View view) {
        for (Map.Entry<Object, CommentControl> entry : COMMENTS.entrySet()) {
            if (entry.getKey() != owner && entry.getValue().view.get() == view) entry.getValue().view.clear();
        }
        commentControl(owner).view = new WeakReference<>(view);
    }

    public static void bindCommentView(Object owner, Object params) {
        Object aweme = Reflect.property(params, "getAweme", "aweme");
        CommentControl control = commentControl(owner);
        control.videoId = Reflect.string(aweme, "getAid", "aid");
        control.aweme = new WeakReference<>(aweme);
        control.eventType = Reflect.string(params, "getEventType", "mEventType");
    }

    /**
     * Each heart's assem and its view, for Like the video. The heart needs no video id of its own:
     * it's found beside the comment button the gesture picked, and its assem likes the post it's
     * bound to.
     */
    private static final Map<Object, WeakReference<View>> HEARTS = new WeakHashMap<>();

    /** {@code VideoDiggAssem.onViewCreated}, which TikTok runs again as a cell's assems are reused. */
    public static void registerLikeView(Object owner, View view) {
        for (Map.Entry<Object, WeakReference<View>> entry : HEARTS.entrySet()) {
            if (entry.getKey() != owner && entry.getValue().get() == view) entry.getValue().clear();
        }
        HEARTS.put(owner, new WeakReference<>(view));
    }

    /**
     * Runs at the start of each method a double tap reaches on its way to TikTok's like, on the
     * main thread. Returning true swallows the gesture, which is what keeps the like from also
     * happening. The legacy panel hands the tap on to the modern one, so a swallowed tap never
     * reaches the second guard and an action runs once.
     *
     * <p>A double tap lands with the finger still down, as a long press does, so the Long press
     * actions run from here unchanged: the sleep timer's picker is posted until the touch is done
     * with, and a frame is read at the tap. Seek from the edges stays with the long press. Where the
     * tap landed matters to Double tap by corner and to Seek back / forward, the double tap's own
     * jump on the left and right thirds (#555).
     *
     * <p>Each guard hands over the tap's event. A route that reached a second guard with the same
     * tap, rather than through the panel that swallows it, gets the first guard's answer back and
     * the action doesn't run twice. A copy of the event carries the same times, so it counts too.
     */
    public static boolean onDoubleTap(MotionEvent event) {
        if (event != null && event.getDownTime() == answeredTapDown && event.getEventTime() == answeredTapAt) {
            return answeredTap;
        }
        boolean answer = runDoubleTap(doubleTapAction(event), event);
        // Not swallowed, the tap goes on to TikTok's own like.
        if (!answer) answer = heldForTheWait();
        if (event != null) {
            answeredTapDown = event.getDownTime();
            answeredTapAt = event.getEventTime();
            answeredTap = answer;
            if (answer) {
                tookTapFrom = event.getDownTime();
                tookTapAt = SystemClock.uptimeMillis();
            }
        }
        return answer;
    }

    /** The double tap the last guard answered, by its event's times, and what it answered. */
    private static long answeredTapDown = Long.MIN_VALUE;
    private static long answeredTapAt = Long.MIN_VALUE;
    private static boolean answeredTap;

    /**
     * The last double tap Hushfeed took: the down time of the event it was handed and when it ran,
     * on the uptime clock touch events use. Android's gesture detector still times a long press
     * from a double tap's second touch, and so do TikTok's own timers, so a finger left down a
     * moment too long also got TikTok's long press, and its share panel opened over the comments
     * the tap had opened (#63).
     */
    private static long tookTapFrom = Long.MIN_VALUE;
    private static long tookTapAt = Long.MIN_VALUE;

    /** Forgets the last double taps answered and taken, for tests that share the class across runs. */
    static void forgetDoubleTaps() {
        answeredTapDown = Long.MIN_VALUE;
        answeredTapAt = Long.MIN_VALUE;
        tookTapFrom = Long.MIN_VALUE;
        tookTapAt = Long.MIN_VALUE;
    }

    /**
     * Whether a long press whose touch went down at {@code downTime} is the second touch of a
     * double tap Hushfeed took. The detector hands the tap either touch's down, and either went
     * down before the tap ran, so a touch that went down in between is the second one. A new
     * touch goes down after.
     */
    static boolean isTakenDoubleTap(long downTime) {
        return tookTapAt != Long.MIN_VALUE && downTime >= tookTapFrom && downTime <= tookTapAt;
    }

    /**
     * The same for a press that arrives without its touch, from TikTok's own timers. They fire
     * 350 to 500 ms after the down, and the tap ran at that down, so a press that soon after the
     * tap is its touch. A new one needs a lift and a full hold first, so only a third touch that
     * goes down within about a third of a second of the tap and stays down loses its press here.
     */
    static boolean isTakenDoubleTap() {
        if (tookTapAt == Long.MIN_VALUE) return false;
        long since = SystemClock.uptimeMillis() - tookTapAt;
        return since >= 0 && since <= Math.max(ViewConfiguration.getLongPressTimeout(), 500) + 300;
    }

    /** {@link #onDoubleTap(MotionEvent)} for a tap with no event to tell it apart by. */
    public static boolean onDoubleTap() {
        return runDoubleTap(doubleTapAction(null), null) || heldForTheWait();
    }

    /**
     * Whether a gesture about to like the video on screen waits out Wait between likes and
     * follows (#619). Too soon, it's dropped with a note and nothing is sent; otherwise the wait
     * starts again from it. A video already liked, or none to read, isn't held.
     */
    static boolean heldForTheWait() {
        if (LikeFollowCount.waitMs() <= 0) return false;
        Object aweme = onScreenAweme();
        if (aweme == null || Boolean.TRUE.equals(Reflect.invoke(aweme, "isLike"))) return false;
        if (LikeFollowCount.tooSoon()) return true;
        LikeFollowCount.noteTap();
        return false;
    }

    /** The double tap choice that jumps back or forward by which third the tap landed in (#555). */
    public static final String SEEK = "seek";

    /**
     * Runs a double tap's choice. Seek back / forward is the double tap's own: it places the tap
     * in a third of the window the way Seek from the edges places a long press, and moves the
     * video on screen back on the left and forward on the right. A tap in the middle, one with
     * no event or window to place it against, any tap on a photo post, and one on a post with
     * nothing playing to move go on to TikTok's like.
     */
    private static boolean runDoubleTap(String action, MotionEvent event) {
        if (!SEEK.equals(action)) return runAction(action);
        long delta = doubleTapSeekDelta(event);
        if (delta == 0) return false;
        Object aweme = onScreenAweme();
        Object playing = CurrentVideoAuthor.getAweme();
        // A photo post has no timeline to move, so a side tap likes it as the middle does. Its
        // sound's player ticks under the post's own id, so a seek would be taken on the sound:
        // nothing on screen moves and the like is lost. Either post counts, the one on screen
        // and the one the player named, since a slideshow may only have reached one of them.
        String photo = isPhotoPost(aweme) ? "on screen" : isPhotoPost(playing) ? "playing" : null;
        long length = videoLengthMs(aweme);
        String videoId = Reflect.string(aweme, "getAid", "aid");
        // Named, as the edge seek names it, so a post that never reported progress isn't moved.
        // Nothing to move leaves the tap to TikTok rather than swallowing the like.
        boolean seek = photo == null && length != 0 && FeedSeek.seekBy(videoId, delta);
        String chosen = seek ? "seek " + delta + " ms"
                : photo != null ? "like, the " + photo + " post is a photo post"
                : length == 0 ? "like, the post on screen has no video length"
                : "like, nothing is playing it";
        String playingId = Reflect.string(playing, "getAid", "aid");
        Logger.printDebug(() -> "Seek double tap: " + chosen + " (on screen " + videoId
                + " photo=" + isPhotoPost(aweme) + ", playing " + playingId
                + " photo=" + isPhotoPost(playing) + ", video length " + length + " ms)");
        return seek;
    }

    /**
     * Whether a post is a photo post, the three ways TikTok carries one: a story's or an older
     * post's pictures, a feed slideshow's photo mode pictures, or a text post's slides. A feed
     * slideshow (aweme type 150) fills only the photo mode one, so asking for pictures alone,
     * as a story's seek bar does, took it for a video (#555).
     */
    static boolean isPhotoPost(Object aweme) {
        if (aweme == null) return false;
        if (StoryControls.isPhoto(aweme)) return true;
        return Reflect.property(aweme, "getPhotoModeImageInfo", "photoModeImageInfo") != null
                || Reflect.property(aweme, "getPhotoModeTextInfo", "photoModeTextInfo") != null;
    }

    /**
     * The length the post's own video says it has, in milliseconds: 0 when it says it has none,
     * as a photo post's does, and -1 when there's no post or video to ask.
     */
    static long videoLengthMs(Object aweme) {
        Object video = aweme == null ? null : Reflect.property(aweme, "getVideo", "video");
        Object length = video == null ? null : Reflect.property(video, "getDuration", "duration");
        if (!(length instanceof Number)) return -1;
        return Math.max(0, ((Number) length).longValue());
    }

    /** How far a Seek back / forward double tap at this event moves the video, in milliseconds. */
    static long doubleTapSeekDelta(MotionEvent event) {
        return sideDelta(sideOf(event), Settings.DOUBLE_TAP_SEEK_SECONDS.get());
    }

    /**
     * The double tap choice for a tap at this event: its corner's with Double tap by corner on,
     * the plain choice otherwise or for a tap with no event or window to place it against (#232).
     */
    static String doubleTapAction(MotionEvent event) {
        if (event == null || !Settings.DOUBLE_TAP_SPLIT_ZONES.get()) return Settings.DOUBLE_TAP_ACTION.get();
        // The window's size and the event's own x and y, as sideOf places a long press: the
        // listener's touch layer fills the window, and getRawX would be off in a split view.
        Context context = Utils.getWindowContext();
        if (context == null) return Settings.DOUBLE_TAP_ACTION.get();
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int width = metrics.widthPixels;
        int height = metrics.heightPixels;
        if (width <= 0 || height <= 0) return Settings.DOUBLE_TAP_ACTION.get();
        boolean left = event.getX() < width / 2;
        boolean top = event.getY() < height / 2;
        if (top) return (left ? Settings.DOUBLE_TAP_TOP_LEFT_ACTION : Settings.DOUBLE_TAP_TOP_RIGHT_ACTION).get();
        return (left ? Settings.DOUBLE_TAP_BOTTOM_LEFT_ACTION : Settings.DOUBLE_TAP_BOTTOM_RIGHT_ACTION).get();
    }

    /**
     * The double tap window the feed's tap timer works with (#239). TikTok holds each tap on a
     * video back for this long before it pauses or plays, in case a second tap follows, and takes
     * a touch inside it as that second tap. With every double tap set to do nothing there is
     * nothing to wait for, so the window is zero: a tap acts as the finger lifts, and quick taps
     * each count as taps.
     */
    public static int feedDoubleTapTimeout(int timeout) {
        return doubleTapDoesNothing() ? 0 : timeout;
    }

    /** Whether a double tap anywhere on the video does nothing, with or without Double tap by corner. */
    static boolean doubleTapDoesNothing() {
        if (!Settings.DOUBLE_TAP_SPLIT_ZONES.get()) return "nothing".equals(Settings.DOUBLE_TAP_ACTION.get());
        return "nothing".equals(Settings.DOUBLE_TAP_TOP_LEFT_ACTION.get())
                && "nothing".equals(Settings.DOUBLE_TAP_TOP_RIGHT_ACTION.get())
                && "nothing".equals(Settings.DOUBLE_TAP_BOTTOM_LEFT_ACTION.get())
                && "nothing".equals(Settings.DOUBLE_TAP_BOTTOM_RIGHT_ACTION.get());
    }

    /**
     * Opens the comments of the video on screen, for a gesture made on it, or says there are none.
     *
     * <p>Not by the playing video's id. That follows the player's progress, which names the new
     * video only once it starts playing, so right after a swipe it still named the one before and
     * the press went to that video's button: its comments opened, its "restricted" message showed,
     * or with no button bound to it Hushfeed's toast did (#63). The id now only breaks a tie.
     */
    static void openOnScreenComments() {
        String playing = Reflect.string(CurrentVideoAuthor.getAweme(), "getAid", "aid");
        if (!openVisibleComments(playing)) {
            Utils.showToastShort(L10n.t("Comments aren't available for this video"));
        }
    }

    /** Eligibility callback from the native edge-speedup component before its 300 ms timer. */
    public static boolean allowNativeEdgeSpeedup(float x) {
        if (edgeSeekDelta(x) != 0) return false;
        // Sides only: the middle third is TikTok's, so its own hold may start there. On the
        // sides the Long press choice runs, and the 2x hold must not start under it (#136).
        if (leavesPressToTikTok(sideOf(x))) return true;
        return !takesLongPress(Settings.LONG_PRESS_ACTION.get());
    }

    /** Whether this Long press choice gives the press to an action of Hushfeed's, not TikTok's. */
    public static boolean takesLongPress(String action) {
        return "nothing".equals(action) || "comments".equals(action) || "like".equals(action)
                || "like_toggle".equals(action) || "original_sound".equals(action) || "copy_link".equals(action)
                || "copy_sound_link".equals(action) || "youtube_music".equals(action)
                || "identify_song".equals(action) || "sleep_timer".equals(action) || "save_frame".equals(action)
                || "save_cover".equals(action) || "clear_display".equals(action)
                || "open_search".equals(action)
                || ("not_interested".equals(action) && SettingsStatus.notInterestedEnabled)
                || ("save_video".equals(action) && SettingsStatus.advancedDownloadsEnabled);
    }

    /**
     * How far a long press at this point should move the video, in milliseconds. Zero when
     * the press landed in the middle, when edge seeking is off, or when there is no screen
     * to measure the press against.
     */
    static long edgeSeekDelta(MotionEvent event) {
        return event == null ? 0 : edgeSeekDelta(event.getX());
    }

    private static long edgeSeekDelta(float x) {
        if (!Settings.EDGE_SEEK.get()) return 0;
        int seconds = Settings.EDGE_SEEK_SECONDS.get();
        if (seconds <= 0) return 0;
        return sideDelta(sideOf(x), seconds);
    }

    /**
     * The jump for a gesture in this third, shared by Seek from the edges and Seek back / forward:
     * back on the left, forward on the right, none in the middle or with no window to place it.
     */
    static long sideDelta(int side, int seconds) {
        if (seconds <= 0) return 0;
        // The dialogs offer at most 60. A restored backup is never asked, and a gesture that
        // jumps an hour is indistinguishable from the video ending.
        long jump = Math.min(60, seconds) * 1000L;
        if (side == SIDE_LEFT) return -jump;
        if (side == SIDE_RIGHT) return jump;
        return 0;
    }

    static final int SIDE_LEFT = -1;
    static final int SIDE_MIDDLE = 0;
    static final int SIDE_RIGHT = 1;
    /** No window to place the press against. */
    private static final int SIDE_UNKNOWN = 2;

    /**
     * Which third of the window a press at {@code x} landed in, shared by Seek from the edges,
     * Only on the sides of the video (#136) and Seek back / forward (#555) so all three draw the
     * line in the same place.
     */
    private static int sideOf(float x) {
        // The window's width, not the display's: the press is placed against the window.
        Context context = Utils.getWindowContext();
        if (context == null) return SIDE_UNKNOWN;
        int width = context.getResources().getDisplayMetrics().widthPixels;
        if (width <= 0) return SIDE_UNKNOWN;

        // Whole pixels, so a press exactly on a third lands on one side of the line every
        // time. A screen width times a third does not, and 106.666664 sits below 106.66667.
        int third = width / 3;
        // The listener sits on the cell's touch layer, which fills the window, so the press
        // is placed against the window. getRawX would be the position on the whole display,
        // which in a side by side split view puts every press in the right hand third.
        if (x < third) return SIDE_LEFT;
        if (x >= width - third) return SIDE_RIGHT;
        return SIDE_MIDDLE;
    }

    /** {@link #sideOf(float)} for a press that may have no event to place. */
    private static int sideOf(MotionEvent event) {
        return event == null ? SIDE_UNKNOWN : sideOf(event.getX());
    }

    /**
     * Whether Only on the sides of the video hands a press in this third back to TikTok: the
     * switch is on, the Long press choice is one Hushfeed takes, and the press is in the middle.
     * A press with no known position keeps today's behavior and runs the choice.
     */
    private static boolean leavesPressToTikTok(int side) {
        return side == SIDE_MIDDLE && Settings.LONG_PRESS_SIDES_ONLY.get()
                && takesLongPress(Settings.LONG_PRESS_ACTION.get());
    }

    /**
     * Runs before TikTok's own long press handling. Returning true swallows the gesture,
     * which is what keeps the 2x hold and the quick share sheet from also firing. A double tap
     * Hushfeed took keeps its second touch: the press is swallowed and nothing else runs.
     */
    public static boolean onLongPress(MotionEvent event) {
        boolean taken = (event == null ? isTakenDoubleTap() : isTakenDoubleTap(event.getDownTime()))
                || handleLongPress(edgeSeekDelta(event), sideOf(event));
        logPress("detector", event == null ? Float.NaN : event.getX(), taken);
        return taken;
    }

    /** Ordinary feed cells deliver the saved local DOWN x through their native timer. */
    public static boolean onLongPress(float x) {
        boolean taken = isTakenDoubleTap() || handleLongPress(edgeSeekDelta(x), sideOf(x));
        logPress("timer", x, taken);
        return taken;
    }

    /**
     * One debug line per long press naming the path it came by, so a menu that opens twice for
     * one press (#330) shows in a report whether both paths handed that press to TikTok.
     */
    private static void logPress(String path, float x, boolean taken) {
        Logger.printDebug(() -> "Long press by the " + path + " at x " + x
                + (taken ? ", taken by Metra" : ", left to TikTok"));
    }

    private static boolean handleLongPress(long delta, int side) {
        if (delta != 0) {
            // Named, so a post that never reported progress cannot move the video before it. Right
            // after a swipe the new video may not have, and the press says so instead.
            String videoId = Reflect.string(onScreenAweme(), "getAid", "aid");
            if (!FeedSeek.seekBy(videoId, delta)) Utils.showToastShort(L10n.t("Nothing is playing to seek"));
            // The edge belongs to the seek whether or not it worked, so the 2x hold that would
            // otherwise start under the finger does not fire on top of it.
            return true;
        }
        // Only on the sides: a press in the middle opens TikTok's own menu (#136).
        if (leavesPressToTikTok(side)) return false;
        return runAction(Settings.LONG_PRESS_ACTION.get());
    }

    /**
     * What a gesture set to {@code action} does, for Double tap and Long press alike. True when
     * the gesture was Hushfeed's; false leaves it to TikTok, which is what its own choice asks for
     * and what a value this build doesn't know gets, as a backup from a newer build can carry.
     */
    static boolean runAction(String action) {
        if ("nothing".equals(action)) return true;
        if ("like".equals(action)) {
            if (!heldForTheWait()) likeOnScreenVideo();
            return true;
        }
        if ("like_toggle".equals(action)) {
            if (!heldForTheWait()) toggleOnScreenLike();
            return true;
        }
        if ("copy_link".equals(action)) {
            copyVideoLink(onScreenAweme());
            return true;
        }
        if ("copy_sound_link".equals(action)) {
            // The same treatment the video link above gets. TikTok's own sound share URL is a
            // share URL like any other: it carries the parameters that say who sent it, and the
            // custom share domain belongs on it too. Only the link this builds from the sound's
            // id has never had a query on it.
            String sound = soundLink(onScreenAweme());
            String clean = sound == null ? null : ShareUrlSanitizer.rewriteShareUrl(sound);
            if (copyToClipboard("TikTok sound", clean)) {
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    Utils.showToastShort(L10n.t("Sound link copied"));
                }
            } else {
                Utils.showToastShort(L10n.t("This video has no sound of its own"));
            }
            return true;
        }
        if ("original_sound".equals(action)) {
            OriginalSoundDownloads.start(onScreenAweme(), Utils.getActivity());
            return true;
        }
        if ("youtube_music".equals(action)) {
            Context context = Utils.getActivity();
            YouTubeMusicSearch.open(onScreenAweme(),
                    context != null ? context : Utils.getContext());
            return true;
        }
        if ("identify_song".equals(action)) {
            // Only the fingerprint goes out, and only now, on the gesture (SongRecognition).
            SongLookup.start(onScreenAweme(), Utils.getActivity());
            return true;
        }
        if ("sleep_timer".equals(action)) {
            // Posted, so the picker opens after the press is done with the touch.
            Utils.runOnMainThread(() -> SleepTimer.choose(Utils.getVisibleActivity()));
            return true;
        }
        if ("save_frame".equals(action)) {
            // Read on the press itself, so the frame saved is the one under the finger. The
            // position only names the file, and only when the ticks are this video's.
            Object aweme = onScreenAweme();
            String videoId = Reflect.string(aweme, "getAid", "aid");
            FrameSaver.save(Utils.getVisibleActivity(), aweme, FeedSeek.positionOf(videoId));
            return true;
        }
        if ("save_cover".equals(action)) {
            CoverSaver.save(Utils.getActivity(), onScreenAweme());
            return true;
        }
        if ("save_video".equals(action)) {
            // The save button's save, with the download settings, a drama episode included (#463).
            // Advanced downloads does the saving, so a bundle without it leaves the gesture to TikTok.
            if (!SettingsStatus.advancedDownloadsEnabled) return false;
            Context context = Utils.getActivity();
            OriginalPhotos.startFromButton(onScreenAweme(), context != null ? context : Utils.getContext());
            return true;
        }
        if ("clear_display".equals(action)) {
            // TikTok's own Clear display, turned on and off the way its long press menu does (#136).
            if (!RememberClearDisplayPatch.toggleFromGesture()) {
                Utils.showToastShort(L10n.t("Clear display isn't available for this video"));
            }
            return true;
        }
        if ("not_interested".equals(action)) {
            // The Not interested patch makes the call, so a choice restored into a bundle
            // without it leaves the gesture to TikTok. It goes to the video the gesture was
            // made on, which right after a swipe isn't the one still playing (#452).
            if (!SettingsStatus.notInterestedEnabled) return false;
            Object video = onScreenAweme();
            NotInterested.submit(video);
            Utils.runOnMainThread(() -> AlsoFilter.offer(Utils.getVisibleActivity(), video));
            return true;
        }
        if ("speed_toggle".equals(action)) {
            // This video's speed alone, through the player on screen, so the next one plays as usual (#136).
            float speed = PlaybackSpeedPatch.toggleBoost();
            Utils.showToastShort(Float.isNaN(speed) ? L10n.t("Nothing is playing to speed up")
                    : L10n.f("Playing at %1$sx", PlaybackSpeedPatch.speedLabel(speed)));
            return true;
        }
        if ("open_search".equals(action)) {
            // Posted, like the sleep timer, so the page opens after the gesture is done with the touch.
            Utils.runOnMainThread(() -> openSearchPage(Utils.getVisibleActivity()));
            return true;
        }
        if (!"comments".equals(action)) return false;
        openOnScreenComments();
        return true;
    }

    /**
     * TikTok's own link for its home screen Search shortcut, which opens the empty search page
     * with the keyboard up. It goes through TikTok's router like any of its links, so it still
     * works with Hide feed search button on, where there is no button left to press (#251).
     */
    static final String SEARCH_PAGE_URI = "snssdk1233://search?enter_from=home_screen_icon&enter_method=enter"
            + "&enter_blank_page=1&enter_from_sub=app_outside&set_hint_by_sug_word=1";

    /** Also the Home tab's tap under Search instead of Home (#338). */
    public static boolean openSearchPage(Context context) {
        if (context == null) context = Utils.getContext();
        if (context == null) return false;
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(SEARCH_PAGE_URI))
                .setPackage(context.getPackageName());
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
            return true;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open the search page", failure);
            Utils.showToastShort(L10n.t("Search didn't open. Restart TikTok and try again."));
            return false;
        }
    }

    /** The page for the post's sound, or null when the post carries only its own audio. */
    static String soundLink(Object aweme) {
        Object music = aweme == null ? null : Reflect.property(aweme, "getMusic", "music");
        if (music == null) return null;
        Object shareInfo = Reflect.property(music, "getShareInfo", "shareInfo");
        String shared = shareInfo == null
                ? null : Reflect.string(shareInfo, "getShareUrl", "shareUrl");
        if (shared == null) shared = Reflect.string(music, "getShareUrl", "shareUrl");
        if (shared != null && shared.startsWith("https://")) return shared;

        String id = SoundIdentity.idOf(music);
        if (id == null || id.isEmpty()) return null;
        // The slug in front of the id is decoration; the id is what the page is looked up by.
        return "https://www.tiktok.com/music/x-" + id;
    }

    /**
     * Copies {@code aweme}'s link and says so, for a gesture and for a press on Share alike.
     * Android 13 and newer show their own note for every copy, so the toast is for older ones.
     */
    public static void copyVideoLink(Object aweme) {
        String link = ExternalDownloader.shareUrl(aweme);
        // The same treatment a shared link gets: TikTok's own link carries the parameters
        // that say who sent it, and the clipboard is somewhere else that goes.
        String clean = link == null ? null : ShareUrlSanitizer.rewriteShareUrl(link);
        if (copyToClipboard("TikTok link", clean)) {
            if (android.os.Build.VERSION.SDK_INT < 33) {
                Utils.showToastShort(L10n.t("Link copied"));
            }
        } else {
            Utils.showToastShort(L10n.t("This video has no link to copy"));
        }
    }

    /**
     * Puts a link on the clipboard through the shared helper, which marks the clip sensitive on
     * the Android versions that understand the flag. These two were the only clips in the bundle
     * building their own {@code ClipData}, so they were the only ones a clipboard viewer could
     * read back without the warning.
     */
    static boolean copyToClipboard(String label, String text) {
        if (text == null || text.isEmpty()) return false;
        Context context = Utils.getContext();
        if (context == null) return false;
        // Asked once and used once. Checking one call and letting the helper make its own
        // would be a guard over a different answer than the one that gets dereferenced.
        if (context.getSystemService(Context.CLIPBOARD_SERVICE) == null) return false;
        try {
            Utils.setClipboard(context, label, text);
        } catch (RuntimeException unavailable) {
            Logger.printException(() -> "Could not put " + label + " on the clipboard", unavailable);
            return false;
        }
        return true;
    }

    public static boolean openComments(String videoId) {
        return openComments(videoId, false);
    }

    /**
     * The button bound to this video. With {@code outsidePagerOnly}, a button in TikTok's feed
     * pager doesn't count: the screen already said its cell is out of sight.
     */
    private static boolean openComments(String videoId, boolean outsidePagerOnly) {
        Map.Entry<Object, CommentControl> bound = boundButton(videoId, outsidePagerOnly);
        return bound != null && press(bound.getKey(), bound.getValue().view.get());
    }

    /** The button bound to this video, a shown one before a hidden one, or null. */
    private static Map.Entry<Object, CommentControl> boundButton(String videoId, boolean outsidePagerOnly) {
        if (videoId == null || videoId.isEmpty()) return null;
        Map.Entry<Object, CommentControl> hidden = null;
        for (Map.Entry<Object, CommentControl> entry : COMMENTS.entrySet()) {
            CommentControl control = entry.getValue();
            View view = control.view.get();
            if (!videoId.equals(control.videoId) || view == null || !view.isAttachedToWindow()) continue;
            if (outsidePagerOnly && cellOf(view) != view) continue;
            if (view.isShown() && view.getGlobalVisibleRect(new Rect())) return entry;
            // Clear display can hide the action rail while its native click handler remains usable.
            hidden = entry;
        }
        return hidden;
    }

    /** The feed's pager, in the main feed and in a video opened from a profile or a search. */
    static final String FEED_PAGER = "com.ss.android.ugc.aweme.common.widget.VerticalViewPager";

    /**
     * Presses the comment button of the video on screen: the one in the window in front whose
     * cell shows most, the playing id breaking a tie. With nothing on screen to judge by, the
     * button bound to the playing id, as before, but only off TikTok's pager. On it, a LIVE or
     * an ad on screen has no comment button, and the playing id there still names the video
     * before, a page away.
     */
    static boolean openVisibleComments(String playingId) {
        OnScreen screen = onScreen(playingId);
        // A feed in front whose cell has no button is a LIVE or an ad: no comments, and nothing
        // elsewhere stands in for them.
        if (screen.control == null) return !screen.feedInFront && openComments(playingId, true);
        String pressed = screen.control.videoId;
        if (playingId == null || !playingId.equals(pressed)) {
            Logger.printDebug(() -> "Comments for the video on screen (" + pressed
                    + "), the player still names " + playingId);
        }
        return press(screen.owner, screen.view);
    }

    /**
     * Likes the video on screen through its heart, or says it can't. The video is the one a
     * gesture set to comments would open (#63), so a like right after a swipe doesn't land on the
     * video before.
     */
    static void likeOnScreenVideo() {
        String playing = Reflect.string(CurrentVideoAuthor.getAweme(), "getAid", "aid");
        if (!likeVisibleVideo(playing)) {
            Utils.showToastShort(L10n.t("Likes aren't available for this video"));
        }
    }

    /**
     * Presses the heart in the cell of the comment button {@link #openVisibleComments} would
     * press. A feed in front whose cell has no button is a LIVE or an ad, which nothing here
     * likes; with no feed in front, the button bound to the playing id stands in, as it does for
     * the comments.
     */
    static boolean likeVisibleVideo(String playingId) {
        Object heart = heartOnScreen(playingId);
        return heart != null && pressLike(heart);
    }

    private static Object heartOnScreen(String playingId) {
        OnScreen screen = onScreen(playingId);
        View button = screen.view;
        if (button == null && !screen.feedInFront) {
            Map.Entry<Object, CommentControl> bound = boundButton(playingId, true);
            if (bound != null) button = bound.getValue().view.get();
        }
        return button == null ? null : heartBeside(button);
    }

    /**
     * Like or unlike, a Double tap choice only (#248). The same video and heart as
     * {@link #likeOnScreenVideo}, pressed through the heart's click instead, so a liked video
     * loses its like. TikTok's own double tap stays like-only, and so does the Like choice.
     */
    static void toggleOnScreenLike() {
        String playing = Reflect.string(CurrentVideoAuthor.getAweme(), "getAid", "aid");
        if (!toggleVisibleLike(playing)) {
            Utils.showToastShort(L10n.t("Likes aren't available for this video"));
        }
    }

    static boolean toggleVisibleLike(String playingId) {
        Object heart = heartOnScreen(playingId);
        if (heart == null) return false;
        Method click = heartClick(heart);
        if (click == null) return false;
        try {
            click.invoke(heart, (Object) null);
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            Logger.printException(() -> "Could not press the heart from the feed gesture", exception);
            return false;
        }
    }

    /**
     * The heart nearest the comment button: the first registered heart under one of the button's
     * parents, going up. The climb ends at the button's cell, in TikTok's pager or in any other
     * pager or list, so a cell whose heart is missing never borrows the next video's. A heart
     * only has to be attached, since Clear display hides the rail and its assem still likes.
     */
    static Object heartBeside(View button) {
        for (ViewParent parent = button.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (holdsCells(parent)) break;
            for (Map.Entry<Object, WeakReference<View>> entry : HEARTS.entrySet()) {
                View heart = entry.getValue().get();
                if (heart != null && heart.isAttachedToWindow() && isInside(heart, (View) parent)) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /**
     * Whether this parent lays out cells of its own: TikTok's feed pager, or a ViewPager,
     * RecyclerView or AdapterView, TikTok's subclasses included. On 47.1.4 the rail between a
     * comment button and its heart is a LinearLayout, which isn't one.
     */
    static boolean holdsCells(ViewParent parent) {
        if (parent instanceof android.widget.AdapterView) return true;
        for (Class<?> type = parent.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            String name = type.getSimpleName();
            if (FEED_PAGER.equals(type.getName()) || "ViewPager".equals(name) || "ViewPager2".equals(name)
                    || "RecyclerView".equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInside(View view, View group) {
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent == group) return true;
        }
        return false;
    }

    /**
     * Presses the heart the way TikTok's own long press like does (LongPressDiggAssem). The heart's
     * click is a toggle that takes a like back off a liked video. This one likes only a video that
     * isn't liked yet, through the same handler the click runs, so the count, the animation and
     * Confirm likes all work as they do for a tap on the heart.
     */
    private static boolean pressLike(Object owner) {
        Method like = likePress(owner);
        if (like == null) return false;
        try {
            like.invoke(owner);
            Logger.printDebug(() -> "Liked through " + like.getName());
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            Logger.printException(() -> "Could not like the video from the feed gesture", exception);
            return false;
        }
    }

    /**
     * The post a long press was made on, for the actions that need more than its comments.
     *
     * <p>Not the playing post. Until a new video starts playing, that's still the one before,
     * so a link copied right after a swipe was that video's (#63). With a feed in front, it's
     * the post bound to its cell on screen, and none for a cell without a button (a LIVE or an
     * ad). Anywhere else, or with no button registered in front at all, which a build that
     * moved the button would look like, it's the playing post as before.
     */
    public static Object onScreenAweme() {
        Object playing = CurrentVideoAuthor.getAweme();
        String playingId = Reflect.string(playing, "getAid", "aid");
        OnScreen screen = onScreen(playingId);
        if (!screen.feedInFront) return playing;
        if (screen.control == null) return screen.registeredInFront ? null : playing;
        Object aweme = screen.control.aweme.get();
        if (aweme != null) return aweme;
        return playingId != null && playingId.equals(screen.control.videoId) ? playing : null;
    }

    /** What the screen says about the video a gesture was made on. */
    private static final class OnScreen {
        /** The comment button of the cell showing most, its assem and its binding; or nulls. */
        Object owner;
        View view;
        CommentControl control;
        /** The window in front shows a cell of TikTok's feed pager, with a button or without. */
        boolean feedInFront;
        /** Some registered button, on screen or not, lives in the window in front. */
        boolean registeredInFront;
    }

    /**
     * The window in front first, then how much of the cell shows, then the playing id. With a
     * feed in front, only its own cells count: a feed left showing behind it, the main feed
     * under a video opened from a profile, is out of sight even when its window isn't.
     */
    private static OnScreen onScreen(String playingId) {
        OnScreen screen = new OnScreen();
        Activity front = Utils.getVisibleActivity();
        Window window = front == null ? null : front.getWindow();
        View frontRoot = window == null ? null : window.peekDecorView();
        Rect visible = new Rect();
        screen.feedInFront = showsFeedCell(frontRoot, visible);
        boolean bestInFront = false;
        boolean bestPlaying = false;
        float bestShare = 0;
        for (Map.Entry<Object, CommentControl> entry : COMMENTS.entrySet()) {
            View view = entry.getValue().view.get();
            if (view == null || !view.isAttachedToWindow()) continue;
            boolean inFront = frontRoot != null && view.getRootView() == frontRoot;
            screen.registeredInFront |= inFront;
            if (screen.feedInFront && !inFront) continue;
            float share = onScreenShare(cellOf(view), visible);
            if (share <= 0) continue;
            String id = entry.getValue().videoId;
            boolean playing = playingId != null && playingId.equals(id);
            if (screen.view != null
                    && !beats(inFront, share, playing, bestInFront, bestShare, bestPlaying)) continue;
            screen.owner = entry.getKey();
            screen.view = view;
            screen.control = entry.getValue();
            bestInFront = inFront;
            bestShare = share;
            bestPlaying = playing;
        }
        return screen;
    }

    /** Whether a cell of TikTok's feed pager shows anywhere under {@code view}. */
    private static boolean showsFeedCell(View view, Rect visible) {
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        boolean pager = FEED_PAGER.equals(group.getClass().getName());
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (pager ? onScreenShare(child, visible) > 0 : showsFeedCell(child, visible)) return true;
        }
        return false;
    }

    /** The window in front first, then how much of the cell shows, then the playing id. */
    private static boolean beats(boolean inFront, float share, boolean playing,
                                 boolean bestInFront, float bestShare, boolean bestPlaying) {
        if (inFront != bestInFront) return inFront;
        if (share != bestShare) return share > bestShare;
        return playing && !bestPlaying;
    }

    /**
     * The video cell a comment button sits in: the pager's child above it. The button itself on
     * a surface without that pager, which then has to be shown to count.
     */
    public static View cellOf(View view) {
        View child = view;
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (FEED_PAGER.equals(parent.getClass().getName())) return child;
            child = (View) parent;
        }
        return view;
    }

    /**
     * How much of the cell is on screen, from 0 to 1. Nothing inside the cell is asked: Clear
     * display hides the rail of the video being watched, and on some builds lays the cell out
     * with it already hidden. Everything above the cell has to be shown, which leaves out a feed
     * behind another tab, or behind a detail page, whose cells keep their last layout.
     */
    public static float onScreenShare(View cell, Rect visible) {
        float area = (float) cell.getWidth() * cell.getHeight();
        ViewParent parent = cell.getParent();
        if (area <= 0 || cell.getVisibility() != View.VISIBLE || !(parent instanceof View)
                || !((View) parent).isShown() || !cell.getGlobalVisibleRect(visible)) {
            return 0;
        }
        return visible.width() * (float) visible.height() / area;
    }

    /** The Hook status family the comment press reports under. */
    static final String FAMILY = "double tap";
    /** The ability the comment assem implements; its one no-argument method is the icon press. */
    static final String COMMENT_ABILITY = "com.ss.android.ugc.aweme.feed.assem.ability.IVideoCommentAbility";

    /**
     * Presses the comment button the way TikTok's own keyboard shortcut does.
     *
     * <p>The registered view's click listener does nothing. TikTok wires the real handler as a
     * touch listener and leaves a placeholder click listener beside it, so {@code performClick()}
     * fires the placeholder, reports true, and no sheet opens; that is what a double tap set to
     * comments did on the S22 with 46.2.3 on 2026-09-14. The assem the view belongs to implements
     * {@code IVideoCommentAbility}, whose only no-argument method is the comment-icon press with
     * all of TikTok's own gating in front of it (comments turned off, a private account, FTC).
     * It is that shape on 46.2.3, 46.7.3 and 46.8.3 under three different names, so it is found
     * by shape. A build without the ability falls back to the click, and Hook status says so.
     */
    private static boolean press(Object owner, View view) {
        Method icon = commentPress(owner);
        if (icon == null) return click(view);
        try {
            icon.invoke(owner);
            Logger.printDebug(() -> "Pressed the comment button through " + icon.getName());
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            Logger.printException(() -> "Could not press the comment button from the feed gesture", exception);
            return false;
        }
    }

    /**
     * The ability's one no-argument method, or null when the owner has no such ability or the
     * ability has grown a second method of that shape and the press can no longer be told apart.
     */
    static Method commentPress(Object owner) {
        return abilityPress(owner, COMMENT_ABILITY, FAMILY);
    }

    /** The Hook status family the like press reports under. */
    static final String LIKE_FAMILY = "long press like";
    /**
     * The ability the heart's assem implements. Its one no-argument method is TikTok's long press
     * like, which likes a video that isn't liked and leaves a liked one be. On 47.1.4 it's MG0,
     * beside the heart's click (Dw0, the one that takes a String), and the shape picks it the way
     * it picks the comment press.
     */
    static final String LIKE_ABILITY = "com.ss.android.ugc.feed.platform.cell.ability.VideoDiggAssemAbility";

    /** The heart's ability's one no-argument method, found as the comment press is. */
    static Method likePress(Object owner) {
        return abilityPress(owner, LIKE_ABILITY, LIKE_FAMILY);
    }

    /** The Hook status family the heart's click reports under. */
    static final String HEART_CLICK_FAMILY = "heart click";

    /**
     * The heart's click on the same ability: its one method that takes a String and returns
     * nothing (Rt0 on 47.5.3). TikTok's own tap on the heart runs it, and a null String is the
     * tap's "click_like", so it likes a video that isn't liked and takes the like off one that is,
     * through the handler Confirm likes guards.
     */
    static Method heartClick(Object owner) {
        return abilityPress(owner, LIKE_ABILITY, HEART_CLICK_FAMILY, String.class);
    }

    private static Method abilityPress(Object owner, String abilityName, String family, Class<?>... parameters) {
        if (owner == null) return null;
        for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
            for (Class<?> ability : type.getInterfaces()) {
                if (!abilityName.equals(ability.getName())) continue;
                Method found = null;
                for (Method candidate : ability.getDeclaredMethods()) {
                    if (!Arrays.equals(candidate.getParameterTypes(), parameters)
                            || candidate.getReturnType() != void.class) {
                        continue;
                    }
                    if (found != null) {
                        HookStatus.missingMember(family, "one no-argument method on",
                                ability.getName(), "press");
                        return null;
                    }
                    found = candidate;
                }
                if (found == null) break;
                found.setAccessible(true);
                HookStatus.bound(family, ability.getName() + "#" + found.getName());
                return found;
            }
        }
        HookStatus.missingMember(family, "ability", owner.getClass().getName(),
                abilityName.substring(abilityName.lastIndexOf('.') + 1));
        return null;
    }

    private static boolean click(View view) {
        try {
            return view.performClick();
        } catch (RuntimeException exception) {
            Logger.printException(() -> "Could not open comments from the feed gesture", exception);
            return false;
        }
    }

    /**
     * Whether TikTok's main pager is on its feed page, the one a left swipe leaves for the creator's
     * profile. The profile is the pager's last page and the feed the one before it: on 47.0.3 the
     * home pager's adapter holds three pages, a side panel at 0, the feed at 1 and the profile at 2
     * (the probe's pagerstate on the S22, 2026-09-23), and a video opened from a profile, search or
     * a link sits in a pager of two, the video and the profile. Unreadable reads as not the feed.
     */
    static boolean onFeedPage(Object pager) {
        int page = currentPage(pager);
        int count = pageCount(pager);
        if (page < 0 || count < 2) return false;
        if (!swipeBound) {
            swipeBound = true;
            HookStatus.bound(SWIPE_FAMILY, "main pager");
        }
        return page == count - 2;
    }

    /*
     * Swipe left. TikTok's feed-to-profile pager (on 47.0.3 the base class X.05lU: the home
     * pager's own class extends it, and a video opened from a profile, search or a link sits in a
     * bare one inflated from XML) asks one private check whether it may page, from its dispatch,
     * its intercept and its own touch handling, each only while its paging valve is set. The
     * patch reads the gesture at the start of the dispatch, before anything asks, and hears
     * TikTok's own answer at the check's return.
     */

    /** The Hook status family the left swipe reports under. */
    static final String SWIPE_FAMILY = "swipe left";

    private static boolean swipeBound;
    private static float swipeDownX;
    private static float swipeDownY;
    /** Where the gesture is now, for the direction {@link #allowProfileSwipe} holds. */
    private static float swipeLastX;
    /** Whether TikTok itself would page during this gesture: its own check answered yes. */
    private static boolean swipePagingOn;
    /** Whether this gesture was held: TikTok said yes and the setting said no. */
    private static boolean swipeHeld;
    private static boolean swipeTracking;
    private static boolean swipeFired;
    /** What this gesture opens once it counts, picked at its touch down. */
    private static Runnable swipeOpener;
    /**
     * The view this gesture started on that drags sideways itself, picked at its touch down: the
     * stories tray on Following, or a photo carousel short of its last photo. The drag stays that
     * view's to its end, even once the view runs out of room, so it opens nothing (#445).
     */
    private static WeakReference<View> swipeChild;

    /** Each event, at the start of the pager's dispatch: before anything in it asks whether it may page. */
    public static void onMainPagerDispatch(Object pager, MotionEvent event) {
        if (event == null) return;
        swipeLastX = event.getX();
        if (event.getActionMasked() != MotionEvent.ACTION_DOWN) return;
        swipeDownX = event.getX();
        swipeDownY = event.getY();
        swipePagingOn = false;
        swipeHeld = false;
        swipeOpener = swipeOpener(Settings.SWIPE_LEFT_ACTION.get());
        swipeTracking = swipeOpener != null && onFeedPage(pager);
        swipeFired = false;
        swipeChild = null;
        if (swipeTracking && pager instanceof ViewGroup) {
            View taker = dragTakerUnder((View) pager, (int) swipeDownX, (int) swipeDownY,
                    towardProfile(pager, -1) > 0 ? -1 : 1, false, false);
            if (taker != null && !FEED_PAGER.equals(taker.getClass().getName())) swipeChild = new WeakReference<>(taker);
        }
        if (swipeTracking && swipeOpener == swipeCollectionOpener) noteFavoritesPlace();
    }

    /**
     * The view under a touch down that takes a sideways drag toward the profile itself, walked the
     * way {@link #scrollsUnder} walks: anything that can still scroll against {@code dx}, and
     * outside the feed pager a list laid out sideways wherever it has scrolled to (the stories
     * tray on Following, which hands the drag on once it reaches its end). A view holding the feed
     * pager, Home's top tabs, isn't asked, and inside the feed only what can still scroll counts,
     * so a photo carousel on its last photo leaves the swipe to the pager. Null when nothing takes
     * it, or the feed pager itself when the feed is under the finger and nothing in it does.
     */
    static View dragTakerUnder(View view, int x, int y, int dx, boolean self, boolean inFeed) {
        boolean feed = FEED_PAGER.equals(view.getClass().getName());
        View found = feed ? view : null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int inX = x + view.getScrollX();
            int inY = y + view.getScrollY();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || inX < child.getLeft() || inX >= child.getRight()
                        || inY < child.getTop() || inY >= child.getBottom()) {
                    continue;
                }
                View under = dragTakerUnder(child, inX - child.getLeft(), inY - child.getTop(), dx, true, inFeed || feed);
                if (under == null) continue;
                if (!FEED_PAGER.equals(under.getClass().getName())) return under;
                found = under;
            }
        }
        if (self && found == null && (view.canScrollHorizontally(-dx)
                || !inFeed && (view.canScrollHorizontally(dx) || sidewaysList(view)))) {
            return view;
        }
        return found;
    }

    /** A RecyclerView whose layout manager lays it out sideways, scrolled or not. */
    static boolean sidewaysList(View view) {
        return ScrollLoader.isList(view) && Boolean.TRUE.equals(
                Reflect.invoke(Reflect.invoke(view, "getLayoutManager"), "canScrollHorizontally"));
    }

    /**
     * TikTok's answer to whether something under the finger scrolls the swipe's way (static
     * LJJJJ on the pager's base on 48.1.3), which the intercept asks before it takes a held swipe,
     * and the answer it gets. On Following, Home's top tabs can still slide toward For You, so
     * TikTok's yes handed the swipe to the tabs and a swipe set to comments or a collection
     * switched to For You instead (#445). The tabs only hold the feed: a view holding the feed
     * pager under the finger doesn't count here, while a photo carousel in the video, or anything
     * beside the feed, still does. With no feed under the finger TikTok's answer stands. A drag
     * that started on a view that drags sideways itself gets that view's own answer, so the stories
     * tray keeps it while it scrolls and, at its end, neither the tabs nor anything else takes it.
     */
    public static boolean mainPagerChildScrolls(Object pager, int original, int dx, MotionEvent event) {
        boolean scrolls = original != 0;
        if (!scrolls || !swipeHeld || !swipeTracking || swipeFired || swipeOpener == null
                || !(pager instanceof ViewGroup) || event == null || towardProfile(pager, dx) <= 0) {
            return scrolls;
        }
        View child = swipeChild == null ? null : swipeChild.get();
        if (child != null) return child.canScrollHorizontally(-dx);
        int found = scrollsUnder((View) pager, (int) event.getX(), (int) event.getY(), dx, false);
        return (found & HOLDS_FEED) == 0 ? scrolls : (found & SCROLLS) != 0;
    }

    private static final int SCROLLS = 1;
    private static final int HOLDS_FEED = 2;

    /**
     * The views under a point, walked the way TikTok's check walks them: the last drawn child
     * first, visible ones only, each asked after what it holds. SCROLLS once one can scroll
     * against {@code dx}, HOLDS_FEED when the feed pager is among them. A view holding the feed
     * pager isn't asked itself.
     */
    static int scrollsUnder(View view, int x, int y, int dx, boolean self) {
        int found = FEED_PAGER.equals(view.getClass().getName()) ? HOLDS_FEED : 0;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int inX = x + view.getScrollX();
            int inY = y + view.getScrollY();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || inX < child.getLeft() || inX >= child.getRight()
                        || inY < child.getTop() || inY >= child.getBottom()) {
                    continue;
                }
                found |= scrollsUnder(child, inX - child.getLeft(), inY - child.getTop(), dx, true);
                if ((found & SCROLLS) != 0) return found;
            }
        }
        if (self && found == 0 && view.canScrollHorizontally(-dx)) found |= SCROLLS;
        return found;
    }

    /** What a left swipe set to this choice opens, or null for one that opens nothing. */
    static Runnable swipeOpener(String action) {
        if ("comments".equals(action)) return swipeCommentsOpener;
        if ("collection".equals(action)) return swipeCollectionOpener;
        return null;
    }

    /**
     * TikTok's own answer to whether the pager may page, as its check returns it, and the answer
     * the pager gets. TikTok's no stays no: it turns paging off itself on surfaces that aren't
     * the feed (the Inbox, your own profile), and nothing here pages or opens anything there.
     */
    public static boolean pagingEnabled(Object pager, boolean original) {
        if (!original) return false;
        swipePagingOn = true;
        if (allowProfileSwipe(pager)) return true;
        swipeHeld = true;
        return false;
    }

    /**
     * Whether a pager TikTok lets page may page for this gesture. Only a gesture heading for the
     * profile is held, and only on the feed page: at the touch down TikTok still records where the
     * gesture starts, a swipe the other way still opens TikTok's side panel, from the profile the
     * swipe back stays TikTok's, and a pager whose pages can't be read pages as usual.
     */
    static boolean allowProfileSwipe(Object pager) {
        if ("default".equals(Settings.SWIPE_LEFT_ACTION.get())) return true;
        if (towardProfile(pager, swipeLastX - swipeDownX) <= 0) return true;
        return !onFeedPage(pager);
    }

    /**
     * How far a horizontal movement goes toward the profile page: to the left in a left-to-right
     * layout, to the right in a right-to-left one, where TikTok's pager runs the other way. Decided
     * the way TikTok decides it (X.09jC.LIZJ): the layout direction of the configuration.
     */
    static float towardProfile(Object pager, float dx) {
        boolean rtl = pager instanceof View
                ? ((View) pager).getContext().getResources().getConfiguration().getLayoutDirection()
                        == View.LAYOUT_DIRECTION_RTL
                : TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL;
        return rtl ? dx : -dx;
    }

    /**
     * Each event the pager's intercept or its own touch handling sees: from the intercept until it
     * takes the gesture, from onTouchEvent after. A child that takes the gesture for itself, a
     * photo carousel for one, keeps the rest from both, so only a swipe nothing else wanted gets
     * this far. With Swipe left set to comments or to a collection, a clearly sideways move toward
     * the profile from the feed page opens the video's comments or TikTok's collections popup, once
     * a swipe, where TikTok itself would page. A drag that started on a view that drags sideways
     * itself (the stories tray on Following) opens nothing, even past that view's end (#445).
     */
    public static void onMainPagerTouch(Object pager, MotionEvent event) {
        if (event == null || event.getActionMasked() != MotionEvent.ACTION_MOVE) return;
        if (!swipeTracking || swipeFired || !swipePagingOn || swipeOpener == null || swipeChild != null) return;
        float dx = event.getX() - swipeDownX;
        float dy = event.getY() - swipeDownY;
        if (towardProfile(pager, dx) < swipeDistance() || Math.abs(dx) < 2 * Math.abs(dy)) return;
        swipeFired = true;
        swipeOpener.run();
    }

    /**
     * The pager's own touch handling. TikTok hands it the up of every gesture whatever the check
     * says, and the pager picks its page there from the drag it saw and the fling: a gesture that
     * dragged a little before it was held, or touched down while the pager was settling back from
     * the profile, could land on the profile. A held gesture ends in a cancel instead, which
     * settles the pager on the page it is on.
     */
    public static void onMainPagerOwnTouch(Object pager, MotionEvent event) {
        onMainPagerTouch(pager, event);
        if (event != null && swipeHeld && event.getActionMasked() == MotionEvent.ACTION_UP) {
            event.setAction(MotionEvent.ACTION_CANCEL);
        }
    }

    /** How far left counts as a swipe: an eighth of the screen's width. */
    static float swipeDistance() {
        Context context = Utils.getWindowContext();
        int width = context == null ? 0 : context.getResources().getDisplayMetrics().widthPixels;
        return (width > 0 ? width : 1080) / 8f;
    }

    /** What a left swipe set to comments does; a test stands in its own. */
    static Runnable swipeCommentsOpener = GestureActions::openOnScreenComments;

    /** What a left swipe set to a collection does; a test stands in its own. */
    static Runnable swipeCollectionOpener = GestureActions::openOnScreenCollections;

    /** The Hook status family the collections popup reports under. */
    static final String COLLECTION_FAMILY = "swipe left collections";
    static final String SERVICE_MANAGER = "com.ss.android.ugc.aweme.framework.services.ServiceManager";
    static final String FAVORITE_SERVICE = "com.ss.android.ugc.aweme.favorites.service.IFavoriteService";
    static final String ACCOUNT_SERVICE = "com.ss.android.ugc.aweme.IAccountUserService";
    /** The view TikTok's own long press on Favorites places its popup beside (i_0 on 47.9.3). */
    static final String[] FAVORITE_POPUP_ANCHOR_IDS = {"48.1.3:iea"};
    /** The Favorites button itself, for a cell where that view isn't laid out. */
    static final String[] FAVORITE_BUTTON_IDS = {"48.1.3:ife"};
    static final ResourceIdCache ANCHOR_IDS = new ResourceIdCache();
    /** What TikTok's feed calls itself when it opens the popup with no cell to ask. */
    static final String FEED_ENTER_FROM = "homepage_hot";

    /**
     * Opens TikTok's save to a collection popup for the video on screen, the one a long press on
     * its Favorites button opens, or says it can't (#445).
     */
    static void openOnScreenCollections() {
        if (!openVisibleCollections()) {
            Utils.showToastShort(L10n.t("Collections aren't available for this video"));
        }
    }

    /**
     * TikTok's long press on Favorites (VideoFavoriteAssem on 47.9.3) hands the button's place on
     * screen to the cell's dialog controller, which asks IFavoriteService for its quick favorite
     * popup: the one method there taking a context, the post, where it was opened from and that
     * place as left, top, right and bottom. The popup lists the account's collections beside that
     * place and saves the post to the one picked. The post is the one a swipe set to comments
     * opens, so a LIVE or an ad on screen gets nothing, and a signed out account gets nothing, as
     * TikTok's own long press does.
     */
    static boolean openVisibleCollections() {
        Object aweme = onScreenAweme();
        Activity activity = Utils.getVisibleActivity();
        if (aweme == null || activity == null) return false;
        Class<?> manager = Reflect.requiredClass(SERVICE_MANAGER, COLLECTION_FAMILY);
        Class<?> favorites = Reflect.requiredClass(FAVORITE_SERVICE, COLLECTION_FAMILY);
        Class<?> accounts = Reflect.requiredClass(ACCOUNT_SERVICE, COLLECTION_FAMILY);
        Method open = quickFavorite(favorites, aweme.getClass());
        if (manager == null || open == null || accounts == null) return false;
        Object account = service(manager, accounts);
        Method isLogin = Reflect.requiredMethod(accounts, "isLogin", COLLECTION_FAMILY);
        if (!Boolean.TRUE.equals(Reflect.invokeRequired(isLogin, account, COLLECTION_FAMILY))) return false;
        Object service = service(manager, favorites);
        if (service == null) return false;
        OnScreen screen = onScreen(Reflect.string(CurrentVideoAuthor.getAweme(), "getAid", "aid"));
        String from = screen.control == null ? null : screen.control.eventType;
        if (from == null || from.isEmpty()) from = FEED_ENTER_FROM;
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        int[] place = anchorOf(screen.view, metrics.widthPixels, metrics.heightPixels);
        try {
            open.invoke(service, activity, aweme, from, place);
            return true;
        } catch (ReflectiveOperationException | RuntimeException exception) {
            Logger.printException(() -> "Could not open the collections popup from the swipe", exception);
            return false;
        }
    }

    /** TikTok's service of this type, or null. */
    private static Object service(Class<?> manager, Class<?> type) {
        Method get = Reflect.requiredMethod(manager, "get", COLLECTION_FAMILY);
        Object services = Reflect.invokeRequired(get, null, COLLECTION_FAMILY);
        if (services == null) return null;
        Method getService = Reflect.requiredMethod(manager, "getService", COLLECTION_FAMILY, Class.class);
        return Reflect.invokeRequired(getService, services, COLLECTION_FAMILY, type);
    }

    /**
     * The quick favorite popup on IFavoriteService: its one method taking a context, a post, a
     * String and an int array and returning nothing (LJIILJJIL on 47.9.3), found by that shape.
     * Null, and Hook status says why, without one or with more than one.
     */
    static Method quickFavorite(Class<?> service, Class<?> post) {
        if (service == null) return null;
        Method found = null;
        for (Method candidate : service.getMethods()) {
            Class<?>[] types = candidate.getParameterTypes();
            if (types.length != 4 || candidate.getReturnType() != void.class
                    || types[0] != Context.class || !types[1].isAssignableFrom(post)
                    || types[1] == Object.class || types[2] != String.class || types[3] != int[].class) {
                continue;
            }
            if (found != null) {
                HookStatus.missingMember(COLLECTION_FAMILY, "one quick favorite method on", service.getName(), "popup");
                return null;
            }
            found = candidate;
        }
        if (found == null) {
            HookStatus.missingMember(COLLECTION_FAMILY, "method", service.getName(), "quick favorite popup");
            return null;
        }
        found.setAccessible(true);
        HookStatus.bound(COLLECTION_FAMILY, service.getName() + "#" + found.getName());
        return found;
    }

    /** Where Favorites sat in its cell the last time it showed, and the screen size then (#445). */
    private static int[] shownInCell;
    private static int shownOnWidth;
    private static int shownOnHeight;

    /**
     * Where the popup goes, as TikTok's own long press measures it: left, top, right and bottom of
     * the Favorites button in the comment button's cell, by its place in the window. The comment
     * button, right above it on the rail, stands in for a build that moved it.
     *
     * <p>Clear display fades the rail out and then hides it, so its place goes stale: the popup
     * sat lower than a swipe without Clear display put it (#445), and a cell laid out with the
     * rail already hidden had no place at all. With the rail hidden, the popup goes where
     * Favorites last showed in its cell on a screen this size, and failing that, the old
     * measurement, then the right edge halfway down the screen.
     */
    static int[] anchorOf(View button, int width, int height) {
        View cell = button == null ? null : cellOf(button);
        View favorites = cell == null ? null : laidOut(cell, FAVORITE_POPUP_ANCHOR_IDS);
        if (favorites == null && cell != null) favorites = laidOut(cell, FAVORITE_BUTTON_IDS);
        if (favorites != null && showing(favorites, cell)) {
            int[] place = placeOf(favorites);
            int[] at = placeOf(cell);
            shownInCell = new int[]{place[0] - at[0], place[1] - at[1], place[2] - at[0], place[3] - at[1]};
            shownOnWidth = width;
            shownOnHeight = height;
            return place;
        }
        boolean buttonLaidOut = button != null && button.getWidth() > 0 && button.getHeight() > 0;
        if (favorites == null && buttonLaidOut && showing(button, cell)) return placeOf(button);
        int[] last = shownInCell;
        if (cell != null && last != null && shownOnWidth == width && shownOnHeight == height) {
            int[] at = placeOf(cell);
            return new int[]{at[0] + last[0], at[1] + last[1], at[0] + last[2], at[1] + last[3]};
        }
        if (favorites != null) return placeOf(favorites);
        if (buttonLaidOut) return placeOf(button);
        int side = Math.max(1, width / 8);
        return new int[]{width - side, height / 2 - side / 2, width, height / 2 + side / 2};
    }

    /**
     * At the touch down of a swipe set to a collection: where Favorites shows now, if it does, so
     * the first swipe made in Clear display already knows where it goes.
     */
    static void noteFavoritesPlace() {
        Activity activity = Utils.getVisibleActivity();
        if (activity == null) return;
        OnScreen screen = onScreen(Reflect.string(CurrentVideoAuthor.getAweme(), "getAid", "aid"));
        if (screen.view == null) return;
        android.util.DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
        anchorOf(screen.view, metrics.widthPixels, metrics.heightPixels);
    }

    /** Forgets where Favorites last showed; a test starts from nothing. */
    static void forgetFavoritesPlaceForTests() {
        shownInCell = null;
    }

    /** Left, top, right and bottom of a view by its place in the window. */
    private static int[] placeOf(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return new int[]{at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight()};
    }

    /** Whether the view and everything up to its cell is visible and not faded all the way out. */
    private static boolean showing(View view, View cell) {
        for (View at = view; ; ) {
            if (at.getVisibility() != View.VISIBLE || at.getAlpha() <= 0f) return false;
            if (at == cell) return true;
            ViewParent parent = at.getParent();
            if (!(parent instanceof View)) return true;
            at = (View) parent;
        }
    }

    /** The first of these views the cell holds with a size, or null. */
    private static View laidOut(View cell, String[] names) {
        for (String name : names) {
            int id = ANCHOR_IDS.resolve(cell.getResources(), cell.getContext().getPackageName(), name, false);
            View found = id == 0 ? null : cell.findViewById(id);
            if (found != null && found.getWidth() > 0 && found.getHeight() > 0) return found;
        }
        return null;
    }

    private static Method currentItem;
    private static Class<?> currentItemOwner;
    private static Method adapterGetter;
    private static Class<?> adapterOwner;
    private static Method countGetter;
    private static Class<?> countOwner;

    /** The pager's current page, or -1 when it can't be read. Asked on every touch, so the lookup is kept. */
    static int currentPage(Object pager) {
        if (pager == null) return -1;
        try {
            Method getter = currentItem;
            if (getter == null || currentItemOwner != pager.getClass()) {
                getter = pager.getClass().getMethod("getCurrentItem");
                getter.setAccessible(true);
                currentItem = getter;
                currentItemOwner = pager.getClass();
            }
            Object page = getter.invoke(pager);
            return page instanceof Integer ? (Integer) page : -1;
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            HookStatus.missingMember(SWIPE_FAMILY, "method", pager.getClass().getName(), "getCurrentItem");
            return -1;
        }
    }

    /** How many pages the pager's adapter holds, or -1 when it can't be read. */
    static int pageCount(Object pager) {
        if (pager == null) return -1;
        try {
            Method getter = adapterGetter;
            if (getter == null || adapterOwner != pager.getClass()) {
                getter = pager.getClass().getMethod("getAdapter");
                getter.setAccessible(true);
                adapterGetter = getter;
                adapterOwner = pager.getClass();
            }
            Object adapter = getter.invoke(pager);
            if (adapter == null) return -1;
            Method count = countGetter;
            if (count == null || countOwner != adapter.getClass()) {
                // Made accessible: the adapter's own class need not be public.
                count = adapter.getClass().getMethod("getCount");
                count.setAccessible(true);
                countGetter = count;
                countOwner = adapter.getClass();
            }
            Object pages = count.invoke(adapter);
            return pages instanceof Integer ? (Integer) pages : -1;
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            HookStatus.missingMember(SWIPE_FAMILY, "method", pager.getClass().getName(), "getAdapter().getCount()");
            return -1;
        }
    }
}
