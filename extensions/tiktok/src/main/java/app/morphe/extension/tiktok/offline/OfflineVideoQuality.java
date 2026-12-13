/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.offline;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.comment.AccountCountry;
import app.morphe.extension.tiktok.download.QualitySelector;
import app.morphe.extension.tiktok.playback.H264Playback;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import com.ss.android.ugc.aweme.feed.model.Aweme;

/**
 * Best quality for Offline videos (#563).
 *
 * <p>TikTok's offline download keeps every gear (rendition) of a video in its saved row, then
 * trims the video to the last gear of its list with Kotlin's {@code takeLast(1)} and downloads
 * only that one, which is usually the lightest and looks blurry. The offline page trims the same
 * way when it reads the rows back, so it asks the player for the one gear that was saved. The
 * patch hands those seven trims here: the two in the download ({@link #downloadGears}) and the
 * five on the offline page ({@link #pageGears}).
 *
 * <p>With the switch on, the download keeps the sharpest gear the video has and remembers which
 * one it saved, by the video's id. The page plays a remembered gear when the video still lists it
 * and TikTok's own choice otherwise, so a video saved before the switch was flipped, either way,
 * plays the file it has. With the switch off nothing is remembered, and a pick remembered for a
 * video TikTok downloads again is forgotten, since the new file is TikTok's choice.
 *
 * <p>A video TikTok plays adaptively (DASH) hands both trims an empty list, since
 * {@code Video.getBitRate} hides its gears, and 0.86.0 left those alone, which on 48.0.4 is most
 * videos: the offline files stayed blurry (#563). For such a video the sharpest gear comes out of
 * the raw list, the trim keeps it alone, and the adaptive model is narrowed to its entry
 * ({@link #pinModel}), so the downloader saves it and the page plays it back.
 *
 * <p>The offline feed itself sends most videos with one gear, usually the lightest, while the same
 * video in the For You feed lists up to six (#563: 60 saves on the S22, each offered one). For a
 * video whose row has one gear, the download asks for the post's own entry (the one-post GET
 * TikTok opens a shared link with), builds its gears in the row's gear class and saves the
 * sharpest when it beats the row's. That gear's entry is kept on disk by the video's id, so the
 * offline page, whose row still lists only the light gear, plays the file that was saved. The
 * lookup runs only on TikTok's download thread, one post at a time, and a post that gave nothing
 * isn't asked again.
 *
 * <p>With nothing to say, each call is TikTok's own {@code takeLast}, exactly.
 */
@SuppressWarnings("unused")
public final class OfflineVideoQuality {
    /** Video id to the gear saved for it, as "seconds|gear key". */
    public static final String PREFS_NAME = "hushfeed_offline_gears";

    /**
     * Twice the largest offline limit, so every video still saved keeps its entry while the ones
     * TikTok deleted age out. Past it the oldest are dropped, a tenth at a time.
     */
    static final int MAX_REMEMBERED = 2 * CustomOfflineVideosLimitPatch.MAX_LIMIT;
    private static final int KEPT_AFTER_PRUNE = MAX_REMEMBERED - MAX_REMEMBERED / 10;

    static final String FAMILY = "offline video quality";

    private static final Object LOCK = new Object();
    /** Entries in the file, read once; -1 until then. Guarded by {@link #LOCK}. */
    private static int known = -1;

    private OfflineVideoQuality() {
    }

    /** TikTok's offline download, choosing the gear it saves for {@code aweme}. */
    public static List<?> downloadGears(int count, List<?> gears, Aweme aweme, Object video) {
        List<?> tiktok = takeLast(count, gears);
        try {
            String id = idOf(aweme);
            boolean adaptive = gears.isEmpty() && adaptiveGears(video) != null;
            boolean on = count == 1 && SettingsStatus.offlineBestQualityEnabled && Settings.OFFLINE_BEST_QUALITY.get();
            if (id == null || (gears.isEmpty() && !adaptive)) {
                if (on && id != null) logOffer(id, "saves TikTok's play address, with no gear to pick", gears, video);
                return tiktok;
            }
            if (!on) {
                forget(id);
                HookStatus.bound(FAMILY, "download TikTok's choice");
                return tiktok;
            }
            List<?> row = rowGears(gears, video);
            Object best = QualitySelector.choose(preferred(row), "highest");
            String from = gearCount(row.size());
            String instead = tiktok.isEmpty() ? "nothing" : QualitySelector.describe(tiktok.get(0));
            if (!adaptive && row.size() == 1) {
                Post post = post(id, row);
                if (post.gears.isEmpty()) {
                    from += " (its post " + post.missing + ")";
                } else {
                    List<Object> all = new ArrayList<>(row);
                    all.addAll(post.gears);
                    best = QualitySelector.choose(preferred(all), "highest");
                    from = gearCount(row.size() + post.listed) + " (" + post.listed + " from its post"
                            + postCodecs(post) + ")";
                    int picked = indexOf(post.gears, best);
                    String key = picked < 0 ? null : keyOf(best);
                    if (key != null) {
                        remember(id, key);
                        keepEntry(id, post.entries.get(picked), post);
                        HookStatus.bound(FAMILY, "download best from its post");
                        logOffer(id, "saves " + describeWithCodec(best) + ", the best of " + from
                                + ", instead of " + instead, gears, video);
                        return Collections.singletonList(best);
                    }
                }
            }
            String key = keyOf(best);
            if (key == null || (adaptive && !pinModel(video, best))) {
                forget(id);
                HookStatus.bound(FAMILY, key == null ? "download with no gear to pick" : "adaptive model without the best gear");
                logOffer(id, key == null ? "saves TikTok's pick, with no gear to pick"
                        : "saves TikTok's pick, since its adaptive model has no " + QualitySelector.describe(best), gears, video);
                return tiktok;
            }
            remember(id, key);
            dropEntry(id);
            HookStatus.bound(FAMILY, adaptive ? "download best adaptive" : "download best");
            logOffer(id, "saves " + describeWithCodec(best) + ", the best of " + from + ", instead of " + instead,
                    gears, video);
            return tiktok.size() == 1 && tiktok.get(0) == best ? tiktok : Collections.singletonList(best);
        } catch (Throwable error) {
            Logger.printException(() -> "Could not pick the offline video's quality", error);
            return tiktok;
        }
    }

