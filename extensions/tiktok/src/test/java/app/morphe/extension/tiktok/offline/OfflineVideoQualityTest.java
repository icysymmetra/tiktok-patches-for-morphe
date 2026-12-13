package app.morphe.extension.tiktok.offline;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.download.AdvancedDownloadsTest;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.DownloadsPreferenceCategory;
import com.ss.android.ugc.aweme.base.model.UrlModel;
import com.ss.android.ugc.aweme.feed.model.Aweme;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

/**
 * Best quality for Offline videos (#563): TikTok's seven {@code takeLast(1)} trims go through the
 * extension, which saves the sharpest gear when the switch is on, plays the saved one on the
 * offline page, and is TikTok's own trim everywhere else.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class OfflineVideoQualityTest {
    private static final String TITLE = "Best quality for Offline videos";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** TikTok's BitRate as the offline row keeps it: a name, a bitrate and an address with its cache key. */
    public static final class Rendition {
        public final String gearName;
        public final int bitRate;
        public final Address playAddr;

        Rendition(String name, int rate) {
            gearName = name;
            bitRate = rate;
            playAddr = new Address("https://example.com/" + name, "key-" + name);
        }

        public String getUrlKey() { return playAddr.getUrlKey(); }

        @Override public String toString() { return gearName; }
    }

    public static final class Address extends UrlModel {
        private final String url;
        private final String key;

        Address(String url, String key) { this.url = url; this.key = key; }

        @Override public List<String> getUrlList() { return Collections.singletonList(url); }
        @Override public String getUrlKey() { return key; }
        @Override public long getSize() { return 1_000L; }

        /** What TikTok's model builder copies into an adaptive entry's file_hash. */
        public String getFileHash() { return "hash-" + key; }
    }

    /**
     * A video TikTok plays adaptively: {@code getBitRate} hands back nothing, the row keeps every
     * gear, and the server may have sent the adaptive model as a string, a map or neither.
     */
    public static final class DashVideo {
        public List<Object> bitRateList;
        public String dVideoModel;
        public Map<?, ?> dVideoModelV2;

        DashVideo(List<?> gears, String model, Map<?, ?> map) {
            bitRateList = new ArrayList<>(gears);
            dVideoModel = model;
            dVideoModelV2 = map;
        }

        public boolean hasDashBitrate() { return true; }
        public List<Object> getRawBitRate() { return bitRateList; }
        public void setVideoModelStr(String model) { dVideoModel = model; }
        public void setVideoModelMap(Map map) { dVideoModelV2 = map; }
    }

    private static String modelJson(List<Rendition> entries) {
        try {
            JSONArray list = new JSONArray();
            for (Rendition gear : entries) {
                list.put(new JSONObject().put("file_hash", gear.playAddr.getFileHash())
                        .put("bitrate", gear.bitRate).put("main_url", "aHR0cHM6Ly9leGFtcGxlLmNvbQ=="));
            }
            JSONObject dynamic = new JSONObject().put("dynamic_type", "segment_base")
                    .put("dynamic_video_list", list)
                    .put("dynamic_audio_list", new JSONArray().put(new JSONObject().put("file_hash", "audio")));
            return new JSONObject().put("video_id", "v1").put("dynamic_video", dynamic).toString();
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }

    private static Map<String, Object> modelMap(List<Rendition> entries) {
        List<Object> list = new ArrayList<>();
        for (Rendition gear : entries) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("file_hash", gear.playAddr.getFileHash());
            entry.put("bitrate", gear.bitRate);
            list.add(entry);
        }
        Map<String, Object> dynamic = new LinkedHashMap<>();
        dynamic.put("dynamic_video_list", list);
        dynamic.put("dynamic_audio_list", Collections.singletonList(Collections.singletonMap("file_hash", "audio")));
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("video_id", "v1");
        model.put("dynamic_video", dynamic);
        return model;
    }

    private static List<String> hashesIn(String model) throws JSONException {
        JSONArray list = new JSONObject(model).getJSONObject("dynamic_video").getJSONArray("dynamic_video_list");
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) hashes.add(list.getJSONObject(i).getString("file_hash"));
        return hashes;
    }

    private static List<Object> hashesIn(Map<?, ?> model) {
        List<Object> hashes = new ArrayList<>();
        for (Object entry : (List<?>) ((Map<?, ?>) model.get("dynamic_video")).get("dynamic_video_list")) {
            hashes.add(((Map<?, ?>) entry).get("file_hash"));
        }
        return hashes;
    }

    /** A video with every gear its row kept, which Playback quality leaves whole for exactly this. */
    public static final class Video {
        public final List<Object> bitRateList;

        Video(List<?> gears) { bitRateList = new ArrayList<>(gears); }

        public List<Object> getRawBitRate() { return bitRateList; }
    }

    private final Rendition sharp = new Rendition("1080p", 2_400_000);
    private final Rendition middle = new Rendition("720p", 1_200_000);
    private final Rendition light = new Rendition("540p", 600_000);
    /** TikTok's own order, lightest last, which is what its takeLast(1) saves. */
    private final List<Rendition> gears = Arrays.asList(sharp, middle, light);
    private final Video video = new Video(gears);

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        OfflineVideoQuality.resetForTests();
    }

    @After public void tearDown() {
        Settings.OFFLINE_BEST_QUALITY.resetToDefault();
        SettingsStatus.offlineBestQualityEnabled = false;
        OfflineVideoQuality.resetForTests();
    }

    private static Aweme aweme(String id) {
        return new Aweme() {
            @Override public String getAid() { return id; }
        };
    }

    private static void switchOn() {
        SettingsStatus.offlineBestQualityEnabled = true;
        Settings.OFFLINE_BEST_QUALITY.save(true);
    }

    private static SharedPreferences memory() {
        return RuntimeEnvironment.getApplication()
                .getSharedPreferences(OfflineVideoQuality.PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** Kotlin's takeLast, case by case, the way TikTok's build compiles it. */
    @Test public void takeLastIsKotlinsOwn() {
        List<String> three = Arrays.asList("a", "b", "c");
        IllegalArgumentException below = assertThrows(IllegalArgumentException.class,
                () -> OfflineVideoQuality.takeLast(-1, three));
        assertEquals("Requested element count -1 is less than zero.", below.getMessage());
        assertEquals(Collections.emptyList(), OfflineVideoQuality.takeLast(0, three));
        assertEquals(Collections.emptyList(), OfflineVideoQuality.takeLast(1, Collections.emptyList()));
        assertEquals(Collections.singletonList("c"), OfflineVideoQuality.takeLast(1, three));
        assertEquals(Arrays.asList("b", "c"), OfflineVideoQuality.takeLast(2, three));
        List<?> whole = OfflineVideoQuality.takeLast(3, three);
        assertEquals(three, whole);
        assertNotSame("a count past the size copies the list", three, whole);
        assertEquals(three, OfflineVideoQuality.takeLast(9, three));
        assertEquals(Collections.singletonList("a"), OfflineVideoQuality.takeLast(1, Collections.singletonList("a")));
    }

    /** With nothing to say, both hooks are TikTok's trim, the throw included, switch on or off. */
    @Test public void withNothingToSayBothHooksAreTikToksTrim() {
        Aweme unknown = aweme("never saved");
        for (boolean on : new boolean[]{false, true}) {
            SettingsStatus.offlineBestQualityEnabled = on;
            Settings.OFFLINE_BEST_QUALITY.save(on);
            for (int count = 0; count <= 4; count++) {
                List<?> tiktok = OfflineVideoQuality.takeLast(count, gears);
                assertEquals("page, count " + count, tiktok, OfflineVideoQuality.pageGears(count, gears, unknown, video));
                if (!on || count != 1) {
                    assertEquals("download, count " + count, tiktok,
                            OfflineVideoQuality.downloadGears(count, gears, unknown, video));
                }
            }
            assertThrows(IllegalArgumentException.class,
                    () -> OfflineVideoQuality.downloadGears(-1, gears, aweme("1"), video));
            assertThrows(IllegalArgumentException.class,
                    () -> OfflineVideoQuality.pageGears(-1, gears, aweme("1"), video));
        }
        assertTrue("a trim with nothing to say remembered something", memory().getAll().isEmpty());
    }

    @Test public void withTheSwitchOffTheDownloadKeepsTikToksPickAndRemembersNothing() {
        SettingsStatus.offlineBestQualityEnabled = true;
        assertEquals(Collections.singletonList(light), OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video));
        assertNull(OfflineVideoQuality.remembered("1"));
        assertTrue(memory().getAll().isEmpty());
        assertEquals(Collections.singletonList(light), OfflineVideoQuality.pageGears(1, gears, aweme("1"), video));
    }

    @Test public void withTheSwitchOnTheDownloadSavesTheSharpestAndThePagePlaysIt() {
        switchOn();
        assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video));
        assertEquals("key-1080p", OfflineVideoQuality.remembered("1"));

        assertEquals("the page asked for a gear the download never saved",
                Collections.singletonList(sharp), OfflineVideoQuality.pageGears(1, gears, aweme("1"), video));
        assertEquals("a video saved before the switch went on lost TikTok's file",
                Collections.singletonList(light), OfflineVideoQuality.pageGears(1, gears, aweme("2"), video));

        Settings.OFFLINE_BEST_QUALITY.save(false);
        assertEquals("a video saved with the switch on stops playing once it is off",
                Collections.singletonList(sharp), OfflineVideoQuality.pageGears(1, gears, aweme("1"), video));
    }

    /** The page's list went through Playback quality, which can narrow it to a gear that wasn't saved. */
    @Test public void thePageFindsTheSavedGearAmongEveryGearTheRowKept() {
        switchOn();
        OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video);
        List<?> played = OfflineVideoQuality.pageGears(1, Collections.singletonList(light), aweme("1"), video);
        assertEquals(1, played.size());
        assertSame(sharp, played.get(0));
    }

    /** The download picks among every gear too, so a lower Playback quality doesn't cap the saved file. */
    @Test public void theDownloadPicksAmongEveryGearTheVideoHas() {
        switchOn();
        List<Rendition> narrowed = Collections.singletonList(light);
        assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.downloadGears(1, narrowed, aweme("1"), video));
    }

    @Test public void aSavedGearTheVideoNoLongerListsFallsBackToTikToksPick() {
        switchOn();
        OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video);
        List<Rendition> others = Arrays.asList(middle, light);
        assertEquals(Collections.singletonList(light),
                OfflineVideoQuality.pageGears(1, others, aweme("1"), new Video(others)));
    }

    /** A video TikTok saves again with the switch off is TikTok's file again, and plays as TikTok's. */
    @Test public void aDownloadWithTheSwitchOffForgetsTheVideosSavedGear() {
        switchOn();
        OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video);
        Settings.OFFLINE_BEST_QUALITY.save(false);
        assertEquals(Collections.singletonList(light), OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video));
        assertNull(OfflineVideoQuality.remembered("1"));
        assertEquals(Collections.singletonList(light), OfflineVideoQuality.pageGears(1, gears, aweme("1"), video));
    }

    /** A switch saved on by a build whose patch found the trims does nothing on one where it didn't. */
    @Test public void theSwitchCountsOnlyWhereThePatchHookedTheTrims() {
        Settings.OFFLINE_BEST_QUALITY.save(true);
        SettingsStatus.offlineBestQualityEnabled = false;
        assertEquals(Collections.singletonList(light), OfflineVideoQuality.downloadGears(1, gears, aweme("1"), video));
        assertNull(OfflineVideoQuality.remembered("1"));
    }

    /** A video that isn't adaptive and hands TikTok an empty list has nothing to choose from. */
    @Test public void aVideoWithNoGearsIsLeftAlone() {
        switchOn();
        List<?> none = Collections.emptyList();
        assertEquals(none, OfflineVideoQuality.downloadGears(1, none, aweme("1"), video));
        assertNull(OfflineVideoQuality.remembered("1"));
        assertEquals(none, OfflineVideoQuality.pageGears(1, none, aweme("1"), video));
    }

    /**
     * An adaptive video's trims get an empty list, which 0.86.0 left alone, so its offline file
     * stayed blurry (#563). The sharpest gear is saved now, both model shapes are narrowed to its
     * entry with the audio left in, and the page plays it back from the row it reads again.
     */
    @Test public void anAdaptiveVideoSavesItsSharpestGearAndThePagePlaysIt() throws JSONException {
        switchOn();
        List<?> none = Collections.emptyList();
        DashVideo download = new DashVideo(gears, modelJson(gears), modelMap(gears));
        assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.downloadGears(1, none, aweme("1"), download));
        assertEquals("key-1080p", OfflineVideoQuality.remembered("1"));
        assertEquals(Collections.singletonList("hash-key-1080p"), hashesIn(download.dVideoModel));
        assertEquals(Collections.singletonList("hash-key-1080p"), hashesIn(download.dVideoModelV2));
        assertEquals("audio", new JSONObject(download.dVideoModel).getJSONObject("dynamic_video")
                .getJSONArray("dynamic_audio_list").getJSONObject(0).getString("file_hash"));

        DashVideo page = new DashVideo(gears, modelJson(gears), null);
        assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.pageGears(1, none, aweme("1"), page));
        assertEquals(Collections.singletonList("hash-key-1080p"), hashesIn(page.dVideoModel));
        assertNull(page.dVideoModelV2);
    }

    /** With no model sent, TikTok builds one from the trimmed raw list, which is the sharpest gear alone. */
    @Test public void anAdaptiveVideoWithNoModelYetKeepsTheSharpestGearToBuildItFrom() {
        switchOn();
        List<?> none = Collections.emptyList();
        DashVideo download = new DashVideo(gears, null, null);
        assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.downloadGears(1, none, aweme("1"), download));
        assertNull(download.dVideoModel);
        assertNull(download.dVideoModelV2);
    }

    /** A model with no entry for the sharpest gear can't be narrowed to it, so the save is TikTok's. */
    @Test public void anAdaptiveModelWithoutTheSharpestGearIsLeftToTikTok() {
        switchOn();
        List<?> none = Collections.emptyList();
        String model = modelJson(Arrays.asList(middle, light));
        DashVideo download = new DashVideo(gears, model, modelMap(gears));
        Map<?, ?> map = download.dVideoModelV2;
        assertEquals(none, OfflineVideoQuality.downloadGears(1, none, aweme("1"), download));
        assertNull(OfflineVideoQuality.remembered("1"));
        assertEquals(model, download.dVideoModel);
        assertSame("the map was narrowed though the string couldn't be", map, download.dVideoModelV2);
    }

    @Test public void withTheSwitchOffAnAdaptiveVideoIsTikToksTrim() {
        SettingsStatus.offlineBestQualityEnabled = true;
        List<?> none = Collections.emptyList();
        String model = modelJson(gears);
        DashVideo download = new DashVideo(gears, model, null);
        assertEquals(none, OfflineVideoQuality.downloadGears(1, none, aweme("1"), download));
        assertNull(OfflineVideoQuality.remembered("1"));
        assertEquals(model, download.dVideoModel);
        assertEquals(none, OfflineVideoQuality.pageGears(1, none, aweme("1"), download));
        assertEquals(model, download.dVideoModel);
    }

    /** An entry without a file hash, as some server models send, is matched by its bitrate. */
    @Test public void aModelEntryWithoutAFileHashIsMatchedByItsBitrate() throws JSONException {
        JSONObject entry = new JSONObject().put("bitrate", 2_400_000);
        assertTrue(OfflineVideoQuality.isEntryFor(entry, sharp));
        assertFalse(OfflineVideoQuality.isEntryFor(entry, middle));
        assertFalse("a hash that differs lost to an equal bitrate", OfflineVideoQuality.isEntryFor(
                new JSONObject().put("bitrate", 2_400_000).put("file_hash", "other"), sharp));
    }

    /** A gear whose address has no url key is known by its name and bitrate, the same on both sides. */
    @Test public void aGearWithNoUrlKeyIsKnownByItsNameAndBitrate() {
        switchOn();
        var high = new AdvancedDownloadsTest.Gear("1080p", 2_000_000, "https://example.com/high");
        var low = new AdvancedDownloadsTest.Gear("540p", 500_000, "https://example.com/low");
        List<AdvancedDownloadsTest.Gear> keyless = Arrays.asList(high, low);
        Video plain = new Video(keyless);
        assertEquals("gear:1080p|2000000", OfflineVideoQuality.keyOf(high));
        assertEquals(Collections.singletonList(high), OfflineVideoQuality.downloadGears(1, keyless, aweme("1"), plain));
        assertEquals(Collections.singletonList(high), OfflineVideoQuality.pageGears(1, keyless, aweme("1"), plain));
        assertNull(OfflineVideoQuality.keyOf(null));
    }

    /**
     * Past the cap the oldest entries go, a tenth at a time, and never the one being saved even
     * when it is the oldest: an editor's remove beats its own put.
     */
    @Test public void theMemoryIsCappedAndDropsTheOldest() {
        int over = OfflineVideoQuality.MAX_REMEMBERED + 1;
        SharedPreferences.Editor fill = memory().edit();
        fill.putString("resaved", "1|old");
        for (int i = 1; i < over; i++) fill.putString("v" + i, (1_000 + i) + "|key" + i);
        fill.commit();
        OfflineVideoQuality.resetForTests();

        OfflineVideoQuality.remember("resaved", "new");
        int kept = OfflineVideoQuality.MAX_REMEMBERED - OfflineVideoQuality.MAX_REMEMBERED / 10;
        assertEquals(kept, memory().getAll().size());
        assertEquals("new", OfflineVideoQuality.remembered("resaved"));
        assertNull("the oldest entry outlived the prune", OfflineVideoQuality.remembered("v1"));
        assertNull(OfflineVideoQuality.remembered("v" + (over - kept)));
        assertEquals("key" + (over - 1), OfflineVideoQuality.remembered("v" + (over - 1)));
    }

    /** A gear as 48.1.3's offline row has it: TikTok's name, a bitrate, its codec code and an address. */
    public static final class Gear {
        public final String gearName;
        public final int bitRate;
        public final int isBytevc1;
        public final Address playAddr;

        Gear(String name, int rate, int codec, boolean reachable) {
            gearName = name;
            bitRate = rate;
            isBytevc1 = codec;
            playAddr = new Address(reachable ? "https://example.com/" + name : "", "key-" + name);
        }
    }

    /** One of a row's play addresses, which TikTok sizes on screen and on disk. */
    public static final class SizedAddress extends UrlModel {
        public final int width;
        public final int height;
        private final long size;

        SizedAddress(int width, int height, long size) {
            this.width = width;
            this.height = height;
            this.size = size;
        }

        @Override public List<String> getUrlList() { return Collections.singletonList("https://example.com/play"); }
        @Override public long getSize() { return size; }
    }

    /** A row with its play addresses beside its gears, the way the offline feed sends it. */
    public static final class AddressedVideo {
        public final List<Object> bitRateList;
        public final SizedAddress playAddrValue;
        public final SizedAddress playAddrBytevc1Value;

        AddressedVideo(List<?> gears, SizedAddress h264, SizedAddress hevc) {
            bitRateList = new ArrayList<>(gears);
            playAddrValue = h264;
            playAddrBytevc1Value = hevc;
        }

        public List<Object> getRawBitRate() { return bitRateList; }
    }

    /**
     * Under Log diagnostics each offline save names its video by a short code, never by the id
     * the export blanks out, and lists every gear the trim was offered, every gear the row kept
     * and the row's play addresses, so a blurry save shows whether anything sharper was there
     * to pick (#563: 60 saves on the S22 each read "lowest_540_1 540p instead of lowest_540_1
     * 540p" under "[id omitted]").
     */
    @Test public void aSaveIsReportedByShortCodeWithEveryGearItCouldHavePicked() {
        Gear hevc = new Gear("normal_1080_1", 2_712_670, 1, true);
        Gear h264 = new Gear("normal_720_0", 1_500_000, 0, true);
        Gear stripped = new Gear("normal_2160_2", 9_000_000, 2, false);
        Gear lowest = new Gear("lowest_540_1", 868_895, 1, true);
        AddressedVideo row = new AddressedVideo(Arrays.asList(hevc, h264, stripped, lowest),
                new SizedAddress(720, 1280, 3 * 1024 * 1024), new SizedAddress(1080, 1920, 5 * 1024 * 1024));
        String id = "7441234567890123456";

        String line = OfflineVideoQuality.offerLine(id, "saves normal_1080_1 1080p instead of lowest_540_1 540p",
                Collections.singletonList(lowest), row);

        String code = OfflineVideoQuality.codeOf(id);
        assertTrue(code, code.matches("[a-z]{" + OfflineVideoQuality.CODE_LETTERS + "}"));
        assertEquals("one video got two codes", code, OfflineVideoQuality.codeOf(id));
        assertNotEquals("two videos got one code", code, OfflineVideoQuality.codeOf("7441234567890123457"));
        assertFalse("the line names the video by its id: " + line, line.contains(id));
        assertTrue(line, line.startsWith("Offline video " + code + " saves normal_1080_1 1080p instead of lowest_540_1 540p. "));
        assertTrue(line, line.contains("TikTok offered 1 gear: lowest_540_1 540p at 868895 HEVC. "));
        assertTrue(line, line.contains("The row keeps 4 gears: normal_1080_1 1080p at 2712670 HEVC, "
                + "normal_720_0 720p at 1500000 H.264, normal_2160_2 2160p at 9000000 ByteVC2 with no address, "
                + "lowest_540_1 540p at 868895 HEVC. "));
        assertTrue(line, line.contains("Its H.264 address is 720x1280, 3072 KB. Its HEVC address is 1080x1920, 5120 KB"));
    }

    /** A row whose gears are the ones offered isn't listed twice, a long ladder is counted past ten, and an adaptive model is counted. */
    @Test public void theReportListsTheRowOnlyWhenItKeepsMore() {
        List<Gear> ladder = new ArrayList<>();
        for (int i = 0; i < OfflineVideoQuality.MAX_NAMED_GEARS + 2; i++) ladder.add(new Gear("g" + i, 1_000 + i, 0, true));
        String line = OfflineVideoQuality.offerLine("1", "saves g11", ladder, new Video(ladder));
        assertFalse(line, line.contains("The row keeps"));
        assertTrue(line, line.contains("TikTok offered 12 gears: g0 at 1000 H.264, "));
        assertTrue(line, line.contains(", g9 at 1009 H.264 and 2 more"));
        assertFalse(line, line.contains("g10"));

        String adaptive = OfflineVideoQuality.offerLine("1", "saves 1080p 1080p", Collections.emptyList(),
                new DashVideo(gears, modelJson(gears), null));
        assertTrue(adaptive, adaptive.contains("TikTok offered 0 gears. The row keeps 3 gears: 1080p 1080p at 2400000, "));
        assertTrue(adaptive, adaptive.endsWith("Its adaptive model lists 3 gears"));
    }

    /** With Log diagnostics on, the download itself writes that line, by code and never by id. */
    @Test public void withLogDiagnosticsOnTheSaveWritesItsLine() {
        switchOn();
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            String id = "7441234567890123456";
            assertEquals(Collections.singletonList(sharp), OfflineVideoQuality.downloadGears(1, gears, aweme(id), video));
            StringBuilder logs = new StringBuilder();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.tag != null && item.tag.startsWith("morphe:")) logs.append(item.msg).append('\n');
            }
            assertTrue(logs.toString(), logs.toString().contains("Offline video " + OfflineVideoQuality.codeOf(id)
                    + " saves 1080p 1080p, the best of 3 gears, instead of 540p 540p. TikTok offered 3 gears: "
                    + "1080p 1080p at 2400000, "));
            assertFalse(logs.toString(), logs.toString().contains(id));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    /** The row shows only where the patch hooked the trims, beside the other offline rows, and starts off. */
    @Test public void theRowShowsOnlyWhereTheTrimsWereHooked() {
        boolean offline = SettingsStatus.customOfflineVideosEnabled;
        try (var controller = Robolectric.buildActivity(OfflineWatchedDeleteTest.TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.customOfflineVideosEnabled = true;

            SettingsStatus.offlineBestQualityEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new DownloadsPreferenceCategory(activity, without);
            assertNotNull(find(without, "Offline videos limit"));
            assertNull("the row showed on a build where the trims weren't hooked", find(without, TITLE));

            SettingsStatus.offlineBestQualityEnabled = true;
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new DownloadsPreferenceCategory(activity, with);
            Preference row = find(with, TITLE);
            assertNotNull(row);
            String summary = String.valueOf(row.getSummary());
            assertTrue("the summary doesn't say it takes more storage: " + summary, summary.contains("more storage"));
            assertFalse("the switch needs no restart: " + summary, summary.contains("Restart TikTok"));
            assertFalse("the switch starts on", Settings.OFFLINE_BEST_QUALITY.get());
        } finally {
            SettingsStatus.customOfflineVideosEnabled = offline;
        }
    }

    /** 48.1.3's BitRate as it is made: empty, then filled through its setters. */
    public static final class Settable {
        private String gearName;
        private int bitRate;
        private int bytevc1;
        private int hdrType;
        private UrlModel playAddr;

        public Settable() {
        }

        public String getGearName() { return gearName; }
        public void setGearName(String name) { gearName = name; }
        public int getBitRate() { return bitRate; }
        public void setBitRate(int rate) { bitRate = rate; }
        public int isBytevc1() { return bytevc1; }
        public void setBytevc1(int codec) { bytevc1 = codec; }
        public int getHdrType() { return hdrType; }
        public void setHdrType(int type) { hdrType = type; }
        public UrlModel getPlayAddr() { return playAddr; }
        public void setPlayAddr(UrlModel address) { playAddr = address; }
        public String getUrlKey() { return playAddr == null ? null : playAddr.getUrlKey(); }

        @Override public String toString() { return gearName; }
    }

    /** 48.1.3's UrlModel, filled through its setters. */
    public static final class SettableAddress extends UrlModel {
        private List<String> urls = Collections.emptyList();
        private String key;
        private int width;
        private int height;
        private long size;

        public SettableAddress() {
        }

        public void setUrlList(List<String> list) { urls = list; }
        @Override public List<String> getUrlList() { return urls; }
        public void setUrlKey(String value) { key = value; }
        @Override public String getUrlKey() { return key; }
        public void setWidth(int value) { width = value; }
        public int getWidth() { return width; }
        public void setHeight(int value) { height = value; }
        public int getHeight() { return height; }
        public void setSize(long value) { size = value; }
        @Override public long getSize() { return size; }
    }

    /** The one light gear the offline feed sends for a video, as its row keeps it. */
    private static Settable offlineGear() {
        Settable gear = new Settable();
        gear.setGearName("lowest_540_1");
        gear.setBitRate(868_895);
        gear.setBytevc1(1);
        SettableAddress address = new SettableAddress();
        address.setUrlList(Collections.singletonList("https://example.com/lowest_540_1"));
        address.setUrlKey("key-lowest_540_1");
        gear.setPlayAddr(address);
        return gear;
    }

    /** One gear of a post's reply, the way the one-post GET lists it. */
    private static JSONObject entry(String name, int rate, int codec, int side) throws JSONException {
        JSONObject play = new JSONObject().put("uri", "v0" + name).put("url_key", "key-" + name)
                .put("url_list", new JSONArray().put("https://example.com/" + name).put("https://backup.example.com/" + name))
                .put("width", side).put("height", side * 16 / 9).put("data_size", 1_000_000L)
                .put("file_hash", "hash-" + name).put("player_access_key", "");
        return new JSONObject().put("gear_name", name).put("bit_rate", rate).put("quality_type", 10)
                .put("is_bytevc1", codec).put("HDR_type", "").put("HDR_bit", "").put("format", "mp4")
                .put("play_addr", play);
    }

    /** The one-post reply for {@code id}, listing {@code entries}. */
    private static String reply(String id, JSONObject... entries) throws JSONException {
        JSONArray gears = new JSONArray();
        for (JSONObject entry : entries) gears.put(entry);
        return new JSONObject().put("status_code", 0).put("aweme_detail", new JSONObject().put("aweme_id", id)
                .put("video", new JSONObject().put("bit_rate", gears))).toString();
    }

    /** What the tests' TikTok client was asked, one path and query per lookup. */
    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());

    private void answer(String json) {
        OfflineVideoQuality.lookupPaceMillis = 0;
        OfflineVideoQuality.sourceForTests = (path, query) -> {
            asked.add(path + "?" + query);
            return json;
        };
    }

    /** TikTok's offline download runs off the main thread, the only place a post is asked for. */
    private static List<?> download(List<?> gears, Aweme aweme, Object video) throws InterruptedException {
        AtomicReference<Object> result = new AtomicReference<>();
        Thread thread = new Thread(() -> {
            try {
                result.set(OfflineVideoQuality.downloadGears(1, gears, aweme, video));
            } catch (Throwable error) {
                result.set(error);
            }
        }, "offline download");
        thread.start();
        thread.join(10_000);
        Object value = result.get();
        if (value instanceof Throwable) throw new AssertionError((Throwable) value);
        assertNotNull("the download never finished", value);
        return (List<?>) value;
    }

    private static String nameOf(List<?> gears) {
        assertEquals(1, gears.size());
        return gears.get(0).toString();
    }

    /**
     * #563: the offline feed sent each of 60 videos with one light gear, while the same video in
     * the feed lists up to six. A row with one gear gets its post's own list, the sharpest gear
     * is saved and the page, whose row still lists the light one alone, plays it back.
     */
    @Test public void aRowWithOneGearSavesTheSharpestGearItsPostListsAndThePagePlaysIt() throws Exception {
        switchOn();
        answer(reply("1", entry("normal_720_0", 1_200_000, 0, 720), entry("normal_1080_0", 2_400_000, 0, 1080),
                entry("lowest_540_1", 868_895, 1, 540)));
        List<Settable> row = Collections.singletonList(offlineGear());
        Video one = new Video(row);

        List<?> saved = download(row, aweme("1"), one);
        assertEquals("normal_1080_0", nameOf(saved));
        Settable sharp = (Settable) saved.get(0);
        assertEquals(2_400_000, sharp.getBitRate());
        assertEquals("H.264", 0, sharp.isBytevc1());
        SettableAddress address = (SettableAddress) sharp.getPlayAddr();
        assertEquals(Arrays.asList("https://example.com/normal_1080_0", "https://backup.example.com/normal_1080_0"),
                address.getUrlList());
        assertEquals(1080, address.getWidth());
        assertEquals(1920, address.getHeight());
        assertEquals(1_000_000L, address.getSize());
        assertEquals(Collections.singletonList(OfflineVideoQuality.DETAIL_PATH + "?{aweme_id=1}"), asked);
        assertEquals("key-normal_1080_0", OfflineVideoQuality.remembered("1"));

        assertEquals("the download's other trim", "normal_1080_0", nameOf(download(row, aweme("1"), one)));
        assertEquals("the other trim asked again", 1, asked.size());

        OfflineVideoQuality.resetForTests();
        List<?> played = OfflineVideoQuality.pageGears(1, row, aweme("1"), one);
        assertEquals("the page played the light gear the download never saved", "normal_1080_0", nameOf(played));
        assertEquals("key-normal_1080_0", ((Settable) played.get(0)).getUrlKey());
        assertEquals(address.getUrlList(), ((Settable) played.get(0)).getPlayAddr().getUrlList());
    }

    /** Prefer H.264 video picks among the H.264 gears, which an offline row's gears say by their codec code. */
    @Test public void preferH264KeepsTheSharpestH264GearOfThePost() throws Exception {
        boolean h264 = SettingsStatus.h264PlaybackEnabled;
        try {
            switchOn();
            List<Settable> row = Collections.singletonList(offlineGear());
            answer(reply("1", entry("normal_1080_1", 2_712_670, 1, 1080), entry("normal_720_0", 1_500_000, 0, 720)));
            assertEquals("normal_1080_1", nameOf(download(row, aweme("1"), new Video(row))));

            SettingsStatus.h264PlaybackEnabled = true;
            Settings.PREFER_H264.save(true);
            answer(reply("2", entry("normal_1080_1", 2_712_670, 1, 1080), entry("normal_720_0", 1_500_000, 0, 720)));
            assertEquals("normal_720_0", nameOf(download(row, aweme("2"), new Video(row))));
        } finally {
            SettingsStatus.h264PlaybackEnabled = h264;
            Settings.PREFER_H264.resetToDefault();
        }
    }

    /** A row's one gear by name, bitrate and codec code, its address keyed like a post entry's. */
    private static Settable rowGear(String name, int rate, int codec) {
        Settable gear = new Settable();
        gear.setGearName(name);
        gear.setBitRate(rate);
        gear.setBytevc1(codec);
        SettableAddress address = new SettableAddress();
        address.setUrlList(Collections.singletonList("https://example.com/" + name));
        address.setUrlKey("key-" + name);
        gear.setPlayAddr(address);
        return gear;
    }

    /** What the extension logged under morphe tags since the last clear, one message a line. */
    private static String morpheLogs() {
        StringBuilder logs = new StringBuilder();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.tag != null && item.tag.startsWith("morphe:")) logs.append(item.msg).append('\n');
        }
        return logs.toString();
    }

    /**
     * #563 on the S22: with Prefer H.264 on, 55 of 60 saves took HEVC or ByteVC2 gears, and the
     * line named neither the saved gear's codec nor whether the post listed any H.264 gear. 48.1.3's
     * BitRate says its codec only as is_bytevc1 (0 H.264, 1 HEVC, 2 ByteVC2), the same code its
     * gear name ends in. The post here is shaped like the S22's: the row's one light HEVC gear,
     * then HEVC at 1080p and 720p, the row's own gear again, two H.264 gears at 540p and a
     * ByteVC2 one at 720p.
     */
    @Test public void preferH264PicksAmongTheH264GearsOfARealShapedPostAndTheLineSaysSo() throws Exception {
        boolean h264 = SettingsStatus.h264PlaybackEnabled;
        switchOn();
        BaseSettings.DEBUG.save(true);
        try {
            List<Settable> row = Collections.singletonList(rowGear("adapt_540_1", 304_943, 1));
            JSONObject[] post = {
                    entry("adapt_lowest_1080_1", 907_537, 1, 1080), entry("adapt_lower_720_1", 610_000, 1, 720),
                    entry("adapt_540_1", 304_943, 1, 540), entry("lower_540_0", 700_000, 0, 540),
                    entry("lowest_540_0", 364_063, 0, 540), entry("adapt_lower_720_2", 500_000, 2, 720)};
            String off = "7441234567890123451";
            answer(reply(off, post));
            ShadowLog.clear();
            assertEquals("Prefer H.264 off", "adapt_lowest_1080_1", nameOf(download(row, aweme(off), new Video(row))));
            assertTrue(morpheLogs(), morpheLogs().contains("Offline video " + OfflineVideoQuality.codeOf(off)
                    + " saves adapt_lowest_1080_1 1080p HEVC, the best of 6 gears (5 from its post, 2 of them H.264),"
                    + " instead of adapt_540_1 540p. TikTok offered 1 gear: adapt_540_1 540p at 304943 HEVC"));

            SettingsStatus.h264PlaybackEnabled = true;
            Settings.PREFER_H264.save(true);
            String on = "7441234567890123452";
            answer(reply(on, post));
            ShadowLog.clear();
            List<?> saved = download(row, aweme(on), new Video(row));
            assertEquals("the sharper of the post's two H.264 gears", "lower_540_0", nameOf(saved));
            assertEquals(0, ((Settable) saved.get(0)).isBytevc1());
            assertTrue(morpheLogs(), morpheLogs().contains(" saves lower_540_0 540p H.264, the best of 6 gears"
                    + " (5 from its post, 2 of them H.264), instead of adapt_540_1 540p."));
            ShadowLog.clear();
            assertEquals("the download's other trim", "lower_540_0", nameOf(download(row, aweme(on), new Video(row))));
            assertTrue("the other trim's line counts what the post listed: " + morpheLogs(), morpheLogs().contains(
                    " saves lower_540_0 540p H.264, the best of 6 gears (5 from its post, 2 of them H.264)"));

            // A post with no H.264 gear, like the S22's other 55: the sharpest of the rest, and the line says why.
            String none = "7441234567890123453";
            answer(reply(none, entry("adapt_lowest_1080_1", 907_537, 1, 1080), entry("adapt_lower_720_2", 500_000, 2, 720),
                    entry("adapt_540_1", 304_943, 1, 540)));
            ShadowLog.clear();
            assertEquals("adapt_lowest_1080_1", nameOf(download(row, aweme(none), new Video(row))));
            assertTrue(morpheLogs(), morpheLogs().contains(" saves adapt_lowest_1080_1 1080p HEVC, the best of 3 gears"
                    + " (2 from its post, none of them H.264), instead of adapt_540_1 540p."));

            // An entry without its codec code goes by its name's last digit, never by the 0 a missing code reads as.
            String bare = "7441234567890123454";
            JSONObject uncoded = entry("adapt_lowest_1080_1", 907_537, 1, 1080);
            uncoded.remove("is_bytevc1");
            answer(reply(bare, uncoded, entry("lowest_540_0", 364_063, 0, 540)));
            ShadowLog.clear();
            assertEquals("lowest_540_0", nameOf(download(row, aweme(bare), new Video(row))));
            assertTrue(morpheLogs(), morpheLogs().contains(" saves lowest_540_0 540p H.264, the best of 3 gears"
                    + " (2 from its post, 1 of them H.264, 1 with no codec code), instead of adapt_540_1 540p."));
            assertFalse(morpheLogs(), morpheLogs().contains("7441234567890123454"));
        } finally {
            SettingsStatus.h264PlaybackEnabled = h264;
            Settings.PREFER_H264.resetToDefault();
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    /** A post entry's codec code is its is_bytevc1, else its gear name's last digit, else 0 as TikTok reads it. */
    @Test public void aPostEntrysCodecComesFromItsCodeThenItsName() throws Exception {
        assertEquals(2, OfflineVideoQuality.codecCode(entry("normal_1080_0", 1, 2, 1080)));
        JSONObject named = entry("adapt_lower_720_2", 1, 0, 720);
        named.remove("is_bytevc1");
        assertEquals(2, OfflineVideoQuality.codecCode(named));
        assertEquals(1, OfflineVideoQuality.codecCode(named.put("gear_name", "lowest_540_1")));
        assertEquals(0, OfflineVideoQuality.codecCode(named.put("gear_name", "normal_540_0")));
        assertEquals(0, OfflineVideoQuality.codecCode(named.put("gear_name", "normal_540_7")));
        assertEquals(0, OfflineVideoQuality.codecCode(named.put("gear_name", "540")));
        assertEquals(0, OfflineVideoQuality.codecCode(named.put("gear_name", "_1")));
        named.remove("gear_name");
        assertEquals(0, OfflineVideoQuality.codecCode(named));
    }

    /**
     * The download's other trim takes the gear picked moments ago again without asking, but not
     * once Prefer H.264 video changed since: a save made again right after the switch flipped
     * asks the post and picks by the new setting.
     */
    @Test public void aGearPickedBeforePreferH264ChangedIsntTakenAgain() throws Exception {
        boolean h264 = SettingsStatus.h264PlaybackEnabled;
        switchOn();
        try {
            List<Settable> row = Collections.singletonList(rowGear("adapt_540_1", 304_943, 1));
            answer(reply("1", entry("adapt_lowest_1080_1", 907_537, 1, 1080), entry("lower_540_0", 700_000, 0, 540)));
            assertEquals("adapt_lowest_1080_1", nameOf(download(row, aweme("1"), new Video(row))));
            assertEquals("adapt_lowest_1080_1", nameOf(download(row, aweme("1"), new Video(row))));
            assertEquals("the other trim asked again", 1, asked.size());

            SettingsStatus.h264PlaybackEnabled = true;
            Settings.PREFER_H264.save(true);
            assertEquals("lower_540_0", nameOf(download(row, aweme("1"), new Video(row))));
            assertEquals("the post wasn't asked again after the switch changed", 2, asked.size());
            assertEquals("key-lower_540_0", OfflineVideoQuality.remembered("1"));
            assertEquals("lower_540_0", nameOf(download(row, aweme("1"), new Video(row))));
            assertEquals(2, asked.size());

            Settings.PREFER_H264.save(false);
            assertEquals("adapt_lowest_1080_1", nameOf(download(row, aweme("1"), new Video(row))));
            assertEquals(3, asked.size());
        } finally {
            SettingsStatus.h264PlaybackEnabled = h264;
            Settings.PREFER_H264.resetToDefault();
        }
    }

    /** A post that gives nothing new keeps TikTok's gear, and isn't asked for again. */
    @Test public void aPostThatGivesNothingKeepsTikToksGearAndIsntAskedAgain() throws Exception {
        switchOn();
        List<Settable> row = Collections.singletonList(offlineGear());
        Video one = new Video(row);
        OfflineVideoQuality.lookupPaceMillis = 0;
        OfflineVideoQuality.sourceForTests = (path, query) -> {
            asked.add(path);
            throw new java.io.IOException("no network");
        };
        assertSame(row.get(0), download(row, aweme("1"), one).get(0));
        assertSame(row.get(0), download(row, aweme("1"), one).get(0));
        assertEquals("a post that didn't load was asked for again", 1, asked.size());
        assertEquals("key-lowest_540_1", OfflineVideoQuality.remembered("1"));

        answer(reply("2", entry("lowest_540_1", 868_895, 1, 540)));
        assertSame("a post listing only the row's gear", row.get(0), download(row, aweme("2"), one).get(0));
        answer(reply("4", entry("normal_1080_0", 2_400_000, 0, 1080)));
        assertSame("another post's reply", row.get(0), download(row, aweme("3"), one).get(0));
        answer("{\"status_code\":2053}");
        assertSame("a reply without the post", row.get(0), download(row, aweme("5"), one).get(0));
        assertEquals(4, asked.size());
        assertFalse(OfflineVideoQuality.entryFile("2").exists());
    }

    /** Only with the switch on, only off the main thread and only for a row with one gear. */
    @Test public void aPostIsAskedForOnlyOffTheMainThreadForARowWithOneGear() throws Exception {
        answer(reply("1", entry("normal_1080_0", 2_400_000, 0, 1080)));
        List<Settable> row = Collections.singletonList(offlineGear());
        Video one = new Video(row);

        SettingsStatus.offlineBestQualityEnabled = true;
        assertEquals("the switch off", "lowest_540_1", nameOf(download(row, aweme("1"), one)));
        switchOn();
        assertEquals("the main thread", "lowest_540_1", nameOf(OfflineVideoQuality.downloadGears(1, row, aweme("1"), one)));
        assertEquals("a row with three gears", "1080p", nameOf(download(gears, aweme("1"), video)));
        assertTrue(asked.isEmpty());

        assertEquals("normal_1080_0", nameOf(download(row, aweme("1"), one)));
        assertEquals(1, asked.size());
    }

    /** A batch of saves asks for one post at a time, at least the pace apart. */
    @Test public void lookupsArePaced() throws Exception {
        switchOn();
        List<Long> started = Collections.synchronizedList(new ArrayList<>());
        OfflineVideoQuality.lookupPaceMillis = 150;
        OfflineVideoQuality.sourceForTests = (path, query) -> {
            started.add(System.nanoTime());
            return reply(query.get("aweme_id"), entry("normal_1080_0", 2_400_000, 0, 1080));
        };
        List<Settable> row = Collections.singletonList(offlineGear());
        download(row, aweme("1"), new Video(row));
        download(row, aweme("2"), new Video(row));
        assertEquals(2, started.size());
        long gap = (started.get(1) - started.get(0)) / 1_000_000L;
        // The pace counts from the start of the first ask's wait, a moment before its reply was asked for.
        assertTrue("two lookups " + gap + " ms apart", gap >= 140);
    }

    /** A save the switch then leaves to TikTok lets go of the post's gear, file and all. */
    @Test public void aDownloadWithTheSwitchOffLetsGoOfThePostsGear() throws Exception {
        switchOn();
        answer(reply("1", entry("normal_1080_0", 2_400_000, 0, 1080)));
        List<Settable> row = Collections.singletonList(offlineGear());
        Video one = new Video(row);
        assertEquals("normal_1080_0", nameOf(download(row, aweme("1"), one)));
        File kept = OfflineVideoQuality.entryFile("1");
        assertTrue(kept.isFile());

        Settings.OFFLINE_BEST_QUALITY.save(false);
        assertEquals("lowest_540_1", nameOf(download(row, aweme("1"), one)));
        assertFalse(kept.exists());
        assertNull(OfflineVideoQuality.remembered("1"));
        assertEquals("lowest_540_1", nameOf(OfflineVideoQuality.pageGears(1, row, aweme("1"), one)));
    }

    /** Under Log diagnostics a save from the post names the gear it saved and how many it chose from. */
    @Test public void withLogDiagnosticsASaveFromThePostSaysHowManyGearsItChoseFrom() throws Exception {
        switchOn();
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            String id = "7441234567890123456";
            answer(reply(id, entry("normal_720_0", 1_200_000, 0, 720), entry("normal_1080_0", 2_400_000, 0, 1080),
                    entry("lowest_540_1", 868_895, 1, 540)));
            List<Settable> row = Collections.singletonList(offlineGear());
            download(row, aweme(id), new Video(row));
            StringBuilder logs = new StringBuilder();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.tag != null && item.tag.startsWith("morphe:")) logs.append(item.msg).append('\n');
            }
            assertTrue(logs.toString(), logs.toString().contains("Offline video " + OfflineVideoQuality.codeOf(id)
                    + " saves normal_1080_0 1080p H.264, the best of 3 gears (2 from its post, 2 of them H.264),"
                    + " instead of lowest_540_1 540p."
                    + " TikTok offered 1 gear: lowest_540_1 540p at 868895 HEVC"));
            assertFalse(logs.toString(), logs.toString().contains(id));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    private static Preference find(PreferenceGroup group, String title) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference preference = group.getPreference(i);
            if (preference.getTitle() != null && title.contentEquals(preference.getTitle())) return preference;
            if (preference instanceof PreferenceGroup) {
                Preference nested = find((PreferenceGroup) preference, title);
                if (nested != null) return nested;
            }
        }
        return null;
    }
}
