package app.morphe.extension.tiktok.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.os.Looper;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticRedactor;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.tiktok.follow.FollowDiagnostics;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

@RunWith(RobolectricTestRunner.class)
public class OriginalAudioTest {
    /** Stands in for a post's TtsInfos list; the hook only passes it on or drops it. */
    private final List<Object> dubs = new ArrayList<>();

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        SettingsStatus.originalAudioEnabled = true;
        dubs.add(new Object());
    }

    @After public void tearDown() {
        setPaused(false);
        SettingsStatus.originalAudioEnabled = false;
        Settings.ORIGINAL_AUDIO.save(Settings.ORIGINAL_AUDIO.defaultValue);
    }

    @Test public void offByDefaultTikTokKeepsItsDubs() {
        assertFalse(Settings.ORIGINAL_AUDIO.defaultValue);
        assertFalse(OriginalAudio.on());
        assertSame(dubs, OriginalAudio.dubTracks(dubs));
    }

    /** On, a dubbed post reads like one TikTok never dubbed: no track list at all. */
    @Test public void onAPostHasNoDubTracks() {
        Settings.ORIGINAL_AUDIO.save(true);
        assertTrue(OriginalAudio.on());
        assertNull(OriginalAudio.dubTracks(dubs));
        assertNull(OriginalAudio.dubTracks(null));
    }

    @Test public void pausedTikTokKeepsItsDubs() {
        Settings.ORIGINAL_AUDIO.save(true);
        setPaused(true);
        assertSame(dubs, OriginalAudio.dubTracks(dubs));
    }

    /** A switch saved on by an earlier build does nothing after a repatch without the patch. */
    @Test public void aSavedSwitchDoesNothingWithoutItsPatch() {
        Settings.ORIGINAL_AUDIO.save(true);
        SettingsStatus.originalAudioEnabled = false;
        assertSame(dubs, OriginalAudio.dubTracks(dubs));
    }

    /** Read as each video is prepared, so turning it off brings the dub back on the next one. */
    @Test public void turningItOffTakesEffectAtTheNextVideo() {
        Settings.ORIGINAL_AUDIO.save(true);
        assertNull(OriginalAudio.dubTracks(dubs));
        Settings.ORIGINAL_AUDIO.save(false);
        assertSame(dubs, OriginalAudio.dubTracks(dubs));
    }

    /** The dubbed copy of a video follows the same switch as the dub tracks (#463). */
    @Test public void theDubbedCopyOfAVideoGoesAwayOnlyWhileTheSwitchIsOn() {
        Object copy = new Object();
        assertSame(copy, OriginalAudio.translatedVideo(copy));

        Settings.ORIGINAL_AUDIO.save(true);
        assertNull(OriginalAudio.translatedVideo(copy));
        assertNull(OriginalAudio.translatedVideo(null));

        setPaused(true);
        assertSame(copy, OriginalAudio.translatedVideo(copy));
        setPaused(false);

        SettingsStatus.originalAudioEnabled = false;
        assertSame(copy, OriginalAudio.translatedVideo(copy));
    }

    /**
     * A dub TikTok makes on its servers is a stream of the video itself, and the player switches
     * to the one in the app's language. On, it switches to the video's own language (#463).
     */
    @Test public void aDubbedStreamSwitchGoesToTheOriginalOnlyWhileTheSwitchIsOn() {
        assertEquals("id", OriginalAudio.audioLanguage("id", "ko"));

        Settings.ORIGINAL_AUDIO.save(true);
        assertEquals("ko", OriginalAudio.audioLanguage("id", "ko"));
        assertEquals("ko", OriginalAudio.audioLanguage("ko", "ko"));
        // No known original: nothing to switch to, so the player finds nothing and stays put.
        assertNull(OriginalAudio.audioLanguage("id", null));
        // TikTok asking for no language at all stays a request for none.
        assertNull(OriginalAudio.audioLanguage(null, "ko"));

        setPaused(true);
        assertEquals("id", OriginalAudio.audioLanguage("id", "ko"));
        setPaused(false);

        SettingsStatus.originalAudioEnabled = false;
        assertEquals("id", OriginalAudio.audioLanguage("id", "ko"));
    }

    /**
     * The reporter's episode on an Indonesian account: TikTok sent one sound and listed no dub,
     * while its captions call Chinese the original, written zh-Hans on the phone. The report leaves
     * out every video id, so the line names the video by its length and a pseudonym instead, and
     * the redactor has nothing in it to take out (#463).
     */
    @Test public void theLineNamesTheVideoOnScreenByItsLengthAndAPseudonymNeverItsId() {
        Post post = post("7673789440308858126");
        post._video.videoLength = 161_000;
        post._video.captionModel = captions("zh-Hans", 0L);

        String line = screenLine(post, 3, false);
        assertEquals("Play original audio: the video on screen, video " + pseudonym("7673789440308858126")
                + " (2m 41s long), plays the only sound TikTok sent, "
                + "with no dub track, dubbed copy or dub in its stream listed; "
                + "its captions name zh-Hans as the original language (3 seconds after it came on screen)", line);
        assertFalse(line.contains("7673789440308858126"));
        assertEquals(line, DiagnosticRedactor.redact(line));
    }

    /** The same episode's captions as another build lists them, by the caption's language id. */
    @Test public void anOriginalLanguageNamedByItsCaptionsIdReadsTheSame() {
        Post post = post("7673789440308858127");
        post._video.videoLength = 9_400;
        post._video.captionModel = captions(null, 1L, caption(23L, "ind-ID"), caption(1L, "cmn-Hans-CN"));

        assertEquals("Play original audio: the video on screen, video " + pseudonym("7673789440308858127")
                + " (9s long), plays the only sound TikTok sent, "
                + "with no dub track, dubbed copy or dub in its stream listed; "
                + "its captions name cmn-Hans-CN as the original language (15 seconds after it came on screen)",
                screenLine(post, 15, true));
    }

    /** Read from the fields themselves, so what the switch leaves out is still named (#463). */
    @Test public void dubTracksAndADubbedCopyAreNamedAsLeftOut() {
        Settings.ORIGINAL_AUDIO.save(true);
        Post post = post("1");
        post.audio.TtsInfos = new ArrayList<>();
        post.audio.TtsInfos.add(track("id"));
        post.audio.TtsInfos.add(track("en"));
        post.translatedVideo = new Copy();
        post.translatedVideo.lang = "id";
        post._video.captionModel = captions("ko", 0L);

        assertEquals("Play original audio: the video on screen, video " + pseudonym("1")
                + ", plays its own sound, left out dub tracks in id, en and a dubbed copy in id; "
                + "its captions name ko as the original language (3 seconds after it came on screen)",
                screenLine(post, 3, false));
    }

    /** With no original language yet the line says it's early, and the last look says none. */
    @Test public void aStreamThatCarriesDubsSaysTheSwitchToOneGoesBack() {
        Post post = post("2");
        post._video.dVideoModel = "{\"dynamic_dubbed_audios\":[{\"language\":\"id\"}]}";

        String start = "Play original audio: the video on screen, video " + pseudonym("2")
                + ", plays its own sound, and its stream carries dubs, so a switch to one goes back to the original; ";
        assertEquals(start + "its captions name no original language yet "
                + "(3 seconds after it came on screen, looked at again at 15 seconds)", screenLine(post, 3, false));
        assertEquals(start + "its captions name no original language (15 seconds after it came on screen)",
                screenLine(post, 15, true));
    }

    /**
     * On the phone one open of the episode logged three lines with two answers: TikTok prepares a
     * post before it shows and again as it plays, and only the second carried its captions. The
     * line waits for the video on screen, says when it's early, and settles once (#463).
     */
    @Test public void aVideoWhoseCaptionsArriveLaterGetsAnEarlyLineThenOneSettledLine() {
        logging(true);
        try {
            Post loaded = post("7673789440308858126");
            loaded._video.videoLength = 161_000;
            notePost(loaded);
            onCurrentVideo(loaded);
            idleFor(2_900);
            String video = "video " + pseudonym("7673789440308858126") + " (2m 41s long)";
            assertEquals("nothing before 3 seconds", 0, linesFor(video));

            idleFor(100);
            assertEquals(1, linesFor(video));
            assertTrue(lastLine().endsWith("its captions name no original language yet "
                    + "(3 seconds after it came on screen, looked at again at 15 seconds)"));

            // TikTok turns the post into its player model again as it plays, captions and all.
            Post playing = post("7673789440308858126");
            playing._video.captionModel = captions("zh-Hans", 0L);
            notePost(playing);
            onCurrentVideo(loaded);
            idleFor(12_000);
            assertEquals(2, linesFor(video));
            assertTrue(lastLine().endsWith(
                    "its captions name zh-Hans as the original language (15 seconds after it came on screen)"));

            idleFor(60_000);
            assertEquals("one settled line per play", 2, linesFor(video));
        } finally {
            logging(false);
        }
    }

    /** A video that came with its captions settles at the first look, with one line. */
    @Test public void aVideoWithItsCaptionsGetsOneLine() {
        logging(true);
        try {
            Post post = post("7000000000000000001");
            post._video.captionModel = captions("ko", 0L);
            onCurrentVideo(post);
            idleFor(60_000);
            assertEquals(1, linesFor("video " + pseudonym("7000000000000000001")));
            assertTrue(lastLine().endsWith("ko as the original language (3 seconds after it came on screen)"));
        } finally {
            logging(false);
        }
    }

    /** Posts loaded ahead of the one on screen are never named on their own (#463). */
    @Test public void videosLoadedAheadAreNeverLogged() {
        logging(true);
        try {
            notePost(post("7000000000000000002"));
            notePost(post("7000000000000000003"));
            idleFor(60_000);
            assertEquals(0, linesFor("Play original audio"));
        } finally {
            logging(false);
        }
    }

    /** A video swiped past before the first look gets no line, and the next one gets its own. */
    @Test public void aVideoLeftBeforeThreeSecondsGetsNoLine() {
        logging(true);
        try {
            onCurrentVideo(post("7000000000000000004"));
            idleFor(1_000);
            Post next = post("7000000000000000005");
            next._video.captionModel = captions("ko", 0L);
            onCurrentVideo(next);
            idleFor(60_000);
            assertEquals(0, linesFor("video " + pseudonym("7000000000000000004")));
            assertEquals(1, linesFor("video " + pseudonym("7000000000000000005")));
        } finally {
            logging(false);
        }
    }

    @Test public void theLineIsLoggedOnlyWithTheSwitchAndDiagnosticsOn() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            onCurrentVideo(post("4242"));
            idleFor(60_000);
            assertEquals("switch off", 0, linesFor("Play original audio"));

            Settings.ORIGINAL_AUDIO.save(true);
            BaseSettings.DEBUG.save(false);
            onCurrentVideo(post("4243"));
            idleFor(60_000);
            assertEquals("diagnostics off", 0, linesFor("Play original audio"));

            BaseSettings.DEBUG.save(true);
            Post post = post("4244");
            post._video.captionModel = captions("ko", 0L);
            onCurrentVideo(post);
            idleFor(60_000);
            assertEquals(1, linesFor("video " + pseudonym("4244")));
        } finally {
            onCurrentVideo(null);
            BaseSettings.DEBUG.resetToDefault();
            ShadowLog.clear();
        }
    }

    /**
     * The reporter's episode came as a separate encode with an Indonesian dub as its only sound
     * when the app was in Bahasa Indonesia, byte for byte the same with the switch on or off, so
     * nothing on the phone could switch it back. The switch now sets TikTok's own auto dubbing
     * preference off the way TikTok's toggle does, once, and back on when the switch goes off
     * (#463).
     */
    @Test public void theSwitchTurnsTikToksOwnAutoDubbingOffOnceAndBackOnWhenItGoesOff() throws Exception {
        FakeDubbing dubbing = new FakeDubbing("DEFAULT_ON");
        withDubbing(dubbing, () -> {
            BaseSettings.DEBUG.save(true);
            ShadowLog.clear();
            onCurrentVideo(post("7100000000000000001"));
            assertEquals("switch off: left alone", 0, dubbing.sets.size());

            Settings.ORIGINAL_AUDIO.save(true);
            onCurrentVideo(post("7100000000000000002"));
            assertEquals("[false]", dubbing.sets.toString());
            assertEquals("MANUALLY_OFF", dubbing.state);
            assertEquals(1, linesFor("Play original audio: TikTok's own auto dubbing preference was DEFAULT_ON"
                    + " and is now MANUALLY_OFF, set off"));

            onCurrentVideo(post("7100000000000000003"));
            onCurrentVideo(post("7100000000000000004"));
            assertEquals("set once, not at every video", "[false]", dubbing.sets.toString());

            Settings.ORIGINAL_AUDIO.save(false);
            onCurrentVideo(post("7100000000000000005"));
            assertEquals("[false, true]", dubbing.sets.toString());
            assertEquals("MANUALLY_ON", dubbing.state);
            onCurrentVideo(post("7100000000000000006"));
            assertEquals("put back once", "[false, true]", dubbing.sets.toString());
        });
    }

    /** A viewer who turned TikTok's auto dubbing off keeps it off after the switch goes off (#463). */
    @Test public void autoDubbingTheViewerTurnedOffStaysOffAfterTheSwitch() throws Exception {
        FakeDubbing dubbing = new FakeDubbing("MANUALLY_OFF");
        withDubbing(dubbing, () -> {
            Settings.ORIGINAL_AUDIO.save(true);
            onCurrentVideo(post("7100000000000000011"));
            Settings.ORIGINAL_AUDIO.save(false);
            onCurrentVideo(post("7100000000000000012"));
            assertEquals(0, dubbing.sets.size());
            assertEquals("MANUALLY_OFF", dubbing.state);
        });
    }

    /** Paused, or with the patch left out of a repatch, TikTok's preference is never touched (#463). */
    @Test public void pausedOrUnpatchedTheAutoDubbingPreferenceIsLeftAlone() throws Exception {
        FakeDubbing dubbing = new FakeDubbing("DEFAULT_ON");
        withDubbing(dubbing, () -> {
            Settings.ORIGINAL_AUDIO.save(true);
            setPaused(true);
            onCurrentVideo(post("7100000000000000021"));
            setPaused(false);
            SettingsStatus.originalAudioEnabled = false;
            onCurrentVideo(post("7100000000000000022"));
            assertEquals(0, dubbing.sets.size());
        });
    }

    /**
     * On the phone a drama opened from a link 8 seconds after a feed video came on screen, and
     * that video's 15-second line still called it the video on screen. A page that comes to the
     * front after the video did makes the later line say so (#463).
     */
    @Test public void aVideoLeftForAnotherPageIsNoLongerCalledTheVideoOnScreen() {
        ActivityController<Activity> feed = Robolectric.buildActivity(Activity.class).setup();
        Utils.setActivity(feed.get());
        logging(true);
        try {
            Post post = post("7100000000000000031");
            String video = "video " + pseudonym("7100000000000000031");
            onCurrentVideo(post);
            idleFor(3_000);
            assertTrue(lastLine().startsWith("Play original audio: the video on screen, " + video));

            // The link's own page comes up and then hands the drama to the main page.
            ActivityController<Activity> link = Robolectric.buildActivity(Activity.class).setup();
            feed.pause();
            link.pause();
            feed.resume();
            idleFor(12_000);
            assertEquals(2, linesFor(video));
            assertTrue(lastLine(), lastLine().startsWith(
                    "Play original audio: the video shown before another page opened, " + video));
            assertFalse(lastLine().contains("the video on screen"));
        } finally {
            logging(false);
            Utils.setActivity(null);
        }
    }

    /** Leaving TikTok and coming back to the same video keeps it the video on screen (#463). */
    @Test public void aVideoComeBackToIsStillTheVideoOnScreen() {
        ActivityController<Activity> feed = Robolectric.buildActivity(Activity.class).setup();
        Utils.setActivity(feed.get());
        logging(true);
        try {
            String video = "video " + pseudonym("7100000000000000041");
            onCurrentVideo(post("7100000000000000041"));
            idleFor(3_000);
            feed.pause();
            feed.resume();
            idleFor(12_000);
            assertEquals(2, linesFor(video));
            assertTrue(lastLine(), lastLine().startsWith("Play original audio: the video on screen, " + video));
        } finally {
            logging(false);
            Utils.setActivity(null);
        }
    }

    /** Stands in for TikTok's preference, answering by the state names TikTok's own enum uses. */
    private static final class FakeDubbing implements InvocationHandler {
        String state;
        final List<Boolean> sets = new ArrayList<>();

        FakeDubbing(String state) {
            this.state = state;
        }

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "state":
                    return state;
                case "set":
                    boolean on = (Boolean) args[0];
                    sets.add(on);
                    state = on ? "MANUALLY_ON" : "MANUALLY_OFF";
                    return true;
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    return "FakeDubbing";
            }
        }
    }

    // Found by name so these tests compile against a build without them.
    private static void withDubbing(FakeDubbing fake, Runnable body) throws Exception {
        Class<?> type = Class.forName(OriginalAudio.class.getName() + "$TikTokDubbing");
        Object stock = ReflectionHelpers.getStaticField(OriginalAudio.class, "tiktokDubbing");
        Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, fake);
        ReflectionHelpers.setStaticField(OriginalAudio.class, "tiktokDubbing", proxy);
        try {
            body.run();
        } finally {
            onCurrentVideo(null);
            ReflectionHelpers.setStaticField(OriginalAudio.class, "tiktokDubbing", stock);
            Setting<?> turnedOff = ReflectionHelpers.getStaticField(Settings.class, "ORIGINAL_AUDIO_TURNED_DUBBING_OFF");
            turnedOff.resetToDefault();
            BaseSettings.DEBUG.resetToDefault();
            ShadowLog.clear();
        }
    }

    private static void logging(boolean on) {
        if (on) {
            BaseSettings.DEBUG.save(true);
            Settings.ORIGINAL_AUDIO.save(true);
        } else {
            onCurrentVideo(null);
            BaseSettings.DEBUG.resetToDefault();
        }
        ShadowLog.clear();
    }

    private static int linesFor(String text) {
        int lines = 0;
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.msg != null && item.msg.contains(text)) lines++;
        }
        return lines;
    }

    private static String lastLine() {
        String last = null;
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.msg != null && item.msg.contains("Play original audio")) last = item.msg;
        }
        return last;
    }

    private static String pseudonym(String aid) {
        return FollowDiagnostics.pseudonym(aid).substring(0, 12);
    }

    private static void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    // Called by name so these tests compile against a build without them.
    private static String screenLine(Object post, long seconds, boolean last) {
        return ReflectionHelpers.callStaticMethod(OriginalAudio.class, "screenLine",
                ClassParameter.from(Object.class, post), ClassParameter.from(long.class, seconds),
                ClassParameter.from(boolean.class, last));
    }

    private static void onCurrentVideo(Object post) {
        ReflectionHelpers.callStaticMethod(OriginalAudio.class, "onCurrentVideo",
                ClassParameter.from(Object.class, post));
    }

    private static void notePost(Object post) {
        ReflectionHelpers.callStaticMethod(OriginalAudio.class, "notePost",
                ClassParameter.from(Object.class, post));
    }

    /** A post shaped like TikTok's feed model, with only its own sound and no captions. */
    private static Post post(String aid) {
        Post post = new Post();
        post.aid = aid;
        post.audio = new Audio();
        post._video = new Video();
        return post;
    }

    private static Track track(String language) {
        Track track = new Track();
        track.languageCode = language;
        return track;
    }

    private static CaptionModel captions(String originalCode, long originalId, Caption... list) {
        CaptionModel captions = new CaptionModel();
        captions.originalCaptionLanguage = new CaptionLanguage();
        captions.originalCaptionLanguage.languageCode = originalCode;
        captions.originalCaptionLanguage.languageId = originalId;
        captions.captionList = new ArrayList<>(java.util.Arrays.asList(list));
        return captions;
    }

    private static Caption caption(long id, String code) {
        Caption caption = new Caption();
        caption.languageId = id;
        caption.languageCode = code;
        return caption;
    }

    // The field names are TikTok's own (Aweme, Audio, TtsInfos, TranslatedVideo, Video, CaptionModel).
    public static final class Post {
        public String aid;
        public Audio audio;
        public Copy translatedVideo;
        public Video _video;
    }

    public static final class Audio {
        public List<Object> TtsInfos;
    }

    public static final class Track {
        public String languageCode;
    }

    public static final class Copy {
        public String lang;
        public String languageCode;
    }

    public static final class Video {
        public int videoLength;
        public String dVideoModel;
        public CaptionModel captionModel;
    }

    public static final class CaptionModel {
        public CaptionLanguage originalCaptionLanguage;
        public List<Caption> captionList;
    }

    public static final class CaptionLanguage {
        public String languageCode;
        public long languageId;
    }

    public static final class Caption {
        public long languageId;
        public String languageCode;
    }

    private static void setPaused(boolean value) {
        ReflectionHelpers.callStaticMethod(Setting.class, "setPausedForProcess",
                ClassParameter.from(boolean.class, value));
    }
}