    /** TikTok's offline page, choosing the gear it plays for {@code aweme}. */
    public static List<?> pageGears(int count, List<?> gears, Aweme aweme, Object video) {
        List<?> tiktok = takeLast(count, gears);
        try {
            boolean adaptive = gears.isEmpty() && adaptiveGears(video) != null;
            if (count != 1 || (gears.isEmpty() && !adaptive)) return tiktok;
            String id = idOf(aweme);
            String key = id == null ? null : remembered(id);
            if (key == null) return tiktok;
            // Playback quality may have narrowed the list the page was handed, so the saved gear
            // is looked for among every gear the row kept as well.
            Object gear = find(gears, key);
            if (gear == null) {
                Object raw = QualitySelector.rawGears(video);
                if (raw instanceof List<?>) gear = find((List<?>) raw, key);
            }
            // A gear the post's own list gave isn't in the row, so it's built again from its entry.
            if (gear == null && !adaptive) gear = keptGear(id, key, rowGears(gears, video));
            if (gear == null || (adaptive && !pinModel(video, gear))) {
                HookStatus.bound(FAMILY, "page without the saved gear");
                return tiktok;
            }
            HookStatus.bound(FAMILY, adaptive ? "page plays the saved adaptive gear" : "page plays the saved gear");
            return tiktok.size() == 1 && tiktok.get(0) == gear ? tiktok : Collections.singletonList(gear);
        } catch (Throwable error) {
            Logger.printException(() -> "Could not find the offline video's saved quality", error);
            return tiktok;
        }
    }

    /**
     * Kotlin's {@code List.takeLast(n)} as TikTok's build has it: a count under zero throws, zero
     * is an empty list, a count past the size copies the list, and one is the last element alone.
     */
    static List<?> takeLast(int count, List<?> list) {
        if (count < 0) {
            throw new IllegalArgumentException("Requested element count " + count + " is less than zero.");
        }
        if (count == 0) return Collections.emptyList();
        int size = list.size();
        if (count >= size) {
            if (size == 0) return Collections.emptyList();
            if (size == 1) return Collections.singletonList(list.get(0));
            return new ArrayList<>(list);
        }
        if (count == 1) return Collections.singletonList(list.get(size - 1));
        List<Object> last = new ArrayList<>(count);
        for (int i = size - count; i < size; i++) last.add(list.get(i));
        return last;
    }

    /**
     * The sharpest gear the video has, out of every gear its row kept, so a narrower list from
     * Playback quality doesn't hold it back. Prefer H.264 video and Play SDR instead of HDR still
     * apply. Null when no gear has a playable address.
     */
    static Object best(List<?> offered, Object video) {
        return QualitySelector.choose(preferred(rowGears(offered, video)), "highest");
    }

    /**
     * The gears Prefer H.264 video and Play SDR instead of HDR leave to pick from. An offline
     * row's gears and a post's are TikTok's BitRate, which carries its codec as is_bytevc1 (0 is
     * H.264) and lacks the player gear's getCodecType that Prefer H.264 reads, so the H.264 ones
     * are kept here by that code first, when one of them has an address.
     */
    static List<?> preferred(List<?> gears) {
        List<?> kept = gears;
        if (gears.size() > 1 && SettingsStatus.h264PlaybackEnabled && Settings.PREFER_H264.get()) {
            List<Object> h264 = new ArrayList<>();
            boolean usable = false;
            for (Object gear : gears) {
                Object code = Reflect.property(gear, "isBytevc1", "isBytevc1");
                if (code instanceof Number && ((Number) code).intValue() == 0) {
                    h264.add(gear);
                    usable |= QualitySelector.hasUsableAddress(gear);
                }
            }
            if (usable) kept = h264;
        }
        return H264Playback.preferredGears(kept);
    }

