/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.view.View;
import app.morphe.extension.shared.settings.preference.ImmediateAction;
import app.morphe.extension.tiktok.download.SavedStickerSaves;
import app.morphe.extension.tiktok.settings.L10n;

/**
 * Saves every sticker on the Saved stickers page to the sticker folder at once (#597). The run
 * has its own progress row and says how it went when it's done, so the row only starts it.
 */
@SuppressWarnings("deprecation")
public final class SaveSavedStickersPreference extends Preference implements ImmediateAction {
    @Override public boolean actsOnTap() {
        return true;
    }

    public SaveSavedStickersPreference(Context context) {
        super(context);
        // A key so the settings search can index this row; no Setting has it.
        setKey("action_save_saved_stickers");
        setTitle(L10n.t(context, "Save all saved stickers"));
        setSummary(L10n.t(context, "Saves every sticker on your Saved stickers page to the sticker "
                + "folder, moving ones included. Ones saved here before are skipped."));
        setOnPreferenceClickListener(preference -> {
            SavedStickerSaves.saveAll(context);
            return true;
        });
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);
        SettingsUi.styleTitleAndSummary(view);
    }
}
