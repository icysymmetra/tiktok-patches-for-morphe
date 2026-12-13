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
 * Profile background's switch (#80). It starts off, a paused build answers off, and with it on
 * TikTok's gate answers yes for the editor and for profiles alike, and the profile requests carry
 * the allow-list value the server returns a background for. That value is snapshotted once per
 * process, so the switch asks for a restart.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ProfileBackgroundTest {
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
        Settings.PROFILE_BACKGROUND.resetToDefault();
        SettingsStatus.profileBackgroundEnabled = false;
        HookStatus.clear();
    }

    @Test public void theSwitchStartsOffAndOnlyItOpensTheGate() {
        assertEquals("profile_background", Settings.PROFILE_BACKGROUND.key);
        assertEquals(Boolean.FALSE, Settings.PROFILE_BACKGROUND.defaultValue);
        assertTrue("the allow-list snapshot is taken once per process", Settings.PROFILE_BACKGROUND.rebootApp);

        assertFalse("off, TikTok decides the editor", ProfileBackground.openGate(true));
        assertFalse("off, TikTok decides profiles", ProfileBackground.openGate(false));

        Settings.PROFILE_BACKGROUND.save(true);
        assertTrue(ProfileBackground.openGate(true));
        assertTrue(ProfileBackground.openGate(false));
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("profile background"));

        PausedProcess.set(true);
        assertFalse("paused, TikTok decides", ProfileBackground.openGate(true));
    }

    /**
     * 0.72.0 opened the editor but sent TikTok's own allow-list value, 0 outside the rollout, with
     * the profile requests, so the server left a saved background out after a restart (#80).
     */
    @Test public void theSwitchSendsTheAllowListValueTheServerWants() {
        assertEquals("off, TikTok's value goes out", 0, ProfileBackground.allowList(0));
        Settings.PROFILE_BACKGROUND.save(true);
        assertEquals(1, ProfileBackground.allowList(0));
        assertEquals("an account already in the rollout keeps its value", 1, ProfileBackground.allowList(1));
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("profile background: 1 found"));

        PausedProcess.set(true);
        assertEquals("paused, TikTok's value goes out", 0, ProfileBackground.allowList(0));
        PausedProcess.set(false);
        Utils.setContext(null);
        try {
            assertEquals(0, ProfileBackground.allowList(0));
        } finally {
            Utils.setContext(RuntimeEnvironment.getApplication());
        }
    }

    /**
     * A cover kept with Local edits on other profiles is a profile's banner, which takes TikTok's
     * background layout, so it opens the gate for profiles while Profile background is off. Edit
     * profile stays TikTok's call (#549).
     */
    @Test public void aKeptCoverOpensTheGateForProfilesOnly() throws Exception {
        android.content.Context context = RuntimeEnvironment.getApplication();
        String uid = "6754285743049982982";
        app.morphe.extension.tiktok.SignedInUser.idForTests = "me";
        SettingsStatus.followStatusEnabled = true;
        try {
            Settings.LOCAL_OTHER_PROFILES.save(true);
            LocalOtherProfiles.reset(context, uid);
            assertFalse("no cover kept", ProfileBackground.openGate(false));

            LocalOtherProfiles.reset(context, uid);
            java.io.File cover = LocalOtherProfiles.file(context, uid, LocalOtherProfiles.Picture.COVER);
            assertTrue(cover.getParentFile().mkdirs() || cover.getParentFile().isDirectory());
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(cover)) {
                out.write(new byte[]{1, 2, 3});
            }
            assertTrue(ProfileBackground.openGate(false));
            assertFalse("Edit profile stays TikTok's call", ProfileBackground.openGate(true));

            Settings.LOCAL_OTHER_PROFILES.save(false);
            assertFalse("the switch off", ProfileBackground.openGate(false));
        } finally {
            LocalOtherProfiles.reset(context, uid);
            Settings.LOCAL_OTHER_PROFILES.resetToDefault();
            SettingsStatus.followStatusEnabled = false;
            app.morphe.extension.tiktok.SignedInUser.idForTests = null;
        }
    }

    /** The banner an account set comes from its own field, never from a kept cover standing in (#549). */
    @Test public void theBannerIsTheAccountsOwnWebAddress() {
        com.ss.android.ugc.aweme.profile.model.User user = new com.ss.android.ugc.aweme.profile.model.User();
        assertNull(ProfileBackground.bannerUrl(user));
        assertNull(ProfileBackground.bannerUrl(null));
        user.profileBackgroundImageUrlList = java.util.Arrays.asList(
                "file:///data/user/0/x/files/hushfeed_local_profiles/1_cover.jpg", "", "https://p16.example.com/bg.jpeg");
        assertEquals("https://p16.example.com/bg.jpeg", ProfileBackground.bannerUrl(user));
    }

    @Test public void withoutAContextTheGateIsTikToks() {
        Settings.PROFILE_BACKGROUND.save(true);
        Utils.setContext(null);
        try {
            assertFalse(ProfileBackground.openGate(true));
        } finally {
            Utils.setContext(RuntimeEnvironment.getApplication());
        }
        assertTrue(ProfileBackground.openGate(true));
    }

    @Test public void theRowIsOnTheAppPageOnlyWhenPatched() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            assertNull(build(activity).findPreference(Settings.PROFILE_BACKGROUND.key));

            SettingsStatus.profileBackgroundEnabled = true;
            assertTrue(ExtensionPreferenceCategory.isAvailable());
            PreferenceScreen screen = build(activity);
            Preference row = screen.findPreference(Settings.PROFILE_BACKGROUND.key);
            assertNotNull(row);
            assertEquals("Profile background", String.valueOf(row.getTitle()));
            String summary = String.valueOf(row.getSummary());
            assertTrue(summary, summary.contains("may still refuse to save"));
            assertTrue("the allow-list value counts from the next start", summary.endsWith(
                    "hasn't offered it to yet. " + app.morphe.extension.tiktok.settings.preference.TogglePreference.RESTART_SENTENCE));
        }
    }

    private static PreferenceScreen build(PreferenceActivity activity) {
        PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
        new ExtensionPreferenceCategory(activity, screen);
        return screen;
    }
}