    /** Every gear the row kept, or the ones TikTok's trim was offered when it kept none. */
    static List<?> rowGears(List<?> offered, Object video) {
        Object raw = QualitySelector.rawGears(video);
        return raw instanceof List<?> && !((List<?>) raw).isEmpty() ? (List<?>) raw : offered;
    }

    private static String gearCount(int count) {
        return count + (count == 1 ? " gear" : " gears");
    }

    /** A gear by name and height, then its codec when it says one: "lower_540_0 540p H.264". */
    static String describeWithCodec(Object gear) {
        String codec = codecName(Reflect.property(gear, "isBytevc1", "isBytevc1"));
        return QualitySelector.describe(gear) + (codec == null ? "" : " " + codec);
    }

    /**
     * How many of the post's new gears are H.264, and how many entries named no codec code, to
     * follow "N from its post". Empty when a kept entry from an older save didn't count them.
     */
    private static String postCodecs(Post post) {
        if (post.h264 < 0) return "";
        String line = ", " + (post.h264 == 0 ? "none" : String.valueOf(post.h264)) + " of them H.264";
        return post.uncoded == 0 ? line : line + ", " + post.uncoded + " with no codec code";
    }

    /**
     * Which of Prefer H.264 video and Play SDR instead of HDR narrowed a pick. A gear picked from
     * a post is taken again without asking only under the same ones, so a save made again right
     * after either switch changed asks the post and picks by the new setting.
     */
    static String pickRules() {
        return (SettingsStatus.h264PlaybackEnabled && Settings.PREFER_H264.get() ? "h264" : "any codec")
                + (Settings.PLAY_SDR.get() ? ", sdr" : "");
    }

    /**
     * A post entry's codec code: its is_bytevc1, else the digit its gear name ends in (TikTok
     * names a gear _0 for H.264, _1 for HEVC and _2 for ByteVC2, which matched the code on every
     * gear the S22 logged), else 0, what TikTok's own model reads for an entry without the code.
     */
    static int codecCode(JSONObject entry) {
        if (entry.has("is_bytevc1")) return entry.optInt("is_bytevc1");
        String name = entry.optString("gear_name", "");
        int last = name.length() - 1;
        if (last >= 2 && name.charAt(last - 1) == '_' && name.charAt(last) >= '0' && name.charAt(last) <= '2') {
            return name.charAt(last) - '0';
        }
        return 0;
    }

    /**
     * What a gear is known by between the download and the page: its address's url key, which is
     * also the name TikTok's video cache files it under, or its name and bitrate when it has none.
     */
    static String keyOf(Object gear) {
        if (gear == null) return null;
        Object url = Reflect.invoke(gear, "getUrlKey");
        if (!(url instanceof String) || ((String) url).isEmpty()) {
            url = Reflect.property(Reflect.property(gear, "getPlayAddr", "playAddr"), "getUrlKey", "urlKey");
        }
        if (url instanceof String && !((String) url).isEmpty()) return (String) url;
        String name = Reflect.string(gear, "getGearName", "gearName");
        Object rate = Reflect.readField(gear, "bitRate");
        if (name == null && !(rate instanceof Number)) return null;
        return "gear:" + (name == null ? "" : name) + '|' + (rate instanceof Number ? rate : "");
    }

    private static Object find(List<?> gears, String key) {
        for (Object gear : gears) {
            if (key.equals(keyOf(gear))) return gear;
        }
        return null;
    }

    /**
     * The gears of a video TikTok plays adaptively (DASH), or null for any other video.
     *
     * <p>{@code Video.getBitRate} hands back an empty list for such a video, so TikTok's trim
     * empties it and the download saves whatever its adaptive model or plain address offers,
     * usually a light rendition. Its row still keeps every gear in the raw list, and the adaptive
     * model is built from that list unless the server sent one.
     */
    static List<?> adaptiveGears(Object video) {
        if (video == null || !Boolean.TRUE.equals(Reflect.invoke(video, "hasDashBitrate"))) return null;
        Object raw = QualitySelector.rawGears(video);
        return raw instanceof List<?> && !((List<?>) raw).isEmpty() ? (List<?>) raw : null;
    }

    /**
     * Narrows the adaptive model a video carries, string and map alike, to the entry for
     * {@code gear}, so the downloader and the player have only that one to pick. A video with no
     * model yet builds one from the trimmed raw list, which is that gear alone. False when the
     * video has a model and none of its entries is that gear, so the caller leaves it to TikTok.
     */
    static boolean pinModel(Object video, Object gear) {
        Object text = Reflect.readField(video, "dVideoModel");
        Object map = Reflect.readField(video, "dVideoModelV2");
        String pinnedText = null;
        Map<Object, Object> pinnedMap = null;
        if (text instanceof String && !((String) text).trim().isEmpty()) {
            pinnedText = pinnedJson((String) text, gear);
            if (pinnedText == null) return false;
        }
        if (map instanceof Map<?, ?> && !((Map<?, ?>) map).isEmpty()) {
            pinnedMap = pinnedMap((Map<?, ?>) map, gear);
            if (pinnedMap == null) return false;
        }
        if (pinnedText != null && !set(video, "setVideoModelStr", String.class, pinnedText)) return false;
        return pinnedMap == null || set(video, "setVideoModelMap", Map.class, pinnedMap);
    }

