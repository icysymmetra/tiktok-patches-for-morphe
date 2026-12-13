/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.download;

import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import com.ss.android.ugc.aweme.base.model.UrlModel;
import java.util.ArrayList;
import java.util.List;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Selects only actual video gears, never cover or thumbnail URLs. */
public final class QualitySelector {
    private static final Pattern HEIGHT = Pattern.compile("(?<![0-9])(2160|1440|1080|960|720|640|576|540|480|432|360|288|240)(?![0-9])");
    private QualitySelector() {}

    /**
     * Every rendition of the video as TikTok received it, never the playback getter, which
     * Playback quality may narrow. getRawBitRate returns the backing list whole (Playback quality
     * leaves it alone for exactly this); without it the field is read under both names it has
     * had: bitRate on 46.2.3, bitRateList on 47.0.3. Reading bitRate alone found nothing on
     * 47.0.3, so every chosen quality fell back to TikTok's own save (S22, 2026-09-23).
     */
    public static Object rawGears(Object video) {
        if (video == null) return null;
        Object raw = Reflect.invoke(video, "getRawBitRate");
        if (raw == null) raw = Reflect.readField(video, "bitRateList");
        if (raw == null) raw = Reflect.readField(video, "bitRate");
        return raw;
    }

    /**
     * The usual height of TikTok's own file: a rendition past it is taller than a file whose
     * height isn't listed (#240).
     */
    static final int TALL_ENOUGH = 720;

    /**
     * One of the video's own play addresses, shaped like a gear so the save path takes it as a
     * pick: it has a name, a play address and a codec code, and nothing else.
     */
    public static final class SourceGear {
        private final String name;
        private final Object address;
        private final int codec;

        SourceGear(String name, Object address, int codec) {
            this.name = name;
            this.address = address;
            this.codec = codec;
        }

        public String getGearName() { return name; }
        public Object getPlayAddr() { return address; }
        public int isBytevc1() { return codec; }
    }

    /** Name, getter, field and codec code of each play address the Video model carries besides its gears. */
    private static final String[][] SOURCES = {
            {"play_addr_h264", "getPlayAddrH264", "playAddrValue", "0"},
            {"h264_play_addr", "getH264PlayAddr", "h264PlayAddrValue", "0"},
            {"play_addr_bytevc1", "getPlayAddrBytevc1", "playAddrBytevc1Value", "1"},
    };

    /**
     * The video's own H.264 and HEVC play addresses (H.264 and HEVC only), each
     * wrapped as a gear. A source the video lacks has a null address, so a report can say so. The
     * field is read before the getter: the getters tidy the model's codec fields as they answer.
     */
    static List<SourceGear> sources(Object video) {
        List<SourceGear> found = new ArrayList<>();
        if (video == null) return found;
        for (String[] source : SOURCES) {
            Object address = Reflect.readField(video, source[2]);
            if (address == null) address = Reflect.invoke(video, source[1]);
            found.add(new SourceGear(source[0], address, Integer.parseInt(source[3])));
        }
        return found;
    }

    public static UrlModel download(Object video) {
        String mode = Settings.DOWNLOAD_VIDEO_QUALITY.get();
        if ("auto".equals(mode)) return null;
        // Separate DASH tracks need the full download path and muxer, not a video-only URL.
        if (Boolean.TRUE.equals(Reflect.invoke(video, "hasDashBitrate"))) return null;
        Object raw = rawGears(video);
        Object gear = raw instanceof List<?> ? chooseForFile(video, (List<?>) raw, mode) : null;
        Object address = Reflect.property(gear, "getPlayAddr", "playAddr");
        return address instanceof UrlModel ? (UrlModel) address : null;
    }

    /** The rendition TikTok's player is to play: any codec, since TikTok decodes them all. */
    public static Object choose(List<?> gears, String mode) {
        return choose(gears, mode, null);
    }

    /**
     * Which of the renditions other players open a saved file is made from, by the download
     * codec setting (#400). Automatic takes H.264 over HEVC at the same height, since nearly every
     * player opens it. HEVC first takes the HEVC one there, often the sharper file at that height
     * (TikTok can serve its H.264 at a lower bitrate). H.264 only never saves HEVC.
     */
    enum FileCodec {
        H264_FIRST, HEVC_FIRST, H264_ONLY;

