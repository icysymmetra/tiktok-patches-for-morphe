package app.morphe.extension.tiktok.adskip;

import android.graphics.Bitmap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class KawaiiFramesTest {
    @Test public void shippedAnimationsDecodeAndHaveMovingFrames() {
        int size = KawaiiFrames.SIZE;
        for (int i = 0; i < KawaiiLottieData.COUNT; i++) {
            Bitmap sheet = KawaiiLottie.decodeFrames(i);
            assertNotNull("animation " + i, sheet);
            assertEquals(size * KawaiiFrames.COLUMNS, sheet.getWidth());
            assertEquals(size * KawaiiFrames.ROWS, sheet.getHeight());
            int[] pixels = new int[size * size], later = new int[size * size];
            sheet.getPixels(pixels, 0, size, 0, 0, size, size);
            boolean hasArt = false;
            for (int pixel : pixels) hasArt |= (pixel >>> 24) != 0;
            assertTrue("blank animation " + i, hasArt);
            sheet.getPixels(later, 0, size, 0, 4 * size, size, size);
            assertFalse("static animation " + i, java.util.Arrays.equals(pixels, later));
            sheet.recycle();
        }
    }

    @Test public void countdownPlaysTwoCycles() {
        assertEquals(0, KawaiiLottie.frameAt(1f));
        assertEquals(40, KawaiiLottie.frameAt(.75f));
        assertEquals(0, KawaiiLottie.frameAt(.5f));
        assertEquals(40, KawaiiLottie.frameAt(.25f));
        assertEquals(79, KawaiiLottie.frameAt(0f));
    }
}
