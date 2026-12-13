package app.morphe.extension.tiktok.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.media.MediaFormat;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.PlaybackPreferenceCategory;
import com.ss.android.ugc.aweme.base.model.UrlModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Play SDR instead of HDR: which gears reach the player, and where the switch lives. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SdrPlaybackTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    public static final class Address extends UrlModel {
        private final String url;
        Address(String url) { this.url = url; }
        @Override public List<String> getUrlList() { return List.of(url); }
    }

    /** SimBitRate's shape: hdrType 0 is SDR, 1 and 2 are HDR. */
    public static final class Gear {
        public final String gearName;
        public final int bitRate;
        public final UrlModel playAddr;
        private final int hdrType;
        Gear(String name, int rate, int hdrType) {
            gearName = name;
            bitRate = rate;
            playAddr = new Address("https://example.com/" + name + "-" + hdrType);
            this.hdrType = hdrType;
        }
        public int getHdrType() { return hdrType; }
        @Override public String toString() { return gearName + "/" + hdrType; }
    }

    @After public void tearDown() {
        Settings.PLAY_SDR.save(false);
        Settings.PLAYBACK_QUALITY.save("auto");
        SettingsStatus.sdrPlaybackEnabled = false;
        SdrPlayback.resetForTests();
        HookStatus.clear();
    }

    @Test public void offLeavesTheListAndTikTokAnswerAlone() {
        Settings.PLAY_SDR.save(false);
        List<Gear> gears = List.of(new Gear("1080p", 900, 1), new Gear("1080p", 600, 0));
        assertSame(gears, SdrPlayback.filterPlayerUrlModelGears(gears));
        assertSame(gears, SdrPlayback.filterPlayerVideoGears(gears));
        assertFalse(SdrPlayback.forceHdrOff(false));
        assertTrue(SdrPlayback.forceHdrOff(true));
    }

    @Test public void onKeepsOnlyTheSdrGears() {
        Settings.PLAY_SDR.save(true);
        Gear hdr10 = new Gear("1080p", 900, 1);
        Gear hlg = new Gear("720p", 700, 2);
        Gear sdr1080 = new Gear("1080p", 600, 0);
        Gear sdr540 = new Gear("540p", 300, 0);
        List<Gear> gears = List.of(hdr10, sdr1080, hlg, sdr540);
        assertEquals(List.of(sdr1080, sdr540), SdrPlayback.filterPlayerUrlModelGears(gears));
        assertEquals(List.of(sdr1080, sdr540), SdrPlayback.filterPlayerVideoGears(gears));
        assertEquals("the hooked list is never changed in place", 4, gears.size());
        assertTrue(SdrPlayback.forceHdrOff(false));
    }

    @Test public void aVideoOnlyOfferedInHdrStillPlays() {
        Settings.PLAY_SDR.save(true);
        List<Gear> onlyHdr = List.of(new Gear("1080p", 900, 1), new Gear("720p", 700, 2));
        assertSame(onlyHdr, SdrPlayback.filterPlayerUrlModelGears(onlyHdr));
        List<Gear> one = List.of(new Gear("1080p", 900, 1));
        assertSame(one, SdrPlayback.filterPlayerUrlModelGears(one));
        assertNull(SdrPlayback.filterPlayerUrlModelGears(null));
        List<Gear> allSdr = List.of(new Gear("1080p", 600, 0), new Gear("540p", 300, 0));
        assertSame(allSdr, SdrPlayback.filterPlayerUrlModelGears(allSdr));
    }

    @Test public void anyTypeButZeroIsHdrTheWayTikToksOwnFilterReadsIt() {
        Settings.PLAY_SDR.save(true);
        Gear newerHdr = new Gear("1080p", 900, 3);
        Gear sdr = new Gear("720p", 500, 0);
        assertEquals(List.of(sdr), SdrPlayback.filterPlayerUrlModelGears(List.of(newerHdr, sdr)));
    }

    private static Map<String, Object> entry(String gear, int hdrType) {
        Map<String, Object> entry = new HashMap<>();
        entry.put("gear_name", gear);
        entry.put("hdr_type", hdrType);
        entry.put("main_url", "https://example.com/" + gear + "-" + hdrType);
        return entry;
    }

    private static Map<String, Object> model(List<Map<String, Object>> entries) {
        Map<String, Object> dynamic = new HashMap<>();
        dynamic.put("dynamic_type", "segment_base");
        dynamic.put("dynamic_video_list", entries);
        dynamic.put("dynamic_audio_list", List.of(Map.of("bitrate", 64000)));
        Map<String, Object> model = new HashMap<>();
        model.put("enable_video_dash_reconstruct", 1);
        model.put("dynamic_video", dynamic);
        return model;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> videoList(Map<?, ?> model) {
        return (List<Object>) ((Map<?, ?>) model.get("dynamic_video")).get("dynamic_video_list");
    }

    /** #575: an adaptive video's gears ride in the model the engine switches inside, not the gear list. */
    @Test public void anAdaptiveModelMapLosesItsHdrEntries() {
        Map<String, Object> hdr = entry("1080p", 1);
        Map<String, Object> sdr1080 = entry("1080p", 0);
        Map<String, Object> dolby = entry("720p", 4);
        Map<String, Object> sdr540 = entry("540p", 0);
        Map<String, Object> model = model(List.of(hdr, sdr1080, dolby, sdr540));

        Settings.PLAY_SDR.save(false);
        assertSame(model, SdrPlayback.filterModelMap(model));

        Settings.PLAY_SDR.save(true);
        Map<?, ?> filtered = SdrPlayback.filterModelMap(model);
        assertEquals(List.of(sdr1080, sdr540), videoList(filtered));
        assertEquals("the rest of the model rides along", 1, filtered.get("enable_video_dash_reconstruct"));
        assertEquals(((Map<?, ?>) model.get("dynamic_video")).get("dynamic_audio_list"),
                ((Map<?, ?>) filtered.get("dynamic_video")).get("dynamic_audio_list"));
        assertEquals("TikTok's own model is never changed in place", 4, videoList(model).size());

        Map<String, Object> onlyHdr = model(List.of(hdr, dolby));
        assertSame(onlyHdr, SdrPlayback.filterModelMap(onlyHdr));
        Map<String, Object> allSdr = model(List.of(sdr1080, sdr540));
        assertSame(allSdr, SdrPlayback.filterModelMap(allSdr));
        assertNull(SdrPlayback.filterModelMap(null));
        Map<String, Object> other = new HashMap<>(Map.of("video_list", List.of()));
        assertSame(other, SdrPlayback.filterModelMap(other));
    }

    @Test public void anAdaptiveModelStringLosesItsHdrEntries() throws Exception {
        String model = "{\"enable_video_dash_reconstruct\":1,\"dynamic_video\":{\"dynamic_type\":\"segment_base\","
                + "\"dynamic_video_list\":[{\"gear_name\":\"1080p\",\"hdr_type\":\"1\"},"
                + "{\"gear_name\":\"1080p\",\"hdr_type\":0},{\"gear_name\":\"540p\"}]}}";

        Settings.PLAY_SDR.save(false);
        assertSame(model, SdrPlayback.filterModelJson(model));

        Settings.PLAY_SDR.save(true);
        JSONArray kept = new JSONObject(SdrPlayback.filterModelJson(model))
                .getJSONObject("dynamic_video").getJSONArray("dynamic_video_list");
        assertEquals(2, kept.length());
        assertEquals(0, kept.getJSONObject(0).getInt("hdr_type"));
        assertFalse("an entry without a type counts as SDR", kept.getJSONObject(1).has("hdr_type"));
        assertEquals("the same model asked twice gets the same answer",
                SdrPlayback.filterModelJson(model), SdrPlayback.filterModelJson(model));

        String unreadable = "{\"dynamic_video\": hdr_type";
        assertSame(unreadable, SdrPlayback.filterModelJson(unreadable));
        assertEquals("", SdrPlayback.filterModelJson(""));
        assertNull(SdrPlayback.filterModelJson(null));
    }

    @Test public void playbackQualityPicksAnSdrEntryOutOfAnAdaptiveModel() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Map<String, Object> hdr = entry("1080p", 2);
        hdr.put("bitrate", 900);
        Map<String, Object> sdr1080 = entry("1080p", 0);
        sdr1080.put("bitrate", 600);
        Map<String, Object> sdr540 = entry("540p", 0);
        sdr540.put("bitrate", 300);
        Map<String, Object> model = model(List.of(hdr, sdr1080, sdr540));
        Settings.PLAYBACK_QUALITY.save("highest");
        Settings.PLAY_SDR.save(false);
        assertEquals(List.of(hdr), videoList(PlaybackQuality.filterMap(model)));
        Settings.PLAY_SDR.save(true);
        assertEquals(List.of(sdr1080), videoList(PlaybackQuality.filterMap(model)));
        assertEquals(List.of(sdr1080), videoList(SdrPlayback.filterModelMap(PlaybackQuality.filterMap(model))));
    }

    @Test public void aGearWithoutAReadableTypeCountsAsSdr() {
        Settings.PLAY_SDR.save(true);
        List<Object> gears = List.of(new Object(), "gear");
        assertSame(gears, SdrPlayback.filterPlayerUrlModelGears(gears));
    }

    @Test public void playbackQualityChoosesAmongSdrGearsOnly() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Gear hdr = new Gear("1080p", 900, 1);
        Gear sdr1080 = new Gear("1080p", 600, 0);
        Gear sdr540 = new Gear("540p", 300, 0);
        List<Gear> gears = List.of(hdr, sdr1080, sdr540);
        Settings.PLAYBACK_QUALITY.save("highest");
        Settings.PLAY_SDR.save(false);
        assertEquals(List.of(hdr), PlaybackQuality.filterPlayerUrlModelGears(gears));
        Settings.PLAY_SDR.save(true);
        assertEquals(List.of(sdr1080), PlaybackQuality.filterPlayerUrlModelGears(gears));
        // Run in the other order, the SDR hook leaves the single SDR gear quality picked alone.
        assertEquals(List.of(sdr1080),
                SdrPlayback.filterPlayerUrlModelGears(PlaybackQuality.filterPlayerUrlModelGears(gears)));
        assertEquals(List.of(sdr1080),
                PlaybackQuality.filterPlayerUrlModelGears(SdrPlayback.filterPlayerUrlModelGears(gears)));
    }

    @Test public void theSwitchIsOnThePlaybackPageOnlyWhenPatched() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            SettingsStatus.sdrPlaybackEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new PlaybackPreferenceCategory(activity, without);
            assertNull(without.findPreference(Settings.PLAY_SDR.key));

            SettingsStatus.sdrPlaybackEnabled = true;
            assertTrue(PlaybackPreferenceCategory.isAvailable());
            PreferenceScreen with = activity.getPreferenceManager().createPreferenceScreen(activity);
            new PlaybackPreferenceCategory(activity, with);
            assertNotNull(with.findPreference(Settings.PLAY_SDR.key));
        }
    }

    /** TTPlayerSurface's shape: its layer in the one SurfaceControl field, named by ProGuard. */
    public static final class LayerPlayer {
        public android.view.SurfaceControl LIZ;
        public Object LIZLLL = new Object();
    }

    /** What the headroom setter was asked: the layer and the ratio, in order. */
    private final List<Object> asked = new ArrayList<>();

    private void recordHeadroom() {
        SdrPlayback.headroomForTests = (layer, ratio) -> {
            asked.add(layer);
            asked.add(ratio);
        };
    }

    private static MediaFormat format(String mime) {
        MediaFormat format = new MediaFormat();
        format.setString(MediaFormat.KEY_MIME, mime);
        return format;
    }

    @Test public void aVideoDecoderIsAskedForSdrOutputWithTheSwitchOnFromAndroid12() {
        HookStatus.clear();
        SdrPlayback.sdkForTests = 31;
        Settings.PLAY_SDR.save(true);

        MediaFormat hevc = format("video/hevc");
        SdrPlayback.decodeAsSdr(hevc);
        assertEquals(SdrPlayback.SDR_VIDEO, hevc.getInteger(SdrPlayback.TRANSFER_REQUEST));
        MediaFormat dolby = format("video/dolby-vision");
        SdrPlayback.decodeAsSdr(dolby);
        assertEquals(SdrPlayback.SDR_VIDEO, dolby.getInteger(SdrPlayback.TRANSFER_REQUEST));
        assertTrue(HookStatus.missing(SdrPlayback.FAMILY).isEmpty());
        assertTrue(HookStatus.report().toString().contains(SdrPlayback.FAMILY));

        MediaFormat audio = format("audio/mp4a-latm");
        SdrPlayback.decodeAsSdr(audio);
        assertFalse("an audio decoder is left alone", audio.containsKey(SdrPlayback.TRANSFER_REQUEST));
        SdrPlayback.decodeAsSdr(new MediaFormat());
        SdrPlayback.decodeAsSdr(null);

        SdrPlayback.sdkForTests = 30;
        MediaFormat older = format("video/hevc");
        SdrPlayback.decodeAsSdr(older);
        assertFalse("Android 11 has no such request", older.containsKey(SdrPlayback.TRANSFER_REQUEST));

        SdrPlayback.sdkForTests = 35;
        Settings.PLAY_SDR.save(false);
        MediaFormat off = format("video/hevc");
        SdrPlayback.decodeAsSdr(off);
        assertFalse("the switch off leaves TikTok's format alone", off.containsKey(SdrPlayback.TRANSFER_REQUEST));
    }

    @Test public void thePlayersLayerIsHeldAtSdrBrightnessOnceAndLetGoWhenTheSwitchGoesOff() {
        HookStatus.clear();
        recordHeadroom();
        SdrPlayback.sdkForTests = 35;
        SettingsStatus.sdrPlaybackEnabled = true;
        Settings.PLAY_SDR.save(true);
        Object layer = new Object();
        Object other = new Object();

        SdrPlayback.holdLayer(layer);
        SdrPlayback.holdLayer(layer);
        assertEquals("one set per layer, at SDR white", List.of(layer, 1f), asked);
        assertTrue(HookStatus.report().toString().contains(SdrPlayback.FAMILY));

        Settings.PLAY_SDR.save(false);
        SdrPlayback.holdLayer(layer);
        SdrPlayback.holdLayer(layer);
        SdrPlayback.holdLayer(other);
        assertEquals("the switch off gives back only the layer it held, once", List.of(layer, 1f, layer, 0f), asked);

        Settings.PLAY_SDR.save(true);
        SdrPlayback.holdLayer(null);
        SdrPlayback.sdkForTests = 34;
        SdrPlayback.holdLayer(other);
        SdrPlayback.sdkForTests = 35;
        SettingsStatus.sdrPlaybackEnabled = false;
        SdrPlayback.holdLayer(other);
        assertEquals("before Android 15, or without the patch, nothing is set", 4, asked.size());
    }

    @Test public void aLayerThatWontTakeTheHeadroomIsTriedOnceAndNamed() {
        HookStatus.clear();
        SdrPlayback.sdkForTests = 35;
        SettingsStatus.sdrPlaybackEnabled = true;
        Settings.PLAY_SDR.save(true);
        int[] tries = {0};
        SdrPlayback.headroomForTests = (layer, ratio) -> {
            tries[0]++;
            throw new IllegalStateException("released");
        };
        Object layer = new Object();

        SdrPlayback.holdLayer(layer);
        SdrPlayback.holdLayer(layer);

        assertEquals(1, tries[0]);
        assertEquals(1, HookStatus.missing(SdrPlayback.FAMILY).size());
    }

    @Test public void theLayerIsReadFromThePlayersSurfaceControlFieldOnly() {
        LayerPlayer player = new LayerPlayer();
        assertNull("no layer built yet", SdrPlayback.layerOf(player));
        assertNull(SdrPlayback.layerOf(new Object()));
        assertNull(SdrPlayback.layerOf("TTPlayerVideoLayer-0"));
        assertNull(SdrPlayback.layerOf(null));
    }
}
