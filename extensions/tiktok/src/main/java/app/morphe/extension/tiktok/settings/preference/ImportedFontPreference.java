/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.preference.Preference;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.font.BuiltInFonts;
import app.morphe.extension.tiktok.font.ImportedFont;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.text.NumberFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The two rows under Use an imported font, and the same two under Use an imported emoji font:
 * one picks a font file and copies it into TikTok's files, the other removes it. The text font
 * has a third, which copies in one of the fonts that come with Hushfeed instead (#487).
 *
 * <p>The picker answers the settings page, the way the watch-history import does, and the copy
 * runs on a {@link DocumentOperation} worker so a file app that keeps it waiting can't hold the
 * row. Nothing replaces the imported font until the file has been read whole and Android has
 * made a face of it; a stop before then leaves the old one in place.
 */
@SuppressWarnings("deprecation")
public final class ImportedFontPreference extends Preference {
    static final int REQUEST_PICK = 7341;
    static final int REQUEST_PICK_EMOJI = 7342;
    static final String PICK_KEY = "action_import_font";
    static final String REMOVE_KEY = "action_remove_imported_font";
    /** What the restart row counts for a font file changed while the switch is on. */
    static final String RESTART_KEY = "hushfeed_imported_font_file";
    static final String EMOJI_PICK_KEY = "action_import_emoji_font";
    static final String EMOJI_REMOVE_KEY = "action_remove_imported_emoji_font";
    static final String EMOJI_RESTART_KEY = "hushfeed_imported_emoji_font_file";
    static final String BUILT_IN_KEY = "action_pick_builtin_font";

    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final CopyOnWriteArrayList<WeakReference<ImportedFontPreference>> ROWS =
            new CopyOnWriteArrayList<>();
    /** The picker is open. Main thread only. */
    private static boolean picking;
    /** The read the row waits on, until the font is installed. Main thread only. */
    private static DocumentOperation reading;

    /** Installing the checked font failed, as opposed to reading the picked file. */
    private static final class NotSaved extends IOException {
        NotSaved(IOException cause) {
            super("Could not keep the imported font", cause);
        }
    }

    private final boolean removes;
    private final boolean emoji;
    /** The row that picks one of the fonts that come with Hushfeed (#487). */
    private final boolean builtIn;

    private ImportedFontPreference(Context context, boolean removes, boolean emoji) {
        this(context, removes, emoji, false);
    }

    private ImportedFontPreference(Context context, boolean removes, boolean emoji, boolean builtIn) {
        super(context);
        this.removes = removes;
        this.emoji = emoji;
        this.builtIn = builtIn;
        setPersistent(false);
        if (builtIn) {
            setKey(BUILT_IN_KEY);
            setTitle(L10n.t(context, "Pick a built-in font"));
        } else if (emoji) {
            setKey(removes ? EMOJI_REMOVE_KEY : EMOJI_PICK_KEY);
            setTitle(removes ? L10n.t(context, "Remove the imported emoji font")
                    : L10n.t(context, "Import an emoji font file"));
        } else {
            setKey(removes ? REMOVE_KEY : PICK_KEY);
            setTitle(removes ? L10n.t(context, "Remove the imported font") : L10n.t(context, "Import a font file"));
        }
        ROWS.add(new WeakReference<>(this));
        refreshState();
        setOnPreferenceClickListener(preference -> {
            if (builtIn) {
                if (!BUSY.get()) showBuiltInFonts(getContext());
            } else if (removes) removeFont(getContext(), emoji);
            else if (offersStop()) stopWaiting(getContext());
            else if (!BUSY.get() && !picking && !heldAfterStop()) {
                TikTokPreferenceFragment.openImportedFontPicker(emoji);
            }
            return true;
        });
    }

    /** The row that picks a font file. */
    public static ImportedFontPreference pickRow(Context context) {
        return new ImportedFontPreference(context, false, false);
    }

    /** The row that removes the imported font. */
    public static ImportedFontPreference removeRow(Context context) {
        return new ImportedFontPreference(context, true, false);
    }

    /**
     * The row that picks one of the fonts that come with Hushfeed, or null where the patch put
     * none in TikTok's assets.
     */
    public static ImportedFontPreference builtInRow(Context context) {
        return BuiltInFonts.names(context).isEmpty() ? null : new ImportedFontPreference(context, false, false, true);
    }

    /** The row that picks an emoji font file. */
    public static ImportedFontPreference emojiPickRow(Context context) {
        return new ImportedFontPreference(context, false, true);
    }

    /** The row that removes the imported emoji font. */
    public static ImportedFontPreference emojiRemoveRow(Context context) {
        return new ImportedFontPreference(context, true, true);
    }

    private static ImportedFont fontFor(boolean emoji) {
        return emoji ? ImportedFont.EMOJI : ImportedFont.TEXT;
    }

    static void pickFile(TikTokPreferenceFragment fragment, boolean emoji) {
        if (BUSY.get() || picking) return;
        // Font files come with no MIME type a file app agrees on (font/ttf, application/x-font-ttf,
        // application/octet-stream), so every file is offered and the import checks the bytes.
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .setType("*/*");
        picking = true;
        refreshRows();
        try {
            fragment.startActivityForResult(intent, emoji ? REQUEST_PICK_EMOJI : REQUEST_PICK);
        } catch (RuntimeException failure) {
            picking = false;
            refreshRows();
            Logger.printException(() -> "Could not open the font file picker", failure);
            SettingsActionBanner.showNotice(fragment.getActivity(), L10n.t(
                    "This phone has no file picker, so there's no way to choose a file here"));
        }
    }

    static boolean onResult(TikTokPreferenceFragment fragment, int request, int result, Intent data) {
        if (request != REQUEST_PICK && request != REQUEST_PICK_EMOJI) return false;
        boolean emoji = request == REQUEST_PICK_EMOJI;
        ImportedFont font = fontFor(emoji);
        picking = false;
        Activity activity = fragment.getActivity();
        if (result != Activity.RESULT_OK || data == null || data.getData() == null
                || activity == null || !BUSY.compareAndSet(false, true)) {
            refreshRows();
            return true;
        }
        Context context = activity.getApplicationContext();
        WeakReference<Activity> window = new WeakReference<>(activity);
        Uri uri = data.getData();
        refreshRows();
        SettingsActionBanner.showNotice(activity, L10n.t(context, "Reading the font file"));
        reading = DocumentOperation.start(DocumentOperation.Kind.FONT_FILE, file -> {
            try {
                ContentResolver resolver = context.getContentResolver();
                ImportedFont.Incoming incoming = font.take(
                        context, file.openForRead(resolver, uri), displayName(resolver, uri));
                // Stopped while the file app had it: the stop gave the row back and said so.
                if (!file.commit()) {
                    incoming.discard();
                    return;
                }
                String name;
                try {
                    name = incoming.install();
                } catch (IOException failure) {
                    incoming.discard();
                    throw new NotSaved(failure);
                }
                Utils.runOnMainThread(() -> {
                    finish();
                    imported(TikTokPreferenceFragment.reportWindow(window, context), name, emoji);
                });
            } catch (Exception failure) {
                if (file.isStopped()) return;
                if (failure instanceof ImportedFont.Rejected) {
                    Logger.printInfo(() -> "Font import refused: " + failure.getMessage());
                } else {
                    Logger.printException(() -> "Could not import a font file", failure);
                }
                Utils.runOnMainThread(() -> {
                    finish();
                    SettingsActionBanner.showNotice(TikTokPreferenceFragment.reportWindow(window, context),
                            failureMessage(context, failure, font.limit()));
                });
            }
        }, ImportedFontPreference::refreshRows);
        if (reading == null) {
            // A file app still holding a stopped read keeps the next one from starting, and only
            // it letting go, or TikTok restarting, frees it.
            boolean held = DocumentOperation.busy(DocumentOperation.Kind.FONT_FILE);
            finish();
            SettingsActionBanner.showNotice(activity, held
                    ? L10n.t(context, "The file app still has the last file. Try again once it lets go, or restart TikTok.")
                    : L10n.t(context, "Couldn't start the import. Try again in a moment."));
        }
        return true;
    }

    /**
     * The built-in fonts, each name drawn in its own font. Picking one copies it in as the
     * imported font, the same as a file from the file app, and says so the same way.
     */
    static void showBuiltInFonts(Context context) {
        Activity activity = activityOf(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        List<String> names = BuiltInFonts.names(activity);
        if (names.isEmpty()) return;
        SettingsUi.syncDarkMode(activity);
        ArrayAdapter<String> rows = new ArrayAdapter<String>(activity, android.R.layout.select_dialog_item, names) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                View row = super.getView(position, recycled, parent);
                Typeface face = BuiltInFonts.face(getContext(), getItem(position));
                row.setTag(face);
                if (face != null && row instanceof TextView) ((TextView) row).setTypeface(face);
                return row;
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(L10n.t(activity, "Built-in fonts"))
                .setAdapter(rows, (picker, which) -> {
                    picker.dismiss();
                    installBuiltIn(activity, names.get(which));
                })
                .setNegativeButton(L10n.t(activity, "Cancel"), null)
                .create();
        dialog.setOnShowListener(ignored -> SettingsUi.styleStandardAlertDialog(dialog));
        dialog.show();
    }

    /** Copies the built-in font {@code name} in as the imported font, off the main thread. */
    static void installBuiltIn(Activity activity, String name) {
        if (!BUSY.compareAndSet(false, true)) return;
        Context context = activity.getApplicationContext();
        WeakReference<Activity> window = new WeakReference<>(activity);
        refreshRows();
        boolean started = Utils.runOnBackgroundThread(() -> {
            try {
                ImportedFont.Incoming incoming = ImportedFont.TEXT.take(
                        context, BuiltInFonts.open(context, name), BuiltInFonts.fileName(name));
                String kept;
                try {
                    kept = incoming.install();
                } catch (IOException failure) {
                    incoming.discard();
                    throw new NotSaved(failure);
                }
                Utils.runOnMainThread(() -> {
                    finish();
                    imported(TikTokPreferenceFragment.reportWindow(window, context), kept, false);
                });
            } catch (Exception failure) {
                Logger.printException(() -> "Could not use the built-in font " + name, failure);
                Utils.runOnMainThread(() -> {
                    finish();
                    SettingsActionBanner.showNotice(TikTokPreferenceFragment.reportWindow(window, context),
                            failureMessage(context, failure, ImportedFont.TEXT.limit()));
                });
            }
        });
        if (!started) {
            finish();
            SettingsActionBanner.showNotice(activity, L10n.t(context, "Couldn't start the import. Try again in a moment."));
        }
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** The name the file app shows for the document, or null when it gives none. */
    private static String displayName(ContentResolver resolver, Uri uri) {
        String[] columns = {OpenableColumns.DISPLAY_NAME};
        // From Android 8 a DocumentsProvider implements only the Bundle form of query.
        try (Cursor cursor = Build.VERSION.SDK_INT >= 26
                ? resolver.query(uri, columns, null, null)
                : resolver.query(uri, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
            return column < 0 || cursor.isNull(column) ? null : cursor.getString(column);
        } catch (RuntimeException failure) {
            Logger.printInfo(() -> "Could not read the picked font's name: " + failure);
            return null;
        }
    }

    /** What the reader is told once a font is in. A change the switch draws owes a restart. */
    private static void imported(Context window, String name, boolean emoji) {
        if (emoji ? Settings.IMPORTED_EMOJI_FONT.get() : Settings.IMPORTED_FONT.get()) {
            TikTokPreferenceFragment.noteFileRestartPending(emoji ? EMOJI_RESTART_KEY : RESTART_KEY);
            SettingsActionBanner.showRestart(window, L10n.f(window,
                    "%1$s is imported. Restart TikTok to see it.", name));
        } else if (emoji) {
            SettingsActionBanner.showNotice(window, L10n.f(window,
                    "%1$s is imported. Turn on Use an imported emoji font to see it.", name));
        } else {
            SettingsActionBanner.showNotice(window, L10n.f(window,
                    "%1$s is imported. Turn on Use an imported font to see it.", name));
        }
    }

    private static void removeFont(Context context, boolean emoji) {
        ImportedFont font = fontFor(emoji);
        String name = font.fileName(context);
        if (name == null || BUSY.get()) {
            refreshRows();
            return;
        }
        boolean gone = font.clear(context);
        refreshRows();
        if (!gone) {
            SettingsActionBanner.showNotice(context, L10n.t(context,
                    "Couldn't remove the imported font. Try again."));
        } else if (emoji ? Settings.IMPORTED_EMOJI_FONT.get() : Settings.IMPORTED_FONT.get()) {
            TikTokPreferenceFragment.noteFileRestartPending(emoji ? EMOJI_RESTART_KEY : RESTART_KEY);
            SettingsActionBanner.showRestart(context, L10n.f(context,
                    "%1$s is removed. Restart TikTok to see the change.", name));
        } else {
            SettingsActionBanner.showNotice(context, L10n.f(context, "%1$s is removed", name));
        }
    }

    static String failureMessage(Context context, Exception failure, long limit) {
        if (failure instanceof NotSaved) return L10n.t(context,
                "Couldn't save the font in TikTok's storage. Free up some space and try again.");
        if (!(failure instanceof ImportedFont.Rejected)) return L10n.t(context,
                "Couldn't read that file. Choose it again.");
        if (((ImportedFont.Rejected) failure).reason == ImportedFont.Reason.TOO_LARGE) {
            return L10n.f(context, "That file is larger than %1$s MB. Choose a smaller font file.",
                    NumberFormat.getInstance().format(limit / (1024 * 1024)));
        }
        return L10n.t(context, "That file isn't a font Android can use. Choose a .ttf or .otf file.");
    }

    /** Whether the read has kept the row waiting long enough to offer a stop, and stopping still can. */
    private static boolean offersStop() {
        DocumentOperation acting = reading;
        return acting != null && acting.offersStop();
    }

    private static boolean heldAfterStop() {
        return DocumentOperation.heldAfterStop(DocumentOperation.Kind.FONT_FILE);
    }

    /** Stops waiting on a file app that has kept the read waiting. The old font stays. */
    private static void stopWaiting(Context window) {
        DocumentOperation acting = reading;
        if (acting == null || acting.stop() != DocumentOperation.Stage.STOPPED) {
            refreshRows();
            return;
        }
        finish();
        SettingsActionBanner.showNotice(window, L10n.t(window,
                "Stopped waiting for the file app. Nothing was imported."));
    }

    private static void finish() {
        BUSY.set(false);
        reading = null;
        refreshRows();
    }

    private static void refreshRows() {
        for (WeakReference<ImportedFontPreference> held : ROWS) {
            ImportedFontPreference row = held.get();
            if (row == null) ROWS.remove(held);
            else row.refreshState();
        }
    }

    private void refreshState() {
        Context context = getContext();
        ImportedFont font = fontFor(emoji);
        if (builtIn) {
            setEnabled(!BUSY.get());
            setSummary(BUSY.get() ? L10n.t(context, "Reading the font file") : L10n.f(context,
                    "Pick one of %1$s fonts that come with Metra. Each is shown in its own style.",
                    NumberFormat.getInstance().format(BuiltInFonts.names(context).size())));
            return;
        }
        String name = font.fileName(context);
        if (removes) {
            setEnabled(name != null && !BUSY.get());
            setSummary(name != null
                    ? L10n.f(context, "Deletes %1$s from TikTok's storage.", name)
                    : emoji ? L10n.t(context, "No emoji font is imported")
                    : L10n.t(context, "No font is imported"));
            return;
        }
        boolean stoppable = offersStop();
        boolean held = !BUSY.get() && heldAfterStop();
        setEnabled(stoppable || !BUSY.get() && !picking && !held);
        setSummary(stoppable ? L10n.t(context, "Still waiting for the file app. Tap to stop waiting.")
                : BUSY.get() ? L10n.t(context, "Reading the font file")
                : held ? L10n.t(context,
                        "Waiting for the file app to let go of the last file. Restart TikTok if it doesn't.")
                : name != null ? L10n.f(context, "Imported: %1$s. Pick another file to replace it.", name)
                : L10n.f(context, "Pick a .ttf or .otf file of up to %1$s MB.",
                        NumberFormat.getInstance().format(font.limit() / (1024 * 1024))));
    }

    @Override protected void onBindView(View view) {
        refreshState();
        super.onBindView(view);
        SettingsUi.styleTitleAndSummary(view);
    }
}
