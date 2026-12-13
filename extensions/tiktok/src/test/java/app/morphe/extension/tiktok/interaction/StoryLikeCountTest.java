package app.morphe.extension.tiktok.interaction;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.AwemeStatistics;
import com.ss.android.ugc.aweme.feed.model.VideoItemParams;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.shared.settings.preference.LogBufferManager;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Show likes on stories (#586): the story like button's bind puts the story's like count under
 * the heart, a like of your own moves it on the next frame, and nothing shows with the switch
 * off or without a count.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class StoryLikeCountTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    public static final class Stats extends AwemeStatistics {
        long likes;

        Stats(long likes) { this.likes = likes; }

        @Override public long getDiggCount() { return likes; }
    }

    /** A story as the bind's VideoItemParams hands it over. */
    public static final class Story extends Aweme {
        final Stats stats;
        final String aid;
        /** 1 once you've liked it, as TikTok's like sets it. */
        int userDigg;

        Story(Stats stats) { this(stats, null); }

        Story(Stats stats, String aid) {
            this.stats = stats;
            this.aid = aid;
        }

        @Override public AwemeStatistics getStatistics() { return stats; }

        @Override public String getAid() { return aid; }

        public int getUserDigg() { return userDigg; }
    }

    /** Stands in for the like button component: its view comes from the real-named getter. */
    public static final class LikeButton {
        View contentView;

        public View getContentView() { return contentView; }
    }

    private ActivityController<Activity> controller;
    private LinearLayout column;
    private FrameLayout heart;
    private LikeButton button;
    private Locale locale;
    /** Each request the fallback sent: its path, then its query. */
    private final List<String> paths = new ArrayList<>();
    private final List<Map<String, String>> asked = new ArrayList<>();
    private volatile String reply;
    private volatile Exception failure;
    private boolean previousDebug;
    private String previousFilters;

    @Before public void setUp() {
        locale = Locale.getDefault();
        Locale.setDefault(Locale.US);
        previousDebug = BaseSettings.DEBUG.get();
        previousFilters = BaseSettings.DEBUG_LOG_FILTERS.get();
        StoryLikeCount.sourceForTests = (path, query) -> {
            synchronized (asked) {
                paths.add(path);
                asked.add(new LinkedHashMap<>(query));
            }
            if (failure != null) throw failure;
            return reply;
        };
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        Activity activity = controller.get();
        // The story_video_digg layout: a vertical column whose one child is the heart's 44dp frame.
        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        heart = new FrameLayout(activity);
        LinearLayout.LayoutParams frame = new LinearLayout.LayoutParams(132, 132);
        frame.gravity = Gravity.END;
        column.addView(heart, frame);
        FrameLayout slot = new FrameLayout(activity);
        slot.addView(column);
        activity.setContentView(slot);
        button = new LikeButton();
        button.contentView = slot;
    }

    @After public void tearDown() throws Exception {
        PausedProcess.set(false);
        Utils.awaitBackgroundTasksForTests();
        controller.close();
        Locale.setDefault(locale);
        StoryLikeCount.sourceForTests = null;
        StoryLikeCount.resetForTests();
        Settings.STORY_LIKE_COUNT.resetToDefault();
        Settings.SHOW_EXACT_COUNTS.resetToDefault();
        LogBufferManager.clearLogBuffer();
        BaseSettings.DEBUG_LOG_FILTERS.save(previousFilters);
        BaseSettings.DEBUG.save(previousDebug);
    }

    private TextView label() {
        return column.findViewWithTag(StoryLikeCount.TAG);
    }

    private void frame() {
        controller.get().getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw();
    }

    /** Lets a request run and its answer reach the main thread. */
    private void settle() throws Exception {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Utils.awaitBackgroundTasksForTests();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private int requests() {
        synchronized (asked) {
            return asked.size();
        }
    }

    /** TikTok's one-post reply for a story, with its like count. */
    private static String reply(long likes) {
        return "{\"status_code\":0,\"aweme_detail\":{\"aweme_id\":\"7001\",\"aweme_type\":61,"
                + "\"statistics\":{\"aweme_id\":\"7001\",\"comment_count\":0,\"digg_count\":" + likes
                + ",\"play_count\":0}}}";
    }

    @Test public void anEmptyCountComesFromThePostReplyAskedOncePerStory() throws Exception {
        Settings.STORY_LIKE_COUNT.save(true);
        reply = reply(57);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7001")));
        settle();

        assertEquals("one request for the story", 1, requests());
        assertEquals(StoryLikeCount.DETAIL_PATH, paths.get(0));
        assertEquals("7001", asked.get(0).get("aweme_id"));
        TextView label = label();
        assertNotNull("no count under the heart", label);
        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals("57", label.getText().toString());

        // Frames, and the same story bound again (TikTok rebinds a cell), ask nothing more.
        frame();
        frame();
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7001")));
        frame();
        settle();
        assertEquals("one request per story", 1, requests());
        assertEquals("57", label.getText().toString());

        // The next story gets its own one request.
        reply = reply(12_345);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7002")));
        settle();
        assertEquals(2, requests());
        assertEquals("7002", asked.get(1).get("aweme_id"));
        assertEquals("12.3K", label.getText().toString());
    }

    @Test public void yourLikeAddsOneToThePostReplysCount() throws Exception {
        Settings.STORY_LIKE_COUNT.save(true);
        reply = reply(57);
        Stats stats = new Stats(0);
        Story story = new Story(stats, "7001");
        StoryLikeCount.onBound(button, new VideoItemParams(story));
        settle();
        assertEquals("57", label().getText().toString());

        // TikTok's like sets the heart and writes the story's own empty count up to 1.
        story.userDigg = 1;
        stats.likes = 1;
        frame();
        assertEquals("58", label().getText().toString());

        // And an unlike takes it back.
        story.userDigg = 0;
        stats.likes = 0;
        frame();
        assertEquals("57", label().getText().toString());
        assertEquals("liking asks nothing more", 1, requests());
    }

    @Test public void aLikeYouHadBeforeTheReplyIsNotCountedTwice() throws Exception {
        Settings.STORY_LIKE_COUNT.save(true);
        reply = reply(57);
        Story story = new Story(new Stats(0), "7001");
        story.userDigg = 1;
        StoryLikeCount.onBound(button, new VideoItemParams(story));
        settle();
        assertEquals("the reply already holds your like", "57", label().getText().toString());

        story.userDigg = 0;
        frame();
        assertEquals("56", label().getText().toString());
    }

    @Test public void aStoryWithItsOwnCountAsksNothing() throws Exception {
        Settings.STORY_LIKE_COUNT.save(true);
        reply = reply(57);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(41), "7001")));
        frame();
        settle();
        assertEquals(0, requests());
        assertEquals("41", label().getText().toString());
    }

    @Test public void nothingIsAskedWithTheSwitchOffOrHushfeedPaused() throws Exception {
        reply = reply(57);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7001")));
        settle();
        assertEquals("switch off", 0, requests());
        assertNull(label());

        // A label left from when the switch was on asks nothing once it's off.
        Settings.STORY_LIKE_COUNT.save(true);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(5), "7002")));
        Settings.STORY_LIKE_COUNT.save(false);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7003")));
        frame();
        settle();
        assertEquals("switch turned off", 0, requests());
        assertEquals(View.GONE, label().getVisibility());

        Settings.STORY_LIKE_COUNT.save(true);
        PausedProcess.set(true);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7004")));
        frame();
        settle();
        assertEquals("Metra paused", 0, requests());
        assertEquals(View.GONE, label().getVisibility());
    }

    @Test public void aReplyWithoutACountShowsTheStorysOwnAndIsNotAskedAgain() throws Exception {
        Settings.STORY_LIKE_COUNT.save(true);
        reply = "{\"status_code\":0,\"aweme_detail\":{\"aweme_id\":\"7001\",\"statistics\":{\"digg_count\":0}}}";
        Stats stats = new Stats(0);
        Story story = new Story(stats, "7001");
        StoryLikeCount.onBound(button, new VideoItemParams(story));
        settle();
        assertEquals(View.GONE, label().getVisibility());

        story.userDigg = 1;
        stats.likes = 1;
        frame();
        assertEquals("your like still shows", "1", label().getText().toString());

        failure = new java.io.IOException("offline");
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7002")));
        settle();
        assertEquals(View.GONE, label().getVisibility());
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7002")));
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7001")));
        frame();
        settle();
        assertEquals("a failed or empty reply isn't asked for again", 2, requests());
    }

    @Test public void logDiagnosticsSaysWhereTheCountCameFromWithoutIds() throws Exception {
        BaseSettings.DEBUG.save(true);
        BaseSettings.DEBUG_LOG_FILTERS.save("all");
        LogBufferManager.clearLogBuffer();
        Settings.STORY_LIKE_COUNT.save(true);
        reply = reply(57);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0), "7001")));
        settle();
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(41), "7002")));
        frame();
        frame();
        settle();

        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("story like count from post detail: 57"));
        assertTrue(report, report.contains("story like count from story: 41"));
        assertEquals("one line a story, not one a frame", report.indexOf("from story: 41"),
                report.lastIndexOf("from story: 41"));
        assertFalse("a story id left the phone: " + report, report.contains("7001"));
        assertFalse("a story id left the phone: " + report, report.contains("7002"));
    }

    @Test public void offByDefaultAndAddsNothing() {
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(41))));
        assertEquals(1, column.getChildCount());
        assertNull(label());
    }

    @Test public void theCountGoesUnderTheHeartAndALikeMovesIt() {
        Settings.STORY_LIKE_COUNT.save(true);
        Stats stats = new Stats(41);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(stats)));

        TextView label = label();
        assertNotNull("no count under the heart", label);
        assertSame(label, column.getChildAt(1));
        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals("41", label.getText().toString());
        assertEquals(132, label.getMinWidth());
        assertEquals(Gravity.END, ((LinearLayout.LayoutParams) label.getLayoutParams()).gravity);

        // TikTok's like adds one to the story's statistics; the next frame shows it.
        stats.likes = 42;
        frame();
        assertEquals("42", label.getText().toString());
    }

    /**
     * #586 on 48.0.4: the count sat in the view tree under the heart but drew nothing. The story's
     * like slot is a fixed 48dp around the 44dp heart frame, whose 28dp icon is centered, so the
     * count only had the frame's last few pixels, and its pre-draw listener took the place of
     * TextView's own, which a scrolling one-line text needs to come into view. Here the slot is
     * laid out the way 48.1.3 lays it out, and the count has to put white pixels under the icon,
     * inside the slot.
     */
    @Test public void theCountDrawsUnderTheIconInsideTheStorysFixedSlot() {
        Settings.STORY_LIKE_COUNT.save(true);
        Activity activity = controller.get();
        float density = activity.getResources().getDisplayMetrics().density;
        int slotWidth = Math.round(44 * density);
        int slotHeight = Math.round(48 * density);
        int iconSize = Math.round(28 * density);
        // story_video_digg in a story's bottom bar: the 48dp slot, the column, the 44dp heart
        // frame and its 28dp icon in the middle.
        FrameLayout slot = new FrameLayout(activity);
        LinearLayout storyColumn = new LinearLayout(activity);
        storyColumn.setOrientation(LinearLayout.VERTICAL);
        storyColumn.setClipChildren(false);
        FrameLayout storyHeart = new FrameLayout(activity);
        storyHeart.setClipChildren(false);
        storyHeart.addView(new View(activity), new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
        LinearLayout.LayoutParams frame = new LinearLayout.LayoutParams(slotWidth, slotWidth);
        frame.gravity = Gravity.END;
        storyColumn.addView(storyHeart, frame);
        slot.addView(storyColumn, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        FrameLayout bar = new FrameLayout(activity);
        bar.setBackgroundColor(Color.BLACK);
        bar.addView(slot, new FrameLayout.LayoutParams(slotWidth, slotHeight));
        activity.setContentView(bar);
        button.contentView = slot;

        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(19))));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        TextView label = slot.findViewWithTag(StoryLikeCount.TAG);
        assertNotNull("no count under the heart", label);
        assertEquals("19", label.getText().toString());
        bar.measure(View.MeasureSpec.makeMeasureSpec(slotWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(slotHeight, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, slotWidth, slotHeight);
        frame();

        Bitmap drawn = Bitmap.createBitmap(slotWidth, slotHeight, Bitmap.Config.ARGB_8888);
        bar.draw(new Canvas(drawn));
        int iconBottom = (slotWidth + iconSize) / 2;
        int under = 0;
        int over = 0;
        for (int y = 0; y < slotHeight; y++) {
            for (int x = 0; x < slotWidth; x++) {
                int pixel = drawn.getPixel(x, y);
                if (Color.red(pixel) < 200 || Color.green(pixel) < 200 || Color.blue(pixel) < 200) continue;
                if (y >= iconBottom) under++;
                else over++;
            }
        }
        assertTrue("the count draws nothing in the slot under the icon", under > 0);
        assertEquals("the count reaches up over the icon", 0, over);

        assertEquals("starts right under the icon", -(slotWidth - iconSize) / 2,
                ((LinearLayout.LayoutParams) label.getLayoutParams()).topMargin);
        assertEquals(iconBottom, label.getTop());
        assertTrue("the count leaves the slot", label.getBottom() <= slotHeight);
        assertEquals(Color.WHITE, label.getCurrentTextColor());
        assertEquals(StoryLikeCount.Label.SHADOW_COLOR, label.getShadowColor());
        assertEquals(StoryLikeCount.Label.SHADOW_RADIUS, label.getShadowRadius(), 0f);
        assertEquals(StoryLikeCount.Label.SHADOW_DY, label.getShadowDy(), 0f);
        assertEquals(Gravity.TOP, label.getGravity() & Gravity.VERTICAL_GRAVITY_MASK);
    }

    @Test public void theGapUnderTheIconComesFromTheFrameAndIconSizes() {
        Activity activity = controller.get();
        FrameLayout frame = new FrameLayout(activity);
        frame.setLayoutParams(new LinearLayout.LayoutParams(44, 44));
        assertEquals("no icon", -1, StoryLikeCount.Label.gapUnderIcon(frame));
        View icon = new View(activity);
        frame.addView(icon, new FrameLayout.LayoutParams(28, 28, Gravity.CENTER));
        assertEquals(8, StoryLikeCount.Label.gapUnderIcon(frame));
        icon.setLayoutParams(new FrameLayout.LayoutParams(28, 28, Gravity.BOTTOM));
        assertEquals(0, StoryLikeCount.Label.gapUnderIcon(frame));
        FrameLayout.LayoutParams top = new FrameLayout.LayoutParams(28, 28, Gravity.TOP);
        top.topMargin = 4;
        icon.setLayoutParams(top);
        assertEquals(12, StoryLikeCount.Label.gapUnderIcon(frame));
        icon.setLayoutParams(new FrameLayout.LayoutParams(28, FrameLayout.LayoutParams.MATCH_PARENT));
        assertEquals("an icon with no fixed size", -1, StoryLikeCount.Label.gapUnderIcon(frame));
        assertEquals(-1, StoryLikeCount.Label.gapUnderIcon(icon));
        assertEquals(-1, StoryLikeCount.Label.gapUnderIcon(null));
    }

    @Test public void eachStoryGetsItsOwnCountAndNoCountShowsNothing() {
        Settings.STORY_LIKE_COUNT.save(true);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(12_345))));
        TextView label = label();
        assertEquals("12.3K", label.getText().toString());

        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(0))));
        assertSame("the label is reused on a rebind", label, label());
        assertEquals(2, column.getChildCount());
        assertEquals(View.GONE, label.getVisibility());

        StoryLikeCount.onBound(button, new VideoItemParams(new Story(null)));
        assertEquals(View.GONE, label.getVisibility());

        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(7))));
        assertEquals(View.VISIBLE, label.getVisibility());
        assertEquals("7", label.getText().toString());
    }

    @Test public void turningTheSwitchOffHidesTheCountOnTheNextFrame() {
        Settings.STORY_LIKE_COUNT.save(true);
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(5))));
        TextView label = label();
        assertEquals(View.VISIBLE, label.getVisibility());

        Settings.STORY_LIKE_COUNT.save(false);
        frame();
        assertEquals(View.GONE, label.getVisibility());
    }

    @Test public void aBindBeforeTheViewExistsLooksAgainAfterIt() {
        Settings.STORY_LIKE_COUNT.save(true);
        View view = button.contentView;
        button.contentView = null;
        StoryLikeCount.onBound(button, new VideoItemParams(new Story(new Stats(3))));
        assertNull(label());

        button.contentView = view;
        Shadows.shadowOf(controller.get().getMainLooper()).idle();
        assertNotNull("no count after the view was made", label());
        assertEquals("3", label().getText().toString());
    }

    @Test public void countsReadTheWayTikTokWritesThem() {
        assertEquals("9999", StoryLikeCount.format(9_999));
        assertEquals("10K", StoryLikeCount.format(10_000));
        assertEquals("12.3K", StoryLikeCount.format(12_399));
        assertEquals("999.9K", StoryLikeCount.format(999_999));
        assertEquals("1.2M", StoryLikeCount.format(1_250_000));
        assertEquals("3B", StoryLikeCount.format(3_000_000_000L));
        assertEquals("1500B", StoryLikeCount.format(1_500_000_000_000L));

        Settings.SHOW_EXACT_COUNTS.save(true);
        assertEquals("12,399", StoryLikeCount.format(12_399));
    }

    @Test public void theColumnIsFoundUnderTheComponentView() {
        assertSame(column, StoryLikeCount.column(button.contentView));
        assertSame(column, StoryLikeCount.column(column));
        assertNull(StoryLikeCount.column(heart));
    }
}
