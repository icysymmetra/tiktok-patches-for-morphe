package app.morphe.extension.tiktok.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

/**
 * See-through bottom bar (#145): the bar's background goes clear and the spacer under each video
 * goes, and turning the switch off puts both back exactly. If collapsing the spacer pushes the
 * caption under the bar, the spacer is put back and only the bar stays clear.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SeeThroughBottomBarTest {
    private static final int PLAYER_ID = 0x7f0a0c27;
    private static final int CELL_ID = 0x7f0a0201;
    private static final int SPACER_ID = 0x7f0a0c21;
    private static final int BAR_ID = 0x7f0a0c22;
    private static final int ANCHOR_ID = 0x7f0a0c23;

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Utils.setContext(context);
        VideoOverlayHider.resolveForTests("view_rootview", CELL_ID);
        VideoOverlayHider.resolveForTests("48.1.3:e2r", SPACER_ID);
        VideoOverlayHider.resolveForTests("48.1.3:osk", BAR_ID);
        VideoOverlayHider.resolveForTests("48.1.3:c0r", ANCHOR_ID);
        VideoOverlayHider.resolveForTests("48.1.3:o8d", LIVE_CAPTION_ID);
        SeeThroughBottomBar.reset();
    }

    private static final int LIVE_CAPTION_ID = 0x7f0a0c24;

    /**
     * A LIVE preview in the feed has no widget layer, so with the see-through bar its caption
     * block sat behind the tabs. It goes up until its bottom meets the bar's top, and back down
     * with the switch off.
     */
    @Test
    public void aLivePreviewsCaptionStaysAboveTheSeeThroughBar() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.GONE, Color.BLACK);
            FrameLayout cell = (FrameLayout) scene.root.getChildAt(0);
            View caption = new View(activity);
            caption.setId(LIVE_CAPTION_ID);
            cell.addView(caption);
            cell.layout(0, 0, 1080, 1000);
            caption.layout(0, 700, 1080, 950);
            scene.bar.layout(0, 900, 1080, 1000);

            VideoOverlayHider.applyTo(activity);
            assertEquals("the caption still reaches under the bar", -50f, caption.getTranslationY(), 0f);
            VideoOverlayHider.applyTo(activity);
            assertEquals("a second pass lifted it again", -50f, caption.getTranslationY(), 0f);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(0f, caption.getTranslationY(), 0f);
        }
    }

    @After
    public void tearDown() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
        Settings.FLOATING_BOTTOM_BAR.save(false);
        Settings.LIQUID_GLASS_BOTTOM_BAR.save(false);
        Settings.GLASS_TAB_LENS.save(false);
        Settings.GLASS_TAB_SLIDE.save(false);
        Settings.GLASS_LIQUID_HOLD.save(false);
        SeeThroughBottomBar.reset();
        VideoOverlayHider.resolveForTests("view_rootview", 0);
    }

    /** The scene: a cell holding the video area, the anchor frame and the spacer, and the bar. */
    private static final class Scene {
        final FrameLayout root;
        final View spacer;
        final View bar;
        final View anchor;

        Scene(Activity activity, int spacerVisibility, int barColor) {
            root = new FrameLayout(activity);
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            LinearLayout area = new LinearLayout(activity);
            area.setOrientation(LinearLayout.VERTICAL);
            area.addView(new View(activity), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            spacer = new View(activity);
            spacer.setId(SPACER_ID);
            spacer.setVisibility(spacerVisibility);
            area.addView(spacer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 136));
            cell.addView(area);
            anchor = new FrameLayout(activity);
            anchor.setId(ANCHOR_ID);
            cell.addView(anchor);
            root.addView(cell);
            bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(barColor);
            root.addView(bar);
            activity.setContentView(root);
        }
    }

    @Test
    public void theBarGoesClearAndTheSpacerGoesThenBothComeBack() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            // TikTok keeps the spacer INVISIBLE (its space, no picture): it must come back so.
            Scene scene = new Scene(activity, View.INVISIBLE, Color.BLACK);
            android.graphics.drawable.Drawable original = scene.bar.getBackground();

            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());
            assertTrue(scene.bar.getBackground() instanceof ColorDrawable);
            assertNotSame(original, scene.bar.getBackground());
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) scene.bar.getBackground()).getColor());

            // A pass is repeated on every layout; a second one changes nothing.
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) scene.bar.getBackground()).getColor());

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.INVISIBLE, scene.spacer.getVisibility());
            assertSame("the bar's own background must be the very drawable TikTok set",
                    original, scene.bar.getBackground());
        }
    }

    /**
     * Floating bottom bar (#124): with See-through bottom bar on, the bar's background is a
     * rounded see-through pill drawn in from its sides and bottom. The bar keeps its padding, so
     * the tabs stay where TikTok put them, and every way out gives TikTok's own background back.
     */
    @Test
    public void aFloatingBarIsAPillInsideTheBarAndEveryWayOutGivesTikToksBack() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            scene.bar.setPadding(5, 6, 7, 8);
            android.graphics.drawable.Drawable original = scene.bar.getBackground();

            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertSame("the pill showed without See-through bottom bar", original, scene.bar.getBackground());

            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingBackground);
            SeeThroughBottomBar.FloatingBackground floating = (SeeThroughBottomBar.FloatingBackground) scene.bar.getBackground();
            assertEquals("the pill moved the tabs", Arrays.asList(5, 6, 7, 8), padding(scene.bar));
            GradientDrawable pill = (GradientDrawable) floating.getDrawable();
            assertEquals(SeeThroughBottomBar.PILL_COLOR, pill.getColor().getDefaultColor());
            float density = activity.getResources().getDisplayMetrics().density;
            floating.setBounds(0, 0, 1080, 150);
            assertEquals(standardPill(density, 5, 7), pill.getBounds());
            android.view.ViewGroup parent = (android.view.ViewGroup) scene.bar.getParent();
            assertFalse("the bar's parent clips the pill's top", parent.getClipChildren());

            VideoOverlayHider.applyTo(activity);
            assertSame("a pass swapped the pill for a new one", floating, scene.bar.getBackground());

            Settings.FLOATING_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof ColorDrawable);
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) scene.bar.getBackground()).getColor());
            assertTrue("the parent kept drawing past its children with no pill", parent.getClipChildren());

            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingBackground);
            PausedProcess.set(true);
            VideoOverlayHider.applyTo(activity);
            assertSame("Pause kept the pill", original, scene.bar.getBackground());
            PausedProcess.set(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingBackground);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame("the bar's own background must be the very drawable TikTok set",
                    original, scene.bar.getBackground());
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));
        } finally {
            PausedProcess.set(false);
            Settings.FLOATING_BOTTOM_BAR.save(false);
        }
    }

    /**
     * Liquid glass look (#218): with Floating bottom bar on, the pill is drawn as glass in the same
     * place. Turning it off gives the plain pill back, and every way out still gives TikTok's own
     * background back, never a pill kept as if it were TikTok's.
     */
    @Test
    public void aGlassBarTakesThePillsPlaceAndEveryWayOutGivesTikToksBack() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            scene.bar.setPadding(5, 6, 7, 8);
            android.graphics.drawable.Drawable original = scene.bar.getBackground();

            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            Settings.LIQUID_GLASS_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertFalse("the glass showed without Floating bottom bar",
                    scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingBackground);
            assertTrue(scene.bar.getBackground() instanceof ColorDrawable);

            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);
            SeeThroughBottomBar.GlassBackground glass = (SeeThroughBottomBar.GlassBackground) scene.bar.getBackground();
            assertTrue(glass.getDrawable() instanceof SeeThroughBottomBar.GlassPill);
            assertEquals("the glass moved the tabs", Arrays.asList(5, 6, 7, 8), padding(scene.bar));
            float density = activity.getResources().getDisplayMetrics().density;
            glass.setBounds(0, 0, 1080, 150);
            assertEquals(standardPill(density, 5, 7), glass.getDrawable().getBounds());

            VideoOverlayHider.applyTo(activity);
            assertSame("a pass swapped the glass for a new one", glass, scene.bar.getBackground());

            Settings.LIQUID_GLASS_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingBackground);
            assertFalse("the glass stayed with the switch off",
                    scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);

            Settings.LIQUID_GLASS_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);
            PausedProcess.set(true);
            VideoOverlayHider.applyTo(activity);
            assertSame("Pause kept the glass", original, scene.bar.getBackground());
            PausedProcess.set(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);

            Settings.FLOATING_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof ColorDrawable);
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) scene.bar.getBackground()).getColor());

            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame("the bar's own background must be the very drawable TikTok set",
                    original, scene.bar.getBackground());
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));
        } finally {
            PausedProcess.set(false);
            Settings.FLOATING_BOTTOM_BAR.save(false);
            Settings.LIQUID_GLASS_BOTTOM_BAR.save(false);
        }
    }

    private static java.util.List<Integer> padding(View view) {
        return Arrays.asList(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), view.getPaddingBottom());
    }

    /**
     * The standard pill on a 1080 x 150 bar with {@code left} and {@code right} side padding:
     * HushGram's side margins in from the padding (#567), 4dp above the top and a hairline under.
     */
    private static Rect standardPill(float density, int left, int right) {
        int side = SeeThroughBottomBar.sidePx(1080 - left - right, density);
        return new Rect(left + side, -Math.round(4 * density), 1080 - right - side, 150 - Math.round(density));
    }

    /**
     * Glass lens (#231) rides any of the bar's looks (#416): TikTok's own bar, the clear bar, the
     * plain pill and the glass each get it in the same place, a pass keeps the one there, and
     * every way out still gives TikTok's own background back.
     */
    @Test
    public void theLensRidesEveryLookOfTheBarAndEveryWayOutGivesTikToksBack() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            scene.bar.setPadding(5, 6, 7, 8);
            android.graphics.drawable.Drawable original = scene.bar.getBackground();

            Settings.GLASS_TAB_LENS.save(true);
            VideoOverlayHider.applyTo(activity);
            android.graphics.drawable.Drawable over = scene.bar.getBackground();
            assertTrue("no lens on TikTok's own bar", over instanceof SeeThroughBottomBar.LensCarrier);
            assertEquals("TikTok's color went", Color.BLACK, ((ColorDrawable) over).getColor());
            assertEquals("the lens moved the tabs", Arrays.asList(5, 6, 7, 8), padding(scene.bar));
            VideoOverlayHider.applyTo(activity);
            assertSame("a pass swapped the lens for a new one", over, scene.bar.getBackground());

            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            android.graphics.drawable.Drawable clear = scene.bar.getBackground();
            assertTrue("no lens on the clear bar", clear instanceof SeeThroughBottomBar.LensCarrier);
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) clear).getColor());

            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue("no lens on the plain pill",
                    scene.bar.getBackground() instanceof SeeThroughBottomBar.FloatingLensBackground);
            assertFalse(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);

            Settings.LIQUID_GLASS_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassLensBackground);
            android.graphics.drawable.Drawable lens = scene.bar.getBackground();
            assertEquals("the lens moved the tabs", Arrays.asList(5, 6, 7, 8), padding(scene.bar));
            VideoOverlayHider.applyTo(activity);
            assertSame("a pass swapped the lens for a new one", lens, scene.bar.getBackground());

            Settings.GLASS_TAB_LENS.save(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassBackground);
            assertFalse("the lens stayed with the switch off",
                    scene.bar.getBackground() instanceof SeeThroughBottomBar.LensCarrier);

            Settings.GLASS_TAB_LENS.save(true);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassLensBackground);
            PausedProcess.set(true);
            VideoOverlayHider.applyTo(activity);
            assertSame("Pause kept the lens", original, scene.bar.getBackground());
            PausedProcess.set(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(scene.bar.getBackground() instanceof SeeThroughBottomBar.GlassLensBackground);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            over = scene.bar.getBackground();
            assertTrue("the lens went with the see-through bar", over instanceof SeeThroughBottomBar.LensCarrier);
            assertEquals(Color.BLACK, ((ColorDrawable) over).getColor());
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));

            Settings.GLASS_TAB_LENS.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame("the bar's own background must be the very drawable TikTok set",
                    original, scene.bar.getBackground());
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));
        } finally {
            PausedProcess.set(false);
        }
    }

    /**
     * TikTok recolors its own bar (white on some tabs) by setting the color on whatever color the
     * bar wears. With the lens over it the new color still lands, and it's the color TikTok's own
     * background goes back with.
     */
    @Test
    public void aColorTikTokGivesItsBarUnderTheLensLandsAndGoesBackWithIt() {
        Settings.GLASS_TAB_LENS.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            ColorDrawable original = (ColorDrawable) scene.bar.getBackground();

            VideoOverlayHider.applyTo(activity);
            ColorDrawable over = (ColorDrawable) scene.bar.getBackground();
            assertNotSame(original, over);
            scene.bar.setBackgroundColor(Color.WHITE);
            assertSame("TikTok's color pushed the lens out", over, scene.bar.getBackground());
            assertEquals(Color.WHITE, over.getColor());
            VideoOverlayHider.applyTo(activity);
            assertSame(over, scene.bar.getBackground());

            Settings.GLASS_TAB_LENS.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame(original, scene.bar.getBackground());
            assertEquals("the bar went back to a color TikTok had moved on from", Color.WHITE, original.getColor());
        }
    }

    /**
     * A bar background that isn't a plain color is wrapped, not replaced: its padding stays the
     * bar's, its redraws still reach the bar, and the very same drawable comes back.
     */
    @Test
    public void aBarBackgroundThatIsntAColorKeepsItsPaddingAndRedrawsUnderTheLens() {
        Settings.GLASS_TAB_LENS.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            android.graphics.drawable.InsetDrawable theirs = new android.graphics.drawable.InsetDrawable(
                    new ColorDrawable(Color.DKGRAY), 5, 6, 7, 8);
            scene.bar.setBackground(theirs);
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));

            VideoOverlayHider.applyTo(activity);
            android.graphics.drawable.Drawable over = scene.bar.getBackground();
            assertTrue(over instanceof SeeThroughBottomBar.LensOverBackground);
            assertSame("TikTok's background was swapped instead of wrapped",
                    theirs, ((SeeThroughBottomBar.LensOverBackground) over).getDrawable());
            assertSame("TikTok's redraws no longer reach the bar", over, theirs.getCallback());
            assertEquals("the lens moved the tabs", Arrays.asList(5, 6, 7, 8), padding(scene.bar));

            Settings.GLASS_TAB_LENS.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame(theirs, scene.bar.getBackground());
            assertSame(scene.bar, theirs.getCallback());
            assertEquals(Arrays.asList(5, 6, 7, 8), padding(scene.bar));
        }
    }

    /** Five 216 px tabs on a 1080 x 150 bar, the second one selected, with the lens as its background. */
    private static LinearLayout tabBar(Context context, android.graphics.drawable.Drawable lens) {
        LinearLayout bar = new LinearLayout(context);
        for (int i = 0; i < 5; i++) bar.addView(new View(context), new LinearLayout.LayoutParams(216, 150));
        bar.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 1080, 150);
        bar.getChildAt(1).setSelected(true);
        bar.setBackground(lens);
        lens.setBounds(0, 0, 1080, 150);
        return bar;
    }

    private static void select(LinearLayout bar, int tab) {
        for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setSelected(i == tab);
    }

    private static void animatorScale(float scale) {
        org.robolectric.util.ReflectionHelpers.callStaticMethod(android.animation.ValueAnimator.class, "setDurationScale",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(float.class, scale));
    }

    private static boolean hasPreDrawListeners(View bar) {
        return org.robolectric.util.ReflectionHelpers.callInstanceMethod(bar.getViewTreeObserver(), "hasOnPreDrawListeners");
    }

    /** Where the lens settles behind tab {@code index} of the bar, once its tabs are spread over the pill. */
    private static android.graphics.RectF lensAt(LinearLayout bar, int index) {
        SeeThroughBottomBar.FloatingBackground background = (SeeThroughBottomBar.FloatingBackground) bar.getBackground();
        View tab = bar.getChildAt(index);
        float left = tab.getLeft() + tab.getTranslationX();
        android.graphics.RectF out = new android.graphics.RectF();
        assertTrue(SeeThroughBottomBar.lensSpan(new android.graphics.RectF(left, tab.getTop(), left + tab.getWidth(),
                tab.getBottom()), background.pillRect, bar.getChildCount(), background.density, out));
        return out;
    }

    /** A tab's middle as drawn, its offset included. */
    private static float middle(View tab) {
        return (tab.getLeft() + tab.getRight()) / 2f + tab.getTranslationX();
    }

    /**
     * TikTok lays its tabs out over the bar's whole width, so on the narrower pill the outer
     * icons sat near its ends and the lens off their middles. The tabs are spread evenly over the
     * pill instead, the lens sits on the selected tab's middle, a tab TikTok offset itself keeps
     * its offset, and the tabs go back once the bar has another background.
     */
    @Test
    public void theTabsSpreadOverThePillAndTheLensSitsOnTheirMiddles() {
        animatorScale(0f);
        try {
            float density = context.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabBar(context, lens);
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
            Rect pill = lens.pillRect;
            float inner = SeeThroughBottomBar.TAB_INNER_DP * density;

            lens.draw(canvas);
            for (int k = 0; k < 5; k++) {
                assertEquals("tab " + k, SeeThroughBottomBar.slotMiddle(pill.left + inner, pill.right - inner, 5, k),
                        middle(bar.getChildAt(k)), 1f);
            }
            assertEquals("the lens is off the selected tab's middle",
                    middle(bar.getChildAt(1)), lens.lensBounds().centerX(), 1f);

            // A tab TikTok takes away leaves four slots.
            bar.getChildAt(4).setVisibility(View.GONE);
            bar.getViewTreeObserver().dispatchOnPreDraw();
            for (int k = 0; k < 4; k++) {
                assertEquals("tab " + k, SeeThroughBottomBar.slotMiddle(pill.left + inner, pill.right - inner, 4, k),
                        middle(bar.getChildAt(k)), 1f);
            }

            // An offset of TikTok's own stays.
            bar.getChildAt(0).setTranslationX(3f);
            bar.getViewTreeObserver().dispatchOnPreDraw();
            assertEquals(3f, bar.getChildAt(0).getTranslationX(), 0f);

            bar.setBackground(new ColorDrawable(Color.BLACK));
            bar.getViewTreeObserver().dispatchOnPreDraw();
            assertEquals("TikTok's offset was taken back", 3f, bar.getChildAt(0).getTranslationX(), 0f);
            for (int k = 1; k < 4; k++) {
                assertEquals("tab " + k + " kept its offset", 0f, bar.getChildAt(k).getTranslationX(), 0f);
            }
        } finally {
            animatorScale(1f);
        }
    }

    /**
     * Five named tabs sharing a {@code width} x 150 bar by weight, as TikTok lays them out, inside
     * {@code padding} on each side, their names in {@code ink}.
     */
    private static LinearLayout tabletBar(Context context, int width, int padding, int ink) {
        LinearLayout bar = new LinearLayout(context);
        for (int i = 0; i < 5; i++) {
            FrameLayout tab = new FrameLayout(context);
            android.widget.TextView name = new android.widget.TextView(context);
            name.setText("Tab " + i);
            name.setTextColor(ink);
            tab.addView(name);
            bar.addView(tab, new LinearLayout.LayoutParams(0, 150, 1f));
        }
        bar.setPadding(padding, 0, padding, 0);
        layOutBar(bar, width);
        return bar;
    }

    private static void layOutBar(LinearLayout bar, int width) {
        bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, width, 150);
    }

    /** The lens at {@code expected}, give or take a float's rounding at the end of a slide. */
    private static void assertLensAt(String message, android.graphics.RectF expected, android.graphics.RectF actual) {
        assertEquals(message, expected.left, actual.left, 0.01f);
        assertEquals(message, expected.right, actual.right, 0.01f);
        assertEquals(message, expected.top, actual.top, 0.01f);
        assertEquals(message, expected.bottom, actual.bottom, 0.01f);
    }

    /** Every tab of {@code bar} as drawn, inside the bar's side padding, where a LinearLayout clips. */
    private static void assertTabsInsidePadding(LinearLayout bar) {
        for (int k = 0; k < bar.getChildCount(); k++) {
            View tab = bar.getChildAt(k);
            float left = tab.getLeft() + tab.getTranslationX();
            assertTrue("tab " + k + " went into the bar's padding, where the bar clips it",
                    left >= bar.getPaddingLeft() && left + tab.getWidth() <= bar.getWidth() - bar.getPaddingRight());
        }
    }

    /**
     * TikTok's tablet bar on Inbox, Profile and its other pages keeps the bar the window's width
     * and pads its sides, so the tabs sit in a centered group (48.1.3, #567). The pill goes over
     * that group and the tabs spread over it without going into the padding, where the bar clips
     * them (Home and Profile vanished), and the lens sits on the selected tab. TikTok taking the
     * padding off with the bar the same size gives the background no new bounds, and the pill
     * still spans the bar the way it does on a phone.
     */
    @Test
    public void onATabletsPaddedBarThePillAndTheTabsStayInsideThePadding() {
        animatorScale(0f);
        try {
            float density = context.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabletBar(context, 2560, 1000, Color.WHITE);
            select(bar, 4);
            bar.setBackground(lens);
            lens.setBounds(0, 0, 2560, 150);
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(2560, 150, android.graphics.Bitmap.Config.ARGB_8888));

            lens.draw(canvas);
            Rect pill = new Rect();
            SeeThroughBottomBar.pillBounds(new Rect(1000, 0, 1560, 150), density, false, pill);
            assertEquals("the pill isn't over TikTok's group of tabs", pill, lens.pillRect);
            assertTabsInsidePadding(bar);
            float inner = SeeThroughBottomBar.TAB_INNER_DP * density;
            for (int k = 0; k < 5; k++) {
                assertEquals("tab " + k, SeeThroughBottomBar.slotMiddle(pill.left + inner, pill.right - inner, 5, k),
                        middle(bar.getChildAt(k)), 1f);
            }
            assertLensAt("the lens isn't on Profile", lensAt(bar, 4), lens.lensBounds());
            View profile = bar.getChildAt(4);
            float profileLeft = profile.getLeft() + profile.getTranslationX();
            assertTrue("the lens isn't over Profile's place", lens.lensBounds().centerX() > profileLeft
                    && lens.lensBounds().centerX() < profileLeft + profile.getWidth());

            bar.setPadding(0, 0, 0, 0);
            layOutBar(bar, 2560);
            lens.draw(canvas);
            SeeThroughBottomBar.pillBounds(new Rect(0, 0, 2560, 150), density, false, pill);
            assertEquals("with no side padding the pill isn't a phone's", pill, lens.pillRect);
            assertLensAt("the lens left Profile", lensAt(bar, 4), lens.lensBounds());
        } finally {
            animatorScale(1f);
        }
    }

    /**
     * A white page on a tablet (#567): TikTok inks its tabs dark there, so the plain pill and the
     * glass go light behind them, with every tab, Home and Profile too, inside TikTok's group.
     */
    @Test
    public void onAWhiteTabletPageThePillGoesLightBehindEveryTab() {
        float density = context.getResources().getDisplayMetrics().density;
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(2560, 150, android.graphics.Bitmap.Config.ARGB_8888));
        LinearLayout bar = tabletBar(context, 2560, 1000, Color.BLACK);
        select(bar, 0);

        SeeThroughBottomBar.FloatingBackground plain = new SeeThroughBottomBar.FloatingBackground(density);
        bar.setBackground(plain);
        plain.setBounds(0, 0, 2560, 150);
        plain.draw(canvas);
        assertEquals("the pill stayed dark under TikTok's dark tabs", SeeThroughBottomBar.PILL_COLOR_ON_LIGHT,
                ((GradientDrawable) plain.getDrawable()).getColor().getDefaultColor());
        assertTabsInsidePadding(bar);

        SeeThroughBottomBar.GlassLensBackground glass = new SeeThroughBottomBar.GlassLensBackground(density);
        bar.setBackground(glass);
        glass.setBounds(0, 0, 2560, 150);
        glass.draw(canvas);
        assertTrue("the glass stayed dark under TikTok's dark tabs", glass.onLight);
        assertTabsInsidePadding(bar);
        assertLensAt("the lens isn't on Home", lensAt(bar, 0), glass.lensBounds());
    }

    /**
     * TikTok's tablet bar moves across the window between its styles: a centered floating box on
     * Home, the window's width with padded sides on Profile (48.1.3, #567). The lens kept its place
     * in the bar's pixels, so picking Profile slid it in from as far off as the bar moved. It slides
     * from where it was on screen, the pill stays put, and a new lens on the moved bar does the same.
     */
    @Test
    public void theLensSlidesFromWhereItWasOnScreenWhenTikTokMovesTheBar() {
        animatorScale(1f);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            float density = activity.getResources().getDisplayMetrics().density;
            FrameLayout root = new FrameLayout(activity);
            activity.setContentView(root);
            LinearLayout bar = tabletBar(activity, 480, 0, Color.WHITE);
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(480, 150);
            at.leftMargin = 300;
            root.addView(bar, at);
            select(bar, 0);
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            bar.setBackground(lens);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 480, 150);
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
            lens.draw(canvas);
            assertLensAt("the lens isn't on Home", lensAt(bar, 0), lens.lensBounds());
            int[] window = new int[2];
            bar.getLocationInWindow(window);
            float homeOnScreen = window[0] + lens.lensBounds().left;
            int pillOnScreen = window[0] + lens.pillRect.left;

            // Profile: the bar takes the window's width and pads its sides around the same group.
            at.width = 1080;
            at.leftMargin = 0;
            bar.setLayoutParams(at);
            bar.setPadding(300, 0, 300, 0);
            select(bar, 4);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(canvas);
            bar.getLocationInWindow(window);
            assertEquals("the pill moved with TikTok's style", pillOnScreen, window[0] + lens.pillRect.left);
            assertEquals("the lens jumped across the screen as TikTok moved the bar",
                    homeOnScreen, window[0] + lens.lensBounds().left, 0.5f);
            frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
            assertLensAt("the lens didn't settle on Profile", lensAt(bar, 4), lens.lensBounds());
            float profileOnScreen = window[0] + lens.lensBounds().left;

            // Back to Home, with a new lens for the floating box.
            at.width = 480;
            at.leftMargin = 300;
            bar.setLayoutParams(at);
            bar.setPadding(0, 0, 0, 0);
            select(bar, 0);
            SeeThroughBottomBar.GlassLensBackground next = new SeeThroughBottomBar.GlassLensBackground(density);
            bar.setBackground(next);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            next.setBounds(0, 0, 480, 150);
            next.draw(canvas);
            bar.getLocationInWindow(window);
            assertEquals("the new lens slid on from a spot off by the bar's move",
                    profileOnScreen, window[0] + next.lensBounds().left, 0.5f);
            frames(next, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
            assertLensAt("the new lens didn't settle on Home", lensAt(bar, 0), next.lensBounds());
        } finally {
            animatorScale(1f);
        }
    }

    /**
     * With Hide the bottom tab names, TikTok keeps each icon where it sat above its name. The tab
     * moves so the icon sits in the pill's middle, a count badge doesn't count as the icon, and
     * the tab goes back with the switch off.
     */
    @Test
    public void withTabNamesHiddenTheIconsSitInThePillsMiddle() {
        Settings.HIDE_BOTTOM_TAB_LABELS.save(true);
        try {
            float density = context.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = new LinearLayout(context);
            for (int i = 0; i < 4; i++) {
                FrameLayout tab = new FrameLayout(context);
                View icon = new View(context);
                tab.addView(icon, new FrameLayout.LayoutParams(60, 60));
                ((FrameLayout.LayoutParams) icon.getLayoutParams()).topMargin = 20;
                android.widget.TextView badge = new android.widget.TextView(context);
                tab.addView(badge, new FrameLayout.LayoutParams(30, 30));
                android.widget.TextView name = new android.widget.TextView(context);
                name.setVisibility(View.GONE);
                tab.addView(name);
                bar.addView(tab, new LinearLayout.LayoutParams(270, 150));
            }
            bar.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY));
            bar.layout(0, 0, 1080, 150);
            bar.setBackground(lens);
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888)));

            View tab = bar.getChildAt(2);
            assertEquals(50f, SeeThroughBottomBar.iconMiddle(tab), 0f);
            assertEquals("the icon is off the pill's middle", lens.pillRect.exactCenterY(),
                    tab.getTop() + tab.getTranslationY() + 50f, 1f);

            Settings.HIDE_BOTTOM_TAB_LABELS.save(false);
            bar.getViewTreeObserver().dispatchOnPreDraw();
            assertEquals("with the names back the tab, not its icon, sits in the pill's middle",
                    lens.pillRect.exactCenterY(), tab.getTop() + tab.getTranslationY() + 75f, 1f);
            assertTrue("the tab didn't go up with the pill", tab.getTranslationY() < 0f);
        } finally {
            Settings.HIDE_BOTTOM_TAB_LABELS.save(false);
        }
    }

    /**
     * TikTok's Create tab can hold an empty container of its own, bigger than its + and centered
     * in the tab (#474). It draws nothing, so the + is the icon and goes in the pill's middle,
     * not the tab's middle with the + left high above it.
     */
    @Test
    public void anEmptyContainerIsNeverTakenForTheCreateTabsIcon() {
        FrameLayout tab = new FrameLayout(context);
        android.widget.ImageView plus = new android.widget.ImageView(context);
        plus.setImageDrawable(new android.graphics.drawable.ColorDrawable(0xffffffff));
        FrameLayout.LayoutParams plusAt = new FrameLayout.LayoutParams(100, 60);
        plusAt.topMargin = 20;
        tab.addView(plus, plusAt);
        FrameLayout empty = new FrameLayout(context);
        tab.addView(empty, new FrameLayout.LayoutParams(150, 150, android.view.Gravity.CENTER));
        tab.measure(View.MeasureSpec.makeMeasureSpec(270, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(150, View.MeasureSpec.EXACTLY));
        tab.layout(0, 0, 270, 150);

        assertEquals("the empty container was taken for the icon", 50f, SeeThroughBottomBar.iconMiddle(tab), 0f);

        empty.setBackground(new android.graphics.drawable.ColorDrawable(0xff000000));
        assertEquals("a container that draws is still a picture", 75f, SeeThroughBottomBar.iconMiddle(tab), 0f);
    }

    /**
     * 48.0.2's Create tab, as Login2's dump has it (#474): two Fresco views as big as the 144x98
     * cell, the first an empty holder, the second drawing the plate in the cell's upper part, rows
     * 11 to 66. The + goes in the pill's middle by where it draws, 39 down, not by the views' middle
     * at 49, which left it 10px high. Before Fresco has the image, the views' middle stands in,
     * and the next look after the wait finds the plate.
     */
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void theCreateTabsPlusGoesInThePillsMiddleByWhereItDraws() {
        FrameLayout tab = new FrameLayout(context);
        android.widget.ImageView holder = new android.widget.ImageView(context);
        tab.addView(holder, new FrameLayout.LayoutParams(144, 98));
        android.widget.ImageView plate = new android.widget.ImageView(context);
        plate.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        ColorDrawable notYet = new ColorDrawable(Color.TRANSPARENT);
        plate.setImageDrawable(new android.graphics.drawable.InsetDrawable(notYet, 36, 11, 36, 31));
        tab.addView(plate, new FrameLayout.LayoutParams(144, 98));
        tab.measure(View.MeasureSpec.makeMeasureSpec(144, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(98, View.MeasureSpec.EXACTLY));
        tab.layout(0, 0, 144, 98);

        assertEquals("with nothing drawn yet the views' middle stands in", 49f,
                SeeThroughBottomBar.iconMiddle(tab), 0f);

        plate.setImageDrawable(new android.graphics.drawable.InsetDrawable(
                new ColorDrawable(Color.WHITE), 36, 11, 36, 31));
        // Well past the wait an empty look gets before the next one.
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("the + was placed by its views' middle, not where it draws", 39f,
                SeeThroughBottomBar.iconMiddle(tab), 0f);
    }

    /** HushGram's proportions: 5% of the width each side, at least 16dp and at most 21dp. */
    @Test
    public void thePillKeepsHushGramsProportions() {
        // A 1080 px phone at 2.8125: 5% of the width.
        assertEquals(54, SeeThroughBottomBar.sidePx(1080, 2.8125f));
        // The S22, 1080 px at 3: 5% of the width, under the 21dp cap.
        assertEquals(54, SeeThroughBottomBar.sidePx(1080, 3f));
        // A narrow screen: at least 16dp.
        assertEquals(32, SeeThroughBottomBar.sidePx(400, 2f));
        // A tablet in landscape, 2960 px at 2.0 (#567): the pill spans the bar the way TikTok
        // spreads its tabs there, with a phone's gap a side. 5% would leave 148 px (74dp) empty.
        assertEquals(42, SeeThroughBottomBar.sidePx(2960, 2f));
        Rect wide = new Rect();
        SeeThroughBottomBar.pillBounds(new Rect(0, 0, 2960, 120), 2f, false, wide);
        assertEquals(2960 - 2 * 42, wide.width());

        Rect out = new Rect();
        SeeThroughBottomBar.pillBounds(new Rect(0, 0, 1080, 150), 2.8125f, false, out);
        assertEquals("the pill stands 4dp above the bar", new Rect(54, -11, 1026, 147), out);
        SeeThroughBottomBar.pillBounds(new Rect(0, 0, 1080, 150), 2.8125f, true, out);
        assertEquals("a compact pill is 2dp slimmer each side", new Rect(54, -5, 1026, 141), out);
        SeeThroughBottomBar.pillBounds(new Rect(0, 0, 1080, 80), 2f, true, out);
        assertEquals("a compact pill stays 40dp tall", 80, out.height());
    }

    /**
     * The S22's bar (1080 x 138 at density 3, 2026-10-27): the Home icon's roof (20 px into the
     * bar) and its name's foot (117 px) touched the lens, the roof poking over it in Compact. The
     * taller pill, the tabs centered on it and the thinner lens inset leave room on both.
     */
    @Test
    public void theHomeTabClearsTheLensOnTheS22sBar() {
        float density = 3f;
        int roof = 20, foot = 117, barHeight = 138;
        for (boolean compact : new boolean[] {false, true}) {
            Rect pill = new Rect();
            SeeThroughBottomBar.pillBounds(new Rect(0, 0, 1080, barHeight), density, compact, pill);
            android.graphics.RectF lens = new android.graphics.RectF();
            assertTrue(SeeThroughBottomBar.lensSpan(new android.graphics.RectF(0, 0, 216, barHeight), pill, 5,
                    density, lens));
            float shift = Math.round(pill.exactCenterY() - barHeight / 2f);
            String which = compact ? "compact" : "standard";
            assertTrue(which + ": the roof touches the lens, " + (roof + shift - lens.top),
                    roof + shift - lens.top >= 3 * density);
            assertTrue(which + ": the name touches the lens, " + (lens.bottom - foot - shift),
                    lens.bottom - foot - shift >= 3 * density);
        }
    }

    /** The feed's layers go up by the pill's rise in step with the room their cell reached. */
    @Test
    public void theLiftCarriesThePillsRiseInStep() {
        assertEquals(150f, VideoOverlayHider.withRise(138f, 138f, 12), 0f);
        assertEquals("half the room, half the rise", 75f, VideoOverlayHider.withRise(69f, 138f, 12), 0f);
        assertEquals("no pill, no rise", 69f, VideoOverlayHider.withRise(69f, 138f, 0), 0f);
        assertEquals("a strip with no height of its own", 50f, VideoOverlayHider.withRise(50f, 0f, 12), 0f);
    }

    /** The choices' values: HushGram's corners, opacity steps and blur strengths. */
    @Test
    public void theChoicesGiveHushGramsSteps() {
        assertEquals(24f, SeeThroughBottomBar.cornerPx("standard", false, 100f, 2f), 0f);
        assertEquals(16f, SeeThroughBottomBar.cornerPx("standard", true, 100f, 2f), 0f);
        assertEquals(40f, SeeThroughBottomBar.cornerPx("rounder", false, 100f, 2f), 0f);
        assertEquals(28f, SeeThroughBottomBar.cornerPx("rounder", true, 100f, 2f), 0f);
        assertEquals(50f, SeeThroughBottomBar.cornerPx("round", false, 100f, 2f), 0f);
        assertEquals("never past half the height", 10f, SeeThroughBottomBar.cornerPx("rounder", false, 20f, 2f), 0f);
        assertEquals(0.5f, SeeThroughBottomBar.opacityScale("clear"), 0f);
        assertEquals(0.75f, SeeThroughBottomBar.opacityScale("light"), 0f);
        assertEquals(1f, SeeThroughBottomBar.opacityScale("standard"), 0f);
        assertEquals(1.35f, SeeThroughBottomBar.opacityScale("frosted"), 0f);
        assertEquals(GlassVideoBlur.BLUR_DP / 2f, GlassVideoBlur.blurDp("light"), 0f);
        assertEquals(GlassVideoBlur.BLUR_DP, GlassVideoBlur.blurDp("standard"), 0f);
        assertEquals(GlassVideoBlur.BLUR_DP * 5f / 3f, GlassVideoBlur.blurDp("strong"), 0.001f);
    }

    /** The bubble swells by 8% midway through a slide and settles back, carrying a finger's swell on. */
    @Test
    public void theBubbleSwellsMidSlideAndSettles() {
        assertEquals(1f, SeeThroughBottomBar.bubbleScale(0, 1f), 0.0001f);
        assertEquals(1f + SeeThroughBottomBar.BUBBLE_SWELL,
                SeeThroughBottomBar.bubbleScale(SeeThroughBottomBar.LENS_SLIDE_MS / 2, 1f), 0.0001f);
        assertEquals(1f, SeeThroughBottomBar.bubbleScale(SeeThroughBottomBar.LENS_SLIDE_MS, 1.08f), 0f);
        assertEquals("a finger's swell carries on", 1.08f, SeeThroughBottomBar.bubbleScale(0, 1.08f), 0.0001f);
    }

    /**
     * Liquid glass when held (#440): a held lens eases out to fully pressed, and let go it springs
     * back past rest once, about a fifth of the way, before landing on rest. A quick tap's release
     * starts from where its press got to, and the press swells the bubble past a slide's own swell.
     */
    @Test
    public void aHeldLensSwellsThenWobblesBackToRest() {
        long in = SeeThroughBottomBar.LIQUID_PRESS_MS, out = SeeThroughBottomBar.LIQUID_RELEASE_MS;
        assertEquals(0f, SeeThroughBottomBar.liquidPress(0, true, 0f), 0f);
        assertEquals("it doesn't ease out", 0.75f, SeeThroughBottomBar.liquidPress(in / 2, true, 0f), 0.0001f);
        assertEquals(1f, SeeThroughBottomBar.liquidPress(in, true, 0f), 0f);
        assertEquals(1f, SeeThroughBottomBar.liquidPress(0, false, 1f), 0.0001f);
        float lowest = 1f;
        for (long ms = 0; ms <= out; ms += 5) {
            float press = SeeThroughBottomBar.liquidPress(ms, false, 1f);
            assertTrue("it bounced past where it started at " + ms + " ms", press <= 1f);
            lowest = Math.min(lowest, press);
        }
        assertEquals("the wobble's dip past rest", -0.23f, lowest, 0.01f);
        assertEquals(0f, SeeThroughBottomBar.liquidPress(out, false, 1f), 0f);
        assertEquals("it jumps onto rest", 0f, SeeThroughBottomBar.liquidPress(out - 1, false, 1f), 0.005f);
        assertTrue("a quick tap let go from fully pressed", SeeThroughBottomBar.liquidPress(10, false, 0.4f) <= 0.4f);

        assertEquals(1f + SeeThroughBottomBar.LIQUID_SWELL, SeeThroughBottomBar.heldBubble(1f, 1f), 0.0001f);
        assertEquals("a slide's bigger swell lost", 1.08f, SeeThroughBottomBar.heldBubble(1.08f, 0.2f), 0.0001f);
        assertTrue("no dip below its size as it wobbles", SeeThroughBottomBar.heldBubble(1f, -0.2f) < 1f);
    }

    /**
     * Liquid glass when held without Slide across the tabs (#440): a finger down on the pill holds
     * the lens and every touch still goes on to TikTok. Sideways it stays held, since there's no
     * slide to start, and it lets go as the finger lifts. A swipe up or down lets go at once. With
     * Slide across the tabs on as well, the slide still starts, and lifting the finger lets go.
     */
    @Test
    public void aFingerOnThePillHoldsTheLensUntilItLifts() {
        Settings.GLASS_LIQUID_HOLD.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabBar(activity, lens);
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888)));
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("nothing watches the window for a hold", slide != null && slide.bar() == bar);

            java.util.List<Integer> passed = new java.util.ArrayList<>();
            android.view.Window.Callback inner = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class},
                    (proxy, method, args) -> {
                        if ("dispatchTouchEvent".equals(method.getName())) {
                            passed.add(((android.view.MotionEvent) args[0]).getActionMasked());
                        }
                        return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    });
            int[] at = new int[2];
            bar.getLocationOnScreen(at);
            float y = at[1] + lens.pillRect.centerY();
            float from = at[0] + middle(bar.getChildAt(1)), to = at[0] + middle(bar.getChildAt(3));
            float slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();
            SeeThroughBottomBar.TabLens held = lens.lens();

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertTrue("the finger didn't hold the lens", held.held);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(
                    java.time.Duration.ofMillis(SeeThroughBottomBar.LIQUID_PRESS_MS));
            assertEquals(1f, held.press(android.os.SystemClock.uptimeMillis()), 0f);
            assertFalse("a hold kept a sideways move from TikTok",
                    slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, to, y), inner));
            assertTrue("moving sideways let go of the lens", held.held);
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, to, y), inner));
            assertFalse("lifting the finger kept the lens held", held.held);
            assertTrue("a hold sent TikTok a cancel", passed.isEmpty());
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(
                    java.time.Duration.ofMillis(SeeThroughBottomBar.LIQUID_RELEASE_MS));
            assertEquals(0f, held.press(android.os.SystemClock.uptimeMillis()), 0f);

            // Up or down first: a swipe on the bar, so the lens lets go at once.
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertTrue(held.held);
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, from, y - slop - 5), inner));
            assertFalse("a swipe up kept the lens held", held.held);
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, from, y - slop - 5), inner));

            // Both switches: the slide still starts, and lifting the finger lets go.
            Settings.GLASS_TAB_SLIDE.save(true);
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertTrue(held.held);
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, from + slop + 5, y), inner));
            assertEquals(GlassTabSlide.SLIDING, slide.state());
            assertTrue("starting the slide let go of the lens", held.held);
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, to, y), inner));
            assertFalse("the slide's end kept the lens held", held.held);
        } finally {
            Settings.GLASS_LIQUID_HOLD.save(false);
            Settings.GLASS_TAB_SLIDE.save(false);
        }
    }

    /**
     * Liquid glass when held (#440): the tab right under a fully held lens is 15% larger, less the
     * further off the lens's middle it is, its own size a lens's width away, and a little smaller
     * as the lens wobbles back past rest. The lens maps into a grown tab's own pixels, where its
     * bend is drawn, and a lens off the tab maps to nothing.
     */
    @Test
    public void theTabUnderAHeldLensGrowsAndTheLensMapsIntoIt() {
        assertEquals(1.15f, SeeThroughBottomBar.tabGrowth(100f, 100f, 200f, 1f), 0.0001f);
        assertEquals(1.075f, SeeThroughBottomBar.tabGrowth(200f, 100f, 200f, 1f), 0.0001f);
        assertEquals(1f, SeeThroughBottomBar.tabGrowth(300f, 100f, 200f, 1f), 0f);
        assertEquals("not held", 1f, SeeThroughBottomBar.tabGrowth(100f, 100f, 200f, 0f), 0f);
        assertTrue("no dip as it wobbles back", SeeThroughBottomBar.tabGrowth(100f, 100f, 200f, -0.2f) < 1f);

        View tab = new View(RuntimeEnvironment.getApplication());
        tab.layout(216, 0, 432, 150);
        // A phone's View pivots on its middle until told otherwise; Robolectric's reads 0.
        tab.setPivotX(108f);
        tab.setPivotY(75f);
        tab.setScaleX(1.15f);
        tab.setScaleY(1.15f);
        android.graphics.RectF out = new android.graphics.RectF();
        assertTrue(SeeThroughBottomBar.TabLens.inTab(tab,
                new android.graphics.RectF(216f + 108f - 108f * 1.15f, 75f - 75f * 1.15f,
                        216f + 108f + 108f * 1.15f, 75f + 75f * 1.15f), out));
        assertEquals(0f, out.left, 0.01f);
        assertEquals(0f, out.top, 0.01f);
        assertEquals(216f, out.right, 0.01f);
        assertEquals(150f, out.bottom, 0.01f);
        assertFalse("a lens two tabs away", SeeThroughBottomBar.TabLens.inTab(tab,
                new android.graphics.RectF(648f, 0f, 864f, 150f), out));
    }

    /**
     * Liquid glass when held (#440): a finger down on a tab away from the selected one brings the
     * lens to it, and the tab under it grows while the selected tab, far off, keeps its size.
     * Let go, the lens slides back to the selected tab and every tab gets its own size back.
     */
    @Test
    public void aHeldLensGoesToTheFingerAndGrowsTheTabUnderIt() {
        Settings.GLASS_LIQUID_HOLD.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabBar(activity, lens);
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
            lens.draw(canvas);
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("nothing watches the window for a hold", slide != null && slide.bar() == bar);
            android.view.Window.Callback inner = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? Boolean.FALSE : null);
            int[] at = new int[2];
            bar.getLocationOnScreen(at);
            float y = at[1] + lens.pillRect.centerY();
            View selected = bar.getChildAt(1), pressed = bar.getChildAt(3);
            SeeThroughBottomBar.TabLens held = lens.lens();

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, at[0] + middle(pressed), y), inner));
            lens.draw(canvas);
            frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS + SeeThroughBottomBar.LIQUID_PRESS_MS);
            assertEquals("the lens stayed off the finger", middle(pressed), held.bounds().centerX(), 2f);
            assertEquals(1f + SeeThroughBottomBar.TAB_SWELL, pressed.getScaleX(), 0.01f);
            assertEquals(pressed.getScaleX(), pressed.getScaleY(), 0f);
            assertEquals("the selected tab, two tabs off, grew", 1f, selected.getScaleX(), 0f);

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, at[0] + middle(pressed), y), inner));
            lens.draw(canvas);
            frames(lens, canvas, SeeThroughBottomBar.LIQUID_RELEASE_MS + SeeThroughBottomBar.LENS_SLIDE_MS);
            assertEquals("the lens didn't go back to the selected tab", middle(selected), held.bounds().centerX(), 2f);
            for (int i = 0; i < bar.getChildCount(); i++) {
                assertEquals("tab " + i + " kept its growth", 1f, bar.getChildAt(i).getScaleX(), 0f);
                assertEquals(1f, bar.getChildAt(i).getScaleY(), 0f);
            }
        } finally {
            Settings.GLASS_LIQUID_HOLD.save(false);
        }
    }

    /**
     * Liquid glass when held without Slide across the tabs: the held lens goes along the bar with
     * the finger, tab to tab, every touch still goes on to TikTok, and letting go sends the lens
     * back to the selected tab.
     */
    @Test
    public void aHeldLensFollowsTheFingerAlongTheBar() {
        Settings.GLASS_LIQUID_HOLD.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabBar(activity, lens);
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
            lens.draw(canvas);
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("nothing watches the window for a hold", slide != null && slide.bar() == bar);
            android.view.Window.Callback inner = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? Boolean.FALSE : null);
            int[] at = new int[2];
            bar.getLocationOnScreen(at);
            float y = at[1] + lens.pillRect.centerY();
            View selected = bar.getChildAt(1), first = bar.getChildAt(2), next = bar.getChildAt(3);
            SeeThroughBottomBar.TabLens held = lens.lens();

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, at[0] + middle(first), y), inner));
            frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS + SeeThroughBottomBar.LIQUID_PRESS_MS);
            assertEquals("the lens stayed off the finger", middle(first), held.bounds().centerX(), 2f);

            assertFalse("the move was kept from TikTok",
                    slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, at[0] + middle(next), y), inner));
            assertEquals(GlassTabSlide.HOLDING, slide.state());
            frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
            assertEquals("the lens didn't follow the finger", middle(next), held.bounds().centerX(), 2f);
            assertEquals(1f + SeeThroughBottomBar.TAB_SWELL, next.getScaleX(), 0.01f);

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, at[0] + middle(next), y), inner));
            assertEquals(GlassTabSlide.IDLE, slide.state());
            frames(lens, canvas, SeeThroughBottomBar.LIQUID_RELEASE_MS + SeeThroughBottomBar.LENS_SLIDE_MS);
            assertEquals("the lens didn't go back to the selected tab", middle(selected), held.bounds().centerX(), 2f);
        } finally {
            Settings.GLASS_LIQUID_HOLD.save(false);
        }
    }

    /**
     * Slide across the tabs: a finger down on the pill goes on to TikTok; once it moves sideways
     * past the slop TikTok gets a cancel, the lens follows the finger, and lifting it opens the tab
     * under it. A finger that goes up or down first is never a slide.
     */
    @Test
    public void aSidewaysFingerOnThePillOpensTheTabItEndsOn() {
        Settings.GLASS_TAB_SLIDE.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            LinearLayout bar = tabBar(activity, lens);
            boolean[] clicked = new boolean[5];
            for (int i = 0; i < 5; i++) {
                int tab = i;
                bar.getChildAt(i).setOnClickListener(view -> clicked[tab] = true);
            }
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888)));
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("no slide watches the window", slide != null && slide.bar() == bar);

            java.util.List<Integer> passed = new java.util.ArrayList<>();
            android.view.Window.Callback inner = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class},
                    (proxy, method, args) -> {
                        if ("dispatchTouchEvent".equals(method.getName())) {
                            passed.add(((android.view.MotionEvent) args[0]).getActionMasked());
                        }
                        return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    });
            int[] at = new int[2];
            bar.getLocationOnScreen(at);
            float y = at[1] + lens.pillRect.centerY();
            float from = at[0] + middle(bar.getChildAt(1)), to = at[0] + middle(bar.getChildAt(3));
            float slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertEquals(GlassTabSlide.WATCHING, slide.state());
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, from + slop + 5, y), inner));
            assertEquals(GlassTabSlide.SLIDING, slide.state());
            assertEquals("TikTok never had its cancel",
                    Arrays.asList(android.view.MotionEvent.ACTION_CANCEL), passed);
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, to, y), inner));
            assertEquals(to - at[0], lens.lens().dragX, 0.5f);
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, to, y), inner));
            assertTrue("the tab the finger ended on didn't open", clicked[3]);
            assertFalse(clicked[1]);
            assertTrue("the lens stayed on the finger", Float.isNaN(lens.lens().dragX));
            assertEquals(GlassTabSlide.IDLE, slide.state());

            // Up or down first: TikTok's.
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, from, y - slop - 5), inner));
            assertEquals(GlassTabSlide.REFUSED, slide.state());
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, to, y - slop - 5), inner));
            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, to, y), inner));
        } finally {
            Settings.GLASS_TAB_SLIDE.save(false);
        }
    }

    /**
     * Slide across the tabs on TikTok's own bar, no glass anywhere (#416): the lens follows the
     * finger over the bar's whole width and lifting it opens the tab under it.
     */
    @Test
    public void slideAcrossTheTabsWorksOnABarWithoutGlass() {
        Settings.GLASS_TAB_SLIDE.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.ColorLensBackground lens =
                    new SeeThroughBottomBar.ColorLensBackground(Color.BLACK, false, density);
            LinearLayout bar = tabBar(activity, lens);
            boolean[] clicked = new boolean[5];
            for (int i = 0; i < 5; i++) {
                int tab = i;
                bar.getChildAt(i).setOnClickListener(view -> clicked[tab] = true);
            }
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888)));
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("no slide watches the window", slide != null && slide.bar() == bar);

            android.view.Window.Callback inner = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class},
                    (proxy, method, args) -> method.getReturnType() == boolean.class ? Boolean.FALSE : null);
            int[] at = new int[2];
            bar.getLocationOnScreen(at);
            float y = at[1] + 75;
            float from = at[0] + middle(bar.getChildAt(1)), to = at[0] + middle(bar.getChildAt(3));
            float slop = android.view.ViewConfiguration.get(activity).getScaledTouchSlop();

            assertFalse(slide.onTouch(touch(android.view.MotionEvent.ACTION_DOWN, from, y), inner));
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, from + slop + 5, y), inner));
            assertEquals(GlassTabSlide.SLIDING, slide.state());
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_MOVE, to, y), inner));
            assertEquals("the lens isn't on the finger", to - at[0], lens.lens().dragX, 0.5f);
            assertTrue(slide.onTouch(touch(android.view.MotionEvent.ACTION_UP, to, y), inner));
            assertTrue("the tab the finger ended on didn't open", clicked[3]);
            assertFalse(clicked[1]);
        } finally {
            Settings.GLASS_TAB_SLIDE.save(false);
        }
    }

    /**
     * Slide across the tabs turned on while the bar stands still (#416): nothing redraws a plain
     * pill over a playing video, so the window's next frame hooks the slide in.
     */
    @Test
    public void slideAcrossTheTabsTurnedOnLaterNeedsNoRedrawOfTheBar() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            float density = activity.getResources().getDisplayMetrics().density;
            SeeThroughBottomBar.ColorLensBackground lens =
                    new SeeThroughBottomBar.ColorLensBackground(Color.BLACK, false, density);
            LinearLayout bar = tabBar(activity, lens);
            FrameLayout root = new FrameLayout(activity);
            root.addView(bar, new FrameLayout.LayoutParams(1080, 150));
            activity.setContentView(root);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            lens.setBounds(0, 0, 1080, 150);
            lens.draw(new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888)));
            assertTrue("a slide watched the window with the switch off",
                    GlassTabSlide.installedIn(activity.getWindow()) == null);

            Settings.GLASS_TAB_SLIDE.save(true);
            bar.getViewTreeObserver().dispatchOnPreDraw();
            GlassTabSlide slide = GlassTabSlide.installedIn(activity.getWindow());
            assertTrue("the slide waited for the bar to redraw", slide != null && slide.bar() == bar);
        }
    }

    private static android.view.MotionEvent touch(int action, float x, float y) {
        long now = android.os.SystemClock.uptimeMillis();
        return android.view.MotionEvent.obtain(now, now, action, x, y, 0);
    }

    /** {@code ms} of frames 10 ms apart, each one a draw, the way a running slide asks for them. */
    private static void frames(SeeThroughBottomBar.GlassLensBackground lens, android.graphics.Canvas canvas, long ms) {
        assertEquals("frames come 10 ms apart", 0, ms % 10);
        for (long done = 0; done < ms; done += 10) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10));
            lens.draw(canvas);
        }
    }

    /**
     * The lens sits behind the selected tab, in from the pill's top and bottom and the tab's
     * sides, and with animations off it jumps straight to the next tab picked. A selection change
     * is noticed before the next frame, and the listener that notices it goes once the bar has
     * another background.
     */
    @Test
    public void theLensFollowsTheSelectedTabAndLetsGoOfTheBarAfterwards() {
        animatorScale(0f);
        try {
            float density = context.getResources().getDisplayMetrics().density;
            float inset = SeeThroughBottomBar.LENS_INSET_DP * density;
            SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
            assertTrue("an empty lens before any draw", lens.lensBounds().isEmpty());
            LinearLayout bar = tabBar(context, lens);
            Rect pill = lens.getDrawable().getBounds();
            android.graphics.Canvas canvas = new android.graphics.Canvas(
                    android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));

            lens.draw(canvas);
            assertEquals(lensAt(bar, 1),
                    lens.lensBounds());
            assertFalse(lens.selectionMoved(bar));
            assertTrue("nothing watches the bar for a new tab", hasPreDrawListeners(bar));

            select(bar, 3);
            assertTrue(lens.selectionMoved(bar));
            assertFalse("the lens held up a frame", bar.getViewTreeObserver().dispatchOnPreDraw());
            lens.draw(canvas);
            assertEquals("with animations off the lens jumps",
                    lensAt(bar, 3),
                    lens.lensBounds());
            assertFalse(lens.selectionMoved(bar));

            // The first tab: the lens keeps inside the pill's rounded end.
            select(bar, 0);
            lens.draw(canvas);
            assertEquals(lensAt(bar, 0).left, lens.lensBounds().left, 0.001f);
            assertTrue("the lens ran into the pill's end", lens.lensBounds().left >= pill.left + inset - 0.001f);

            // No tab selected: the glass alone.
            select(bar, -1);
            assertTrue(lens.selectionMoved(bar));
            lens.draw(canvas);
            assertTrue(lens.lensBounds().isEmpty());
            assertFalse(lens.selectionMoved(bar));

            bar.setBackground(new ColorDrawable(Color.BLACK));
            bar.getViewTreeObserver().dispatchOnPreDraw();
            assertFalse("the lens kept watching a bar it no longer draws", hasPreDrawListeners(bar));
        } finally {
            animatorScale(1f);
        }
    }

    /** With animations on, the lens slides to the next tab, quick off the mark and easing in. */
    @Test
    public void withAnimationsOnTheLensSlidesToTheNextTab() {
        animatorScale(1f);
        float density = context.getResources().getDisplayMetrics().density;
        float inset = SeeThroughBottomBar.LENS_INSET_DP * density;
        SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
        LinearLayout bar = tabBar(context, lens);
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));

        lens.draw(canvas);
        assertEquals("the first draw puts the lens in place, no slide in from nowhere",
                lensAt(bar, 1).left, lens.lensBounds().left, 0.001f);

        select(bar, 3);
        lens.draw(canvas);
        assertEquals("the slide starts where the lens was", lensAt(bar, 1).left, lens.lensBounds().left, 0.001f);

        frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS / 2);
        // Halfway through the time, a cubic ease-out is seven eighths of the way there.
        assertEquals(lensAt(bar, 1).left + (lensAt(bar, 3).left - lensAt(bar, 1).left) * 0.875f, lens.lensBounds().left, 0.5f);

        frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
        assertEquals(lensAt(bar, 3).left, lens.lensBounds().left, 0.001f);
        assertEquals(lensAt(bar, 3).right, lens.lensBounds().right, 0.001f);
    }

    /**
     * Picking a tab can hand the bar a new lens. It slides on from where the bar's last lens was
     * moments ago, and a lens that comes back after a while just appears behind its tab.
     */
    @Test
    public void aNewLensSlidesOnFromWhereTheBarsLastLensWas() {
        animatorScale(1f);
        float density = context.getResources().getDisplayMetrics().density;
        SeeThroughBottomBar.GlassLensBackground first = new SeeThroughBottomBar.GlassLensBackground(density);
        LinearLayout bar = tabBar(context, first);
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
        first.draw(canvas);
        assertEquals(lensAt(bar, 1).left, first.lensBounds().left, 0.001f);

        select(bar, 3);
        SeeThroughBottomBar.GlassLensBackground second = new SeeThroughBottomBar.GlassLensBackground(density);
        bar.setBackground(second);
        second.setBounds(0, 0, 1080, 150);
        second.draw(canvas);
        assertEquals("the new lens jumped instead of sliding on", lensAt(bar, 1).left, second.lensBounds().left, 0.001f);
        frames(second, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
        assertEquals(lensAt(bar, 3).left, second.lensBounds().left, 0.001f);

        // The bar takes another look for a while, with frames going by, then the glass again.
        bar.setBackground(new ColorDrawable(Color.BLACK));
        bar.getViewTreeObserver().dispatchOnPreDraw();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(SeeThroughBottomBar.LENS_MEMORY_MS + 1));
        bar.getViewTreeObserver().dispatchOnPreDraw();
        select(bar, 0);
        SeeThroughBottomBar.GlassLensBackground third = new SeeThroughBottomBar.GlassLensBackground(density);
        bar.setBackground(third);
        third.setBounds(0, 0, 1080, 150);
        third.draw(canvas);
        assertEquals("a lens back after a while slid in from an old spot",
                lensAt(bar, 0).left, third.lensBounds().left, 0.001f);
    }

    /**
     * A still screen draws nothing, so a lens that sat behind its tab for a while had last been
     * drawn long before the next tap. The lens that replaced it then jumped (S22, 2026-10-23, #231).
     * The frame after the tap counts as the old lens's last moment on screen.
     */
    @Test
    public void aNewLensSlidesOnAfterTheOldOneSatStillForAWhile() {
        animatorScale(1f);
        float density = context.getResources().getDisplayMetrics().density;
        float inset = SeeThroughBottomBar.LENS_INSET_DP * density;
        SeeThroughBottomBar.GlassLensBackground first = new SeeThroughBottomBar.GlassLensBackground(density);
        LinearLayout bar = tabBar(context, first);
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
        first.draw(canvas);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(SeeThroughBottomBar.LENS_MEMORY_MS * 3));

        select(bar, 3);
        SeeThroughBottomBar.GlassLensBackground second = new SeeThroughBottomBar.GlassLensBackground(density);
        bar.setBackground(second);
        second.setBounds(0, 0, 1080, 150);
        bar.getViewTreeObserver().dispatchOnPreDraw();
        second.draw(canvas);
        assertEquals("the new lens jumped after a still screen", lensAt(bar, 1).left, second.lensBounds().left, 0.001f);
        frames(second, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
        assertEquals(lensAt(bar, 3).left, second.lensBounds().left, 0.001f);
    }

    /** A frame with no tab selected between two taps doesn't make the lens jump either. */
    @Test
    public void theLensSlidesOnPastAFrameWithNoTabAfterSittingStill() {
        animatorScale(1f);
        float density = context.getResources().getDisplayMetrics().density;
        float inset = SeeThroughBottomBar.LENS_INSET_DP * density;
        SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
        LinearLayout bar = tabBar(context, lens);
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
        lens.draw(canvas);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(SeeThroughBottomBar.LENS_MEMORY_MS * 3));

        select(bar, -1);
        bar.getViewTreeObserver().dispatchOnPreDraw();
        lens.draw(canvas);
        assertTrue(lens.lensBounds().isEmpty());
        select(bar, 3);
        bar.getViewTreeObserver().dispatchOnPreDraw();
        lens.draw(canvas);
        assertEquals("the lens jumped past a frame with no tab", lensAt(bar, 1).left, lens.lensBounds().left, 0.001f);
        frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
        assertEquals(lensAt(bar, 3).left, lens.lensBounds().left, 0.001f);
    }

    /**
     * TikTok's main thread stalls for a few hundred ms building a tab's page the first time it
     * opens, and a slide timed by the clock alone finished unseen: the frame after the stall
     * showed the lens already behind the new tab (S22, 2026-10-23, the first tap from Home onto
     * Inbox, #231). The slide carries on from where it was shown, and a bar out of sight for
     * longer than its memory lets the slide finish.
     */
    @Test
    public void aSlideCarriesOnPastAStalledMainThread() {
        animatorScale(1f);
        float density = context.getResources().getDisplayMetrics().density;
        SeeThroughBottomBar.GlassLensBackground lens = new SeeThroughBottomBar.GlassLensBackground(density);
        LinearLayout bar = tabBar(context, lens);
        android.graphics.Canvas canvas = new android.graphics.Canvas(
                android.graphics.Bitmap.createBitmap(1080, 150, android.graphics.Bitmap.Config.ARGB_8888));
        lens.draw(canvas);

        select(bar, 3);
        lens.draw(canvas);
        assertEquals(lensAt(bar, 1).left, lens.lensBounds().left, 0.001f);
        // The stall: no frame at all for longer than the whole slide.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(SeeThroughBottomBar.LENS_SLIDE_MS + 10));
        lens.draw(canvas);
        float left = lens.lensBounds().left;
        assertTrue("the slide finished unseen during the stall: " + left, left < lensAt(bar, 1).left + (lensAt(bar, 3).left - lensAt(bar, 1).left) * 0.25f);
        assertTrue("the slide stood still after the stall: " + left, left > lensAt(bar, 1).left);
        frames(lens, canvas, SeeThroughBottomBar.LENS_SLIDE_MS);
        assertEquals(lensAt(bar, 3).left, lens.lensBounds().left, 0.001f);

        // A slide under way when the bar went out of sight for longer than its memory.
        select(bar, 0);
        lens.draw(canvas);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(SeeThroughBottomBar.LENS_MEMORY_MS + 10));
        lens.draw(canvas);
        assertEquals("a slide resumed after the bar was out of sight",
                lensAt(bar, 0).left, lens.lensBounds().left, 0.001f);
    }

    @Test
    public void aBackgroundTikTokSetInTheMeantimeIsNotOverwrittenOnTheWayBack() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            VideoOverlayHider.applyTo(activity);
            ColorDrawable theirs = new ColorDrawable(Color.RED);
            scene.bar.setBackground(theirs);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertSame(theirs, scene.bar.getBackground());
            assertEquals(View.VISIBLE, scene.spacer.getVisibility());
        }
    }

    @Test
    public void aSpacerTikTokHadAlreadyRemovedStaysRemovedWhenTheSwitchGoesOff() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.GONE, Color.BLACK);
            VideoOverlayHider.applyTo(activity);
            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());
        }
    }

    private static final int BAND_ID = 0x7f0a0c30;

    /**
     * The Following tab (#232): TikTok sizes a band at the foot of that feed to the bar's height
     * and paints it with the theme's background, so with the bar clear the video still ended at
     * a black strip there. The band goes invisible, keeps the height TikTok writes into it, and
     * comes back with the switch off. A page without one isn't called a broken hook.
     */
    @Test
    public void theFollowingFeedsBandUnderTheBarGoesAndComesBack() {
        VideoOverlayHider.resolveForTests("48.1.3:wzs", BAND_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.GONE, Color.BLACK);
            View band = new View(activity);
            band.setId(BAND_ID);
            band.setBackgroundColor(Color.BLACK);
            scene.root.addView(band, 1, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));

            VideoOverlayHider.applyTo(activity);
            assertEquals("the band still covers the video under the clear bar",
                    View.INVISIBLE, band.getVisibility());
            // TikTok writes the bar's height into it again whenever the bar changes.
            band.getLayoutParams().height = 140;
            band.requestLayout();
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.INVISIBLE, band.getVisibility());
            assertEquals(140, band.getLayoutParams().height);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.VISIBLE, band.getVisibility());

            scene.root.removeView(band);
            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            HookStatus.clear();
            VideoOverlayHider.applyTo(activity);
            assertTrue("a page without the band called the overlay hooks broken: "
                            + HookStatus.missing("overlay"),
                    HookStatus.missing("overlay").stream().noneMatch(line -> line.contains("48.1.3:wzs")));
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:wzs", 0);
            HookStatus.clear();
        }
    }

    @Test
    public void theSpacerIsPutBackWhenTheCollapseMovedTheCaptionUnderTheBar() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            scene.bar.layout(0, 900, 1080, 1000);
            // With the spacer in place the caption frame ends above the bar.
            scene.anchor.layout(0, 700, 1080, 880);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());

            // The collapse let the cell grow and TikTok's layout carried the caption down with it.
            scene.anchor.layout(0, 800, 1080, 1000);
            VideoOverlayHider.applyTo(activity);
            assertEquals("the spacer must come back when the caption ended up under the bar",
                    View.VISIBLE, scene.spacer.getVisibility());
            assertFalse(SeeThroughBottomBar.collapseAllowed());
            assertEquals("the bar stays clear",
                    Color.TRANSPARENT, ((ColorDrawable) scene.bar.getBackground()).getColor());

            // Later passes leave the spacer be while this video is shown, or until the switch is
            // turned off and on again.
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.VISIBLE, scene.spacer.getVisibility());
            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertTrue(SeeThroughBottomBar.collapseAllowed());
            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());
        }
    }

    /** One feed cell with its spacer and caption frame, stacked in a pager page by page. */
    private static final class Page {
        final FrameLayout cell;
        final View spacer;
        final View anchor;

        Page(Activity activity, FrameLayout pager) {
            cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            spacer = new View(activity);
            spacer.setId(SPACER_ID);
            cell.addView(spacer);
            anchor = new FrameLayout(activity);
            anchor.setId(ANCHOR_ID);
            cell.addView(anchor);
            pager.addView(cell);
        }
    }

    /** A pager of {@code count} cells under a bar at 900 to 1000, each caption clear of it. */
    private static Page[] feed(Activity activity, int count) {
        FrameLayout root = new FrameLayout(activity);
        FrameLayout pager = new FrameLayout(activity);
        root.addView(pager);
        Page[] pages = new Page[count];
        for (int i = 0; i < count; i++) pages[i] = new Page(activity, pager);
        View bar = new FrameLayout(activity);
        bar.setId(BAR_ID);
        bar.setBackgroundColor(Color.BLACK);
        root.addView(bar);
        activity.setContentView(root);
        root.layout(0, 0, 1080, 1000);
        pager.layout(0, 0, 1080, 1000);
        bar.layout(0, 900, 1080, 1000);
        for (Page page : pages) {
            page.cell.layout(0, 0, 1080, 1000);
            page.spacer.layout(0, 864, 1080, 1000);
            page.anchor.layout(0, 700, 1080, 880);
        }
        return pages;
    }

    /**
     * Swipes to {@code shown}: it sits on the pager's top and the rest wait a page away. Two
     * passes, the one that sees the new cell and the one its layout runs.
     */
    private static void swipeTo(Activity activity, Page[] pages, int shown) {
        for (int i = 0; i < pages.length; i++) pages[i].cell.setTranslationY((i - shown) * 1000f);
        VideoOverlayHider.applyTo(activity);
        VideoOverlayHider.applyTo(activity);
    }

    /**
     * The collapse carries the shown video's caption under the bar: the spacer comes back, and
     * with it TikTok lays the caption out clear of the bar again.
     */
    private static void captionGoesUnder(Activity activity, Page page) {
        assertEquals("the video didn't get the collapse", View.GONE, page.spacer.getVisibility());
        page.anchor.layout(0, 800, 1080, 1000);
        VideoOverlayHider.applyTo(activity);
        assertEquals("the spacer must come back for this video", View.VISIBLE, page.spacer.getVisibility());
        page.anchor.layout(0, 700, 1080, 880);
        VideoOverlayHider.applyTo(activity);
        assertEquals("the spacer stays while this video is shown", View.VISIBLE, page.spacer.getVisibility());
    }

    /**
     * #582: one video whose caption went under the bar with the spacer collapsed kept the spacer
     * for the rest of the session, so videos stopped above the clear tabs until TikTok was
     * restarted or repatched. The spacer now stays for that video only, and a video that keeps
     * the collapse starts the count toward ending it for good over.
     */
    @Test
    public void oneVideoThatPutsItsCaptionUnderTheBarKeepsTheSpacerForItselfOnly() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Page[] pages = feed(activity, SeeThroughBottomBar.REFUSALS_FOR_GOOD + 1);

            swipeTo(activity, pages, 0);
            captionGoesUnder(activity, pages[0]);
            swipeTo(activity, pages, 1);
            assertTrue("one video ended the collapse for the session", SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, pages[1].spacer.getVisibility());
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, pages[1].spacer.getVisibility());

            // TikTok reuses the first cell for a later video. Counted from the one that kept the
            // collapse, these are the first ones in a row again, so it carries on.
            for (int i = 1; i < SeeThroughBottomBar.REFUSALS_FOR_GOOD; i++) {
                swipeTo(activity, pages, i == 1 ? 0 : i);
                captionGoesUnder(activity, pages[i == 1 ? 0 : i]);
            }
            int next = SeeThroughBottomBar.REFUSALS_FOR_GOOD;
            swipeTo(activity, pages, next);
            assertTrue("the video that kept the collapse didn't start the count over",
                    SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, pages[next].spacer.getVisibility());
        }
    }

    /**
     * A layout that anchors the caption to the cell's bottom puts it under the bar on every
     * video. That many in a row end the collapse until the switch goes off, and the bar stays clear.
     */
    @Test
    public void videosInARowThatPutTheirCaptionUnderTheBarEndTheCollapseForGood() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Page[] pages = feed(activity, SeeThroughBottomBar.REFUSALS_FOR_GOOD + 1);
            for (int i = 0; i < SeeThroughBottomBar.REFUSALS_FOR_GOOD; i++) {
                swipeTo(activity, pages, i);
                captionGoesUnder(activity, pages[i]);
            }
            int last = SeeThroughBottomBar.REFUSALS_FOR_GOOD;
            swipeTo(activity, pages, last);
            assertFalse("a layout that anchors the caption to the cell's bottom kept collapsing",
                    SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.VISIBLE, pages[last].spacer.getVisibility());
            View bar = activity.findViewById(BAR_ID);
            assertEquals("the bar stays clear",
                    Color.TRANSPARENT, ((ColorDrawable) bar.getBackground()).getColor());

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            assertEquals("off and on again didn't give the collapse back",
                    View.GONE, pages[last].spacer.getVisibility());
        }
    }

    @Test
    public void aCaptionThatStaysAboveTheBarKeepsTheCollapse() {
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            Scene scene = new Scene(activity, View.VISIBLE, Color.BLACK);
            scene.bar.layout(0, 900, 1080, 1000);
            scene.anchor.layout(0, 700, 1080, 880);
            VideoOverlayHider.applyTo(activity);
            VideoOverlayHider.applyTo(activity);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, scene.spacer.getVisibility());
            assertTrue(SeeThroughBottomBar.collapseAllowed());
        }
    }

    private static final int STRIP_ID = 0x7f0a0c24;
    private static final int SEEK_BAR_ID = 0x7f0a0c2f;
    private static final int COLUMN_ID = 0x7f0a0c25;
    private static final int LAYER_ID = 0x7f0a0c26;

    /**
     * The main feed as the S22 lays it out (2026-10-13): the cell's own spacer is already gone,
     * and the room kept for the bar is the 138 px strip under the pager in a 2181 px column, with
     * the bar over it. The strip goes, the pager gets its room once the column is laid out again,
     * and the cell's widget layer goes up by the same 138 so the caption stays where it was. The
     * guard, measuring after that lift, keeps the collapse. Off puts the strip and the layer back.
     */
    @Test
    public void theMainFeedStripGoesAndTheCaptionStaysAboveTheBar() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        VideoOverlayHider.resolveForTests("video_seek_bar", SEEK_BAR_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            column.addView(cell, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            FrameLayout layer = new FrameLayout(activity);
            layer.setId(LAYER_ID);
            cell.addView(layer);
            View anchor = new FrameLayout(activity);
            anchor.setId(ANCHOR_ID);
            layer.addView(anchor, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 161, android.view.Gravity.BOTTOM));
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            View seekBar = new View(activity);
            seekBar.setId(SEEK_BAR_ID);
            FrameLayout.LayoutParams seekAt = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 79, android.view.Gravity.BOTTOM);
            seekAt.bottomMargin = 101;
            root.addView(seekBar, seekAt);
            activity.setContentView(root);
            layOut(root);
            assertEquals(1882, anchor.getTop() + cell.getTop());

            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, strip.getVisibility());
            // The pass gives the pager the room and lifts the layer by it before the frame is
            // drawn; lifted a pass later, the caption sat 138 low over the bar in between (#232).
            assertEquals("the pager didn't get the room", 2181, cell.getHeight());
            assertEquals("the room came without the lift", -138f, layer.getTranslationY(), 0f);

            layOut(root);
            assertEquals(2181, cell.getHeight());
            VideoOverlayHider.applyTo(activity);
            assertEquals(-138f, layer.getTranslationY(), 0f);
            assertEquals("the caption ends where it did, on the bar's top edge",
                    2043f, anchor.getBottom() + layer.getTranslationY(), 0f);
            assertTrue("the guard kept the collapse", SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, strip.getVisibility());
            assertEquals(Color.TRANSPARENT, ((ColorDrawable) bar.getBackground()).getColor());

            // A floating pill stands above the bar, and the caption ends on its top instead.
            Settings.FLOATING_BOTTOM_BAR.save(true);
            VideoOverlayHider.applyTo(activity);
            VideoOverlayHider.applyTo(activity);
            int rise = SeeThroughBottomBar.riseOver(bar);
            assertEquals(Math.round(4 * activity.getResources().getDisplayMetrics().density), rise);
            assertEquals("the caption ends on the pill's top", 2043f - rise,
                    anchor.getBottom() + layer.getTranslationY(), 0f);
            assertEquals("the progress line rides on the pill's top",
                    -(rise + Math.round(4 * activity.getResources().getDisplayMetrics().density)),
                    seekBar.getTranslationY(), 0f);
            assertEquals("the strip over the video was painted", 0,
                    ((SeeThroughBottomBar.FloatingBackground) bar.getBackground()).strip());
            // Home's Community grid: the feed's cells sit beside the page in front, which stops at
            // the bar's top, so the strip the pill stands in takes the bar's color (#436).
            column.setTranslationX(root.getWidth());
            VideoOverlayHider.applyTo(activity);
            assertEquals("the pill stood over the grid's last row", Color.BLACK,
                    ((SeeThroughBottomBar.FloatingBackground) bar.getBackground()).strip());
            column.setTranslationX(0f);
            VideoOverlayHider.applyTo(activity);
            assertEquals("the strip stayed over the video", 0,
                    ((SeeThroughBottomBar.FloatingBackground) bar.getBackground()).strip());
            Settings.FLOATING_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            VideoOverlayHider.applyTo(activity);
            assertEquals("the rise outlived the pill", -138f, layer.getTranslationY(), 0f);
            assertEquals("the progress line stayed up without the pill", 0f, seekBar.getTranslationY(), 0f);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.VISIBLE, strip.getVisibility());
            assertEquals(0f, layer.getTranslationY(), 0f);
        } finally {
            Settings.FLOATING_BOTTOM_BAR.save(false);
            VideoOverlayHider.resolveForTests("video_seek_bar", 0);
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
        }
    }

    /**
     * #436: a painted strip fills the band the pill stands in above the bar, the bar's whole
     * width, and nothing over it; TikTok's own solid bar color is the strip's, white or black by
     * the tabs' ink without one.
     */
    @Test
    public void aPaintedStripFillsTheBandThePillStandsIn() {
        SeeThroughBottomBar.FloatingBackground background = new SeeThroughBottomBar.FloatingBackground(2f);
        background.setBounds(0, 40, 400, 140);
        int rise = Math.round(SeeThroughBottomBar.PILL_RISE_DP * 2f);
        java.util.List<float[]> strips = new java.util.ArrayList<>();
        android.graphics.Canvas recorder = new android.graphics.Canvas() {
            @Override
            public void drawRect(float left, float top, float right, float bottom, android.graphics.Paint paint) {
                if (bottom == 40f) strips.add(new float[]{left, top, right, bottom, paint.getColor()});
            }
        };
        background.draw(recorder);
        assertTrue("an unpainted strip was drawn", strips.isEmpty());
        background.setStrip(Color.WHITE);
        background.draw(recorder);
        assertEquals(1, strips.size());
        assertTrue(Arrays.toString(strips.get(0)), Arrays.equals(
                new float[]{0f, 40f - rise, 400f, 40f, (float) Color.WHITE}, strips.get(0)));

        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout bar = new FrameLayout(activity);
        bar.setBackgroundColor(0xFF161823);
        SeeThroughBottomBar.setBackgroundClear(bar, true, true);
        assertEquals("TikTok's bar color", 0xFF161823, SeeThroughBottomBar.stripColor(bar));
        FrameLayout seeThrough = new FrameLayout(activity);
        seeThrough.setBackgroundColor(0x40FFFFFF);
        SeeThroughBottomBar.setBackgroundClear(seeThrough, true, true);
        assertEquals("light tabs on a see-through bar", Color.BLACK, SeeThroughBottomBar.stripColor(seeThrough));
        SeeThroughBottomBar.paintRiseStrip(bar, true);
        assertEquals(0xFF161823, ((SeeThroughBottomBar.FloatingBackground) bar.getBackground()).strip());
        SeeThroughBottomBar.paintRiseStrip(bar, false);
        assertEquals(0, ((SeeThroughBottomBar.FloatingBackground) bar.getBackground()).strip());
        SeeThroughBottomBar.setBackgroundClear(bar, false, false);
        SeeThroughBottomBar.setBackgroundClear(seeThrough, false, false);
    }

    private static final int LIVE_NAME_ID = 0x7f0a0c27;

    /**
     * A LIVE preview in For You (#250, the reporter's S23 Ultra layout): the cell has no widget
     * layer, and the room's name and card sit in a cell-wide layer of their own, laid out against
     * the cell's bottom. That layer goes up by the strip's height like a video's widget layer, the
     * picture behind it stays where it is, and off puts it back.
     */
    @Test
    public void aLivePreviewsCardStaysAboveTheBar() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        VideoOverlayHider.resolveForTests("tv_live_nickname", LIVE_NAME_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            column.addView(cell, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            View picture = new FrameLayout(activity);
            cell.addView(picture);
            FrameLayout info = new FrameLayout(activity);
            cell.addView(info);
            FrameLayout card = new FrameLayout(activity);
            info.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 305, android.view.Gravity.BOTTOM));
            View name = new View(activity);
            name.setId(LIVE_NAME_ID);
            card.addView(name, new FrameLayout.LayoutParams(191, 62));
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            layOut(root);
            assertEquals(2043, card.getBottom());

            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, strip.getVisibility());
            assertEquals(2181, cell.getHeight());
            assertEquals("the LIVE card went under the bar with the room", -138f, info.getTranslationY(), 0f);
            assertEquals("the picture fills the room", 0f, picture.getTranslationY(), 0f);

            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals("the card ends where it did, on the bar's top edge",
                    2043f, card.getBottom() + info.getTranslationY(), 0f);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.VISIBLE, strip.getVisibility());
            assertEquals(0f, info.getTranslationY(), 0f);
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
            VideoOverlayHider.resolveForTests("tv_live_nickname", 0);
        }
    }

    private static final int DRAMA_TIPS_ID = 0x7f0a0c28;

    /**
     * A mini drama in For You (#250): its "Tap to watch this drama" row and title sit in a layer
     * beside the widget layer, so both go up by the strip's height, and a cell whose drama row
     * TikTok left gone keeps that layer where it is.
     */
    @Test
    public void aDramasInfoBesideTheWidgetLayerGoesUpWithIt() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        VideoOverlayHider.resolveForTests("tv_drama_tips", DRAMA_TIPS_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            StackedPager pager = new StackedPager(activity);
            column.addView(pager, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            FrameLayout[] layers = new FrameLayout[2];
            FrameLayout[] infos = new FrameLayout[2];
            View[] tips = new View[2];
            for (int i = 0; i < 2; i++) {
                FrameLayout cell = new FrameLayout(activity);
                cell.setId(CELL_ID);
                layers[i] = new FrameLayout(activity);
                layers[i].setId(LAYER_ID);
                cell.addView(layers[i]);
                infos[i] = new FrameLayout(activity);
                cell.addView(infos[i]);
                tips[i] = new View(activity);
                tips[i].setId(DRAMA_TIPS_ID);
                infos[i].addView(tips[i], new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, 62, android.view.Gravity.BOTTOM));
                pager.addView(cell);
            }
            tips[1].setVisibility(View.GONE);
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, strip.getVisibility());
            assertEquals(-138f, layers[0].getTranslationY(), 0f);
            assertEquals("the drama row went under the bar with the room", -138f, infos[0].getTranslationY(), 0f);
            assertEquals("a layer with no drama row shown stays put", 0f, infos[1].getTranslationY(), 0f);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(0f, infos[0].getTranslationY(), 0f);
            assertEquals(0f, layers[0].getTranslationY(), 0f);
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
            VideoOverlayHider.resolveForTests("tv_drama_tips", 0);
        }
    }

    private static final int SWIPE_HINT_ID = 0x7f0a95f2;

    /**
     * A suggested account card in For You (#261, S22 2026-10-27): the page has no cell id and its
     * "Swipe up to skip" line sits on the page's bottom edge inside one full-size layout, so that
     * layout goes up by the strip's height. A card whose line TikTok left gone stays put.
     */
    @Test
    public void aCardsSwipeHintGoesUpWithTheRoom() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        VideoOverlayHider.resolveForTests("tv_swipe_up", SWIPE_HINT_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            StackedPager pager = new StackedPager(activity);
            column.addView(pager, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            FrameLayout layer = new FrameLayout(activity);
            layer.setId(LAYER_ID);
            cell.addView(layer);
            View cellHint = new View(activity);
            cellHint.setId(SWIPE_HINT_ID);
            cell.addView(cellHint);
            pager.addView(cell);
            FrameLayout[] cards = new FrameLayout[2];
            View[] hints = new View[2];
            for (int i = 0; i < 2; i++) {
                FrameLayout page = new FrameLayout(activity);
                cards[i] = new FrameLayout(activity);
                page.addView(cards[i]);
                hints[i] = new View(activity);
                hints[i].setId(SWIPE_HINT_ID);
                cards[i].addView(hints[i], new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, 51, android.view.Gravity.BOTTOM));
                pager.addView(page);
            }
            hints[1].setVisibility(View.GONE);
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals(View.GONE, strip.getVisibility());
            assertEquals(-138f, layer.getTranslationY(), 0f);
            assertEquals("the swipe hint went under the bar with the room", -138f, cards[0].getTranslationY(), 0f);
            assertEquals("a card with no hint shown stays put", 0f, cards[1].getTranslationY(), 0f);
            assertEquals("a video cell holding the line moves by its layers only", 0f, cell.getTranslationY(), 0f);

            hints[0].setVisibility(View.GONE);
            VideoOverlayHider.applyTo(activity);
            assertEquals("the card goes back once its line is gone", 0f, cards[0].getTranslationY(), 0f);
            hints[0].setVisibility(View.VISIBLE);
            VideoOverlayHider.applyTo(activity);
            assertEquals(-138f, cards[0].getTranslationY(), 0f);

            Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
            VideoOverlayHider.applyTo(activity);
            assertEquals(0f, cards[0].getTranslationY(), 0f);
            assertEquals(0f, layer.getTranslationY(), 0f);
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
            VideoOverlayHider.resolveForTests("tv_swipe_up", 0);
        }
    }

    /**
     * The switch turned on with TikTok running (S22, 2026-10-20): the guard had measured the
     * caption clear of the bar, so it was armed, and TikTok then showed the strip again. The pass
     * before TikTok's layout found the strip shown and the layer no longer lifted while the cell
     * still had the strip's room, blamed the caption and kept the strip until a restart. Until
     * the column has given the pager the room again nothing is judged.
     */
    @Test
    public void aStripTikTokShowsAgainDoesNotEndTheCollapse() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            column.addView(cell, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            FrameLayout layer = new FrameLayout(activity);
            layer.setId(LAYER_ID);
            cell.addView(layer);
            View anchor = new FrameLayout(activity);
            anchor.setId(ANCHOR_ID);
            layer.addView(anchor, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 161, android.view.Gravity.BOTTOM));
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals(-138f, layer.getTranslationY(), 0f);

            strip.setVisibility(View.VISIBLE);
            VideoOverlayHider.applyTo(activity);
            assertTrue("a strip waiting for TikTok's layout isn't blamed on the caption",
                    SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, strip.getVisibility());

            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals(2181, cell.getHeight());
            assertEquals(-138f, layer.getTranslationY(), 0f);
            assertTrue(SeeThroughBottomBar.collapseAllowed());
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
        }
    }

    /**
     * TikTok's pager in short: the cells stacked a page apart and the pager scrolled to the
     * current one, the way VerticalViewPager lays them out (S22, 2026-10-21: cells at 6129, 8172
     * and 10215 in a 2043 pager).
     */
    private static final class StackedPager extends FrameLayout {
        StackedPager(Context context) {
            super(context);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int page = bottom - top;
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).layout(0, i * page, right - left, (i + 1) * page);
            }
        }
    }

    /**
     * The switch turned on with TikTok running, then a swipe (S22, 2026-10-21): the first pass
     * measured the next cell's caption clear of the bar while it waited a page below, and halfway
     * through the swipe that caption crossed the bar's top edge (1555 to 2744 against 2043), so
     * the guard blamed the collapse and kept the strip until a restart. Only a cell the pager has
     * settled on is judged.
     */
    @Test
    public void aCellHalfwayThroughASwipeDoesNotEndTheCollapse() {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            StackedPager pager = new StackedPager(activity);
            column.addView(pager, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 138));
            FrameLayout[] layers = new FrameLayout[2];
            View[] anchors = new View[2];
            for (int i = 0; i < layers.length; i++) {
                FrameLayout cell = new FrameLayout(activity);
                cell.setId(CELL_ID);
                layers[i] = new FrameLayout(activity);
                layers[i].setId(LAYER_ID);
                cell.addView(layers[i]);
                anchors[i] = new FrameLayout(activity);
                anchors[i].setId(ANCHOR_ID);
                layers[i].addView(anchors[i], new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, 1189, android.view.Gravity.BOTTOM));
                pager.addView(cell);
            }
            root.addView(column);
            View bar = new FrameLayout(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            layOut(root);
            VideoOverlayHider.applyTo(activity);
            assertEquals(2181, pager.getHeight());
            assertEquals(-138f, layers[1].getTranslationY(), 0f);
            assertTrue(SeeThroughBottomBar.collapseAllowed());

            // Halfway up to the next video, that cell's top at 701.
            pager.scrollTo(0, 2181 - 701);
            VideoOverlayHider.applyTo(activity);
            assertTrue("a cell still moving isn't blamed on the collapse",
                    SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, strip.getVisibility());

            pager.scrollTo(0, 2181);
            VideoOverlayHider.applyTo(activity);
            assertTrue(SeeThroughBottomBar.collapseAllowed());
            assertEquals(View.GONE, strip.getVisibility());
            assertEquals("the next caption ends on the bar's top edge", 2043f,
                    ((View) anchors[1].getParent().getParent()).getTop() - pager.getScrollY()
                            + anchors[1].getBottom() + layers[1].getTranslationY(), 0f);
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
        }
    }

    private static void layOut(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2181, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 1080, 2181);
    }

    /** #195: a pre-draw pager resize must not leave its widgets or video a frame behind. */
    @Test
    public void synchronousPagerRelayoutKeepsCaptionInPlaceInTheFirstFrame() {
        firstFrameAfterPagerRelayout(false, false);
    }

    @Test
    public void floatingBarKeepsCaptionInPlaceInTheFirstFrame() {
        firstFrameAfterPagerRelayout(true, false);
    }

    @Test
    public void seeThroughStatusBarFillsTheSettledPlayerInTheFirstFrame() {
        firstFrameAfterPagerRelayout(false, true);
    }

    @Test
    public void floatingAndStatusBarsSettleInTheSameFrame() {
        firstFrameAfterPagerRelayout(true, true);
    }

    @Test
    public void nativeZeroHeightOnHiddenStripDoesNotDropTheCaption() {
        firstFrameAfterPagerRelayout(false, false, true);
    }

    @Test
    public void nativeZeroHeightOnHiddenStripKeepsFloatingAndStatusBarStable() {
        firstFrameAfterPagerRelayout(true, true, true);
    }

    private void firstFrameAfterPagerRelayout(boolean floating, boolean seeThroughStatus) {
        firstFrameAfterPagerRelayout(floating, seeThroughStatus, false);
    }

    private void firstFrameAfterPagerRelayout(boolean floating, boolean seeThroughStatus, boolean nativeZeroHeight) {
        VideoOverlayHider.resolveForTests("48.1.3:cve", STRIP_ID);
        VideoOverlayHider.resolveForTests("viewpager_container", COLUMN_ID);
        VideoOverlayHider.resolveForTests("widget_container", LAYER_ID);
        VideoOverlayHider.resolveForTests("player_view", PLAYER_ID);
        Settings.SEE_THROUGH_BOTTOM_BAR.save(true);
        Settings.FLOATING_BOTTOM_BAR.save(floating);
        Settings.SEE_THROUGH_STATUS_BAR.save(seeThroughStatus);
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Utils.setContext(activity);
            FrameLayout root = new FrameLayout(activity);
            LinearLayout column = new LinearLayout(activity);
            column.setId(COLUMN_ID);
            column.setOrientation(LinearLayout.VERTICAL);
            FrameLayout cell = new FrameLayout(activity);
            cell.setId(CELL_ID);
            column.addView(cell, new LinearLayout.LayoutParams(-1, 0, 1f));
            View strip = new View(activity);
            strip.setId(STRIP_ID);
            column.addView(strip, new LinearLayout.LayoutParams(-1, 138));
            FrameLayout player = new FrameLayout(activity);
            player.setId(PLAYER_ID);
            SurfaceView surface = new SurfaceView(activity);
            player.addView(surface, new FrameLayout.LayoutParams(1080, 1920, android.view.Gravity.CENTER));
            cell.addView(player, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout layer = new FrameLayout(activity);
            layer.setId(LAYER_ID);
            cell.addView(layer, new FrameLayout.LayoutParams(-1, -1));
            View caption = new View(activity);
            caption.setId(ANCHOR_ID);
            layer.addView(caption, new FrameLayout.LayoutParams(-1, 161, android.view.Gravity.BOTTOM));
            root.addView(column, new FrameLayout.LayoutParams(-1, -1));
            View bar = new View(activity);
            bar.setId(BAR_ID);
            bar.setBackgroundColor(Color.BLACK);
            root.addView(bar, new FrameLayout.LayoutParams(-1, 138, android.view.Gravity.BOTTOM));
            activity.setContentView(root);
            controller.visible();
            layOut(root);
            assertTrue("exercise the attached column's synchronous relayout", column.isAttachedToWindow());
            float captionBottom = caption.getBottom() + layer.getTranslationY();
            assertEquals(2043f, captionBottom, 0f);
            // The adopted floating design reserves the pill's 4dp rise on the first frame too.
            float drawnBottom = captionBottom - (floating ? Math.round(SeeThroughBottomBar.PILL_RISE_DP
                    * activity.getResources().getDisplayMetrics().density) : 0);
            int barTop = bar.getTop();
            try {
                VideoOverlayHider.applyTo(activity);
                assertEquals(View.GONE, strip.getVisibility());
                assertEquals("the column should settle before drawing", 2181, cell.getHeight());
                if (seeThroughStatus) {
                    assertTrue("the first frame must fill the resized player, not its previous size",
                            surface.getHeight() * surface.getScaleY() >= player.getHeight());
                }
                assertEquals("the first frame must not draw the caption down behind the tabs",
                        drawnBottom, caption.getBottom() + layer.getTranslationY(), 0f);
                float scale = surface.getScaleY();
                if (nativeZeroHeight) {
                    // 47.4.3 ScreenAdaptionComponent.uq writes zero to a GONE bottom
                    // strip's requested height. The pager has already gained its old space.
                    strip.getLayoutParams().height = 0;
                    strip.requestLayout();
                    layOut(root);
                }
                for (int pass = 0; pass < 4; pass++) {
                    VideoOverlayHider.applyTo(activity);
                    if (nativeZeroHeight) assertEquals("keep TikTok's height request", 0, strip.getLayoutParams().height);
                    assertEquals("another pass must not move the caption", drawnBottom,
                        caption.getBottom() + layer.getTranslationY(), 0f);
                    assertEquals("another pass must not resize the video", scale, surface.getScaleY(), 0f);
                    assertEquals("styling must not move the tabs", barTop, bar.getTop());
                }
            } finally {
                Settings.SEE_THROUGH_BOTTOM_BAR.save(false);
                Settings.SEE_THROUGH_STATUS_BAR.save(false);
                VideoOverlayHider.applyTo(activity);
            }
        } finally {
            VideoOverlayHider.resolveForTests("48.1.3:cve", 0);
            VideoOverlayHider.resolveForTests("viewpager_container", 0);
            VideoOverlayHider.resolveForTests("widget_container", 0);
            VideoOverlayHider.resolveForTests("player_view", 0);
        }
    }

    @Test
    public void onlyAnOverlayThatWasClearBeforeTheCollapseIsBlamedAfterIt() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup().visible()) {
            Activity activity = controller.get();
            FrameLayout root = new FrameLayout(activity);
            View bar = new View(activity);
            View tall = new View(activity);
            View fresh = new View(activity);
            root.addView(bar);
            root.addView(tall);
            root.addView(fresh);
            activity.setContentView(root);
            bar.layout(0, 900, 1080, 1000);
            // Already reaches under the bar with the spacer in place: nothing to learn from it.
            tall.layout(0, 0, 1080, 1000);
            SeeThroughBottomBar.judge(bar, Arrays.asList(tall), false);
            assertFalse(SeeThroughBottomBar.judge(bar, Arrays.asList(tall), true));
            // Never measured before, so never blamed.
            fresh.layout(0, 800, 1080, 1000);
            assertFalse(SeeThroughBottomBar.judge(bar, Arrays.asList(fresh), true));
            assertTrue(SeeThroughBottomBar.collapseAllowed());
        }
    }

    @Test
    public void anOverlayInAnotherCellIsNotJudged() {
        assertFalse(SeeThroughBottomBar.reachesUnder(1200f, 1900f, 900f));
        assertFalse(SeeThroughBottomBar.reachesUnder(-800f, -100f, 900f));
        assertFalse(SeeThroughBottomBar.reachesUnder(700f, 901f, 900f));
        assertTrue(SeeThroughBottomBar.reachesUnder(700f, 960f, 900f));
    }
}
