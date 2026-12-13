/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.navigation;

import android.app.Activity;
import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.GlobalLayoutHook;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.blockauthor.FeedVisibility;
import app.morphe.extension.tiktok.diagnostics.HeapRelief;
import app.morphe.extension.tiktok.diagnostics.MainScreenRestarts;
import app.morphe.extension.tiktok.ghostmode.PrivateLinks;
import app.morphe.extension.tiktok.interaction.Haptics;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsReturn;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.StartupMessage;
import app.morphe.extension.tiktok.settings.TikTokActivityHook;
import app.morphe.extension.tiktok.wellbeing.IdleLeave;

/**
 * A long press on the Home tab opens Hushfeed's settings (#45), which otherwise sit behind
 * Profile, the menu and TikTok's settings list.
 *
 * <p>TikTok gives that press nothing of its own: on 47.0.3 a held Home acts as a tap. A tab that
 * is already long-clickable when this first sees it is left alone, so a build that does give Home
 * a long press keeps it. Profile's long press is TikTok's account switcher on some accounts, so
 * settings stay on Home; Profile's press can open Watch history instead
 * ({@link ProfileTabWatchHistory}, which this drives on the same layout passes).
 *
 * <p>The tab bar is rebuilt now and then (a tab filter change, a configuration change), so the
 * listener is checked on each layout pass of the main activity, and switching the setting off
 * takes it away again the next time the feed is laid out.
 *
 * <p>TikTok's launcher entry is an alias of MainActivity, so the task can hold two of them, the
 * launcher's under the feed's. Changing TikTok's appearance recreates both, the buried one last,
 * and following the newest one left Home without its long press until TikTok was restarted. The
 * shortcut follows the main activity that is resumed instead ({@link FrontWindow}).
 */
public final class HomeTabSettingsShortcut {
    private static final GlobalLayoutHook LAYOUT = new GlobalLayoutHook();
    /**
     * The main activity in front, out of every one the patched MainActivity.onCreate handed in.
     * The main activity alone has the tab bar; a creator's video opens in another one.
     */
    private static final FrontWindow FRONT = new FrontWindow(false, new FrontWindow.Listener() {
        @Override public void onFront(Activity activity) {
            track(activity);
        }

        @Override public void onGone(Activity activity) {
            LAYOUT.detach();
            ProfileTabWatchHistory.release();
            InboxTabReadReceipts.release();
            SearchInsteadOfHome.release();
            SearchBottomTab.release();
        }
    });
    /** The tab the listener is on, so a rebuilt tab gets it again and an old one is let go. */
    private static WeakReference<View> attached = new WeakReference<>(null);
    /** A tab that was long-clickable before this touched it, so it is never taken over. */
    private static WeakReference<View> refused = new WeakReference<>(null);

    private static final View.OnLongClickListener OPEN_SETTINGS = view -> {
        try {
            // Search instead of Home takes the tab's release: this one ends a long press.
            SearchInsteadOfHome.noteLongPress();
            Haptics.performHapticFeedback(view, HapticFeedbackConstants.LONG_PRESS);
            TikTokActivityHook.openSettings();
        } catch (Throwable error) {
            Logger.printException(() -> "Could not open Metra settings from the Home tab", error);
        }
        // Handled, so the release that ends the press isn't also a tap that reloads the feed.
        return true;
    };

    private HomeTabSettingsShortcut() {
    }

