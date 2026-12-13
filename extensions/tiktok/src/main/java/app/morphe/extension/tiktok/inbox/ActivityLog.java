/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.inbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.format.DateFormat;

import androidx.annotation.Nullable;

import com.ss.android.ugc.aweme.im.activestatus.api.model.ActivityStatus;

import java.io.File;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Activity status log (#594): when TikTok showed people as active, kept on this phone only.
 *
 * <p>TikTok's inbox and chats fetch the activity status of the people in them, the same status
 * that puts the green dot and "Active 5m ago" on a row. Each one carries the person's ID, when they
 * were last active and when they last left TikTok, both in seconds. The patch hands every list of
 * them to {@link #seen} as TikTok reads it, and with the switch on the latest of the two times goes
 * into this log. Times less than {@link #SESSION_GAP_SECONDS} apart join one stretch ("3:01 PM to
 * 3:25 PM"), so a person who stays on adds one line, not one a minute.</p>
 *
 * <p>Nothing is fetched for the log: it only sees what TikTok fetched for its own screens, which
 * TikTok sends only for people who share their activity status with you. Nothing leaves the
 * phone. The log is a preferences file of its own, one entry per person (their ID, then each
 * stretch as start-end seconds), with at most {@link #MAX_STRETCHES} stretches each and
 * {@link #MAX_PEOPLE} people.</p>
 */
public final class ActivityLog {
    public static final String PREFS_NAME = "hushfeed_activity_log";
    private static final String HOOK_FAMILY = "activity log";
    /** Two times closer than this are one stretch of being on TikTok. */
    static final long SESSION_GAP_SECONDS = 10L * 60;
    /** The most stretches kept for one person; the oldest go first. */
    static final int MAX_STRETCHES = 50;
    /** The most people kept; the one active longest ago goes first. */
    static final int MAX_PEOPLE = 500;
    /** Stretches the log shows for each person, newest first. */
    static final int SHOWN_STRETCHES = 10;

    /**
     * The last list handed over. TikTok reads the same response's list once for each person it
     * asked about, so a list already seen is skipped.
     */
    private static WeakReference<Object> lastList = new WeakReference<>(null);

    private ActivityLog() {
    }

    /** A list of TikTok's activity statuses, as TikTok reads it from a response. */
    public static void seen(@Nullable Object statuses) {
        HookStatus.bound(HOOK_FAMILY, "activity statuses");
        if (!(statuses instanceof List)) return;
        Context context = Utils.getContext();
        if (context == null || !Settings.ACTIVITY_LOG.get()) return;
        synchronized (ActivityLog.class) {
            if (lastList.get() == statuses) return;
            lastList = new WeakReference<>(statuses);
        }
        String self = SignedInUser.id();
        for (Object item : new ArrayList<>((List<?>) statuses)) {
            if (!(item instanceof ActivityStatus)) continue;
            ActivityStatus status = (ActivityStatus) item;
            if (status.userID == null || status.userID.equals(self)) continue;
            record(context, status.userID, Math.max(status.activeTime, status.inactiveTime));
        }
    }

    /** Adds a time {@code uid} was on TikTok, in seconds. Older or repeated times change nothing. */
    static synchronized void record(Context context, String uid, long seconds) {
        if (uid.isEmpty() || seconds <= 0) return;
        SharedPreferences preferences = preferences(context);
        List<long[]> stretches = parse(preferences.getString(uid, null));
        long[] last = stretches.isEmpty() ? null : stretches.get(stretches.size() - 1);
        if (last != null && seconds <= last[1]) return;
        if (last != null && seconds - last[1] < SESSION_GAP_SECONDS) {
            last[1] = seconds;
        } else {
            stretches.add(new long[]{seconds, seconds});
        }
        while (stretches.size() > MAX_STRETCHES) stretches.remove(0);
        SharedPreferences.Editor editor = preferences.edit();
        if (last == null) dropOldest(preferences, editor);
        editor.putString(uid, join(stretches)).apply();
    }

    /** Makes room for one more person: past {@link #MAX_PEOPLE}, the one active longest ago goes. */
    private static void dropOldest(SharedPreferences preferences, SharedPreferences.Editor editor) {
        Map<String, ?> all = preferences.getAll();
        if (all.size() < MAX_PEOPLE) return;
        String oldest = null;
        long oldestEnd = Long.MAX_VALUE;
        for (Map.Entry<String, ?> entry : all.entrySet()) {
            long end = latest(parse(entry.getValue() instanceof String ? (String) entry.getValue() : null));
            if (end < oldestEnd) {
                oldestEnd = end;
                oldest = entry.getKey();
            }
        }
        if (oldest != null) editor.remove(oldest);
    }

    public static boolean isEmpty(Context context) {
        return preferences(context).getAll().isEmpty();
    }

    public static void clear(Context context) {
        synchronized (ActivityLog.class) {
            preferences(context).edit().clear().apply();
            lastList = new WeakReference<>(null);
        }
    }

    /** The log as text, people active most recently first, each with their latest stretches. */
    public static String text(Context context) {
        Map<String, List<long[]>> people = new HashMap<>();
        for (Map.Entry<String, ?> entry : preferences(context).getAll().entrySet()) {
            List<long[]> stretches = parse(entry.getValue() instanceof String ? (String) entry.getValue() : null);
            if (!stretches.isEmpty()) people.put(entry.getKey(), stretches);
        }
        List<String> order = new ArrayList<>(people.keySet());
        Collections.sort(order, (a, b) -> Long.compare(latest(people.get(b)), latest(people.get(a))));
        Map<String, String> names = names(context, order);
        long now = System.currentTimeMillis();
        StringBuilder text = new StringBuilder();
        for (String uid : order) {
            if (text.length() > 0) text.append("\n\n");
            String name = names.get(uid);
            text.append(name == null ? uid : name);
            List<long[]> stretches = people.get(uid);
            for (int i = stretches.size() - 1, shown = 0; i >= 0 && shown < SHOWN_STRETCHES; i--, shown++) {
                text.append('\n').append(stretch(context, stretches.get(i), now));
            }
        }
        return text.toString();
    }

    /** One stretch: its day and time, and its end time when it lasted. */
    static String stretch(Context context, long[] stretch, long nowMillis) {
        String start = moment(context, stretch[0] * 1000, nowMillis, true);
        if (stretch[1] == stretch[0]) return start;
        boolean sameDay = day(stretch[0] * 1000).equals(day(stretch[1] * 1000));
        String end = moment(context, stretch[1] * 1000, nowMillis, !sameDay);
        return L10n.f(context, "%1$s to %2$s", start, end);
    }

    private static String moment(Context context, long millis, long nowMillis, boolean withDate) {
        Locale locale = context.getResources().getConfiguration().locale;
        TimeZone zone = TimeZone.getDefault();
        Calendar then = Calendar.getInstance(zone, locale);
        then.setTimeInMillis(millis);
        Calendar now = Calendar.getInstance(zone, locale);
        now.setTimeInMillis(nowMillis);
        String date = !withDate ? "" : then.get(Calendar.YEAR) == now.get(Calendar.YEAR) ? "MMMd" : "yMMMd";
        String time = DateFormat.is24HourFormat(context) ? "Hm" : "hm";
        SimpleDateFormat format = new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, date + time), locale);
        format.setTimeZone(zone);
        return format.format(new Date(millis));
    }

    private static String day(long millis) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(millis);
        return calendar.get(Calendar.YEAR) + "-" + calendar.get(Calendar.DAY_OF_YEAR);
    }

    /**
     * Each person's name and @handle from TikTok's own contact list on this phone, for the people
     * it has. Anyone it doesn't have shows as their ID.
     */
    private static Map<String, String> names(Context context, List<String> uids) {
        Map<String, String> names = new HashMap<>();
        String self = SignedInUser.id();
        if (uids.isEmpty() || self == null || self.isEmpty()) return names;
        File file = context.getDatabasePath("db_im_contact-" + self);
        if (!file.isFile()) return names;
        StringBuilder marks = new StringBuilder();
        for (int i = 0; i < uids.size(); i++) marks.append(i == 0 ? "?" : ",?");
        SQLiteDatabase database = null;
        try {
            database = SQLiteDatabase.openDatabase(file.getPath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            try (Cursor row = database.rawQuery("SELECT UID, NICK_NAME, UNIQUE_ID FROM IM_USER_BASE_INFO "
                    + "WHERE UID IN (" + marks + ")", uids.toArray(new String[0]))) {
                while (row.moveToNext()) {
                    String nick = row.getString(1);
                    String handle = row.getString(2);
                    boolean hasNick = nick != null && !nick.isEmpty();
                    boolean hasHandle = handle != null && !handle.isEmpty();
                    if (!hasNick && !hasHandle) continue;
                    names.put(row.getString(0), hasNick && hasHandle ? nick + " (@" + handle + ")"
                            : hasNick ? nick : "@" + handle);
                }
            }
        } catch (RuntimeException unreadable) {
            Logger.printInfo(() -> "Activity log: contacts unreadable", unreadable);
        } finally {
            if (database != null) database.close();
        }
        return names;
    }

    private static long latest(List<long[]> stretches) {
        return stretches.isEmpty() ? 0 : stretches.get(stretches.size() - 1)[1];
    }

    static List<long[]> parse(@Nullable String kept) {
        List<long[]> stretches = new ArrayList<>();
        if (kept == null || kept.isEmpty()) return stretches;
        for (String part : kept.split(",")) {
            int dash = part.indexOf('-');
            if (dash <= 0) continue;
            try {
                long start = Long.parseLong(part.substring(0, dash));
                long end = Long.parseLong(part.substring(dash + 1));
                if (start > 0 && end >= start) stretches.add(new long[]{start, end});
            } catch (NumberFormatException damaged) {
                Logger.printInfo(() -> "Activity log: skipped a damaged entry");
            }
        }
        return stretches;
    }

    private static String join(List<long[]> stretches) {
        StringBuilder text = new StringBuilder();
        for (long[] stretch : stretches) {
            if (text.length() > 0) text.append(',');
            text.append(stretch[0]).append('-').append(stretch[1]);
        }
        return text.toString();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
