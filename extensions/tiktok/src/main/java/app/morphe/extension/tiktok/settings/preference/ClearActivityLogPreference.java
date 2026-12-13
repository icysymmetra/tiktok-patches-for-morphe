/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.view.View;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ImmediateAction;
import app.morphe.extension.tiktok.inbox.ActivityLog;
import app.morphe.extension.tiktok.settings.L10n;

/** Empties the activity status log (#594) at once, with a toast and no question first. */
@SuppressWarnings("deprecation")
public final class ClearActivityLogPreference extends Preference implements ImmediateAction {
    /** The row's key, so the settings search can index it; no Setting has it. */
    static final String KEY = "action_clear_activity_log";

    @Override public boolean actsOnTap() {
        return true;
    }

    public ClearActivityLogPreference(Context context) {
        super(context);
        setKey(KEY);
        setTitle(L10n.t(context, "Clear the activity log"));
        setSummary(L10n.t(context, "Removes every time kept so far."));
        setOnPreferenceClickListener(preference -> {
            if (ActivityLog.isEmpty(context)) {
                Utils.showToastShort(L10n.t(context, "The activity log is empty"));
                return true;
            }
            ActivityLog.clear(context);
            Utils.showToastShort(L10n.t(context, "Activity log cleared"));
            return true;
        });
    }

    @Override protected void onBindView(View view) {
        super.onBindView(view);
        SettingsUi.styleTitleAndSummary(view);
    }
}
