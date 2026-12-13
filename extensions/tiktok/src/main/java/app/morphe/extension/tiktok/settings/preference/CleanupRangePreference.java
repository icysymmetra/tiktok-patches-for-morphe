/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.preference.Preference;
import android.view.View;

import java.util.Calendar;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.privacy.CleanupRange;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * The date range the Privacy page's whole-list removals take (#598): Everything, Older than a
 * date, Newer than a date or Between two dates, the days picked on the phone's own calendar.
 * Picked comments and the unfollows don't use it. A picker closed before its day is set leaves
 * the range as it was.
 */
@SuppressWarnings("deprecation")
public final class CleanupRangePreference extends Preference {
    /** For the settings search; the range itself is saved under its setting's own key. */
    static final String KEY = "action_cleanup_range";
    static final String[] CHOICES = {"Everything", "Older than a date", "Newer than a date", "Between two dates"};

    public CleanupRangePreference(Context context) {
        super(context);
        setKey(KEY);
        setPersistent(false);
        setTitle(L10n.t(context, "Date range"));
        showRange();
        setOnPreferenceClickListener(preference -> {
            openChoices();
            return true;
        });
    }

    /** The range set now, and on a line under it what each list goes by. */
    void showRange() {
        Context context = getContext();
        setSummary(CleanupRange.saved().label(context) + "\n"
                + L10n.t(context, "Reposts and comments go by when you made them. Likes and Favorites "
                + "go by the video's post date, since TikTok doesn't say when you liked or saved one."));
    }

    void openChoices() {
        Context context = getContext();
        try {
            String[] labels = new String[CHOICES.length];
            for (int index = 0; index < CHOICES.length; index++) labels[index] = L10n.t(context, CHOICES[index]);
            CleanupRange now = CleanupRange.saved();
            AlertDialog dialog = new AlertDialog.Builder(context)
                    .setTitle(L10n.t(context, "Date range"))
                    .setSingleChoiceItems(labels, now.mode.ordinal(), (shown, which) -> {
                        shown.dismiss();
                        picked(CleanupRange.Mode.values()[which], now);
                    })
                    .setNegativeButton(L10n.t(context, "Cancel"), null)
                    .create();
            dialog.setOnShowListener(ignored -> SettingsUi.styleStandardAlertDialog(dialog));
            dialog.show();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not open the date range choices", failure);
        }
    }

    private void picked(CleanupRange.Mode mode, CleanupRange now) {
        switch (mode) {
            case OLDER:
                pickDay(now.from, null, "Pick a day", day -> save(CleanupRange.older(day)));
                break;
            case NEWER:
                pickDay(now.from, null, "Pick a day", day -> save(CleanupRange.newer(day)));
                break;
            case BETWEEN:
                // The first day, then the last, which can't be before it.
                pickDay(now.from, null, "Pick the first day", first -> pickDay(
                        now.mode == CleanupRange.Mode.BETWEEN ? now.to : first, first, "Pick the last day",
                        last -> save(CleanupRange.between(first, last))));
                break;
            default:
                save(CleanupRange.EVERYTHING);
                break;
        }
    }

    interface DayPicked {
        void picked(String day);
    }

    /**
     * The phone's date picker on {@code shown} (today when null), no earlier than {@code earliest}
     * and no later than today.
     */
    DatePickerDialog pickDay(String shown, String earliest, String title, DayPicked then) {
        Context context = getContext();
        Calendar start = Calendar.getInstance();
        int[] day = dayParts(shown);
        if (day != null) start.set(day[0], day[1] - 1, day[2]);
        int theme = SettingsUi.isDarkMode()
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
        DatePickerDialog picker = new DatePickerDialog(context, theme,
                (view, year, month, dayOfMonth) -> then.picked(CleanupRange.dayOf(year, month + 1, dayOfMonth)),
                start.get(Calendar.YEAR), start.get(Calendar.MONTH), start.get(Calendar.DAY_OF_MONTH));
        int[] floor = dayParts(earliest);
        if (floor != null) {
            Calendar first = Calendar.getInstance();
            first.clear();
            first.set(floor[0], floor[1] - 1, floor[2]);
            picker.getDatePicker().setMinDate(first.getTimeInMillis());
        }
        picker.getDatePicker().setMaxDate(System.currentTimeMillis());
        picker.setTitle(L10n.t(context, title));
        picker.show();
        return picker;
    }

    private static int[] dayParts(String day) {
        CleanupRange parsed = day == null ? null : CleanupRange.older(day);
        if (parsed == null || parsed.everything()) return null;
        return new int[]{Integer.parseInt(day.substring(0, 4)), Integer.parseInt(day.substring(5, 7)),
                Integer.parseInt(day.substring(8, 10))};
    }

    private void save(CleanupRange range) {
        Settings.ACCOUNT_CLEANUP_RANGE.save(range.saveText());
        showRange();
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        app.morphe.extension.tiktok.Utils.setTitleAndSummaryColor(view);
    }
}
