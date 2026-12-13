/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.theme

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.decode
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.tiktok.misc.branding.readXml
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import java.io.File
import java.util.Locale
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Every name the accent picker in Hushfeed settings adds starts with this (#591). The extension
 * finds them by name, which is why an APK already holding one is refused rather than patched twice.
 */
internal const val ACCENT_PICK_PREFIX = "hushfeed_accent_pick_"

/** The hues a Custom accent can land on, one every this many degrees round the wheel. */
internal const val ACCENT_CUSTOM_HUE_STEP = 15

/**
 * How bright a Custom accent's colors come, as relative luminance: deep, middle, and about as bright
 * as TikTok's red. White text on each keeps at least the 3:1 contrast it has on TikTok's red buttons.
 */
internal val ACCENT_CUSTOM_LUMINANCE = listOf(0.08, 0.15, 0.23)

/** The HSL saturation of a Custom accent's hues. */
private const val ACCENT_CUSTOM_SATURATION = 0.85

/** The relative luminance of [rgb], as WCAG reads contrast from it. */
internal fun relativeLuminance(rgb: Int): Double {
    fun linear(channel: Int): Double {
        val value = channel / 255.0
        return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * linear(rgb shr 16 and 0xff) + 0.7152 * linear(rgb shr 8 and 0xff) + 0.0722 * linear(rgb and 0xff)
}

/** The color of [hue] and [saturation] whose relative luminance is [luminance], as `#RRGGBB`. */
internal fun colorAtLuminance(hue: Double, saturation: Double, luminance: Double): String {
    var low = 0.0
    var high = 1.0
    repeat(40) {
        val middle = (low + high) / 2
        if (relativeLuminance(rgb(Hsl(hue, saturation, middle))) < luminance) low = middle else high = middle
    }
    return "#" + String.format(Locale.ROOT, "%06X", rgb(Hsl(hue, saturation, (low + high) / 2)))
}

/**
 * The colors a Custom accent lands on (#591): every hue at each brightness, then a gray at each. A
 * theme can only take a color the APK carries, so the extension applies the nearest of these to
 * whatever is typed. Their order is their resource names' order and never changes.
 */
internal val ACCENT_CUSTOM_COLORS: List<String> =
    (0 until 360 step ACCENT_CUSTOM_HUE_STEP).flatMap { hue ->
        ACCENT_CUSTOM_LUMINANCE.map { colorAtLuminance(hue.toDouble(), ACCENT_CUSTOM_SATURATION, it) }
    } + ACCENT_CUSTOM_LUMINANCE.map { colorAtLuminance(0.0, 0.0, it) }

/** The picker's key for Custom color [index] of [ACCENT_CUSTOM_COLORS]. */
internal fun accentCustomKey(index: Int) = "custom$index"

/**
 * The colors the picker offers, keyed the way the extension saves the pick: the patch option's
 * presets, each under the first word of its name, then the colors a Custom accent lands on.
 */
internal val ACCENT_PICKS: Map<String, String> = LinkedHashMap<String, String>().apply {
    for ((name, color) in ACCENT_PRESETS) put(name.substringBefore(' ').lowercase(Locale.ROOT), color)
    ACCENT_CUSTOM_COLORS.forEachIndexed { index, color -> put(accentCustomKey(index), color) }
}

/**
 * The `<color>` lines naming each Custom color under its key, which is how the extension learns
 * what it can land on: it reads `hushfeed_accent_pick_custom0` and on until a name is missing.
 */
internal fun accentCustomColorEntries(): String = buildString {
    ACCENT_CUSTOM_COLORS.forEachIndexed { index, color ->
        append("    <color name=\"$ACCENT_PICK_PREFIX${accentCustomKey(index)}\">${color.lowercase(Locale.ROOT)}</color>\n")
    }
}

/** The attribute every palette style sets to [key]'s shade of its own value of accent token [index]. */
internal fun accentPickValue(key: String, index: Int) = "$ACCENT_PICK_PREFIX${key}_value_$index"

/** The style pointing accent token [index] at [key]'s value attribute. */
internal fun accentPickTokenStyle(key: String, index: Int) = "$ACCENT_PICK_PREFIX${key}_token_$index"

/** The style pointing every accent token at [key]'s value attributes at once. */
internal fun accentPickStyle(key: String) = "$ACCENT_PICK_PREFIX$key"

/**
 * What a palette item's value becomes under [color]: a red takes the same shade of it that the
 * patch option gives it, and anything else (high contrast's white, a reference) stays. TikTok's
 * own red keeps the literal exactly.
 */
internal fun accentPickShade(value: String, color: String): String {
    val literal = value.trim()
    if (color == TIKTOK_ACCENT || !isRedLiteral(literal)) return literal
    return accentShade(literal, color)
}

/**
 * Next to every item of an accent token, one item per picker color holding that color's shade of
 * the item's value, so whichever palette style a theme applied last also says what each color
 * gives the token. Answers the tokens it found, whatever their value.
 */
internal fun addAccentPickSiblings(styles: Document, tokens: List<String>): Set<String> {
    val index = tokens.withIndex().associate { it.value to it.index }
    val found = mutableSetOf<String>()
    amoledElements(styles, "item").forEach { item ->
        val name = item.getAttribute("name")
        val at = index[name] ?: return@forEach
        found += name
        // Each goes in before what followed the token, so the siblings keep the picker's order.
        val after = item.nextSibling
        for ((key, color) in ACCENT_PICKS) {
            item.parentNode.insertBefore(styles.createElement("item").apply {
                setAttribute("name", accentPickValue(key, at))
                textContent = accentPickShade(item.textContent, color)
            }, after)
        }
    }
    return found
}

/** A value attribute per picker color and accent token, as a color or a reference to one. */
internal fun declareAccentPickAttributes(attrs: Document, tokens: Int) {
    for (key in ACCENT_PICKS.keys) {
        for (index in 0 until tokens) {
            attrs.documentElement.appendChild(attrs.createElement("attr").apply {
                setAttribute("name", accentPickValue(key, index))
                setAttribute("format", "reference|color")
            })
        }
    }
}

/**
 * The styles the extension applies for the picked color: one per accent token, and one with them
 * all, each pointing the token at the color's value attribute (`?attr/...`), which the theme
 * answers with the value of whichever palette style it applied last.
 */
internal fun addAccentPickStyles(styles: Document, tokens: List<String>) {
    for (key in ACCENT_PICKS.keys) {
        val all = styles.createElement("style").apply { setAttribute("name", accentPickStyle(key)) }
        tokens.forEachIndexed { index, token ->
            fun item() = styles.createElement("item").apply {
                setAttribute("name", token)
                textContent = "?attr/${accentPickValue(key, index)}"
            }
            styles.documentElement.appendChild(styles.createElement("style").apply {
                setAttribute("name", accentPickTokenStyle(key, index))
                appendChild(item())
            })
            all.appendChild(item())
        }
        styles.documentElement.appendChild(all)
    }
}

/** The names among [documents]' attrs and styles that a picker resource would take. */
internal fun accentPickNamesTaken(documents: List<Document>): List<String> =
    documents.flatMap { document -> listOf("attr", "style").flatMap { amoledElements(document, it) } }
        .map { it.getAttribute("name") }
        .filter { it.startsWith(ACCENT_PICK_PREFIX) }

/** Every palette item named in [tokens] that [styles] holds, whatever its value. */
internal fun accentTokenItems(styles: Document, tokens: Set<String>): List<Element> =
    amoledElements(styles, "item").filter { it.getAttribute("name") in tokens }

/**
 * The picker's read-only half: this build's accent tokens in a fixed order, or a refusal, with
 * nothing written. Every token has to be in a palette style, and no picker name may be taken.
 */
internal fun checkAccentPick(): List<String> {
    val tokens = accentTokens(packageMetadata.versionName)
    decode("res/values*/styles.xml", "res/values/attrs.xml")
    val documents = accentStyleFiles().map(::readXml)
    val found = documents.flatMapTo(mutableSetOf()) { styles -> accentTokenItems(styles, tokens).map { it.getAttribute("name") } }
    if (found != tokens) throw PatchException(incompleteAccentRefusal(tokens - found))
    val attrs = resourceFile("res/values/attrs.xml")
    val taken = accentPickNamesTaken(documents + listOfNotNull(attrs.takeIf { it.isFile }?.let(::readXml)))
    if (taken.isNotEmpty()) {
        throw PatchException(
            "Accent color: this TikTok already has resources named ${taken.take(3)}, so nothing was changed. " +
                "Patch an unpatched APK.",
        )
    }
    // The Custom colors go into colors.xml, which has to be free of them and whole.
    decode("res/values/$WALLPAPER_COLORS_FILE", "res/values-v31/$WALLPAPER_COLORS_FILE")
    wallpaperColorPaths(resourceFile("res"), ACCENT_PICK_PREFIX)
    return tokens.toList()
}

/** Every styles.xml the decoder wrote, in `res/values` and each of its qualified folders. */
internal fun accentStyleFiles(): List<File> = resourceFile("res").listFiles().orEmpty()
    .filter { it.isDirectory && it.name.startsWith("values") }
    .map { it.resolve("styles.xml") }.filter { it.exists() }

/** The picker's attributes, styles and Custom colors, after the siblings went into every palette style. */
internal fun writeAccentPickResources(tokens: List<String>) {
    document("res/values/attrs.xml").use { declareAccentPickAttributes(it, tokens.size) }
    document("res/values/styles.xml").use { addAccentPickStyles(it, tokens) }
    appendColorEntries(resourceFile("res").resolve("values").resolve(WALLPAPER_COLORS_FILE), accentCustomColorEntries())
}

/**
 * The picker's switch in Hushfeed settings and the hooks it rides on (#591), while [active] (the
 * patch's inAppPicker option). The hooks are AMOLED dark mode's: every theme TikTok builds
 * passes through the extension, which applies the picked color's style. Both patches can ask for
 * them, and they go in once. The Lynx text color row comes with it, since the Lynx text hooks
 * are in whenever the picker is.
 */
internal fun accentPickSwitchPatch(active: () -> Boolean) = bytecodePatch {
    dependsOn(settingsPatch, sharedExtensionPatch)
    execute {
        if (!active()) return@execute
        hookThemeSwitchesOnce()
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableAccentPick()V",
        )
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLynxTextPick()V",
        )
    }
}
