/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.preference.Preference;

import app.morphe.extension.shared.settings.preference.ImmediateAction;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * The home page's row under the search that switches between pages folded under their rows and
 * every row in one list. It names the view a tap gives, not the one showing, and a tap switches
 * in place, so it gets no chevron.
 */
@SuppressWarnings("deprecation")
public final class SettingsViewTogglePreference extends Preference implements ImmediateAction {
    public static final String KEY = "hushfeed_view_toggle";

    public SettingsViewTogglePreference(Context context, OnPreferenceClickListener listener) {
        super(context);
        setKey(KEY);
        setPersistent(false);
        setOnPreferenceClickListener(listener);
        refresh();
    }

    /**
     * The order it takes in the list view: right after the search (-900), the way back to the
     * categories where the reader starts.
     */
    static final int ORDER_IN_LIST = -850;
    /** The order it takes under the categories: in a small card of its own after Report a problem. */
    static final int ORDER_UNDER_CATEGORIES = 30_010;

    /** Puts the title, the tile and the place in step with the saved view. */
    public void refresh() {
        Context context = getContext();
        boolean list = Settings.SETTINGS_AS_LIST.savedValue();
        setTitle(L10n.t(context, list ? "Show categories as a grid" : "Show all settings as a list"));
        setIcon(SettingsMenuPreference.lineIconDrawable(context,
                list ? SettingsMenuPreference.Icon.GRID : SettingsMenuPreference.Icon.LIST));
        setOrder(list ? ORDER_IN_LIST : ORDER_UNDER_CATEGORIES);
    }

    @Override public boolean actsOnTap() {
        return true;
    }
}