    private static String pinnedJson(String model, Object gear) {
        try {
            JSONObject root = new JSONObject(model);
            JSONObject dynamic = root.optJSONObject("dynamic_video");
            JSONArray entries = dynamic == null ? null : dynamic.optJSONArray("dynamic_video_list");
            if (entries == null) return null;
            JSONArray kept = new JSONArray();
            for (int i = 0; i < entries.length(); i++) {
                Object entry = entries.get(i);
                if (isEntryFor(entry, gear)) kept.put(entry);
            }
            if (kept.length() == 0) return null;
            dynamic.put("dynamic_video_list", kept);
            return root.toString();
        } catch (JSONException unreadable) {
            return null;
        }
    }

    private static Map<Object, Object> pinnedMap(Map<?, ?> model, Object gear) {
        Object dynamic = model.get("dynamic_video");
        Object entries = dynamic instanceof Map<?, ?> ? ((Map<?, ?>) dynamic).get("dynamic_video_list") : null;
        if (!(entries instanceof List<?>)) return null;
        List<Object> kept = new ArrayList<>();
        for (Object entry : (List<?>) entries) {
            if (isEntryFor(entry, gear)) kept.add(entry);
        }
        if (kept.isEmpty()) return null;
        Map<Object, Object> pinnedDynamic = new LinkedHashMap<>((Map<?, ?>) dynamic);
        pinnedDynamic.put("dynamic_video_list", kept);
        Map<Object, Object> pinned = new LinkedHashMap<>(model);
        pinned.put("dynamic_video", pinnedDynamic);
        return pinned;
    }

    /**
     * Whether a model entry is {@code gear}: the same file hash when both carry one, which is
     * what TikTok's own model builder copies from the gear's address, and the same bitrate
     * otherwise.
     */
    static boolean isEntryFor(Object entry, Object gear) {
        Object playAddr = Reflect.property(gear, "getPlayAddr", "playAddr");
        String gearHash = Reflect.string(playAddr, "getFileHash", "fileHash");
        String entryHash = entryValue(entry, "file_hash");
        if (gearHash != null && !gearHash.isEmpty() && entryHash != null && !entryHash.isEmpty()) {
            return gearHash.equals(entryHash);
        }
        long rate = QualitySelector.bitRateOf(gear);
        String entryRate = entryValue(entry, "bitrate");
        return rate > 0 && entryRate != null && entryRate.equals(Long.toString(rate));
    }

    private static String entryValue(Object entry, String name) {
        Object value = entry instanceof JSONObject ? ((JSONObject) entry).opt(name)
                : entry instanceof Map<?, ?> ? ((Map<?, ?>) entry).get(name) : null;
        if (value instanceof Number) return Long.toString(((Number) value).longValue());
        return value == null || value == JSONObject.NULL ? null : value.toString().trim();
    }

    private static boolean set(Object target, String setter, Class<?> type, Object value) {
        try {
            target.getClass().getMethod(setter, type).invoke(target, value);
            return true;
        } catch (Throwable missing) {
            Logger.printDebug(() -> "Offline video quality could not call " + setter + ": " + missing);
            return false;
        }
    }

    /**
     * One line per save under Log diagnostics (#563): the video by its short code, what was saved,
     * every gear TikTok's trim was offered, every gear the row kept when that's more, the adaptive
     * model's size and the row's play addresses. A save that stayed blurry then shows whether a
     * sharper gear was there to pick. The line is only built when it is logged.
     */
    private static void logOffer(String id, String outcome, List<?> offered, Object video) {
        Logger.printDebug(() -> offerLine(id, outcome, offered, video));
    }

    static String offerLine(String id, String outcome, List<?> offered, Object video) {
        StringBuilder line = new StringBuilder("Offline video ").append(codeOf(id)).append(' ').append(outcome)
                .append(". TikTok offered ");
        appendGears(line, offered);
        Object raw = QualitySelector.rawGears(video);
        if (raw instanceof List<?> && !sameGears((List<?>) raw, offered)) {
            line.append(". The row keeps ");
            appendGears(line, (List<?>) raw);
        }
        int entries = modelEntries(video);
        if (entries >= 0) line.append(". Its adaptive model lists ").append(entries).append(entries == 1 ? " gear" : " gears");
        appendAddress(line, "H.264", Reflect.readField(video, "playAddrValue"));
        appendAddress(line, "HEVC", Reflect.readField(video, "playAddrBytevc1Value"));
        return line.toString();
    }

    /** Gears past this many are counted, not named, so one line stays readable in an export. */
    static final int MAX_NAMED_GEARS = 10;

