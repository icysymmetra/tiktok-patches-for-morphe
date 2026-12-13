/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.playback;

import android.media.MediaFormat;
import android.os.Build;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Plays the SDR rendition of a video that also comes in HDR.
 *
 * <p>An HDR stream on a phone with an HDR screen makes the panel jump to full brightness when it
 * starts. TikTok has its own switch for this, the accessibility setting {@code keva_is_hdr_off}
 * that {@code PlayerConfigImpl.isForceHdrOff} reads, and when its experiment is on the player
 * keeps only the gears whose {@code hdrType} is 0. The experiment is off for most accounts, so
 * the patch does the same filtering itself on the one door into the player's gear list,
 * {@code SimVideo.setBitRate} and {@code SimVideoUrlModel.setBitRate}, and answers TikTok's own
 * question with yes as well.
 *
 * <p>An adaptive (DASH) video doesn't play from that list. Its gears ride in a model the player
 * hands the native engine whole, {@code dynamic_video.dynamic_video_list}, and the engine's own
 * switching picks among them, HDR entries included; on 48.1.3 such a video's gear list is empty
 * (#575). So the four doors into those models, {@code SimVideoUrlModel.setDashVideoModelMap} and
 * {@code setDashVideoModelStr} and {@code SimVideo.setVideoModelMap} and {@code setVideoModelStr},
 * lose their HDR entries the same way.
 *
 * <p>HDR is any {@code hdrType} but 0. That's what TikTok's own SDR filter keeps (the processUrl
 * step that asks {@code isForceHdrOff} keeps the gears whose type is 0), and it's wider than
 * {@code SimBitRate.isHdr}'s {@code 1 || 2}, so a newer HDR kind goes too. A list with no SDR
 * gear in it goes back whole: a video only offered in HDR still plays.
 *
 * <p>Some HDR streams carry no mark at all. A Dolby Vision / HDR10+ post on 48.0.4 came with five
 * gears of type 0 and an empty adaptive model, and the S22's panel still went to HDR for it
 * (#575). So two more steps hold the picture SDR whatever the stream says. The player engine's
 * Java decoder setup asks the decoder for SDR output ({@code color-transfer-request}, Android 12
 * and later), which a decoder that can tone map honors and any other ignores. And on Android 15
 * and later the layer the player draws into gets a desired HDR headroom of 1, so the panel isn't
 * asked for any brightness past SDR white even when the frames stay HDR.
 */
public final class SdrPlayback {
    static final String FAMILY = "SDR playback";

    /** {@code MediaFormat.KEY_COLOR_TRANSFER_REQUEST}, the transfer a decoder is asked to put out. */
    static final String TRANSFER_REQUEST = "color-transfer-request";
    /** {@code MediaFormat.COLOR_TRANSFER_SDR_VIDEO}. */
    static final int SDR_VIDEO = 3;
    /** The headroom a held layer asks for: SDR white and nothing past it. 0 is the platform's "no limit". */
    static final float SDR_HEADROOM = 1f;

    /** Sets a layer's desired HDR headroom; {@code SurfaceControl.Transaction} on a phone. */
    interface Headroom {
        void set(Object layer, float ratio) throws Exception;
    }

    static Headroom headroomForTests;
    /** Stands in for {@code Build.VERSION.SDK_INT} when not 0. */
    static int sdkForTests;

    /** Layers whose headroom this set, so each is set once and given back when the switch goes off. */
    private static final Map<Object, Boolean> HELD = new WeakHashMap<>();
    /** The SurfaceControl field of each player class, null when it has none. */
    private static final Map<Class<?>, Field> LAYER_FIELDS = new HashMap<>();
    private static volatile boolean describedDecoder;
    private static volatile boolean describedLayer;

    /** The last few model strings and what they became, so a model set twice is parsed once. */
    private static final Map<String, String> MODELS = new LinkedHashMap<String, String>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 8;
        }
    };

    private static volatile boolean described;
    private static volatile boolean describedModel;

    private SdrPlayback() {}

    /** What {@code PlayerConfigImpl.isForceHdrOff} answers. */
    public static boolean forceHdrOff(boolean original) {
        return original || Settings.PLAY_SDR.get();
    }

    /** The gear list handed to {@code SimVideo.setBitRate}. */
    public static List<?> filterPlayerVideoGears(List<?> original) {
        return filter(original, "SimVideo#setBitRate");
    }

    /** The gear list handed to {@code SimVideoUrlModel.setBitRate}. */
    public static List<?> filterPlayerUrlModelGears(List<?> original) {
        return filter(original, "SimVideoUrlModel#setBitRate");
    }

    /**
     * The same list without its HDR gears, when the switch is on and at least one SDR gear is
     * left, unless no SDR gear has a playable address while an HDR one does
     * ({@link PreferredGears}). Playback quality calls this first so it picks among SDR gears
     * only, whichever of the two hooks runs first.
     */
    static List<?> dropHdr(List<?> original) {
        if (original == null || original.size() < 2 || !Settings.PLAY_SDR.get()) return original;
        List<Object> sdr = new ArrayList<>(original.size());
        for (Object gear : original) {
            if (!isHdr(gear)) sdr.add(gear);
        }
        return PreferredGears.narrow(original, sdr, "Play SDR instead of HDR");
    }

    /**
     * Hands back {@link H264Playback#preferredGears}, so this hook and Prefer H.264 video's on
     * the same setter agree whichever runs first. Only the HDR gears this step dropped count
     * toward its own report.
     */
    private static List<?> filter(List<?> original, String member) {
        List<?> codec = H264Playback.keepH264(original);
        List<?> result = dropHdr(codec);
        if (result != codec) {
            HookStatus.bound(FAMILY, member);
            if (!described) {
                described = true;
                int dropped = codec.size() - result.size();
                Logger.printInfo(() -> "SDR playback dropped " + dropped + " HDR gear(s) of "
                        + codec.size() + " from " + member);
            }
        }
        return result;
    }

    /** The adaptive model map handed to {@code setDashVideoModelMap} or {@code SimVideo.setVideoModelMap}. */
    public static Map<?, ?> filterModelMap(Map<?, ?> original) {
        if (original == null || !Settings.PLAY_SDR.get()) return original;
        Object raw = original.get("dynamic_video");
        if (!(raw instanceof Map<?, ?>)) return original;
        Object list = ((Map<?, ?>) raw).get("dynamic_video_list");
        if (!(list instanceof List<?>)) return original;
        List<Object> sdr = sdrVariants((List<?>) list);
        if (sdr == null) return original;
        Map<Object, Object> dynamic = new LinkedHashMap<>((Map<?, ?>) raw);
        dynamic.put("dynamic_video_list", sdr);
        Map<Object, Object> result = new LinkedHashMap<>(original);
        result.put("dynamic_video", dynamic);
        describeModel("model map", ((List<?>) list).size(), sdr.size());
        return result;
    }

    /** The adaptive model string handed to {@code setDashVideoModelStr} or {@code SimVideo.setVideoModelStr}. */
    public static String filterModelJson(String original) {
        if (original == null || !Settings.PLAY_SDR.get() || !original.contains("hdr_type")) return original;
        synchronized (MODELS) {
            String cached = MODELS.get(original);
            if (cached != null) return cached;
        }
        String result = original;
        try {
            JSONObject root = new JSONObject(original);
            JSONObject dynamic = root.optJSONObject("dynamic_video");
            JSONArray values = dynamic == null ? null : dynamic.optJSONArray("dynamic_video_list");
            if (values != null) {
                List<Object> variants = new ArrayList<>(values.length());
                for (int i = 0; i < values.length(); i++) variants.add(values.get(i));
                List<Object> sdr = sdrVariants(variants);
                if (sdr != null) {
                    JSONArray kept = new JSONArray();
                    for (Object variant : sdr) kept.put(variant);
                    dynamic.put("dynamic_video_list", kept);
                    result = root.toString();
                    describeModel("model string", variants.size(), sdr.size());
                }
            }
        } catch (JSONException exception) {
            // Not a model this can read, so the engine gets it as TikTok built it.
        }
        synchronized (MODELS) {
            MODELS.put(original, result);
        }
        return result;
    }

    /**
     * The adaptive model's video entries without the HDR ones, or null when the switch is off,
     * nothing is HDR, or nothing would be left. Playback quality picks out of this list too.
     */
    static List<Object> sdrVariants(List<?> variants) {
        if (variants == null || variants.size() < 2 || !Settings.PLAY_SDR.get()) return null;
        List<Object> sdr = new ArrayList<>(variants.size());
        for (Object variant : variants) {
            if (hdrType(variant) == 0) sdr.add(variant);
        }
        return sdr.isEmpty() || sdr.size() == variants.size() ? null : sdr;
    }

    /** A model entry's {@code hdr_type}, 0 when it has none or it can't be read. */
    private static long hdrType(Object variant) {
        Object value = variant instanceof JSONObject ? ((JSONObject) variant).opt("hdr_type")
                : variant instanceof Map<?, ?> ? ((Map<?, ?>) variant).get("hdr_type") : null;
        if (value instanceof Number) return ((Number) value).longValue();
        if (value == null) return 0;
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static void describeModel(String what, int before, int after) {
        HookStatus.bound(FAMILY, "adaptive " + what);
        if (describedModel) return;
        describedModel = true;
        int dropped = before - after;
        Logger.printInfo(() -> "SDR playback dropped " + dropped + " HDR entr" + (dropped == 1 ? "y" : "ies")
                + " of " + before + " from an adaptive " + what);
    }

    /**
     * Hooked just before the player engine configures a decoder with {@code format}: a video
     * decoder is asked for SDR output. One that can tone map hands the player SDR frames, so the
     * layer never holds an HDR picture; one that can't leaves the request unread.
     */
    public static void decodeAsSdr(MediaFormat format) {
        try {
            if (format == null || sdk() < 31 || !Settings.PLAY_SDR.get()) return;
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime == null || !mime.startsWith("video/")) return;
            format.setInteger(TRANSFER_REQUEST, SDR_VIDEO);
            HookStatus.bound(FAMILY, "decoder SDR output");
            if (describedDecoder) return;
            describedDecoder = true;
            Logger.printInfo(() -> "SDR playback asked the " + mime + " decoder for SDR output");
        } catch (Throwable failure) {
            // The player's own thread called in; the decoder starts as TikTok set it up.
            HookStatus.threw(FAMILY, "decoder SDR output", failure);
        }
    }

    /**
     * Called each time TikTok's player hangs its layer ({@code PlayerLayers}): on Android 15 and
     * later the layer's desired HDR headroom goes to 1, so the panel stays at SDR brightness
     * whatever the stream is. With the switch off, a layer this held goes back to no limit.
     */
    public static void holdLayer(Object layer) {
        if (layer == null || sdk() < 35) return;
        boolean on;
        try {
            on = SettingsStatus.sdrPlaybackEnabled && Settings.PLAY_SDR.get();
            synchronized (HELD) {
                if (on == HELD.containsKey(layer)) return;
                if (on) {
                    HELD.put(layer, Boolean.TRUE);
                } else {
                    HELD.remove(layer);
                }
            }
            Headroom headroom = headroomForTests;
            if (headroom != null) {
                headroom.set(layer, on ? SDR_HEADROOM : 0f);
            } else {
                setHeadroom(layer, on ? SDR_HEADROOM : 0f);
            }
        } catch (Throwable failure) {
            // Marked all the same, so a layer that can't take it isn't tried on every reparent.
            HookStatus.threw(FAMILY, "player layer headroom", failure);
            return;
        }
        if (!on) return;
        HookStatus.bound(FAMILY, "player layer headroom");
        if (describedLayer) return;
        describedLayer = true;
        Logger.printInfo(() -> "SDR playback held the player's layer at SDR brightness (HDR headroom "
                + SDR_HEADROOM + ", Android 15+)");
    }

    /**
     * The layer a player draws into: TTPlayerSurface keeps its SurfaceControl in a field of that
     * type (ProGuard named it), the only one it has. Null for anything else.
     */
    public static Object layerOf(Object player) {
        if (player == null) return null;
        try {
            Class<?> type = player.getClass();
            Field field;
            synchronized (LAYER_FIELDS) {
                if (LAYER_FIELDS.containsKey(type)) {
                    field = LAYER_FIELDS.get(type);
                } else {
                    field = layerField(type);
                    LAYER_FIELDS.put(type, field);
                }
            }
            return field == null ? null : field.get(player);
        } catch (Throwable unreadable) {
            return null;
        }
    }

    private static Field layerField(Class<?> type) {
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            for (Field field : at.getDeclaredFields()) {
                if (!"android.view.SurfaceControl".equals(field.getType().getName())) continue;
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    /** {@code SurfaceControl.Transaction.setDesiredHdrHeadroom}, Android 15's, read by name. */
    private static void setHeadroom(Object layer, float ratio) throws Exception {
        Class<?> control = Class.forName("android.view.SurfaceControl");
        Class<?> type = Class.forName("android.view.SurfaceControl$Transaction");
        Object transaction = type.getConstructor().newInstance();
        try {
            type.getMethod("setDesiredHdrHeadroom", control, float.class).invoke(transaction, layer, ratio);
            type.getMethod("apply").invoke(transaction);
        } finally {
            type.getMethod("close").invoke(transaction);
        }
    }

    private static int sdk() {
        return sdkForTests != 0 ? sdkForTests : Build.VERSION.SDK_INT;
    }

    /**
     * Whether TikTok marks the gear HDR: any type but 0, the rule TikTok's own SDR filter keeps.
     * A gear without a readable type counts as SDR, so a renamed member leaves the list as TikTok
     * built it.
     */
    static boolean isHdr(Object gear) {
        Object type = Reflect.invoke(gear, "getHdrType");
        if (type instanceof Integer) return (Integer) type != 0;
        return Boolean.TRUE.equals(Reflect.invoke(gear, "isHdr"));
    }

    static void resetForTests() {
        described = false;
        describedModel = false;
        describedDecoder = false;
        describedLayer = false;
        headroomForTests = null;
        sdkForTests = 0;
        synchronized (HELD) {
            HELD.clear();
        }
        synchronized (LAYER_FIELDS) {
            LAYER_FIELDS.clear();
        }
        synchronized (MODELS) {
            MODELS.clear();
        }
        PreferredGears.resetForTests();
    }
}
