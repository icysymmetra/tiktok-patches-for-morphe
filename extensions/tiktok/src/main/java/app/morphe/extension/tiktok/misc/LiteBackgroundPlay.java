/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.misc;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Keep playing in the background on TikTok Lite (#611).
 *
 * <p>Lite has none of TikTok's background play: no {@code background_play_enable} gate, no
 * background session for feed videos and no background play row in its long-press menu. Its one
 * background player, mediabox's BgPlayService, plays saved offline audio. What stops a feed video
 * is the feed itself: Lite's feed fragments pause their player whenever they pause, and a
 * fragment pauses both when Lite's screen leaves the front and when another of Lite's screens
 * covers it.
 *
 * <p>The patch hands each of those pauses here. A pause asked while one of Lite's screens is in
 * front goes through at once, the way it always did. One asked while none is, which only happens
 * as Lite's screen is going, is held until it's clear where that screen went: when another of
 * Lite's screens comes up next, the pause goes through then. When the screen stops with none of
 * Lite's in front, Lite has left the screen, so the video keeps playing and Hushfeed's media
 * notification takes over, with Pause, Play and Close. Lite's feed player starts a video over
 * when it ends, so in Lite a video that ends in the background starts over without the separate
 * Replay switch TikTok needs.
 */
public final class LiteBackgroundPlay {
    /** What the background play needs from Lite and the phone, which tests stand in for. */
    interface Host {
        /** Lite's own pause of the feed's player. */
        void pause(Object player);

        /** Lite's own resume of the feed's player. */
        void resume(Object player);

        /** Shows or updates the notification, playing or paused. */
        void show(boolean playing);

        /** Takes the notification away. */
        void hide();
    }

    static Host host = new Host() {
        @Override public void pause(Object player) {
            pausePlayer(player);
        }

        @Override public void resume(Object player) {
            resumePlayer(player);
        }

        @Override public void show(boolean playing) {
            Context context = Utils.getContext();
            if (context != null) LiteBackgroundPlayService.show(context, playing);
        }

        @Override public void hide() {
            Context context = Utils.getContext();
            if (context != null) LiteBackgroundPlayService.hide(context);
        }
    };

    /** Lite's screens that are in front right now. */
    private static final Set<Activity> IN_FRONT = Collections.newSetFromMap(new WeakHashMap<>());
    private static WeakReference<Application> followed = new WeakReference<>(null);
    /** The screen that last left the front. */
    private static WeakReference<Activity> lastPaused = new WeakReference<>(null);

    /** The player whose pause was held as a screen left the front, and that screen. */
    static Object held;
    private static WeakReference<Activity> heldFrom = new WeakReference<>(null);

    /** The player playing on with none of Lite's screens showing, and the screen it came from. */
    static Object away;
    private static WeakReference<Activity> awayFrom = new WeakReference<>(null);
    /** Whether the player out of sight is playing, rather than paused from the notification. */
    static boolean awayPlaying;

    private static final Application.ActivityLifecycleCallbacks CALLBACKS = new Application.ActivityLifecycleCallbacks() {
        @Override public void onActivityCreated(Activity activity, Bundle state) { }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityResumed(Activity activity) {
            try {
                resumed(activity);
            } catch (Throwable error) {
                Logger.printException(() -> "Lite background play: could not follow a screen coming up", error);
            }
        }
        // Before the screen's own onPause on Android 10 and later, so a pause Lite asks for ahead
        // of its call to super.onPause still finds the screen gone from the front.
        @Override public void onActivityPrePaused(Activity activity) { paused(activity); }
        @Override public void onActivityPaused(Activity activity) { paused(activity); }
        @Override public void onActivityStopped(Activity activity) {
            try {
                stopped(activity);
            } catch (Throwable error) {
                Logger.printException(() -> "Lite background play: could not follow a screen stopping", error);
            }
        }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) {
            try {
                destroyed(activity);
            } catch (Throwable error) {
                Logger.printException(() -> "Lite background play: could not follow a screen closing", error);
            }
        }
    };

    private LiteBackgroundPlay() {}

    /**
     * From the patched onCreate of Lite's main screen, before Lite's own onCreate, so that screen
     * is followed from its first resume on.
     */
    public static void follow(Activity activity) {
        try {
            if (activity != null) followApp(activity.getApplication());
        } catch (Throwable error) {
            Logger.printException(() -> "Could not follow TikTok Lite's screens", error);
        }
    }

    /** Follows the app's screens once. Whether this call is the one that started it. */
    static boolean followApp(Application application) {
        if (application == null || followed.get() == application) return false;
        followed = new WeakReference<>(application);
        application.registerActivityLifecycleCallbacks(CALLBACKS);
        return true;
    }

    /**
     * Lite's feed asks its player to pause (#611). The patch calls this in place of each pause in
     * Lite's two feed fragments, so with the switch off, while Hushfeed is paused, or with one of
     * Lite's screens in front, the player pauses here exactly as it did before.
     */
    public static void pause(Object player) {
        if (player == null) return;
        boolean holds;
        try {
            // Followed only from now on: what was in front before isn't known, so this pause goes through.
            boolean startedNow = !following() && followFromContext();
            holds = !startedNow && keepsPlaying();
            if (holds && player != away) {
                held = player;
                heldFrom = new WeakReference<>(lastPaused.get());
            }
        } catch (Throwable error) {
            Logger.printException(() -> "Could not keep TikTok Lite's video playing", error);
            holds = false;
        }
        if (!holds) host.pause(player);
    }

    private static boolean followFromContext() {
        Context context = Utils.getContext();
        Context application = context == null ? null : context.getApplicationContext();
        return application instanceof Application && followApp((Application) application);
    }

    static boolean following() {
        return followed.get() != null;
    }

    /** Whether a pause asked now is held: the switch is on and none of Lite's screens is in front. */
    static boolean keepsPlaying() {
        return Settings.BACKGROUND_PLAY.get() && IN_FRONT.isEmpty();
    }

    static void resumed(Activity activity) {
        IN_FRONT.add(activity);
        Object pending = held;
        if (pending != null) {
            boolean same = heldFrom.get() == activity;
            held = null;
            heldFrom = new WeakReference<>(null);
            // The same screen back before it stopped: Lite's feed carries on from where it is.
            if (!same) {
                host.pause(pending);
                Logger.printInfo(() -> "Lite background play: another screen opened, so the video paused");
            }
        }
        Object playing = away;
        if (playing != null) {
            boolean same = awayFrom.get() == activity;
            away = null;
            awayFrom = new WeakReference<>(null);
            host.hide();
            // Back on another screen: the feed under it stays paused, as it would have.
            if (!same && awayPlaying) host.pause(playing);
            Logger.printInfo(() -> "Lite background play: back in TikTok Lite, notification closed");
        }
    }

    static void paused(Activity activity) {
        IN_FRONT.remove(activity);
        lastPaused = new WeakReference<>(activity);
    }

    static void stopped(Activity activity) {
        Object pending = held;
        if (pending == null || !IN_FRONT.isEmpty()) return;
        held = null;
        heldFrom = new WeakReference<>(null);
        // A screen that stops only to be built again (a rotation) gets its pause, and so does one
        // closing for good (Back out of Lite), whose player goes with it.
        if (activity.isChangingConfigurations() || activity.isFinishing() || !Settings.BACKGROUND_PLAY.get()) {
            host.pause(pending);
            return;
        }
        away = pending;
        awayFrom = new WeakReference<>(activity);
        awayPlaying = true;
        host.show(true);
        Logger.printInfo(() -> "Lite background play: TikTok Lite left the screen, the video keeps playing");
    }

    static void destroyed(Activity activity) {
        if (away == null || awayFrom.get() != activity || activity.isChangingConfigurations()) return;
        // The screen the video played from is gone, and its player with it.
        away = null;
        awayFrom = new WeakReference<>(null);
        host.hide();
        Logger.printInfo(() -> "Lite background play: TikTok Lite closed its screen, notification closed");
    }

    /** The notification's Pause or Play. Whether a video is still out there to answer it. */
    static boolean toggle() {
        Object player = away;
        if (player == null) return false;
        if (awayPlaying) {
            host.pause(player);
            awayPlaying = false;
            Logger.printInfo(() -> "Lite background play: paused from the notification");
        } else {
            host.resume(player);
            awayPlaying = true;
            Logger.printInfo(() -> "Lite background play: playing again from the notification");
        }
        host.show(awayPlaying);
        return true;
    }

    /** The notification's Close: the video pauses and the notification goes. */
    static void close() {
        Object player = away;
        away = null;
        awayFrom = new WeakReference<>(null);
        if (player != null && awayPlaying) host.pause(player);
        awayPlaying = false;
        host.hide();
        Logger.printInfo(() -> "Lite background play: closed from the notification");
    }

    /** Clears every bit of state, for tests. */
    static void reset() {
        IN_FRONT.clear();
        Application application = followed.get();
        if (application != null) application.unregisterActivityLifecycleCallbacks(CALLBACKS);
        followed = new WeakReference<>(null);
        lastPaused = new WeakReference<>(null);
        held = null;
        heldFrom = new WeakReference<>(null);
        away = null;
        awayFrom = new WeakReference<>(null);
        awayPlaying = false;
    }

    // Replaced with Lite's own pause and resume on its feed player when the patch is applied. Not
    // private, so the host above calls them straight and not through an accessor D8 would add.
    static void pausePlayer(Object player) { }

    static void resumePlayer(Object player) { }
}
