/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Fragment;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.comment.StickerCreator;
import app.morphe.extension.tiktok.download.ScrollLoader;
import app.morphe.extension.tiktok.download.WholeProfileSave;
import app.morphe.extension.tiktok.profile.LocalOtherProfiles.Name;
import app.morphe.extension.tiktok.profile.LocalOtherProfiles.Picture;
import app.morphe.extension.tiktok.profile.LocalProfileCounts.Metric;
import app.morphe.extension.tiktok.profile.LocalProfileCounts.SaveResult;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.SettingsUi;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.EnumMap;
import java.util.Map;

/**
 * The Edit on this phone button under the @username on someone else's profile, and the editor it
 * opens (#549): a display name and @username (#599), three counts, a profile picture and a cover
 * for that account, kept on this phone. Pictures are kept the moment they're picked; Use TikTok's
 * puts the profile back at once.
 */
public final class LocalOtherProfileEditor {
    public static final String EDIT = "Edit on this phone";
    static final String SUMMARY = "Leave a field empty to show TikTok's own value. Only this phone shows "
            + "these, and nothing is sent to TikTok.";
    static final String PICKER_TAG = "hushfeed_local_profile_picker";
    /** The open editor's status line, where a picked picture says how it went. Main thread only. */
    private static WeakReference<TextView> status = new WeakReference<>(null);

    private LocalOtherProfileEditor() {}

