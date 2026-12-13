/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Environment;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

/** Save sound from the share sheet saves just the sound, through the same path as Save the sound as well (#562). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class SaveSoundTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    public static final class UrlModel {
        public final List<String> urlList;
        UrlModel(String... urls) { urlList = Arrays.asList(urls); }
        public List<String> getUrlList() { return urlList; }
    }

    public static final class Video {
        public UrlModel playAddr;
        public UrlModel getPlayAddr() { return playAddr; }
    }

    public static class Post {
        public final Video video = new Video();
        public final String aid;
        Post(String id, boolean withVideo) {
            aid = id;
            if (withVideo) video.playAddr = new UrlModel("https://v16.example/" + id + ".mp4");
        }
        public Video getVideo() { return video; }
    }

    public static final class PhotoPost extends Post {
        public final Object photoModeImageInfo = new Object();
        PhotoPost(String id) { super(id, true); }
    }

    @Before public void prepare() {
        Utils.setActivity(null);
        ShadowToast.reset();
        SettingsStatus.advancedDownloadsEnabled = true;
    }

    @After public void finish() {
        SettingsStatus.advancedDownloadsEnabled = false;
        Settings.DOWNLOAD_AUDIO_TRACK.resetToDefault();
        Settings.DOWNLOAD_SOUND_FORMAT.resetToDefault();
        Settings.DOWNLOAD_VIDEO_PATH.resetToDefault();
    }

    @Test public void withoutStorageNothingIsFetchedAndTheReaderIsTold() {
        AudioDownloads.saveAlone(RuntimeEnvironment.getApplication(), new Post("1", true));
        assertEquals("Allow storage for TikTok to save sounds", ShadowToast.getTextOfLatestToast());
    }

    @Test public void aPostWithNothingToFetchSaysSo() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        AudioDownloads.saveAlone(RuntimeEnvironment.getApplication(), new Post("2", false));
        assertEquals("This video has no sound to save", ShadowToast.getTextOfLatestToast());
        ShadowToast.reset();
        AudioDownloads.saveAlone(RuntimeEnvironment.getApplication(), new PhotoPost("3"));
        assertEquals("a photo post's slideshow isn't its sound", "This video has no sound to save",
                ShadowToast.getTextOfLatestToast());
    }

    @Test public void aVideosOwnSoundComesFromItsVideoAndAPhotoPostHasNone() {
        assertEquals(List.of("https://v16.example/4.mp4"), AudioDownloads.ownSources(new Post("4", true)));
        assertEquals(List.of(), AudioDownloads.ownSources(new Post("5", false)));
        assertEquals(List.of(), AudioDownloads.ownSources(new PhotoPost("6")));
        assertEquals(List.of(), AudioDownloads.ownSources(null));
        assertTrue(AudioDownloads.hasSound(new Post("7", true)));
        assertFalse(AudioDownloads.hasSound(new PhotoPost("8")));
    }

    @Test public void theButtonNeedsItsSwitchAndAdvancedDownloads() {
        assertFalse(AudioDownloads.buttonEnabled());
        Settings.SAVE_SOUND_BUTTON.save(true);
        try {
            assertTrue(AudioDownloads.buttonEnabled());
            SettingsStatus.advancedDownloadsEnabled = false;
            assertFalse(AudioDownloads.buttonEnabled());
        } finally {
            Settings.SAVE_SOUND_BUTTON.resetToDefault();
        }
    }

    /** Asked for, the sound is saved with Save the sound as well off, which still keeps it from every Download. */
    @Test public void anAskedSaveLandsWithSaveTheSoundAsWellOff() throws Exception {
        Settings.DOWNLOAD_AUDIO_TRACK.save(false);
        // An MP3 already, so it goes out as it came with no codec to run.
        Settings.DOWNLOAD_SOUND_FORMAT.save(SoundFormat.MP3);
        String folder = "DCIM/save-sound-" + System.nanoTime();
        byte[] mp3 = new byte[64];
        mp3[0] = 'I';
        mp3[1] = 'D';
        mp3[2] = '3';
        mp3[3] = 4;
        File source = files.newFile("sound.tmp");
        Files.write(source.toPath(), mp3);
        File destination = new File(Environment.getExternalStorageDirectory(), folder);
        try {
            assertFalse("a Download's sound still waits for its switch",
                    AudioDownloads.write(RuntimeEnvironment.getApplication(), "clip.m4a", source, folder, false));
            assertFalse(new File(destination, "clip.mp3").exists());
            assertTrue(AudioDownloads.publish(RuntimeEnvironment.getApplication(), "clip.m4a", source, folder,
                    false, true));
            assertArrayEquals(mp3, Files.readAllBytes(new File(destination, "clip.mp3").toPath()));
            assertTrue("the caller's file was deleted", source.exists());
        } finally {
            File[] outputs = destination.listFiles();
            if (outputs != null) for (File output : outputs) assertTrue(output.delete());
            if (destination.exists()) assertTrue(destination.delete());
        }
    }
}
