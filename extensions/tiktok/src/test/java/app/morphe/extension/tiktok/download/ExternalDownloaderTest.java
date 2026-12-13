package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Intent;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ChoicePreference;
import app.morphe.extension.tiktok.settings.preference.categories.DownloadsPreferenceCategory;
import app.morphe.extension.tiktok.settings.preference.categories.InterfacePreferenceCategory;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/** Where the save button sends a video when another app is meant to have it. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ExternalDownloaderTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    /** A video that knows its own link, which is what TikTok's model gives. */
    public static final class Shared {
        public final String shareUrl;
        Shared(String url) { shareUrl = url; }
    }

    public static final class Author {
        public final String uniqueId;
        Author(String handle) { uniqueId = handle; }
    }

    /** A video with no link of its own, only a handle and an id to build one from. */
    public static final class Unshared {
        public final Author author;
        public final String aid;
        Unshared(String handle, String id) { author = new Author(handle); aid = id; }
    }

    /** The shape TikTok actually has: getters, which is what the commit rests on. */
    public static final class GetterAuthor {
        private final String handle;
        GetterAuthor(String handle) { this.handle = handle; }
        public String getUniqueId() { return handle; }
    }

    public static final class GetterVideo {
        private final String url, handle, id;
        GetterVideo(String url, String handle, String id) {
            this.url = url; this.handle = handle; this.id = id;
        }
        public String getShareUrl() { return url; }
        public GetterAuthor getAuthor() { return new GetterAuthor(handle); }
        public String getAid() { return id; }
    }

    @Test public void onlyARealPackageNameCountsAsAnApp() {
        try {
            for (String typed : new String[]{"com.dv.adm", "  com.dv.adm  ", "a.b", "com.a_b.c9"}) {
                Settings.EXTERNAL_DOWNLOADER_PACKAGE.save(typed);
                assertEquals(typed.trim(), ExternalDownloader.packageName());
            }
            // Anything that is not a package name would go somewhere unintended, or nowhere.
            for (String typed : new String[]{"", "   ", "adm", "com.dv.adm/x", "com dv adm",
                    "com..adm", ".com.adm", "com.adm.", "1com.adm", "com.adm;rm"}) {
                Settings.EXTERNAL_DOWNLOADER_PACKAGE.save(typed);
                assertEquals("", ExternalDownloader.packageName());
            }
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
        }
    }

    @Test public void theLinkIsTikToksOwnOrOneBuiltFromTheHandle() {
        assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                ExternalDownloader.shareUrl(new Shared("https://www.tiktok.com/@dancer/video/7712345")));
        // No link of its own: the handle and the id say the same thing.
        assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                ExternalDownloader.shareUrl(new Unshared("dancer", "7712345")));
        // Nothing to build one from is reported rather than guessed at.
        assertNull(ExternalDownloader.shareUrl(new Unshared(null, "7712345")));
        assertNull(ExternalDownloader.shareUrl(new Unshared("dancer", null)));
        assertNull(ExternalDownloader.shareUrl(new Object()));

        // The same again through getters, which is the shape the app really has.
        assertEquals("https://www.tiktok.com/@dancer/video/7712345", ExternalDownloader.shareUrl(
                new GetterVideo("https://www.tiktok.com/@dancer/video/7712345", "dancer", "7712345")));
        // An empty link is no link, so the handle and the id build one.
        assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                ExternalDownloader.shareUrl(new GetterVideo("", "dancer", "7712345")));
        assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                ExternalDownloader.shareUrl(new GetterVideo("   ", "dancer", "7712345")));
        assertNull(ExternalDownloader.shareUrl(new GetterVideo(null, null, "7712345")));
    }

    @Test public void theLinkHandedOverIsSanitizedTheWayASharedOneIs() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.dv.adm");
            app.morphe.extension.shared.settings.BaseSettings.SANITIZE_SHARING_LINKS.save(true);

            Shared video = new Shared(
                    "https://www.tiktok.com/@dancer/video/7712345?_r=1&_t=abc123&sender_device=pc");
            assertTrue(ExternalDownloader.handOff(video, activity));

            Intent sent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(sent);
            assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                    sent.getStringExtra(Intent.EXTRA_TEXT));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
        }
    }

    @Test public void anAppThatIsNotThereLeavesTheSaveWhereItWas() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            // Robolectric only refuses an activity it cannot resolve once it is asked to.
            Shadows.shadowOf(activity.getApplication()).checkActivities(true);
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.example.notinstalled");

            Shared video = new Shared("https://www.tiktok.com/@dancer/video/7712345");
            assertFalse("the save stays here", ExternalDownloader.handOff(video, activity));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
        }
    }

    @Test public void theLinkGoesToTheAppThatWasNamedAndNowhereElse() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Shared video = new Shared("https://www.tiktok.com/@dancer/video/7712345");

            // No app named: the save stays here and nothing is sent.
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            assertFalse(ExternalDownloader.handOff(video, activity));
            assertNull(Shadows.shadowOf(activity).getNextStartedActivity());

            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.dv.adm");
            assertTrue(ExternalDownloader.handOff(video, activity));
            Intent sent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(sent);
            assertEquals(Intent.ACTION_SEND, sent.getAction());
            assertEquals("com.dv.adm", sent.getPackage());
            assertEquals("text/plain", sent.getType());
            assertEquals("https://www.tiktok.com/@dancer/video/7712345",
                    sent.getStringExtra(Intent.EXTRA_TEXT));

            // A video with no link is left to TikTok rather than sent as an empty message.
            assertFalse(ExternalDownloader.handOff(new Object(), activity));
            assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
            assertFalse(ExternalDownloader.handOff(video, null));
            assertFalse(ExternalDownloader.handOff(null, activity));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
        }
    }

    /** Hold saves with (#570): a hold on TikTok's save button and every other save each go where they were set. */
    @Test public void holdSavesWithSendsTheHoldAndTheOtherSavesWhereEachWasSet() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Shared video = new Shared("https://www.tiktok.com/@dancer/video/7712345");
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.dv.adm");
            SettingsStatus.longPressEnabled = true;
            SettingsStatus.advancedDownloadsEnabled = true;
            Settings.HOLD_SAVE_TO_DOWNLOAD.save(true);

            // Same as Download, the default: both send the link, as before.
            assertEquals("same", Settings.HOLD_SAVE_WITH.defaultValue);
            assertTrue(ExternalDownloader.handOff(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());
            assertTrue(ExternalDownloader.handOffHold(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());

            // Hushfeed: the hold saves here and Download still sends the link.
            Settings.HOLD_SAVE_WITH.save("hushfeed");
            assertFalse(ExternalDownloader.handOffHold(video, activity));
            assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
            assertTrue(ExternalDownloader.handOff(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());

            // Your other app: only the hold sends the link, and every other save stays here.
            Settings.HOLD_SAVE_WITH.save("app");
            assertTrue(ExternalDownloader.handOffHold(video, activity));
            Intent sent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(sent);
            assertEquals("com.dv.adm", sent.getPackage());
            assertFalse(ExternalDownloader.handOff(video, activity));
            assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
            // The hold reaches the save through OriginalPhotos, which asks the hold's way.
            OriginalPhotos.startFromHold(video, activity);
            Intent held = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull("the hold went through Download's check", held);
            assertEquals("com.dv.adm", held.getPackage());

            // With no hold to keep the app for, Download has it again.
            Settings.HOLD_SAVE_TO_DOWNLOAD.save(false);
            assertTrue("the hold switch is off", ExternalDownloader.handOff(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());
            Settings.HOLD_SAVE_TO_DOWNLOAD.save(true);
            SettingsStatus.longPressEnabled = false;
            assertTrue("a build without Long-press controls has no hold", ExternalDownloader.handOff(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());
            SettingsStatus.longPressEnabled = true;

            // A value this build doesn't know reads as Same as Download.
            Settings.HOLD_SAVE_WITH.save("later");
            assertEquals("same", ExternalDownloader.holdChoice());
            assertTrue(ExternalDownloader.handOff(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());
            assertTrue(ExternalDownloader.handOffHold(video, activity));
            assertNotNull(Shadows.shadowOf(activity).getNextStartedActivity());

            // With no app named, neither one sends anything, whatever the hold is set to.
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            Settings.HOLD_SAVE_WITH.save("app");
            assertFalse(ExternalDownloader.handOffHold(video, activity));
            assertFalse(ExternalDownloader.handOff(video, activity));
            assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            Settings.HOLD_SAVE_WITH.resetToDefault();
            Settings.HOLD_SAVE_TO_DOWNLOAD.resetToDefault();
            SettingsStatus.longPressEnabled = false;
            SettingsStatus.advancedDownloadsEnabled = false;
        }
    }

    @Test public void ytdlnisReceivesDocumentedAudioVideoAndBackgroundExtras() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save(Settings.YTDLNIS_PACKAGE_NAME);
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("audio");
            Settings.YTDLNIS_BACKGROUND.save(true);
            assertTrue(ExternalDownloader.handOff(
                    new Shared("https://www.tiktok.com/@dancer/video/7712345"), activity));

            Intent audio = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(audio);
            assertEquals(Settings.YTDLNIS_PACKAGE_NAME, audio.getPackage());
            assertEquals("audio", audio.getStringExtra("TYPE"));
            assertTrue(audio.getBooleanExtra("BACKGROUND", false));

            Settings.YTDLNIS_DOWNLOAD_TYPE.save("video");
            Settings.YTDLNIS_BACKGROUND.save(false);
            assertTrue(ExternalDownloader.handOff(
                    new Shared("https://www.tiktok.com/@dancer/video/7712345"), activity));
            Intent video = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(video);
            assertEquals("video", video.getStringExtra("TYPE"));
            assertFalse(video.getBooleanExtra("BACKGROUND", true));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("video");
            Settings.YTDLNIS_BACKGROUND.save(false);
        }
    }

    @Test public void genericPackagesReceiveNoYtdlnisExtras() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.dv.adm");
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("audio");
            Settings.YTDLNIS_BACKGROUND.save(true);
            assertTrue(ExternalDownloader.handOff(
                    new Shared("https://www.tiktok.com/@dancer/video/7712345"), activity));
            Intent sent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertNotNull(sent);
            assertFalse(sent.hasExtra("TYPE"));
            assertFalse(sent.hasExtra("BACKGROUND"));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("video");
            Settings.YTDLNIS_BACKGROUND.save(false);
        }
    }

    @Test public void ytdlnisProfileFallsBackToVideoForUnknownImportedType() {
        try (var controller = Robolectric.buildActivity(android.app.Activity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save(Settings.YTDLNIS_PACKAGE_NAME);
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("command");
            assertEquals("video", ExternalDownloader.ytdlnisDownloadType());
            assertTrue(ExternalDownloader.handOff(
                    new Shared("https://www.tiktok.com/@dancer/video/7712345"), activity));
            Intent sent = Shadows.shadowOf(activity).getNextStartedActivity();
            assertEquals("video", sent.getStringExtra("TYPE"));
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            Settings.YTDLNIS_DOWNLOAD_TYPE.save("video");
        }
    }

    @Test public void bothControlsAreReachable() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.advancedDownloadsEnabled = true;
            PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new DownloadsPreferenceCategory(activity, screen);
            assertNotNull(screen.findPreference("download_without_sound"));
            assertNotNull(screen.findPreference("external_downloader_package"));
            assertNotNull(screen.findPreference("ytdlnis_download_type"));
            assertNotNull(screen.findPreference("ytdlnis_background"));
        } finally {
            SettingsStatus.advancedDownloadsEnabled = false;
        }
    }

    /** Hold saves with is the row right under the hold switch, and only where the hold exists (#570). */
    @Test public void holdSavesWithSitsRightUnderTheHoldSwitch() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);
            SettingsStatus.longPressEnabled = true;
            SettingsStatus.advancedDownloadsEnabled = true;
            PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InterfacePreferenceCategory(activity, screen);

            Preference hold = screen.findPreference(Settings.HOLD_SAVE_TO_DOWNLOAD.key);
            Preference row = screen.findPreference(Settings.HOLD_SAVE_WITH.key);
            assertNotNull(hold);
            assertTrue(row instanceof ChoicePreference);
            assertArrayEquals(new String[]{"same", "hushfeed", "app"}, ((ChoicePreference) row).getEntryValues());
            PreferenceGroup group = hold.getParent();
            assertNotNull(group);
            int at = -1;
            for (int i = 0; i < group.getPreferenceCount(); i++) if (group.getPreference(i) == hold) at = i;
            assertTrue(at >= 0 && at + 1 < group.getPreferenceCount());
            assertEquals(row, group.getPreference(at + 1));

            // Greyed out with the hold switch off, like the hold itself.
            Settings.HOLD_SAVE_TO_DOWNLOAD.save(false);
            assertFalse(Settings.HOLD_SAVE_WITH.isAvailable());
            Settings.HOLD_SAVE_TO_DOWNLOAD.save(true);
            assertTrue(Settings.HOLD_SAVE_WITH.isAvailable());

            SettingsStatus.advancedDownloadsEnabled = false;
            PreferenceScreen without = activity.getPreferenceManager().createPreferenceScreen(activity);
            new InterfacePreferenceCategory(activity, without);
            assertNull(without.findPreference(Settings.HOLD_SAVE_WITH.key));
        } finally {
            Settings.HOLD_SAVE_TO_DOWNLOAD.resetToDefault();
            SettingsStatus.longPressEnabled = false;
            SettingsStatus.advancedDownloadsEnabled = false;
        }
    }

    @Test public void ytdlnisControlsAreEnabledOnlyForTheDocumentedPackage() {
        try {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
            assertFalse(Settings.YTDLNIS_DOWNLOAD_TYPE.isAvailable());
            assertFalse(Settings.YTDLNIS_BACKGROUND.isAvailable());
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("com.dv.adm");
            assertFalse(Settings.YTDLNIS_DOWNLOAD_TYPE.isAvailable());
            assertFalse(Settings.YTDLNIS_BACKGROUND.isAvailable());
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save(Settings.YTDLNIS_PACKAGE_NAME);
            assertTrue(Settings.YTDLNIS_DOWNLOAD_TYPE.isAvailable());
            assertTrue(Settings.YTDLNIS_BACKGROUND.isAvailable());
        } finally {
            Settings.EXTERNAL_DOWNLOADER_PACKAGE.save("");
        }
    }
}
