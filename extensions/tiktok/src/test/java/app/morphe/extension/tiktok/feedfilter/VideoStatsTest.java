/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.feedfilter;

import static org.junit.Assert.assertEquals;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.Settings;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.AwemeStatistics;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** A video's counts on TikTok, through its getters, and on TikTok Lite, through its fields. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class VideoStatsTest {
    /**
     * TikTok Lite 47.8.2's AwemeStatistics: the counts as fields under these names and no getter,
     * which ART answers with NoSuchMethodError when an extension built against TikTok calls one.
     */
    public static final class LiteStatistics extends AwemeStatistics {
        public long playCount;
        public long diggCount;
        public long commentCount;
        public long collectCount;
        public long shareCount;
        int getterCalls;

        public LiteStatistics(long plays, long likes, long comments, long favorites, long shares) {
            playCount = plays;
            diggCount = likes;
            commentCount = comments;
            collectCount = favorites;
            shareCount = shares;
        }

        private long missing(String name) {
            getterCalls++;
            throw new NoSuchMethodError("No method " + name + "()J in class Lcom/ss/android/ugc/aweme/feed/model/AwemeStatistics;");
        }

        @Override public long getPlayCount() { return missing("getPlayCount"); }
        @Override public long getDiggCount() { return missing("getDiggCount"); }
        @Override public long getCommentCount() { return missing("getCommentCount"); }
        @Override public long getCollectCount() { return missing("getCollectCount"); }
        @Override public long getShareCount() { return missing("getShareCount"); }
    }

    /** TikTok 48.1.3's, read through its getters. */
    private static final class TikTokStatistics extends AwemeStatistics {
        @Override public long getPlayCount() { return 1; }
        @Override public long getDiggCount() { return 2; }
        @Override public long getCommentCount() { return 3; }
        @Override public long getCollectCount() { return 4; }
        @Override public long getShareCount() { return 5; }
    }

    private static Aweme item(AwemeStatistics statistics) {
        return new Aweme() {
            @Override public AwemeStatistics getStatistics() { return statistics; }
        };
    }

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        VideoStats.resetForTests();
    }

    @After public void tearDown() {
        Settings.MAX_VIEWS_PER_LIKE.resetToDefault();
        Settings.MAX_VIEWS_PER_COMMENT.resetToDefault();
        VideoStats.resetForTests();
    }

    @Test public void tiktoksCountsComeFromItsGetters() {
        TikTokStatistics tiktok = new TikTokStatistics();
        assertEquals(1, VideoStats.plays(tiktok));
        assertEquals(2, VideoStats.likes(tiktok));
        assertEquals(3, VideoStats.comments(tiktok));
        assertEquals(4, VideoStats.favorites(tiktok));
        assertEquals(5, VideoStats.shares(tiktok));
        assertEquals(VideoStats.UNREAD, VideoStats.plays(null));
        assertEquals("1-999", FeedCapture.plays(item(tiktok)));
    }

    /** Each missing getter is tried once, then its field is read for that count from then on. */
    @Test public void litesCountsComeFromItsFieldsOnceAGetterIsMissing() {
        LiteStatistics lite = new LiteStatistics(1_000, 20, 30, 40, 50);
        assertEquals(1_000, VideoStats.plays(lite));
        assertEquals(20, VideoStats.likes(lite));
        assertEquals(30, VideoStats.comments(lite));
        assertEquals(40, VideoStats.favorites(lite));
        assertEquals(50, VideoStats.shares(lite));
        assertEquals(5, lite.getterCalls);
        LiteStatistics next = new LiteStatistics(7, 8, 9, 10, 11);
        assertEquals(7, VideoStats.plays(next));
        assertEquals(11, VideoStats.shares(next));
        assertEquals("a missing getter was called again", 0, next.getterCalls);

        // Neither the getter nor a field: unread, which no rule holds against the video.
        assertEquals(VideoStats.UNREAD, VideoStats.plays(new AwemeStatistics() {
            @Override public long getPlayCount() { throw new NoSuchMethodError("getPlayCount"); }
        }));
    }

    /** Views per like and per comment, and the capture's view band, read Lite's fields too. */
    @Test public void viewsPerLikeAndTheCapturesBandReadLitesFields() {
        Settings.MAX_VIEWS_PER_LIKE.save(10);
        Settings.MAX_VIEWS_PER_COMMENT.save(50);
        Aweme lite = item(new LiteStatistics(1_000, 10, 100, 0, 0));
        // 100 views per like against at most 10, and 10 per comment within 50.
        assertEquals(9.0, AdvancedFeedRules.QualityFilter.distance(lite), 1e-9);
        assertEquals("1K+", FeedCapture.plays(lite));
        assertEquals("-", FeedCapture.plays(item(new AwemeStatistics() {
            @Override public long getPlayCount() { throw new NoSuchMethodError("getPlayCount"); }
        })));
    }
}
