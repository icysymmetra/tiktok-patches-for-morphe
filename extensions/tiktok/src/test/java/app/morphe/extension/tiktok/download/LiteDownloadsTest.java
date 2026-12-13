/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.preference.Preference;
import android.preference.PreferenceGroup;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.DownloadsPreferenceCategory;
import com.ss.android.ugc.aweme.feed.model.ACLCommonShare;
import com.ss.android.ugc.aweme.feed.model.AwemeACLShare;
import com.ss.android.ugc.aweme.feed.model.Video;
import com.ss.android.ugc.aweme.feed.model.VideoUrlModel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Downloads in TikTok Lite (#588). Lite reads a video's download permissions straight from the
 * entries TikTok sent, so the reader hands them over as they arrive: each download entry comes
 * out allowed and offered, and asked for without the watermark while Remove watermark is on.
 * Sharing stays as TikTok sent it. Lite's Downloads page holds that one switch.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LiteDownloadsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After public void tearDown() {
        Settings.REMOVE_DOWNLOAD_WATERMARK.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        SettingsStatus.liteDownloadsEnabled = false;
    }

    private static ACLCommonShare entry(int code, int showType, int transcode) {
        ACLCommonShare entry = new ACLCommonShare();
        entry.code = code;
        entry.showType = showType;
        entry.transcode = transcode;
        return entry;
    }

    /** What TikTok sends for a video whose creator turned downloads off. */
    private static AwemeACLShare closed() {
        AwemeACLShare share = new AwemeACLShare();
        share.downloadGeneral = entry(1, 0, 0);
        share.downloadMaskPanel = entry(1, 0, 0);
        share.downloadSharePanel = entry(1, 0, 0);
        share.shareGeneral = entry(1, 0, 0);
        return share;
    }

    private static void assertEntry(String what, ACLCommonShare entry, int code, int showType, int transcode) {
        assertEquals(what + ": code", code, entry.code);
        assertEquals(what + ": show type", showType, entry.showType);
        assertEquals(what + ": transcode", transcode, entry.transcode);
    }

    @Test public void everyDownloadEntryComesOutAllowedOfferedAndWithoutTheWatermark() {
        assertTrue(Settings.REMOVE_DOWNLOAD_WATERMARK.get());
        AwemeACLShare share = closed();

        DownloadsPatch.openLiteDownloads(share);

        assertEntry("download", share.downloadGeneral, 0, 2, 1);
        assertEntry("the mask panel's download", share.downloadMaskPanel, 0, 2, 1);
        assertEntry("the share panel's download", share.downloadSharePanel, 0, 2, 1);
        assertEntry("sharing stays TikTok's", share.shareGeneral, 1, 0, 0);
    }

    @Test public void withRemoveWatermarkOffTheTranscodeStaysAsTikTokSentIt() {
        Settings.REMOVE_DOWNLOAD_WATERMARK.save(false);
        AwemeACLShare share = closed();
        share.downloadSharePanel.transcode = 1;

        DownloadsPatch.openLiteDownloads(share);

        assertEntry("download", share.downloadGeneral, 0, 2, 0);
        assertEntry("the mask panel's download", share.downloadMaskPanel, 0, 2, 0);
        assertEntry("the share panel's download", share.downloadSharePanel, 0, 2, 1);
    }

    @Test public void saveVideoTakesTheCleanRouteWhileRemoveWatermarkIsOn() {
        assertTrue(Settings.REMOVE_DOWNLOAD_WATERMARK.get());
        assertTrue("Lite's route off, the clean one taken", DownloadsPatch.saveLiteVideoClean(false));
        assertTrue(DownloadsPatch.saveLiteVideoClean(true));

        Settings.REMOVE_DOWNLOAD_WATERMARK.save(false);
        assertFalse("Lite's own answer with the switch off", DownloadsPatch.saveLiteVideoClean(false));
        assertTrue(DownloadsPatch.saveLiteVideoClean(true));
    }

    private static final String LITE_PICK = "https://lite.example/download-with-watermark.mp4";
    private static final List<String> LITE_BACKUPS = List.of(LITE_PICK, "https://lite.example/backup.mp4");

    /** A video as Lite 47.8.2 models it, with its HEVC play address beside the other two. */
    private static class LiteVideo extends Video {
        VideoUrlModel playAddrBytevc1;
    }

    /** A post as Lite's download is handed it. */
    private static final class Post {
        final LiteVideo video;
        final boolean image;

        Post(LiteVideo video, boolean image) {
            this.video = video;
            this.image = image;
        }

        public boolean isImage() {
            return image;
        }
    }

    private static class Address extends VideoUrlModel {
        private final List<String> urls;

        Address(String... urls) {
            this.urls = Arrays.asList(urls);
        }

        @Override public List<String> getUrlList() {
            return urls;
        }
    }

    private static LiteVideo video(VideoUrlModel h264, VideoUrlModel play, VideoUrlModel hevc) {
        LiteVideo video = new LiteVideo();
        video.h264PlayAddr = h264;
        video.playAddr = play;
        video.playAddrBytevc1 = hevc;
        return video;
    }

    private static String url(Object post) {
        return DownloadsPatch.liteSaveUrl(post, "enter_from_share", LITE_PICK, LITE_BACKUPS);
    }

    private static List<?> urls(Object post) {
        return DownloadsPatch.liteSaveUrls(post, "enter_from_share", LITE_PICK, LITE_BACKUPS);
    }

    /**
     * #588: Lite's video download, where every Save video route meets, saved the address its route
     * picked, and a route that picked the download address saved the copy with "TikTok Lite
     * @handle" and the end card. With Remove watermark on it takes the H.264 play address, one file
     * with the whole video and its sound, and falls back on that address's other hosts.
     */
    @Test public void everySaveTakesTheH264PlayAddressFirst() {
        assertTrue(Settings.REMOVE_DOWNLOAD_WATERMARK.get());
        Post post = new Post(video(new Address("https://h264.example/a.mp4", "https://h264.example/b.mp4"),
                new Address("https://play.example/a.mp4"), new Address("https://hevc.example/a.mp4")), false);

        assertEquals("https://h264.example/a.mp4", url(post));
        assertEquals(List.of("https://h264.example/a.mp4", "https://h264.example/b.mp4"), urls(post));
    }

    /**
     * Without an H.264 address the plain play address is taken, and the HEVC one last: Lite's own
     * play address getter prefers HEVC, and the clean copy it saved had 3 seconds of video under
     * 7.38 of sound. Blank hosts are passed over.
     */
    @Test public void thenThePlayAddressAndTheHevcOneLast() {
        Address play = new Address("", "null", "https://play.example/a.mp4");
        Post post = new Post(video(new Address(" "), play, new Address("https://hevc.example/a.mp4")), false);

        assertEquals("https://play.example/a.mp4", url(post));
        assertEquals(play.getUrlList(), urls(post));

        post = new Post(video(null, null, new Address("https://hevc.example/a.mp4")), false);
        assertEquals("https://hevc.example/a.mp4", url(post));
        assertEquals(List.of("https://hevc.example/a.mp4"), urls(post));
    }

    @Test public void theSwitchOffAPhotoPostOrNoCleanAddressKeepLitesPick() {
        Post post = new Post(video(new Address("https://h264.example/a.mp4"), null, null), false);
        Settings.REMOVE_DOWNLOAD_WATERMARK.save(false);
        assertEquals("the switch off", LITE_PICK, url(post));
        assertSame(LITE_BACKUPS, urls(post));

        Settings.REMOVE_DOWNLOAD_WATERMARK.save(true);
        Post photos = new Post(video(new Address("https://h264.example/a.mp4"), null, null), true);
        assertEquals("a photo post", LITE_PICK, url(photos));
        assertSame(LITE_BACKUPS, urls(photos));
        Post blank = new Post(video(new Address(""), new Address(), null), false);
        assertEquals("no clean address", LITE_PICK, url(blank));
        assertSame(LITE_BACKUPS, urls(blank));
        assertEquals("no video", LITE_PICK, url(new Post(null, false)));
        assertSame(LITE_BACKUPS, urls(new Post(null, false)));
        assertEquals("no post", LITE_PICK, url(null));
        assertSame(LITE_BACKUPS, urls(null));
    }

    @Test public void underLogDiagnosticsTheSaveStillTakesTheCleanAddress() {
        BaseSettings.DEBUG.save(true);
        Post post = new Post(video(new Address("https://h264.example/a.mp4?token=1"), null, null), false);

        assertEquals("https://h264.example/a.mp4?token=1", DownloadsPatch.liteSaveUrl(post, null, null, null));
        assertEquals("https://h264.example/a.mp4?token=1", url(post));
    }

    @Test public void entriesTikTokLeftOutStayOut() {
        DownloadsPatch.openLiteDownloads(null);
        AwemeACLShare share = new AwemeACLShare();
        share.downloadGeneral = entry(3, 0, 0);

        DownloadsPatch.openLiteDownloads(share);

        assertEntry("download", share.downloadGeneral, 0, 2, 1);
        assertNull(share.downloadMaskPanel);
        assertNull(share.downloadSharePanel);
        assertNull(share.shareGeneral);
    }

    @Test public void litesDownloadsPageHoldsRemoveWatermarkAlone() {
        try (var owner = Robolectric.buildActivity(AdvancedDownloadsTest.TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setContext(activity);
            assertFalse("nothing patched, no page", DownloadsPreferenceCategory.isAvailable());

            SettingsStatus.liteDownloadsEnabled = true;
            assertTrue(DownloadsPreferenceCategory.isAvailable());
            var screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new DownloadsPreferenceCategory(activity, screen);

            List<Preference> rows = new ArrayList<>();
            collect(screen, rows);
            assertEquals(1, rows.size());
            Preference row = rows.get(0);
            assertEquals(Settings.REMOVE_DOWNLOAD_WATERMARK.key, row.getKey());
            assertEquals("Remove watermark", row.getTitle().toString());
            assertEquals("Videos you save in TikTok Lite come without the watermark. A change applies to "
                    + "videos Lite loads after it.", row.getSummary().toString());
        }
    }

    private static void collect(PreferenceGroup group, List<Preference> rows) {
        for (int index = 0; index < group.getPreferenceCount(); index++) {
            Preference preference = group.getPreference(index);
            if (preference instanceof PreferenceGroup) collect((PreferenceGroup) preference, rows);
            else rows.add(preference);
        }
    }
}
