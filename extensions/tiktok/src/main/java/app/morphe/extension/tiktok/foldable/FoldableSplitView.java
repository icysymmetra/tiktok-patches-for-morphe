/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.foldable;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.WindowMetrics;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.seen.SeenVideoHistory;
import app.morphe.extension.tiktok.settings.Settings;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class FoldableSplitView {
    /**
     * The side of the width threshold each activity's comment containers were built on, and the
     * threshold that decided it, recorded the first time TikTok asked while that activity was
     * current with the switch on. TikTok builds the containers once, when the feed attaches, and
     * its feed activity takes size changes itself, so they stay whatever the window does next.
     *
     * <p>The live check, container check and rebuild comparison use the same available width:
     * a configuration TikTok hands over, else the window's own bounds without the bars and
     * cutout a configuration's width leaves out, else the activity's configuration. An
     * unavailable width is not a narrow build or a crossing.
     */
    private static final Map<Activity, Built> BUILT_FOR = new WeakHashMap<>();

    private static final class Built {
        final boolean wide;
        final int threshold;

        Built(boolean wide, int threshold) {
            this.wide = wide;
            this.threshold = threshold;
        }
    }

    /** Stands in for {@link Activity#recreate()}, so a test can count. */
    interface Recreator {
        void recreate(Activity activity);
    }

    static Recreator recreator = Activity::recreate;

    private FoldableSplitView() { }

    /** Hook status says what TikTok was told each time it asked, so a report shows whether it asks. */
    static final String FAMILY = "split view";

    public static boolean shouldForce(Activity activity, Configuration configuration) {
        int width = configuration == null ? 0 : configuration.screenWidthDp;
        boolean force = decide(activity, width);
        HookStatus.bound(FAMILY, force ? "comments beside the video" : "comments left to TikTok");
        return force;
    }

    private static boolean decide(Activity activity, int width) {
        if (!Settings.FOLDABLE_SPLIT_VIEW.get()) return false;
        if (activity == null) activity = Utils.getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        try {
            if (besideOtherApps(activity)) return false;
            if (width <= 0) width = widthDp(activity, null);
            return width >= threshold();
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not determine the comment panel width", error);
            return false;
        }
    }

    private static int threshold() {
        return Math.max(320, Math.min(1600, Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.get()));
    }

    /**
     * Split screen and picture in picture, where TikTok shares the screen and keeps its own
     * layout. A desktop window (a Googlebook or Chromebook, DeX, Android's desktop windowing) is
     * in multi-window mode too, but it's a window of its own that the user sizes, so its width
     * decides like a full screen's. Left out with the rest, the comments there always opened over
     * the video, whatever the width or the threshold (#405).
     */
    private static boolean besideOtherApps(Activity activity) {
        if (Build.VERSION.SDK_INT < 24) return false;
        if (activity.isInPictureInPictureMode()) return true;
        return activity.isInMultiWindowMode() && !desktopWindow(activity);
    }

    private static boolean desktopWindow(Activity activity) {
        try {
            return isDesktopWindow(activity.getResources().getConfiguration());
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not read the window mode", error);
            return false;
        }
    }

    /**
     * Whether a configuration is a freeform window's. Android names the window mode only in the
     * configuration's text (API 28 on), as {@code mWindowingMode=freeform}; the display's own
     * mode sits beside it as {@code mDisplayWindowingMode}, which a full-screen app on a desktop
     * display shares, so only the window's counts.
     */
    static boolean isDesktopWindow(Configuration configuration) {
        if (configuration == null || Build.VERSION.SDK_INT < 28) return false;
        return configuration.toString().contains(" mWindowingMode=freeform");
    }

    /**
     * Supplied width, the window's bounds, then the activity's configuration. TikTok keeps the
     * screen width its process started with in the configuration its activities report (#398),
     * so after the feed was built again for a wider window the new activity still said the old
     * width, the container check said no, and comments opened over the video. A configuration
     * handed over with a change is the new one, so it still comes first.
     */
    private static int widthDp(Activity activity, Configuration configuration) {
        int width = configuration == null ? 0 : configuration.screenWidthDp;
        if (width <= 0) width = windowWidthDp(activity);
        if (width > 0) return width;
        try {
            return activity.getResources().getConfiguration().screenWidthDp;
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not determine the comment panel width", error);
            return 0;
        }
    }

    /**
     * The window's width in dp, or 0 below API 30 or when it can't be read. A configuration's
     * width leaves out the system bars and cutout below API 35 and for apps targeting less, so
     * they come off here too and the build record and later changes compare the same thing.
     */
    private static int windowWidthDp(Activity activity) {
        if (Build.VERSION.SDK_INT < 30) return 0;
        try {
            WindowMetrics metrics = activity.getWindowManager().getCurrentWindowMetrics();
            int width = metrics.getBounds().width();
            if (Build.VERSION.SDK_INT < 35 || activity.getApplicationInfo().targetSdkVersion < 35) {
                Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                width -= bars.left + bars.right;
            }
            float density = Build.VERSION.SDK_INT >= 34 ? metrics.getDensity()
                    : activity.getResources().getDisplayMetrics().density;
            return density > 0 && width > 0 ? Math.round(width / density) : 0;
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not read the window width", error);
            return 0;
        }
    }

    public static boolean shouldForceContainer() {
        Activity activity = Utils.getActivity();
        boolean enabled = Settings.FOLDABLE_SPLIT_VIEW.get();
        int width = activity != null && enabled ? widthDp(activity, null) : 0;
        boolean force = width > 0 && decide(activity, width);
        HookStatus.bound(FAMILY, force ? "split container" : "container left to TikTok");
        // Only an answer given with the switch on is a split decision. Off, the row says the
        // switch applies at the next start, and a record taken now would rebuild the feed on
        // the first configuration change after the switch is turned on, with no crossing at all.
        if (activity != null && enabled) {
            try {
                int threshold = threshold();
                if (width <= 0) return force;
                boolean wide = !besideOtherApps(activity) && width >= threshold;
                // No split for this window, so nothing beside it keeps room at the start.
                if (!wide) panelAtStart = false;
                synchronized (BUILT_FOR) {
                    if (!BUILT_FOR.containsKey(activity)) BUILT_FOR.put(activity, new Built(wide, threshold));
                }
            } catch (RuntimeException error) {
                Logger.printException(() -> "Could not record the comment panel width", error);
            }
        }
        return force;
    }

    /**
     * The value TikTok's feed reads before it registers its split container, with -1 meaning the
     * container is set up. TikTok's server sends 1 to phones, and the feed then registers a
     * container only on a tablet, so on a wide phone window both checks above said yes and the
     * comments still opened over the video. With the switch on the container is always
     * registered, and {@link #shouldForceContainer} still decides by width whether it splits.
     */
    public static long splitContainerInit(long serverValue) {
        boolean on = Settings.FOLDABLE_SPLIT_VIEW.get();
        HookStatus.bound(FAMILY, on ? "feed container registered" : "feed container left to TikTok");
        return on ? -1L : serverValue;
    }

    /**
     * First thing in the feed activity's configuration change (issue #26). An unfold reaches the
     * feed as a size change rather than as a new activity, so the comment containers TikTok built
     * for the folded width stayed until TikTok was started again. When the width crosses the
     * threshold, the activity is built again, once per crossing. A window beside other apps is
     * left to TikTok, and with the switch off nothing is rebuilt.
     */
    public static void onConfigurationChanged(Activity activity, Configuration configuration) {
        if (activity == null || !Settings.FOLDABLE_SPLIT_VIEW.get()) return;
        if (besideOtherApps(activity)) return;
        Built built;
        synchronized (BUILT_FOR) {
            built = BUILT_FOR.get(activity);
        }
        // Never asked with the switch on, so nothing was built for the other width. The record's
        // own threshold decides, so a threshold edited mid-session applies at the next start,
        // as its row says, and not to the next rotation.
        if (built == null) return;
        int width = widthDp(activity, configuration);
        if (width <= 0 || (width >= built.threshold) == built.wide) return;
        synchronized (BUILT_FOR) {
            BUILT_FOR.remove(activity);
        }
        Logger.printInfo(() -> "Split view: the window crossed the width threshold, so the feed is built again");
        try {
            // TikTok puts the video that was playing back after the rebuild, unless Hide seen
            // videos has taken it out of the lists it reads again by then (issue #26).
            SeenVideoHistory.keepThroughRebuild();
            recreator.recreate(activity);
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not build the feed again for the new window width", error);
        }
    }

    /** Comment panel side's values. TikTok's own side is the end of the reading direction. */
    public static final String SIDE_TIKTOK = "tiktok", SIDE_RIGHT = "right", SIDE_LEFT = "left";

    /**
     * The narrowest and widest shares of the window Comment panel width gives the comments (#589).
     * On a 673 dp foldable 1 percent left an 18 px panel and 80 left the video 353 px, too narrow
     * for TikTok's top tabs. TikTok's own panel is 350 to 450 dp, about 35 percent of a tablet
     * and 52 of a foldable's inner screen, so both ends keep each side usable.
     */
    public static final int LEAST_PANEL_PERCENT = 35, MOST_PANEL_PERCENT = 65;

    /**
     * Comment panel width's share as it applies: 0 for TikTok's width, anything else held to
     * {@link #LEAST_PANEL_PERCENT} to {@link #MOST_PANEL_PERCENT}. The row saves through this
     * and the panel reads through it, so a share from a backup or an older build can't squeeze
     * either side.
     */
    public static int panelShare(int stored) {
        return stored <= 0 ? 0 : Math.max(LEAST_PANEL_PERCENT, Math.min(MOST_PANEL_PERCENT, stored));
    }

    /**
     * The comments panel's width in pixels, given what TikTok worked out (#589). TikTok sizes it
     * from the window's longer side, 350 to 450 dp or about a third of it on a foldable's inner
     * screen, and both its split and its landscape comment page ask here. With Comment panel
     * width set and the split on for this window, the panel takes that share of the window's
     * width instead, whatever TikTok answered.
     */
    public static int panelWidth(int stock) {
        try {
            int percent = panelShare(Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.get());
            if (percent <= 0 || !Settings.FOLDABLE_SPLIT_VIEW.get()) return stock;
            Activity activity = Utils.getActivity();
            if (activity == null) return stock;
            int width = widthDp(activity, null);
            if (width <= 0 || !decide(activity, width)) return stock;
            float density = activity.getResources().getDisplayMetrics().density;
            return Math.round(width * density * percent / 100f);
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not size the comments panel", error);
            return stock;
        }
    }

    /**
     * Puts the split's comments on the side Comment panel side picked (#589), once TikTok has
     * built the split. {@code drawer} holds the video's frame, with {@code feed} in it, and the
     * comments panel, which TikTok lays at the end of the drawer's reading direction: the right
     * in English, the left in Arabic. Turning the drawer's direction around swaps the two sides.
     * Every other child, and the feed itself, gets the app's own direction back, so the comments
     * and the feed's buttons and captions aren't mirrored. The video's frame keeps the turned
     * direction, which is what puts the video on the far side from the panel.
     */
    public static void placePanel(View drawer, View feed) {
        try {
            if (!(drawer instanceof ViewGroup) || feed == null) return;
            int wanted = wantedDirection(Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.get());
            int own = drawer.getResources().getConfiguration().getLayoutDirection();
            if (wanted < 0 || own == wanted || !Settings.FOLDABLE_SPLIT_VIEW.get()
                    || !decide(Utils.getActivity(), 0)) {
                panelAtStart = false;
                return;
            }
            ViewGroup group = (ViewGroup) drawer;
            View frame = childHolding(group, feed);
            if (frame == null) {
                Logger.printDebug(() -> "Split view: the feed isn't in the split, so the comments stay on TikTok's side");
                return;
            }
            group.setLayoutDirection(wanted);
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != frame) child.setLayoutDirection(own);
            }
            feed.setLayoutDirection(own);
            panelAtStart = true;
            HookStatus.bound(FAMILY, wanted == View.LAYOUT_DIRECTION_RTL ? "comments on the left" : "comments on the right");
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not put the comments on the picked side", error);
        }
    }

    /**
     * Whether the split's comments sit at the start of the app's reading direction, the left in
     * English, because Comment panel side moved them there (#589). TikTok keeps room for the
     * panel at the end of the views laid over the whole window, its tab bar and the seek bar's
     * layers, so while this is on that room goes to the start instead. Set as each split is
     * built, which is before TikTok first opens its panel and hands those views its width.
     */
    private static volatile boolean panelAtStart;

    /**
     * The room TikTok's tab bar keeps for the comments panel, in place of its own read of the
     * bar's end margin (#589). TikTok compares it with the panel's new width before moving the bar.
     */
    public static int panelRoom(ViewGroup.MarginLayoutParams params) {
        return panelAtStart ? params.getMarginStart() : params.getMarginEnd();
    }

    /**
     * Gives TikTok's tab bar room for the comments panel on the panel's side, in place of its own
     * setMarginEnd (#589); its setLayoutParams right after applies it. With the comments moved to
     * the left, TikTok's room at the bar's end kept the bar under the comment box, its Create
     * button on the "Add comment" field, and left the video column's foot empty.
     */
    public static void givePanelRoom(ViewGroup.MarginLayoutParams params, int width) {
        if (!panelAtStart) {
            params.setMarginEnd(width);
            return;
        }
        params.setMarginStart(width);
        params.setMarginEnd(0);
    }

    /**
     * First thing as TikTok sizes the seek bar's layers beside the comments panel (#589). TikTok
     * narrows each to the window less the panel and leaves it at the window's start, which with
     * the comments moved there put the layers under the panel. They start past it instead, and
     * back at the edge once the panel closes and TikTok gives them the whole width again.
     */
    public static void besidePanel(int panel, List<?> views) {
        if (!panelAtStart || views == null) return;
        try {
            for (Object item : views) {
                if (!(item instanceof View)) continue;
                View view = (View) item;
                ViewGroup.LayoutParams params = view.getLayoutParams();
                if (!(params instanceof ViewGroup.MarginLayoutParams)) continue;
                ((ViewGroup.MarginLayoutParams) params).setMarginStart(Math.max(0, panel));
                view.setLayoutParams(params);
            }
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not move the seek bar beside the comments", error);
        }
    }

    /**
     * Right after TikTok gives one more of the seek bar's views room for the comments panel at
     * its end (#589). With the comments moved to the start, that room moves to the start too.
     */
    public static void movePanelRoom(View view) {
        if (!panelAtStart || view == null) return;
        try {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            int room = margins.getMarginEnd();
            margins.setMarginStart(room);
            margins.setMarginEnd(0);
            view.setLayoutParams(margins);
        } catch (RuntimeException error) {
            Logger.printException(() -> "Could not move the seek bar beside the comments", error);
        }
    }

    /** The drawer direction that puts the panel, laid at its end, on the picked side, or -1 for TikTok's. */
    static int wantedDirection(String side) {
        if (SIDE_RIGHT.equals(side)) return View.LAYOUT_DIRECTION_LTR;
        if (SIDE_LEFT.equals(side)) return View.LAYOUT_DIRECTION_RTL;
        return -1;
    }

    /** The child of {@code group} that {@code view} sits in, or null when it isn't in the group. */
    private static View childHolding(ViewGroup group, View view) {
        for (View current = view; current != null; ) {
            ViewParent parent = current.getParent();
            if (parent == group) return current;
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    static void forgetForTests() {
        synchronized (BUILT_FOR) {
            BUILT_FOR.clear();
        }
        recreator = Activity::recreate;
        panelAtStart = false;
    }
}
