/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.privacy;

import android.content.Context;

import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import app.morphe.extension.tiktok.privacy.AccountCleanupSources.Kind;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Which items the Privacy page's whole-list removals take, by date (#598): everything, the ones
 * older than a day, the ones newer than a day, or the ones from one day to another, both days
 * included. Days are the phone's own, so "older than June 5" means made before June 5 began
 * where you are.
 *
 * <p>Saved as one text setting: empty for everything, else the mode and its days as
 * {@code yyyy-MM-dd}, as in {@code "older 2025-06-05"} or {@code "between 2025-06-05 2025-06-30"}.
 * Text that doesn't read is everything, as before the setting was there.</p>
 */
public final class CleanupRange implements CleanupRunner.Range {
    public enum Mode { EVERYTHING, OLDER, NEWER, BETWEEN }

    public static final CleanupRange EVERYTHING = new CleanupRange(Mode.EVERYTHING, null, null);
    /** Above this a time is in milliseconds rather than seconds: the year 5138 in seconds. */
    private static final long MILLIS_FROM = 100_000_000_000L;

    public final Mode mode;
    /** The day the range is set by, and for {@link Mode#BETWEEN} the first day. */
    public final String from;
    /** The last day of a {@link Mode#BETWEEN} range, else null. */
    public final String to;

    private CleanupRange(Mode mode, String from, String to) {
        this.mode = mode;
        this.from = from;
        this.to = to;
    }

    public static CleanupRange older(String day) {
        return day(day) == null ? EVERYTHING : new CleanupRange(Mode.OLDER, day, null);
    }

    public static CleanupRange newer(String day) {
        return day(day) == null ? EVERYTHING : new CleanupRange(Mode.NEWER, day, null);
    }

    /** The days in either order; the earlier is the first. */
    public static CleanupRange between(String first, String last) {
        if (day(first) == null || day(last) == null) return EVERYTHING;
        return first.compareTo(last) <= 0 ? new CleanupRange(Mode.BETWEEN, first, last)
                : new CleanupRange(Mode.BETWEEN, last, first);
    }

    /** The range the Privacy page has set. */
    public static CleanupRange saved() {
        return parse(Settings.ACCOUNT_CLEANUP_RANGE.get());
    }

    public static CleanupRange parse(String saved) {
        if (saved == null) return EVERYTHING;
        String[] parts = saved.trim().split(" ");
        if (parts.length == 2 && parts[0].equals("older")) return older(parts[1]);
        if (parts.length == 2 && parts[0].equals("newer")) return newer(parts[1]);
        if (parts.length == 3 && parts[0].equals("between")) return between(parts[1], parts[2]);
        return EVERYTHING;
    }

    /** What the setting keeps for this range. */
    public String saveText() {
        switch (mode) {
            case OLDER:
                return "older " + from;
            case NEWER:
                return "newer " + from;
            case BETWEEN:
                return "between " + from + " " + to;
            default:
                return "";
        }
    }

    public boolean everything() {
        return mode == Mode.EVERYTHING;
    }

    /** Whether an item made at {@code time} (seconds, or milliseconds) is one the range takes. */
    @Override
    public boolean covers(long time) {
        return covers(time, TimeZone.getDefault());
    }

    boolean covers(long time, TimeZone zone) {
        if (mode == Mode.EVERYTHING) return true;
        if (time <= 0) return false;
        long seconds = time >= MILLIS_FROM ? time / 1000 : time;
        switch (mode) {
            case OLDER:
                return seconds < start(from, 0, zone);
            case NEWER:
                return seconds >= start(from, 1, zone);
            default:
                return seconds >= start(from, 0, zone) && seconds < start(to, 1, zone);
        }
    }

    /** When {@code day} plus {@code days} begins in {@code zone}, in seconds. */
    static long start(String day, int days, TimeZone zone) {
        int[] parts = day(day);
        if (parts == null) throw new IllegalStateException("not a day: " + day);
        Calendar calendar = Calendar.getInstance(zone, Locale.ROOT);
        calendar.clear();
        calendar.set(parts[0], parts[1] - 1, parts[2], 0, 0, 0);
        calendar.add(Calendar.DAY_OF_MONTH, days);
        return calendar.getTimeInMillis() / 1000;
    }

    /** Year, month and day of a {@code yyyy-MM-dd} day, or null when it isn't one. */
    static int[] day(String day) {
        if (day == null || day.length() != 10) return null;
        for (int index = 0; index < 10; index++) {
            char letter = day.charAt(index);
            boolean dash = index == 4 || index == 7;
            if (dash ? letter != '-' : letter < '0' || letter > '9') return null;
        }
        SimpleDateFormat strict = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        strict.setLenient(false);
        try {
            strict.parse(day);
        } catch (ParseException notADay) {
            return null;
        }
        return new int[]{Integer.parseInt(day.substring(0, 4)), Integer.parseInt(day.substring(5, 7)),
                Integer.parseInt(day.substring(8, 10))};
    }

    /** The day as {@code yyyy-MM-dd}. */
    public static String dayOf(int year, int month, int dayOfMonth) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, dayOfMonth);
    }

    /** The day in the settings' language, as "Jun 5, 2025". */
    static String shown(Context context, String day) {
        int[] parts = day(day);
        if (parts == null) return day;
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(parts[0], parts[1] - 1, parts[2]);
        return DateFormat.getDateInstance(DateFormat.MEDIUM, L10n.shownLocale(context)).format(calendar.getTime());
    }

    /** The range on its own, for the row that sets it. */
    public String label(Context context) {
        switch (mode) {
            case OLDER:
                return L10n.f(context, "Older than %1$s", shown(context, from));
            case NEWER:
                return L10n.f(context, "Newer than %1$s", shown(context, from));
            case BETWEEN:
                return L10n.f(context, "From %1$s to %2$s", shown(context, from), shown(context, to));
            default:
                return L10n.t(context, "Everything");
        }
    }

    /**
     * The line the countdown adds under its first: which items go, and by what. Likes and
     * Favorites go by the video's post date, since their lists don't say when you liked or saved
     * a video. Null for everything.
     */
    String countdownLine(Context context, Kind kind) {
        boolean videos = kind == Kind.LIKES || kind == Kind.FAVORITES;
        switch (mode) {
            case OLDER:
                return videos ? L10n.f(context, "Only videos posted before %1$s", shown(context, from))
                        : L10n.f(context, "Only ones older than %1$s", shown(context, from));
            case NEWER:
                return videos ? L10n.f(context, "Only videos posted after %1$s", shown(context, from))
                        : L10n.f(context, "Only ones newer than %1$s", shown(context, from));
            case BETWEEN:
                return videos ? L10n.f(context, "Only videos posted %1$s to %2$s", shown(context, from), shown(context, to))
                        : L10n.f(context, "Only ones from %1$s to %2$s", shown(context, from), shown(context, to));
            default:
                return null;
        }
    }
}