    private static void appendGears(StringBuilder line, List<?> gears) {
        line.append(gears.size()).append(gears.size() == 1 ? " gear" : " gears");
        for (int i = 0; i < gears.size() && i < MAX_NAMED_GEARS; i++) {
            Object gear = gears.get(i);
            line.append(i == 0 ? ": " : ", ").append(QualitySelector.describe(gear))
                    .append(" at ").append(QualitySelector.bitRateOf(gear));
            String codec = codecName(Reflect.property(gear, "isBytevc1", "isBytevc1"));
            if (codec != null) line.append(' ').append(codec);
            if (!QualitySelector.hasUsableAddress(gear)) line.append(" with no address");
        }
        if (gears.size() > MAX_NAMED_GEARS) line.append(" and ").append(gears.size() - MAX_NAMED_GEARS).append(" more");
    }

    /** TikTok's codec code for a gear, by name: 0 is H.264, 1 HEVC, 2 ByteVC2. Null when unreadable. */
    private static String codecName(Object code) {
        if (!(code instanceof Number)) return null;
        switch (((Number) code).intValue()) {
            case 0: return "H.264";
            case 1: return "HEVC";
            case 2: return "ByteVC2";
            default: return "codec " + code;
        }
    }

    private static boolean sameGears(List<?> raw, List<?> offered) {
        if (raw.size() != offered.size()) return false;
        for (int i = 0; i < raw.size(); i++) {
            if (raw.get(i) != offered.get(i)) return false;
        }
        return true;
    }

    /** How many video entries the adaptive model lists, string or map, or -1 when it has none. */
    private static int modelEntries(Object video) {
        Object text = Reflect.readField(video, "dVideoModel");
        if (text instanceof String && !((String) text).trim().isEmpty()) {
            try {
                JSONObject dynamic = new JSONObject((String) text).optJSONObject("dynamic_video");
                JSONArray entries = dynamic == null ? null : dynamic.optJSONArray("dynamic_video_list");
                if (entries != null) return entries.length();
            } catch (JSONException unreadable) {
                return -1;
            }
        }
        Object map = Reflect.readField(video, "dVideoModelV2");
        Object dynamic = map instanceof Map<?, ?> ? ((Map<?, ?>) map).get("dynamic_video") : null;
        Object entries = dynamic instanceof Map<?, ?> ? ((Map<?, ?>) dynamic).get("dynamic_video_list") : null;
        return entries instanceof List<?> ? ((List<?>) entries).size() : -1;
    }

    /** A play address the row carries beside its gears: its size on screen and on disk. */
    private static void appendAddress(StringBuilder line, String codec, Object address) {
        if (address == null) return;
        line.append(". Its ").append(codec).append(" address is ");
        Object width = Reflect.property(address, "getWidth", "width");
        Object height = Reflect.property(address, "getHeight", "height");
        if (width instanceof Number && height instanceof Number && ((Number) width).longValue() > 0) {
            line.append(width).append('x').append(height);
        } else {
            line.append("unsized");
        }
        Object size = Reflect.property(address, "getSize", "size");
        if (size instanceof Number && ((Number) size).longValue() > 0) {
            line.append(", ").append(((Number) size).longValue() / 1024).append(" KB");
        }
        Object urls = Reflect.property(address, "getUrlList", "urlList");
        if (!(urls instanceof List<?>) || ((List<?>) urls).isEmpty()) line.append(", with no URL");
    }

