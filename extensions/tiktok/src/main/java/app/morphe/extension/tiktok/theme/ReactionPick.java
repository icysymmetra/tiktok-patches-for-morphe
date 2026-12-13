/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import androidx.annotation.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

/**
 * Like color and Save color in Hushfeed settings, and the Accent color pick's follow plus and
 * unread badges (#591), all without patching again.
 *
 * <p>Accent color draws these with pictures, animations and shapes rather than theme tokens, so a
 * theme style can't reach them. The patch hands this class what it read from the build (see
 * {@link #patchedFacts()}): the colors it left each one in and the files that draw them. With a
 * color picked, each file comes out of TikTok's own loading moved from the patched color to the
 * picked one, the way the patch moves it:
 *
 * <ul>
 *   <li>the liked heart, the saved bookmark and the follow plus are pictures TikTok's icon
 *       drawable loads, and it hands each one to {@link #icon} before keeping it;</li>
 *   <li>their animations, and the pictures inside them, open through {@link #open};</li>
 *   <li>the count pill and the dot are shapes filled with TikTok's red, and {@link #tintBadges}
 *       fills the one each Resources caches with the accent, so every badge made from it after
 *       that takes it.</li>
 * </ul>
 *
 * <p>The picks are read once per process, so a screen never mixes two colors: a new pick takes
 * effect at the next start. Pausing Hushfeed reads as As patched.
 */
public final class ReactionPick {
    static final String HOOK_FAMILY = "reaction colors";

    /** Save color's own preset, TikTok's yellow, which Accent color doesn't offer. */
    public static final String YELLOW = "yellow";
    static final int TIKTOK_YELLOW = 0xFACE15;

    /** A badge's fill when nothing is picked for it. */
    static final int NO_COLOR = -1;

    /** Looks a resource up by type and name; 0 when the build has none. */
    interface Ids {
        int id(String type, String name);
    }

    /** One color family moved from [from] to [to], both 0xRRGGBB. */
    static final class Recolor {
        final int from;
        final int to;

        Recolor(int from, int to) {
            this.from = from;
            this.to = to;
        }

        /** [rgb] in the picked color, or as it was when it isn't a shade of the patched one. */
        int apply(int rgb) {
            int moved = AccentColors.familyShade(rgb, from, to);
            return moved == AccentColors.NOT_A_SHADE ? rgb : moved;
        }
    }

    /** What this process recolors, decided once. */
    static final class Plan {
        /** Asset paths, animations and the pictures inside them, by what they become. */
        final Map<String, Recolor> files;
        /** Picture resources TikTok's icon drawable loads, by id. */
        final Map<Integer, Recolor> icons;
        /** The badge shapes' ids, and the color they fill with or {@link #NO_COLOR}. */
        final int[] badges;
        final int badgeColor;

        Plan(Map<String, Recolor> files, Map<Integer, Recolor> icons, int[] badges, int badgeColor) {
            this.files = files;
            this.icons = icons;
            this.badges = badges;
            this.badgeColor = badgeColor;
        }

        boolean isEmpty() {
            return files.isEmpty() && icons.isEmpty() && badgeColor == NO_COLOR;
        }
    }

    private static final Plan NONE = new Plan(Collections.emptyMap(), Collections.emptyMap(), new int[0], NO_COLOR);

    @Nullable
    private static volatile Plan plan;
    @Nullable
    private static volatile String factsForTests;

    /** Each recolored asset by path, so an animation is only worked out once. */
    private static final Map<String, byte[]> recoloredFiles = new ConcurrentHashMap<>();
    /** Each recolored icon picture by the one TikTok loaded, which its resources keep for reuse. */
    private static final Map<Bitmap, Bitmap> recoloredIcons = Collections.synchronizedMap(new WeakHashMap<>());
    /** The badges each Resources was given, held so its cache keeps the filled ones. */
    private static final Map<Resources, Drawable[]> tintedBadges = Collections.synchronizedMap(new WeakHashMap<>());

