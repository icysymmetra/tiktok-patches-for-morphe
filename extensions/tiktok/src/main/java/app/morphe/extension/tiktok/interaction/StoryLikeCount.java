/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.interaction;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.AwemeStatistics;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.comment.AccountCountry;
import app.morphe.extension.tiktok.feed.ExactCounts;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Show likes on stories (#586). The like button on someone else's story is a slot component of
 * its own, a vertical column that holds only the heart, and TikTok shows no count there. Its bind
 * hands over the story's VideoItemParams, and a story carries the same statistics a feed video
 * does, so the bind puts the like count under the heart.
 *
 * <p>Someone else's story usually comes with its like count empty. For one of those the story's
 * post is read once from {@link #DETAIL_PATH}, the one-post GET TikTok opens a shared link with
 * (DetailApi$IDetailApi.queryAweme in 48.1.3), and its {@code statistics.digg_count} is shown.
 * That GET carries only the post id and where the request came from. A story view is a separate
 * request TikTok makes itself: the story view report POST ({@code /tiktok/story/view/report/v1})
 * and the play report on {@code /aweme/v1/aweme/stats/}, the two Ghost mode holds back (#39).
 * TikTok's own story preloader reads stories by id from the same detail service before they're
 * shown. Nothing here sends either report.
 *
 * <p>Each story is read at most once for as long as its screen lives, off the main thread, and
 * only while the switch is on (a paused Hushfeed answers it off). The label reads the count again
 * before each frame. That's how your own like shows up: TikTok's like sets the story's liked state
 * and adds one to its own count, and the next frame writes the new number. A post count read
 * before your like gets one added for it, and one read with your like in it loses one on an unlike.
 */
public final class StoryLikeCount {
    static final String TAG = "morphe_story_like_count";
    private static final String FAMILY = "story controls";
    /** How far below the component's view the heart's column may sit. */
    private static final int MAX_DEPTH = 3;
    private static final long THOUSAND = 1_000L;
    private static final String[] UNITS = {"K", "M", "B"};
    /** TikTok's one-post reply, the same read DramaEpisodes saves a post from. */
    static final String DETAIL_PATH = "/aweme/v1/aweme/detail/";
    /** Where a story's count came from, for Log diagnostics. */
    static final String FROM_STORY = "story";
    static final String FROM_DETAIL = "post detail";
    /** Stories remembered per screen. A long run of stories stays well under it. */
    private static final int MAX_STORIES = 500;

    /** A signed GET to TikTok's API. Tests stand in for it. */
    interface Source {
        String get(String path, Map<String, String> query) throws Exception;
    }

    static volatile Source sourceForTests;

    /** Each screen's stories by id. Main thread only; a screen's stories go with it. */
    private static final Map<Context, Map<String, Count>> COUNTS = new WeakHashMap<>();

    private StoryLikeCount() {}

    /** What's known about one story's count. Main thread only. */
    static final class Count {
        final String source;
        /** Whether you had liked the story when its post was asked for. */
        final boolean likedWhenAsked;
        /** The post's count once its reply is in, or -1 until then and when it had none. */
        long fetched = -1;

        Count(String source, boolean likedWhenAsked) {
            this.source = source;
            this.likedWhenAsked = likedWhenAsked;
        }
    }

    static void resetForTests() {
        COUNTS.clear();
    }

    /** The story like button's bind, called first with the component and its VideoItemParams. */
    public static void onBound(Object component, Object params) {
        HookStatus.bound(FAMILY, "story like button");
        Object story = Reflect.invoke(params, "getAweme");
        Utils.runOnMainThreadNowOrLater(() -> {
            // A bind can come before the component has made its view; look again after it.
            if (!bind(component, story)) Utils.runOnMainThread(() -> bind(component, story));
        });
    }

    /** False when the component has no heart column yet. */
    static boolean bind(Object component, Object story) {
        Object content = Reflect.invoke(component, "getContentView");
        LinearLayout column = content instanceof View ? column((View) content) : null;
        if (column == null) return false;
        View tagged = column.findViewWithTag(TAG);
        Label label = tagged instanceof Label ? (Label) tagged : null;
        if (label == null) {
            if (!Settings.STORY_LIKE_COUNT.get()) return true;
            label = new Label(column.getContext());
            column.addView(label, label.under(column.getChildAt(0)));
        }
        label.show(story);
        return true;
    }

    /** The first vertical LinearLayout at or a few levels under the component's view. */
    static LinearLayout column(View content) {
        ArrayDeque<View> level = new ArrayDeque<>();
        level.add(content);
        for (int depth = 0; depth <= MAX_DEPTH && !level.isEmpty(); depth++) {
            ArrayDeque<View> next = new ArrayDeque<>();
            for (View view : level) {
                if (view instanceof LinearLayout
                        && ((LinearLayout) view).getOrientation() == LinearLayout.VERTICAL) {
                    return (LinearLayout) view;
                }
                if (view instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) view;
                    for (int i = 0; i < group.getChildCount(); i++) next.add(group.getChildAt(i));
                }
            }
            level = next;
        }
        return null;
    }

    /**
     * The count to show for the story, or null when it has none to show. The first time a story
     * comes without a count of its own, its post is asked for, and the label shown it is written
     * again when the reply is in.
     */
    static String text(Label label, Object story) {
        if (!(story instanceof Aweme)) return null;
        AwemeStatistics statistics = ((Aweme) story).getStatistics();
        long own = statistics == null ? 0 : statistics.getDiggCount();
        String id = Reflect.string(story, "getAid", "aid");
        if (id == null) return own > 0 ? format(own) : null;
        Map<String, Count> counts = counts(label.getContext());
        boolean liked = liked(story);
        Count count = counts.get(id);
        if (count == null) {
            if (own > 0) {
                count = new Count(FROM_STORY, liked);
                Logger.printDebug(() -> "story like count from " + FROM_STORY + ": " + own);
            } else {
                count = new Count(FROM_DETAIL, liked);
                ask(label, id, count);
            }
            counts.put(id, count);
        }
        long likes = count.fetched > 0
                ? count.fetched + (liked ? 1 : 0) - (count.likedWhenAsked ? 1 : 0)
                : own;
        return likes > 0 ? format(likes) : null;
    }

    /** Whether you've liked the story, the way TikTok's heart reads it. */
    static boolean liked(Object story) {
        Object digg = Reflect.property(story, "getUserDigg", "userDigg");
        return digg instanceof Number && ((Number) digg).intValue() == 1;
    }

    /** The story's screen, so its stories are forgotten with it. */
    private static Map<String, Count> counts(Context context) {
        Context key = context;
        while (!(key instanceof Activity) && key instanceof ContextWrapper) {
            Context base = ((ContextWrapper) key).getBaseContext();
            if (base == null || base == key) break;
            key = base;
        }
        if (!(key instanceof Activity)) {
            Context app = context.getApplicationContext();
            key = app != null ? app : context;
        }
        Map<String, Count> counts = COUNTS.get(key);
        if (counts == null) {
            counts = new LinkedHashMap<String, Count>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Count> eldest) {
                    return size() > MAX_STORIES;
                }
            };
            COUNTS.put(key, counts);
        }
        return counts;
    }

    /**
     * Reads the story's post once, off the main thread. A failed or full-queue read isn't tried
     * again for that story: the story's own count shows instead.
     */
    private static void ask(Label label, String id, Count count) {
        WeakReference<Label> shown = new WeakReference<>(label);
        boolean queued = Utils.runOnBackgroundThread(() -> {
            long likes;
            String failure = null;
            try {
                likes = fetch(id);
            } catch (Throwable error) {
                likes = -1;
                failure = error.getClass().getSimpleName();
            }
            long read = likes;
            String failed = failure;
            Utils.runOnMainThread(() -> {
                count.fetched = read;
                Logger.printDebug(() -> "story like count from " + FROM_DETAIL
                        + (failed != null ? " failed: " + failed : ": " + (read > 0 ? read : "none")));
                Label current = shown.get();
                if (current != null) current.refresh();
            });
        });
        if (!queued) Logger.printDebug(() -> "story like count from " + FROM_DETAIL + " skipped: queue full");
    }

    /** The post's like count from its one-post reply, or -1 when the reply holds none. */
    static long fetch(String id) throws Exception {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("aweme_id", id);
        Source forTests = sourceForTests;
        Source source = forTests != null ? forTests : AccountCountry::fetch;
        String json = source.get(DETAIL_PATH, query);
        if (json == null) return -1;
        JSONObject detail = new JSONObject(json).optJSONObject("aweme_detail");
        JSONObject statistics = detail == null ? null : detail.optJSONObject("statistics");
        return statistics == null ? -1 : statistics.optLong("digg_count", -1);
    }

    /**
     * A count the way TikTok's rail writes one: whole under 10,000, then one decimal cut short
     * with K, M or B (12.3K). Show exact counts gets the whole number instead.
     */
    static String format(long count) {
        String exact = ExactCounts.format(count);
        if (exact != null) return exact;
        if (count < 10 * THOUSAND) return Long.toString(count);
        long unit = THOUSAND;
        int index = 0;
        while (index < UNITS.length - 1 && count / unit >= THOUSAND) {
            unit *= THOUSAND;
            index++;
        }
        long tenths = count / (unit / 10);
        long tenth = tenths % 10;
        return (tenths / 10) + (tenth == 0 ? "" : "." + tenth) + UNITS[index];
    }

    /**
     * The count under the heart. It follows the story it was last shown and the switch.
     *
     * <p>TikTok's own count under a feed video's heart is white with a soft shadow (48.1.3's count
     * style: shadow #4E000000, radius 2, down 2), and this one matches it. The story's like slot is a
     * fixed 48dp tall around a 44dp heart frame (#586), so the count starts right under the icon,
     * in the frame's own space below it, and is drawn from its top so the numbers stay inside the
     * slot even when the line's lower padding is cut off. One line laid out as wide as the label,
     * never a scrolling one: a scrolling line is drawn in the middle of a very wide layout and only
     * comes into view through TextView's own pre-draw scroll.
     */
    @SuppressLint("ViewConstructor")
    static final class Label extends TextView {
        /** TikTok's feed count shadow (style aby in 48.1.3), in pixels the way the style gives it. */
        static final int SHADOW_COLOR = 0x4E000000;
        static final float SHADOW_RADIUS = 2f;
        static final float SHADOW_DY = 2f;
        /** How far into the heart frame the count goes when the icon's size can't be read. */
        private static final int UNKNOWN_GAP_DP = 4;
        private WeakReference<Object> story = new WeakReference<>(null);
        private ViewTreeObserver observer;
        /**
         * Rewrites the count before each frame. A listener of its own, never TextView's
         * onPreDraw, which TextView needs for itself.
         */
        private final ViewTreeObserver.OnPreDrawListener eachFrame = () -> {
            refresh();
            return true;
        };

        Label(Context context) {
            super(context);
            setTag(TAG);
            setTextColor(Color.WHITE);
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            setTypeface(Typeface.DEFAULT_BOLD);
            setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            setMaxLines(1);
            setHorizontallyScrolling(false);
            setIncludeFontPadding(false);
            setShadowLayer(SHADOW_RADIUS, 0, SHADOW_DY, SHADOW_COLOR);
            setVisibility(GONE);
        }

        /** Centered under the heart, as wide as its frame, pulled up to just under the icon. */
        LinearLayout.LayoutParams under(View heart) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.gravity = Gravity.CENTER_HORIZONTAL;
            ViewGroup.LayoutParams frame = heart == null ? null : heart.getLayoutParams();
            if (frame != null && frame.width > 0) setMinWidth(frame.width);
            if (frame instanceof LinearLayout.LayoutParams) {
                params.gravity = ((LinearLayout.LayoutParams) frame).gravity;
            }
            int gap = gapUnderIcon(heart);
            params.topMargin = -(gap >= 0 ? gap : dp(UNKNOWN_GAP_DP));
            return params;
        }

        /**
         * The empty part of the heart's frame under its icon, from their sizes (48.1.3: a 28dp icon
         * centered in a 44dp frame, so 8dp), or -1 when they aren't fixed.
         */
        static int gapUnderIcon(View heart) {
            if (!(heart instanceof ViewGroup) || ((ViewGroup) heart).getChildCount() == 0) return -1;
            ViewGroup.LayoutParams frame = heart.getLayoutParams();
            View icon = ((ViewGroup) heart).getChildAt(0);
            ViewGroup.LayoutParams iconParams = icon.getLayoutParams();
            if (frame == null || iconParams == null || frame.height <= 0 || iconParams.height <= 0
                    || iconParams.height > frame.height) {
                return -1;
            }
            int free = frame.height - iconParams.height;
            int gravity = iconParams instanceof FrameLayout.LayoutParams
                    ? ((FrameLayout.LayoutParams) iconParams).gravity & Gravity.VERTICAL_GRAVITY_MASK
                    : Gravity.TOP;
            if (gravity == Gravity.CENTER_VERTICAL) return free / 2;
            if (gravity == Gravity.BOTTOM) return 0;
            int below = free;
            if (iconParams instanceof ViewGroup.MarginLayoutParams) {
                below -= ((ViewGroup.MarginLayoutParams) iconParams).topMargin;
            }
            return Math.max(0, below);
        }

        void show(Object story) {
            this.story = new WeakReference<>(story);
            refresh();
        }

        void refresh() {
            // Off, or Hushfeed paused (the switch answers off then): no count and no request.
            String text = Settings.STORY_LIKE_COUNT.get() ? text(this, story.get()) : null;
            if (text == null) {
                if (getVisibility() != GONE) setVisibility(GONE);
                return;
            }
            if (!TextUtils.equals(getText(), text)) setText(text);
            if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            observer = getViewTreeObserver();
            observer.addOnPreDrawListener(eachFrame);
            refresh();
        }

        @Override
        protected void onDetachedFromWindow() {
            ViewTreeObserver current = observer != null && observer.isAlive() ? observer : getViewTreeObserver();
            current.removeOnPreDrawListener(eachFrame);
            observer = null;
            super.onDetachedFromWindow();
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }
}
