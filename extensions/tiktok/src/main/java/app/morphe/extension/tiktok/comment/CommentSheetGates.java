/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.comment;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewParent;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.SystemBarInsets;

/**
 * Two of TikTok's comment sheet experiments, answered where TikTok reads them (#479).
 *
 * <p>Every App AB int TikTok reads passes through {@link #answer}. Both values are read once into
 * a lazy holder and kept until TikTok restarts, so both switches are restart-gated.
 *
 * <ul>
 *   <li>{@code comment_panel_full_page}: at 1 the sheet builds the expand chevron
 *   ({@code DefaultCommentPageContainerFragment}) with its click to the full screen sheet, and the
 *   action bar shows it on every video but the title panel's. 0, the default, builds no chevron,
 *   and 2 swaps it for a pull-to-full-screen gesture with no button.</li>
 *   <li>{@code video_shrink_by_comment}: only at 1 does the feed hand the comment sheet the
 *   listeners that shrink the video into the space above it
 *   ({@code setShowHeightChangeListenerForCommentDialog}). The default is -1, so 0 is TikTok's own
 *   answer for an account outside the experiment.</li>
 * </ul>
 *
 * <p>{@link #expandedHeight} keeps the sheet the chevron stretches below the status bar (#556),
 * and {@link #shrinkShown} keeps the video full size behind a stretched sheet.
 */
public final class CommentSheetGates {
    static final String FULL_PAGE_KEY = "comment_panel_full_page";
    static final String VIDEO_SHRINK_KEY = "video_shrink_by_comment";
    static final int FULL_PAGE_BUTTON = 1;
    static final int VIDEO_SHRINK_ON = 1;
    static final int VIDEO_SHRINK_OFF = 0;
    static final String FAMILY = "comment sheet gates";

    private CommentSheetGates() {
    }

    /** Never throws; any key but the two comes back as TikTok gave it. */
    public static int answer(String key, int value) {
        if (FULL_PAGE_KEY.equals(key)) return fullPage(value);
        if (VIDEO_SHRINK_KEY.equals(key)) return videoShrink(value);
        return value;
    }

    private static int fullPage(int value) {
        if (value == FULL_PAGE_BUTTON || !SettingsStatus.commentToolsEnabled) return value;
        // Hiding the button wins. An account at 2 trades TikTok's pull gesture for the button,
        // since the sheet builds one or the other.
        if (!Settings.SHOW_COMMENT_EXPAND_BUTTON.get() || Settings.HIDE_COMMENT_EXPAND_BUTTON.get()) return value;
        HookStatus.bound(FAMILY, "expand button kept");
        return FULL_PAGE_BUTTON;
    }

    private static int videoShrink(int value) {
        if (value != VIDEO_SHRINK_ON || !SettingsStatus.commentToolsEnabled) return value;
        if (!Settings.KEEP_VIDEO_SIZE_UNDER_COMMENTS.get()) return value;
        HookStatus.bound(FAMILY, "video size kept");
        return VIDEO_SHRINK_OFF;
    }

    /**
     * Injection point, on the height the expand chevron stretches the comment sheet to (#556).
     * TikTok takes the window's height from its bounds, which run under the status bar, less a
     * gap of 8dp, and grows the sheet up from its bottom edge to it. On an edge-to-edge window
     * that put the sheet's top, and its close and collapse buttons, under the clock wherever the
     * status bar is taller than the room under the sheet. The height is cut so the top stays the
     * same gap below the status bar and any cutout. The stretch by hand and the one Remember
     * expanded comments taps as the sheet opens both come through here (#558), so a sheet still
     * sliding up from below the screen is measured where it comes to rest. A sheet that isn't
     * laid out, no insets, or a failure, and TikTok's height stands. Never throws.
     */
    public static int expandedHeight(View sheet, int height, int gap) {
        try {
            if (sheet == null || !sheet.isAttachedToWindow() || sheet.getHeight() <= 0) return height;
            int bottom = restingBottom(sheet);
            int topBar = SystemBarInsets.current(sheet).top;
            int fitted = belowTopBar(height, gap, bottom, topBar);
            if (fitted != height) {
                HookStatus.bound(FAMILY, "expanded sheet kept below the status bar");
                Logger.printDebug(() -> "Expanded comment sheet " + height + " cut to " + fitted
                        + " under a " + topBar + " px status bar");
            }
            return fitted;
        } catch (Throwable failure) {
            Logger.printException(() -> "expandedHeight failure", failure);
            return height;
        }
    }

    /**
     * Injection point, first thing in the feed's video shrink, on how much of the comment sheet
     * shows ({@code shown}) out of its height ({@code sheet}) (#556). The feed scales the video
     * into the room above the sheet, so a sheet stretched over the screen (the expand button,
     * TikTok's pull to full screen, Open the comments at full height) left it a tiny box in the
     * strip under the status bar. A stretched sheet reads as closed instead: the video stays full
     * size behind it. So does a sheet the expand button is stretching: the panel reports each
     * step of the stretch with the height it measured before that step, and the one step stretch
     * that Remember expanded comments makes reports nothing but TikTok's height. Any other sheet,
     * paused, or a failure, and TikTok's numbers stand. Never throws.
     */
    public static float shrinkShown(float shown, float sheet) {
        try {
            if (shown <= 0f || Setting.isPaused()) return shown;
            int screen = Resources.getSystem().getDisplayMetrics().heightPixels;
            if (!ExpandedComments.stretched((int) sheet, screen) && !ExpandedComments.expandedNow()) return shown;
            HookStatus.bound(FAMILY, "video kept full size behind stretched comments");
            return 0f;
        } catch (Throwable failure) {
            Logger.printException(() -> "shrinkShown failure", failure);
            return shown;
        }
    }

    /**
     * Where the sheet's bottom edge rests in its window: where it is now less the slide it's part
     * of, and never below the window's own bottom. The panel slides the sheet up from below the
     * screen as it opens, and Remember expanded comments taps in that first frame (#558), when
     * the bottom still reads far under the screen and no cut looked needed.
     */
    static int restingBottom(View sheet) {
        int[] at = new int[2];
        sheet.getLocationInWindow(at);
        float slide = 0f;
        for (View view = sheet; view != null; ) {
            slide += view.getTranslationY();
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        int bottom = Math.round(at[1] - slide) + sheet.getHeight();
        int window = sheet.getRootView().getHeight();
        return window > 0 ? Math.min(bottom, window) : bottom;
    }

    /**
     * The tallest sheet whose top sits {@code gap} below a top bar {@code topBar} pixels tall,
     * when its bottom edge is {@code bottom} pixels down the window: {@code height} when that
     * already fits, never more than it, and {@code height} too when the numbers can't be right.
     */
    static int belowTopBar(int height, int gap, int bottom, int topBar) {
        if (height <= 0 || bottom <= 0 || topBar <= 0) return height;
        int room = bottom - topBar - Math.max(0, gap);
        return room > 0 && room < height ? room : height;
    }
}
