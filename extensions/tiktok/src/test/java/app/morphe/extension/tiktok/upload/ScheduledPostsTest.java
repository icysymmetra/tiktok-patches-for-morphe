/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.upload;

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

import java.lang.reflect.Field;
import java.util.Set;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Schedule posts' switch (D#364). It starts off and needs no restart. Off, paused or before
 * TikTok has a context, the post page's non-shop schedule check keeps TikTok's answer; on, it
 * says yes, so the post page shows TikTok's own Schedule row. An account TikTok already offers
 * scheduling to keeps it either way.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ScheduledPostsTest {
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
        Settings.SCHEDULE_POSTS.resetToDefault();
        SettingsStatus.schedulePostsEnabled = false;
        HookStatus.clear();
    }

    @Test public void theSwitchStartsOffAndOnlyItOffersScheduling() {
        assertEquals("schedule_posts", Settings.SCHEDULE_POSTS.key);
        assertEquals(Boolean.FALSE, Settings.SCHEDULE_POSTS.defaultValue);
        assertFalse("the post page asks each time it builds the row", Settings.SCHEDULE_POSTS.rebootApp);

        assertFalse("off, TikTok's no stands", ScheduledPosts.offer(0));
        assertTrue("off, an account TikTok offers scheduling to keeps it", ScheduledPosts.offer(1));

        Settings.SCHEDULE_POSTS.save(true);
        assertTrue(ScheduledPosts.offer(0));
        assertTrue(ScheduledPosts.offer(1));
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("scheduled posts"));

        PausedProcess.set(true);
        assertFalse("paused, TikTok's no stands", ScheduledPosts.offer(0));
        assertTrue("paused, TikTok's yes stands", ScheduledPosts.offer(1));

        PausedProcess.set(false);
        Settings.SCHEDULE_POSTS.save(false);
        assertFalse("off again, TikTok's no stands", ScheduledPosts.offer(0));
    }

    @Test public void withoutAContextTheAnswerIsTikToks() {
        Settings.SCHEDULE_POSTS.save(true);
        Utils.setContext(null);
        try {
            assertFalse(ScheduledPosts.offer(0));
            assertTrue(ScheduledPosts.offer(1));
        } finally {
            Utils.setContext(RuntimeEnvironment.getApplication());
        }
        assertTrue(ScheduledPosts.offer(0));
    }

    @Test public void theRowSitsUnderPostingWithTheRedMarkOnlyWhenPatched() throws Exception {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            assertNull(build(activity).findPreference(Settings.SCHEDULE_POSTS.key));

            SettingsStatus.schedulePostsEnabled = true;
            assertTrue(ExtensionPreferenceCategory.isAvailable());
            PreferenceScreen screen = build(activity);
            Preference row = screen.findPreference(Settings.SCHEDULE_POSTS.key);
            assertNotNull(row);
            assertEquals("Schedule posts", String.valueOf(row.getTitle()));
            String summary = String.valueOf(row.getSummary());
            assertTrue(summary, summary.startsWith("Shows TikTok's own Schedule option on the post page"));
            assertTrue(summary, summary.endsWith("TikTok's servers still decide whether a scheduled post goes up."));
            assertTrue("a switch that changes what TikTok's servers are told carries the red mark",
                    tiktokSees().contains(Settings.SCHEDULE_POSTS.key));
        }
    }

    /** RowMarks' set of marked keys; it's package-private to the settings pages. */
    @SuppressWarnings("unchecked")
    private static Set<String> tiktokSees() throws ReflectiveOperationException {
        Field field = Class.forName("app.morphe.extension.tiktok.settings.preference.RowMarks")
                .getDeclaredField("TIKTOK_SEES");
        field.setAccessible(true);
        return (Set<String>) field.get(null);
    }

    private static PreferenceScreen build(PreferenceActivity activity) {
        PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
        new ExtensionPreferenceCategory(activity, screen);
        return screen;
    }
}
