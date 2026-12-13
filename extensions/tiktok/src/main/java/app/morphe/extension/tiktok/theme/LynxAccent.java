/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import android.content.Context;
import android.content.res.Resources;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * The accent for text on TikTok's Lynx pages, the "You may like" words in search among them (#163).
 *
 * <p>Lynx pages carry their own colors and hand each one to the text as a number, so the style
 * rewrite of Accent color never reaches them. The patch calls {@link #color(int)} where Lynx
 * stores a text color and where a Lynx view takes its background color (the dot before each of
 * those words), and writes a {@code hushfeed_lynx_<rrggbb>} color for each red it changes:
 * the preset's shade, or with Follow the wallpaper the system accent step on Android 12 and up.
 * A color without such a name, or one that isn't solid, stays as the page asked. Like the rest
 * of Accent color this is part of the build, so pausing Hushfeed leaves it.
 *
 * <p>Lynx text color in Hushfeed settings (#591) comes first when it isn't As patched: the two
 * reds take that color's shade of them, worked out here, so a typed color shows exactly. It's read
 * once per process, like the accent picker's, and pausing Hushfeed reads as As patched.
 */
public final class LynxAccent {
    /** What the patch names each color a Lynx red becomes. */
    static final String PREFIX = "hushfeed_lynx_";

    /** The reds Lynx pages draw text in: the "You may like" words on dark, then on light. */
    static final int DARK_TEXT_RED = 0xFF576F;
    static final int LIGHT_TEXT_RED = 0xE10543;

    /** The Lynx text color picked in settings as 0xRRGGBB, null for As patched, once decided. */
    @Nullable
    private static volatile Integer picked;
    private static volatile boolean pickDecided;

    /** Where the colors come from: the app's resources, or a stand-in in the tests. */
    interface Palette {
        /** The color resource with this name, or 0 when there is none. */
        int id(String name);

        /** The color resource as it is now, so a new wallpaper's accent shows without a restart. */
        int color(int id);
    }

    /** Each red's resource id, 0 for none, looked up once per red. */
    private static final Map<Integer, Integer> ids = new HashMap<>();

    private static Palette palette;

    private LynxAccent() {}

    /** Called with the color Lynx is about to use for a piece of text or a view's background, and answers the one to use. */
    public static int color(int argb) {
        if ((argb >>> 24) != 0xFF) return argb;
        try {
            Integer target = pick();
            if (target != null) {
                int rgb = argb & 0xFFFFFF;
                return rgb == DARK_TEXT_RED || rgb == LIGHT_TEXT_RED ? AccentColors.shade(argb, target) : argb;
            }
            Palette source = palette();
            if (source == null) return argb;
            int id = idFor(source, argb & 0xFFFFFF);
            return id == 0 ? argb : source.color(id);
        } catch (Throwable ignored) {
            return argb;
        }
    }

    private static synchronized int idFor(Palette source, int rgb) {
        Integer cached = ids.get(rgb);
        if (cached != null) return cached;
        int id = source.id(PREFIX + String.format(Locale.ROOT, "%06x", rgb));
        ids.put(rgb, id);
        return id;
    }

    private static synchronized Palette palette() {
        if (palette != null) return palette;
        Context context = Utils.getContext();
        if (context == null) return null;
        Resources resources = context.getResources();
        String packageName = context.getPackageName();
        palette = new Palette() {
            @Override
            public int id(String name) {
                return resources.getIdentifier(name, "color", packageName);
            }

            @Override
            public int color(int id) {
                return resources.getColor(id, null);
            }
        };
        return palette;
    }

    /** The color picked in Lynx text color, or null for As patched, a build without the row or a paused Hushfeed. */
    @Nullable
    private static Integer pick() {
        if (pickDecided) return picked;
        // Settings can't load before the app has a context; no Lynx page draws before then.
        if (Utils.getContext() == null) return null;
        Integer color = AccentColors.colorOf(SettingsStatus.lynxTextPickEnabled
                ? Settings.LYNX_TEXT_PICK.get() : AccentColors.AS_PATCHED);
        picked = color;
        pickDecided = true;
        if (color != null) HookStatus.bound("lynx text color", AccentColors.hex(color));
        return color;
    }

    /**
     * Only for the tests, which say which colors exist. Null puts the app's resources back. It
     * stands in for the setting too: As patched with a palette, until {@link #setPickForTests}.
     */
    static synchronized void setPaletteForTests(Palette source) {
        palette = source;
        ids.clear();
        picked = null;
        pickDecided = source != null;
    }

    /** Only for the tests: the color picked in Lynx text color, null for As patched. */
    static void setPickForTests(@Nullable Integer color) {
        picked = color;
        pickDecided = true;
    }
}
