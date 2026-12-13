/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.theme.AccentColors;

/**
 * A color row in Hushfeed settings (#591). Tapping it lists As patched and the presets, and its
 * last entry, Custom, opens an editor: a color code field with a swatch under it and hue and
 * brightness sliders that move with what's typed and type what they're moved to. The setting
 * keeps a preset's name or the typed code, and the row reads either back by name.
 */
@SuppressWarnings("deprecation")
public final class ColorPickPreference extends InputTextPreference {
    /** The color a typed one shows as, for a row whose build can only come close, or null for none. */
    public interface LandsOn {
        @Nullable
        Integer color(int typed);
    }

    /** Hue runs round the wheel in degrees, brightness from black to full in percent. */
    static final int HUE_MAX = 359;
    static final int BRIGHTNESS_MAX = 100;

    /** The saturation a gray takes when the hue moves, so the hue shows. */
    private static final float GRAY_START_SATURATION = 0.8f;

    @Nullable
    private String[] values;
    @Nullable
    private String[] labels;
    @Nullable
    private final LandsOn landsOn;

    @Nullable
    View swatch;
    @Nullable
    SeekBar hue;
    @Nullable
    SeekBar brightness;
    private float saturation = GRAY_START_SATURATION;
    /** True while the sliders write the field, so the field doesn't move them back. */
    private boolean sliding;
    @Nullable
    private TextWatcher colorWatcher;

    /**
     * @param labels  each choice's name, translated here, As patched first
     * @param values  what the setting saves for each choice
     * @param landsOn the color a typed one shows as, or null when it shows as typed
     */
    public ColorPickPreference(Context context, String title, String summary, StringSetting setting,
                               String[] labels, String[] values, @Nullable LandsOn landsOn) {
        super(context, title, summary, setting);
        this.landsOn = landsOn;
        String[] shown = new String[labels.length];
        for (int at = 0; at < labels.length; at++) shown[at] = L10n.t(context, labels[at]);
        this.labels = shown;
        this.values = values.clone();
        withChoices(shown, this.values, "Custom");
        withNameKeyboard();
        getEditText().setHint("#2D7FF9");
        withCheck(typed -> isChoice(typed) || AccentColors.parse(typed) != null
                ? null
                : L10n.t(context, "Type a color code of six hex digits, like #2D7FF9."));
        withPreview(this::closestNote);
        refreshSummary();
    }

    private boolean isChoice(String value) {
        if (values == null) return false;
        for (String choice : values) {
            if (choice.equals(value)) return true;
        }
        return false;
    }

    @Override
    protected String shownValue(String value) {
        if (values != null && labels != null) {
            for (int at = 0; at < values.length; at++) {
                if (values[at].equals(value)) return labels[at];
            }
        }
        Integer typed = AccentColors.parse(value);
        return typed == null ? value : AccentColors.hex(typed);
    }

    /** The color [typed] shows as: where the build comes closest, or itself. Null when it isn't a color. */
    @Nullable
    Integer shownColor(String typed) {
        Integer rgb = AccentColors.parse(typed);
        if (rgb == null || landsOn == null) return rgb;
        Integer close = landsOn.color(rgb);
        return close == null ? rgb : close;
    }

    @Nullable
    private String closestNote(String typed) {
        Integer rgb = AccentColors.parse(typed);
        Integer shown = shownColor(typed);
        if (rgb == null || shown == null || shown.intValue() == rgb.intValue()) return null;
        return L10n.f(getContext(), "TikTok shows %1$s, the closest color this build carries.", AccentColors.hex(shown));
    }

    @Override
    protected View onCreateDialogView() {
        View view = super.onCreateDialogView();
        if (!(view instanceof LinearLayout)) return view;
        LinearLayout box = (LinearLayout) view;
        Context context = getContext();

        View shown = new View(context);
        LinearLayout.LayoutParams swatchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, SettingsUi.dp(context, 44));
        swatchParams.setMargins(0, SettingsUi.dp(context, 12), 0, 0);
        box.addView(shown, swatchParams);
        swatch = shown;

        hue = addSlider(box, context, "Hue", HUE_MAX);
        brightness = addSlider(box, context, "Brightness", BRIGHTNESS_MAX);

        EditText field = getEditText();
        if (colorWatcher != null) field.removeTextChangedListener(colorWatcher);
        colorWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            }

            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
            }

            @Override public void afterTextChanged(Editable text) {
                showTyped(String.valueOf(text));
            }
        };
        field.addTextChangedListener(colorWatcher);
        return view;
    }

    private SeekBar addSlider(LinearLayout box, Context context, String name, int max) {
        TextView label = SettingsUi.text(context, L10n.t(context, name), SettingsUi.TEXT_BODY_SMALL,
                SettingsUi.textSecondary(), android.graphics.Typeface.NORMAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.setMargins(0, SettingsUi.dp(context, 12), 0, 0);
        box.addView(label, labelParams);

        SeekBar slider = new SeekBar(context);
        slider.setMax(max);
        slider.setContentDescription(L10n.t(context, name));
        ColorStateList tint = ColorStateList.valueOf(SettingsUi.accent());
        slider.setProgressTintList(tint);
        slider.setThumbTintList(tint);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) slid(bar == hue);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        box.addView(slider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return slider;
    }

    @Override
    protected void onBindDialogView(View view) {
        super.onBindDialogView(view);
        // A preset opens on its own code, so the sliders start where its color is.
        EditText field = getEditText();
        String saved = String.valueOf(field.getText()).trim();
        Integer color = AccentColors.colorOf(saved);
        if (AccentColors.parse(saved) == null) field.setText(color == null ? "" : AccentColors.hex(color));
        showTyped(String.valueOf(field.getText()));
    }

    /**
     * A slider was moved: its color goes into the field, which the swatch then follows. A gray
     * takes on some color when the hue moves, so the hue shows.
     */
    void slid(boolean hueMoved) {
        if (hue == null || brightness == null) return;
        if (hueMoved && saturation < 0.05f) saturation = GRAY_START_SATURATION;
        float[] hsv = {hue.getProgress(), saturation, brightness.getProgress() / (float) BRIGHTNESS_MAX};
        String typed = AccentColors.hex(Color.HSVToColor(hsv));
        EditText field = getEditText();
        sliding = true;
        try {
            field.setText(typed);
            field.setSelection(typed.length());
        } finally {
            sliding = false;
        }
    }

    /** The swatch shows what [typed] shows as, and unless the sliders typed it, they move to it. */
    private void showTyped(String typed) {
        Integer shown = shownColor(typed);
        if (swatch != null) {
            GradientDrawable fill = new GradientDrawable();
            fill.setCornerRadius(SettingsUi.dp(getContext(), SettingsUi.RADIUS_SETTINGS_FIELD));
            fill.setColor(shown == null ? Color.TRANSPARENT : 0xFF000000 | shown);
            fill.setStroke(SettingsUi.dp(getContext(), 1), SettingsUi.divider());
            swatch.setBackground(fill);
            swatch.setContentDescription(shown == null ? null : AccentColors.hex(shown));
        }
        Integer rgb = AccentColors.parse(typed);
        if (sliding || rgb == null || hue == null || brightness == null) return;
        float[] hsv = new float[3];
        Color.colorToHSV(0xFF000000 | rgb, hsv);
        saturation = hsv[1];
        hue.setProgress(Math.round(hsv[0]) % (HUE_MAX + 1));
        brightness.setProgress(Math.round(hsv[2] * BRIGHTNESS_MAX));
    }
}