        static FileCodec of(String value) {
            if ("hevc".equals(value)) return HEVC_FIRST;
            if ("h264".equals(value)) return H264_ONLY;
            return H264_FIRST;
        }
    }

    /**
     * The rendition a saved file is made from: only one other players open ({@link #playable}),
     * and at the same height the codec the download codec setting puts first.
     */
    static Object chooseForFile(List<?> gears, String mode) {
        return choose(gears, mode, FileCodec.of(Settings.DOWNLOAD_VIDEO_CODEC.get()));
    }

    /**
     * The rendition a saved file of this video is made from, or null for TikTok's own file. When
     * the asked height is served only as ByteVC2 the playable choice is a shorter one, and
     * TikTok's own watermark-free download, which is H.264, can be the asked height: it wins when
     * its address says it is taller than the choice and no taller than asked (refutation review
     * of bd52abf1). An address that says nothing keeps the playable choice.
     */
    static Object chooseForFile(Object video, List<?> gears, String mode) {
        Object chosen = chooseForFile(gears, mode);
        if (chosen == null || "lowest".equals(mode) || "medium".equals(mode)) return chosen;
        int chosenHeight = height(chosen);
        Object tallest = choose(gears, mode, null);
        if (tallest == null || height(tallest) <= chosenHeight) return chosen;
        int own = ownHeight(video);
        int asked = "highest".equals(mode) ? 0 : Integer.parseInt(mode);
        return own > chosenHeight && (asked == 0 || own <= asked) ? null : chosen;
    }

    /**
     * How tall TikTok's own watermark-free download is, as the shorter side the way gear names
     * count; 0 when unknown or when only the watermarked address exists. Only the clean address
     * counts: a deferred save falls to the download addresses, and deferring onto a video with
     * nothing but the watermarked one would put the watermark on a save the rendition path kept
     * clean (refutation review of f792e71e).
     */
    static int ownHeight(Object video) {
        // Both download getters call download(this) at entry. Calling the clean getter here
        // re-enters this selection until the stack is exhausted. Its native 47.4.3 body simply
        // returns this field, so inspect the original address without going through the hook.
        Object address = Reflect.readField(video, "downloadNoWatermarkAddr");
        return usable(address) ? dimension(address) : 0;
    }

    /** {@code file} is null for playback, which takes any codec. */
    private static Object choose(List<?> gears, String mode, FileCodec file) {
        if (gears == null || "auto".equals(mode)) return null;
        if ("medium".equals(mode)) {
            List<Object> usable = new ArrayList<>();
            for (Object gear : gears) {
                if (hasUsableAddress(gear) && (file == null || playable(gear))
                        && (file != FileCodec.H264_ONLY || codec(gear) == 0)) usable.add(gear);
            }
            java.util.Collections.sort(usable, (a, b) -> {
                int rank = Integer.compare(height(a), height(b));
                if (rank == 0) rank = Long.compare(number(a, "getBitRate", "bitRate"), number(b, "getBitRate", "bitRate"));
                if (rank == 0) rank = Long.compare(size(a), size(b));
                return rank;
            });
            return usable.isEmpty() ? null : usable.get(usable.size() / 2);
        }
        int target;
        switch (mode == null ? "" : mode) {
            case "highest": case "lowest": target = 0; break;
            case "1080": case "720": case "540": case "480": case "360": target = Integer.parseInt(mode); break;
            default: return null;
        }
        // Each gear's height is read once: the name's pattern and the address reads ran for both
        // sides of every comparison, three player hooks a video, on the main thread (#344).
        boolean lowest = "lowest".equals(mode);
        Object best = null;
        int bestHeight = 0;
        for (Object gear : gears) {
            if (!hasUsableAddress(gear)) continue;
            if (file != null && !playable(gear)) continue;
            if (file == FileCodec.H264_ONLY && codec(gear) != 0) continue;
            int height = height(gear);
            if (target > 0 && height == 0) continue;
            if (best == null || better(gear, height, best, bestHeight, target, lowest, file)) {
                best = gear;
                bestHeight = height;
            }
        }
        return best;
    }

