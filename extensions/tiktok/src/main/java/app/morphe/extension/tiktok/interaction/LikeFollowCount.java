/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.interaction;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.follow.FollowDiagnostics;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The likes and follows this phone sent TikTok over the last 24 hours, and the wait between
 * one and the next (#619).
 *
 * <p>A like or follow is counted as TikTok's network layer sends it, so a heart, a double tap,
 * a story's heart and a follow from a profile or a LIVE all count, and a like Ghost mode keeps
 * on the phone never goes out and doesn't. Unlikes and unfollows carry type 0 and don't count.
 * Each count is one time on the wall clock in Hushfeed's own file, nothing else: no video, no
 * account. Times older than a day, or ahead of the clock after it was set back, are dropped
 * whenever the file is read. Nothing is kept while the switch is off.
 *
 * <p>The wait is in memory only. A heart or Follow tap that would like or follow, sooner than the
 * chosen seconds after the last one that went through or was sent, is dropped before TikTok's
 * click runs, so the heart doesn't flip and nothing is sent.
 */
public final class LikeFollowCount {
    public static final String PREFS_NAME = "hushfeed_like_follow_counts";
    static final String LIKE = "like";
    static final String FOLLOW = "follow";
    static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** A few days of very heavy liking; past this the oldest go first. */
    static final int KEEP_AT_MOST = 5000;
    private static final String LIKES_KEY = "likes";
    private static final String FOLLOWS_KEY = "follows";
    private static final Object LOCK = new Object();

    /** The wall clock, for tests. */
    static volatile Long nowForTests;
    /** The uptime clock, for tests. */
    static volatile Long uptimeForTests;

    private static List<Long> likes;
    private static List<Long> follows;
    private static long lastActionAt = Long.MIN_VALUE;

    private LikeFollowCount() {
    }

    /**
     * Called for every request TikTok's network layer sends, with its path. Counts a like of a
     * video and a follow, and starts the wait from it. Never throws.
     */
    public static void onRequest(Object request, String path) {
        try {
            String kind = kindOf(path);
            if (kind == null) return;
            // Both off (the default, and a paused Hushfeed): the request isn't read at all.
            if (!counting() && waitMs() <= 0) return;
            // Face to face follows have no type: that path only ever follows.
            boolean faceToFace = path.contains("/f2f/follow/");
            if (!faceToFace && !"1".equals(FollowDiagnostics.requestValue(request, "type"))) return;
            sent(kind);
        } catch (Throwable unreadable) {
            Logger.printException(() -> "Could not count a like or follow", unreadable);
        }
    }

    /** "like", "follow", or null for any other request, by TikTok's own paths. */
    static String kindOf(String path) {
        if (path == null) return null;
        if (path.contains("/commit/item/digg/")) return LIKE;
        if (path.contains("/commit/follow/user/") || path.contains("/f2f/follow/")) return FOLLOW;
        return null;
    }

    /** A like or follow just went out. */
    static void sent(String kind) {
        noteAction();
        if (!counting()) return;
        int liked;
        int followed;
        synchronized (LOCK) {
            load();
            long now = now();
            List<Long> times = LIKE.equals(kind) ? likes : follows;
            times.add(now);
            prune(likes, now);
            prune(follows, now);
            save();
            liked = likes.size();
            followed = follows.size();
        }
        Utils.showToastShort(countMessage(kind, liked, followed, limit(kind)));
    }

    /**
     * What the toast after a like or follow says. With no limit it names both counts; with one
     * it names this kind's count against it, and from nine tenths of it on, how close it is.
     */
    static String countMessage(String kind, int liked, int followed, int limit) {
        boolean like = LIKE.equals(kind);
        int count = like ? liked : followed;
        if (limit <= 0) return L10n.f("Likes today: %1$d, follows: %2$d", liked, followed);
        if (count >= limit) {
            return like ? L10n.f("%1$d of %2$d likes today. Limit reached.", count, limit)
                    : L10n.f("%1$d of %2$d follows today. Limit reached.", count, limit);
        }
        if (count * 10L >= limit * 9L) {
            return like ? L10n.f("%1$d of %2$d likes today. Close to your limit.", count, limit)
                    : L10n.f("%1$d of %2$d follows today. Close to your limit.", count, limit);
        }
        return like ? L10n.f("%1$d of %2$d likes today", count, limit)
                : L10n.f("%1$d of %2$d follows today", count, limit);
    }

    /**
     * Asked by a heart, Follow or double tap that would like or follow. True drops the tap, with
     * a note to wait. Off, or once the wait since the last like or follow is over, false.
     */
    public static boolean tooSoon() {
        long wait = waitMs();
        if (wait <= 0) return false;
        long now = uptime();
        long last;
        synchronized (LOCK) {
            last = lastActionAt;
        }
        if (last == Long.MIN_VALUE || now - last < 0 || now - last >= wait) return false;
        Utils.showToastShort(L10n.t("Wait a moment before your next like or follow"));
        return true;
    }

    /** A tap that likes or follows went through: the wait starts again from it. */
    public static void noteTap() {
        noteAction();
    }

    private static void noteAction() {
        long now = uptime();
        synchronized (LOCK) {
            if (lastActionAt == Long.MIN_VALUE || now > lastActionAt) lastActionAt = now;
        }
    }

    /**
     * The two counts for the diagnostics report, numbers only, or null while the switch is off.
     */
    public static String reportLine() {
        if (!counting()) return null;
        synchronized (LOCK) {
            load();
            long now = now();
            prune(likes, now);
            prune(follows, now);
            return "likes and follows sent in the last 24 hours: " + likes.size() + " likes, "
                    + follows.size() + " follows";
        }
    }

    private static boolean counting() {
        try {
            return Utils.getContext() != null && Settings.COUNT_LIKES_FOLLOWS.get();
        } catch (Throwable unreadable) {
            return false;
        }
    }

    static int limit(String kind) {
        return number((LIKE.equals(kind) ? Settings.DAILY_LIKE_LIMIT : Settings.DAILY_FOLLOW_LIMIT).get());
    }

    static long waitMs() {
        return number(Settings.LIKE_FOLLOW_WAIT.get()) * 1000L;
    }

    private static int number(String value) {
        try {
            return value == null ? 0 : Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException unreadable) {
            return 0;
        }
    }

    /** Keeps the times inside the last day, oldest first, and no more than the cap. */
    static void prune(List<Long> times, long now) {
        for (int index = times.size() - 1; index >= 0; index--) {
            long at = times.get(index);
            if (at > now || now - at >= DAY_MS) times.remove(index);
        }
        while (times.size() > KEEP_AT_MOST) times.remove(0);
    }

    private static void load() {
        if (likes != null) return;
        SharedPreferences preferences = preferences();
        likes = parse(preferences == null ? null : preferences.getString(LIKES_KEY, null));
        follows = parse(preferences == null ? null : preferences.getString(FOLLOWS_KEY, null));
    }

    private static void save() {
        SharedPreferences preferences = preferences();
        if (preferences == null) return;
        preferences.edit().putString(LIKES_KEY, join(likes)).putString(FOLLOWS_KEY, join(follows)).apply();
    }

    static List<Long> parse(String saved) {
        List<Long> times = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return times;
        for (String part : saved.split(",")) {
            try {
                times.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException unreadable) {
                // A damaged entry is one fewer count, not a lost file.
            }
        }
        Collections.sort(times);
        return times;
    }

    private static String join(List<Long> times) {
        StringBuilder out = new StringBuilder();
        for (Long at : times) {
            if (out.length() > 0) out.append(',');
            out.append(at);
        }
        return out.toString();
    }

    private static SharedPreferences preferences() {
        Context context = Utils.getContext();
        return context == null ? null : context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static long now() {
        Long forTests = nowForTests;
        return forTests != null ? forTests : System.currentTimeMillis();
    }

    private static long uptime() {
        Long forTests = uptimeForTests;
        return forTests != null ? forTests : SystemClock.uptimeMillis();
    }

    /** Forgets what this process read and the wait, keeping the saved file, as a restart does. */
    static void forgetForTests() {
        synchronized (LOCK) {
            likes = null;
            follows = null;
            lastActionAt = Long.MIN_VALUE;
        }
    }
}
