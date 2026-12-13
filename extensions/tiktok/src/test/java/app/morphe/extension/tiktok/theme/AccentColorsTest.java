/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Collections;
import java.util.List;

import org.junit.Test;

/**
 * What a color row in Hushfeed settings can hold (#591): As patched, a preset, or a typed code,
 * and the shade a Lynx red takes of a picked color, which the patch works out the same way.
 */
public class AccentColorsTest {
    @Test public void aTypedCodeIsSixHexDigitsWithOrWithoutHashOrAnOpaqueAlpha() {
        assertEquals(Integer.valueOf(0x2D7FF9), AccentColors.parse("#2D7FF9"));
        assertEquals(Integer.valueOf(0x2D7FF9), AccentColors.parse("2d7ff9"));
        assertEquals(Integer.valueOf(0x2D7FF9), AccentColors.parse(" #FF2D7FF9 "));
        assertNull("see-through", AccentColors.parse("#802D7FF9"));
        assertNull("too short", AccentColors.parse("#2D7FF"));
        assertNull("not hex", AccentColors.parse("#2D7FG9"));
        assertNull(AccentColors.parse("blue"));
        assertNull(AccentColors.parse(""));
        assertNull(AccentColors.parse(null));
        assertEquals("#2D7FF9", AccentColors.hex(0xFF2D7FF9));
        assertEquals("#000000", AccentColors.hex(0));
    }

    @Test public void aSavedValueIsAPresetATypedColorOrAsPatched() {
        assertEquals(Integer.valueOf(0x2D7FF9), AccentColors.colorOf("blue"));
        assertEquals(Integer.valueOf(0xFE2C55), AccentColors.colorOf("tiktok"));
        assertEquals(Integer.valueOf(0x123456), AccentColors.colorOf("#123456"));
        assertNull(AccentColors.colorOf(AccentColors.AS_PATCHED));
        assertNull(AccentColors.colorOf("magenta"));
        assertNull(AccentColors.colorOf(null));
    }

    @Test public void aLynxRedTakesThePickedColorsShadeAndKeepsItsAlpha() {
        // The same values the patch's accentShade gives (its AccentPickTest pins them too).
        assertEquals(0xFF5790FB, AccentColors.shade(0xFFFF576F, 0x2D7FF9));
        assertEquals(0xFF0A6FD8, AccentColors.shade(0xFFE10543, 0x2D7FF9));
        assertEquals(0x995790FB, AccentColors.shade(0x99FF576F, 0x2D7FF9));
        assertEquals("TikTok's red gives the red back", 0xFFFF576F, AccentColors.shade(0xFFFF576F, 0xFE2C55));
        assertEquals("a gray takes no hue", 0xFF969696, AccentColors.shade(0xFFFF576F, 0x808080));
    }

    @Test public void theNearestColorIsTheClosestByEye() {
        List<Integer> colors = List.of(0xFF0000, 0x00A000, 0x0000FF, 0x808080);
        assertEquals(2, AccentColors.nearest(0x1020F0, colors));
        assertEquals(1, AccentColors.nearest(0x20B020, colors));
        assertEquals(3, AccentColors.nearest(0x7A7F85, colors));
        assertEquals(-1, AccentColors.nearest(0x1020F0, Collections.emptyList()));
    }
}
