/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.playback;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.preference.LogBufferManager;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.download.QualitySelector;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class PlaybackQuality {
    /**
     * How long the metered answer is reused. Every parsed video model asks, and the answer
     * comes from a system service, so it is not worth a binder call each time.
     */
    static final long METERED_CACHE_MS = 5_000L;

    /** The name this reports under on the Hook status row. */
    static final String FAMILY = "playback quality";

    /** The two getters the patch hooks, named the way the report should read. */
    static final String VIDEO_MODEL = "Video";
    static final String VIDEO_MODEL_GETTER = "getVideoModelStr";
    static final String DASH_MODEL = "VideoUrlModel";
    static final String DASH_MODEL_GETTER = "getDashVideoModelStr";
    /** The gear list getter both owners share, the path a phone with empty models is left with. */
    static final String GEARS_GETTER = "getBitRate";
    /**
     * The player kit's own models and the one setter every route into them goes through.
     *
     * <p>The player never reads {@code Video.getBitRate}. All four converters that build a
     * {@code SimVideo} or {@code SimVideoUrlModel} copy {@code getRawBitRate}, the list the
     * patch leaves whole for downloads and native DASH reconstruction, and the player's bitrate
     * selectors then choose out of what the setter stored. So a gear picked out of the aweme
     * model's getter was reported in the export and never played, which is what issue #3
     * described. Filtering what reaches the setter filters what the player chooses from, and
     * nothing else.
     */
    static final String PLAYER_VIDEO = "SimVideo";
    static final String PLAYER_URL_MODEL = "SimVideoUrlModel";
    static final String PLAYER_SETTER = "setBitRate";

    /**
     * The last few models read, by getter, quality and text. It held one: TikTok reads both model
     * getters for a video and a prefetched neighbour between them, so each switch re-parsed and
     * re-serialised a model it had just filtered, with TikTok's own parsed cache turned off by
     * cacheModel while a quality is set.
     */
    private static final int CACHE_ENTRIES = 4;
    private static final Map<JsonKey, String> CACHE = new LinkedHashMap<JsonKey, String>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<JsonKey, String> eldest) {
            return size() > CACHE_ENTRIES;
        }
    };
    /** Models actually parsed, for tests to tell a cache hit from a second parse. */
    static volatile int parsedForTests;
    private static volatile MeteredState meteredState;

    /**
     * Getters already described in the log, so an unusable model costs one line and not one per
     * video. Hook status dedupes the row itself; this holds the log to the same bound.
     */
    private static final Set<String> DESCRIBED =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    /** Distinct gear choices already written, so a feed of the same gears costs one line. */
    private static final Set<String> CHOICES = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final int MAX_CHOICES = 32;

    private PlaybackQuality() {}

    /**
     * The quality that applies right now. The mobile data choice is a ceiling: it lowers what
     * plays on a metered connection and never raises it, so setting 360p everywhere and 720p
     * on mobile data still gives 360p.
     */
    public static String mode() {
        return effectiveMode(Settings.PLAYBACK_QUALITY.get(), Settings.PLAYBACK_QUALITY_METERED.get(), isMetered());
    }

    static String effectiveMode(String mode, String meteredMode, boolean metered) {
        if (!metered || meteredMode == null || "off".equals(meteredMode)) return mode;
        return ceiling(meteredMode) < ceiling(mode) ? meteredMode : mode;
    }

    /** The tallest video a mode allows. Lower is more restrictive. */
    private static int ceiling(String mode) {
        if (mode == null) return Integer.MAX_VALUE;
        switch (mode) {
            case "lowest": return 0;
            case "highest": return Integer.MAX_VALUE - 1;
            case "auto": return Integer.MAX_VALUE;
            default:
                try {
                    return Integer.parseInt(mode);
                } catch (NumberFormatException ignored) {
                    return Integer.MAX_VALUE;
                }
        }
    }

    /** The Video bitrate limit's choices, in Mb/s after "off". */
    public static final String[] BITRATE_LIMITS = {"off", "1", "1.5", "2", "4", "8", "16"};

    /** The Video bitrate limit in bits a second, or 0 with none set (#454). 1.5 Mb/s is one (#533). */
    static long bitrateCap() {
        String limit = Settings.PLAYBACK_BITRATE_LIMIT.get();
        if (limit == null || "off".equals(limit)) return 0;
        try {
            java.math.BigDecimal bits = new java.math.BigDecimal(limit).movePointRight(6);
            return bits.signum() <= 0 ? 0 : bits.longValue();
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /**
     * The gears a video may play under the limit, judged per video, so a clip with an ordinary
     * bitrate keeps every gear it came with (#454). A gear that doesn't say its bitrate stays.
     * With no gear under the limit that can play, the lightest one that can is added, so the
     * player always has one.
     *
     * <p>Two lists used to come back whole, heavy gears and all (#533). One had every gear over
     * the limit and no address this reads as playable, so there was no "lightest that can play"
     * to keep. The other had its only gears under the limit without a playable address, which
     * {@link PreferredGears} answers by handing back the whole list. Like Prefer H.264 video, a
     * list where no gear has a playable address tells nothing about which plays, so the limit
     * stands there and the lightest by rate is kept.
     */
    static List<?> underCap(List<?> gears, long cap) {
        if (cap <= 0 || gears == null || gears.isEmpty()) return gears;
        if (gears.size() == 1) {
            // Nothing lighter to play, so it goes as it came. The report counts it, since a
            // heavy single-gear video looks the same on the phone as a limit that did nothing.
            Report.single(gears.get(0), cap);
            return gears;
        }
        int size = gears.size();
        long[] rates = new long[size];
        boolean anyUnder = false, keptPlays = false, anyPlays = false;
        int lightest = -1, lightestPlaying = -1;
        for (int i = 0; i < size; i++) {
            Object gear = gears.get(i);
            long rate = rates[i] = QualitySelector.bitRateOf(gear);
            boolean plays = QualitySelector.hasUsableAddress(gear);
            anyPlays |= plays;
            if (rate <= cap) {
                anyUnder = true;
                keptPlays |= plays;
            }
            if (rate <= 0) continue;
            if (lightest < 0 || rate < rates[lightest]) lightest = i;
            if (plays && (lightestPlaying < 0 || rate < rates[lightestPlaying])) lightestPlaying = i;
        }
        // The lightest that can play over the limit, when nothing under it can. With no
        // playable address anywhere, only when nothing at all is under the limit.
        int fallback = keptPlays ? -1 : anyPlays ? lightestPlaying : anyUnder ? -1 : lightest;
        List<Object> kept = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            if (i == fallback || rates[i] <= cap) kept.add(gears.get(i));
        }
        List<?> offered = PreferredGears.narrow(gears, kept, "Video bitrate limit");
        Report.offered(gears, rates, offered, fallback < 0 ? 0 : rates[fallback], cap);
        return offered;
    }

    private static boolean isMetered() {
        long now = SystemClock.elapsedRealtime();
        MeteredState cached = meteredState;
        if (cached != null && now - cached.atMs <= METERED_CACHE_MS) return cached.metered;

        boolean metered = false;
        try {
            Context context = Utils.getContext();
            ConnectivityManager manager = context == null ? null
                    : (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            // With no network at all (airplane mode) Android calls the connection metered, which
            // sent the offline page after the mobile data quality, a gear it never saved (#563).
            metered = manager != null && manager.getActiveNetwork() != null && manager.isActiveNetworkMetered();
        } catch (Throwable ignored) {
            // No permission or no service: treat the connection as unmetered and change nothing.
        }
        meteredState = new MeteredState(metered, now);
        return metered;
    }

    /** The gear list {@code Video.getBitRate} hands back. */
    public static List<?> filterVideoGears(List<?> original) {
        return filterGears(original, VIDEO_MODEL, GEARS_GETTER);
    }

    /** The gear list {@code VideoUrlModel.getBitRate} hands back. */
    public static List<?> filterDashGears(List<?> original) {
        return filterGears(original, DASH_MODEL, GEARS_GETTER);
    }

    /** The gear list handed to {@code SimVideo.setBitRate}, which the player carries. */
    public static List<?> filterPlayerVideoGears(List<?> original) {
        return filterGears(original, PLAYER_VIDEO, PLAYER_SETTER);
    }

    /** The gear list handed to {@code SimVideoUrlModel.setBitRate}, which the player chooses from. */
    public static List<?> filterPlayerUrlModelGears(List<?> original) {
        return filterGears(original, PLAYER_URL_MODEL, PLAYER_SETTER);
    }

    /**
     * Picks one gear out of the list the player chooses from, and says which.
     *
     * <p>This is the path issue #3's phone is left with: both model strings come back empty
     * there, and until now this path said nothing, so an export could not tell a list that was
     * never handed over from a gear that was chosen and then ignored by the player. A chosen
     * gear is a bound member of the Hook status family plus one report line per distinct
     * choice, naming the gear, its height and everything it was picked from. A list with gears
     * in it and nothing playable among them is a miss, named by its getter. A null or empty
     * list is an item with no gears at all, a photo post for one, and is left alone like a
     * model with one gear: on the S22 every feed has some, and a miss for each would leave the
     * family reading as broken on a build where the path works.
     */
    private static List<?> filterGears(List<?> original, String owner, String member) {
        String mode = mode();
        long cap = bitrateCap();
        boolean automatic = "auto".equals(mode);
        if (original == null || original.isEmpty() || (automatic && cap == 0)) return original;
        // With Prefer H.264 video or Play SDR instead of HDR on, the choice is made among the
        // gears those switches keep, whichever of the setter hooks runs first. The bitrate
        // limit then takes out what's too heavy for this video.
        List<?> preferred = H264Playback.preferredGears(original);
        List<?> offered = underCap(preferred, cap);
        describeCap(owner, member, cap, preferred, offered);
        if (automatic) {
            // TikTok goes on choosing, among what the limit left.
            HookStatus.bound(FAMILY, owner + '#' + member);
            return offered;
        }
        Object selected = QualitySelector.choose(offered, mode);
        if (selected == null) {
            HookStatus.missingMember(FAMILY, "playable gear list from", owner, member);
            if (DESCRIBED.add(owner + '#' + member)) {
                Logger.printDebug(() -> owner + '.' + member
                        + " returned gears with no playable address, so playback quality leaves it to the app");
            }
            return offered;
        }
        HookStatus.bound(FAMILY, owner + '#' + member);
        // One gear is nothing to choose from. The list goes back as it came and no line is
        // written, or a feed of single-gear items pushes the choices that matter out of the
        // export, which is what the first export with gear lines in it looked like.
        if (offered.size() == 1) return offered;
        describeChoice(owner, member, mode, offered, selected);
        return new ArrayList<>(Collections.singletonList(selected));
    }

    /**
     * One line per kind of choice: the mode, the gear it settled on and the gears it had.
     * That is the line the device check reads to prove "lowest" is the smallest offered.
     *
     * <p>A kind is the mode, the source, the ladder of sizes offered and the size picked. Gear
     * names and bitrates differ on nearly every video, and keyed by them the lines filled the
     * event buffer: an export of 2026-09-27 (#21) was almost nothing else. The first line of
     * each kind keeps the names. The set starts over once it holds {@link #MAX_CHOICES} kinds,
     * so a quality mode switched late in a long session still writes the line that proves it.
     */
    private static void describeChoice(String owner, String member, String mode, List<?> offered, Object selected) {
        java.util.TreeSet<Integer> ladder = new java.util.TreeSet<>();
        for (Object gear : offered) ladder.add(QualitySelector.heightOf(gear));
        String kind = mode + '|' + owner + '#' + member + '|' + ladder + '|' + QualitySelector.heightOf(selected);
        if (CHOICES.size() >= MAX_CHOICES) CHOICES.clear();
        if (!CHOICES.add(kind)) return;
        StringBuilder gears = new StringBuilder();
        for (Object gear : offered) {
            if (gears.length() > 0) gears.append(", ");
            gears.append(QualitySelector.describe(gear)).append(" at ").append(QualitySelector.bitRateOf(gear));
        }
        String line = "Playback quality " + mode + " picked " + QualitySelector.describe(selected)
                + " at " + QualitySelector.bitRateOf(selected) + " of " + offered.size() + " gears from " + owner + '#' + member + ": " + gears;
        Logger.printInfo(() -> line);
    }

    /** One line per kind of cut, with the rates, which is what shows the limit reads them right. */
    private static void describeCap(String owner, String member, long cap, List<?> before, List<?> after) {
        if (before == after) return;
        String kind = "limit " + cap + '|' + owner + '#' + member + '|' + before.size() + '|' + after.size();
        if (CHOICES.size() >= MAX_CHOICES) CHOICES.clear();
        if (!CHOICES.add(kind)) return;
        StringBuilder gears = new StringBuilder();
        for (Object gear : before) {
            if (gears.length() > 0) gears.append(", ");
            gears.append(QualitySelector.describe(gear)).append(" at ").append(QualitySelector.bitRateOf(gear));
        }
        String line = "Video bitrate limit " + cap + " kept " + after.size() + " of " + before.size()
                + " gears from " + owner + '#' + member + ": " + gears;
        Logger.printInfo(() -> line);
    }

    public static Object cacheModel(Object original) {
        // Native parsed objects can retain a previous quality. Rebuild them from the filtered model.
        return "auto".equals(mode()) && bitrateCap() == 0 ? original : null;
    }

    public static Map<?, ?> filterMap(Map<?, ?> original) {
        String mode = mode();
        long cap = bitrateCap();
        if (original == null || ("auto".equals(mode) && cap == 0)) return original;
        Object raw = original.get("dynamic_video");
        if (!(raw instanceof Map<?, ?>)) return original;
        Map<?, ?> dynamic = (Map<?, ?>) raw;
        Object list = dynamic.get("dynamic_video_list");
        if (!(list instanceof List<?>) || ((List<?>) list).size() < 2) {
            if (list instanceof List<?> && ((List<?>) list).size() == 1 && cap > 0) {
                Report.single(new Variant(((List<?>) list).get(0), 0), cap);
            }
            return original;
        }
        List<?> variants = (List<?>) list;
        List<Object> kept = keptVariants(variants, mode, cap);
        if (kept == null) return original;
        Map<Object, Object> filtered = new LinkedHashMap<>(dynamic);
        filtered.put("dynamic_video_list", kept);
        Map<Object, Object> result = new LinkedHashMap<>(original);
        result.put("dynamic_video", filtered);
        return result;
    }

    /** The model string {@code Video.getVideoModelStr} hands back. */
    public static String filterVideoModelJson(String original) {
        return filterJson(original, VIDEO_MODEL, VIDEO_MODEL_GETTER);
    }

    /** The adaptive model string {@code VideoUrlModel.getDashVideoModelStr} hands back. */
    public static String filterDashVideoModelJson(String original) {
        return filterJson(original, DASH_MODEL, DASH_MODEL_GETTER);
    }

    /**
     * Picks one gear out of an adaptive model, and hands back whatever it was given when it
     * cannot.
     *
     * <p>A getter that returns something this cannot read is not an error to show anyone. Some
     * builds and some accounts leave the string empty, and a build that renames the model shape
     * hands back something else again; either way the right answer is the native quality and
     * silence. It used to parse whatever arrived and report the {@link JSONException} through
     * {@code Logger.printException}, which put {@code PlaybackQuality: Could not read the
     * playback quality model} on screen once per video. The place that question belongs is the
     * Hook status row, which names the getter and says it once.
     */
    private static String filterJson(String original, String owner, String getter) {
        String mode = mode();
        long cap = bitrateCap();
        if (original == null || ("auto".equals(mode) && cap == 0)) return original;
        // The getter is part of what is cached. Both getters can hand back the same unusable
        // string, and without this the first one to arrive answers for the second and Hook
        // status names only one of them.
        String choice = (cap == 0 ? mode : mode + '@' + cap) + (Settings.PLAY_SDR.get() ? "+sdr" : "");
        JsonKey key = new JsonKey(getter, choice, original);
        synchronized (CACHE) {
            String cached = CACHE.get(key);
            if (cached != null) return cached;
        }

        String result = original;
        // An empty string is what issue #3 reported: new JSONObject("") throws "End of input at
        // character 0". A model is a JSON object or it is not one this can pick a gear out of.
        // Read the first character rather than trimming: a well formed model is the whole
        // response body and copying it on every video costs more than the check saves.
        int first = 0;
        while (first < original.length() && Character.isWhitespace(original.charAt(first))) first++;
        if (first == original.length()) {
            // An empty model is an ordinary video, not a miss. Video.getVideoModelStr hands its
            // stored string back only when hasDashBitrate() is true and builds nothing
            // otherwise, so every non-adaptive item on every retained build arrives here as "",
            // and the picker's work for that item is done on the gear list. Counting it as a
            // miss made the reporter's "2 found, 2 missing" read as a broken build.
            if (DESCRIBED.add(owner + '#' + getter + " empty")) {
                Logger.printDebug(() -> owner + '.' + getter
                        + " returned an empty model, so playback quality reads the gear list for that video");
            }
        } else if (original.charAt(first) != '{') {
            unusable(owner, getter, "a model that is not a JSON object");
        } else {
            try {
                parsedForTests++;
                JSONObject root = new JSONObject(original);
                JSONObject dynamic = root.optJSONObject("dynamic_video");
                JSONArray values = dynamic == null ? null : dynamic.optJSONArray("dynamic_video_list");
                if (values != null && values.length() > 1) {
                    List<Object> variants = new ArrayList<>();
                    for (int i = 0; i < values.length(); i++) variants.add(values.get(i));
                    List<Object> kept = keptVariants(variants, mode, cap);
                    if (kept != null) {
                        JSONArray list = new JSONArray();
                        for (Object variant : kept) list.put(variant);
                        dynamic.put("dynamic_video_list", list);
                        result = root.toString();
                    }
                } else if (values != null && values.length() == 1 && cap > 0) {
                    Report.single(new Variant(values.get(0), 0), cap);
                }
                // A readable object with one gear, or none, is an ordinary video rather than a
                // miss: the getter gave what it promised and there was nothing to choose from.
                HookStatus.bound(FAMILY, owner + '#' + getter);
            } catch (JSONException exception) {
                unusable(owner, getter, "a model it could not read");
            }
        }
        synchronized (CACHE) {
            CACHE.put(key, result);
        }
        return result;
    }

    /**
     * Records a getter whose model no gear can be chosen out of. Hook status carries it to the
     * Diagnostics row and the exported report; the log line is written once per getter, so a
     * feed that scrolls all afternoon adds nothing after the first video.
     */
    private static void unusable(String owner, String getter, String what) {
        HookStatus.missingMember(FAMILY, "usable model from", owner, getter);
        if (!DESCRIBED.add(owner + '#' + getter)) return;
        Logger.printDebug(() -> owner + '.' + getter + " returned " + what
                + ", so playback quality leaves it to the app");
    }

    /** Puts the PLAYBACK section in every export from the settings screen on, when the patch is in. */
    public static void installReport() {
        if (SettingsStatus.playbackQualityEnabled) Report.register();
    }

    /**
     * The PLAYBACK section of the diagnostic report (#533). Someone who watches a heavy video play
     * with the Video bitrate limit on can't tell on the phone whether the limit cut it, had
     * nothing lighter to give, or never saw it, and a download meter reads the same for all
     * three. TikTok asks for one video's gears many times, so each video counts once, known by
     * its rates and addresses.
     */
    static final class Report implements LogBufferManager.ReportSection {
        static final Report INSTANCE = new Report();
        private static final int SEEN_MAX = 512;
        /** The videos already counted, newest last, guarding every count below. */
        private static final Map<String, Boolean> SEEN = new LinkedHashMap<String, Boolean>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > SEEN_MAX;
            }
        };
        private static long cut, noneUnder, single, unrated;
        private static long lightestMin = Long.MAX_VALUE, lightestMax, singleMax;
        private static volatile boolean registered;

        static void register() {
            if (registered) return;
            registered = true;
            LogBufferManager.registerReportSection(INSTANCE);
        }

        /** A video with one gear, which plays whatever its rate. */
        static void single(Object gear, long cap) {
            long rate = QualitySelector.bitRateOf(gear);
            if (rate > 0 && rate <= cap) return;
            String key = key(cap, Collections.singletonList(gear), new long[]{rate});
            synchronized (SEEN) {
                if (SEEN.put(key, Boolean.TRUE) != null) return;
                if (rate <= 0) {
                    unrated++;
                } else {
                    single++;
                    singleMax = Math.max(singleMax, rate);
                }
            }
            register();
        }

        /** What the limit left of a video's gears, and the rate of the one it added back, or 0. */
        static void offered(List<?> gears, long[] rates, List<?> offered, long fallbackRate, long cap) {
            boolean hasUnrated = false;
            for (long rate : rates) hasUnrated |= rate <= 0;
            boolean wasCut = fallbackRate == 0 && offered.size() < gears.size();
            if (!hasUnrated && !wasCut && fallbackRate == 0) return;
            String key = key(cap, gears, rates);
            synchronized (SEEN) {
                if (SEEN.put(key, Boolean.TRUE) != null) return;
                if (hasUnrated) unrated++;
                if (wasCut) cut++;
                if (fallbackRate > 0) {
                    noneUnder++;
                    lightestMin = Math.min(lightestMin, fallbackRate);
                    lightestMax = Math.max(lightestMax, fallbackRate);
                }
            }
            register();
        }

        private static String key(long cap, List<?> gears, long[] rates) {
            String[] parts = new String[rates.length];
            for (int i = 0; i < rates.length; i++) parts[i] = rates[i] + ":" + firstAddress(gears.get(i));
            java.util.Arrays.sort(parts);
            StringBuilder key = new StringBuilder().append(cap);
            for (String part : parts) key.append('|').append(part);
            return key.toString();
        }

        private static int firstAddress(Object gear) {
            Object urls = Reflect.property(Reflect.property(gear, "getPlayAddr", "playAddr"), "getUrlList", "urlList");
            if (!(urls instanceof List<?>) || ((List<?>) urls).isEmpty()) return 0;
            Object url = ((List<?>) urls).get(0);
            return url == null ? 0 : url.hashCode();
        }

        /** Bits a second as Mb/s with one decimal, "2.4 Mb/s", "20 Mb/s". */
        static String megabits(long bits) {
            long tenths = (bits + 50_000) / 100_000;
            return (tenths % 10 == 0 ? String.valueOf(tenths / 10) : (tenths / 10) + "." + (tenths % 10)) + " Mb/s";
        }

        @Override public String title() {
            return "PLAYBACK";
        }

        @Override public List<String> lines() {
            List<String> lines = new ArrayList<>();
            if (!SettingsStatus.playbackQualityEnabled) return lines;
            long cap = bitrateCap();
            synchronized (SEEN) {
                if (cap == 0 && cut + noneUnder + single + unrated == 0) return lines;
                lines.add("Video bitrate limit: " + (cap == 0 ? "off" : megabits(cap)));
                lines.add("Videos since TikTok started that the limit moved to lighter gears: " + cut);
                String lightest = noneUnder == 0 ? ""
                        : ", the lightest that played was " + (lightestMin == lightestMax ? megabits(lightestMin)
                        : megabits(lightestMin).replace(" Mb/s", "") + " to " + megabits(lightestMax));
                lines.add("Videos since TikTok started with no gear under the limit: " + noneUnder + lightest);
                lines.add("Single-gear videos since TikTok started over the limit, played as they came: " + single
                        + (single == 0 ? "" : ", the heaviest " + megabits(singleMax)));
                lines.add("Videos since TikTok started with a gear that lists no bitrate, kept: " + unrated);
            }
            return lines;
        }

        static void resetForTests() {
            synchronized (SEEN) {
                SEEN.clear();
                cut = noneUnder = single = unrated = 0;
                lightestMin = Long.MAX_VALUE;
                lightestMax = singleMax = 0;
            }
        }
    }

    /** Forgets which getters have been described, so a test can watch the first one again. */
    static void resetForTests() {
        Report.resetForTests();
        DESCRIBED.clear();
        CHOICES.clear();
        synchronized (CACHE) {
            CACHE.clear();
        }
        parsedForTests = 0;
        meteredState = null;
    }

    /**
     * The variants that stay under this quality and limit, or null when the list is fine as it is.
     * With Play SDR instead of HDR on, the choice is made among the SDR entries only, so the
     * entry picked here isn't one the SDR hook on the player's setter would have dropped.
     */
    private static List<Object> keptVariants(List<?> all, String mode, long cap) {
        List<Object> sdr = SdrPlayback.sdrVariants(all);
        List<?> variants = sdr == null ? all : sdr;
        List<Variant> gears = new ArrayList<>();
        for (int i = 0; i < variants.size(); i++) gears.add(new Variant(variants.get(i), i));
        List<?> offered = underCap(gears, cap);
        Object selected = QualitySelector.choose(offered, mode);
        List<Object> kept = new ArrayList<>();
        if (selected != null) {
            kept.add(variants.get(((Variant) selected).index));
        } else if (offered != gears) {
            for (Object gear : offered) kept.add(variants.get(((Variant) gear).index));
        } else {
            return sdr;
        }
        return kept;
    }

    private static Object value(Object source, String key) {
        if (source instanceof JSONObject) return ((JSONObject) source).opt(key);
        return source instanceof Map<?, ?> ? ((Map<?, ?>) source).get(key) : null;
    }

    private static long number(Object source, String key) {
        Object value = value(source, key);
        if (value instanceof Number) return ((Number) value).longValue();
        try { return value == null ? 0 : Long.parseLong(value.toString()); }
        catch (NumberFormatException exception) { return 0; }
    }

    /** Named fields let the shared gear selector read the same metadata as native BitRate objects. */
    public static final class Variant {
        public final String gearName;
        public final long bitRate;
        public final Address playAddr;
        final int index;
        Variant(Object source, int index) {
            this.index = index;
            Object name = value(source, "gear_name");
            gearName = name == null ? "" : name.toString();
            long actual = number(source, "real_bitrate");
            bitRate = actual > 0 ? actual : number(source, "bitrate");
            playAddr = new Address(source);
        }
    }

    public static final class Address {
        public final long size, width, height;
        public final List<String> urlList = new ArrayList<>();
        Address(Object source) {
            size = number(source, "size"); width = number(source, "vwidth"); height = number(source, "vheight");
            for (String key : new String[]{"main_url", "backup_url_1", "backup_url_2", "backup_url_3"}) {
                Object url = value(source, key);
                if (url instanceof String) urlList.add((String) url);
            }
        }
    }

    private static final class MeteredState {
        final boolean metered;
        final long atMs;
        MeteredState(boolean metered, long atMs) { this.metered = metered; this.atMs = atMs; }
    }

    /** A model by getter, quality and text; the text's hash is the String's own, computed once. */
    private static final class JsonKey {
        final String getter, mode, source;
        JsonKey(String getter, String mode, String source) {
            this.getter = getter; this.mode = mode; this.source = source;
        }
        @Override public boolean equals(Object other) {
            if (!(other instanceof JsonKey)) return false;
            JsonKey that = (JsonKey) other;
            return getter.equals(that.getter) && mode.equals(that.mode) && source.equals(that.source);
        }
        @Override public int hashCode() {
            return (getter.hashCode() * 31 + mode.hashCode()) * 31 + source.hashCode();
        }
    }
}
