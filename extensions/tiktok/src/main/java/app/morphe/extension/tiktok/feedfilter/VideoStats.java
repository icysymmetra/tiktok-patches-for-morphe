/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feedfilter;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import com.ss.android.ugc.aweme.feed.model.AwemeStatistics;

/**
 * A video's counts out of its {@link AwemeStatistics}, on TikTok and on TikTok Lite.
 *
 * <p>TikTok 48.1.3 reads them through getters. Lite 47.8.2's AwemeStatistics keeps the same counts
 * only as fields ({@code playCount}, {@code diggCount}, {@code commentCount},
 * {@code collectCount}, {@code shareCount}) and has none of the getters, so calling one there
 * throws NoSuchMethodError, an Error the filters' guards let through, and the whole list then went
 * unfiltered. Once a getter is found missing, that count is read from its field instead.
 */
public final class VideoStats {
    /** A count that neither the getter nor the field gave. */
    public static final long UNREAD = Long.MIN_VALUE;

    static final int PLAYS = 0;
    static final int LIKES = 1;
    static final int COMMENTS = 2;
    static final int FAVORITES = 3;
    static final int SHARES = 4;

    private static final String[] FIELDS = {"playCount", "diggCount", "commentCount", "collectCount", "shareCount"};

    /** One bit per count whose getter this build lacks. A lost update only costs one more caught error. */
    private static volatile int missing;

    private VideoStats() {}

    public static long plays(AwemeStatistics statistics) {
        return count(statistics, PLAYS);
    }

    public static long likes(AwemeStatistics statistics) {
        return count(statistics, LIKES);
    }

    public static long comments(AwemeStatistics statistics) {
        return count(statistics, COMMENTS);
    }

    public static long favorites(AwemeStatistics statistics) {
        return count(statistics, FAVORITES);
    }

    public static long shares(AwemeStatistics statistics) {
        return count(statistics, SHARES);
    }

    static long count(AwemeStatistics statistics, int which) {
        if (statistics == null) return UNREAD;
        int bit = 1 << which;
        if ((missing & bit) == 0) {
            try {
                return getter(statistics, which);
            } catch (NoSuchMethodError lite) {
                missing |= bit;
                Logger.printDebug(() -> "Video counts: this build's AwemeStatistics has no getter for "
                        + FIELDS[which] + ", so its field is read instead");
            }
        }
        Object value = Reflect.readField(statistics, FIELDS[which]);
        return value instanceof Number ? ((Number) value).longValue() : UNREAD;
    }

    private static long getter(AwemeStatistics statistics, int which) {
        switch (which) {
            case PLAYS: return statistics.getPlayCount();
            case LIKES: return statistics.getDiggCount();
            case COMMENTS: return statistics.getCommentCount();
            case FAVORITES: return statistics.getCollectCount();
            default: return statistics.getShareCount();
        }
    }

    static void resetForTests() {
        missing = 0;
    }
}
