/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.live;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.L10n;

/**
 * The sheet Hushfeed's LIVE menu shows its rows on (#413): a dark sheet at the bottom of a dimmed
 * screen, a heading per section and a row per line, the current choice marked. The small
 * window's menu screen ({@link LiveWindowMenuActivity}) and the full-screen LIVE's menu
 * ({@link #showOver}) build it the same. A tap on the dimmed screen closes it; a row acts.
 */
public final class LiveMenuSheet {
    /** What a tap on a row does. */
    interface Tap {
        void tap(LiveWindowMenu.Row row);
    }

    private static final int SCRIM = 0x99000000;
    private static final int SHEET = 0xFF161616;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int MUTED = 0xFF9A9A9A;
    /** TikTok's cyan, for the quality playing now and the one recordings are saved at. */
    private static final int ACCENT = 0xFF25F4EE;
    private static final String CHECK = String.valueOf((char) 0x2713);

    /** The full-screen LIVE's menu while it's up, so the room leaving the screen closes it. */
    private static WeakReference<Dialog> shown = new WeakReference<>(null);

    /** The dimmed screen, which holds the sheet. */
    final FrameLayout screen;
    /** The sheet, which scrolls past three quarters of the screen. */
    final ScrollView scroll;
    /** The sheet's rows. */
    final LinearLayout list;
    private final Context context;

    LiveMenuSheet(Context context, List<LiveWindowMenu.Row> rows, Tap tap, Runnable close) {
        this.context = context;
        screen = new FrameLayout(context);
        screen.setBackgroundColor(SCRIM);
        screen.setOnClickListener(outside -> close.run());

        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, dp(8));
        for (LiveWindowMenu.Row row : rows) {
            list.addView(row.kind == LiveWindowMenu.HEADER ? heading(row) : line(row, tap));
        }

        scroll = new ScrollView(context);
        scroll.addView(list);
        GradientDrawable background = new GradientDrawable();
        background.setColor(SHEET);
        float corner = dp(16);
        background.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        scroll.setBackground(background);
        scroll.setClipToOutline(true);
        // A tap between rows stays in the sheet rather than closing it.
        scroll.setClickable(true);
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        // The sheet takes three quarters of the screen at most and scrolls past that.
        place.topMargin = context.getResources().getDisplayMetrics().heightPixels / 4;
        screen.addView(scroll, place);
    }

    /**
     * Opens the menu for {@code room} over the full-screen LIVE in {@code activity} (#554), for a
     * room Ghost mode watches unseen, where TikTok draws none of its own room buttons. The rows
     * are the small window's but Previous LIVE, which moves the window's own room. It opens in a
     * dialog of the room's own window rather than a screen of its own: a screen over the room
     * pauses it, and a paused room stops its recording and loses Ghost mode's bar. Nothing goes to
     * TikTok. Returns whether it opened. Main thread only.
     */
    public static boolean showOver(Activity activity, Object room) {
        try {
            if (activity == null || activity.isFinishing()) return false;
            Object player = LiveWindowMenu.player();
            List<LiveWindowMenu.Row> rows = LiveWindowMenu.screenRows(room, LiveRecordChip.pipButtonState(),
                    player != null, LiveWindowMenu.playing(player));
            if (rows.isEmpty()) {
                Logger.printInfo(() -> "LIVE menu: no room to show it for");
                Utils.showToastShort(L10n.t("No LIVE found. Reopen the LIVE."));
                return false;
            }
            dismiss();
            Context app = activity.getApplicationContext() != null ? activity.getApplicationContext() : activity;
            Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
            LiveMenuSheet sheet = new LiveMenuSheet(activity, rows, row -> {
                if (!row.enabled) return;
                dialog.dismiss();
                LiveWindowMenu.act(app, room, row);
            }, dialog::dismiss);
            dialog.setTitle(L10n.t("Metra menu"));
            dialog.setContentView(sheet.screen);
            dialog.show();
            shown = new WeakReference<>(dialog);
            return true;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open the menu over the LIVE", failure);
            return false;
        }
    }

    /** Closes the full-screen LIVE's menu if it's up: the room is leaving the screen. */
    public static void dismiss() {
        Dialog dialog = shown.get();
        shown = new WeakReference<>(null);
        try {
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        } catch (RuntimeException gone) {
            // Its window went with the room's.
        }
    }

    /** The full-screen LIVE's menu while it's up, for the tests. */
    static Dialog shownForTests() {
        return shown.get();
    }

    private TextView heading(LiveWindowMenu.Row row) {
        TextView heading = text(row.label, 13, MUTED);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setPadding(dp(20), dp(14), dp(20), dp(6));
        return heading;
    }

    private LinearLayout line(LiveWindowMenu.Row row, Tap tap) {
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(52));
        line.setPadding(dp(20), 0, dp(20), 0);
        line.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, new ColorDrawable(Color.WHITE)));
        line.addView(text(row.label, 16, row.current ? ACCENT : TEXT),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (row.detail != null) line.addView(text(row.detail, 14, MUTED));
        if (row.current) {
            TextView check = text(CHECK, 18, ACCENT);
            check.setPadding(dp(12), 0, 0, 0);
            line.addView(check);
        }
        line.setSelected(row.current);
        line.setEnabled(row.enabled);
        line.setAlpha(row.enabled ? 1f : 0.4f);
        line.setTag(row);
        line.setOnClickListener(tapped -> tap.tap(row));
        return line;
    }

    private TextView text(String value, int sp, int color) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setPadding(0, dp(14), 0, dp(14));
        return text;
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
