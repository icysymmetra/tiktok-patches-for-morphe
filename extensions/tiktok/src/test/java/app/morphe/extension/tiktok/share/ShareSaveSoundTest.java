/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.share;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.widget.ImageView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.download.AudioDownloads;
import app.morphe.extension.tiktok.download.ExternalDownloaderTest;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.DownloadsPreferenceCategory;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.share.improve.pkg.AwemeSharePackage;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Save sound in a video's share sheet, saving just the sound (#562). */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28, qualifiers = "en")
public class ShareSaveSoundTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class UrlModel {
        public final List<String> urlList;
        UrlModel(String... urls) { urlList = Arrays.asList(urls); }
        public List<String> getUrlList() { return urlList; }
    }

    public static final class Video {
        public UrlModel playAddr;
        public UrlModel getPlayAddr() { return playAddr; }
    }

    /** Shaped like TikTok's sound entry: a play address with its mirrors. */
    public static final class Music {
        public final UrlModel playUrl;
        Music(String url) { playUrl = new UrlModel(url); }
        public UrlModel getPlayUrl() { return playUrl; }
        public String getTitle() { return "A song"; }
    }

    public static class Post extends Aweme {
        public final Video video = new Video();
        public Music music;
        private final String id;

        Post(String id, boolean withVideo) {
            this.id = id;
            if (withVideo) video.playAddr = new UrlModel("https://v16.example/" + id + ".mp4");
        }
        public Video getVideo() { return video; }
        public Music getMusic() { return music; }
        @Override public String getAid() { return id; }
    }

    /**
     * A photo post: its sound is its sound entry, never the slideshow's video. The stub's getter
     * throws, so the field is what gets read, the way it is for TikTok's own model.
     */
    public static final class PhotoPost extends Post {
        public final Object photoModeImageInfo = new Object();
        PhotoPost(String id) { super(id, true); }
    }

    public static final class Action {
        private final String originalKey;
        Action(String key) { originalKey = key; }
        public String key() {
            String owned = OwnedShareActions.key(this);
            return owned == null ? originalKey : owned;
        }
    }

    private final List<Object> saved = new ArrayList<>();
    private Activity activity;
    private int constructed;

    @Before public void setUp() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        Utils.setActivity(activity);
        SettingsStatus.advancedDownloadsEnabled = true;
        Settings.SAVE_SOUND_BUTTON.save(true);
        ShareSaveSound.nativeForTests = (from, post) -> {
            assertSame(activity, from);
            assertTrue(post instanceof Post);
            constructed++;
            return new Action("report");
        };
        ShareSaveSound.saverForTests = (Context context, Object post) -> saved.add(post);
    }

    @After public void tearDown() {
        ShareSaveSound.nativeForTests = null;
        ShareSaveSound.saverForTests = null;
        ((List<?>) ReflectionHelpers.getStaticField(ShareSaveSound.class, "BUILT")).clear();
        Settings.SAVE_SOUND_BUTTON.resetToDefault();
        Settings.DOWNLOAD_AUDIO_TRACK.resetToDefault();
        Settings.HIDE_SHARE_ACTIONS.save(false);
        Settings.SHARE_HIDDEN_ITEMS.save("");
        SettingsStatus.advancedDownloadsEnabled = false;
        SettingsStatus.shareSheetEnabled = false;
        PausedProcess.set(false);
        activity.finish();
    }

    private static List<Object> row() {
        return new ArrayList<>(Arrays.asList(new Action("report"), new Action("save"), new Action("duet")));
    }

    private static AwemeSharePackage sheet(String id) { return new AwemeSharePackage(new Post(id, true)); }

    @Test public void goesRightAfterDownloadOnceAndKeepsTheNativeRowAsItWas() {
        assertFalse(Settings.SAVE_SOUND_BUTTON.defaultValue);
        assertFalse("it doesn't need Save the sound as well", Settings.DOWNLOAD_AUDIO_TRACK.get());
        AwemeSharePackage sheet = sheet("1");
        List<Object> nativeRow = row();
        List<?> finished = ShareSaveSound.actions(sheet, nativeRow);
        assertEquals(3, nativeRow.size());
        assertEquals(4, finished.size());
        assertSame(nativeRow.get(1), finished.get(1));
        assertEquals(ShareSaveSound.KEY, ((Action) finished.get(2)).key());
        assertSame(nativeRow.get(2), finished.get(3));
        assertSame(finished, ShareSaveSound.actions(sheet, finished));
        assertEquals(1, constructed);
        assertEquals("Save sound", OwnedShareActions.label(finished.get(2)));
        assertTrue(ShareActionCatalog.entries(ShareSurface.VIDEO).stream().anyMatch(entry ->
                entry.key.equals("hushfeed save sound") && entry.label.equals("Save sound")));
    }

    @Test public void withSaveCoverInTheRowItGoesRightAfterSaveCover() {
        List<Object> nativeRow = new ArrayList<>(Arrays.asList(new Action("report"), new Action("save"),
                new Action(ShareSaveCover.KEY), new Action("duet")));
        List<?> finished = ShareSaveSound.actions(sheet("2"), nativeRow);
        assertEquals(5, finished.size());
        assertEquals(ShareSaveCover.KEY, ((Action) finished.get(2)).key());
        assertEquals(ShareSaveSound.KEY, ((Action) finished.get(3)).key());
        assertEquals("duet", ((Action) finished.get(4)).key());
    }

    @Test public void withoutDownloadInTheRowItLeadsTheRow() {
        List<Object> nativeRow = new ArrayList<>(Arrays.asList(new Action("report"), new Action("duet")));
        List<?> finished = ShareSaveSound.actions(sheet("3"), nativeRow);
        assertEquals(ShareSaveSound.KEY, ((Action) finished.get(0)).key());
        assertEquals(3, finished.size());
    }

    @Test public void offPausedHiddenSoundlessAndOtherSheetsGetNoButton() {
        List<Object> nativeRow = row();
        Settings.SAVE_SOUND_BUTTON.save(false);
        assertSame(nativeRow, ShareSaveSound.actions(sheet("4"), nativeRow));
        Settings.SAVE_SOUND_BUTTON.save(true);
        SettingsStatus.advancedDownloadsEnabled = false;
        assertSame("needs Advanced downloads", nativeRow, ShareSaveSound.actions(sheet("4"), nativeRow));
        SettingsStatus.advancedDownloadsEnabled = true;
        PausedProcess.set(true);
        assertSame(nativeRow, ShareSaveSound.actions(sheet("4"), nativeRow));
        PausedProcess.set(false);

        assertSame("a video with nothing to fetch and no sound entry", nativeRow,
                ShareSaveSound.actions(new AwemeSharePackage(new Post("5", false)), nativeRow));
        assertSame("a photo post with no sound entry", nativeRow,
                ShareSaveSound.actions(new AwemeSharePackage(new PhotoPost("5")), nativeRow));
        AwemeSharePackage profile = sheet("6");
        profile.itemType = "user";
        assertSame(nativeRow, ShareSaveSound.actions(profile, nativeRow));
        assertSame(nativeRow, ShareSaveSound.actions(new AwemeSharePackage(new Object()), nativeRow));
        assertSame(nativeRow, ShareSaveSound.actions(null, nativeRow));
        assertNull(ShareSaveSound.actions(sheet("6"), null));

        SettingsStatus.shareSheetEnabled = true;
        Settings.SHARE_HIDDEN_ITEMS.save("Save sound");
        assertSame("hidden with Share sheet tools", nativeRow, ShareSaveSound.actions(sheet("7"), nativeRow));
        Settings.SHARE_HIDDEN_ITEMS.save("");
        Settings.HIDE_SHARE_ACTIONS.save(true);
        assertSame(nativeRow, ShareSaveSound.actions(sheet("7"), nativeRow));
        assertEquals(0, constructed);
    }

    @Test public void aSoundEntryAloneIsEnoughForTheButton() {
        Post soundOnly = new Post("8", false);
        soundOnly.music = new Music("https://one.example/sound.m4a");
        PhotoPost photos = new PhotoPost("9");
        photos.music = new Music("https://one.example/song.m4a");
        assertTrue(AudioDownloads.hasSound(soundOnly));
        assertTrue(AudioDownloads.hasSound(photos));
        assertEquals(4, ShareSaveSound.actions(new AwemeSharePackage(soundOnly), row()).size());
        assertEquals(4, ShareSaveSound.actions(new AwemeSharePackage(photos), row()).size());
        assertFalse(AudioDownloads.hasSound(null));
    }

    /** TikTok builds a photo post's sheet as "aweme_photo", not "aweme" (#562, 48.0.4). */
    @Test public void aPhotoPostSheetGetsTheButtonAndAStoryHighlightDoesNot() {
        PhotoPost photos = new PhotoPost("10");
        photos.music = new Music("https://one.example/song.m4a");
        AwemeSharePackage photoSheet = new AwemeSharePackage(photos);
        photoSheet.itemType = "aweme_photo";
        List<?> finished = ShareSaveSound.actions(photoSheet, row());
        assertEquals(4, finished.size());
        assertTrue(ShareSaveSound.owns(finished.get(2)));

        List<Object> nativeRow = row();
        AwemeSharePackage highlight = sheet("11");
        highlight.itemType = "story_highlight";
        assertSame(nativeRow, ShareSaveSound.actions(highlight, nativeRow));
    }

    @Test public void turningItOffTakesABuiltButtonBackOut() {
        AwemeSharePackage sheet = sheet("10");
        List<?> finished = ShareSaveSound.actions(sheet, row());
        Object button = finished.get(2);
        Settings.SAVE_SOUND_BUTTON.save(false);
        List<?> after = ShareSaveSound.actions(sheet, finished);
        assertEquals(3, after.size());
        assertFalse(after.contains(button));
        assertTrue("retired, not forgotten, until the sheet lets go", OwnedShareActions.owns(button));
        assertTrue(OwnedShareActions.click(button, activity, sheet));
        assertTrue(saved.isEmpty());
    }

    @Test public void aTapSavesThatSheetsSoundAndOnlyOwnedCarriersAreTaken() {
        AwemeSharePackage sheet = sheet("11");
        Object button = ShareSaveSound.actions(sheet, row()).get(2);
        assertTrue(OwnedShareActions.click(button, activity, sheet));
        assertEquals(List.of(sheet.aweme), saved);

        assertFalse("TikTok's own Report keeps its click", OwnedShareActions.click(new Action("report"), activity, sheet));
        assertTrue("another sheet's tap is taken but saves nothing", OwnedShareActions.click(button, activity, sheet("12")));
        assertEquals(1, saved.size());
    }

    @Test public void theIconIsDrawnOnlyOnTheButton() {
        Object button = ShareSaveSound.actions(sheet("13"), row()).get(2);
        ImageView image = new ImageView(activity);
        ColorDrawable nativeIcon = new ColorDrawable();
        image.setImageDrawable(nativeIcon);
        OwnedShareActions.bindIcon(new Action("report"), image);
        assertSame(nativeIcon, image.getDrawable());
        OwnedShareActions.bindIcon(button, image);
        assertTrue(image.getDrawable() instanceof SoundGlyphDrawable);
        assertEquals("report", OwnedShareActions.framedKey(button, "save_sound"));
    }

    /** The switch sits right after Save cover's on the Downloads page. */
    @Test public void theSwitchSitsRightAfterSaveCoversOnTheDownloadsPage() {
        try (var controller = Robolectric.buildActivity(ExternalDownloaderTest.TestActivity.class).setup()) {
            var page = controller.get();
            Utils.setContext(page);
            PreferenceScreen screen = page.getPreferenceManager().createPreferenceScreen(page);
            new DownloadsPreferenceCategory(page, screen);
            var cover = screen.findPreference(Settings.SAVE_COVER_BUTTON.key);
            var sound = screen.findPreference(Settings.SAVE_SOUND_BUTTON.key);
            assertNotNull(cover);
            assertNotNull(sound);
            PreferenceGroup group = cover.getParent();
            int at = -1;
            for (int i = 0; i < group.getPreferenceCount(); i++) if (group.getPreference(i) == cover) at = i;
            assertSame(sound, group.getPreference(at + 1));
            assertEquals("Save sound button in the share sheet", String.valueOf(sound.getTitle()));
        }
    }
}