    /**
     * The video's short code: the same for one video while TikTok runs, so a device check can
     * follow it from line to line, and meaningless outside it. Letters only, so the export's
     * redactor, which drops long digit runs, leaves it alone.
     */
    static String codeOf(String id) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(Salt.BYTES);
            byte[] hash = digest.digest(id.getBytes(StandardCharsets.UTF_8));
            char[] code = new char[CODE_LETTERS];
            for (int i = 0; i < code.length; i++) code[i] = (char) ('a' + (hash[i] & 0xFF) % 26);
            return new String(code);
        } catch (Exception unavailable) {
            // Never the id itself.
            return "?";
        }
    }

    static final int CODE_LETTERS = 6;

    /** Made on the first code, not when TikTok loads the class. */
    private static final class Salt {
        static final byte[] BYTES = new byte[16];

        static {
            new SecureRandom().nextBytes(BYTES);
        }
    }

    // ---- the post's own gears (#563) ----------------------------------------------------------

    /** The one-post GET TikTok opens a shared link with. Its reply lists every gear the post has. */
    static final String DETAIL_PATH = "/aweme/v1/aweme/detail/";

    /** Where a post's reply comes from: TikTok's own client, or a test's. */
    interface Source {
        String get(String path, Map<String, String> query) throws Exception;
    }

    static volatile Source sourceForTests;

    /** The least time between two lookups, so a batch of saves asks for one post at a time. */
    static volatile long lookupPaceMillis = 1_000;

    /**
     * How long a gear picked from a post stays good for the download's other trim of the same
     * video, which then takes it again without asking.
     */
    static final long FRESH_MILLIS = 10 * 60 * 1000L;

    /** The folder in TikTok's files keeping the entry of each gear picked from a post, by video id. */
    static final String ENTRIES_DIR = "hushfeed_offline_gear_entries";

    /** How many new gears the post listed, kept beside the picked gear's entry. */
    private static final String POST_GEARS = "hushfeed_post_gears";
    /** How many of those were H.264. */
    private static final String POST_H264 = "hushfeed_post_h264";
    /** {@link #pickRules} when the gear was picked. */
    private static final String PICK_RULES = "hushfeed_pick_rules";

    static final int MAX_MISSES = 512;
    static final int MAX_CACHED_ENTRIES = 64;

    private static final Object LOOKUP_LOCK = new Object();
    /** When the last lookup started, by System.nanoTime. Guarded by {@link #LOOKUP_LOCK}. */
    private static long lastLookup;
    private static boolean lookedUp;

    /** Why a post gave nothing, by video id, so the same video isn't asked again. Guarded by itself. */
    private static final Map<String, String> MISSES = lru(MAX_MISSES);
    /** Kept entries the offline page read back, by video id. Guarded by itself. */
    private static final Map<String, String> ENTRIES = lru(MAX_CACHED_ENTRIES);

    private static Map<String, String> lru(int max) {
        return new LinkedHashMap<String, String>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > max;
            }
        };
    }

    /** The new gears a video's post lists, built in its row's gear class, with each one's entry. */
    private static final class Post {
        final List<Object> gears = new ArrayList<>();
        final List<JSONObject> entries = new ArrayList<>();
        /** How many new gears the post listed. */
        int listed;
        /** How many of them are H.264, or -1 when that wasn't counted. */
        int h264 = -1;
        /** How many of them named no codec code of their own. */
        int uncoded;
        /** Why there are none, worded to follow "its post". */
        String missing;
    }

    /**
     * The gears the post of a video whose row has the one gear in {@code row} lists, other than
     * that one. The download's other trim of the same video takes the gear picked moments ago
     * again, without asking, unless Prefer H.264 video or Play SDR instead of HDR changed since.
     */
    private static Post post(String id, List<?> row) {
        Post post = new Post();
        Object template = row.get(0);
        JSONObject fresh = freshEntry(id);
        String key = fresh == null || !pickRules().equals(fresh.optString(PICK_RULES)) ? null : remembered(id);
        Object again = key == null ? null : build(template, fresh);
        if (again != null && key.equals(keyOf(again))) {
            post.gears.add(again);
            post.entries.add(fresh);
            post.listed = Math.max(1, fresh.optInt(POST_GEARS, 1));
            post.h264 = fresh.optInt(POST_H264, -1);
            return post;
        }
        String missed;
        synchronized (MISSES) {
            missed = MISSES.get(id);
        }
        if (missed != null) {
            post.missing = missed;
            return post;
        }
        if (Utils.isCurrentlyOnMainThread()) {
            post.missing = "isn't asked for on the main thread";
            return post;
        }
        try {
            pace();
            Map<String, String> query = new LinkedHashMap<>();
            query.put("aweme_id", id);
            Source forTests = sourceForTests;
            Source source = forTests != null ? forTests : AccountCountry::fetch;
            read(source.get(DETAIL_PATH, query), id, row, post);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            post.missing = "wasn't asked for, since the save was stopped";
            return post;
        } catch (Throwable error) {
            post.gears.clear();
            post.entries.clear();
            post.missing = "didn't load (" + error.getClass().getSimpleName() + ")";
        }
        post.listed = post.gears.size();
        if (post.gears.isEmpty()) {
            synchronized (MISSES) {
                MISSES.put(id, post.missing);
            }
        }
        return post;
    }

    /** Waits out the least time between two lookups. */
    private static void pace() throws InterruptedException {
        synchronized (LOOKUP_LOCK) {
            long wait = lookupPaceMillis - (System.nanoTime() - lastLookup) / 1_000_000L;
            if (lookedUp && wait > 0) Thread.sleep(wait);
            lastLookup = System.nanoTime();
            lookedUp = true;
        }
    }

    /** The post's gears out of its reply, each new one built like the row's gear. */
    private static void read(String json, String id, List<?> row, Post post) throws JSONException {
        JSONObject detail = json == null ? null : new JSONObject(json).optJSONObject("aweme_detail");
        if (detail == null) {
            post.missing = "came back empty";
            return;
        }
        String aid = detail.optString("aweme_id", "");
        if (!aid.isEmpty() && !aid.equals(id)) {
            post.missing = "came back as another post";
            return;
        }
        JSONObject video = detail.optJSONObject("video");
        JSONArray entries = video == null ? null : video.optJSONArray("bit_rate");
        if (entries == null || entries.length() == 0) {
            post.missing = "lists no gears";
            return;
        }
        Set<String> keys = new HashSet<>();
        for (Object gear : row) {
            String key = keyOf(gear);
            if (key != null) keys.add(key);
        }
        int h264 = 0;
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            Object gear = entry == null ? null : build(row.get(0), entry);
            String key = gear == null || !QualitySelector.hasUsableAddress(gear) ? null : keyOf(gear);
            if (key == null || !keys.add(key)) continue;
            post.gears.add(gear);
            post.entries.add(entry);
            if (codecCode(entry) == 0) h264++;
            if (!entry.has("is_bytevc1")) post.uncoded++;
        }
        post.h264 = h264;
        if (post.gears.isEmpty()) post.missing = "lists " + gearCount(entries.length()) + " and none new";
    }

    /**
     * A gear in {@code template}'s class, with an address in the class of the template's own, set
     * from a post's gear entry through their setters. Null when either can't be made or set.
     */
    static Object build(Object template, JSONObject entry) {
        Object model = Reflect.property(template, "getPlayAddr", "playAddr");
        JSONObject play = entry.optJSONObject("play_addr");
        String urlKey = play == null ? "" : play.optString("url_key", "");
        if (model == null || urlKey.isEmpty()) return null;
        Object gear = newLike(template);
        Object address = newLike(model);
        if (gear == null || address == null) return null;
        if (!put(address, "setUrlList", strings(play.optJSONArray("url_list"))) || !put(address, "setUrlKey", urlKey)) {
            return null;
        }
        put(address, "setUri", play.optString("uri", ""));
        put(address, "setWidth", play.optInt("width"));
        put(address, "setHeight", play.optInt("height"));
        put(address, "setSize", play.optLong("data_size"));
        put(address, "setFileHash", play.optString("file_hash", ""));
        put(address, "setaK", play.optString("player_access_key", ""));
        if (!put(gear, "setGearName", entry.optString("gear_name", ""))
                || !put(gear, "setBitRate", entry.optInt("bit_rate"))
                || !put(gear, "setBytevc1", codecCode(entry))
                || !put(gear, "setPlayAddr", address)) {
            return null;
        }
        put(gear, "setQualityType", entry.optInt("quality_type"));
        put(gear, "setFormat", entry.optString("format", ""));
        put(gear, "setHdrType", entry.optInt("HDR_type"));
        put(gear, "setHdrBit", entry.optInt("HDR_bit"));
        return gear;
    }

    private static Object newLike(Object sample) {
        try {
            return sample.getClass().getConstructor().newInstance();
        } catch (Throwable unbuildable) {
            Logger.printDebug(() -> "Offline video quality could not make a " + sample.getClass().getName()
                    + ": " + unbuildable);
            return null;
        }
    }

    /** Calls {@code target}'s public one-value setter that takes {@code value}. False when it has none. */
    private static boolean put(Object target, String setter, Object value) {
        for (Method method : target.getClass().getMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (types.length != 1 || !method.getName().equals(setter) || !takes(types[0], value)) continue;
            try {
                method.invoke(target, value);
                return true;
            } catch (Throwable refused) {
                Logger.printDebug(() -> "Offline video quality could not call " + setter + ": " + refused);
                return false;
            }
        }
        return false;
    }

    private static boolean takes(Class<?> type, Object value) {
        if (type == int.class) return value instanceof Integer;
        if (type == long.class) return value instanceof Long;
        return !type.isPrimitive() && (value == null || type.isInstance(value));
    }

    private static List<String> strings(JSONArray array) {
        List<String> strings = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) {
            String value = array.optString(i, "");
            if (!value.isEmpty()) strings.add(value);
        }
        return strings;
    }

    private static int indexOf(List<?> list, Object item) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == item) return i;
        }
        return -1;
    }

    /** The gear the download saved from the post, built again from its kept entry, or null. */
    private static Object keptGear(String id, String key, List<?> row) {
        if (row.isEmpty()) return null;
        JSONObject entry = keptEntry(id);
        Object gear = entry == null ? null : build(row.get(0), entry);
        return gear != null && key.equals(keyOf(gear)) ? gear : null;
    }

    /**
     * Keeps the entry of the gear picked from a video's post, for the offline page, with what the
     * post listed and the rules it was picked under, for the download's other trim.
     */
    private static void keepEntry(String id, JSONObject entry, Post post) {
        File file = entryFile(id);
        if (file == null) return;
        try {
            String text = new JSONObject(entry.toString()).put(POST_GEARS, post.listed).put(POST_H264, post.h264)
                    .put(PICK_RULES, pickRules()).toString();
            File folder = file.getParentFile();
            if (folder == null || (!folder.mkdirs() && !folder.isDirectory())) return;
            File temp = new File(folder, file.getName() + ".tmp");
            try (OutputStream out = new FileOutputStream(temp)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            // Android replaces the file in one rename; a desktop JVM won't rename over one.
            if (!temp.renameTo(file) && !(file.delete() && temp.renameTo(file))) {
                if (!temp.delete()) Logger.printDebug(() -> "Offline video quality left " + temp.getName());
                return;
            }
            synchronized (ENTRIES) {
                ENTRIES.put(id, text);
            }
        } catch (Throwable error) {
            Logger.printDebug(() -> "Offline video quality could not keep a post's gear: " + error);
        }
    }

    /** The kept entry for a video, or null. */
    private static JSONObject keptEntry(String id) {
        String text;
        synchronized (ENTRIES) {
            text = ENTRIES.get(id);
        }
        if (text == null) {
            File file = entryFile(id);
            text = file == null || !file.isFile() ? null : readText(file);
            if (text == null) return null;
            synchronized (ENTRIES) {
                ENTRIES.put(id, text);
            }
        }
        return parse(text);
    }

    /** The entry kept for a video within {@link #FRESH_MILLIS}, or null. */
    private static JSONObject freshEntry(String id) {
        File file = entryFile(id);
        if (file == null || !file.isFile()) return null;
        long age = System.currentTimeMillis() - file.lastModified();
        return age < 0 || age >= FRESH_MILLIS ? null : parse(readText(file));
    }

    private static JSONObject parse(String text) {
        try {
            return text == null ? null : new JSONObject(text);
        } catch (JSONException unreadable) {
            return null;
        }
    }

    private static String readText(File file) {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable unreadable) {
            return null;
        }
    }

    /** Lets go of a video's kept entry. */
    private static void dropEntry(String id) {
        synchronized (ENTRIES) {
            ENTRIES.remove(id);
        }
        File file = entryFile(id);
        if (file != null && file.exists() && !file.delete()) {
            Logger.printDebug(() -> "Offline video quality could not delete a kept gear");
        }
    }

    /** Where a video's kept entry lives: by its id, which is digits only, else nowhere. */
    static File entryFile(String id) {
        Context context = Utils.getContext();
        if (context == null || id.isEmpty() || id.length() > 32) return null;
        for (int i = 0; i < id.length(); i++) {
            if (id.charAt(i) < '0' || id.charAt(i) > '9') return null;
        }
        return new File(new File(context.getFilesDir(), ENTRIES_DIR), id + ".json");
    }

    private static String idOf(Aweme aweme) {
        String id = aweme == null ? null : aweme.getAid();
        return id == null || id.isEmpty() ? null : id;
    }

    /** The gear key remembered for this video, or null. */
    static String remembered(String id) {
        SharedPreferences preferences = preferences();
        String value = preferences == null ? null : preferences.getString(id, null);
        int bar = value == null ? -1 : value.indexOf('|');
        return bar < 0 || bar == value.length() - 1 ? null : value.substring(bar + 1);
    }

    static void remember(String id, String key) {
        SharedPreferences preferences = preferences();
        if (preferences == null) return;
        synchronized (LOCK) {
            if (known < 0) known = preferences.getAll().size();
            if (key.equals(remembered(id))) return;
            boolean fresh = !preferences.contains(id);
            SharedPreferences.Editor edit = preferences.edit()
                    .putString(id, (System.currentTimeMillis() / 1000) + "|" + key);
            if (fresh) known++;
            if (known > MAX_REMEMBERED) known -= dropOldest(preferences, edit, known - KEPT_AFTER_PRUNE, id);
            edit.apply();
        }
    }

    /** Takes back what was remembered for a video TikTok saves its own choice of. */
    static void forget(String id) {
        SharedPreferences preferences = preferences();
        if (preferences == null) return;
        synchronized (LOCK) {
            if (!preferences.contains(id)) return;
            preferences.edit().remove(id).apply();
            if (known > 0) known--;
            dropEntry(id);
        }
    }

    /**
     * Removes the {@code count} oldest entries in {@code edit}, never {@code saving}, the one the
     * same edit writes (a remove in an editor beats its put), and says how many it removed.
     */
    private static int dropOldest(SharedPreferences preferences, SharedPreferences.Editor edit, int count,
                                  String saving) {
        List<Map.Entry<String, ?>> entries = new ArrayList<>(preferences.getAll().entrySet());
        Collections.sort(entries, (a, b) -> Long.compare(stampOf(a.getValue()), stampOf(b.getValue())));
        int dropped = 0;
        for (Map.Entry<String, ?> entry : entries) {
            if (dropped >= count) break;
            if (saving.equals(entry.getKey())) continue;
            edit.remove(entry.getKey());
            dropEntry(entry.getKey());
            dropped++;
        }
        int removed = dropped;
        Logger.printDebug(() -> "Forgot the saved quality of the " + removed + " oldest offline videos");
        return dropped;
    }

    private static long stampOf(Object value) {
        if (!(value instanceof String)) return 0;
        String text = (String) value;
        int bar = text.indexOf('|');
        try {
            return bar <= 0 ? 0 : Long.parseLong(text.substring(0, bar));
        } catch (NumberFormatException unreadable) {
            return 0;
        }
    }

    private static SharedPreferences preferences() {
        Context context = Utils.getContext();
        return context == null ? null : context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    static void resetForTests() {
        synchronized (LOCK) {
            known = -1;
        }
        synchronized (LOOKUP_LOCK) {
            lookedUp = false;
        }
        synchronized (MISSES) {
            MISSES.clear();
        }
        synchronized (ENTRIES) {
            ENTRIES.clear();
        }
        sourceForTests = null;
        lookupPaceMillis = 1_000;
    }
}
