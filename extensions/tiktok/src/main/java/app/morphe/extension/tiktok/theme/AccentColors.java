/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The colors a color row in Hushfeed settings can hold (#591): As patched, a preset by its name, or
 * a color code typed for Custom. Plain arithmetic, so the tests run it without a phone.
 */
public final class AccentColors {
    /** The value that keeps the color picked while patching. */
    public static final String AS_PATCHED = "patched";

    /** TikTok's own accent red. */
    static final int TIKTOK_RED = 0xFE2C55;

    /** Each preset's color by the name the setting saves, in the order the rows list them. */
    public static final Map<String, Integer> PRESETS;

    static {
        Map<String, Integer> presets = new LinkedHashMap<>();
        presets.put("tiktok", TIKTOK_RED);
        presets.put("blue", 0x2D7FF9);
        presets.put("green", 0x1DA153);
        presets.put("purple", 0x8B5CF6);
        presets.put("orange", 0xF26411);
        presets.put("teal", 0x0F9E8E);
        PRESETS = Collections.unmodifiableMap(presets);
    }

    private AccentColors() {}

    /**
     * A typed color as 0xRRGGBB: six hex digits, with or without a leading # and with or without
     * an opaque FF in front. Null for anything else, a see-through color included.
     */
    @Nullable
    public static Integer parse(@Nullable String typed) {
        if (typed == null) return null;
        String hex = typed.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (hex.length() == 8 && hex.regionMatches(true, 0, "ff", 0, 2)) hex = hex.substring(2);
        if (hex.length() != 6) return null;
        for (int at = 0; at < 6; at++) {
            if (Character.digit(hex.charAt(at), 16) < 0) return null;
        }
        return Integer.parseInt(hex, 16);
    }

    /** 0xRRGGBB as #RRGGBB. */
    public static String hex(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF);
    }

    /**
     * What a saved value stands for: a preset's color, a typed one, or null for As patched and
     * anything this build can't read.
     */
    @Nullable
    public static Integer colorOf(@Nullable String saved) {
        if (saved == null || AS_PATCHED.equals(saved)) return null;
        Integer preset = PRESETS.get(saved);
        return preset != null ? preset : parse(saved);
    }

    /**
     * [literal], an ARGB red of TikTok's, moved from TikTok's red to [target] the way the patch
     * moves its palette: the hue turns by the target's turn, the saturation scales with the
     * target's and the lightness moves by the target's offset. The alpha stays.
     */
    public static int shade(int literal, int target) {
        double[] from = hsl(literal & 0xFFFFFF);
        double[] base = hsl(TIKTOK_RED);
        double[] to = hsl(target & 0xFFFFFF);
        double hue = ((to[0] + from[0] - base[0]) % 360.0 + 360.0) % 360.0;
        double saturation = base[1] == 0.0 ? to[1] : clamp(from[1] * to[1] / base[1]);
        double lightness = clamp(from[2] + to[2] - base[2]);
        return (literal & 0xFF000000) | rgb(hue, saturation, lightness);
    }

    /** What {@link #familyShade} answers for a color that isn't a shade of the source. */
    public static final int NOT_A_SHADE = -1;

    /**
     * [rgb] moved from [source]'s family to [target]'s, the way the patch moves the like heart's and
     * the save bookmark's pictures: the hue turns by the target's turn, saturation scales and
     * lightness keeps its distance, so a picture's darker edges stay darker. {@link #NOT_A_SHADE}
     * when [rgb] isn't a shade of [source]: more than 25 degrees round the color wheel, washed out,
     * or near black or white. White highlights and gray shadows stay as they are.
     */
    public static int familyShade(int rgb, int source, int target) {
        double[] from = hsl(rgb & 0xFFFFFF);
        double[] base = hsl(source & 0xFFFFFF);
        double turn = Math.abs(from[0] - base[0]);
        turn = Math.min(turn, 360.0 - turn);
        if (turn > 25.0 || from[1] < 0.35 || from[2] < 0.15 || from[2] > 0.9) return NOT_A_SHADE;
        double[] to = hsl(target & 0xFFFFFF);
        double hue = ((to[0] + from[0] - base[0]) % 360.0 + 360.0) % 360.0;
        double saturation = base[1] == 0.0 ? to[1] : clamp(from[1] * to[1] / base[1]);
        double lightness = clamp(from[2] + to[2] - base[2]);
        return rgb(hue, saturation, lightness);
    }

    /** The index in [colors] (each 0xRRGGBB) of the one nearest [rgb] by eye, or -1 for none. */
    public static int nearest(int rgb, List<Integer> colors) {
        double[] wanted = lab(rgb);
        int best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int index = 0; index < colors.size(); index++) {
            double[] other = lab(colors.get(index));
            double distance = square(wanted[0] - other[0]) + square(wanted[1] - other[1]) + square(wanted[2] - other[2]);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = index;
            }
        }
        return best;
    }

    /** Hue in degrees, saturation and lightness of 0xRRGGBB, as the patch reads them. */
    static double[] hsl(int rgb) {
        double r = (rgb >> 16 & 0xFF) / 255.0;
        double g = (rgb >> 8 & 0xFF) / 255.0;
        double b = (rgb & 0xFF) / 255.0;
        double max = Math.max(r, Math.max(g, b));
        double min = Math.min(r, Math.min(g, b));
        double l = (max + min) / 2;
        double d = max - min;
        if (d == 0.0) return new double[]{0.0, 0.0, l};
        double s = d / (1 - Math.abs(2 * l - 1));
        double h;
        if (max == r) h = 60 * ((g - b) / d);
        else if (max == g) h = 60 * ((b - r) / d + 2);
        else h = 60 * ((r - g) / d + 4);
        return new double[]{(h + 360.0) % 360.0, clamp(s), l};
    }

    /** 0xRRGGBB of a hue, saturation and lightness, rounded as the patch rounds. */
    static int rgb(double hue, double saturation, double lightness) {
        double chroma = (1 - Math.abs(2 * lightness - 1)) * saturation;
        double sector = hue / 60;
        double x = chroma * (1 - Math.abs(sector % 2 - 1));
        double r, g, b;
        if (sector < 1) { r = chroma; g = x; b = 0; }
        else if (sector < 2) { r = x; g = chroma; b = 0; }
        else if (sector < 3) { r = 0; g = chroma; b = x; }
        else if (sector < 4) { r = 0; g = x; b = chroma; }
        else if (sector < 5) { r = x; g = 0; b = chroma; }
        else { r = chroma; g = 0; b = x; }
        double m = lightness - chroma / 2;
        return channel(r + m) << 16 | channel(g + m) << 8 | channel(b + m);
    }

    private static int channel(double value) {
        return Math.max(0, Math.min(255, (int) Math.round(value * 255)));
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double square(double value) {
        return value * value;
    }

    /** CIE L*a*b* of 0xRRGGBB under D65, where a straight distance is close to how far apart two colors look. */
    private static double[] lab(int rgb) {
        double r = linear(rgb >> 16 & 0xFF);
        double g = linear(rgb >> 8 & 0xFF);
        double b = linear(rgb & 0xFF);
        double x = labCurve((0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047);
        double y = labCurve(0.2126 * r + 0.7152 * g + 0.0722 * b);
        double z = labCurve((0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883);
        return new double[]{116 * y - 16, 500 * (x - y), 200 * (y - z)};
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static double labCurve(double value) {
        return value > 216.0 / 24389.0 ? Math.cbrt(value) : (24389.0 / 27.0 * value + 16) / 116;
    }
}
