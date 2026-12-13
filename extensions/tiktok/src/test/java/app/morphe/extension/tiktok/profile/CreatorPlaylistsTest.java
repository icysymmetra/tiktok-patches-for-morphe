/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Enable creator playlists' switch (#593). It starts off and needs no restart. Off, paused or
 * before TikTok has a context, TikTok's own can_exp_playlist value goes through; on, every read
 * answers 1, the value TikTok's server sets for an account it gives playlists to.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CreatorPlaylistsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    @After public void tearDown() {
        PausedProcess.set(false);
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.CREATOR_PLAYLISTS.resetToDefault();
        SettingsStatus.creatorPlaylistsEnabled = false;
        HookStatus.clear();
    }

    @Test public void theSwitchStartsOffAndOnlyItGrantsPlaylists() {
        assertEquals("creator_playlists", Settings.CREATOR_PLAYLISTS.key);
        assertEquals(Boolean.FALSE, Settings.CREATOR_PLAYLISTS.defaultValue);
        assertFalse("TikTok reads the permission each time it asks", Settings.CREATOR_PLAYLISTS.rebootApp);

        assertEquals("off, TikTok's value stands", 0, CreatorPlaylists.permission(0));
        assertEquals("off, an account TikTok gave playlists keeps them", 1, CreatorPlaylists.permission(1));

        Settings.CREATOR_PLAYLISTS.save(true);
        assertEquals(1, CreatorPlaylists.permission(0));
        assertEquals("any value other than 1 is a no from TikTok", 1, CreatorPlaylists.permission(2));
        assertEquals(1, CreatorPlaylists.permission(1));
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("creator playlists"));

        PausedProcess.set(true);
        assertEquals("paused, TikTok's value stands", 0, CreatorPlaylists.permission(0));
    }

    @Test public void withoutAContextTheValueIsTikToks() {
        Settings.CREATOR_PLAYLISTS.save(true);
        Utils.setContext(null);
        try {
            assertEquals(0, CreatorPlaylists.permission(0));
        } finally {
            Utils.setContext(RuntimeEnvironment.getApplication());
        }
        assertEquals(1, CreatorPlaylists.permission(0));
    }

    @Test public void theRowIsOnTheAppPageOnlyWhenPatched() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            assertNull(build(activity).findPreference(Settings.CREATOR_PLAYLISTS.key));

            SettingsStatus.creatorPlaylistsEnabled = true;
            assertTrue(ExtensionPreferenceCategory.isAvailable());
            PreferenceScreen screen = build(activity);
            Preference row = screen.findPreference(Settings.CREATOR_PLAYLISTS.key);
            assertNotNull(row);
            assertEquals("Allow playlists", String.valueOf(row.getTitle()));
            String summary = String.valueOf(row.getSummary());
            assertTrue(summary, summary.endsWith("TikTok's servers may still refuse to save one."));
        }
    }

    private static PreferenceScreen build(PreferenceActivity activity) {
        PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
        new ExtensionPreferenceCategory(activity, screen);
        return screen;
    }
}