    private ReactionPick() {}

    /**
     * What the patch read from this build, one {@code key=value} per entry and entries split by
     * {@code ;}: the colors it left the like heart, the save bookmark and the follow plus in
     * ({@code like}, {@code save}, {@code accent}, the last empty when the follow plus follows
     * the wallpaper), and the files that draw them ({@code likeIcons}, {@code likeFiles},
     * {@code saveIcons}, {@code saveFiles}, {@code followIcons}, {@code badges}), each a list split
     * by {@code ,} of {@code type/name} resources or asset paths. The patch writes the line in;
     * a build without it reads empty and changes nothing.
     */
    static String patchedFacts() {
        return "";
    }

    /** A saved Save color or Like color value as 0xRRGGBB, or null for As patched and anything unread. */
    @Nullable
    public static Integer colorOf(@Nullable String saved) {
        return YELLOW.equals(saved) ? Integer.valueOf(TIKTOK_YELLOW) : AccentColors.colorOf(saved);
    }

    /**
     * What Lottie opens for [path]: the asset itself, or for an animation or picture the patch
     * named, the asset in the picked color. Throws what opening the asset throws.
     */
    public static InputStream open(AssetManager assets, String path) throws IOException {
        Recolor recolor = fileRecolor(path);
        InputStream stock = assets.open(path);
        return recolor == null ? stock : recolored(path, recolor, stock);
    }

