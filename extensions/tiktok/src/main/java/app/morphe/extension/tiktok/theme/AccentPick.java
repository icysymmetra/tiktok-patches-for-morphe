/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import android.content.Context;
import android.content.res.Resources;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * The Accent color picker in Hushfeed settings (#591).
 *
 * <p>Accent color recolors TikTok's palette at patch time. Next to every accent token a palette
 * style sets, the resource side keeps each picker color's shade of that value under a theme
 * attribute of its own ({@code hushfeed_accent_pick_<color>_value_<i>}), and it adds a style per
 * token and color ({@code hushfeed_accent_pick_<color>_token_<i>}) that points the token at it,
 * plus one style per color that does all of them. With a color picked, each theme TikTok builds
 * gets that color's styles right after TikTok builds it, through the same hooks as AMOLED dark
 * mode's switch, so whichever palette the theme took (standard, high contrast) shows in the
 * picked color. As patched changes nothing.
 *
 * <p>A typed Custom color can't be a style of its own, since a theme only takes colors the APK
 * carries. The patch adds a spread of hues at three brightnesses, plus grays, each with its
 * styles like a preset's and named {@code hushfeed_accent_pick_custom<n>} as a color too, and the
 * typed color takes the nearest of them by eye.
 *
 * <p>The follow plus and the unread badges aren't theme tokens, so {@link ReactionPick} gives them
 * the pick in a build whose patch handed it their files; the like and save colors and the Lynx
 * text have rows of their own. The pick is read once per process, so a screen never mixes two
 * colors: it takes effect at the next start. Pausing Hushfeed reads as As patched.
 */
public final class AccentPick {
    static final String HOOK_FAMILY = "accent color";
    static final String NAME_PREFIX = "hushfeed_accent_pick_";

    /** What the Custom colors are named from: {@code hushfeed_accent_pick_custom0} and on. */
    static final String CUSTOM_KEY = "custom";

    /** The most Custom colors looked for, far past the patch's. */
    private static final int CUSTOM_LIMIT = 512;

    /** The setting's value that keeps the color picked while patching. */
    public static final String AS_PATCHED = AccentColors.AS_PATCHED;

    /** The picker's colors, as the patch names their resources, in the order the row lists them. */
    public static final List<String> COLORS = new ArrayList<>(AccentColors.PRESETS.keySet());

    /** Nothing picked, read and kept, so the setting isn't read again. */
    private static final String NONE = "";

    @Nullable
    private static volatile String decided;
    @Nullable
    private static volatile AmoledTheme.Ids ids;
    /** The Custom colors this build carries, each 0xRRGGBB, looked up once. */
    @Nullable
    private static volatile List<Integer> customColors;

    private AccentPick() {}

    /**
     * The picked color, or null for As patched, a build without the picker, a paused Hushfeed or
     * a value this build doesn't offer.
     */
    @Nullable
    static String picked() {
        String known = decided;
        if (known == null) {
            // Settings can't load before the app has a context; TikTok builds no screen before then.
            if (Utils.getContext() == null) return null;
            String pick = SettingsStatus.accentPickEnabled ? Settings.ACCENT_PICK.get() : AS_PATCHED;
            known = keyFor(pick);
            decided = known;
            if (!known.isEmpty()) HookStatus.bound(HOOK_FAMILY, known);
        }
        return known.isEmpty() ? null : known;
    }

    /**
     * The name of the styles a saved value applies: a preset's own, the nearest Custom color's for a
     * typed color, or {@link #NONE} for As patched and anything else.
     */
    static String keyFor(@Nullable String saved) {
        if (saved == null) return NONE;
        if (COLORS.contains(saved)) return saved;
        Integer typed = AccentColors.parse(saved);
        if (typed == null) return NONE;
        int index = AccentColors.nearest(typed, customColors());
        if (index < 0) {
            // A build patched before Custom came in carries none of its colors.
            HookStatus.missingMember(HOOK_FAMILY, "color", "res", NAME_PREFIX + CUSTOM_KEY + 0);
            return NONE;
        }
        return CUSTOM_KEY + index;
    }

    /**
     * The color a typed [rgb] lands on in this build, which is what the buttons show, or null when
     * the build carries no Custom colors.
     */
    @Nullable
    public static Integer landsOn(int rgb) {
        List<Integer> colors = customColors();
        int index = AccentColors.nearest(rgb, colors);
        return index < 0 ? null : colors.get(index);
    }

    /**
     * The picked color as 0xRRGGBB, the one the buttons show: a preset's own, or the Custom color
     * a typed one lands on. Null for As patched and whatever {@link #picked()} reads as nothing.
     */
    @Nullable
    static Integer pickedColor() {
        String pick = picked();
        if (pick == null) return null;
        Integer preset = AccentColors.PRESETS.get(pick);
        if (preset != null) return preset;
        if (!pick.startsWith(CUSTOM_KEY)) return null;
        try {
            int index = Integer.parseInt(pick.substring(CUSTOM_KEY.length()));
            List<Integer> colors = customColors();
            return index >= 0 && index < colors.size() ? colors.get(index) : null;
        } catch (NumberFormatException notCustom) {
            return null;
        }
    }

    private static List<Integer> customColors() {
        List<Integer> known = customColors;
        if (known != null) return known;
        Context context = Utils.getContext();
        if (context == null) return Collections.emptyList();
        known = lookUpCustomColors(context.getResources(), context.getPackageName());
        customColors = known;
        return known;
    }

    /** The Custom colors in [packageName], in the patch's order, until a name is missing. */
    @SuppressWarnings("deprecation")
    static List<Integer> lookUpCustomColors(Resources resources, String packageName) {
        List<Integer> colors = new ArrayList<>();
        try {
            for (int index = 0; index < CUSTOM_LIMIT; index++) {
                int id = resources.getIdentifier(NAME_PREFIX + CUSTOM_KEY + index, "color", packageName);
                if (id == 0) break;
                colors.add(resources.getColor(id) & 0xFFFFFF);
            }
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "custom colors", failure);
        }
        return Collections.unmodifiableList(colors);
    }

    /**
     * Points this theme's accent tokens at the picked color, and fills the unread badges its
     * resources hand out with it. Never throws.
     */
    public static void apply(Resources.Theme theme) {
        if (theme == null) return;
        String pick = picked();
        if (pick == null) return;
        try {
            for (int style : AmoledTheme.plan(theme, ids(theme.getResources(), pick))) {
                theme.applyStyle(style, true);
            }
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "applyStyle", failure);
        }
        ReactionPick.tintBadges(theme.getResources());
    }

    private static AmoledTheme.Ids ids(Resources resources, String pick) {
        AmoledTheme.Ids known = ids;
        if (known != null) return known;
        Context context = Utils.getContext();
        AmoledTheme.Ids found = context == null ? AmoledTheme.Ids.NONE : lookUp(resources, context.getPackageName(), pick);
        if (found.stockAttributes.length == 0) {
            HookStatus.missingMember(HOOK_FAMILY, "style", "res", NAME_PREFIX + pick);
        }
        ids = found;
        return found;
    }

    /** [pick]'s value attributes and token styles in [packageName], and its style for them all. */
    static AmoledTheme.Ids lookUp(Resources resources, String packageName, String pick) {
        String prefix = NAME_PREFIX + pick;
        return AmoledTheme.lookUpNamed(resources, packageName, prefix + "_value_", prefix + "_token_", prefix);
    }

    static void setForTests(@Nullable AmoledTheme.Ids lookedUp) {
        ids = lookedUp;
        decided = null;
    }

    static void setCustomColorsForTests(@Nullable List<Integer> colors) {
        customColors = colors;
        decided = null;
    }

    static void resetForTests() {
        setForTests(null);
        customColors = null;
    }
}