    /**
     * TikTok's codec code for a rendition (is_bytevc1): 0 is H.264, 1 is ByteVC1, which is HEVC
     * and plays on Android and in most players, and 2 is ByteVC2, which only TikTok's own player
     * decodes. A rendition without the code reads as H.264.
     */
    static int codec(Object gear) {
        Object code = Reflect.property(gear, "isBytevc1", "isBytevc1");
        return code instanceof Number ? ((Number) code).intValue() : 0;
    }

    /**
     * Whether a saved file of this rendition plays outside TikTok. 47.0.3 serves some heights only
     * as ByteVC2 (gear names ending in _2): saved, those came out with a video track no player
     * knew (codec tag bvc2, S22, 2026-09-23). None of them is chosen for a file; when nothing else
     * is left, TikTok's own save, which is H.264, runs instead. Playback keeps them.
     */
    static boolean playable(Object gear) {
        int code = codec(gear);
        return code == 0 || code == 1;
    }

    private static boolean better(Object candidate, int a, Object current, int b,
                                  int target, boolean lowest, FileCodec file) {
        if (target > 0) {
            if ((a <= target) != (b <= target)) return a <= target;
            if (a != b) return a <= target ? a > b : a < b;
        }
        // At the same height, the codec the setting puts first. A file is only ever H.264 (0) or
        // HEVC (1) here, since ByteVC2 never gets this far.
        if (file != null && a == b && codec(candidate) != codec(current)) {
            return file == FileCodec.HEVC_FIRST
                ? codec(candidate) > codec(current)
                : codec(candidate) < codec(current);
        }
        int compare = Integer.compare(a, b);
        if (compare == 0) compare = Long.compare(number(candidate, "getBitRate", "bitRate"), number(current, "getBitRate", "bitRate"));
        if (compare == 0) compare = Long.compare(size(candidate), size(current));
        return lowest ? compare < 0 : compare > 0;
    }

    /** A gear the way a report names it: its gear name and the height it plays at. */
    public static String describe(Object gear) {
        String name = Reflect.string(gear, "getGearName", "gearName");
        int height = height(gear);
        return (name == null || name.isEmpty() ? "unnamed" : name) + (height > 0 ? " " + height + "p" : "");
    }

    /** A gear's bitrate in the unit TikTok gives it, or 0 when it doesn't say. */
    public static long bitRateOf(Object gear) {
        return number(gear, "getBitRate", "bitRate");
    }

    /** A gear's size as the shorter side, from its name or its address, or 0. */
    public static int heightOf(Object gear) {
        return height(gear);
    }

    private static int height(Object gear) {
        String name = Reflect.string(gear, "getGearName", "gearName");
        if (name != null) {
            Matcher matcher = HEIGHT.matcher(name);
            if (matcher.find()) return Integer.parseInt(matcher.group(1));
        }
        return dimension(Reflect.property(gear, "getPlayAddr", "playAddr"));
    }

    /** An address's size as the shorter side, or the one side it gives, or 0. */
    static int dimension(Object address) {
        long width = number(address, "getWidth", "width"), height = number(address, "getHeight", "height");
        return (int) (width > 0 && height > 0 ? Math.min(width, height) : Math.max(width, height));
    }

    static long size(Object gear) {
        return addressSize(Reflect.property(gear, "getPlayAddr", "playAddr"));
    }

    /** The size TikTok lists for an address, or 0. */
    static long addressSize(Object address) {
        return number(address, "getSize", "size");
    }

    private static long number(Object value, String getter, String field) {
        Object raw = Reflect.property(value, getter, field);
        return raw instanceof Number ? ((Number) raw).longValue() : 0;
    }

    /**
     * Whether a rendition's play address holds a URL this would choose: the same test for the
     * player's gears and a save's, and nothing about the codec, so ByteVC2 passes it. A missing,
     * empty or unreadable address does not.
     */
    public static boolean hasUsableAddress(Object gear) {
        return usable(Reflect.property(gear, "getPlayAddr", "playAddr"));
    }

    private static boolean usable(Object address) {
        Object urls = Reflect.property(address, "getUrlList", "urlList");
        if (!(urls instanceof List<?>)) return false;
        for (Object url : (List<?>) urls) {
            if (url instanceof String && MediaTransport.hasAllowedShape((String) url)) return true;
        }
        return false;
    }
}
