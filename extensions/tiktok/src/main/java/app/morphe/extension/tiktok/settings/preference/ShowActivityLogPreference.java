/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.view.View;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ImmediateAction;
import app.morphe.extension.tiktok.inbox.ActivityLog;
import app.morphe.extension.tiktok.settings.L10n;

/** Opens the activity status log (#594): each person kept, with when TikTok showed them active. */
@SuppressWarnings("deprecation")
public final class ShowActivityLogPreference extends Preference implements ImmediateAction {
    /** The row's key, so the settings search can index it; no Setting has it. */
    static final String KEY = "action_show_activity_log";

    @Override public boolean actsOnTap() {
        return true;
    }

    public ShowActivityLogPreference(Context context) {
        super(context);
        setKey(KEY);
        setTitle(L10n.t(context, "Show the activity log"));
        setSummary(L10n.t(context, "Lists the people kept and when TikTok showed them as active, newest first."));
        setOnPreferenceClickListener(preference -> {
            if (ActivityLog.isEmpty(context)) {
                Utils.showToastShort(L10n.t(context, "The activity log is empty"));
                return true;
            }
            if (SettingsUi.dialogOpen(KEY, context)) return true;
            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle(L10n.t(context, "Activity log"))
                    .setMessage(ActivityLog.text(context))
                    .setNegativeButton(L10n.t(context, "Close"), null)
                    .show();
            SettingsUi.dialogOpened(KEY, context, dialog);
            SettingsUi.styleStandardAlertDialog(dialog);
            TextView log = dialog.findViewById(android.R.id.message);
            if (log != null) log.setTextIsSelectable(true);
            return true;
        });
    }

    @Override protected void onBindView(View view) {
        super.onBindView(view);
        SettingsUi.styleTitleAndSummary(view);
    }
}