    @Nullable
    static Recolor fileRecolor(@Nullable String path) {
        if (path == null) return null;
        try {
            Plan known = plan();
            return known == null ? null : known.files.get(path);
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "open", failure);
            return null;
        }
    }

    /** [stock], read whole and given back in the picked color, or as it was when that fails. */
    static InputStream recolored(String path, Recolor recolor, InputStream stock) throws IOException {
        byte[] known = recoloredFiles.get(path);
        if (known != null) {
            stock.close();
            return new ByteArrayInputStream(known);
        }
        byte[] bytes;
        try (InputStream in = stock) {
            bytes = readAll(in);
        }
        byte[] out = bytes;
        try {
            byte[] moved = path.endsWith(".json") ? animation(bytes, recolor) : picture(bytes, recolor);
            if (moved != null) {
                out = moved;
                HookStatus.bound(HOOK_FAMILY, path);
            }
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, path, failure);
        }
        recoloredFiles.put(path, out);
        return new ByteArrayInputStream(out);
    }

    /**
     * The drawable TikTok's icon drawable keeps for icon [id]: [drawable] itself, or for a picture
     * the patch named, a copy in the picked color. Never throws.
     */
    public static Drawable icon(Drawable drawable, int id) {
        if (!(drawable instanceof BitmapDrawable)) return drawable;
        try {
            Plan known = plan();
            Recolor recolor = known == null ? null : known.icons.get(id);
            if (recolor == null) return drawable;
            Bitmap stock = ((BitmapDrawable) drawable).getBitmap();
            if (stock == null) return drawable;
            Bitmap moved = recoloredIcons.get(stock);
            if (moved == null) {
                moved = recolorBitmap(stock, recolor);
                if (moved == null) return drawable;
                recoloredIcons.put(stock, moved);
                HookStatus.bound(HOOK_FAMILY, "icon " + id);
            }
            Context context = Utils.getContext();
            return new BitmapDrawable(context != null ? context.getResources() : null, moved);
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "icon", failure);
            return drawable;
        }
    }

    /**
     * Fills the unread badges [resources] hands out with the picked accent. Each is a shape TikTok
     * fills with its red, and Resources makes every copy of it from one cached state, so the fill
     * goes into that state: the badges made after this take it. Never throws.
     */
    public static void tintBadges(@Nullable Resources resources) {
        if (resources == null) return;
        try {
            Plan known = plan();
            if (known == null || known.badgeColor == NO_COLOR || tintedBadges.containsKey(resources)) return;
            Drawable[] held = new Drawable[known.badges.length];
            for (int at = 0; at < known.badges.length; at++) {
                Drawable badge = resources.getDrawable(known.badges[at], null);
                if (fill(badge, known.badgeColor)) {
                    held[at] = badge;
                } else {
                    HookStatus.missingMember(HOOK_FAMILY, "shape", "res", Integer.toHexString(known.badges[at]));
                }
            }
            tintedBadges.put(resources, held);
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "badges", failure);
        }
    }

    /**
     * The badge TikTok's home screen made ahead of time for resource [id], filled with the picked
     * accent when [id] is one of the badges. The bottom bar's Inbox count and dot come from that
     * cache (PreDrawableInflate), which inflates them at launch, before {@link #tintBadges} runs,
     * and hands out the very drawable it made or a copy of it, so the tint never reached them and
     * the bar's count stayed red while the Inbox rows took the accent. Never throws.
     */
    @Nullable
    public static Drawable homeBadge(@Nullable Drawable drawable, int id) {
        if (drawable == null) return null;
        try {
            Plan known = plan();
            if (known == null || known.badgeColor == NO_COLOR) return drawable;
            for (int badge : known.badges) {
                if (badge != id) continue;
                if (fill(drawable, known.badgeColor)) {
                    HookStatus.bound(HOOK_FAMILY, "home badge");
                } else {
                    HookStatus.missingMember(HOOK_FAMILY, "shape", "home", Integer.toHexString(id));
                }
                break;
            }
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "home badge", failure);
        }
        return drawable;
    }

    /** Fills [badge], a shape, with [rgb] in the state it shares, and says whether it was one. */
    static boolean fill(@Nullable Drawable badge, int rgb) {
        if (!(badge instanceof GradientDrawable)) return false;
        ((GradientDrawable) badge).setColor(0xFF000000 | rgb);
        return true;
    }

    @Nullable
    static Plan plan() {
        Plan known = plan;
        if (known != null) return known == NONE ? null : known;
        // Settings can't load before the app has a context; TikTok loads none of these before then.
        Context context = Utils.getContext();
        if (context == null) return null;
        known = NONE;
        try {
            String facts = facts();
            if (!facts.isEmpty()) {
                Resources resources = context.getResources();
                String packageName = context.getPackageName();
                boolean rows = SettingsStatus.reactionPickEnabled;
                known = decide(parseFacts(facts),
                        rows ? colorOf(Settings.LIKE_PICK.get()) : null,
                        rows ? colorOf(Settings.SAVE_PICK.get()) : null,
                        AccentPick.pickedColor(),
                        (type, name) -> pictureId(resources, packageName, type, name));
                if (known.isEmpty()) known = NONE;
            }
        } catch (Throwable failure) {
            HookStatus.threw(HOOK_FAMILY, "plan", failure);
            known = NONE;
        }
        plan = known;
        return known == NONE ? null : known;
    }

    private static String facts() {
        String forTests = factsForTests;
        return forTests != null ? forTests : patchedFacts();
    }

    /** The facts line's entries by key, each list already split. */
    static Map<String, List<String>> parseFacts(String facts) {
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        for (String entry : facts.split(";")) {
            int equals = entry.indexOf('=');
            if (equals <= 0) continue;
            List<String> values = new ArrayList<>();
            for (String value : entry.substring(equals + 1).split(",")) {
                if (!value.trim().isEmpty()) values.add(value.trim());
            }
            parsed.put(entry.substring(0, equals).trim(), values);
        }
        return parsed;
    }

    /**
     * What to recolor for the picks [like], [save] and [accent] (each 0xRRGGBB, or null for As
     * patched), given the patch's [facts]. A pick the files are already in changes nothing.
     */
    static Plan decide(Map<String, List<String>> facts, @Nullable Integer like, @Nullable Integer save,
                       @Nullable Integer accent, Ids ids) {
        Map<String, Recolor> files = new HashMap<>();
        Map<Integer, Recolor> icons = new HashMap<>();
        add(facts, "like", like, "likeIcons", "likeFiles", files, icons, ids);
        add(facts, "save", save, "saveIcons", "saveFiles", files, icons, ids);
        add(facts, "accent", accent, "followIcons", null, files, icons, ids);
        List<String> badgeNames = facts.get("badges");
        int[] badges = new int[0];
        if (accent != null && badgeNames != null) {
            List<Integer> found = resolve(badgeNames, ids);
            badges = new int[found.size()];
            for (int at = 0; at < badges.length; at++) badges[at] = found.get(at);
        }
        // TikTok fills every badge with its red itself, so its shade of the pick is the pick.
        return new Plan(files, icons, badges, badges.length == 0 ? NO_COLOR : accent);
    }

    private static void add(Map<String, List<String>> facts, String colorKey, @Nullable Integer pick,
                            String iconsKey, @Nullable String filesKey,
                            Map<String, Recolor> files, Map<Integer, Recolor> icons, Ids ids) {
        if (pick == null) return;
        List<String> patched = facts.get(colorKey);
        Integer from = patched == null || patched.isEmpty() ? null : AccentColors.parse(patched.get(0));
        if (from == null || from.intValue() == pick.intValue()) return;
        Recolor recolor = new Recolor(from, pick);
        List<String> iconNames = facts.get(iconsKey);
        if (iconNames != null) {
            for (int id : resolve(iconNames, ids)) icons.put(id, recolor);
        }
        List<String> paths = filesKey == null ? null : facts.get(filesKey);
        if (paths != null) {
            for (String path : paths) files.put(path, recolor);
        }
    }

    /** Each {@code type/name} the build has, by id. */
    private static List<Integer> resolve(List<String> names, Ids ids) {
        List<Integer> found = new ArrayList<>();
        for (String name : names) {
            int slash = name.indexOf('/');
            int id = slash <= 0 ? 0 : ids.id(name.substring(0, slash), name.substring(slash + 1));
            if (id == 0) {
                HookStatus.missingMember(HOOK_FAMILY, "picture", "res", name);
            } else {
                found.add(id);
            }
        }
        return found;
    }

    /**
     * The id of a picture the patch's facts name: they only hold raw and drawable resources, so
     * any other type is 0 (none) and no view id is ever looked up here.
     */
    private static int pictureId(Resources resources, String packageName, String type, String name) {
        switch (type) {
            case "raw":
                return resources.getIdentifier(name, "raw", packageName);
            case "drawable":
                return resources.getIdentifier(name, "drawable", packageName);
            default:
                return 0;
        }
    }

    /** [stock] with every pixel [recolor] moves moved and each pixel's alpha kept, or null when none moved. */
    @Nullable
    static Bitmap recolorBitmap(Bitmap stock, Recolor recolor) {
        int width = stock.getWidth();
        int height = stock.getHeight();
        if (width <= 0 || height <= 0) return null;
        int[] pixels = new int[width * height];
        stock.getPixels(pixels, 0, width, 0, 0, width, height);
        Map<Integer, Integer> seen = new HashMap<>();
        int changed = 0;
        for (int at = 0; at < pixels.length; at++) {
            int argb = pixels[at];
            if (argb >>> 24 == 0) continue;
            int rgb = argb & 0xFFFFFF;
            Integer known = seen.get(rgb);
            int moved = known != null ? known : recolor.apply(rgb);
            if (known == null) seen.put(rgb, moved);
            if (moved == rgb) continue;
            pixels[at] = (argb & 0xFF000000) | moved;
            changed++;
        }
        if (changed == 0) return null;
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, width, 0, 0, width, height);
        out.setDensity(stock.getDensity());
        return out;
    }

    /** A picture asset in the picked color as a PNG, or null when it isn't a picture or nothing moved. */
    @Nullable
    static byte[] picture(byte[] bytes, Recolor recolor) {
        Bitmap stock = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (stock == null) return null;
        Bitmap moved = recolorBitmap(stock, recolor);
        if (moved == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!moved.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
        return out.toByteArray();
    }

    /** A Lottie animation in the picked color, or null when no color in it moved. */
    @Nullable
    static byte[] animation(byte[] bytes, Recolor recolor) {
        String moved = recolorLottie(new String(bytes, StandardCharsets.UTF_8), recolor);
        return moved == null ? null : moved.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * [json], a Lottie animation, with every color [recolor] moves moved and its alpha kept, the
     * way the patch moves it. A Lottie color is a {@code k}, {@code s} or {@code e} array of four
     * numbers from 0 to 1, red, green, blue and alpha. Null when no color moved.
     */
    @Nullable
    static String recolorLottie(String json, Recolor recolor) {
        StringBuilder out = new StringBuilder(json.length());
        int copied = 0;
        int changed = 0;
        int at = json.indexOf('"');
        while (at >= 0 && at + 2 < json.length()) {
            char key = json.charAt(at + 1);
            int next = at + 1;
            if ((key == 'k' || key == 's' || key == 'e') && json.charAt(at + 2) == '"') {
                int colon = skipSpace(json, at + 3);
                int open = colon < json.length() && json.charAt(colon) == ':' ? skipSpace(json, colon + 1) : -1;
                if (open >= 0 && open < json.length() && json.charAt(open) == '[') {
                    int close = open + 1;
                    while (close < json.length() && "[]{}".indexOf(json.charAt(close)) < 0) close++;
                    if (close < json.length() && json.charAt(close) == ']') {
                        String moved = movedColor(json.substring(open + 1, close), recolor);
                        if (moved != null) {
                            out.append(json, copied, open + 1).append(moved);
                            copied = close;
                            changed++;
                        }
                        next = close;
                    }
                }
            }
            at = json.indexOf('"', next);
        }
        if (changed == 0) return null;
        return out.append(json, copied, json.length()).toString();
    }

    private static int skipSpace(String text, int at) {
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        return at;
    }

    /** A color array's insides in the picked color, or null when they aren't a color or don't move. */
    @Nullable
    private static String movedColor(String inside, Recolor recolor) {
        String[] parts = inside.split(",", -1);
        if (parts.length != 4) return null;
        double[] numbers = new double[4];
        for (int at = 0; at < 4; at++) {
            try {
                numbers[at] = Double.parseDouble(parts[at].trim());
            } catch (NumberFormatException notNumber) {
                return null;
            }
            if (!(numbers[at] >= 0.0 && numbers[at] <= 1.0)) return null;
        }
        int was = 0;
        for (int at = 0; at < 3; at++) was = (was << 8) | (int) Math.round(numbers[at] * 255);
        int now = recolor.apply(was);
        if (now == was) return null;
        return lottieNumber((now >> 16 & 0xFF) / 255.0) + "," + lottieNumber((now >> 8 & 0xFF) / 255.0) + ","
                + lottieNumber((now & 0xFF) / 255.0) + "," + parts[3].trim();
    }

    private static String lottieNumber(double value) {
        String text = String.format(Locale.ROOT, "%.4f", value);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') end--;
        while (end > 0 && text.charAt(end - 1) == '.') end--;
        return end == 0 ? "0" : text.substring(0, end);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    static void setFactsForTests(@Nullable String facts) {
        factsForTests = facts;
        resetForTests();
    }

    /** Stands in [known] for what this process decided, as if the build's resources had resolved it. */
    static void setPlanForTests(Plan known) {
        resetForTests();
        plan = known;
    }

    static void resetForTests() {
        plan = null;
        recoloredFiles.clear();
        recoloredIcons.clear();
        tintedBadges.clear();
    }
}