    /** Styles the label FollowStatus placed as a small outlined button that opens the editor. */
    static void dress(TextView pill, String uid, String handle) {
        Context context = pill.getContext();
        int color = pill.getCurrentTextColor();
        int ink = Color.rgb(Color.red(color), Color.green(color), Color.blue(color));
        pill.setTextColor(ink);
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(Color.TRANSPARENT);
        outline.setCornerRadius(SettingsUi.dp(context, 12));
        outline.setStroke(Math.max(1, SettingsUi.dp(context, 1)), Color.argb(110, Color.red(ink), Color.green(ink), Color.blue(ink)));
        pill.setBackground(outline);
        int side = SettingsUi.dp(context, 10), top = SettingsUi.dp(context, 3);
        pill.setPadding(side, top, side, top);
        ViewGroup.LayoutParams params = pill.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            int gap = SettingsUi.dp(context, 6);
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) params;
            if (margins.topMargin != gap) {
                margins.topMargin = gap;
                pill.setLayoutParams(margins);
            }
        }
        pill.setClickable(true);
        SettingsUi.markAsButton(pill);
        pill.setOnClickListener(view -> open(view, uid, handle));
        HookStatus.bound(LocalOtherProfiles.FAMILY, "edit button");
    }

    /** Opens the editor for this profile over TikTok's screen. Never throws. */
    static void open(View from, String uid, String handle) {
        try {
            Activity activity = activityOf(from.getContext());
            if (activity == null) activity = Utils.getVisibleActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            show(activity, uid, handle);
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not open the editor", error);
        }
    }

    /**
     * Whether Edit on this phone also sits under the @username (#599). Builds whose share sheet
     * gets Hushfeed's rows have it there, so the page keeps it only with its own switch on.
     */
    static boolean onPage() {
        return !SettingsStatus.copyIdsEnabled || Settings.LOCAL_OTHER_PROFILE_BUTTON.get();
    }

    /**
     * From Edit on this phone in the share sheet of someone else's profile (#599), with the
     * button that was tapped: closes the sheet the way Back does, then opens the editor over the
     * profile once it has focus again. Never throws.
     */
    public static void openFromSheet(@Nullable String uid, @Nullable String handle, @Nullable View button) {
        try {
            Activity activity = Utils.getVisibleActivity();
            if (uid == null || handle == null || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            HookStatus.bound(LocalOtherProfiles.FAMILY, "share sheet edit");
            View sheet = button == null ? null : button.getRootView();
            if (sheet != null && sheet != activity.getWindow().getDecorView()) WholeProfileSave.closeSheet(sheet);
            ScrollLoader.whenFocused(activity, WholeProfileSave.SHEET_WAIT_MS, () -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) show(activity, uid, handle);
            }, () -> Utils.showToastLong(L10n.t("Close the share sheet and try again")));
        } catch (Throwable error) {
            Logger.printException(() -> "Local edits on other profiles: could not open the editor from the share sheet", error);
        }
    }

    static AlertDialog show(Activity activity, String uid, String handle) {
        SettingsUi.syncDarkMode(activity);
        Context context = activity;
        Map<Metric, EditText> editors = new EnumMap<>(Metric.class);
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        int padding = SettingsUi.dp(context, 22);
        form.setPadding(padding, padding, padding, padding);
        TextView heading = SettingsUi.text(context, shownHandle(handle), SettingsUi.TEXT_HEADLINE,
                SettingsUi.textPrimary(), Typeface.BOLD);
        SettingsUi.markDialogHeading(heading);
        form.addView(heading);
        TextView summary = SettingsUi.text(context, L10n.t(context, SUMMARY), SettingsUi.TEXT_BODY_SMALL,
                SettingsUi.textSecondary(), Typeface.NORMAL);
        summary.setPadding(0, SettingsUi.dp(context, 12), 0, SettingsUi.dp(context, 8));
        form.addView(summary);
        Map<Name, EditText> names = new EnumMap<>(Name.class);
        for (Name which : Name.values()) {
            TextView label = SettingsUi.text(context, L10n.t(context, which.title), SettingsUi.TEXT_BODY,
                    SettingsUi.textPrimary(), Typeface.NORMAL);
            label.setPadding(0, SettingsUi.dp(context, 12), 0, 0);
            form.addView(label);
            EditText editor = new EditText(context);
            editor.setTag("local_other_profile_" + which.key);
            editor.setSingleLine(true);
            editor.setInputType(which == Name.USERNAME
                    ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(LocalOtherProfiles.NAME_LENGTH * 2)});
            SettingsUi.styleEditText(editor);
            SettingsUi.labelEditor(label, editor);
            editor.setText(LocalOtherProfiles.nameValue(uid, which));
            form.addView(editor, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            names.put(which, editor);
        }
        for (Metric metric : Metric.values()) {
            TextView label = SettingsUi.text(context, L10n.t(context, metric.title), SettingsUi.TEXT_BODY,
                    SettingsUi.textPrimary(), Typeface.NORMAL);
            label.setPadding(0, SettingsUi.dp(context, 12), 0, 0);
            form.addView(label);
            EditText editor = new EditText(context);
            editor.setTag("local_other_profile_" + metric.key);
            editor.setInputType(InputType.TYPE_CLASS_NUMBER);
            // One digit more than any count, so an oversized paste is refused rather than cut short.
            editor.setFilters(new InputFilter[]{new InputFilter.LengthFilter(20)});
            SettingsUi.styleEditText(editor);
            SettingsUi.labelEditor(label, editor);
            editor.setText(LocalOtherProfiles.value(uid, metric));
            form.addView(editor, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            editors.put(metric, editor);
        }
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wide.topMargin = SettingsUi.dp(context, 12);
        Button avatar = new Button(context);
        avatar.setTag("local_other_profile_pick_avatar");
        avatar.setText(L10n.t(context, "Pick a profile picture"));
        SettingsUi.styleActionButton(avatar, false);
        avatar.setOnClickListener(view -> pick(activity, uid, Picture.AVATAR));
        form.addView(avatar, wide);
        Button cover = new Button(context);
        cover.setTag("local_other_profile_pick_cover");
        cover.setText(L10n.t(context, "Pick a cover"));
        SettingsUi.styleActionButton(cover, false);
        cover.setOnClickListener(view -> pick(activity, uid, Picture.COVER));
        form.addView(cover, new LinearLayout.LayoutParams(wide));
        TextView line = SettingsUi.text(context, "", SettingsUi.TEXT_BODY_SMALL, SettingsUi.textSecondary(), Typeface.NORMAL);
        line.setTag("local_other_profile_status");
        line.setPadding(0, SettingsUi.dp(context, 8), 0, 0);
        line.setVisibility(View.GONE);
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(line);
        status = new WeakReference<>(line);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(form);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(scroll)
                .setPositiveButton(L10n.t(context, "Save"), null)
                .setNeutralButton(L10n.t(context, "Use TikTok's"), null)
                .setNegativeButton(L10n.t(context, "Cancel"), null)
                .create();
        dialog.setOnShowListener(ignored -> {
            SettingsUi.styleStandardAlertDialog(dialog);
            SettingsUi.submitOnDone(editors.get(Metric.LIKES), dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> save(dialog, uid, editors, names));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                Context app = activity.getApplicationContext();
                // TikTok laid the header out around a kept cover, so its own comes back on a reopen.
                // Everything else shows TikTok's again at once (#600).
                boolean keptCover = LocalOtherProfiles.hasPicture(app, uid, Picture.COVER);
                boolean gone = LocalOtherProfiles.reset(app, uid);
                Utils.showToastShort(!gone ? L10n.t(app, "Couldn't save these choices. Try again.")
                        : keptCover ? L10n.t(app, "Reset to TikTok's. Open the profile again.")
                        : L10n.t(app, "Reset to TikTok's"));
                if (gone) dialog.dismiss();
            });
        });
        dialog.setOnDismissListener(ignored -> {
            if (status.get() == line) status = new WeakReference<>(null);
        });
        dialog.show();
        return dialog;
    }

    /** The handle the way TikTok shows it over a profile, with its at sign. */
    private static String shownHandle(String handle) {
        return handle.startsWith("@") ? handle : "@" + handle;
    }

    private static void save(AlertDialog dialog, String uid, Map<Metric, EditText> editors, Map<Name, EditText> names) {
        Context context = dialog.getContext();
        Map<Metric, String> values = new EnumMap<>(Metric.class);
        for (Metric metric : Metric.values()) {
            EditText editor = editors.get(metric);
            String text = editor.getText().toString();
            if (!LocalProfileCounts.validValue(metric, text)) {
                SettingsUi.reportFieldError(editor, L10n.f(context,
                        "Use a whole number from 0 to %1$s, or leave the field empty.",
                        NumberFormat.getIntegerInstance().format(metric.maximum)));
                return;
            }
            SettingsUi.clearFieldError(editor);
            values.put(metric, text);
        }
        Map<Name, String> kept = new EnumMap<>(Name.class);
        for (Name which : Name.values()) kept.put(which, names.get(which).getText().toString());
        Context app = context.getApplicationContext();
        SaveResult result = LocalOtherProfiles.saveProfile(uid, values, kept);
        // Names and counts change on the open profile right away; only a cover the header has no
        // banner for waits for the profile to open again (#600).
        Utils.showToastShort(result != SaveResult.SAVED ? L10n.t(app, "Couldn't save these choices. Try again.")
                : LocalOtherProfiles.coverWaits(app, uid) ? L10n.t(app, "Saved. Open the profile again.")
                : L10n.t(app, "Saved"));
        if (result == SaveResult.SAVED) dialog.dismiss();
    }

    private static void pick(Activity activity, String uid, Picture kind) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (activity.getFragmentManager().findFragmentByTag(PICKER_TAG) != null) return;
        Picker picker = new Picker();
        Bundle arguments = new Bundle();
        arguments.putString(Picker.UID, uid);
        arguments.putString(Picker.KIND, kind.name());
        picker.setArguments(arguments);
        activity.getFragmentManager().beginTransaction().add(picker, PICKER_TAG).commitAllowingStateLoss();
    }

    /** Reads and keeps the picked picture on a worker, then says how it went. */
    static void keepPicked(Context app, Uri uri, String uid, Picture kind) {
        boolean queued = Utils.runOnBackgroundThread(() -> {
            String problem = null;
            try {
                LocalOtherProfiles.Prepared prepared = LocalOtherProfiles.prepare(
                        app.getContentResolver().openInputStream(uri), kind);
                try {
                    LocalOtherProfiles.keep(app, uid, prepared);
                } catch (IOException failure) {
                    Logger.printException(() -> "Local edits on other profiles: could not keep a picture", failure);
                    problem = L10n.t(app, "Couldn't save the picture in TikTok's storage. Free up some space and try again.");
                }
            } catch (CustomBadge.Rejected refused) {
                Logger.printInfo(() -> "Local edits on other profiles: picture refused: " + refused.getMessage());
                problem = refused.tooLarge
                        ? L10n.f(app, "That picture is larger than %1$s MB. Choose a smaller one.",
                                NumberFormat.getInstance().format(CustomBadge.MAX_BYTES / (1024 * 1024)))
                        : L10n.t(app, "That file isn't a picture this phone can open. Choose a PNG, JPEG or WebP.");
            } catch (Exception | OutOfMemoryError failure) {
                Logger.printException(() -> "Local edits on other profiles: could not read a picture", failure);
                problem = L10n.t(app, "Couldn't read that file. Choose it again.");
            }
            String detail = problem;
            Utils.runOnMainThread(() -> report(app, detail));
        });
        if (!queued) report(app, L10n.t(app, "Couldn't read that file. Choose it again."));
    }

    /**
     * In the editor's status line while it's open, where the whole reason fits. Once it's
     * closed, a short toast that says only whether it worked, since the reasons run past two lines.
     */
    private static void report(Context app, @Nullable String problem) {
        boolean kept = problem == null;
        TextView line = status.get();
        if (line != null && line.isAttachedToWindow()) {
            line.setText(kept ? L10n.t(app, "Picture saved on this phone") : problem);
            line.setVisibility(View.VISIBLE);
            return;
        }
        Utils.showToastShort(kept ? L10n.t(app, "Picture saved on this phone")
                : L10n.t(app, "Couldn't use that picture. Pick another."));
    }

    @Nullable private static Activity activityOf(Context context) {
        for (Context current = context; current instanceof ContextWrapper; current = ((ContextWrapper) current).getBaseContext()) {
            if (current instanceof Activity) return (Activity) current;
        }
        return null;
    }

    /** Opens the photo picker for one profile's picture, hands the result on, and removes itself. */
    public static final class Picker extends Fragment {
        static final int REQUEST = 0x15D;
        static final String UID = "uid", KIND = "kind";

        public Picker() {
        }

        @Override
        public void onCreate(Bundle state) {
            super.onCreate(state);
            if (state != null) return;
            try {
                startActivityForResult(StickerCreator.pickIntent(), REQUEST);
            } catch (RuntimeException error) {
                leave();
                Logger.printException(() -> "Local edits on other profiles: could not open the photo picker", error);
                Utils.showToastShort(L10n.t("Couldn't open your photos. Try again."));
            }
        }

        @Override
        public void onActivityResult(int request, int result, Intent data) {
            if (request != REQUEST) return;
            Activity activity = getActivity();
            Bundle arguments = getArguments();
            leave();
            Uri uri = result == Activity.RESULT_OK && data != null ? data.getData() : null;
            if (uri == null || activity == null || arguments == null) return;
            String uid = arguments.getString(UID);
            Picture kind;
            try {
                kind = Picture.valueOf(arguments.getString(KIND, ""));
            } catch (IllegalArgumentException unknown) {
                return;
            }
            if (uid != null) keepPicked(activity.getApplicationContext(), uri, uid, kind);
        }

        private void leave() {
            if (getFragmentManager() != null) getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
        }
    }
}
