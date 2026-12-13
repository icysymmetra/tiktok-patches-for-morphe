/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/**
 * The paced load behind Save whole profile and the list exports (#549): it only scrolls the list
 * on screen, never faster than a person's 1.5 seconds a page, and stops at the count, at the
 * list's end, at once when something takes the screen (a CAPTCHA), and when the screen is left.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "en")
public class ScrollLoaderTest {
    private ActivityController<Activity> owner;
    private Activity activity;
    private final List<ScrollLoader.End> ends = new ArrayList<>();
    private final List<Integer> counts = new ArrayList<>();

    /**
     * TikTok's list as the loader sees it: a scroll near its end makes TikTok's own load-more
     * fetch the next page, which lands a moment later.
     */
    public static final class RecyclerView extends FrameLayout {
        int rows;
        final int perPage;
        final int max;
        boolean grows = true;
        boolean scrollsForever;
        final List<Long> scrolledAt = new ArrayList<>();

        RecyclerView(Context context, int rows, int perPage, int max) {
            super(context);
            this.rows = rows;
            this.perPage = perPage;
            this.max = max;
        }

        @Override public boolean canScrollVertically(int direction) {
            return direction > 0 && (scrollsForever || rows < max);
        }

        @Override public void scrollBy(int x, int y) {
            scrolledAt.add(SystemClock.uptimeMillis());
            if (grows) postDelayed(() -> rows = Math.min(max, rows + perPage), 500);
        }
    }

    @Before public void setUp() {
        owner = Robolectric.buildActivity(Activity.class).setup().visible().windowFocusChanged(true);
        activity = owner.get();
        idle();
        assertTrue(activity.hasWindowFocus());
    }

    @After public void tearDown() {
        owner.pause().stop().destroy();
    }

    private RecyclerView list(int rows, int perPage, int max) {
        RecyclerView list = new RecyclerView(activity, rows, perPage, max);
        activity.setContentView(list, new ViewGroup.LayoutParams(-1, -1));
        return list;
    }

    private ScrollLoader start(RecyclerView list, int wanted) {
        return ScrollLoader.start(activity, list, wanted, () -> list.rows, (end, count) -> {
            ends.add(end);
            counts.add(count);
        });
    }

    private static void idleFor(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void pagesComeAtAPersonsPaceAndTheLoadStopsAtTheCount() {
        assertTrue("faster than the 1.5 seconds a page asked for", ScrollLoader.STEP_MS >= 1500L);
        RecyclerView list = list(12, 12, 1000);
        start(list, 40);

        idleFor(60_000);

        assertEquals(List.of(ScrollLoader.End.ENOUGH), ends);
        assertEquals(List.of(48), counts);
        assertEquals("a scroll past the count asked for", 3, list.scrolledAt.size());
        for (int index = 1; index < list.scrolledAt.size(); index++) {
            long gap = list.scrolledAt.get(index) - list.scrolledAt.get(index - 1);
            assertTrue("two pages " + gap + " ms apart", gap >= ScrollLoader.STEP_MS);
        }
    }

    @Test public void enoughAlreadyLoadedSendsNoScrollAtAll() {
        RecyclerView list = list(60, 12, 1000);
        start(list, 50);
        idle();

        assertEquals(List.of(ScrollLoader.End.ENOUGH), ends);
        assertTrue(list.scrolledAt.isEmpty());
    }

    @Test public void theBottomOfTheListEndsItOnceNothingMoreComes() {
        RecyclerView list = list(12, 12, 30);
        start(list, 100);
        idleFor(4_000);
        // The last page landed half a second after the second scroll, read at the next look.
        long lastGrowth = list.scrolledAt.get(1) + ScrollLoader.STEP_MS - list.scrolledAt.get(0);
        assertEquals(30, list.rows);

        idleFor(lastGrowth + ScrollLoader.QUIET_MS - 4_000 - 1);
        assertTrue("the end came before the list had been quiet long enough", ends.isEmpty());
        idleFor(ScrollLoader.STEP_MS + 1);

        assertEquals(List.of(ScrollLoader.End.BOTTOM), ends);
        assertEquals(List.of(30), counts);
        assertEquals("a scroll at the bottom", 2, list.scrolledAt.size());
    }

    /**
     * A list that says it has no more ends one look later, though it still scrolls (#549: the
     * suggested accounts under a short Followers list), with no scroll sent after the word.
     */
    @Test public void aListThatSaysItHasNoMoreEndsALookLaterWithNoMoreScrolls() {
        RecyclerView list = list(20, 10, 30);
        list.scrollsForever = true;
        boolean[] said = {false};
        ScrollLoader.start(activity, list, 500, () -> list.rows, () -> said[0], (end, count) -> {
            ends.add(end);
            counts.add(count);
        });
        idle();
        assertEquals(1, list.scrolledAt.size());
        idleFor(600);
        assertEquals(30, list.rows);
        said[0] = true;

        idleFor(ScrollLoader.STEP_MS);
        assertTrue("it ended before reading the rows again", ends.isEmpty());
        idleFor(ScrollLoader.STEP_MS);

        assertEquals(List.of(ScrollLoader.End.LIST_END), ends);
        assertEquals(List.of(30), counts);
        assertEquals("a scroll after the list said it had no more", 1, list.scrolledAt.size());
    }

    /** A word taken back (a refresh, a page that turned out to have more) lets the load go on. */
    @Test public void aWordTakenBackBeforeTheNextLookLetsTheLoadGoOn() {
        RecyclerView list = list(12, 12, 1000);
        boolean[] said = {true};
        ScrollLoader.start(activity, list, 40, () -> list.rows, () -> said[0], (end, count) -> {
            ends.add(end);
            counts.add(count);
        });
        idle();
        assertTrue(list.scrolledAt.isEmpty());
        said[0] = false;

        idleFor(60_000);

        assertEquals(List.of(ScrollLoader.End.ENOUGH), ends);
        assertEquals(List.of(48), counts);
    }

    /** An error row at the bottom, or a page that never comes, while the list still scrolls. */
    @Test public void aListThatScrollsButNeverGrowsEnds() {
        RecyclerView list = list(12, 12, 1000);
        list.grows = false;
        list.scrollsForever = true;
        start(list, 100);

        idleFor(ScrollLoader.STALL_MS - ScrollLoader.STEP_MS);
        assertTrue(ends.isEmpty());
        idleFor(2 * ScrollLoader.STEP_MS);

        assertEquals(List.of(ScrollLoader.End.BOTTOM), ends);
        assertEquals(List.of(12), counts);
        int scrolls = list.scrolledAt.size();
        idleFor(60_000);
        assertEquals("it scrolled on after it ended", scrolls, list.scrolledAt.size());
    }

    /** A CAPTCHA, a sign-in prompt or a sheet over the screen takes its window focus. */
    @Test public void somethingOverTheScreenStopsItAtOnce() {
        RecyclerView list = list(12, 12, 1000);
        start(list, 100);
        idle();
        assertEquals(1, list.scrolledAt.size());

        owner.windowFocusChanged(false);
        idleFor(ScrollLoader.STEP_MS);

        assertEquals(List.of(ScrollLoader.End.COVERED), ends);
        idleFor(60_000);
        assertEquals("a scroll after the screen was covered", 1, list.scrolledAt.size());
        assertEquals(1, ends.size());
    }

    @Test public void leavingTheListStopsIt() {
        RecyclerView list = list(12, 12, 1000);
        start(list, 100);
        idle();

        activity.setContentView(new View(activity));
        idleFor(ScrollLoader.STEP_MS);

        assertEquals(List.of(ScrollLoader.End.LEFT), ends);
        assertEquals(1, list.scrolledAt.size());
    }

    /**
     * A pager keeps the tab beside the one shown attached and visible, only moved aside: Followers
     * swiped over to Following leaves the Followers list shown by every other test.
     */
    @Test public void aListSwipedAsideOnItsPagerStopsIt() {
        RecyclerView list = list(12, 12, 1000);
        // Laid out on the next frame, a moment on.
        idleFor(50);
        assertTrue("the list was never laid out", list.getWidth() > 0);
        assertTrue(ScrollLoader.mostlyOnScreen(list));
        start(list, 100);
        idle();
        assertEquals(1, list.scrolledAt.size());

        list.setTranslationX(list.getWidth());
        assertTrue(list.isShown());
        assertFalse(ScrollLoader.mostlyOnScreen(list));
        idleFor(ScrollLoader.STEP_MS);

        assertEquals(List.of(ScrollLoader.End.LEFT), ends);
        idleFor(60_000);
        assertEquals("a scroll after the tab was swiped away", 1, list.scrolledAt.size());
    }

    /** An anti-crawler event or Stop heard while the rows are counted sends no further scroll. */
    @Test public void aStopHeardWhileCountingSendsNoScroll() {
        RecyclerView list = list(12, 12, 1000);
        ScrollLoader[] loader = {null};
        loader[0] = ScrollLoader.start(activity, list, 100, () -> {
            if (loader[0] != null) loader[0].stop();
            return list.rows;
        }, (end, count) -> {
            ends.add(end);
            counts.add(count);
        });
        idleFor(60_000);

        assertEquals(List.of(ScrollLoader.End.STOPPED), ends);
        assertEquals(List.of(12), counts);
        assertTrue("it scrolled after the stop", list.scrolledAt.isEmpty());
    }

    @Test public void stopEndsItOnce() {
        RecyclerView list = list(12, 12, 1000);
        ScrollLoader loader = start(list, 100);
        idle();

        loader.stop();
        idle();
        loader.stop();
        idleFor(60_000);

        assertEquals(List.of(ScrollLoader.End.STOPPED), ends);
        assertEquals(1, loader.scrolls());
    }

    @Test public void listsShownAreTheRecyclerViewsOnScreen() {
        LinearLayout root = new LinearLayout(activity);
        RecyclerView shown = new RecyclerView(activity, 0, 0, 0);
        RecyclerView hidden = new RecyclerView(activity, 0, 0, 0);
        hidden.setVisibility(View.GONE);
        FrameLayout notAList = new FrameLayout(activity);
        RecyclerView inside = new RecyclerView(activity, 0, 0, 0);
        notAList.addView(inside);
        root.addView(shown);
        root.addView(hidden);
        root.addView(notAList);
        activity.setContentView(root);

        assertEquals(List.of(shown, inside), ScrollLoader.listsShown(activity.getWindow().getDecorView()));
        assertTrue(ScrollLoader.isList(shown));
        assertFalse(ScrollLoader.isList(notAList));
        assertFalse(ScrollLoader.isList(null));
        assertTrue(ScrollLoader.listsShown(null).isEmpty());
    }

    @Test public void aScreenWithFocusGoesOnAtOnce() {
        int[] ran = {0, 0};
        ScrollLoader.whenFocused(activity, 1_000, () -> ran[0]++, () -> ran[1]++);
        assertEquals(1, ran[0]);
        assertEquals(0, ran[1]);
    }

    /** The share sheet closing gives the profile its focus back, and the save goes on then, once. */
    @Test public void aCoveredScreenGoesOnWhenTheSheetCloses() {
        owner.windowFocusChanged(false);
        idle();
        assertFalse(activity.hasWindowFocus());
        int[] ran = {0, 0};
        ScrollLoader.whenFocused(activity, 15_000, () -> ran[0]++, () -> ran[1]++);
        idleFor(2_000);
        assertEquals(0, ran[0]);

        owner.windowFocusChanged(true);
        idle();
        owner.windowFocusChanged(false);
        idle();
        owner.windowFocusChanged(true);
        idleFor(30_000);

        assertEquals(1, ran[0]);
        assertEquals("it gave up after going on", 0, ran[1]);
    }

    @Test public void aSheetThatNeverClosesGivesUp() {
        owner.windowFocusChanged(false);
        idle();
        Object[] said = {null};
        ScrollLoader.whenFocused(activity, 15_000, () -> said[0] = "went on", () -> said[0] = "gave up");
        idleFor(14_000);
        assertNull(said[0]);
        idleFor(1_001);
        assertSame("gave up", said[0]);

        owner.windowFocusChanged(true);
        idle();
        assertSame("it went on after giving up", "gave up", said[0]);
    }
}
