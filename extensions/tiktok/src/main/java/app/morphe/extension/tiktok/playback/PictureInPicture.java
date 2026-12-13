/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.playback;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.Rational;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.RequiresApi;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.FeedVisibility;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.download.PlayerLayers;
import app.morphe.extension.tiktok.feedfilter.LiveFilter;
import app.morphe.extension.tiktok.live.LivePipRecord;
import app.morphe.extension.tiktok.live.LiveWindowMenuActivity;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.wellbeing.FeedLock;
import app.morphe.extension.tiktok.wellbeing.SessionBudget;
import app.morphe.extension.tiktok.wellbeing.SessionPlaybackHold;

import com.ss.android.ugc.aweme.feed.model.Aweme;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * A video playing in the feed, or in a video opened from a profile, search or a sound, keeps going
 * in a small window when the reader leaves TikTok. TikTok has picture-in-picture for LIVE only. Its
 * feed activity already declares support for it (for LIVE), and the patch declares it for the
 * detail pager too, which takes size changes itself like the feed does. TikTok's LIVE window waits
 * on a switch of its own that viewers rarely get offered, so this one turns that on as well
 * ({@link #liveWindowSwitch()}).
 *
 * <p>The patch hands over two moments: leaving (onUserLeaveHint, in the base activity both windows
 * share) and the window opening or closing (ComponentActivity's onPictureInPictureModeChanged).
 * Leaving opens the window only while the player reports the video on screen playing, so a paused
 * video, a profile page or the inbox leave TikTok as they always did, and TikTok's own LIVE window
 * is left to TikTok. In the window, everything but the video is set aside and comes back as it was
 * when the window closes or grows back into TikTok. TikTok may stop its player as the activity
 * pauses, so the video is started again once the window is up, unless the reader paused it there.
 * Play and pause go through TikTok's own player controls, the session hold's bridge. The arrows
 * beside them (#413) move TikTok's pager to the video before or after, as a swipe would. Closing
 * the window stops the video, unless Keep playing in the background is on.
 *
 * <p>TikTok opens its LIVE window itself, and with this switch on that window is kept to the
 * room's video too (#413): TikTok leaves the room's chat, gifts and banners in it once the room
 * has been entered, and more come in as they arrive or as the arrows move to another room. Only
 * Hushfeed's own LIVE lines stay beside the video ({@link #keepInLiveWindow}).
 *
 * <p>Read when the reader leaves, so the switch needs no restart. Paused, it answers off.
 */
public final class PictureInPicture {
    static final String ACTION_TOGGLE = "app.morphe.extension.tiktok.PICTURE_IN_PICTURE_TOGGLE";
    /** The window's arrows (#413): the video before or after this one in the same pager. */
    static final String ACTION_PREVIOUS = "app.morphe.extension.tiktok.PICTURE_IN_PICTURE_PREVIOUS";
    static final String ACTION_NEXT = "app.morphe.extension.tiktok.PICTURE_IN_PICTURE_NEXT";
    /** The window's Hushfeed menu button (#413), with {@link Settings#PICTURE_IN_PICTURE_MENU} on. */
    static final String ACTION_MENU = "app.morphe.extension.tiktok.PICTURE_IN_PICTURE_MENU";

    /** TikTok's own vertical pager, the one the feed and a video's own page swipe through. */
    static final String PAGER = "com.ss.android.ugc.aweme.common.widget.VerticalViewPager";

    /** Android shows three buttons in a phone's window; with room for fewer, only play and pause. */
    static final int ROOM_FOR_ARROWS = 3;

    /**
     * How wide a window has to be, in dp, to show three buttons whole. Android's are 48dp with a
     * small gap between, and it cuts off whatever doesn't fit from the end (emulator, Android 16:
     * a tall video's 110dp window showed previous and pause, and next was gone, #413). Two fit
     * the smallest window Android opens, 108dp. Below this width a window gets two buttons at
     * most: Android 12 and later grow a window too narrow for its buttons when it's tapped, from
     * a 16:9 size of their own, which turned a tall video's window sideways (#413).
     */
    static final int THREE_BUTTONS_DP = 160;

    /** How often a move's slide is checked for having settled, and how many times at most. */
    private static final long SETTLE_CHECK_MS = 300;
    private static final int SETTLE_CHECKS = 8;

    /**
     * How many LIVE previews in a row an arrow steps over. A LIVE plays in TikTok's own LIVE
     * window, never this one, so landing on one left the window black (#413).
     */
    static final int LIVE_SKIPS = 3;

    /**
     * Carried by the window's own button. Before Android 13 a receiver registered at run time
     * can't be kept from other apps, so any of them could send the action and pause or play
     * the video. They can't read this, since only the button's PendingIntent holds it.
     */
    static final String EXTRA_TOKEN = "app.morphe.extension.tiktok.PICTURE_IN_PICTURE_TOKEN";
    private static final String TOKEN = java.util.UUID.randomUUID().toString();

    /** Android's limits on a window's shape: no narrower than 1:2.39 and no wider than 2.39:1. */
    static final Rational NARROWEST = new Rational(100, 239);
    static final Rational WIDEST = new Rational(239, 100);

    /** A second leave hint for the same activity this soon, from a second hooked declaration, is the same leave. */
    private static final long REPEAT_MS = 1000;

    /** When TikTok's own pause has landed after the window opens, and a second look in case it was late. */
    private static final long[] RESUME_CHECKS_MS = {600, 1500};

    /** How long after the window closes TikTok has to be back in front, or the reader closed the window. */
    private static final long CLOSED_CHECK_MS = 500;

    // Main thread only, like every entry point here.
    private static WeakReference<Activity> opened = new WeakReference<>(null);
    private static long openedAt;
    private static boolean readerPaused;
    private static final List<SetAside> setAside = new ArrayList<>();
    /** What stays shown: the video, or in TikTok's LIVE window the room's videos and Hushfeed's LIVE lines. */
    private static List<WeakReference<View>> asideKept = Collections.emptyList();
    private static WeakReference<View> asideRoot = new WeakReference<>(null);
    private static WeakReference<View> keptOn = new WeakReference<>(null);
    private static BroadcastReceiver toggle;
    /** Whether the window's buttons left Previous, and Next, to the menu, as last set (#413). */
    private static boolean previousInMenu;
    private static boolean nextInMenu;

    /** TikTok's own LIVE window while it's up and kept to the room's video (#413), or null. */
    private static WeakReference<Activity> liveWindow = new WeakReference<>(null);
    /** A LIVE that just left TikTok's LIVE window, until its room page is in front again (#554). */
    private static WeakReference<Activity> leftLiveWindow = new WeakReference<>(null);
    /** Whether this window's room page has been kept on its phone layout yet, for the log. */
    private static boolean phoneLayoutKept;
    /** Hushfeed's own lines over a LIVE that stay in TikTok's LIVE window beside the video (#554). */
    private static final Map<View, Boolean> OWN_LIVE_VIEWS = new WeakHashMap<>();
    /**
     * A video in TikTok's LIVE window this many times smaller than the largest is a preview, not
     * the room's. A gift's animation can be drawn in a surface bigger than a landscape stream, so
     * the window keeps every video near the largest's size rather than the largest alone.
     */
    static final int LIVE_VIDEO_SHARE = 8;
    /**
     * Videos fit into TikTok's LIVE window by {@link #fitLiveVideos}, each with the scale and pivot
     * it had: scaleX, scaleY, pivotX, pivotY, and 1 when its pivot was set, then the scale given.
     */
    private static final Map<View, float[]> FITTED = new WeakHashMap<>();
    /**
     * Videos sized for TikTok's LIVE window that {@link #fitLiveVideos} moved back into the part of
     * the window they show in (#554), each with the translation it had, then the one given.
     */
    private static final Map<View, float[]> PLACED = new WeakHashMap<>();
    /** The window root class, which hands its background back inset for the system bars. */
    private static final String DECOR_VIEW = "com.android.internal.policy.DecorView";
    /** TikTok's LIVE window's root while it's backed in black (#554), with the background it had. */
    private static WeakReference<View> backedIn = new WeakReference<>(null);
    private static Drawable backedFrom;
    private static Drawable backing;
    /** A video this much wider or taller than the window, as drawn, wasn't sized for it. */
    static final float OVERSIZE = 1.25f;
    /** A part of the window under this share of its width or height is a page still settling. */
    static final int SLIVER = 4;
    /** How many times a fit waits for a settling page, {@link #SURFACE_CHECK_MS} apart. */
    static final int SETTLE_TRIES = 20;
    /** The window's root while a fit waits for one of its pages to settle (#554). */
    private static WeakReference<View> settlingIn = new WeakReference<>(null);
    private static int settleTries;
    private static boolean settleDue;
    /** A LIVE drawn within this many pixels of its view's size was drawn for it. */
    static final int SURFACE_SLACK = 2;
    /** LIVE surfaces {@link #holdLiveSurfaces} holds at the size their player draws, with that size. */
    private static final Map<SurfaceView, int[]> HELD = new WeakHashMap<>();
    /** Each LIVE surface's size as TikTok's LIVE window opened, while it still followed its view's. */
    private static final Map<SurfaceView, int[]> BEFORE = new WeakHashMap<>();
    /** TikTok's LIVE window's root, whose layouts are watched while it's up. */
    private static WeakReference<View> surfacesIn = new WeakReference<>(null);
    private static boolean surfaceCheckDue;
    /** A check waits this long after a layout: the LIVE player takes a new size on its own thread. */
    static final long SURFACE_CHECK_MS = 150;
    /** And this long after a hold, in case TikTok sized its player for the window after all. */
    static final long SURFACE_RECHECK_MS = 600;
    /**
     * The last room's videos as an arrow moves TikTok's LIVE window on (#554). They stay in the
     * window only until the next room's video shows, so a page that comes in late isn't set
     * aside beside the last room's frozen frame.
     */
    private static final Map<View, Boolean> OUTGOING = new WeakHashMap<>();
    /**
     * Reads whether a video in TikTok's LIVE window shows the next room's picture after an arrow
     * (#554). A test stands in its own, since Robolectric draws no surface.
     */
    interface PictureReader {
        void read(View video, Picture answer);
    }

    /** A {@link PictureReader}'s answer, on the main thread: whether the video shows a moving picture. */
    interface Picture {
        void shows(boolean picture);
    }

    static final PictureReader PIXEL_COPY = PictureInPicture::readPicture;
    static PictureReader pictures = PIXEL_COPY;
    /** How often the next room's video is read after an arrow, at first and after {@link #PICTURE_SLOW_AFTER_MS}. */
    static final long PICTURE_CHECK_MS = 500;
    static final long PICTURE_SLOW_CHECK_MS = 2000;
    static final long PICTURE_SLOW_AFTER_MS = 10000;
    /**
     * With no picture from the next room this long after the arrow, by the clock, the window says
     * so. TikTok's main thread can be busy for seconds as a room comes in, so the looks come late
     * and a count of them ran to 5 s and more on the emulator (#554).
     */
    static final long NO_PICTURE_MS = 1500;
    /** Each video's last read, so a picture counts only once it moves: a frozen frame never does. */
    private static final Map<View, int[]> LAST_READ = new WeakHashMap<>();
    private static final int READ_SIZE = 8;
    /** The current watch for the next room's picture; a new one, or none, drops the last. */
    private static int pictureWatch;
    /** When the watched arrow moved the window: what the viewer waits from. */
    private static long pictureWatchFrom;
    /** When the last arrow moved the window, for the watch its room's settling starts. */
    private static long arrowAt;
    /** Whether the watch has gone to its slow looks, which log only a read that says something new. */
    private static boolean watchSlowed;
    private static String lastReadSaid;
    /** The window's "no picture yet" line while it's up, and the last room's videos it hid. */
    private static WeakReference<View> noPicture = new WeakReference<>(null);
    private static final List<SetAside> HIDDEN_OUTGOING = new ArrayList<>();
    /** Whether the LIVE window, turned sideways for a portrait LIVE, was asked upright again (#554). */
    private static boolean uprightAsked;
    /** How long after the nearby shape the window is asked for its own. */
    static final long UPRIGHT_MS = 300;
    /** How long after a window opens it's asked for a nearby shape and its own again (#413). */
    static final long SETTLE_SHAPE_MS = 600;
    static final String HOOK_FAMILY = "Picture-in-picture";

    private PictureInPicture() {
    }

    private static final class SetAside {
        final WeakReference<View> view;
        final int visibility;

        SetAside(View view) {
            this.view = new WeakReference<>(view);
            this.visibility = view.getVisibility();
        }
    }

    static boolean enabled() {
        return SettingsStatus.pictureInPictureEnabled && Settings.PICTURE_IN_PICTURE.get();
    }

    /** Whether the window shows the Hushfeed menu button (#413). */
    static boolean menuWanted() {
        return Settings.PICTURE_IN_PICTURE_MENU.get();
    }

    /**
     * Whether the menu carries Previous: the window has the arrows and room for three buttons at
     * most, so the menu button took Previous's place. With room for more, Previous keeps its own.
     */
    static boolean previousInMenu(boolean arrows, int room) {
        return menuWanted() && arrows && (room == 2 || room == ROOM_FOR_ARROWS);
    }

    /**
     * Whether the menu carries Next too: a window too narrow for three buttons, which shows only
     * the menu and play or pause (#413).
     */
    static boolean nextInMenu(boolean arrows, int room) {
        return menuWanted() && arrows && room == 2;
    }

    /** The activity whose video plays in the small window this class opened, or null. */
    public static Activity windowActivity() {
        return opened.get();
    }

    /** Whether the open window's menu should carry Previous, as its buttons were last set. */
    public static boolean menuHasPrevious() {
        return previousInMenu;
    }

    /** Whether the open window's menu should carry Next, as its buttons were last set. */
    public static boolean menuHasNext() {
        return nextInMenu;
    }

    /** Previous, from the window's menu once it took that button's place. */
    public static void previousFromMenu() {
        onMove(-1);
    }

    /** Next, from the window's menu in a window too narrow to be sure of showing it. */
    public static void nextFromMenu() {
        onMove(1);
    }

    /** Where the note that Hushfeed turned TikTok's own LIVE window on is kept. */
    public static final String STATE = "hushfeed_picture_in_picture";
    static final String LIVE_WINDOW_OURS = "live_window_ours";

    /**
     * What TikTok's own LIVE window switch should hold as a LIVE comes up, or null to leave it
     * (#413). TikTok opens a small window for a LIVE only with that switch on, and it offers the
     * switch to viewers in one place, a prompt after buying coins on the web, so a LIVE left with
     * Keep watching in a small window on closed instead. The switch goes on with this one, and
     * back off when this one is turned off, only if it was Hushfeed that turned it on. Never throws.
     */
    public static Boolean liveWindowSwitch() {
        // A room page in front again is past any window it was in.
        leftLiveWindow = new WeakReference<>(null);
        if (Build.VERSION.SDK_INT < 26) return null;
        try {
            Context context = Utils.getContext();
            if (context == null) return null;
            SharedPreferences state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE);
            boolean ours = state.getBoolean(LIVE_WINDOW_OURS, false);
            Boolean wanted = liveWindowSwitch(enabled(), ours);
            if (wanted != null && wanted != ours) state.edit().putBoolean(LIVE_WINDOW_OURS, wanted).apply();
            return wanted;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide TikTok's LIVE window switch", failure);
            return null;
        }
    }

    /** On with this switch; off when this switch is off and Hushfeed turned it on; else as it is. */
    static Boolean liveWindowSwitch(boolean on, boolean ours) {
        if (on) return Boolean.TRUE;
        return ours ? Boolean.FALSE : null;
    }

    /**
     * TikTok's answer to "is this a tablet or foldable?" inside its LIVE window's device check, as
     * the check should see it (#413). TikTok refuses the LIVE window on large screens, and its
     * answer counts the largest window it has ever been shown in, so a phone once run in a big
     * window or split screen stays refused. Non-zero means large. The answer goes back as a
     * boolean, the kind TikTok's own answer is, so the register stays one wherever the check
     * hands it on: ART rejects the whole class when an int reaches a boolean parameter. Never
     * throws.
     */
    public static boolean liveWindowLargeScreen(int large) {
        try {
            return liveWindowLargeScreen(large != 0, enabled());
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide the LIVE window's screen check", failure);
            return large != 0;
        }
    }

    /** Large only while this switch is off; with it on the window opens on any screen Android allows. */
    static boolean liveWindowLargeScreen(boolean large, boolean on) {
        return large && !on;
    }

    /**
     * TikTok's answer to "is this a tablet or foldable?" inside the LIVE room page's own
     * onConfigurationChanged, as the page should see it (#554, #413). On a screen TikTok calls
     * large, the page takes its tablet path, which drops the room's controls when the window
     * changes size and, while picture-in-picture is on, returns before it builds them again. So
     * TikTok's LIVE window, which {@link #liveWindowLargeScreen} lets open on those screens, came
     * back from Expand with the video alone. While a LIVE is in that window, or has left it and
     * its room page isn't in front yet, the page hears no. Non-zero means large. The answer is a
     * boolean because the page also hands TikTok's own answer to StringBuilder.append(boolean)
     * for its log, and ART rejects the class when an int reaches a boolean parameter. Never throws.
     */
    public static boolean liveRoomLargeScreen(int large) {
        try {
            boolean answer = roomLargeScreen(large != 0, enabled(), liveWindowTime());
            if (large != 0 && !answer && !phoneLayoutKept) {
                phoneLayoutKept = true;
                Logger.printDebug(() -> "Picture-in-picture keeps the LIVE room's phone layout while it's in"
                        + " TikTok's window, so its controls stay for Expand");
                HookStatus.bound(HOOK_FAMILY, "LIVE room kept on its phone layout");
            }
            return answer;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide the LIVE room's screen check", failure);
            return large != 0;
        }
    }

    /** Large as TikTok says, except while this switch is on and a LIVE is in TikTok's window or just left it. */
    static boolean roomLargeScreen(boolean large, boolean on, boolean windowTime) {
        return large && !(on && windowTime);
    }

    private static boolean liveWindowTime() {
        return liveWindow.get() != null || leftLiveWindow.get() != null;
    }

    /**
     * TikTok's "is the feed's activity paused?" inside its page-select step, as the step should see
     * it (#413). TikTok starts the next video only for a resumed activity or its own background
     * play, so the window's next arrow moved the pager onto a black cell. Non-zero means paused.
     * Never throws.
     */
    public static int pageSelectPaused(int paused) {
        try {
            return pageSelectPaused(paused != 0, windowUp()) ? 1 : 0;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide the page-select pause check", failure);
            return paused;
        }
    }

    /** Paused only while no Hushfeed window holds the feed; in the window the step plays on. */
    static boolean pageSelectPaused(boolean paused, boolean windowUp) {
        return paused && !windowUp;
    }

    /**
     * The feed panel's "am I on screen?" inside the same page-select step (#413). The panel drops
     * it as the activity pauses, and the step skips the start for an unseen panel too, so with only
     * the pause answered the arrows still landed on a black cell. Non-zero means visible. Never throws.
     */
    public static int pageSelectVisible(int visible) {
        try {
            return pageSelectVisible(visible != 0, windowUp()) ? 1 : 0;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide the page-select visibility check", failure);
            return visible;
        }
    }

    /** The window shows the feed, so the panel counts as on screen while it's up. */
    static boolean pageSelectVisible(boolean visible, boolean windowUp) {
        return visible || windowUp;
    }

    /**
     * The feed player's "is my activity in front?" inside its can-play check (#413). The window
     * pauses the activity, so with both page-select answers handled the player still refused the
     * video the arrows moved to. Non-zero means in front. Never throws.
     */
    public static int playerForeground(int foreground) {
        try {
            return playerForeground(foreground != 0, windowUp()) ? 1 : 0;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Couldn't decide the player's foreground check", failure);
            return foreground;
        }
    }

    /** The window is the feed in front of the user, so the player counts as in front while it's up. */
    static boolean playerForeground(boolean foreground, boolean windowUp) {
        return foreground || windowUp;
    }

    private static boolean windowUp() {
        if (Build.VERSION.SDK_INT < 26) return false;
        Activity activity = opened.get();
        return activity != null && activity.isInPictureInPictureMode();
    }

    /** Called first in the feed windows' shared onUserLeaveHint. */
    public static void onUserLeaveHint(Activity activity) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            open(activity);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't open", failure);
        }
    }

    @RequiresApi(26)
    private static void open(Activity activity) {
        if (activity == null || !enabled() || !FeedVisibility.isFeedWindow(activity)) return;
        if (activity.isInPictureInPictureMode()) return;
        long now = SystemClock.uptimeMillis();
        if (opened.get() == activity && now - openedAt < REPEAT_MS) return;
        if (!Boolean.TRUE.equals(SessionPlaybackHold.currentPlaying())) return;
        View video = videoView(activity.getWindow().getDecorView());
        if (video == null) return;
        readerPaused = false;
        if (activity.enterPictureInPictureMode(params(activity, video, true))) {
            opened = new WeakReference<>(activity);
            openedAt = now;
        }
    }

    /** Called first in ComponentActivity's onPictureInPictureModeChanged(boolean, Configuration). */
    public static void onModeChanged(Activity activity, boolean inWindow) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            follow(activity, inWindow);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't follow the window", failure);
        }
    }

    @RequiresApi(26)
    private static void follow(Activity activity, boolean inWindow) {
        if (activity == null) return;
        // A window this class didn't open is TikTok's own LIVE one.
        if (opened.get() != activity) {
            followLiveWindow(activity, inWindow);
            return;
        }
        View decor = activity.getWindow().getDecorView();
        decor.removeOnLayoutChangeListener(RESIZED);
        if (inWindow) {
            keepAsideWhileUp(decor);
            listen(activity);
            // The buttons were picked before Android sized the window; these fit the window it opened.
            decor.addOnLayoutChangeListener(RESIZED);
            activity.setPictureInPictureParams(params(activity, videoView(decor), !readerPaused));
            settleShapeSoon(activity);
            WeakReference<Activity> owner = new WeakReference<>(activity);
            for (long delay : RESUME_CHECKS_MS) {
                Utils.runOnMainThreadDelayed(() -> keepPlaying(owner.get()), delay);
            }
        } else {
            bringBack();
            stopListening(activity);
            opened.clear();
            WeakReference<Activity> owner = new WeakReference<>(activity);
            Utils.runOnMainThreadDelayed(() -> stopIfClosed(owner.get()), CLOSED_CHECK_MS);
        }
    }

    /**
     * TikTok's own LIVE window opening or closing (#413). With this switch on, only the room's
     * video and Hushfeed's LIVE lines stay in it, Watch LIVEs unseen on or off, and the rest comes
     * back when the window closes or grows back into the room. With it off the window is TikTok's.
     */
    private static void followLiveWindow(Activity activity, boolean inWindow) {
        endPictureWatch();
        if (inWindow) {
            if (!enabled()) return;
            liveWindow = new WeakReference<>(activity);
            leftLiveWindow = new WeakReference<>(null);
            phoneLayoutKept = false;
            OUTGOING.clear();
            View decor = activity.getWindow().getDecorView();
            backLiveWindow(decor);
            keepAsideWhileUp(decor);
            holdLiveSurfaces(decor);
            settleShapeSoon(activity);
            return;
        }
        releaseLiveSurfaces();
        unfitLiveVideos();
        unbackLiveWindow();
        // The rooms the window's arrows moved off can leave TikTok's dialog up over this one.
        LivePipRecord.liveWindowLeft(activity);
        OUTGOING.clear();
        if (liveWindow.get() == activity) {
            bringBack();
            liveWindow = new WeakReference<>(null);
            // The room page's own configuration change comes after this one.
            leftLiveWindow = new WeakReference<>(activity);
        }
    }

    /**
     * Fits each video in {@code root}, TikTok's LIVE window, that's drawn much bigger than the
     * part of the window it shows in into that part, whole and centered. A room whose enter Ghost
     * mode holds back has none of the room parts that size TikTok's player for the window, so the
     * video kept its full screen size and the window showed only its top left corner, and an
     * ordinary room's full screen video, centered in a player box under the status bar's strip,
     * showed the middle of its frame at full size (#554). The part is the window less what the
     * video's parents cut off; while that's a sliver of the window, a page still sliding in or
     * not laid out yet, the fit waits for it to settle and looks again ({@link #fitWhenSettled}).
     * A video sized for the window is left alone, and one fit here goes
     * back to what it was once it's sized for the window again or the window closes
     * ({@link #unfitLiveVideos}). A view sized for the window whose player still draws at full size
     * is {@link #holdLiveSurfaces}'s. Main thread only. Never throws.
     */
    public static void fitLiveVideos(View root) {
        try {
            if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) return;
            boolean moving = false;
            for (View video : videoViews(root)) moving |= !fit(video, root);
            if (moving) {
                fitWhenSettled(root);
            } else if (settlingIn.get() == root) {
                settlingIn = new WeakReference<>(null);
                settleTries = 0;
            }
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't fit the LIVE into its window", failure);
        }
    }

    /**
     * Whether {@code box}, the part of {@code root} a video shows in, is a sliver of the window
     * rather than a part a video is laid out to show in: under {@link #SLIVER}th of its width or
     * height. A room page still sliding in after Next LIVE showed 20 of the window's rows.
     */
    private static boolean sliver(Rect box, View root) {
        return box != null && (box.width() * SLIVER < root.getWidth() || box.height() * SLIVER < root.getHeight());
    }

    /**
     * Fits {@code root}'s videos again once the page that shows one only as a sliver has settled,
     * {@link #SURFACE_CHECK_MS} apart and {@link #SETTLE_TRIES} times at most: a pager's slide
     * and a page's layout end without a layout of the window's own (#554).
     */
    private static void fitWhenSettled(View root) {
        if (settlingIn.get() != root) {
            settlingIn = new WeakReference<>(root);
            settleTries = 0;
        }
        if (settleDue || settleTries >= SETTLE_TRIES) return;
        settleTries++;
        settleDue = true;
        Utils.runOnMainThreadDelayed(() -> {
            settleDue = false;
            View again = settlingIn.get();
            if (again != null) fitLiveVideos(again);
        }, SURFACE_CHECK_MS);
    }

    /** Fits {@code video} into the part of {@code root} it shows in; false while that's a sliver. */
    private static boolean fit(View video, View root) {
        int w = video.getWidth();
        int h = video.getHeight();
        float[] before = FITTED.get(video);
        // TikTok set a scale of its own since: that's the one to keep and go back to.
        if (before != null && (video.getScaleX() != before[5] || video.getScaleY() != before[5])) {
            FITTED.remove(video);
            before = null;
        }
        Rect box = shownIn(video, root);
        int width = box == null ? 0 : box.width();
        int height = box == null ? 0 : box.height();
        float scaleX = before == null ? video.getScaleX() : before[0];
        float scaleY = before == null ? video.getScaleY() : before[1];
        if (w > 0 && h > 0 && width > 0 && height > 0 && sliver(box, root)) {
            // A page sliding in or not laid out yet: measured against the sliver, a 452x805
            // video was fit into a 495x20 strip at 0.025 and stayed that small (#554). It keeps
            // what it has until the page settles.
            if (settleTries == 0) {
                Logger.printDebug(() -> "Picture-in-picture waits to fit the LIVE's " + w + "x" + h
                        + " video: it shows in " + width + "x" + height + " of the window's "
                        + root.getWidth() + "x" + root.getHeight() + " while its page settles");
            }
            return false;
        }
        if (w <= 0 || h <= 0 || width <= 0 || height <= 0
                || w * scaleX <= width * OVERSIZE && h * scaleY <= height * OVERSIZE) {
            if (before != null) unfit(video, before);
            if (w > 0 && h > 0 && width > 0 && height > 0) place(video, root, box);
            else unplace(video);
            return true;
        }
        unplace(video);
        float[] at = offsetIn(video, root);
        if (at == null) return true;
        float scale = Math.min(1f, Math.min(width / (float) w, height / (float) h));
        float was = before == null ? 0 : before[5];
        if (before == null) {
            before = new float[] {video.getScaleX(), video.getScaleY(), video.getPivotX(), video.getPivotY(),
                    Build.VERSION.SDK_INT >= 28 && video.isPivotSet() ? 1 : 0, scale};
            FITTED.put(video, before);
        }
        before[5] = scale;
        if (scale < 0.999f) {
            // Drawn at at + pivot * (1 - scale), which puts the scaled video in the box's middle.
            float pivotX = (box.left + (width - scale * w) / 2f - at[0]) / (1 - scale);
            float pivotY = (box.top + (height - scale * h) / 2f - at[1]) / (1 - scale);
            if (video.getPivotX() != pivotX) video.setPivotX(pivotX);
            if (video.getPivotY() != pivotY) video.setPivotY(pivotY);
        }
        if (video.getScaleX() != scale) video.setScaleX(scale);
        if (video.getScaleY() != scale) video.setScaleY(scale);
        if (was != scale) {
            Logger.printDebug(() -> "Picture-in-picture fits the LIVE's " + w + "x" + h + " video into the "
                    + width + "x" + height + " it shows in, at " + scale);
            HookStatus.bound(HOOK_FAMILY, "LIVE fit into the window");
        }
        return true;
    }

    /**
     * The part of {@code root} that {@code view}'s parents let it draw in, in root's coordinates:
     * root's own box less what each parent that clips its children cuts off. Null outside root or
     * when nothing's left.
     */
    private static Rect shownIn(View view, View root) {
        Rect box = new Rect(0, 0, root.getWidth(), root.getHeight());
        for (ViewParent parent = view.getParent(); parent != root; parent = parent.getParent()) {
            if (!(parent instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) parent;
            if (!group.getClipChildren()) continue;
            float[] at = offsetIn(group, root);
            if (at == null) return null;
            int left = Math.round(at[0]);
            int top = Math.round(at[1]);
            if (!box.intersect(left, top, left + group.getWidth(), top + group.getHeight())) return null;
        }
        return box;
    }

    /** Where {@code view}'s own box sits in {@code root}, before its scale, or null outside it. */
    private static float[] offsetIn(View view, View root) {
        float x = view.getLeft() + view.getTranslationX();
        float y = view.getTop() + view.getTranslationY();
        ViewParent parent = view.getParent();
        while (parent instanceof View && parent != root) {
            View at = (View) parent;
            x += at.getLeft() + at.getTranslationX() - at.getScrollX();
            y += at.getTop() + at.getTranslationY() - at.getScrollY();
            parent = at.getParent();
        }
        if (parent != root) return null;
        return new float[] {x - root.getScrollX(), y - root.getScrollY()};
    }

    /**
     * Moves {@code video}, sized for the window but laid out hanging off one end of {@code box},
     * the part of {@code root} it shows in, with the other end bare, into the middle of the box
     * (#554). After Next LIVE, TikTok laid the next room's 495x880 video out 440 rows down a box
     * from row 75 to 990, so its lower part hung under the window and the home screen showed in
     * the rows above it. A video inside the box or covering it stays where TikTok put it, and so
     * does one TikTok moved itself since.
     */
    private static void place(View video, View root, Rect box) {
        float[] moved = PLACED.get(video);
        if (moved != null && (video.getTranslationX() != moved[2] || video.getTranslationY() != moved[3])) {
            // TikTok moved it itself since: that's where it stays.
            PLACED.remove(video);
            moved = null;
        }
        float[] at = video.getScaleX() == 1f && video.getScaleY() == 1f ? offsetIn(video, root) : null;
        if (at == null) {
            unplace(video);
            return;
        }
        float fromX = moved == null ? video.getTranslationX() : moved[0];
        float fromY = moved == null ? video.getTranslationY() : moved[1];
        // Where TikTok laid it out, without the move made here.
        float x = at[0] - video.getTranslationX() + fromX;
        float y = at[1] - video.getTranslationY() + fromY;
        int w = video.getWidth();
        int h = video.getHeight();
        float dx = misplaced(x, w, box.left, box.right);
        float dy = misplaced(y, h, box.top, box.bottom);
        if (dx == 0 && dy == 0) {
            unplace(video);
            return;
        }
        float toX = fromX + dx;
        float toY = fromY + dy;
        if (moved != null && moved[2] == toX && moved[3] == toY) return;
        PLACED.put(video, new float[] {fromX, fromY, toX, toY});
        video.setTranslationX(toX);
        video.setTranslationY(toY);
        Logger.printDebug(() -> "Picture-in-picture moves the LIVE's " + w + "x" + h + " video, laid out at "
                + Math.round(x) + "," + Math.round(y) + ", into the middle of the " + box.width() + "x"
                + box.height() + " it shows in");
        HookStatus.bound(HOOK_FAMILY, "LIVE moved into the window");
    }

    /**
     * How far a span {@code size} long laid out from {@code start} moves to sit in the middle of
     * {@code lo} to {@code hi}: only one hanging more than {@link #SURFACE_SLACK} off one end with
     * the other end bare by as much moves. Zero for one inside the span, covering it, or sliding
     * in from one end with that end still covered.
     */
    static float misplaced(float start, int size, int lo, int hi) {
        float end = start + size;
        boolean offLow = start < lo - SURFACE_SLACK;
        boolean offHigh = end > hi + SURFACE_SLACK;
        boolean bareLow = start > lo + SURFACE_SLACK;
        boolean bareHigh = end < hi - SURFACE_SLACK;
        if (offHigh && bareLow || offLow && bareHigh) return lo + (hi - lo - size) / 2f - start;
        return 0;
    }

    /** {@code video} goes back to where TikTok put it, unless TikTok moved it itself since. */
    private static void unplace(View video) {
        float[] moved = PLACED.remove(video);
        if (moved == null || video.getTranslationX() != moved[2] || video.getTranslationY() != moved[3]) return;
        video.setTranslationX(moved[0]);
        video.setTranslationY(moved[1]);
    }

    /**
     * Backs {@code root}, TikTok's LIVE window, in black while it's small (#554). LivePlayActivity's
     * window is translucent, so any part of it the room's page left bare showed what's under the
     * window: after Next LIVE, the home screen above the next room's video. A SurfaceView's video
     * still shows, since it cuts its own hole through the window. A window with an opaque
     * background keeps it.
     */
    private static void backLiveWindow(View root) {
        if (root == null || backedIn.get() == root) return;
        unbackLiveWindow();
        Drawable had = handed(root);
        if (had != null && had.getOpacity() == PixelFormat.OPAQUE) return;
        Drawable black = new Backing();
        backedFrom = had;
        backing = black;
        backedIn = new WeakReference<>(root);
        root.setBackground(black);
        Logger.printDebug(() -> "Picture-in-picture backs the LIVE window in black while it's small");
    }

    /** The LIVE window gets back the background it had, unless TikTok set one of its own since. */
    private static void unbackLiveWindow() {
        View root = backedIn.get();
        Drawable ours = backing;
        Drawable had = backedFrom;
        backedIn = new WeakReference<>(null);
        backing = null;
        backedFrom = null;
        if (root != null && ours != null && handed(root) == ours) root.setBackground(had);
    }

    /**
     * The background {@code root} was handed. A DecorView hands it back wrapped, inset for the
     * system bars, and wraps whatever it's handed again.
     */
    private static Drawable handed(View root) {
        Drawable background = root.getBackground();
        if (background instanceof InsetDrawable && background.getClass().getName().startsWith(DECOR_VIEW + "$")) {
            Drawable inner = ((InsetDrawable) background).getDrawable();
            if (inner != null) return inner;
        }
        return background;
    }

    /**
     * Black that keeps the window's format. A DecorView makes its window's format its background's
     * opacity, so an opaque black would turn the translucent window opaque, a change Android
     * rebuilds the window's surface for while the LIVE plays in it.
     */
    private static final class Backing extends ColorDrawable {
        Backing() {
            super(Color.BLACK);
        }

        @Override public int getOpacity() {
            return PixelFormat.TRANSPARENT;
        }
    }

    /** Every video {@link #fitLiveVideos} fit goes back to the scale it had. Main thread only. */
    public static void unfitLiveVideos() {
        // A fit still waiting on a page to settle waits no longer either.
        settlingIn = new WeakReference<>(null);
        settleTries = 0;
        settleDue = false;
        for (View video : new ArrayList<>(PLACED.keySet())) {
            if (video != null) unplace(video);
        }
        PLACED.clear();
        if (FITTED.isEmpty()) return;
        for (Map.Entry<View, float[]> entry : new ArrayList<>(FITTED.entrySet())) {
            View video = entry.getKey();
            if (video != null) unfit(video, entry.getValue());
        }
        FITTED.clear();
    }

    private static void unfit(View video, float[] before) {
        FITTED.remove(video);
        // TikTok set a scale of its own since: that one stays.
        if (video.getScaleX() != before[5] || video.getScaleY() != before[5]) return;
        video.setScaleX(before[0]);
        video.setScaleY(before[1]);
        if (before[4] == 0 && Build.VERSION.SDK_INT >= 28) {
            video.resetPivot();
        } else {
            video.setPivotX(before[2]);
            video.setPivotY(before[3]);
        }
    }

    /**
     * Keeps each LIVE in TikTok's LIVE window whole (#554). The LIVE player draws the room into a
     * layer of its own under the room's SurfaceView, laid out for the size it's handed with that
     * SurfaceView: VideoLiveManager's setSurfaceControl gives the layer that buffer size, or its
     * geometry committer lays the video out for that view size. Nothing hands it a new one when
     * Android shrinks the activity into the window, so it kept its full screen size, and the
     * SurfaceView, whose surface follows its view and so isn't scaled, cut it to the window: the
     * window showed the frame's top left corner at full size, held room or not. A SurfaceView
     * holding a fixed size has Android scale its surface, and the layers under it, into the view,
     * which is how TikTok's own GPU experiment runs a LIVE (setVideoSize fixes the holder to the
     * stream's size). So while the window is up, a LIVE surface whose player draws bigger than
     * its view is held at the size it draws at, and it follows its view again once the window
     * closes, or once TikTok draws it for the window after all. Main thread only. Never throws.
     */
    static void holdLiveSurfaces(View root) {
        try {
            if (root == null) return;
            BEFORE.clear();
            for (View view : videoViews(root)) {
                if (!(view instanceof SurfaceView)) continue;
                SurfaceView surface = (SurfaceView) view;
                int[] frame = surfaceSize(surface);
                if (matches(frame, surface.getWidth(), surface.getHeight())) BEFORE.put(surface, frame);
            }
            View watched = surfacesIn.get();
            if (watched != null) watched.removeOnLayoutChangeListener(LIVE_LAID_OUT);
            root.addOnLayoutChangeListener(LIVE_LAID_OUT);
            surfacesIn = new WeakReference<>(root);
            checkLiveSurfacesSoon(SURFACE_CHECK_MS);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't keep the LIVE whole", failure);
        }
    }

    /** Android shrinking the window, or TikTok laying out the room in it, can leave a LIVE cut. */
    private static final View.OnLayoutChangeListener LIVE_LAID_OUT =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                    checkLiveSurfacesSoon(SURFACE_CHECK_MS);

    private static void checkLiveSurfacesSoon(long delayMs) {
        if (surfaceCheckDue) return;
        surfaceCheckDue = true;
        Utils.runOnMainThreadDelayed(PictureInPicture::checkLiveSurfaces, delayMs);
    }

    private static void checkLiveSurfaces() {
        surfaceCheckDue = false;
        try {
            View root = surfacesIn.get();
            if (root == null) return;
            keepUpright(root);
            // An ordinary room's video can keep its full screen size in the window too (#554).
            fitLiveVideos(root);
            boolean changed = false;
            for (View view : videoViews(root)) {
                if (view instanceof SurfaceView) changed |= hold((SurfaceView) view);
            }
            if (changed) checkLiveSurfacesSoon(SURFACE_RECHECK_MS);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't keep the LIVE whole", failure);
        }
    }

    /**
     * Turns TikTok's LIVE window upright again when it went sideways for a portrait LIVE (#554).
     * A tap on a window too small for its buttons has Android grow it to fit them, and once it
     * did that with a stale wide shape: the window went 394x222 with the room frozen in its
     * middle. Android takes a new shape only when it's more than 0.05 from the one it thinks the
     * window has, which may already be the LIVE's, so the window is asked for a nearby portrait
     * shape first and then for the video's own. Once each time it turns sideways.
     */
    private static void keepUpright(View root) {
        if (Build.VERSION.SDK_INT < 26) return;
        int width = root.getWidth();
        int height = root.getHeight();
        if (width <= 0 || height <= 0) return;
        if (width <= height) {
            uprightAsked = false;
            return;
        }
        Activity activity = liveWindow.get();
        if (uprightAsked || activity == null || activity.getWindow().getDecorView() != root
                || !activity.isInPictureInPictureMode() || activity.isFinishing()) {
            return;
        }
        View video = videoView(root);
        if (video == null) return;
        int videoWidth = video.getWidth();
        int videoHeight = video.getHeight();
        if (videoHeight <= videoWidth || videoHeight <= height * OVERSIZE) return;
        Rational upright = shape(videoWidth, videoHeight);
        if (upright == null) return;
        Rational nearby = nearby(upright);
        uprightAsked = true;
        Logger.printDebug(() -> "Picture-in-picture turns the LIVE window back upright: it showed " + width + "x"
                + height + " for a " + videoWidth + "x" + videoHeight + " video, so it asks " + nearby
                + " and then " + upright);
        HookStatus.bound(HOOK_FAMILY, "LIVE window turned upright");
        askShape(activity, nearby);
        WeakReference<Activity> owner = new WeakReference<>(activity);
        Utils.runOnMainThreadDelayed(() -> askShape(owner.get(), upright), UPRIGHT_MS);
    }

    /**
     * A portrait shape near {@code shape}, wider for a tall one, which Android takes as a change
     * of shape where an ask within 0.05 of the one it thinks the window has is ignored.
     */
    static Rational nearby(Rational shape) {
        return shape.floatValue() < 0.6f
                ? new Rational(shape.getNumerator() * 5, shape.getDenominator() * 4)
                : new Rational(shape.getNumerator() * 4, shape.getDenominator() * 5);
    }

    /**
     * Asks {@code activity}'s window, once it's up, for a nearby shape and then its own (#413).
     * Android works out the sizes it keeps for a window, its normal one and the one a tap grows
     * it to, as the window's shape changes, and a window that opened at its shape already kept the
     * ones worked out for Android's 16:9 default: a 9:16 LIVE window's mNormalBounds and
     * mExpandedBounds were 394x222, so a tap that grew it turned it sideways, and the window was
     * then turned upright again by {@link #keepUpright}. A portrait window only.
     */
    private static void settleShapeSoon(Activity activity) {
        WeakReference<Activity> owner = new WeakReference<>(activity);
        Utils.runOnMainThreadDelayed(() -> settleShape(owner.get()), SETTLE_SHAPE_MS);
    }

    private static void settleShape(Activity activity) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            if (activity == null || activity.isFinishing() || !activity.isInPictureInPictureMode()) return;
            boolean feed = activity == opened.get();
            if (!feed && activity != liveWindow.get()) return;
            View decor = activity.getWindow().getDecorView();
            int width = decor.getWidth();
            int height = decor.getHeight();
            if (width <= 0 || height <= width) return;
            // The video window was opened at its video's shape. TikTok opened the LIVE one at a
            // shape of its own, which the window shows now.
            Rational own = feed ? videoShape(videoView(decor)) : shape(width, height);
            if (own == null || own.floatValue() >= 1f) return;
            Rational nearby = nearby(own);
            Logger.printDebug(() -> "Picture-in-picture asks the " + (feed ? "video" : "LIVE") + " window, up at "
                    + width + "x" + height + ", for " + nearby + " and then its own " + own
                    + ", so Android sizes it from that shape and not from its 16:9 default");
            HookStatus.bound(HOOK_FAMILY, "Window sizes worked out from its own shape");
            askShape(activity, nearby);
            WeakReference<Activity> owner = new WeakReference<>(activity);
            Utils.runOnMainThreadDelayed(() -> askShape(owner.get(), own), UPRIGHT_MS);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't settle the window's shape", failure);
        }
    }

    private static void askShape(Activity activity, Rational shape) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            if (activity == null || activity != liveWindow.get() && activity != opened.get()
                    || activity.isFinishing() || !activity.isInPictureInPictureMode()) {
                return;
            }
            activity.setPictureInPictureParams(new PictureInPictureParams.Builder().setAspectRatio(shape).build());
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't ask the window for its shape", failure);
        }
    }

    /**
     * The window's width as it stands upright: its height while it's wider than tall around a
     * portrait video, else its width (#413). A tap grew a tall video's window sideways until it was
     * turned back, and buttons laid out for that passing width were three in a window with room
     * for two, so it showed Previous LIVE dimmed and the menu, without Next.
     */
    public static int uprightWidth(View decor) {
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= height) return width;
        View video = videoView(decor);
        if (video == null || video.getHeight() <= video.getWidth()) return width;
        Logger.printDebug(() -> "Picture-in-picture fits the window's buttons to its upright width, " + height
                + " px: the window is " + width + "x" + height + " around a " + video.getWidth() + "x"
                + video.getHeight() + " video");
        return height;
    }

    /** Holds {@code view}'s surface at the size its player draws, or lets it go. True when that changed. */
    private static boolean hold(SurfaceView view) {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0) return false;
        int[] held = HELD.get(view);
        // The size the player's layer was last handed, else the surface's before the window.
        PlayerLayers.Layer layer = PlayerLayers.under(view);
        int[] drawn = layer != null ? new int[] {layer.width, layer.height} : BEFORE.get(view);
        String from = layer != null ? "its player layer's size" : "its size before the window";
        int[] size = drawn == null ? null : heldSize(drawn[0], drawn[1], width, height);
        if (size == null) return held != null && release(view, held);
        if (Arrays.equals(size, held)) return false;
        int[] frame = surfaceSize(view);
        // A size TikTok gave the surface itself, its GPU experiment's say, is TikTok's to keep.
        if (frame != null && !matches(frame, width, height) && !Arrays.equals(frame, drawn)
                && !Arrays.equals(frame, held)) {
            HELD.remove(view);
            return false;
        }
        view.getHolder().setFixedSize(size[0], size[1]);
        HELD.put(view, size);
        Logger.printDebug(() -> "Picture-in-picture holds the LIVE's surface at " + size[0] + "x" + size[1]
                + ", " + from + ", so its " + width + "x" + height + " window shows the whole frame");
        HookStatus.bound(HOOK_FAMILY, "LIVE surface held at " + from);
        return true;
    }

    /** Lets {@code view}'s surface follow its view again, unless TikTok sized it since. */
    private static boolean release(SurfaceView view, int[] held) {
        HELD.remove(view);
        int[] frame = surfaceSize(view);
        if (frame != null && !Arrays.equals(frame, held) && !matches(frame, view.getWidth(), view.getHeight())) {
            return false;
        }
        view.getHolder().setSizeFromLayout();
        Logger.printDebug(() -> "Picture-in-picture lets the LIVE's surface follow its view again");
        return true;
    }

    /** Every LIVE surface {@link #holdLiveSurfaces} held follows its view again. Main thread only. Never throws. */
    static void releaseLiveSurfaces() {
        try {
            View watched = surfacesIn.get();
            if (watched != null) watched.removeOnLayoutChangeListener(LIVE_LAID_OUT);
            surfacesIn = new WeakReference<>(null);
            uprightAsked = false;
            BEFORE.clear();
            for (Map.Entry<SurfaceView, int[]> entry : new ArrayList<>(HELD.entrySet())) {
                if (entry.getKey() != null) release(entry.getKey(), entry.getValue());
            }
            HELD.clear();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't give the LIVE back to TikTok", failure);
        }
    }

    /** {@code view}'s surface size, or null when Android doesn't say. */
    private static int[] surfaceSize(SurfaceView view) {
        Rect frame = view.getHolder().getSurfaceFrame();
        return frame == null ? null : new int[] {frame.width(), frame.height()};
    }

    private static boolean matches(int[] size, int width, int height) {
        return size != null && size[0] == width && size[1] == height;
    }

    /**
     * The size to hold a LIVE surface at whose player draws {@code drawnWidth} by
     * {@code drawnHeight} in a view {@code width} by {@code height}, or null when that fits the
     * view already. The size has the view's shape, so Android scales it evenly, and the drawing
     * sits whole in its top left: a frame of another shape gets room under it or beside it.
     */
    static int[] heldSize(int drawnWidth, int drawnHeight, int width, int height) {
        if (drawnWidth <= 0 || drawnHeight <= 0 || width <= 0 || height <= 0) return null;
        if (drawnWidth <= width + SURFACE_SLACK && drawnHeight <= height + SURFACE_SLACK) return null;
        // drawnWidth / drawnHeight against width / height, without the division.
        long wide = (long) drawnWidth * height;
        long tall = (long) drawnHeight * width;
        int heldWidth = drawnWidth;
        int heldHeight = drawnHeight;
        if (wide * 100 > tall * 101) {
            heldHeight = (int) Math.round((double) drawnWidth * height / width);
        } else if (tall * 100 > wide * 101) {
            heldWidth = (int) Math.round((double) drawnHeight * width / height);
        }
        return new int[] {heldWidth, heldHeight};
    }

    /**
     * An arrow in TikTok's LIVE window is about to move {@code pager} to another room (#413).
     * The room pages beside the one shown were set aside with the rest, so everything inside the
     * pager comes back for the next room to slide in, and frames stop setting things aside until
     * {@link #liveRoomSettled} picks the new room's video. The last room's surfaces follow their
     * views again and its videos lose their fit, so nothing of it stays held over the next room or
     * in full screen, and its videos are kept only until the next room's shows (#554). Main
     * thread only. Never throws.
     */
    public static void liveRoomMoving(Activity activity, View pager) {
        try {
            if (activity == null || pager == null || liveWindow.get() != activity) return;
            endPictureWatch();
            arrowAt = SystemClock.uptimeMillis();
            OUTGOING.clear();
            for (WeakReference<View> kept : asideKept) {
                View view = kept.get();
                if (view instanceof TextureView || view instanceof SurfaceView) OUTGOING.put(view, Boolean.TRUE);
            }
            int held = HELD.size();
            int outgoing = OUTGOING.size();
            releaseLiveSurfaces();
            unfitLiveVideos();
            Logger.printDebug(() -> "Picture-in-picture lets the last room go as the LIVE window moves: " + held
                    + " held surface(s) follow their views again, and its " + outgoing
                    + " video(s) stay only until the next room's shows");
            stopKeeping();
            asideKept = Collections.emptyList();
            for (Iterator<SetAside> entries = setAside.iterator(); entries.hasNext(); ) {
                SetAside entry = entries.next();
                View view = entry.view.get();
                if (view != null && !inside(view, pager)) continue;
                if (view != null && view.getVisibility() == View.INVISIBLE) view.setVisibility(entry.visibility);
                entries.remove();
            }
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't let the next LIVE in", failure);
        }
    }

    /**
     * The arrow's room has settled in TikTok's LIVE window: its video is kept alone again, and its
     * surfaces are watched and fit for the window the way the first room's were (#554). Then the
     * next room's video is read until it shows a moving picture; with none {@link #NO_PICTURE_MS}
     * after the arrow the last room's videos go, view and all, and a black cover on top of the
     * window says the room has no picture yet, so it never holds the last room's frozen frame.
     * Never throws.
     */
    public static void liveRoomSettled(Activity activity) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            if (activity == null || liveWindow.get() != activity || !enabled()) return;
            if (!activity.isInPictureInPictureMode() || activity.isFinishing()) return;
            View decor = activity.getWindow().getDecorView();
            keepAsideWhileUp(decor);
            holdLiveSurfaces(decor);
            if (!OUTGOING.isEmpty()) watchForPicture(activity);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't keep the LIVE alone", failure);
        }
    }

    /**
     * An arrow whose room never moved, the end of the list or a refused move: the room shown is
     * the one it was on, kept alone again with nothing to wait for. Never throws.
     */
    public static void liveRoomStayed(Activity activity) {
        if (activity == null || liveWindow.get() != activity) return;
        OUTGOING.clear();
        liveRoomSettled(activity);
    }

    /** The LIVE's activity is going away, window and all. Never throws. */
    public static void liveWindowGone(Activity activity) {
        try {
            if (activity != null && leftLiveWindow.get() == activity) leftLiveWindow = new WeakReference<>(null);
            if (activity == null || liveWindow.get() != activity) return;
            endPictureWatch();
            releaseLiveSurfaces();
            unbackLiveWindow();
            bringBack();
            OUTGOING.clear();
            liveWindow = new WeakReference<>(null);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't let go of the LIVE window", failure);
        }
    }

    @RequiresApi(26)
    private static void watchForPicture(Activity activity) {
        long arrow = arrowAt;
        endPictureWatch();
        int watch = pictureWatch;
        long now = SystemClock.uptimeMillis();
        pictureWatchFrom = arrow > 0 && arrow <= now ? arrow : now;
        arrowAt = 0;
        watchSlowed = false;
        lastReadSaid = null;
        LAST_READ.clear();
        long settled = now - pictureWatchFrom;
        Logger.printDebug(() -> "Picture-in-picture watches the LIVE window for the next room's picture: the room"
                + " settled " + settled + " ms after the arrow, and it looks every " + PICTURE_CHECK_MS
                + " ms and covers the window once " + NO_PICTURE_MS + " ms have passed with none");
        checkPicture(new WeakReference<>(activity), watch, 0, now);
    }

    /**
     * One look at the next room's video, {@code due} when it was asked for: read it, and say there's
     * no picture once the arrow is long enough ago by the clock, however late the look came.
     */
    @RequiresApi(26)
    private static void checkPicture(WeakReference<Activity> owner, int watch, int check, long due) {
        try {
            Activity activity = owner.get();
            if (watch != pictureWatch || activity == null || liveWindow.get() != activity
                    || activity.isFinishing() || !activity.isInPictureInPictureMode()) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            long waited = now - pictureWatchFrom;
            View decor = activity.getWindow().getDecorView();
            List<View> videos = videoViews(decor);
            View incoming = null;
            for (View video : videos) {
                if (!OUTGOING.containsKey(video)) {
                    incoming = video;
                    break;
                }
            }
            if (waited < PICTURE_SLOW_AFTER_MS) {
                View look = incoming;
                int count = videos.size();
                long late = now - due;
                Logger.printDebug(() -> "Picture-in-picture looks for the next room's picture, look " + (check + 1)
                        + ", " + waited + " ms after the arrow and " + late + " ms after it was due: "
                        + (look == null ? "none of the " + count + " video(s) shown is the next room's"
                        : "reads " + describe(look) + ", one of " + count + " video(s) shown"));
            } else if (!watchSlowed) {
                watchSlowed = true;
                Logger.printDebug(() -> "Picture-in-picture still has no picture from the next room " + waited
                        + " ms after the arrow: it looks every " + PICTURE_SLOW_CHECK_MS
                        + " ms now, and logs a read only when it says something new");
            }
            if (incoming != null) {
                pictures.read(incoming, picture -> {
                    if (picture) pictureCame(owner.get(), watch);
                    else noPictureYet(owner.get(), watch);
                });
            } else {
                noPictureYet(activity, watch);
            }
            if (watch != pictureWatch) return;
            long next = waited < PICTURE_SLOW_AFTER_MS ? PICTURE_CHECK_MS : PICTURE_SLOW_CHECK_MS;
            long nextDue = now + next;
            Utils.runOnMainThreadDelayed(() -> checkPicture(owner, watch, check + 1, nextDue), next);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't look for the next room's picture", failure);
        }
    }

    /** A look found no picture from the next room: the window says so once the arrow is long enough ago. */
    private static void noPictureYet(Activity activity, int watch) {
        if (watch != pictureWatch || activity == null || liveWindow.get() != activity || activity.isFinishing()
                || noPicture.get() != null) {
            return;
        }
        if (SystemClock.uptimeMillis() - pictureWatchFrom >= NO_PICTURE_MS) coverLastRoom(activity);
    }

    /** The next room's video moves: the window shows it, without the "no picture yet" line. */
    private static void pictureCame(Activity activity, int watch) {
        if (watch != pictureWatch || activity == null || liveWindow.get() != activity) return;
        pictureWatch++;
        long after = SystemClock.uptimeMillis() - pictureWatchFrom;
        boolean covered = noPicture.get() != null;
        uncover();
        keepAsideWhileUp(activity.getWindow().getDecorView());
        Logger.printDebug(() -> "Picture-in-picture shows the next room's picture in the LIVE window after "
                + after + " ms" + (covered ? ", and takes down its no picture cover" : ""));
        HookStatus.bound(HOOK_FAMILY, "LIVE window showed the next room's picture");
    }

    /**
     * The next room has shown no picture yet: the last room's videos are hidden themselves, which
     * a parent set aside doesn't do for a SurfaceView's frame, and a black {@link NoPictureCover}
     * on top of the window says so. Each video in the window, and what was done to it, is logged:
     * no test can see what Android composes.
     */
    private static void coverLastRoom(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        List<View> found = new ArrayList<>();
        collect(decor, found);
        StringBuilder seen = new StringBuilder();
        for (View video : found) seen.append(seen.length() == 0 ? "" : "; ").append(describe(video));
        StringBuilder hid = new StringBuilder();
        for (View video : new ArrayList<>(OUTGOING.keySet())) {
            if (video == null || video.getVisibility() != View.VISIBLE) continue;
            HIDDEN_OUTGOING.add(new SetAside(video));
            video.setVisibility(View.INVISIBLE);
            hid.append(hid.length() == 0 ? "" : "; ").append(describe(video));
        }
        View content = activity.findViewById(android.R.id.content);
        ViewGroup host = content instanceof ViewGroup ? (ViewGroup) content : (ViewGroup) decor;
        NoPictureCover cover = new NoPictureCover(activity, L10n.t("No picture from this LIVE yet"), pictureWatchFrom);
        host.addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        keepInLiveWindow(cover);
        noPicture = new WeakReference<>(cover);
        long after = SystemClock.uptimeMillis() - pictureWatchFrom;
        String in = idName(host) + " " + host.getWidth() + "x" + host.getHeight() + " as its child "
                + (host.getChildCount() - 1) + " of " + host.getChildCount();
        Logger.printDebug(() -> "Picture-in-picture covers the last room's frame in the LIVE window: the next"
                + " room showed no moving picture " + after + " ms after the arrow, so it hides "
                + (hid.length() == 0 ? "none of the last room's videos, none showing" : "the last room's " + hid)
                + ", and adds its black no picture cover, its own surface set on top of the window and every"
                + " video surface in it, to " + in + ". The window's videos were: "
                + (seen.length() == 0 ? "none" : seen));
        HookStatus.bound(HOOK_FAMILY, "LIVE window said the next room has no picture yet");
    }

    /** Takes down the "no picture yet" cover. */
    private static void uncover() {
        View cover = noPicture.get();
        noPicture = new WeakReference<>(null);
        if (cover == null) return;
        OWN_LIVE_VIEWS.remove(cover);
        if (cover.getParent() instanceof ViewGroup) ((ViewGroup) cover.getParent()).removeView(cover);
    }

    /**
     * A video view as the log names it: kind, id, size, visibility, and for a SurfaceView whether it
     * has a surface and a player layer under it. Android has no way to ask a SurfaceView's layer
     * order, so that's left out.
     */
    static String describe(View view) {
        int visibility = view.getVisibility();
        StringBuilder said = new StringBuilder(view.getClass().getSimpleName()).append(' ').append(idName(view))
                .append(' ').append(view.getWidth()).append('x').append(view.getHeight())
                .append(visibility == View.VISIBLE ? " visible" : visibility == View.INVISIBLE ? " invisible" : " gone")
                .append(view.isShown() ? " shown" : " not shown");
        if (OUTGOING.containsKey(view)) said.append(" (the last room's)");
        if (view instanceof SurfaceView) {
            android.view.Surface surface = ((SurfaceView) view).getHolder().getSurface();
            said.append(surface != null && surface.isValid() ? ", surface valid" : ", no surface");
            PlayerLayers.Layer layer = PlayerLayers.under((SurfaceView) view);
            said.append(layer != null ? ", player layer " + layer.width + "x" + layer.height : ", no player layer");
        }
        return said.toString();
    }

    private static String idName(View view) {
        int id = view.getId();
        if (id == View.NO_ID) return "(no id)";
        try {
            return "#" + view.getResources().getResourceEntryName(id);
        } catch (RuntimeException unnamed) {
            return "#" + Integer.toHexString(id);
        }
    }

    /** Drops the watch, the line and the last room's videos it hid, which TikTok gets back as they were. */
    private static void endPictureWatch() {
        pictureWatch++;
        uncover();
        for (SetAside entry : HIDDEN_OUTGOING) {
            View view = entry.view.get();
            if (view != null && view.getVisibility() == View.INVISIBLE) view.setVisibility(entry.visibility);
        }
        HIDDEN_OUTGOING.clear();
        LAST_READ.clear();
    }

    /**
     * Reads a few pixels of {@code video}'s picture and answers yes once they differ from the
     * last read: a frozen frame, or a surface with nothing drawn, never does. A LIVE drawn into a
     * player layer under its SurfaceView is read from that layer.
     */
    private static void readPicture(View video, Picture answer) {
        long asked = SystemClock.uptimeMillis();
        try {
            android.graphics.Bitmap read = android.graphics.Bitmap.createBitmap(READ_SIZE, READ_SIZE,
                    android.graphics.Bitmap.Config.ARGB_8888);
            if (video instanceof TextureView) {
                TextureView texture = (TextureView) video;
                boolean drawn = texture.isAvailable() && texture.getBitmap(read) != null;
                String outcome = drawn ? change(video, read) : "no frame drawn yet";
                sayRead(video, "its texture", outcome, asked);
                answer.shows(MOVED.equals(outcome));
                return;
            }
            if (!(video instanceof SurfaceView) || Build.VERSION.SDK_INT < 24) {
                sayRead(video, "nothing", "not a video this can read", asked);
                answer.shows(false);
                return;
            }
            PlayerLayers.Layer layer = PlayerLayers.under((SurfaceView) video);
            android.view.Surface surface = layer != null ? layer.surface : ((SurfaceView) video).getHolder().getSurface();
            String from = layer != null ? "its player layer " + layer.width + "x" + layer.height : "its own surface";
            if (surface == null || !surface.isValid()) {
                sayRead(video, from, "no surface to read", asked);
                answer.shows(false);
                return;
            }
            android.view.PixelCopy.request(surface, read, result -> {
                String outcome = result == android.view.PixelCopy.SUCCESS ? change(video, read) : copyFailed(result);
                sayRead(video, from, outcome, asked);
                answer.shows(MOVED.equals(outcome));
            }, new android.os.Handler(android.os.Looper.getMainLooper()));
        } catch (RuntimeException gone) {
            // PixelCopy turns down a surface that went away meanwhile.
            sayRead(video, "its surface", "turned down: " + gone, asked);
            answer.shows(false);
        }
    }

    private static final String MOVED = "a picture that moved since the last read";

    /** What a read of {@code video} found, the read kept for the next. Only {@link #MOVED} is a picture. */
    private static String change(View video, android.graphics.Bitmap read) {
        int[] pixels = new int[READ_SIZE * READ_SIZE];
        read.getPixels(pixels, 0, READ_SIZE, 0, 0, READ_SIZE, READ_SIZE);
        int[] last = LAST_READ.put(video, pixels);
        if (last == null) return "a first frame, to compare the next read with";
        return Arrays.equals(last, pixels) ? "the same frame as the last read" : MOVED;
    }

    /** PixelCopy's answer when it copied nothing. */
    private static String copyFailed(int result) {
        switch (result) {
            case 2: // PixelCopy.ERROR_TIMEOUT
                return "nothing, the copy timed out";
            case 3: // PixelCopy.ERROR_SOURCE_NO_DATA
                return "nothing, no frame was ever queued to it";
            case 4: // PixelCopy.ERROR_SOURCE_INVALID
                return "nothing, the surface is gone";
            default:
                return "nothing, the copy failed with " + result;
        }
    }

    /**
     * Logs one read of the next room's video, how long it took and what it found: each read for
     * the watch's first {@link #PICTURE_SLOW_AFTER_MS}, and after that only one that found
     * something new.
     */
    private static void sayRead(View video, String from, String outcome, long asked) {
        long took = SystemClock.uptimeMillis() - asked;
        long since = asked - pictureWatchFrom;
        String said = from + outcome;
        if (since >= PICTURE_SLOW_AFTER_MS && said.equals(lastReadSaid)) return;
        lastReadSaid = said;
        Logger.printDebug(() -> "Picture-in-picture read " + describe(video) + " from " + from + " " + since
                + " ms after the arrow and found " + outcome + " (" + took + " ms)");
    }

    /**
     * Keeps {@code view}, one of Hushfeed's own lines over a LIVE, in TikTok's LIVE window beside
     * the video while it's shown (#554). Main thread only.
     */
    public static void keepInLiveWindow(View view) {
        if (view != null) OWN_LIVE_VIEWS.put(view, Boolean.TRUE);
    }

    private static boolean inside(View view, View ancestor) {
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent == ancestor) return true;
        }
        return false;
    }

    /** A window the reader makes bigger or smaller gets the buttons that fit it now. */
    private static final View.OnLayoutChangeListener RESIZED =
            (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left != oldRight - oldLeft) view.post(PictureInPicture::onResized);
            };

    private static void onResized() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            refit();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't fit its buttons", failure);
        }
    }

    @RequiresApi(26)
    private static void refit() {
        Activity activity = opened.get();
        if (activity == null || !activity.isInPictureInPictureMode()) return;
        activity.setPictureInPictureParams(params(activity,
                videoView(activity.getWindow().getDecorView()), !readerPaused));
    }

    /**
     * Closing the window, rather than growing it back into TikTok, stops the video the way leaving
     * TikTok does, since the window started it again after TikTok's own pause. Keep playing in the
     * background asks for the opposite, so with it on the video plays on.
     */
    private static void stopIfClosed(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.hasWindowFocus()) return;
        if (SettingsStatus.backgroundPlayEnabled && Settings.BACKGROUND_PLAY.get()) return;
        if (Boolean.TRUE.equals(SessionPlaybackHold.currentPlaying())) {
            SessionPlaybackHold.setCurrentPlaying(false);
        }
    }

    /**
     * Starts the video again when TikTok stopped it as the window opened, unless the reader paused
     * it. After an arrow, the video the player has moved to is the one it starts.
     */
    @RequiresApi(26)
    private static void keepPlaying(Activity activity) {
        if (activity == null || opened.get() != activity || readerPaused) return;
        if (!activity.isInPictureInPictureMode()) return;
        Object post = SessionPlaybackHold.followCurrentPlayer();
        Boolean playing = SessionPlaybackHold.currentPlaying();
        Logger.printDebug(() -> "Picture-in-picture keep playing: playing " + playing + ", "
                + ParkedPlay.describe(SessionPlaybackHold.currentController(), post));
        if (Boolean.FALSE.equals(playing)) {
            SessionPlaybackHold.setCurrentPlaying(true);
        }
    }

    /** The window's play or pause button. */
    static void onToggle() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            flip();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't update its button", failure);
        }
    }

    @RequiresApi(26)
    private static void flip() {
        Activity activity = opened.get();
        if (activity == null) return;
        boolean play = !Boolean.TRUE.equals(SessionPlaybackHold.currentPlaying());
        if (!SessionPlaybackHold.setCurrentPlaying(play)) return;
        readerPaused = !play;
        activity.setPictureInPictureParams(params(activity, videoView(activity.getWindow().getDecorView()), play));
    }

    /** The window's previous or next arrow: -1 or 1. */
    static void onMove(int direction) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            move(direction);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't move to another video", failure);
        }
    }

    /**
     * Moves TikTok's pager one video up or down, the way a swipe would, so TikTok picks and plays
     * the next video itself, stepping over LIVE previews the pager's list shows on the way. What
     * was set aside comes back first, since the video slides in from a cell beside this one, and
     * once the pager has settled the new video is kept alone again.
     *
     * <p>The player is told its pager is at rest first, so a scroll flag the window's resize left
     * up doesn't park the new video's play ({@link ParkedPlay}).
     */
    @RequiresApi(26)
    private static void move(int direction) {
        Activity activity = opened.get();
        if (activity == null || !activity.isInPictureInPictureMode()) return;
        View pager = pagerOf(videoView(activity.getWindow().getDecorView()));
        if (!canMove(pager, direction)) return;
        Object position = Reflect.invoke(pager, "getCurrentItem");
        if (!(position instanceof Integer) || (Integer) position < 0) return;
        int from = (Integer) position;
        int page = landing(pager, from, direction);
        Object controller = SessionPlaybackHold.currentController();
        Logger.printDebug(() -> "Picture-in-picture move " + from + " -> " + page + ": "
                + ParkedPlay.describe(controller, SessionPlaybackHold.currentPlayingAweme()));
        if (Boolean.TRUE.equals(ParkedPlay.holding(controller))) ParkedPlay.release(controller);
        bringBack();
        if (!turn(pager, page)) {
            keepAsideWhileUp(activity.getWindow().getDecorView());
            return;
        }
        readerPaused = false;
        settle(new WeakReference<>(activity), SETTLE_CHECKS, direction, LIVE_SKIPS);
    }

    /**
     * The page an arrow lands on, read off the pager's list: the next one that way, or the first
     * after it that isn't a LIVE preview. Without a readable list, the next one, and the LIVE is
     * stepped over once the pager settles.
     */
    private static int landing(View pager, int from, int direction) {
        Object adapter = Reflect.invoke(pager, "getAdapter");
        if (adapter == null) return from + direction;
        try {
            // Made accessible: the adapter's own class need not be public.
            Method count = adapter.getClass().getMethod("getCount");
            Method item = adapter.getClass().getMethod("getItem", int.class);
            count.setAccessible(true);
            item.setAccessible(true);
            int size = (Integer) count.invoke(adapter);
            return landing(from, direction, size, at -> isLive(item.invoke(adapter, at)), LIVE_SKIPS);
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            return from + direction;
        }
    }

    /** Whether the post on a page of the pager's list is a LIVE preview. */
    interface PageCheck {
        boolean live(int page) throws ReflectiveOperationException;
    }

    /**
     * The first page past {@code from} in {@code direction}, among the next {@code skips} + 1 of
     * the {@code count} pages, that isn't a LIVE, or the very next page when they all are (the
     * arrow still moves, and the window shows what TikTok does with it).
     */
    static int landing(int from, int direction, int count, PageCheck live, int skips)
            throws ReflectiveOperationException {
        int next = from + direction;
        for (int page = next, step = 0; step <= skips && page >= 0 && page < count; step++, page += direction) {
            if (!live.live(page)) return page;
        }
        return next;
    }

    /** Sets TikTok's pager to a page. The native pager clamps to its adapter and runs its own selection callbacks. */
    private static boolean turn(View pager, int page) {
        try {
            pager.getClass().getMethod("setCurrentItem", int.class).invoke(pager, page);
            return true;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            Logger.printException(() -> "Picture-in-picture couldn't move the pager", failure);
            return false;
        }
    }

    /**
     * Once the pager stops, the player's new video becomes the one the window plays, a LIVE is
     * stepped over the same way, and the video is kept alone and started again.
     */
    @RequiresApi(26)
    private static void settle(WeakReference<Activity> owner, int checksLeft, int direction, int skipsLeft) {
        Utils.runOnMainThreadDelayed(() -> {
            Activity activity = owner.get();
            if (activity == null || opened.get() != activity || !activity.isInPictureInPictureMode()) return;
            View decor = activity.getWindow().getDecorView();
            View pager = pagerOf(videoView(decor));
            if (pager != null && !idle(pager) && checksLeft > 1) {
                settle(owner, checksLeft - 1, direction, skipsLeft);
                return;
            }
            Object post = SessionPlaybackHold.followCurrentPlayer();
            if (skipsLeft > 0 && isLive(post) && canMove(pager, direction)) {
                Object position = Reflect.invoke(pager, "getCurrentItem");
                if (position instanceof Integer && turn(pager, (Integer) position + direction)) {
                    settle(owner, SETTLE_CHECKS, direction, skipsLeft - 1);
                    return;
                }
            }
            Object controller = SessionPlaybackHold.currentController();
            Boolean playing = SessionPlaybackHold.currentPlaying();
            Logger.printDebug(() -> "Picture-in-picture settled on " + Reflect.invoke(pager, "getCurrentItem")
                    + " (rest " + (pager == null || idle(pager)) + "): playing " + playing + ", "
                    + ParkedPlay.describe(controller, post));
            // The slide is over: a play TikTok parked for its end starts now if it hasn't.
            if (!Boolean.TRUE.equals(playing)) ParkedPlay.release(controller);
            keepAsideWhileUp(decor);
            activity.setPictureInPictureParams(params(activity, videoView(decor), true));
            for (long delay : RESUME_CHECKS_MS) {
                Utils.runOnMainThreadDelayed(() -> keepPlaying(owner.get()), delay);
            }
        }, SETTLE_CHECK_MS);
    }

    /** The pager the video sits in: its nearest parent that is TikTok's vertical pager, or null. */
    static View pagerOf(View video) {
        ViewParent parent = video == null ? null : video.getParent();
        while (parent instanceof View) {
            for (Class<?> type = parent.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                if (PAGER.equals(type.getName())) return (View) parent;
            }
            parent = parent.getParent();
        }
        return null;
    }

    /**
     * Whether an arrow can move the pager now: it has a video that way and isn't mid-slide, and
     * no hold is keeping the reader on this video (the session budget's lock, or a link opened alone).
     */
    static boolean canMove(View pager, int direction) {
        if (pager == null || !idle(pager) || !pager.canScrollVertically(direction)) return false;
        return !SessionBudget.isLocked() && !FeedLock.linkVideoAlone();
    }

    private static boolean idle(View pager) {
        return Integer.valueOf(0).equals(Reflect.invoke(pager, "getScrollState"));
    }

    private static boolean isLive(Object post) {
        if (!(post instanceof Aweme)) return false;
        try {
            return LiveFilter.isLive((Aweme) post);
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    /**
     * The video on screen: the largest TextureView or SurfaceView showing, which is what TikTok's
     * player draws into. Neighbouring cells sit off screen and show nothing.
     */
    public static View videoView(View root) {
        List<View> shown = videoViews(root);
        return shown.isEmpty() ? null : shown.get(0);
    }

    /**
     * Every TextureView and SurfaceView showing, the largest first, and in tree order where two are
     * the same size. The largest isn't always the one with a frame to read, so the Long press frame
     * save reads down this list. The LIVE window's {@link NoPictureCover} is never one.
     */
    public static List<View> videoViews(View root) {
        List<View> found = new ArrayList<>();
        collect(root, found);
        List<View> shown = new ArrayList<>();
        List<Long> areas = new ArrayList<>();
        Rect bounds = new Rect();
        for (View view : found) {
            if (!view.isShown() || !view.getGlobalVisibleRect(bounds)) continue;
            long area = (long) bounds.width() * bounds.height();
            if (area <= 0) continue;
            int at = 0;
            while (at < areas.size() && areas.get(at) >= area) at++;
            shown.add(at, view);
            areas.add(at, area);
        }
        return shown;
    }

    private static void collect(View view, List<View> found) {
        // The window's own cover holds a surface that's never a video.
        if (view == null || view instanceof NoPictureCover) return;
        if (view instanceof TextureView || view instanceof SurfaceView) found.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), found);
        }
    }

    /**
     * Sets aside every view showing beside the video and its parents, up to the window: the
     * captions, the right column, the tabs and the neighbouring cells. Each keeps what it was, and
     * {@link #bringBack} restores only those TikTok left alone meanwhile. In TikTok's LIVE window
     * the room's videos and Hushfeed's LIVE lines stay ({@link #liveKept}).
     */
    static void setAside(View root) {
        List<View> kept = keptIn(root);
        if (kept.isEmpty()) return;
        List<WeakReference<View>> held = new ArrayList<>(kept.size());
        for (View view : kept) held.add(new WeakReference<>(view));
        asideKept = held;
        asideRoot = new WeakReference<>(root);
        hideBeside(kept, root);
    }

    private static List<View> keptIn(View root) {
        List<View> videos = videoViews(root);
        if (videos.isEmpty()) return videos;
        if (liveWindow.get() == null) {
            List<View> video = new ArrayList<>(1);
            video.add(videos.get(0));
            return video;
        }
        List<View> kept = roomVideos(videos);
        addOwnLiveViews(kept, root);
        return kept;
    }

    /**
     * The room's videos to keep in TikTok's LIVE window ({@link #liveKept}), less the last room's
     * after an arrow once another shows (#554). Only the last room's showing, they stay.
     */
    private static List<View> roomVideos(List<View> videos) {
        List<View> kept = liveKept(videos);
        if (OUTGOING.isEmpty()) return kept;
        List<View> next = new ArrayList<>(kept.size());
        for (View video : kept) {
            if (!OUTGOING.containsKey(video)) next.add(video);
        }
        return next.isEmpty() ? kept : next;
    }

    /** Whether {@code kept} holds the last room's video while the next room's shows in {@code root}. */
    private static boolean nextRoomShows(List<View> kept, View root) {
        if (OUTGOING.isEmpty()) return false;
        boolean last = false;
        for (View view : kept) last |= OUTGOING.containsKey(view);
        if (!last) return false;
        List<View> now = roomVideos(videoViews(root));
        return !now.isEmpty() && !OUTGOING.containsKey(now.get(0));
    }

    /**
     * The room's videos in TikTok's LIVE window, largest first: every one at least a
     * {@link #LIVE_VIDEO_SHARE}th of the largest's size on screen. A small one is a preview.
     */
    static List<View> liveKept(List<View> videos) {
        List<View> kept = new ArrayList<>();
        if (videos.isEmpty()) return kept;
        long largest = shownArea(videos.get(0));
        for (View video : videos) {
            if (shownArea(video) * LIVE_VIDEO_SHARE >= largest) kept.add(video);
        }
        return kept;
    }

    private static long shownArea(View view) {
        Rect bounds = new Rect();
        return view.getGlobalVisibleRect(bounds) ? (long) bounds.width() * bounds.height() : 0;
    }

    private static void addOwnLiveViews(List<View> kept, View root) {
        for (View own : new ArrayList<>(OWN_LIVE_VIEWS.keySet())) {
            if (own != null && own.getVisibility() == View.VISIBLE && own.isAttachedToWindow()
                    && own.getRootView() == root.getRootView() && !kept.contains(own)) {
                kept.add(own);
            }
        }
    }

    /**
     * Keeps the video alone until {@link #bringBack}. TikTok shows the cell's caption, right
     * column and search bar again after the window opens, so on 47.1.4 they sat in the small
     * window over the video (S22, 2026-10-08). Every frame sets aside again whatever TikTok has
     * shown beside the video since. The frame still draws: a skipped one could hold a
     * TextureView's video still if TikTok shows a view on every layout.
     */
    static void keepAsideWhileUp(View root) {
        stopKeeping();
        asideKept = Collections.emptyList();
        setAside(root);
        if (asideKept.isEmpty()) return;
        root.getViewTreeObserver().addOnPreDrawListener(KEEP_ASIDE);
        keptOn = new WeakReference<>(root);
    }

    private static final ViewTreeObserver.OnPreDrawListener KEEP_ASIDE = () -> {
        View root = asideRoot.get();
        if (root == null) return true;
        List<View> kept = new ArrayList<>(asideKept.size());
        boolean gone = false;
        for (WeakReference<View> held : asideKept) {
            View view = held.get();
            if (view != null && view.isAttachedToWindow()) kept.add(view);
            else gone = true;
        }
        if (liveWindow.get() != null) {
            if (!gone && nextRoomShows(kept, root)) {
                // The next room's page came in after the arrow's room settled (#554).
                Logger.printDebug(() -> "Picture-in-picture keeps the next room's video in the LIVE window"
                        + " and sets the last room's aside");
                HookStatus.bound(HOOK_FAMILY, "LIVE window moved to the next room's video");
                gone = true;
            }
            if (gone || kept.isEmpty()) {
                // TikTok swapped the room's player: everything comes back and the new one is
                // kept, once it shows.
                restore();
                asideKept = Collections.emptyList();
                setAside(root);
                return true;
            }
            addOwnLiveViews(kept, root);
        }
        if (!kept.isEmpty()) hideBeside(kept, root);
        return true;
    };

    /**
     * Sets aside what shows beside the kept views and their parents. A parent set aside earlier
     * that holds a kept view now, a Hushfeed LIVE line shown after the window opened say, comes
     * back, and what's beside it goes instead.
     */
    private static void hideBeside(List<View> kept, View root) {
        Set<View> chain = Collections.newSetFromMap(new IdentityHashMap<>());
        for (View view : kept) {
            View at = view;
            while (chain.add(at) && at != root && at.getParent() instanceof View) at = (View) at.getParent();
        }
        for (View member : chain) {
            if (member == root || !(member.getParent() instanceof ViewGroup)) continue;
            if (member.getVisibility() == View.INVISIBLE) bringBackOne(member);
            ViewGroup group = (ViewGroup) member.getParent();
            for (int i = 0; i < group.getChildCount(); i++) {
                View sibling = group.getChildAt(i);
                if (chain.contains(sibling) || sibling.getVisibility() != View.VISIBLE) continue;
                if (!isSetAside(sibling)) setAside.add(new SetAside(sibling));
                sibling.setVisibility(View.INVISIBLE);
            }
        }
    }

    private static boolean isSetAside(View view) {
        for (SetAside entry : setAside) {
            if (entry.view.get() == view) return true;
        }
        return false;
    }

    private static void bringBackOne(View view) {
        for (Iterator<SetAside> entries = setAside.iterator(); entries.hasNext(); ) {
            SetAside entry = entries.next();
            if (entry.view.get() != view) continue;
            view.setVisibility(entry.visibility);
            entries.remove();
            return;
        }
    }

    private static void stopKeeping() {
        View root = keptOn.get();
        if (root != null && root.getViewTreeObserver().isAlive()) {
            root.getViewTreeObserver().removeOnPreDrawListener(KEEP_ASIDE);
        }
        keptOn = new WeakReference<>(null);
    }

    static void bringBack() {
        stopKeeping();
        asideKept = Collections.emptyList();
        asideRoot = new WeakReference<>(null);
        restore();
    }

    private static void restore() {
        for (SetAside entry : setAside) {
            View view = entry.view.get();
            if (view != null && view.getVisibility() == View.INVISIBLE) view.setVisibility(entry.visibility);
        }
        setAside.clear();
    }

    /** The window's shape: the video's own, held to what Android takes, or null when unknown. */
    static Rational shape(int width, int height) {
        if (width <= 0 || height <= 0) return null;
        Rational shape = new Rational(width, height);
        if (shape.compareTo(NARROWEST) < 0) return NARROWEST;
        if (shape.compareTo(WIDEST) > 0) return WIDEST;
        return shape;
    }

    /** The post's own video size, read off the player's current post, else the view the video draws into. */
    private static Rational videoShape(View video) {
        Object post = SessionPlaybackHold.currentPlayingAweme();
        Object model = post == null ? null : Reflect.invoke(post, "getVideo");
        Object width = model == null ? null : Reflect.invoke(model, "getWidth");
        Object height = model == null ? null : Reflect.invoke(model, "getHeight");
        if (width instanceof Integer && height instanceof Integer) {
            Rational shape = shape((Integer) width, (Integer) height);
            if (shape != null) return shape;
        }
        return video == null ? null : shape(video.getWidth(), video.getHeight());
    }

    @RequiresApi(26)
    private static PictureInPictureParams params(Activity activity, View video, boolean playing) {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        Rational shape = videoShape(video);
        if (shape != null) builder.setAspectRatio(shape);
        View pager = pagerOf(video);
        int room = room(activity);
        previousInMenu = previousInMenu(pager != null, room);
        nextInMenu = nextInMenu(pager != null, room);
        builder.setActions(actions(activity, playing, pager != null,
                canMove(pager, -1), canMove(pager, 1), room));
        return builder.build();
    }

    /**
     * How many buttons the window shows whole: as many as Android allows (one when it won't say),
     * and in a window that's up, no more than its width holds, counted upright ({@link #uprightWidth}).
     */
    @RequiresApi(26)
    private static int room(Activity activity) {
        int most;
        try {
            most = activity.getMaxNumPictureInPictureActions();
        } catch (RuntimeException unknown) {
            return 1;
        }
        if (!activity.isInPictureInPictureMode()) return most;
        float density = activity.getResources().getDisplayMetrics().density;
        int width = uprightWidth(activity.getWindow().getDecorView());
        return room(most, density > 0 ? width / density : 0);
    }

    /** {@code most} buttons, or two in a window narrower than three need; a width of 0 is unknown. */
    public static int room(int most, float widthDp) {
        if (widthDp <= 0 || widthDp >= THREE_BUTTONS_DP) return most;
        return Math.min(most, 2);
    }

    /**
     * The window's buttons: play or pause, between the previous and next arrows when the video
     * sits in a pager and the window has room for three. With room for two, play or pause and the
     * next arrow, since moving on is what a feed is for. An arrow with no video its way, or held
     * by a lock, shows dimmed and does nothing, so the buttons don't shift between videos.
     *
     * <p>With the menu switch on (#413), the menu button takes Previous's place in a window of
     * three, which the menu then carries, and comes after Next where Android allows a fourth.
     * Beside play or pause alone it's the second button. A window with room for two, a feed
     * video's default 110dp one on a 360dp phone, gets the menu and play or pause, and the menu
     * carries Previous and Next. Never three there: from Android 12 a tap on a window narrower
     * than its buttons need (48dp each) grows it to fit them, and Android grows it from the 16:9
     * size it keeps as the window's normal one, so a tall video's window turned sideways over the
     * screen (#413). With the menu off, play or pause and Next.
     */
    @RequiresApi(26)
    static List<RemoteAction> actions(Context context, boolean playing, boolean arrows,
                                      boolean back, boolean forward, int room) {
        String label = playing ? L10n.t("Pause") : L10n.t("Play");
        RemoteAction toggle = action(context, ACTION_TOGGLE, 0,
                playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, label);
        boolean menu = menuWanted();
        if (!arrows || room < 2) {
            if (!menu || room < 2) return Collections.singletonList(toggle);
            List<RemoteAction> two = new ArrayList<>(2);
            two.add(toggle);
            two.add(menuAction(context));
            return two;
        }
        RemoteAction next = action(context, ACTION_NEXT, 2,
                android.R.drawable.ic_media_next, L10n.t("Next video"));
        next.setEnabled(forward);
        if (room < ROOM_FOR_ARROWS) {
            List<RemoteAction> two = new ArrayList<>(2);
            if (menu) {
                two.add(menuAction(context));
                two.add(toggle);
            } else {
                two.add(toggle);
                two.add(next);
            }
            return two;
        }
        List<RemoteAction> all = new ArrayList<>(ROOM_FOR_ARROWS + 1);
        if (previousInMenu(arrows, room)) {
            all.add(menuAction(context));
        } else {
            RemoteAction previous = action(context, ACTION_PREVIOUS, 1,
                    android.R.drawable.ic_media_previous, L10n.t("Previous video"));
            previous.setEnabled(back);
            all.add(previous);
        }
        all.add(toggle);
        all.add(next);
        if (menu && room > ROOM_FOR_ARROWS) all.add(menuAction(context));
        return all;
    }

    @RequiresApi(26)
    private static RemoteAction action(Context context, String name, int code, int icon, String label) {
        return new RemoteAction(Icon.createWithResource("android", icon), label, label, pending(context, name, code));
    }

    @RequiresApi(26)
    private static RemoteAction menuAction(Context context) {
        String label = L10n.t("Metra menu");
        return new RemoteAction(LivePipRecord.menuIcon(), label, label, pending(context, ACTION_MENU, 3));
    }

    private static PendingIntent pending(Context context, String name, int code) {
        Intent intent = new Intent(name).setPackage(context.getPackageName()).putExtra(EXTRA_TOKEN, TOKEN);
        return PendingIntent.getBroadcast(context, code, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * The window's menu button: Hushfeed's menu for the video playing there, in a task of its
     * own so the window stays up and keeps playing (#413).
     */
    static void onMenu() {
        Activity activity = opened.get();
        Context context = activity != null ? activity.getApplicationContext() : Utils.getContext();
        if (context == null) return;
        try {
            context.startActivity(LiveWindowMenuActivity.feedIntent(context));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open the menu for the small window", failure);
        }
    }

    private static void listen(Activity activity) {
        if (toggle != null) return;
        toggle = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!fromTheButton(intent)) return;
                String action = intent.getAction();
                if (ACTION_PREVIOUS.equals(action)) onMove(-1);
                else if (ACTION_NEXT.equals(action)) onMove(1);
                else if (ACTION_MENU.equals(action)) onMenu();
                else onToggle();
            }
        };
        Context app = activity.getApplicationContext();
        IntentFilter filter = new IntentFilter(ACTION_TOGGLE);
        filter.addAction(ACTION_PREVIOUS);
        filter.addAction(ACTION_NEXT);
        filter.addAction(ACTION_MENU);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(toggle, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(toggle, filter);
        }
    }

    static boolean fromTheButton(Intent intent) {
        try {
            return intent != null && TOKEN.equals(intent.getStringExtra(EXTRA_TOKEN));
        } catch (RuntimeException unreadable) {
            // Another app's extras can name a class this process can't unparcel.
            return false;
        }
    }

    private static void stopListening(Activity activity) {
        if (toggle == null) return;
        try {
            activity.getApplicationContext().unregisterReceiver(toggle);
        } catch (IllegalArgumentException alreadyGone) {
            // Nothing left to unregister.
        }
        toggle = null;
    }
}
