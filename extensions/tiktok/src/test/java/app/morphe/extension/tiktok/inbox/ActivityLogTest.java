/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceActivity;
import android.preference.PreferenceScreen;
import android.widget.TextView;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.TogglePreference;
import app.morphe.extension.tiktok.settings.preference.categories.InboxPreferenceCategory;

import com.ss.android.ugc.aweme.im.activestatus.api.model.ActivityStatus;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/**
 * Activity status log (#594). The patch hands {@link ActivityLog#seen} each list of TikTok's
 * {@code ActivityStatus} objects as TikTok reads it from a response; the stand-in class here has
 * the real one's public fields (userID, activeTime, inactiveTime, in seconds).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class ActivityLogTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String SELF = "200";
    private TimeZone zone;
    private Context context;
    /** 2026-11-30 3:01 PM in Chicago, in seconds. */
    private long t;

    public static final class TestActivity extends PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
    }

    @Before public void setUp() {
        zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("America/Chicago"));
        context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        SignedInUser.idForTests = SELF;
        ActivityLog.clear(context);
        HookStatus.clear();
        t = at(2026, Calendar.NOVEMBER, 30, 15, 1);
    }

    @After public void tearDown() {
        TimeZone.setDefault(zone);
        PausedProcess.set(false);
        Utils.setContext(RuntimeEnvironment.getApplication());
        Settings.ACTIVITY_LOG.resetToDefault();
        SettingsStatus.activityLogEnabled = false;
        ActivityLog.clear(RuntimeEnvironment.getApplication());
        SignedInUser.idForTests = null;
        HookStatus.clear();
        File contacts = context.getDatabasePath("db_im_contact-" + SELF);
        if (contacts.exists()) assertTrue(contacts.delete());
    }

    @Test public void theSwitchStartsOffAndKeepsNothing() {
        assertEquals("activity_log", Settings.ACTIVITY_LOG.key);
        assertEquals(Boolean.FALSE, Settings.ACTIVITY_LOG.defaultValue);
        assertFalse("read on each response", Settings.ACTIVITY_LOG.rebootApp);

        ActivityLog.seen(list(status("100", t, t - 60)));
        assertTrue(ActivityLog.isEmpty(context));
        String report = String.join("\n", HookStatus.report());
        assertTrue("the read is reported even with the switch off: " + report, report.contains("activity log"));
    }

    @Test public void eachPersonsLatestTimeIsKeptAndCloseTimesJoinOneStretch() {
        Settings.ACTIVITY_LOG.save(true);
        ActivityLog.seen(list(status("100", t, t - 600), status("300", t - 7200, t - 3600)));
        assertEquals(t + "-" + t, kept("100"));
        assertEquals("the later of active and inactive", (t - 3600) + "-" + (t - 3600), kept("300"));

        ActivityLog.seen(list(status("100", t + 300, t)));
        assertEquals("five minutes on is the same stretch", t + "-" + (t + 300), kept("100"));

        long later = t + 300 + ActivityLog.SESSION_GAP_SECONDS;
        ActivityLog.seen(list(status("100", later, 0)));
        assertEquals(t + "-" + (t + 300) + "," + later + "-" + later, kept("100"));
    }

    @Test public void aListAlreadySeenIsSkipped() {
        Settings.ACTIVITY_LOG.save(true);
        List<Object> statuses = list(status("100", t, 0));
        ActivityLog.seen(statuses);
        assertTrue(prefs().edit().clear().commit());

        ActivityLog.seen(statuses);
        assertTrue("TikTok reads one response once for each person in it", ActivityLog.isEmpty(context));
        ActivityLog.seen(new ArrayList<>(statuses));
        assertEquals(t + "-" + t, kept("100"));
    }

    @Test public void olderTimesYourOwnStatusAndOddItemsChangeNothing() {
        Settings.ACTIVITY_LOG.save(true);
        ActivityLog.seen(list(status("100", t, 0)));
        ActivityLog.seen(list(status("100", t - 100, t - 200)));
        ActivityLog.seen(list(status("100", t, 0)));
        assertEquals(t + "-" + t, kept("100"));

        ActivityLog.seen(list(status(SELF, t, 0), status(null, t, 0), status("", t, 0), status("400", 0, 0),
                "not a status"));
        ActivityLog.seen("not a list");
        ActivityLog.seen(null);
        assertEquals(Collections.singleton("100"), prefs().getAll().keySet());
    }

    @Test public void pausedOrWithoutAContextNothingIsKept() {
        Settings.ACTIVITY_LOG.save(true);
        PausedProcess.set(true);
        ActivityLog.seen(list(status("100", t, 0)));
        assertTrue(ActivityLog.isEmpty(context));
        PausedProcess.set(false);

        Utils.setContext(null);
        try {
            ActivityLog.seen(list(status("100", t, 0)));
        } finally {
            Utils.setContext(context);
        }
        assertTrue(ActivityLog.isEmpty(context));
    }

    @Test public void theLogKeepsItsLimits() {
        long at = t;
        for (int i = 0; i <= ActivityLog.MAX_STRETCHES; i++, at += ActivityLog.SESSION_GAP_SECONDS) {
            ActivityLog.record(context, "100", at);
        }
        List<long[]> stretches = ActivityLog.parse(kept("100"));
        assertEquals(ActivityLog.MAX_STRETCHES, stretches.size());
        assertEquals("the oldest went", t + ActivityLog.SESSION_GAP_SECONDS, stretches.get(0)[0]);

        ActivityLog.clear(context);
        for (int i = 0; i < ActivityLog.MAX_PEOPLE; i++) ActivityLog.record(context, "u" + i, t + i);
        ActivityLog.record(context, "new", t + ActivityLog.MAX_PEOPLE);
        Set<String> people = prefs().getAll().keySet();
        assertEquals(ActivityLog.MAX_PEOPLE, people.size());
        assertFalse("the one active longest ago went", people.contains("u0"));
        assertTrue(people.contains("u1"));
        assertTrue(people.contains("new"));
    }

    @Test public void theLogNamesPeopleNewestFirst() {
        contacts("100", "friend.one", "Friend");
        ActivityLog.record(context, "100", t);
        ActivityLog.record(context, "100", t + 8 * 60);
        ActivityLog.record(context, "300", at(2026, Calendar.NOVEMBER, 30, 18, 0));
        for (int i = 1; i <= ActivityLog.SHOWN_STRETCHES + 2; i++) {
            ActivityLog.record(context, "500", t - 86_400L * 30 + i * 3600L);
        }

        String text = ActivityLog.text(context);
        List<String> lines = Arrays.asList(text.split("\n", -1));
        assertEquals(text, "300", lines.get(0));
        assertFalse(text, lines.get(1).contains(" to "));
        assertEquals(text, "", lines.get(2));
        assertEquals(text, "Friend (@friend.one)", lines.get(3));
        assertTrue(text, lines.get(4).contains(" to "));
        assertEquals(text, "", lines.get(5));
        assertEquals(text, "500", lines.get(6));
        assertEquals("only the newest stretches show: " + text, 7 + ActivityLog.SHOWN_STRETCHES, lines.size());
    }

    @Test public void aStretchShowsItsEndDateOnlyOnAnotherDay() {
        long now = at(2026, Calendar.DECEMBER, 1, 9, 0) * 1000;
        String moment = ActivityLog.stretch(context, new long[]{t, t}, now);
        assertFalse(moment, moment.contains(" to "));
        assertTrue(moment, moment.contains("Nov"));

        // The pattern is the locale's own (Robolectric hands the skeleton back as it is), so only
        // its parts are checked.
        String[] sameDay = ActivityLog.stretch(context, new long[]{t, t + 1800}, now).split(" to ");
        assertEquals(Arrays.toString(sameDay), 2, sameDay.length);
        assertTrue(sameDay[0], sameDay[0].contains("Nov"));
        assertFalse(sameDay[1], sameDay[1].contains("Nov"));

        long nextDay = at(2026, Calendar.DECEMBER, 1, 0, 20);
        String[] overnight = ActivityLog.stretch(context, new long[]{t, nextDay}, now).split(" to ");
        assertTrue(overnight[1], overnight[1].contains("Dec"));

        String lastYear = ActivityLog.stretch(context, new long[]{t - 86_400L * 365, t - 86_400L * 365}, now);
        assertTrue(lastYear, lastYear.contains("2025"));
        assertFalse(moment, moment.contains("2026"));
    }

    @Test public void theRowsShowOnlyWhereTheStatusesWereHooked() {
        try (var controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = controller.get();
            Utils.setContext(activity);

            assertNull(build(activity).findPreference(Settings.ACTIVITY_LOG.key));

            SettingsStatus.activityLogEnabled = true;
            assertTrue(InboxPreferenceCategory.isAvailable());
            PreferenceScreen screen = build(activity);
            Preference toggle = screen.findPreference(Settings.ACTIVITY_LOG.key);
            assertNotNull(toggle);
            assertTrue(toggle instanceof TogglePreference);
            assertEquals("Keep an activity log", String.valueOf(toggle.getTitle()));
            String summary = String.valueOf(toggle.getSummary());
            assertTrue(summary, summary.contains("on this phone only"));
            assertFalse(summary, summary.endsWith(TogglePreference.RESTART_SENTENCE));

            Preference show = screen.findPreference("action_show_activity_log");
            Preference clear = screen.findPreference("action_clear_activity_log");
            assertEquals("Show the activity log", String.valueOf(show.getTitle()));
            assertEquals("Clear the activity log", String.valueOf(clear.getTitle()));

            ShadowToast.reset();
            tap(show);
            assertEquals("The activity log is empty", ShadowToast.getTextOfLatestToast());
            assertNull(ShadowAlertDialog.getLatestAlertDialog());

            ActivityLog.record(activity, "300", t);
            tap(show);
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull(dialog);
            assertTrue(dialog.isShowing());
            TextView message = dialog.findViewById(android.R.id.message);
            assertTrue(String.valueOf(message.getText()), String.valueOf(message.getText()).startsWith("300\n"));
            dialog.dismiss();

            ShadowToast.reset();
            tap(clear);
            assertEquals("Activity log cleared", ShadowToast.getTextOfLatestToast());
            assertTrue(ActivityLog.isEmpty(activity));
            ShadowToast.reset();
            tap(clear);
            assertEquals("The activity log is empty", ShadowToast.getTextOfLatestToast());
        }
    }

    private static void tap(Preference row) {
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static PreferenceScreen build(PreferenceActivity activity) {
        PreferenceScreen screen = activity.getPreferenceManager().createPreferenceScreen(activity);
        new InboxPreferenceCategory(activity, screen);
        return screen;
    }

    private static ActivityStatus status(String uid, long active, long inactive) {
        return new ActivityStatus(uid, active, inactive, Collections.emptyList());
    }

    private static List<Object> list(Object... items) {
        return new ArrayList<>(Arrays.asList(items));
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(ActivityLog.PREFS_NAME, Context.MODE_PRIVATE);
    }

    private String kept(String uid) {
        return prefs().getString(uid, null);
    }

    private void contacts(String uid, String handle, String name) {
        File file = context.getDatabasePath("db_im_contact-" + SELF);
        file.getParentFile().mkdirs();
        try (SQLiteDatabase database = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            database.execSQL("CREATE TABLE IF NOT EXISTS IM_USER_BASE_INFO (UID TEXT, NICK_NAME TEXT, UNIQUE_ID TEXT)");
            database.execSQL("INSERT INTO IM_USER_BASE_INFO VALUES (?, ?, ?)", new Object[]{uid, name, handle});
        }
    }

    /** A Chicago wall-clock time, in seconds. */
    private static long at(int year, int month, int day, int hour, int minute) {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("America/Chicago"));
        calendar.clear();
        calendar.set(year, month, day, hour, minute);
        return calendar.getTimeInMillis() / 1000;
    }
}