    /**
     * Called from the patched {@code MainActivity.onCreate}, right after the extension's context
     * and before the host's own onCreate: nothing here may touch the window, which would build
     * the decor before the host asks for its window features. Views wait for the first resume.
     */
    public static void install(Context context) {
        // Every bundle passes through here on each start, the Home tab's switch or not, so this is
        // where a restart pressed in the settings lands back on its page. It posts the opening and
        // touches no window itself.
        // Also here, with the extension's context set: a link opened in another app's task is
        // moved to TikTok's own (#227). Always on, so it has no patch or setting of its own.
        if (context instanceof Activity) LinkTaskGuard.onMainActivityCreate((Activity) context);
        // Then, with the link in TikTok's own task, Open shared links privately takes the sharer
        // off it before TikTok reads it (#613). It does nothing unless Ghost mode put it in.
        if (context instanceof Activity) PrivateLinks.onLinkScreenCreate((Activity) context);
        if (context instanceof Activity) SettingsReturn.onMainActivityCreated();
        // And the wait under Screen time that leaves TikTok after no touch, which follows every
        // screen from here.
        if (context instanceof Activity) IdleLeave.onMainActivityCreate((Activity) context);
        // The reader's own startup message (#347), in every bundle like the lines above.
        if (context instanceof Activity) StartupMessage.onMainActivityCreate((Activity) context);
        // And a report line when the main screen starts over in a running app, which resets the
        // feed with no crash to show for it (#419).
        if (context instanceof Activity) MainScreenRestarts.onMainActivityCreate((Activity) context);
        // And the trim that heads that off, asked for after a collection leaves the Java heap
        // near the line where Android closes the main screen (#419).
        if (context instanceof Activity) HeapRelief.onMainActivityCreate((Activity) context);
        try {
            if (!(context instanceof Activity) || !SettingsStatus.feedNavigationEnabled) return;
            FRONT.add((Activity) context);
        } catch (Throwable error) {
            Logger.printException(() -> "Could not follow the Home tab", error);
        }
    }

    private static void track(Activity activity) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root != null) LAYOUT.install(root, HomeTabSettingsShortcut::apply);
        apply();
    }

    static void apply() {
        try {
            Activity activity = FRONT.get();
            if (activity == null || activity.isFinishing()) {
                LAYOUT.detach();
                return;
            }
            ProfileTabWatchHistory.apply(activity);
            InboxTabReadReceipts.apply(activity);
            SearchInsteadOfHome.apply(activity);
            SearchBottomTab.apply(activity);
            View home = FeedVisibility.homeTabView(activity);
            View current = attached.get();
            boolean wanted = Settings.HOME_TAB_OPENS_SETTINGS.get();
            if (current != null && (current != home || !wanted)) {
                current.setOnLongClickListener(null);
                current.setLongClickable(false);
                attached = new WeakReference<>(null);
            }
            if (!wanted || home == null || attached.get() == home || refused.get() == home) return;
            if (home.isLongClickable()) {
                refused = new WeakReference<>(home);
                Logger.printInfo(() -> "The Home tab has a long press of its own; leaving it to TikTok");
                return;
            }
            // A view that isn't the one taking the tap would take the whole press once it is
            // long-clickable, and the tap its parent handles would be lost.
            if (!home.isClickable()) {
                refused = new WeakReference<>(home);
                Logger.printInfo(() -> "The Home tab view doesn't take the tap itself; no long press");
                return;
            }
            home.setOnLongClickListener(OPEN_SETTINGS);
            attached = new WeakReference<>(home);
        } catch (Throwable error) {
            Logger.printException(() -> "Could not set the Home tab's long press", error);
        }
    }

    /** TikTok's main activity in front, or null. */
    static Activity front() {
        return FRONT.get();
    }

    /** Whether the settings long press is on this tab, which is then Hushfeed's and not TikTok's. */
    static boolean holds(View view) {
        return view != null && attached.get() == view;
    }

    /** Whether a long press on Home opens the settings right now (#244). */
    public static boolean opensSettingsNow() {
        View home = attached.get();
        return home != null && Settings.HOME_TAB_OPENS_SETTINGS.get()
                && ForYouTabSettingsShortcut.reachable(home);
    }

    static void resetForTests() {
        LAYOUT.detach();
        FRONT.resetForTests();
        ProfileTabWatchHistory.resetForTests();
        InboxTabReadReceipts.resetForTests();
        SearchInsteadOfHome.resetForTests();
        SearchBottomTab.resetForTests();
        attached = new WeakReference<>(null);
        refused = new WeakReference<>(null);
    }
}
