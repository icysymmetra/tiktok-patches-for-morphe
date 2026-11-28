/*
 * Copyright 2026 Metra contributors
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.adskip;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** The editor's and the list's shared look: a dark sheet, TikTok's red accent, round chips. */
final class AdSkipUi {
    // Read the TikTok activity configuration, not the phone or Morphe settings override.
    private static java.lang.ref.WeakReference<android.app.Activity> host = new java.lang.ref.WeakReference<>(null);

    static void useHost(android.app.Activity activity) { host = new java.lang.ref.WeakReference<>(activity); }

    private static boolean dark() {
        android.app.Activity activity = host.get();
        if (activity == null) return true;
        int mode = activity.getResources().getConfiguration().uiMode;
        return (mode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    static int fullscreenTheme(android.app.Activity activity) {
        useHost(activity);
        return dark() ? android.R.style.Theme_Material_NoActionBar_Fullscreen
                : android.R.style.Theme_Material_Light_NoActionBar_Fullscreen;
    }

    static int alertTheme() {
        return dark() ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
    }

    static void styleSystemBars(android.view.Window window) {
        View decor = window.getDecorView();
        int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(dark() ? decor.getSystemUiVisibility() & ~mask
                : decor.getSystemUiVisibility() | mask);
    }

    static int bg() { return dark() ? 0xFF101013 : 0xFFF6F6F8; }
    static int surface() { return dark() ? 0xFF1C1C21 : 0xFFFFFFFF; }
    static int surface_hi() { return dark() ? 0xFF303037 : 0xFFE9E9EF; }
    static int text() { return dark() ? 0xFFF5F5F7 : 0xFF17171C; }
    static int text_2() { return dark() ? 0xFFB4B4BE : 0xFF555563; }
    static int accent() { return dark() ? 0xFFFF7390 : 0xFFB90F3D; }
    private static int filledAccent() { return dark() ? 0xFFCF1947 : 0xFFB90F3D; }
    static int good() { return dark() ? 0xFF6FE9A6 : 0xFF00613A; }
    static int warn() { return dark() ? 0xFFFFC164 : 0xFF854800; }
    static int ripple() { return dark() ? 0x30FFFFFF : 0x24000000; }
    static int divider() { return dark() ? 0x30FFFFFF : 0x26000000; }
    static int noticeBackground() { return dark() ? 0xF51A1A20 : 0xFCFFFFFF; }
    static int goodTint() { return dark() ? 0x3350E69B : 0x2200613A; }
    private static final int SWITCH_THUMB_OFF = 0xFFC8C8CE;
    private static int switchTrackOff() { return dark() ? 0xFF555560 : 0xFF90909E; }

    private AdSkipUi() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static String time(long ms, boolean tenths) {
        return time(ms, tenths ? 1 : 0);
    }

    /** m:ss with 0, 1 or 2 decimals of a second. */
    static String time(long ms, int decimals) {
        if (ms < 0) ms = 0;
        long totalSeconds = ms / 1000;
        long m = totalSeconds / 60, s = totalSeconds % 60;
        if (decimals <= 0) return String.format(Locale.ROOT, "%d:%02d", m, s);
        if (decimals == 1) return String.format(Locale.ROOT, "%d:%02d.%d", m, s, (ms % 1000) / 100);
        return String.format(Locale.ROOT, "%d:%02d.%02d", m, s, (ms % 1000) / 10);
    }

    static String seconds(long ms) {
        return String.format(Locale.ROOT, "%.1f", ms / 1000.0);
    }

    static TextView text(Context context, CharSequence value, float sp, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radiusPx);
        return drawable;
    }

    /** A pill button: filled for the main action, a dark chip otherwise. */
    static TextView chip(Context context, CharSequence label, boolean primary) {
        TextView chip = text(context, label, 14, primary ? Color.WHITE : text(), primary);
        chip.setGravity(Gravity.CENTER);
        int h = dp(context, 14), v = dp(context, 9);
        chip.setPadding(h, v, h, v);
        chip.setMinHeight(dp(context, 40));
        chip.setMinWidth(dp(context, 40));
        GradientDrawable fill = round(primary ? filledAccent() : surface_hi(), dp(context, 20));
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple()), fill, null));
        chip.setClickable(true);
        chip.setFocusable(true);
        return chip;
    }

    /** Pill button with an icon and a single-line text label. */
    static final class IconChip extends LinearLayout {
        private final ImageView icon;
        private final TextView label;
        private final int color;

        IconChip(Context context, boolean primary) {
            this(context, primary ? filledAccent() : surface_hi(), primary ? Color.WHITE : text(), primary);
        }

        IconChip(Context context, int fill, int color, boolean bold) {
            super(context);
            this.color = color;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setPadding(dp(context, 16), 0, dp(context, 16), 0);
            setMinimumHeight(dp(context, 40));
            setBackground(new RippleDrawable(ColorStateList.valueOf(ripple()),
                    round(fill, dp(context, 24)), null));
            setClickable(true);
            setFocusable(true);
            icon = new ImageView(context);
            addView(icon, new LayoutParams(dp(context, 20), dp(context, 20)));
            label = text(context, "", 15, color, bold);
            label.setIncludeFontPadding(false);
            label.setSingleLine(true);
            LayoutParams labelParams = new LayoutParams(-2, -2);
            labelParams.leftMargin = dp(context, 8);
            addView(label, labelParams);
        }

        void set(AdIcons.Icon glyph, CharSequence text) {
            icon.setImageDrawable(AdIcons.of(getContext(), glyph, color, 20));
            label.setText(text);
            setContentDescription(text);
        }
    }

    /** A round icon-only button. */
    static ImageView iconButton(Context context, AdIcons.Icon icon, String description, float sizeDp) {
        ImageView button = new ImageView(context);
        button.setImageDrawable(AdIcons.of(context, icon, text(), sizeDp * 0.5f));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(description);
        int size = dp(context, sizeDp);
        button.setMinimumWidth(size);
        button.setMinimumHeight(size);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple()), round(surface_hi(), size / 2f), null));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    static void setIcon(ImageView button, AdIcons.Icon icon, float sizeDp) {
        button.setImageDrawable(AdIcons.of(button.getContext(), icon, text(), sizeDp * 0.5f));
    }

    /** A switch in the accent colour, so it matches the sheet rather than the phone's theme. */
    static void tint(android.widget.Switch toggle, int on) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        toggle.setThumbTintList(new ColorStateList(states, new int[]{Color.WHITE, SWITCH_THUMB_OFF}));
        toggle.setTrackTintList(new ColorStateList(states, new int[]{on, switchTrackOff()}));
    }

    /** A spinner in the accent colour. */
    static android.widget.ProgressBar spinner(Context context) {
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(context);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(filledAccent()));
        return spinner;
    }

    static void enable(View chip, boolean enabled) {
        chip.setEnabled(enabled);
        chip.setAlpha(enabled ? 1f : 0.4f);
    }

    /** Applies system bar, display cutout, and IME insets as padding on {@code root}. */
    static void padForSystemBars(View root) {
        int left = root.getPaddingLeft(), top = root.getPaddingTop();
        int right = root.getPaddingRight(), bottom = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                l = bars.left;
                t = bars.top;
                r = bars.right;
                b = bars.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
                if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                    t = Math.max(t, insets.getDisplayCutout().getSafeInsetTop());
                }
            }
            v.setPadding(left + l, top + t, right + r, bottom + b);
            return insets;
        });
        root.requestApplyInsets();
    }
}
