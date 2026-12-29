package app.morphe.extension.tiktok.settings.preference;

import android.content.Context;
import android.graphics.Typeface;

/** Use the fonts already installed with TikTok. Older host builds may lack individual faces. */
enum SettingsFont {
    DISPLAY(700, "Display-Bold", Typeface.DEFAULT_BOLD),
    TITLE(700, "Text-Bold", Typeface.DEFAULT_BOLD),
    LABEL(550, "Text-Medium", Typeface.create("sans-serif-medium", Typeface.NORMAL)),
    BODY(400, "Text-Regular", Typeface.DEFAULT);

    private final int weight;
    private final String asset;
    private final Typeface fallback;
    private Typeface face;

    SettingsFont(int weight, String name, Typeface fallback) {
        this.weight = weight;
        this.asset = "font/TikTok-" + name + ".otf";
        this.fallback = fallback;
    }

    // Match the host's minimum text sizes even on a phone set to Small. Honor larger text.
    void apply(android.widget.TextView text, int size) {
        text.setTypeface(get(text.getContext()));
        int unit = text.getResources().getConfiguration().fontScale < 1
                ? android.util.TypedValue.COMPLEX_UNIT_DIP : android.util.TypedValue.COMPLEX_UNIT_SP;
        text.setTextSize(unit, size);
    }

    Typeface get(Context context) {
        if (face == null && android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                face = new Typeface.Builder(context.getAssets(), "font/TikTokSans-VF.otf")
                        .setFontVariationSettings("'wght' " + weight + ", 'opsz' " + (this == DISPLAY ? 28 : 16)).build();
            } catch (RuntimeException ignored) {
                // Older versions ship only the individual Text and Display faces.
            }
        }
        if (face == null) {
            try {
                face = Typeface.createFromAsset(context.getAssets(), asset);
            } catch (RuntimeException unavailable) {
                face = fallback;
            }
        }
        return face;
    }
}
