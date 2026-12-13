/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * TikTok Lite's ways into {@link HushfeedSettingsActivity}, since Lite's feed has none of the
 * TikTok tabs a long press opens the page from: "Open Hushfeed settings" on the app icon's
 * long-press menu (#48), and a Hushfeed row at the top of the profile's menu (#604). The launcher
 * starts the shortcut as the app itself, so the screen stays unexported. The shortcut is
 * published each time the app's main screen opens, which also renames it when the phone's
 * language changes.
 */
public final class LauncherSettingsShortcut {
    static final String ID = "hushfeed_settings";
    /** The action {@link TikTokActivityHook#initialize} opens the page for. */
    static final String ACTION = "morphe_settings";

    /** Opens the page on top of the app, so Back comes back to the profile. */
    private static final View.OnClickListener MENU_ROW_TAP = LauncherSettingsShortcut::openFromMenu;

    private LauncherSettingsShortcut() {
    }

    /**
     * The tap on the Hushfeed row the Settings patch builds for TikTok Lite's profile menu, the one
     * that lists Settings and privacy (#604). The menu closes itself after the tap.
     */
    public static View.OnClickListener menuRowTap() {
        return MENU_ROW_TAP;
    }

    /**
     * Puts the Hushfeed row first in TikTok Lite's profile menu unless Hide the Hushfeed row leaves
     * it out, as {@link TikTokActivityHook#addSettingsRowFirst} does for TikTok's Settings and
     * privacy. The patch calls this rather than branching inside Lite's menu builder (#264).
     */
    public static void addMenuRowFirst(List<Object> rows, Object row) {
        if (rows != null && row != null && TikTokActivityHook.showSettingsRow()) rows.add(0, row);
    }

    private static void openFromMenu(View row) {
        Context context = row != null ? row.getContext() : Utils.getContext();
        if (context == null) return;
        try {
            // Without the icon shortcut's CLEAR_TASK, which would close the app under the page.
            context.startActivity(settingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Could not open Metra settings from the profile menu", failure);
        }
    }

    /** The page in Hushfeed's own screen, as the icon's shortcut and the profile menu's row open it. */
    static Intent settingsIntent(Context context) {
        return new Intent(context, HushfeedSettingsActivity.class).setAction(ACTION);
    }

    /** Called from the app's main screen as it opens; the system call runs off the main thread. */
    public static void publish(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return;
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        Utils.runOnBackgroundThread(() -> {
            try {
                publishNow(app);
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not add Open Metra settings to the app icon", failure);
            }
        });
    }

    /**
     * Called on the way out of every Lite method that clears, replaces or pushes the app's dynamic
     * shortcuts. Lite's start-up task clears them all when its own are switched off, and this one
     * went with them. When they're on, it pushes four ahead of this one, past what the menu shows.
     */
    public static void republish() {
        publish(Utils.getContext());
    }

    @TargetApi(Build.VERSION_CODES.N_MR1)
    static void publishNow(Context context) {
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        if (manager == null) return;
        Intent intent = settingsIntent(context)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        String label = L10n.t(context, "Open Metra settings");
        ShortcutInfo.Builder shortcut = new ShortcutInfo.Builder(context, ID)
                .setShortLabel("Metra")
                .setLongLabel(label)
                // First: the launcher's menu shows four by rank, and Lite has four of its own.
                .setRank(0)
                .setIntent(intent);
        int icon = context.getApplicationInfo().icon;
        if (icon != 0) shortcut.setIcon(Icon.createWithResource(context, icon));
        List<ShortcutInfo> shortcuts = new ArrayList<>();
        shortcuts.add(shortcut.build());
        boolean added = manager.addDynamicShortcuts(shortcuts);
        Logger.printDebug(() -> "Open Metra settings on the app icon: " + (added ? "added" : "rate limited"));
    }
}
