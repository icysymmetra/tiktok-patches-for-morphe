package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import app.morphe.extension.shared.Utils;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.util.ReflectionHelpers;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class DownloadDestinationTest {
    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
    }

    @Test public void allowedRootsAreCanonicalAndTraversalIsRejected() {
        assertEquals("DCIM/TikTok", DownloadDestination.validate(
                "/storage/emulated/0/dcim//TikTok/", DownloadDestination.Kind.VIDEO));
        assertEquals("Movies/Clips", DownloadDestination.validate(
                "movies/Clips", DownloadDestination.Kind.VIDEO));
        assertEquals("Pictures/Clips", DownloadDestination.validate(
                "photos/Clips", DownloadDestination.Kind.PHOTO));
        assertThrows(IllegalArgumentException.class, () -> DownloadDestination.validate(
                "DCIM/../Movies", DownloadDestination.Kind.VIDEO));
        assertThrows(IllegalArgumentException.class, () -> DownloadDestination.validate(
                "Pictures/Clips", DownloadDestination.Kind.VIDEO));
        assertEquals(DownloadDestination.DEFAULT_PATH,
                DownloadDestination.resolve("outside/Clips", DownloadDestination.Kind.STICKER));
    }

    /**
     * A restored folder can be a million slashes around its names. Trimming them one substring at
     * a time copied the rest of the path per slash, over a minute of work at this length on the
     * main thread; one pass takes milliseconds and lands on the same folder.
     */
    @Test public void slashesAroundAFolderAreTrimmedInOnePass() {
        char[] chars = new char[1_000_000];
        java.util.Arrays.fill(chars, '/');
        String slashes = new String(chars);
        long started = System.nanoTime();
        assertEquals("DCIM/Clips", DownloadDestination.validate(
                slashes + "DCIM" + slashes + "Clips" + slashes, DownloadDestination.Kind.VIDEO));
        assertEquals(DownloadDestination.DEFAULT_PATH,
                DownloadDestination.resolve(slashes, DownloadDestination.Kind.VIDEO));
        long elapsed = (System.nanoTime() - started) / 1_000_000L;
        assertTrue("trimming the slashes took " + elapsed + " ms", elapsed < 5_000L);
        assertEquals("Pictures/Clips", DownloadDestination.validate("/Pictures/Clips/", DownloadDestination.Kind.PHOTO));
    }

    // On Android 10's classes, since MediaStore.Downloads is new there.
    @Test @Config(sdk = 29) public void collectionUriUsesFilesForSharedRootsOnModernAndroid() {
        int originalSdk = android.os.Build.VERSION.SDK_INT;
        try {
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 28);
            assertEquals(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    DownloadDestination.collectionUri("Movies/TikTok", true));
            assertEquals(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    DownloadDestination.collectionUri("Pictures/TikTok", false));

            // Android 10 renames only in its well-defined collections, so Download goes in
            // through Downloads there (#564). Documents has none and stays in Files.
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 29);
            Uri files = android.provider.MediaStore.Files.getContentUri(
                    android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Uri downloads = android.provider.MediaStore.Downloads.getContentUri(
                    android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY);
            assertEquals(downloads, DownloadDestination.collectionUri("Download/TikTok", true));
            assertEquals(downloads, DownloadDestination.collectionUri("downloads/TikTok", false));
            assertEquals(files, DownloadDestination.collectionUri("Documents/TikTok", false));
            assertEquals(downloads, DownloadDestination.sidecarCollectionUri("Download/TikTok"));
            assertEquals(files, DownloadDestination.sidecarCollectionUri("Documents/TikTok"));

            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 30);
            assertEquals(files, DownloadDestination.collectionUri("Download/TikTok", true));
            assertEquals(files, DownloadDestination.collectionUri("Documents/TikTok", false));
            assertEquals(files, DownloadDestination.sidecarCollectionUri("Download/TikTok"));
        } finally {
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", originalSdk);
        }
    }

    @Test @Config(sdk = 29) public void aSidecarLeavesAMediaFolderOnlyOnAndroid10() {
        int originalSdk = android.os.Build.VERSION.SDK_INT;
        try {
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 29);
            assertEquals("Download/TikTok", DownloadDestination.sidecarPath("DCIM/TikTok"));
            assertEquals("Download/TikTok/Saved", DownloadDestination.sidecarPath("Movies/TikTok/Saved"));
            assertEquals("Download", DownloadDestination.sidecarPath("Pictures"));
            assertEquals("Download/TikTok", DownloadDestination.sidecarPath("Download/TikTok"));
            assertEquals("Documents/TikTok", DownloadDestination.sidecarPath("Documents/TikTok"));

            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 30);
            assertEquals("DCIM/TikTok", DownloadDestination.sidecarPath("DCIM/TikTok"));
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", 28);
            assertEquals("DCIM/TikTok", DownloadDestination.sidecarPath("DCIM/TikTok"));
        } finally {
            ReflectionHelpers.setStaticField(android.os.Build.VERSION.class, "SDK_INT", originalSdk);
        }
    }
}
