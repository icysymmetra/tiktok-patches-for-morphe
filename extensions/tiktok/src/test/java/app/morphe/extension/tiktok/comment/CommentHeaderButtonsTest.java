package app.morphe.extension.tiktok.comment;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.SettingsContextRule;
import app.morphe.extension.tiktok.settings.Settings;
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
public class CommentHeaderButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private boolean close, expand, compact, translateButton;

    @Before public void remember() {
        close = Settings.HIDE_COMMENT_CLOSE_BUTTON.get();
        expand = Settings.HIDE_COMMENT_EXPAND_BUTTON.get();
        compact = Settings.COMPACT_COMMENT_HEADER.get();
        translateButton = Settings.COMMENT_TRANSLATE_BUTTON.get();
        Settings.COMPACT_COMMENT_HEADER.save(false);
        Settings.COMMENT_TRANSLATE_BUTTON.save(false);
    }

    @After public void restore() {
        Settings.HIDE_COMMENT_CLOSE_BUTTON.save(close);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(expand);
        Settings.COMPACT_COMMENT_HEADER.save(compact);
        Settings.COMMENT_TRANSLATE_BUTTON.save(translateButton);
    }

    /** The bar and, laid over the same container, the row TikTok keeps its buttons in. */
    private static final class Panel {
        final FrameLayout container;
        final View bar, closeButton, expandButton, translate;

        Panel(Activity activity) {
            container = new FrameLayout(activity);
            bar = new View(activity);
            container.addView(bar, new FrameLayout.LayoutParams(-1, 44));
            LinearLayout row = new LinearLayout(activity);
            translate = button(activity, row, "translate");
            expandButton = button(activity, row, "expand");
            closeButton = button(activity, row, "close");
            container.addView(row, new FrameLayout.LayoutParams(-2, 44));
            activity.setContentView(container);
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.CLOSE_BUTTON_ID, closeButton.getId());
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.EXPAND_BUTTON_ID, expandButton.getId());
        }

        private static View button(Activity activity, LinearLayout row, String name) {
            View view = new View(activity);
            view.setId(View.generateViewId());
            view.setContentDescription(name);
            row.addView(view, new LinearLayout.LayoutParams(40, 40));
            return view;
        }

        void layout() {
            container.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY));
            container.layout(0, 0, 480, 900);
        }
    }

    @Test public void theCloseSwitchHidesOnlyTheCloseButton() {
        Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            panel.layout();
            int expandLeft = panel.expandButton.getLeft();
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            panel.layout();
            assertEquals(View.GONE, panel.closeButton.getVisibility());
            assertEquals(View.VISIBLE, panel.expandButton.getVisibility());
            assertEquals(View.VISIBLE, panel.translate.getVisibility());
            assertEquals(View.VISIBLE, panel.bar.getVisibility());
            assertEquals(expandLeft, panel.expandButton.getLeft());
        }
    }

    @Test public void theExpandSwitchHidesOnlyTheExpandButtonAndCloseMovesOver() {
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            panel.layout();
            int translateLeft = panel.translate.getLeft(), closeLeft = panel.closeButton.getLeft();
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            panel.layout();
            assertEquals(View.GONE, panel.expandButton.getVisibility());
            assertEquals(View.VISIBLE, panel.closeButton.getVisibility());
            assertEquals(View.VISIBLE, panel.translate.getVisibility());
            assertEquals(translateLeft, panel.translate.getLeft());
            assertTrue(panel.closeButton.getLeft() < closeLeft);
        }
    }

    @Test public void tikTokShowingAButtonAgainIsUndoneOnTheNextLayoutAndOffRestoresIt() {
        Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            assertEquals(View.GONE, panel.closeButton.getVisibility());
            panel.closeButton.setVisibility(View.INVISIBLE);
            panel.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals(View.GONE, panel.closeButton.getVisibility());
            Settings.HIDE_COMMENT_CLOSE_BUTTON.save(false);
            panel.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            // Back to the state TikTok last gave it.
            assertEquals(View.INVISIBLE, panel.closeButton.getVisibility());
        }
    }

    /**
     * A comment panel TikTok built while every switch was off keeps the switches it finds later:
     * Login2 2026-11-26 turned the close switch on mid-session and the X stayed until TikTok
     * restarted, since TikTok keeps that panel and the bind with nothing on had left it alone.
     */
    @Test public void aSwitchTurnedOnAfterThePanelWasBuiltTakesWithoutARestart() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            assertEquals(View.VISIBLE, panel.closeButton.getVisibility());

            Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
            panel.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals("the panel's next layout didn't pick the switch up",
                    View.GONE, panel.closeButton.getVisibility());

            Settings.HIDE_COMMENT_CLOSE_BUTTON.save(false);
            panel.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals(View.VISIBLE, panel.closeButton.getVisibility());
            Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            assertEquals("the next comment load didn't pick the switch up",
                    View.GONE, panel.closeButton.getVisibility());
        }
    }

    @Test public void detachingThePanelPutsTheButtonsBack() {
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            assertEquals(View.GONE, panel.expandButton.getVisibility());
            panel.container.removeView(panel.bar);
            assertEquals(View.VISIBLE, panel.expandButton.getVisibility());
        }
    }

    @Test public void allOffLeavesThePanelAloneAndMissingButtonsFailOpen() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Panel panel = new Panel(owner.get());
            CompactCommentHeader.bindCountBar(panel.bar);
            idle();
            for (View button : new View[]{panel.closeButton, panel.expandButton, panel.translate}) {
                assertEquals(View.VISIBLE, button.getVisibility());
            }
            Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
            View lone = new View(owner.get());
            FrameLayout parent = new FrameLayout(owner.get());
            parent.addView(lone);
            owner.get().setContentView(parent);
            CompactCommentHeader.bindCountBar(lone);
            idle();
            assertEquals(View.VISIBLE, lone.getVisibility());
        }
    }

    /**
     * TikTok's header row (47.9.3's layout z2, 48.0.4's z_): the close X at the end, the expand
     * chevron to its start, and to the chevron's start the translate intro anchor (an empty frame
     * that is always visible), the translate icon, the translated icon TikTok swaps in for it
     * once the comments are translated, the comment filter icon (48.1.3, hidden until TikTok's
     * newest-first sort shows it) and the banner holder, which is as wide as the row.
     */
    private static final class BannerRow {
        /** The top bar holder's end margin as TikTok sets it, clearing only the close X. */
        static final int TIKTOKS_MARGIN = 30;
        /** The title row's end margin, which stops it where the expand button starts (480 - 380). */
        static final int TITLE_ROW_END = 100;
        final FrameLayout container;
        final RelativeLayout row;
        final View bar, closeButton, expandButton, anchor, banner, holder;
        final ImageView translate, translated, filter;
        /** The bar's own title row and the filter icon at its end (48.1.3's a4s), or null. */
        final LinearLayout titleRow;
        final ImageView titleFilter;

        BannerRow(Activity activity) {
            this(activity, false);
        }

        BannerRow(Activity activity, boolean withTitleRow) {
            container = new FrameLayout(activity);
            // The comment column under the row: the newer top bar's banner holder, then the bar.
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            holder = new FrameLayout(activity);
            holder.setId(View.generateViewId());
            LinearLayout.LayoutParams holderParams = new LinearLayout.LayoutParams(-1, 36);
            holderParams.setMarginEnd(TIKTOKS_MARGIN);
            if (withTitleRow) {
                // The bar's layout: a column whose title row (the title, weight 1, then the
                // 44-wide filter icon) sits level with the button row laid over it.
                LinearLayout assem = new LinearLayout(activity);
                assem.setOrientation(LinearLayout.VERTICAL);
                titleRow = new LinearLayout(activity);
                titleRow.addView(new View(activity), new LinearLayout.LayoutParams(0, 44, 1f));
                titleFilter = new ImageView(activity);
                titleFilter.setId(View.generateViewId());
                titleRow.addView(titleFilter, new LinearLayout.LayoutParams(44, 44));
                LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, 44);
                titleParams.setMarginEnd(TITLE_ROW_END);
                assem.addView(titleRow, titleParams);
                bar = assem;
                column.addView(bar, new LinearLayout.LayoutParams(-1, 44));
                column.addView(holder, holderParams);
            } else {
                titleRow = null;
                titleFilter = null;
                column.addView(holder, holderParams);
                bar = new View(activity);
                column.addView(bar, new LinearLayout.LayoutParams(-1, 44));
            }
            container.addView(column, new FrameLayout.LayoutParams(-1, -2));
            row = new RelativeLayout(activity);
            closeButton = new ImageView(activity);
            closeButton.setId(View.generateViewId());
            RelativeLayout.LayoutParams close = new RelativeLayout.LayoutParams(40, 40);
            close.addRule(RelativeLayout.ALIGN_PARENT_END);
            row.addView(closeButton, close);
            expandButton = new ImageView(activity);
            expandButton.setId(View.generateViewId());
            RelativeLayout.LayoutParams expand = new RelativeLayout.LayoutParams(40, 40);
            expand.addRule(RelativeLayout.START_OF, closeButton.getId());
            expand.setMarginEnd(20);
            row.addView(expandButton, expand);
            anchor = new FrameLayout(activity);
            anchor.setId(View.generateViewId());
            row.addView(anchor, besideExpand(44));
            translate = new ImageView(activity);
            translate.setId(View.generateViewId());
            row.addView(translate, besideExpand(44));
            translated = hiddenIcon(activity);
            filter = hiddenIcon(activity);
            banner = new FrameLayout(activity);
            banner.setId(View.generateViewId());
            row.addView(banner, besideExpand(ViewGroup.LayoutParams.MATCH_PARENT));
            container.addView(row, new FrameLayout.LayoutParams(-1, 44));
            activity.setContentView(container);
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.CLOSE_BUTTON_ID, closeButton.getId());
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.EXPAND_BUTTON_ID, expandButton.getId());
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.SUGGESTION_HOLDER_ID, holder.getId());
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.TOP_BAR_HOLDER_ID, View.generateViewId());
            CommentHeaderButtons.resolveForTests(CommentHeaderButtons.FILTER_ICON_ID,
                    withTitleRow ? titleFilter.getId() : View.generateViewId());
        }

        int titleFilterMargin() {
            return ((ViewGroup.MarginLayoutParams) titleFilter.getLayoutParams()).getMarginEnd();
        }

        int holderMargin() {
            return ((ViewGroup.MarginLayoutParams) holder.getLayoutParams()).getMarginEnd();
        }

        void tikTokSetsHolderMargin(int margin) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) holder.getLayoutParams();
            params.setMarginEnd(margin);
            holder.setLayoutParams(params);
        }

        /** Lays out again and lets the binding see that layout, as the panel's next pass would. */
        void relayout() {
            layout();
            bar.getViewTreeObserver().dispatchOnGlobalLayout();
            layout();
        }

        int holderEndPastIcon() {
            int[] at = new int[2], iconAt = new int[2];
            holder.getLocationInWindow(at);
            translate.getLocationInWindow(iconAt);
            return at[0] + holder.getWidth() - iconAt[0];
        }

        private ImageView hiddenIcon(Activity activity) {
            ImageView icon = new ImageView(activity);
            icon.setId(View.generateViewId());
            icon.setVisibility(View.GONE);
            row.addView(icon, besideExpand(44));
            return icon;
        }

        /** The view an icon is laid out to the start of, read after a layout. */
        int anchorOf(View icon) {
            layout();
            return ((RelativeLayout.LayoutParams) icon.getLayoutParams()).getRule(RelativeLayout.LEFT_OF);
        }

        private RelativeLayout.LayoutParams besideExpand(int width) {
            RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(width, 44);
            params.addRule(RelativeLayout.START_OF, expandButton.getId());
            if (width != ViewGroup.LayoutParams.MATCH_PARENT) params.setMarginEnd(14);
            return params;
        }

        /** The view the banner ends at, read after a layout the way RelativeLayout resolved it. */
        int bannerAnchor() {
            layout();
            return ((RelativeLayout.LayoutParams) banner.getLayoutParams()).getRule(RelativeLayout.LEFT_OF);
        }

        void layout() {
            container.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY));
            container.layout(0, 0, 480, 900);
        }
    }

    @Test public void theBannerEndsAtTheTranslateIconWhileItShows() {
        Settings.COMMENT_TRANSLATE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            header.layout();
            // TikTok's own rule runs the banner under the icon (what the reporter saw).
            assertTrue(header.banner.getRight() > header.translate.getLeft());
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.layout();
            assertEquals(header.translate.getId(), header.bannerAnchor());
            assertTrue(header.banner.getRight() <= header.translate.getLeft());
            assertEquals(View.VISIBLE, header.translate.getVisibility());
            assertEquals(View.VISIBLE, header.expandButton.getVisibility());

            // No icon (TikTok shows it only once the gates say yes): TikTok's rule comes back.
            header.translate.setVisibility(View.GONE);
            header.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals(header.expandButton.getId(), header.bannerAnchor());
            header.translate.setVisibility(View.VISIBLE);
            header.bar.getViewTreeObserver().dispatchOnGlobalLayout();
            assertEquals(header.translate.getId(), header.bannerAnchor());

            ((ViewGroup) header.bar.getParent()).removeView(header.bar);
            assertEquals(header.expandButton.getId(), header.bannerAnchor());
        }
    }

    @Test public void theTopBarHolderStopsAtTheTranslateIconAndKeepsTikToksMargin() {
        Settings.COMMENT_TRANSLATE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            header.layout();
            // TikTok's margin clears the X only, so the holder runs under the icon (Login2, 2026-11-21).
            int reach = header.holderEndPastIcon();
            assertTrue(reach > 0);
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.relayout();
            assertEquals(0, header.holderEndPastIcon());
            assertEquals(BannerRow.TIKTOKS_MARGIN + reach, header.holderMargin());
            // Further layouts leave it where it is.
            header.relayout();
            assertEquals(BannerRow.TIKTOKS_MARGIN + reach, header.holderMargin());

            // TikTok works out a new margin (the expand button came): that is its margin from now on.
            header.tikTokSetsHolderMargin(BannerRow.TIKTOKS_MARGIN + 40);
            header.relayout();
            assertEquals(0, header.holderEndPastIcon());
            assertEquals(BannerRow.TIKTOKS_MARGIN + reach, header.holderMargin());

            // No icon: TikTok's latest margin comes back.
            header.translate.setVisibility(View.GONE);
            header.relayout();
            assertEquals(BannerRow.TIKTOKS_MARGIN + 40, header.holderMargin());

            header.translate.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(0, header.holderEndPastIcon());
            ((ViewGroup) header.bar.getParent()).removeView(header.bar);
            assertEquals(BannerRow.TIKTOKS_MARGIN + 40, header.holderMargin());
        }
    }

    @Test public void theBannerKeepsTikToksRuleWithTheTranslateSwitchOff() {
        Settings.HIDE_COMMENT_CLOSE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.relayout();
            assertEquals(View.GONE, header.closeButton.getVisibility());
            assertEquals(header.expandButton.getId(), header.bannerAnchor());
            assertEquals(BannerRow.TIKTOKS_MARGIN, header.holderMargin());
        }
    }

    @Test public void theBannerFollowsTheIconWhenTheExpandButtonIsHidden() {
        Settings.COMMENT_TRANSLATE_BUTTON.save(true);
        Settings.HIDE_COMMENT_EXPAND_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.layout();
            assertEquals(View.GONE, header.expandButton.getVisibility());
            assertEquals(header.translate.getId(), header.bannerAnchor());
            assertTrue(header.banner.getRight() <= header.translate.getLeft());
        }
    }

    /** #558: on 48.1.3 the filter icon and the translate icon share one spot to the chevron's start. */
    @Test public void theFilterIconLinesUpBesideTheTranslateIconInsteadOfCoveringIt() {
        Settings.COMMENT_TRANSLATE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            header.filter.setVisibility(View.VISIBLE);
            header.layout();
            int spot = header.translate.getLeft();
            // TikTok's own rules put the filter right over translate (what the reporter saw).
            assertEquals(spot, header.filter.getLeft());
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.relayout();
            assertEquals(spot, header.translate.getLeft());
            assertEquals(header.translate.getId(), header.anchorOf(header.filter));
            assertTrue(header.filter.getRight() <= header.translate.getLeft());
            assertEquals(View.VISIBLE, header.filter.getVisibility());
            assertEquals(View.VISIBLE, header.translate.getVisibility());
            // The banner ends at the icon farthest from the chevron.
            assertEquals(header.filter.getId(), header.bannerAnchor());
            assertTrue(header.banner.getRight() <= header.filter.getLeft());

            // TikTok swaps the translated icon in: the filter moves over to that one.
            header.translate.setVisibility(View.GONE);
            header.translated.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(header.expandButton.getId(), header.anchorOf(header.translated));
            assertEquals(header.translated.getId(), header.anchorOf(header.filter));
            assertTrue(header.filter.getRight() <= header.translated.getLeft());

            // No translate icon: the filter gets TikTok's spot and rule back.
            header.translated.setVisibility(View.GONE);
            header.relayout();
            assertEquals(header.expandButton.getId(), header.anchorOf(header.filter));
            assertEquals(spot, header.filter.getLeft());

            header.translate.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(header.translate.getId(), header.anchorOf(header.filter));
            // Gone between two layouts, translate leaves the filter where TikTok had it.
            header.translate.setVisibility(View.GONE);
            header.layout();
            assertEquals(spot, header.filter.getLeft());

            header.translate.setVisibility(View.VISIBLE);
            header.relayout();
            ((ViewGroup) header.bar.getParent()).removeView(header.bar);
            assertEquals(header.expandButton.getId(), header.anchorOf(header.filter));
        }
    }

    @Test public void theFilterIconAloneAndAPausedHushfeedKeepTikToksRow() {
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get());
            header.translate.setVisibility(View.GONE);
            header.filter.setVisibility(View.VISIBLE);
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.relayout();
            assertEquals(header.expandButton.getId(), header.anchorOf(header.filter));
            assertEquals(header.expandButton.getId(), header.bannerAnchor());

            header.translate.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(header.translate.getId(), header.anchorOf(header.filter));
            PausedProcess.set(true);
            try {
                header.relayout();
                assertEquals(header.expandButton.getId(), header.anchorOf(header.filter));
            } finally {
                PausedProcess.set(false);
            }
        }
    }

    /**
     * #558, still seen on 0.86.0: the filter TikTok shows is the one at the end of the bar's own
     * title row, which ends where the expand button starts and so covers translate from outside
     * the expand button's row.
     */
    @Test public void theTitleRowFilterIconMovesToTheStartOfTheTranslateIcon() {
        Settings.COMMENT_TRANSLATE_BUTTON.save(true);
        try (var owner = Robolectric.buildActivity(Activity.class).setup().visible()) {
            BannerRow header = new BannerRow(owner.get(), true);
            header.layout();
            int spot = header.translate.getLeft();
            int filterSpot = header.titleFilter.getLeft();
            // TikTok's layout puts the filter over translate (what the reporter saw).
            assertTrue(header.titleFilter.getRight() > spot && filterSpot < header.translate.getRight());
            CompactCommentHeader.bindCountBar(header.bar);
            idle();
            header.relayout();
            assertEquals(spot, header.translate.getLeft());
            assertEquals(spot, header.titleFilter.getRight());
            assertEquals(View.VISIBLE, header.titleFilter.getVisibility());
            assertEquals(View.VISIBLE, header.translate.getVisibility());
            int moved = header.titleFilterMargin();
            assertTrue(moved > 0);
            header.relayout();
            assertEquals("further layouts leave it there", moved, header.titleFilterMargin());

            // No translate icon: the filter gets TikTok's spot back, and comes over again with it.
            header.translate.setVisibility(View.GONE);
            header.relayout();
            assertEquals(0, header.titleFilterMargin());
            assertEquals(filterSpot, header.titleFilter.getLeft());
            header.translate.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(spot, header.titleFilter.getRight());

            // TikTok hides the title row: nothing is measured off a row that isn't there.
            header.titleRow.setVisibility(View.GONE);
            header.relayout();
            assertEquals(0, header.titleFilterMargin());
            header.titleRow.setVisibility(View.VISIBLE);
            header.relayout();
            assertEquals(spot, header.titleFilter.getRight());

            // Paused, Hushfeed leaves TikTok's row alone.
            PausedProcess.set(true);
            try {
                header.relayout();
                assertEquals(0, header.titleFilterMargin());
                assertEquals(filterSpot, header.titleFilter.getLeft());
            } finally {
                PausedProcess.set(false);
            }
            header.relayout();
            assertEquals(spot, header.titleFilter.getRight());

            ((ViewGroup) header.bar.getParent()).removeView(header.bar);
            assertEquals("detached, the filter has TikTok's margin", 0, header.titleFilterMargin());
        }
    }

    @Test public void switchesAreOffByDefaultAndNeedNoRestart() {
        for (var setting : new app.morphe.extension.shared.settings.BooleanSetting[]{
                Settings.HIDE_COMMENT_CLOSE_BUTTON, Settings.HIDE_COMMENT_EXPAND_BUTTON}) {
            assertEquals(Boolean.FALSE, setting.defaultValue);
            assertFalse(setting.rebootApp);
        }
    }

    private static void idle() { shadowOf(Looper.getMainLooper()).idle(); }
}
