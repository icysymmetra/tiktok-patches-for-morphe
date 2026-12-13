/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import androidx.annotation.Nullable;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.theme.AccentColors;

/**
 * Story ring color (#449): the ring around a story the viewer hasn't watched yet.
 *
 * <p>TikTok builds its story colors once per run and keeps them, so a new pick shows after the
 * next start. Its unseen ring is a gradient of three theme colors, and TikTok resolves every color
 * a story color holds as a theme attribute. The patch hands this class the ring right before
 * TikTok keeps it ({@link #ringColor}), and a picked color comes back as the same kind of gradient
 * holding the opaque color three times. The resolver then hands {@link #ownColor} each value
 * first: an opaque color is never a resource id (those start with a package byte of 0x7f or
 * less), so a value whose top byte is 0xFF is one of ours and is drawn as it is. A seen story's
 * gray ring is drawn elsewhere and keeps its color.
 */
public final class StoryRingColor {
    static final String HOOK_FAMILY = "story ring";
    /** TikTok's own gradient. */
    static final String STOCK = "stock";
    /** How many stops the picked gradient gets, as many as TikTok's own. */
    static final int STOPS = 3;

    private StoryRingColor() {
    }

    /** The picked ring as 0xAARRGGBB, or null for TikTok's own gradient. */
    @Nullable
    static Integer picked() {
        Integer rgb = AccentColors.PRESETS.get(Settings.STORY_RING_COLOR.get());
        return rgb == null ? null : 0xFF000000 | rgb;
    }

    /**
     * The ring TikTok keeps: its own for TikTok's color, else a gradient of the picked color built
     * the way TikTok builds its own. Anything that doesn't fit leaves TikTok's ring as it is.
     */
    public static Object ringColor(@Nullable Object stock) {
        if (stock == null) return null;
        // Settings can't load before the app has a context; the ring then stays TikTok's this run.
        if (Utils.getContext() == null) return stock;
        try {
            Integer color = picked();
            if (color == null) return stock;
            Constructor<?> build = colorBuild(stock.getClass());
            if (build == null) {
                HookStatus.missingMember(HOOK_FAMILY, "constructor", stock.getClass().getName(), "(boolean, Integer, ShaderParam, float)");
                return stock;
            }
            Constructor<?> shader = build.getParameterTypes()[2].getConstructor(List.class, List.class);
            List<Integer> stops = new ArrayList<>();
            for (int stop = 0; stop < STOPS; stop++) stops.add(color);
            float alpha = stock.getClass().getField("alpha").getFloat(stock);
            Object ring = build.newInstance(true, null, shader.newInstance(stops, null), alpha);
            HookStatus.bound(HOOK_FAMILY, "ring " + Settings.STORY_RING_COLOR.get());
            return ring;
        } catch (Throwable ex) {
            HookStatus.threw(HOOK_FAMILY, "ring color", ex);
            Logger.printException(() -> "Story ring color failed", ex);
            return stock;
        }
    }

    /** The story color's (isShader, singleColor, shaderParam, alpha) constructor. */
    @Nullable
    static Constructor<?> colorBuild(Class<?> config) {
        for (Constructor<?> constructor : config.getConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length == 4 && types[0] == boolean.class && types[1] == Integer.class
                    && !types[2].isPrimitive() && types[3] == float.class) {
                return constructor;
            }
        }
        return null;
    }

    /** True when TikTok's color resolver is handed one of our opaque colors instead of a theme attribute. */
    public static boolean ownColor(@Nullable Integer value) {
        return value != null && (value >>> 24) == 0xFF;
    }
}
