/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.playback.PictureInPicture;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.util.List;

/**
 * The menu a LIVE's small window opens (#413): a dark sheet of rows above or below that window,
 * whichever has more room, one tap each, over a see-through screen in a task of its own, so
 * TikTok's window stays where it is and keeps playing. A tap outside the sheet, Back, or leaving it closes it; a row does its
 * thing and closes it. What the rows are and do is {@link LiveWindowMenu}'s, and the sheet is
 * {@link LiveMenuSheet}'s, which a full-screen LIVE's menu shows too. A video's small window
 * opens it as well ({@link #feedIntent}), with that window's rows.
 */
public final class LiveWindowMenuActivity extends Activity {
    /** Set when a video's small window opened the menu rather than a LIVE's. */
    public static final String EXTRA_FEED ="app.morphe.extension.tiktok.WINDOW_MENU_FEED";

    /** How often the sheet checks where the small window is, and its gap from it and the top. */
    private static final long FOLLOW_MS = 250;
    private static final int GAP_DP = 8;
    private static final int TOP_DP = 24;
    /** The small window's bounds on screen, for the tests, in place of the window's own. */
    static Rect windowForTests;

    private Object room;
    private List<LiveWindowMenu.Row> rows;
    private FrameLayout screen;
    private ScrollView scroll;
    private LinearLayout list;
    private int bottomInset;

    /** Opens the menu in a task of its own, from any context. */
    static Intent intent(Context context) {
        return new Intent(context, LiveWindowMenuActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Opens the menu for a video's small window, in a task of its own (#413). */
    public static Intent feedIntent(Context context) {
        return intent(context).putExtra(EXTRA_FEED, true);
    }

    @Override
    protected void onCreate(Bundle state) {
        setTheme(android.R.style.Theme_Translucent_NoTitleBar);
        super.onCreate(state);
        setTitle(L10n.t("Metra menu"));
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_FEED, false)) {
            if (LiveWindowMenu.windowPost() == null) {
                Utils.showToastShort(L10n.t("No video selected. Open a video first."));
                finish();
                return;
            }
            rows = LiveWindowMenu.feedRows(SettingsStatus.advancedDownloadsEnabled,
                    PictureInPicture.menuHasPrevious(), PictureInPicture.menuHasNext());
            setContentView(sheet());
            return;
        }
        room = LiveRecordChip.pipRoom(LivePipRecord.windowActivity());
        Object player = LiveWindowMenu.player();
        rows = LiveWindowMenu.rows(room, LiveRecordChip.pipButtonState(), player != null,
                LiveWindowMenu.playing(player));
        if (rows.isEmpty()) {
            Utils.showToastShort(L10n.t("No LIVE found. Reopen the LIVE."));
            finish();
            return;
        }
        setContentView(sheet());
    }

    @Override
    protected void onStop() {
        super.onStop();
        // The menu is for the window it was opened from; going home or elsewhere ends it.
        if (!isFinishing()) finish();
    }

    /** The rows the menu shows, for the tests. */
    List<LiveWindowMenu.Row> rows() {
        return rows;
    }

    private View sheet() {
        LiveMenuSheet sheet = new LiveMenuSheet(this, rows, this::tap, this::finish);
        screen = sheet.screen;
        scroll = sheet.scroll;
        list = sheet.list;
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            @SuppressWarnings("deprecation") int bottom = insets.getSystemWindowInsetBottom();
            bottomInset = bottom;
            place();
            return insets;
        });
        place();
        screen.post(follow);
        return screen;
    }

    /** Places the sheet clear of the small window, every {@link #FOLLOW_MS} while the menu is up. */
    private final Runnable follow = new Runnable() {
        @Override public void run() {
            if (isFinishing() || screen == null) return;
            place();
            screen.postDelayed(this, FOLLOW_MS);
        }
    };

    /**
     * Puts the sheet above or below the small window, wherever there's more room, so the window
     * never sits over a row (#413): the window stays on top of every app, so a row under it can't
     * be read or tapped. With no window known, the sheet sits at the bottom as before.
     */
    private void place() {
        if (screen == null || scroll == null) return;
        int height = screen.getHeight() > 0 ? screen.getHeight() : getResources().getDisplayMetrics().heightPixels;
        Rect window = windowOnScreen();
        if (window != null) {
            int[] at = new int[2];
            screen.getLocationOnScreen(at);
            window.offset(-at[0], -at[1]);
        }
        int[] margins = sheetMargins(window, height, dp(GAP_DP), dp(TOP_DP));
        FrameLayout.LayoutParams place = (FrameLayout.LayoutParams) scroll.getLayoutParams();
        int bottomPadding = dp(8) + (margins[1] == 0 ? bottomInset : 0);
        if (place.topMargin != margins[0] || place.bottomMargin != margins[1]) {
            place.topMargin = margins[0];
            place.bottomMargin = margins[1];
            scroll.setLayoutParams(place);
        }
        if (list.getPaddingBottom() != bottomPadding) list.setPadding(0, dp(8), 0, bottomPadding);
    }

    /**
     * The sheet's top and bottom margins in a screen {@code height} tall, clear of {@code window}
     * in the screen's own coordinates: below it, from a quarter down at least, or above it, from
     * {@code top}, whichever has more room. A window that's unknown or fills the screen leaves the
     * sheet at the bottom, from a quarter down.
     */
    static int[] sheetMargins(Rect window, int height, int gap, int top) {
        int[] bottomSheet = {height / 4, 0};
        if (window == null || window.isEmpty() || window.bottom <= 0 || window.top >= height) return bottomSheet;
        int belowFrom = Math.max(height / 4, window.bottom + gap);
        int belowRoom = height - belowFrom;
        int aboveTo = window.top - gap;
        int aboveRoom = aboveTo - top;
        if (belowRoom <= 0 && aboveRoom <= 0) return bottomSheet;
        if (belowRoom >= aboveRoom) return new int[] {belowFrom, 0};
        return new int[] {top, height - aboveTo};
    }

    /** The small window the menu was opened from, on screen, while it's up; null when there's none. */
    private Rect windowOnScreen() {
        if (windowForTests != null) return new Rect(windowForTests);
        boolean feed = getIntent() != null && getIntent().getBooleanExtra(EXTRA_FEED, false);
        Activity owner = feed ? PictureInPicture.windowActivity() : LivePipRecord.windowActivity();
        if (owner == null || Build.VERSION.SDK_INT < 26 || owner.isFinishing()
                || !owner.isInPictureInPictureMode()) {
            return null;
        }
        View decor = owner.getWindow().getDecorView();
        if (decor.isAttachedToWindow() && decor.getWidth() > 0) {
            int[] at = new int[2];
            decor.getLocationOnScreen(at);
            return new Rect(at[0], at[1], at[0] + decor.getWidth(), at[1] + decor.getHeight());
        }
        if (Build.VERSION.SDK_INT >= 30) return new Rect(owner.getWindowManager().getCurrentWindowMetrics().getBounds());
        return null;
    }

    /** A row was tapped: the menu closes and the row does its thing. */
    void tap(LiveWindowMenu.Row row) {
        if (!row.enabled) return;
        finish();
        LiveWindowMenu.act(getApplicationContext(), room, row);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
