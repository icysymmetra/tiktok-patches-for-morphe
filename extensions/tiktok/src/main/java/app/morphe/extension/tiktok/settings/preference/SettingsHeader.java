/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for hushfeed (TikTok), 2026.
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import app.morphe.extension.shared.diagnostics.BuildDetails;
import app.morphe.extension.tiktok.settings.L10n;

/** Large scrolling page title. The pinned toolbar takes over when it leaves the screen. */
@SuppressWarnings("deprecation")
public final class SettingsHeader extends Preference {
    static final String KEY = "hushfeed_settings_header";
    /** Tags of its parts, for the tests. */
    static final String ICON = "hushfeed-header-icon";
    static final String NAME = "hushfeed-header-name";
    static final String VERSION = "hushfeed-header-version";
    /** The resource patch that gives TikTok Hushfeed's launcher icon. */
    static final String LAUNCHER_ICON_PATCH = "customLauncherIcon";
    /** The product name, which reads the same in every language and is not translated. */
    private static final String NAME_TEXT = "Metra";
    /** The logo, and the gap between it and the name. */
    public static final int LOGO_DP = 44;
    public static final int LOGO_GAP_DP = 12;
    public static final int SIDE_DP = ScreenColors.CARD_SIDE_DP + 24;

    SettingsHeader(Context context) {
        super(context);
        setKey(KEY);
        // What it shows, for anything that reads rows by their titles.
        setTitle(NAME_TEXT);
        setPersistent(false);
        setSelectable(false);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        Context context = getContext();
        TextView name = new TextView(context);
        name.setTag(NAME);
        name.setText(NAME_TEXT);
        SettingsFont.DISPLAY.apply(name, 28);
        name.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        int side = SettingsUi.dp(context, SIDE_DP);
        name.setPaddingRelative(side, 0, side, 0);
        name.setMinimumHeight(SettingsUi.dp(context, 52));
        SettingsUi.markHeading(name);
        return name;
    }

    @Override protected void onBindView(View view) {
        super.onBindView(view);
        ((TextView) view).setTextColor(ScreenColors.current().title);
    }

    /**
     * "Version 1.2.3 for TikTok 45.6.7", each number isolated so a right-to-left sentence keeps it
     * whole. Without the bundle's version it's empty, and without TikTok's it names the bundle alone,
     * the way About does.
     */
    static CharSequence versionLine(Context context, String bundleVersion, String appVersion) {
        if (bundleVersion == null || bundleVersion.isEmpty()) return "";
        // "Unknown" is the English word Utils hands back when the package manager refuses.
        boolean readable = appVersion != null && !appVersion.isEmpty() && !"Unknown".equals(appVersion);
        if (!readable) return L10n.f(context, "Version %1$s", L10n.isolate(bundleVersion));
        return L10n.f(context, "Version %1$s for TikTok %2$s", L10n.isolate(bundleVersion),
                L10n.isolate(appVersion));
    }

    /**
     * The app's own launcher icon when this build has the launcher icon patch, which makes it
     * Hushfeed's, or the patched mark in the heading colour.
     */
    static Drawable icon(Context context, ScreenColors colors, String metadata) {
        if (BuildDetails.resourcePatchApplied(metadata, LAUNCHER_ICON_PATCH)) {
            Drawable own = context.getApplicationInfo().loadIcon(context.getPackageManager());
            if (own != null) return own;
        }
        return SettingsIcons.icon(context, SettingsIcons.PATCHED, colors.heading);
    }
}
