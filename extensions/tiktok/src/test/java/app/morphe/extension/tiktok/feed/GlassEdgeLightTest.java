package app.morphe.extension.tiktok.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.PausedProcess;
import app.morphe.extension.tiktok.settings.Settings;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * Light the glass rim (#573): the switch, how bright each side of the rim gets, and the rim drawn
 * for real over a dark video frame, brightest on the top left curve, faint where the edge turns
 * side-on to the light, the middle of the pill untouched. The bar's own pill swaps its plain rim
 * for it only on the dark glass and on Android 13 and up.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GlassEdgeLightTest {
    private static final float DELTA = 0.0001f;
    private static final int DARK = 0xFF202020;
    private static final int W = 400, H = 100;
    private static final float DIAGONAL = (float) Math.sqrt(0.5);

    @Before
    public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
    }

    @After
    public void tearDown() {
        PausedProcess.set(false);
        Settings.GLASS_EDGE_LIGHT.save(false);
    }

    private static Bitmap dark() {
        Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(DARK);
        return bitmap;
    }

    /** The rim lit over a dark frame, a W x H pill with round ends at density 4 (an 8 px rim). */
    private static Bitmap lit(int alpha) {
        Bitmap bitmap = dark();
        assertTrue("it drew", new GlassEdgeLight().draw(new Canvas(bitmap), new RectF(0, 0, W, H), H / 2f, 4f, alpha));
        return bitmap;
    }

    /** The bar's glass pill at density 4, with the switch as given. */
    private static Bitmap pill(boolean edgeLight, boolean onLight, boolean forBar) {
        Settings.GLASS_EDGE_LIGHT.save(edgeLight);
        SeeThroughBottomBar.GlassPill pill = new SeeThroughBottomBar.GlassPill(4f, forBar);
        pill.setOnLight(onLight);
        pill.setBounds(0, 0, W, H);
        Bitmap bitmap = dark();
        pill.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static int red(Bitmap bitmap, int x, int y) {
        return Color.red(bitmap.getPixel(x, y));
    }

    @Test
    public void theSwitchStartsOffAndTakesNoRestart() {
        assertEquals("glass_edge_light", Settings.GLASS_EDGE_LIGHT.key);
        assertFalse(Settings.GLASS_EDGE_LIGHT.defaultValue);
        assertFalse("read on each draw, so no restart", Settings.GLASS_EDGE_LIGHT.rebootApp);
        assertFalse("off to begin with", GlassEdgeLight.wanted());
        Settings.GLASS_EDGE_LIGHT.save(true);
        assertTrue(GlassEdgeLight.wanted());
        PausedProcess.set(true);
        assertFalse("Pause Metra turns it off", GlassEdgeLight.wanted());
    }

    @Test
    public void theEdgeFacingTheLightShinesBrightestAndTheFarSideCatchesSomeBack() {
        float facing = GlassEdgeLight.shine(-DIAGONAL, -DIAGONAL);
        float away = GlassEdgeLight.shine(DIAGONAL, DIAGONAL);
        float sideOn = GlassEdgeLight.shine(DIAGONAL, -DIAGONAL);
        float top = GlassEdgeLight.shine(0f, -1f);
        float bottom = GlassEdgeLight.shine(0f, 1f);
        assertEquals("the full strength where the edge faces the light", GlassEdgeLight.STRENGTH, facing, DELTA);
        assertEquals("only the ambient where the edge is side-on to it",
                GlassEdgeLight.STRENGTH * GlassEdgeLight.AMBIENT, sideOn, DELTA);
        assertEquals("the far side's bounce",
                GlassEdgeLight.STRENGTH * (GlassEdgeLight.AMBIENT + (1f - GlassEdgeLight.AMBIENT) * GlassEdgeLight.BOUNCE),
                away, DELTA);
        assertTrue(facing > top);
        assertTrue(top > away);
        assertTrue(away > bottom);
        assertTrue(bottom > sideOn);
        assertTrue("never brighter than white", facing <= 1f);
    }

    @Test
    public void theRimIsTwoDpDeepAndNeverPastTheMiddle() {
        assertEquals(8f, GlassEdgeLight.rimPx(W, H, 4f), DELTA);
        assertEquals("the short side counts", 8f, GlassEdgeLight.rimPx(H, W, 4f), DELTA);
        assertEquals("half a thin pill at most", 5f, GlassEdgeLight.rimPx(W, 10, 4f), DELTA);
        assertEquals(0f, GlassEdgeLight.rimPx(0, 0, 4f), DELTA);
    }

    @Test
    public void theRimCatchesTheLightOnTheTopLeftCurveAndLeavesTheMiddleAlone() {
        Bitmap bitmap = lit(255);
        int topLeft = red(bitmap, 15, 15), bottomRight = red(bitmap, 384, 84), topRight = red(bitmap, 384, 15);
        int topMiddle = red(bitmap, W / 2, 1), bottomMiddle = red(bitmap, W / 2, H - 2);
        int dark = Color.red(DARK);
        assertTrue("top left " + topLeft + " not brighter than the top " + topMiddle, topLeft > topMiddle);
        assertTrue("top " + topMiddle + " not brighter than the bottom " + bottomMiddle, topMiddle > bottomMiddle + 20);
        assertTrue("the far curve " + bottomRight + " caught nothing back", bottomRight > bottomMiddle);
        assertTrue("the side-on curve " + topRight + " not the faintest", topRight < bottomMiddle);
        assertTrue("the side-on curve " + topRight + " not lit at all", topRight > dark);
        assertEquals("lit the middle of the pill", DARK, bitmap.getPixel(W / 2, H / 2));
        assertEquals("lit inside the rim's depth", DARK, bitmap.getPixel(W / 2, 12));
        assertEquals("drew outside the rounded end", DARK, bitmap.getPixel(1, 1));
        assertEquals("drew outside the rounded end", DARK, bitmap.getPixel(W - 2, H - 2));
    }

    @Test
    public void thePillFadingOutFadesTheLightWithIt() {
        assertTrue("half faded not dimmer", red(lit(128), 15, 15) < red(lit(255), 15, 15));
        assertTrue("faded out still drew", lit(0).sameAs(dark()));
    }

    @Test
    public void anEmptyPillDrawsNothing() {
        GlassEdgeLight light = new GlassEdgeLight();
        Bitmap bitmap = dark();
        assertFalse(light.draw(new Canvas(bitmap), new RectF(0, 0, 0, H), 0f, 4f, 255));
        assertFalse(light.draw(new Canvas(bitmap), new RectF(0, 0, W, 0), 0f, 4f, 255));
        assertTrue(bitmap.sameAs(dark()));
        assertFalse("nothing failed", light.broken());
    }

    @Test
    public void theBarsPillSwapsItsPlainRimForTheLitOne() {
        Bitmap plain = pill(false, false, true), lit = pill(true, false, true);
        assertTrue("the top left curve " + red(lit, 15, 15) + " not brighter than the plain rim's " + red(plain, 15, 15),
                red(lit, 15, 15) > red(plain, 15, 15) + 20);
        assertTrue("the side-on curve " + red(lit, 384, 15) + " not dimmer than the plain rim's " + red(plain, 384, 15),
                red(lit, 384, 15) < red(plain, 384, 15));
        assertEquals("the glass itself changed", plain.getPixel(W / 2, H / 2), lit.getPixel(W / 2, H / 2));
    }

    @Test
    public void theLightBarsGlassKeepsItsDarkRim() {
        assertTrue(pill(true, true, true).sameAs(pill(false, true, true)));
    }

    @Test
    public void theStoriesPillKeepsItsOwnRim() {
        assertTrue(pill(true, false, false).sameAs(pill(false, false, false)));
    }

    @Test
    @Config(sdk = 32)
    public void belowAndroid13ThePillKeepsItsPlainRim() {
        Settings.GLASS_EDGE_LIGHT.save(true);
        assertFalse(GlassEdgeLight.supported());
        assertFalse(GlassEdgeLight.wanted());
        Bitmap bitmap = dark();
        assertFalse(new GlassEdgeLight().draw(new Canvas(bitmap), new RectF(0, 0, W, H), H / 2f, 4f, 255));
        assertTrue("drew below Android 13", bitmap.sameAs(dark()));
        assertTrue(pill(true, false, true).sameAs(pill(false, false, true)));
    }
}
