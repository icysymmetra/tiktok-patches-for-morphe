package app.morphe.extension.tiktok.comment;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
import java.time.Duration;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {23, 35})
@LooperMode(LooperMode.Mode.PAUSED)
public class ExpandedCommentsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private boolean remember, leftExpanded, hideExpand;
    private Activity activity;
    private FrameLayout root;
    private int screen;

    @Before public void remember() {
        remember = Settings.REMEMBER_COMMENTS_EXPANDED.get();
        leftExpanded = Settings.COMMENTS_LEFT_EXPANDED.get();
        hideExpand = Settings.HIDE_COMMENT_EXPAND_BUTTON.get();
        Settings.REMEMBER_COMMENTS_EXPANDED.save(true);
        Settings.COMMENTS_LEFT_EXPANDED.save(false);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(false);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        root = new FrameLayout(activity);
        activity.setContentView(root);
        screen = activity.getResources().getDisplayMetrics().heightPixels;
    }

    @After public void restore() {
        // Off screen, this test's sheets no longer count as the one the expand button stretched.
        root.removeAllViews();
        PausedProcess.set(false);
        Settings.REMEMBER_COMMENTS_EXPANDED.save(remember);
        Settings.COMMENTS_LEFT_EXPANDED.save(leftExpanded);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(hideExpand);
    }

    /** Longer than any wait the tap ever had, so a test of "no tap" isn't cut short. */
    private static final long WAIT_MS = 300;

    /** The gap TikTok's expand click keeps above the stretched sheet. */
    private static final int GAP = 24;

    /** A sheet view whose window bars the test sets; none set, the window's own. */
    private static final class Barred extends FrameLayout {
        WindowInsets insets;

        Barred(Activity activity) {
            super(activity);
        }

        @Override public WindowInsets getRootWindowInsets() {
            return insets != null ? insets : super.getRootWindowInsets();
        }
    }

    /**
     * A sheet as tall as [height] with an expand button in it. Its click does what TikTok's does
     * once hooked: it keeps the height it finds on its first run, writes the flag the other way
     * (the write goes to leftExpanded), sets the sheet's height to the window less a gap, cut
     * where the status bar is in its way, or back to the kept one, and has the panel report the
     * sheet to the video shrink. The panel reports the height it measured on its last layout, as
     * TikTok's does from the animation's update.
     */
    private final class Sheet {
        final Barred view;
        final View button;
        final int full = screen - GAP;
        final int start;
        boolean expanded;
        int clicks;
        int own = -1;
        /** How long the last click's animation ran, through the hook TikTok's 200 ms goes to. */
        long duration = -1;
        /** What the video shrink got from the panel's last report. */
        float reported = -1;

        Sheet(Activity activity, int height) {
            start = height;
            view = new Barred(activity);
            view.setLayoutParams(new FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM));
            button = new View(activity);
            view.addView(button, new FrameLayout.LayoutParams(44, 44));
            button.setOnClickListener(v -> {
                clicks++;
                if (own <= 0) own = view.getHeight();
                expanded = !expanded;
                ExpandedComments.leftExpanded(expanded);
                duration = ExpandedComments.stretchDuration(200);
                int measured = view.getHeight();
                view.getLayoutParams().height = expanded ? CommentSheetGates.expandedHeight(view, full, GAP) : own;
                view.requestLayout();
                reported = CommentSheetGates.shrinkShown(measured, measured);
            });
        }

        /**
         * What the container does on a new video: a fresh click, the flag back to collapsed, and
         * the sheet at TikTok's height again.
         */
        void bind() {
            expanded = false;
            own = -1;
            view.getLayoutParams().height = start;
            view.requestLayout();
            ExpandedComments.bindExpandButton(button, view);
        }
    }

    private Sheet shown(int height) {
        Sheet sheet = new Sheet(activity, height);
        root.addView(sheet.view);
        // Long enough for the frame that lays the sheet out.
        settle(20);
        return sheet;
    }

    private void settle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void waitOut() {
        settle(WAIT_MS);
    }

    @Test public void comments_left_expanded_open_expanded_on_the_next_video() {
        Sheet sheet = shown(screen / 2);
        sheet.button.performClick();
        assertTrue("the tap on the button is remembered", Settings.COMMENTS_LEFT_EXPANDED.get());

        sheet.bind();
        waitOut();
        assertEquals("the button is tapped for the new video", 2, sheet.clicks);
        assertTrue(sheet.expanded);
        assertEquals("the sheet goes back to TikTok's height on the next tap", screen / 2, sheet.own);
        waitOut();
        assertEquals("one tap per new video", 2, sheet.clicks);

        // Let back down, the next video opens the way TikTok opens it.
        sheet.button.performClick();
        assertFalse(Settings.COMMENTS_LEFT_EXPANDED.get());
        sheet.bind();
        waitOut();
        assertEquals(3, sheet.clicks);
        assertFalse(sheet.expanded);
    }

    @Test public void switched_off_nothing_is_remembered_or_tapped() {
        Settings.REMEMBER_COMMENTS_EXPANDED.save(false);
        Sheet sheet = shown(screen / 2);
        sheet.button.performClick();
        assertFalse("a tap with the switch off is not kept", Settings.COMMENTS_LEFT_EXPANDED.get());

        // A state kept before the switch went off is not acted on either.
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        sheet.bind();
        waitOut();
        assertEquals(1, sheet.clicks);
    }

    @Test public void a_paused_hushfeed_neither_remembers_nor_taps() {
        Sheet sheet = shown(screen / 2);
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        PausedProcess.set(true);
        sheet.bind();
        waitOut();
        assertEquals(0, sheet.clicks);
        // A tap that lets the comments down, which would otherwise be kept.
        sheet.expanded = true;
        sheet.button.performClick();
        PausedProcess.set(false);
        assertTrue("the paused tap did not overwrite the kept state", Settings.COMMENTS_LEFT_EXPANDED.get());
    }

    @Test public void a_tap_during_the_wait_wins() {
        Sheet sheet = shown(screen / 2);
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        sheet.bind();
        sheet.button.performClick();
        waitOut();
        assertEquals("the reader's own tap stands, with no second one on top", 1, sheet.clicks);
    }

    @Test public void a_hidden_button_and_a_stretched_sheet_are_left_alone() {
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(true);
        Sheet hidden = shown(screen / 2);
        hidden.bind();
        waitOut();
        assertEquals("Hide the expand button in comments wins", 0, hidden.clicks);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(false);

        Sheet gone = shown(screen / 2);
        gone.button.setVisibility(View.GONE);
        gone.bind();
        waitOut();
        assertEquals("a button TikTok did not show is not tapped", 0, gone.clicks);

        Sheet full = shown(screen);
        full.bind();
        waitOut();
        assertEquals("a sheet that already fills the screen is not stretched again", 0, full.clicks);
    }

    @Test public void a_new_click_replaces_the_wait_for_the_old_one() {
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        Sheet sheet = shown(screen / 2);
        sheet.bind();
        sheet.bind();
        waitOut();
        assertEquals("one tap for the click bound last", 1, sheet.clicks);
    }

    @Test public void a_sheet_bound_before_it_is_attached_waits_for_its_window() {
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        Sheet sheet = new Sheet(activity, screen / 2);
        sheet.bind();
        waitOut();
        assertEquals(0, sheet.clicks);
        root.addView(sheet.view);
        waitOut();
        assertEquals(1, sheet.clicks);
    }

    /**
     * #558 follow-up: the comments showed at TikTok's height for about a second, then grew. The
     * tap made for the reader stretches the sheet with no animation, and the reader's own taps
     * keep TikTok's.
     */
    @Test public void the_tap_for_the_reader_stretches_the_sheet_in_one_step() {
        Sheet sheet = shown(screen / 2);
        sheet.button.performClick();
        assertEquals("the reader's tap keeps TikTok's animation", 200, sheet.duration);

        sheet.bind();
        waitOut();
        assertEquals(2, sheet.clicks);
        assertEquals("the tap for the reader has none", 0, sheet.duration);
        assertEquals("only that tap", 200, ExpandedComments.stretchDuration(200));
    }

    /**
     * #558 again: the comments still showed at TikTok's height for 65 to 130 ms before they grew.
     * The container binds the click before the sheet is on screen. The window's first frame lays
     * the sheet out at TikTok's height, and the tap goes out in that frame's pre-draw, which is
     * called off, so the first frame drawn has the sheet at full height.
     */
    @Test public void the_sheet_is_stretched_before_its_first_frame_is_drawn() {
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        Sheet sheet = new Sheet(activity, screen / 2);
        sheet.bind();
        root.addView(sheet.view);
        assertEquals("nothing tapped before the sheet is laid out", 0, sheet.clicks);

        layOutWindow();
        assertEquals("the window lays the sheet out at TikTok's height", screen / 2, sheet.view.getHeight());
        assertTrue("the frame at TikTok's height is called off", preDrawCancelled());
        assertEquals("the tap goes out in that frame's pre-draw", 1, sheet.clicks);
        assertTrue(sheet.expanded);
        assertEquals("in one step", 0, sheet.duration);
        assertEquals("the height to go back to is TikTok's", screen / 2, sheet.own);

        layOutWindow();
        assertEquals(sheet.full, sheet.view.getHeight());
        assertFalse("the first frame drawn has the sheet at full height", preDrawCancelled());
        waitOut();
        assertEquals("and no tap after it", 1, sheet.clicks);
    }

    @Test public void a_sheet_left_down_is_drawn_at_tiktoks_height() {
        Sheet sheet = new Sheet(activity, screen / 2);
        sheet.bind();
        root.addView(sheet.view);
        layOutWindow();
        assertFalse(preDrawCancelled());
        waitOut();
        assertEquals(0, sheet.clicks);
    }

    /**
     * #556 on the remembered path: the panel reports the stretch with the height it measured
     * before it, TikTok's, and the video shrank into the room above a sheet that was no longer
     * there. While the expand button has the sheet stretched the video keeps its size, and TikTok's
     * own sheet still shrinks it.
     */
    @Test public void the_video_keeps_its_size_behind_comments_opened_expanded() {
        Sheet sheet = shown(screen / 2);
        assertEquals("TikTok's sheet shrinks the video", screen / 2f,
                CommentSheetGates.shrinkShown(screen / 2f, screen / 2f), 0f);
        Settings.COMMENTS_LEFT_EXPANDED.save(true);
        sheet.bind();
        waitOut();
        assertEquals(1, sheet.clicks);
        assertEquals("the stretch's report of TikTok's height leaves the video full size", 0f, sheet.reported, 0f);
        assertEquals("and so do the ones after it", 0f,
                CommentSheetGates.shrinkShown(screen / 2f, screen / 2f), 0f);

        sheet.button.performClick();
        assertEquals("let back down, the video shrinks again", screen / 2f,
                CommentSheetGates.shrinkShown(screen / 2f, screen / 2f), 0f);

        sheet.button.performClick();
        root.removeView(sheet.view);
        assertEquals("a sheet off screen doesn't count", screen / 2f,
                CommentSheetGates.shrinkShown(screen / 2f, screen / 2f), 0f);
    }

    /**
     * #558 on the device: a remembered open settled under the status bar, with the clock over the
     * sheet's search row and its close button, while a stretch by hand stopped the gap below the
     * bar. The panel slides the next video's sheet up from the bottom as it opens, and the tap for
     * the reader goes out in its first frame, so the cut read the sheet still below the screen and
     * found no bar in its way. Both opens now end where the sheet rests: same top, same height.
     */
    @Test @Config(sdk = 35) public void a_remembered_open_stops_below_the_status_bar_like_a_stretch_by_hand() {
        int bar = 60;
        WindowInsets insets = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.systemBars(), Insets.of(0, bar, 0, 0)).build();
        FrameLayout panel = new FrameLayout(activity);
        root.addView(panel, new FrameLayout.LayoutParams(-1, -1));

        Sheet byHand = new Sheet(activity, screen / 2);
        byHand.view.insets = insets;
        panel.addView(byHand.view);
        layOutWindow();
        byHand.button.performClick();
        layOutWindow();
        int height = byHand.view.getHeight();
        assertTrue("the bar is in the stretch's way", height < byHand.full);
        assertEquals("by hand the top stops the gap below the bar", bar + GAP, restingTop(byHand.view));
        assertTrue(Settings.COMMENTS_LEFT_EXPANDED.get());

        // The next video: the container binds its click, and the panel slides its sheet up from
        // the bottom as it comes on screen.
        panel.removeView(byHand.view);
        Sheet next = new Sheet(activity, screen / 2);
        next.view.insets = insets;
        next.bind();
        panel.setTranslationY(screen / 2f);
        panel.addView(next.view);
        layOutWindow();
        assertTrue("the frame at TikTok's height is called off", preDrawCancelled());
        assertEquals("tapped in the sheet's first frame", 1, next.clicks);
        assertEquals("in one step", 0, next.duration);

        layOutWindow();
        panel.setTranslationY(0f);
        assertEquals("the remembered open is cut like the stretch by hand", height, next.view.getHeight());
        assertEquals("and its top stops the gap below the bar", bar + GAP, restingTop(next.view));
    }

    /** Where a sheet's top sits in its window once nothing slides it. */
    private static int restingTop(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1];
    }

    /** The window's layout pass, without the frame that would also run its pre-draw. */
    private void layOutWindow() {
        View top = activity.getWindow().getDecorView();
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        top.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screen, View.MeasureSpec.EXACTLY));
        top.layout(0, 0, width, screen);
    }

    /** What the window asks before it draws a frame: true when a listener called it off. */
    private boolean preDrawCancelled() {
        return root.getViewTreeObserver().dispatchOnPreDraw();
    }

    @Test public void stretched_means_nine_tenths_of_the_screen_or_more() {
        assertTrue(ExpandedComments.stretched(900, 1000));
        assertTrue(ExpandedComments.stretched(1000, 1000));
        assertFalse(ExpandedComments.stretched(899, 1000));
        assertFalse(ExpandedComments.stretched(730, 1000));
        assertFalse("no screen height, no answer", ExpandedComments.stretched(500, 0));
    }
}
