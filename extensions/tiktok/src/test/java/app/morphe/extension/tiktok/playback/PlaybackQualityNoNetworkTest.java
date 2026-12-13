package app.morphe.extension.tiktok.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowNetworkInfo;

/**
 * #563: in airplane mode the offline page played the mobile data quality, a gear the download
 * never saved, because Android calls a missing connection metered. No network is not mobile
 * data, so the main choice holds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, shadows = PlaybackQualityNoNetworkTest.AndroidConnectivity.class)
public class PlaybackQualityNoNetworkTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /**
     * Robolectric answers "not metered" with no network; Android's ConnectivityService answers
     * metered when the active network has no capabilities, and with none active it has none.
     */
    @Implements(ConnectivityManager.class)
    public static class AndroidConnectivity extends ShadowConnectivityManager {
        @Override @Implementation protected boolean isActiveNetworkMetered() {
            return getActiveNetwork() == null || super.isActiveNetworkMetered();
        }
    }

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.PLAYBACK_QUALITY.save("highest");
        Settings.PLAYBACK_QUALITY_METERED.save("360");
        PlaybackQuality.resetForTests();
    }

    @After public void tearDown() {
        Settings.PLAYBACK_QUALITY.resetToDefault();
        Settings.PLAYBACK_QUALITY_METERED.resetToDefault();
        PlaybackQuality.resetForTests();
    }

    private static ConnectivityManager connectivity() {
        return (ConnectivityManager) RuntimeEnvironment.getApplication().getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    private static void connect(int type) {
        Shadows.shadowOf(connectivity()).setActiveNetworkInfo(ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED, type, 0, true, NetworkInfo.State.CONNECTED));
    }

    @Test public void noNetworkAtAllKeepsTheMainChoice() {
        Shadows.shadowOf(connectivity()).setActiveNetworkInfo(null);
        assertTrue("the shadow stopped answering like Android", connectivity().isActiveNetworkMetered());
        assertEquals("highest", PlaybackQuality.mode());
    }

    @Test public void mobileDataStillGetsItsCeiling() {
        connect(ConnectivityManager.TYPE_MOBILE);
        assertEquals("360", PlaybackQuality.mode());
    }

    @Test public void wifiKeepsTheMainChoice() {
        connect(ConnectivityManager.TYPE_WIFI);
        assertEquals("highest", PlaybackQuality.mode());
    }
}
