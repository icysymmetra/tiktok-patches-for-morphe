/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.theme

import app.morphe.Fixtures
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * The resources behind the Accent color picker in Hushfeed settings (#591): every palette style
 * keeps each picker color's shade of its accent tokens next to them, and each color gets styles
 * pointing the tokens at those shades, under the names the extension looks up. Custom adds a
 * spread of colors a typed one lands on.
 */
class AccentPickTest {
    @Test
    fun `the picker offers the patch option's colors under the extension's names`() {
        assertEquals(
            listOf("tiktok", "blue", "green", "purple", "orange", "teal") + (0 until 75).map { "custom$it" },
            ACCENT_PICKS.keys.toList(),
        )
        assertEquals(ACCENT_PRESETS.values.toList() + ACCENT_CUSTOM_COLORS, ACCENT_PICKS.values.toList())
        assertEquals("hushfeed_accent_pick_blue_value_3", accentPickValue("blue", 3))
        assertEquals("hushfeed_accent_pick_blue_token_3", accentPickTokenStyle("blue", 3))
        assertEquals("hushfeed_accent_pick_blue", accentPickStyle("blue"))
    }

    @Test
    fun `every palette style keeps each color's shade of its tokens right after them`() {
        val styles = parse(
            """
            <resources>
              <style name="zc"><item name="ahf">#fffe2c55</item><item name="ahg">#99fe2c55</item><item name="agt">#ffff4c3a</item></style>
              <style name="a_b"><item name="ahg">#ffffffff</item></style>
              <style name="zh"><item name="ahf">?attr/a6t</item><item name="a0x">?attr/ahf</item></style>
            </resources>
            """.trimIndent(),
        )

        val found = addAccentPickSiblings(styles, listOf("ahf", "ahg"))

        assertEquals(setOf("ahf", "ahg"), found)
        val zc = items(styles, "zc")
        val picks = ACCENT_PICKS.keys.toList()
        assertEquals(
            "each token, then its six siblings in the picker's order, then what followed",
            listOf("ahf") + picks.map { accentPickValue(it, 0) } + "ahg" + picks.map { accentPickValue(it, 1) } + "agt",
            zc.map { it.first },
        )
        val values = zc.toMap()
        assertEquals("the token itself stays", "#fffe2c55", values["ahf"])
        assertEquals("TikTok red keeps the literal", "#fffe2c55", values[accentPickValue("tiktok", 0)])
        for ((key, color) in ACCENT_PICKS) {
            assertEquals(key, accentShade("#fffe2c55", color), values[accentPickValue(key, 0)])
            assertEquals("$key keeps the alpha", "#99", values.getValue(accentPickValue(key, 1)).take(3))
        }
        assertEquals("#ff2d7ff9", values[accentPickValue("blue", 0)])
        assertEquals("the danger red has no siblings", "#ffff4c3a", values["agt"])

        // High contrast's white and a reference give every color the same value.
        for (key in picks) {
            assertEquals("#ffffffff", items(styles, "a_b").toMap()[accentPickValue(key, 1)])
            assertEquals("?attr/a6t", items(styles, "zh").toMap()[accentPickValue(key, 0)])
        }
        assertEquals("an attr pointing at a token gets nothing", 1 + picks.size + 1, items(styles, "zh").size)
    }

    @Test
    fun `each color gets a style per token and one for them all, pointing at its own values`() {
        val attrs = parse("<resources><attr name=\"a6t\" format=\"color\"/></resources>")
        val styles = parse("<resources><style name=\"zc\"><item name=\"ahf\">#fffe2c55</item></style></resources>")

        declareAccentPickAttributes(attrs, 2)
        addAccentPickStyles(styles, listOf("ahf", "ahg"))

        val declared = amoledElements(attrs, "attr").drop(1)
        assertEquals(ACCENT_PICKS.keys.flatMap { key -> listOf(accentPickValue(key, 0), accentPickValue(key, 1)) }, declared.map { it.getAttribute("name") })
        assertTrue(declared.all { it.getAttribute("format") == "reference|color" })

        for (key in ACCENT_PICKS.keys) {
            assertEquals(listOf("ahf" to "?attr/${accentPickValue(key, 0)}"), items(styles, accentPickTokenStyle(key, 0)))
            assertEquals(listOf("ahg" to "?attr/${accentPickValue(key, 1)}"), items(styles, accentPickTokenStyle(key, 1)))
            assertEquals(
                listOf("ahf" to "?attr/${accentPickValue(key, 0)}", "ahg" to "?attr/${accentPickValue(key, 1)}"),
                items(styles, accentPickStyle(key)),
            )
        }
        assertEquals("TikTok's own style stays", listOf("ahf" to "#fffe2c55"), items(styles, "zc"))
    }

    @Test
    fun `an APK already holding a picker name is found, and a stock one isn't`() {
        val stock = parse("<resources><attr name=\"ahf\" format=\"color\"/><style name=\"zc\"/></resources>")
        val patched = parse(
            "<resources><attr name=\"hushfeed_accent_pick_blue_value_0\" format=\"reference|color\"/>" +
                "<style name=\"hushfeed_accent_pick_teal\"/></resources>",
        )

        assertEquals(emptyList<String>(), accentPickNamesTaken(listOf(stock)))
        assertEquals(
            listOf("hushfeed_accent_pick_blue_value_0", "hushfeed_accent_pick_teal"),
            accentPickNamesTaken(listOf(stock, patched)),
        )
    }

    /**
     * Every value a declared build's palette styles give an accent token is a red that each color
     * shades with the token's alpha, or white, which every color keeps.
     */
    @Test
    fun `each declared build's token values give every color a shade`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val table = FixtureResourceTable(apk)
            for (token in accentTokens(version)) {
                val values = table.styleValues(token)
                assertTrue("$version: no palette style sets $token", values.isNotEmpty())
                for (value in values) {
                    for ((key, color) in ACCENT_PICKS) {
                        val shade = accentPickShade(value, color)
                        if (!isRedLiteral(value) || key == "tiktok") {
                            assertEquals("$version $token $key", value.trim(), shade)
                        } else {
                            assertNotEquals("$version $token $key stays red", value.trim(), shade)
                            assertTrue("$version $token $key: $shade", Regex("#[0-9a-f]{8}").matches(shade))
                            assertEquals("$version $token $key keeps the alpha", value.trim().take(3).lowercase(), shade.take(3))
                        }
                    }
                }
            }
        }
    }

    /**
     * Custom (#591) lands a typed color on the nearest of these: every hue at three brightnesses,
     * then three grays. Each is dark enough for the white text TikTok puts on its red buttons.
     */
    @Test
    fun `the Custom colors cover the wheel at three brightnesses, each readable under white text`() {
        val hues = 360 / ACCENT_CUSTOM_HUE_STEP
        assertEquals(hues * 3 + 3, ACCENT_CUSTOM_COLORS.size)
        assertEquals("no color twice", ACCENT_CUSTOM_COLORS.size, ACCENT_CUSTOM_COLORS.toSet().size)
        ACCENT_CUSTOM_COLORS.forEachIndexed { index, color ->
            assertTrue(color, Regex("#[0-9A-F]{6}").matches(color))
            val rgb = color.substring(1).toInt(16)
            val luminance = relativeLuminance(rgb)
            val wanted = ACCENT_CUSTOM_LUMINANCE[index % 3]
            assertEquals("$index $color", wanted, luminance, 0.01)
            assertTrue("$index $color: white text on it", 1.05 / (luminance + 0.05) >= 3.0)
            if (index < hues * 3) {
                val hue = hsl(rgb).h
                val intended = (index / 3 * ACCENT_CUSTOM_HUE_STEP).toDouble()
                val off = minOf(Math.abs(hue - intended), 360 - Math.abs(hue - intended))
                assertTrue("$index $color has hue $hue, not $intended", off <= 3.0)
            } else {
                assertEquals("$index $color is a gray", 0.0, hsl(rgb).s, 0.0)
            }
        }
    }

    @Test
    fun `each Custom color is a color resource under its key, in order`() {
        val lines = accentCustomColorEntries().trimEnd().lines()
        assertEquals(ACCENT_CUSTOM_COLORS.size, lines.size)
        lines.forEachIndexed { index, line ->
            assertEquals(
                "    <color name=\"hushfeed_accent_pick_custom$index\">${ACCENT_CUSTOM_COLORS[index].lowercase()}</color>",
                line,
            )
        }
        assertEquals("custom3", accentCustomKey(3))
    }

    @Test
    fun `an APK already holding a Custom color name is refused, and they never read as Lynx names`() {
        val res = java.io.File.createTempFile("res", "").apply { delete(); mkdirs() }
        try {
            val (plain, _) = wallpaperColorPaths(res, ACCENT_PICK_PREFIX)
            plain.parentFile.mkdirs()
            plain.writeText("<resources>\n    <color name=\"white\">#ffffffff</color>\n</resources>\n")
            appendColorEntries(plain, accentCustomColorEntries())
            assertEquals("one closing tag", 1, Regex("</resources>").findAll(plain.readText()).count())
            try {
                wallpaperColorPaths(res, ACCENT_PICK_PREFIX)
                org.junit.Assert.fail("accepted a second set of Custom colors")
            } catch (refusal: app.morphe.patcher.patch.PatchException) {
                assertTrue(refusal.message, refusal.message!!.endsWith("Nothing was changed."))
            }
            wallpaperColorPaths(res, LYNX_COLOR_PREFIX)
        } finally {
            res.deleteRecursively()
        }
    }

    /** The extension's Lynx text color works the same shade out at runtime, so both pin one value. */
    @Test
    fun `the Lynx dark red under blue is the value the extension works out`() {
        assertEquals("#5790fb", accentShade("#FF576F", "#2D7FF9"))
        assertEquals("#0a6fd8", accentShade("#E10543", "#2D7FF9"))
    }

    private fun items(styles: Document, style: String): List<Pair<String, String>> =
        amoledElements(styles, "style").single { it.getAttribute("name") == style }
            .getElementsByTagName("item").let { list ->
                (0 until list.length).map { (list.item(it) as Element).let { item -> item.getAttribute("name") to item.textContent } }
            }

    private fun parse(xml: String): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(ByteArrayInputStream(xml.toByteArray()))
}
