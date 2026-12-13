/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.interaction;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.preference.ScreenColors;
import app.morphe.extension.tiktok.settings.preference.SettingsUi;

/**
 * Show the value before copying: a share sheet copy button opens a small sheet with what it
 * would copy and a Copy button, so the reader sees the value first and can select part of it.
 * The sheet is Hushfeed's framed dialog, sitting at the bottom of the screen (#549).
 */
final class CopySheet {
    private CopySheet() {
    }

    /** On, and under a Copy bio and IDs that's on too, the way its greyed out row reads. */
    static boolean enabled() {
        return Settings.COPY_SHEETS.get() && Settings.COPY_SHEETS.isAvailable();
    }

    /** The clip's label, which Android shows nowhere a reader sees; the copy buttons use it too. */
    private static final String CLIP_LABEL = "TikTok ID";

    /**
     * The value under its name, with Copy and Close, over whatever screen is showing.
     *
     * <p>Named apart from every other show method on purpose: SettingsL10nTest follows a String
     * that reaches a view by the method's name across the whole extension.
     *
     * @param title the sheet's title, an English key
     * @param toast what Copy says once the value is on the clipboard, an English key
     */
    static void showCopySheet(String title, String value, String toast) {
        try {
            Activity activity = Utils.getVisibleActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            SettingsUi.syncDarkMode(activity);
            AlertDialog dialog = new AlertDialog.Builder(activity)
                    .setTitle(L10n.t(title))
                    .setView(copySheetField(activity, value))
                    .setPositiveButton(L10n.t("Copy"), (ignored, which) -> {
                        if (GestureActions.copyToClipboard(CLIP_LABEL, value)) {
                            Utils.showToastShort(L10n.t(toast));
                        }
                    })
                    .setNegativeButton(L10n.t("Close"), null)
                    .create();
            dialog.setOnShowListener(ignored -> {
                SettingsUi.styleStandardAlertDialog(dialog);
                if (dialog.getWindow() != null) AccountFacts.tintBars(dialog.getWindow().getDecorView());
                atTheBottom(dialog);
            });
            dialog.show();
        } catch (Throwable error) {
            Logger.printException(() -> "Could not show the copy sheet", error);
        }
    }

    /** The value in a rounded field, selectable, so part of a long one can be copied too. */
    private static View copySheetField(Context context, String value) {
        ScreenColors colors = ScreenColors.current();
        TextView text = SettingsUi.text(context, value, SettingsUi.TEXT_BODY, colors.title, Typeface.NORMAL);
        text.setTag(AccountFacts.BAR_VALUE);
        text.setTextIsSelectable(true);
        int across = SettingsUi.dp(context, 14);
        int down = SettingsUi.dp(context, 12);
        text.setPadding(across, down, across, down);
        text.setBackground(AccountFacts.barFill(context));
        FrameLayout frame = new FrameLayout(context);
        int side = AccountFacts.inset(context);
        frame.setPadding(side, SettingsUi.dp(context, 8), side, SettingsUi.dp(context, 4));
        frame.addView(text, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return frame;
    }

    /** Moves a shown dialog to the bottom of the screen, a little above its edge, like a sheet. */
    static void atTheBottom(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.y = SettingsUi.dp(dialog.getContext(), 16);
        window.setAttributes(attributes);
    }
}
