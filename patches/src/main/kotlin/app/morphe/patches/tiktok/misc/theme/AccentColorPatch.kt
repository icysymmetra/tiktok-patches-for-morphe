/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.theme

import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.decode
import app.morphe.patcher.patch.listApkEntries
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.colorOption
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.branding.readXml
import app.morphe.patches.tiktok.misc.diagnostics.BUILD_DETAILS_ASSET
import app.morphe.patches.tiktok.misc.diagnostics.BuildDetails
import app.morphe.patches.tiktok.misc.diagnostics.buildDetailsPatch
import app.morphe.patches.tiktok.misc.settings.configurableResourcePatch as resourcePatch
import app.morphe.util.releaseResourceTable
import java.io.File
import java.util.Locale
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.roundToInt
import org.w3c.dom.Document
import org.w3c.dom.Element

/** TikTok's own accent red, the UIShapePrimary of its standard palette. */
internal const val TIKTOK_ACCENT = "#FE2C55"

/**
 * The option's presets, in the order Manager lists them. Each is dark enough that the white label
 * TikTok puts on a primary button keeps at least 3:1 contrast, as its own red does (3.7:1).
 */
internal val ACCENT_PRESETS: Map<String, String> = linkedMapOf(
    "TikTok original" to TIKTOK_ACCENT,
    "Blue" to "#2D7FF9",
    "Green" to "#1DA153",
    "Purple" to "#8B5CF6",
    "Orange" to "#F26411",
    "Teal" to "#0F9E8E",
)

@Suppress("unused")
val accentColorPatch = resourcePatch(
    name = "Accent color",
    description = "Swaps the red of TikTok's main buttons and red text for blue, green, purple, " +
        "orange, teal or a color code you type in this patch's options, or for the color of the " +
        "phone's wallpaper theme on Android 12 and up. Unread dots and counts change with it. " +
        "Warnings stay red, and so can icons with the red drawn in. The feed's like heart and save " +
        "bookmark can take colors of their own. The buttons and red text can switch between " +
        "TikTok's red, the five colors and a color of your own later in Metra settings > App, " +
        "without patching again, and so can the follow plus, the unread dots, the like heart, the " +
        "save bookmark and the text on Lynx pages.",
    default = false,
) {
    category("Interface")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(buildDetailsPatch)
    val accent by colorOption(
        key = "accentColor",
        default = TIKTOK_ACCENT,
        title = "Accent color",
        description = "Pick a preset, or type a solid color code like #2D7FF9. TikTok original " +
            "leaves the red as it is. TikTok's lighter and darker reds follow the color you pick.",
        values = ACCENT_PRESETS,
    )
    val likeColor by colorOption(
        key = "likeColor",
        default = TIKTOK_ACCENT,
        title = "Like color",
        description = "The heart on a video you liked, in the feed and in its tap animation. " +
            "TikTok original leaves it red. It works in light, dark and AMOLED alike, with or " +
            "without a new accent.",
        values = LIKE_PRESETS,
    )
    val saveColor by colorOption(
        key = "saveColor",
        default = TIKTOK_SAVE,
        title = "Save color",
        description = "The bookmark on a video you saved to Favorites, in the feed and in its " +
            "animation. TikTok original leaves it yellow.",
        values = SAVE_PRESETS,
    )
    val followWallpaper by booleanOption(
        key = "followWallpaper",
        default = false,
        title = "Follow the wallpaper",
        description = "On Android 12 and up, buttons and red text take the color of the phone's " +
            "wallpaper theme and change when the wallpaper does, and the color above is not used. " +
            "Android 11 and older keep TikTok's red. The soft see-through reds stay as they are.",
        required = false,
    )
    val inAppPicker by booleanOption(
        key = "inAppPicker",
        default = true,
        title = "Picker in Metra settings",
        description = "Adds Accent color, Lynx text color, Like color and Save color to Metra " +
            "settings > App, so the buttons, the red text, the follow plus, the unread dots, the text " +
            "on Lynx pages, the like heart and the save bookmark can take TikTok's red, one of the five " +
            "colors or a color of your own without patching again. Turn this off if a 32-bit Morphe " +
            "Manager runs out of memory: the colors above then stay.",
        required = false,
    )
    // The text on Lynx pages, the search page's suggested words among them, carries its own colors
    // (#163). With the picker its hooks are in whatever was picked here, for Lynx text color (#591).
    dependsOn(lynxTextAccentPatch { followWallpaper == true || solidAccent(accent) != TIKTOK_ACCENT || inAppPicker != false })
    // The picker in Hushfeed settings rides AMOLED dark mode's theme hooks (#591).
    dependsOn(accentPickSwitchPatch { inAppPicker != false })
    // The like heart, the save bookmark, the follow plus and the unread badges aren't theme tokens,
    // so the picker recolors their files as TikTok loads them, from the colors patched here (#591).
    dependsOn(reactionPickPatch({ inAppPicker != false }) { version ->
        reactionPickFacts(
            version,
            checkedAccent(likeColor, "Like color"),
            checkedAccent(saveColor, "Save color"),
            if (followWallpaper == true) null else checkedAccent(accent),
        )
    })
    execute {
        // Checked before anything is read or written, so a refused color changes nothing.
        val target = checkedAccent(accent)
        val likeTarget = checkedAccent(likeColor, "Like color")
        val saveTarget = checkedAccent(saveColor, "Save color")
        val wallpaper = followWallpaper == true
        decode("res/**")
        val packageRoot = resourceFile("res").parentFile
        val decodedRoots = decodedPackageRoots(packageRoot)
        val decodable by lazy { listDecodableFiles("res/**").toSet() }
        val collisions = renamedPathCollisions(
            entries = listApkEntries("res/"),
            decodedDirectories = decodedResourceDirectories(decodedRoots),
            aliasOf = { name -> resourceFile(name, false).relativeTo(packageRoot).invariantSeparatorsPath },
            isDecoded = { name -> name in decodable || decodedRoots.any { it.resolve(name).isFile } },
        )
        if (collisions.isNotEmpty()) throw PatchException(renamedPathsRefusal(collisions.size, "Accent color"))
        // The picker's tokens, read before anything is written (#591): a refusal changes nothing.
        val pickTokens = if (inAppPicker != false) checkAccentPick() else null
        // The like heart and the save bookmark (#369), recolored in memory before anything is written.
        val reactionPictures = mutableListOf<Pair<File, ByteArray>>()
        for (reaction in reactionRecolors(packageMetadata.versionName, likeTarget, saveTarget)) {
            val shade = reactionShade(reaction.source, reaction.target)
            val files = reaction.files
            decode(
                *files.rawIcons.map { "res/raw*/$it.png" }.toTypedArray(),
                *files.drawables.map { "res/drawable*/$it.png" }.toTypedArray(),
                *(files.pictures + files.animations).map { "assets/$it" }.toTypedArray(),
            )
            val folders = resourceFile("res").listFiles().orEmpty().filter { it.isDirectory }
            val named = files.rawIcons.map { it to "raw" } + files.drawables.map { it to "drawable" }
            for ((name, type) in named) {
                val pictures = folders.filter { it.name == type || it.name.startsWith("$type-") }
                    .map { it.resolve("$name.png") }.filter { it.isFile }
                    .ifEmpty { throw PatchException(missingReactionRefusal(reaction.label, name)) }
                pictures.mapTo(reactionPictures) {
                    it to (recolorPng(it.readBytes(), shade) ?: throw PatchException(missingReactionRefusal(reaction.label, name)))
                }
            }
            for (path in files.pictures) {
                val picture = resourceFile("assets/$path").takeIf { it.isFile } ?: throw PatchException(missingReactionRefusal(reaction.label, path))
                reactionPictures += picture to (recolorPng(picture.readBytes(), shade) ?: throw PatchException(missingReactionRefusal(reaction.label, path)))
            }
            for (path in files.animations) {
                val animation = resourceFile("assets/$path").takeIf { it.isFile } ?: throw PatchException(missingReactionRefusal(reaction.label, path))
                val json = recolorLottie(animation.readText(Charsets.UTF_8), shade)
                    ?: throw PatchException(missingReactionRefusal(reaction.label, path))
                reactionPictures += animation to json.toByteArray(Charsets.UTF_8)
            }
        }
        val recolor = wallpaper || target != TIKTOK_ACCENT
        if (recolor) {
            // This build's accent tokens, or a refusal: a name carried over from another build is a guess.
            val tokens = accentTokens(packageMetadata.versionName)
            val iconNames = accentIcons(packageMetadata.versionName)
            decode("res/values*/styles.xml")
            if (wallpaper) decode("res/values*/colors.xml")
            iconNames.forEach { name -> decode("res/drawable*/$name.png") }
            val files = resourceFile("res").listFiles().orEmpty()
                .filter { it.isDirectory && it.name.startsWith("values") }
                .map { it.resolve("styles.xml") }.filter { it.exists() }
            // A dry run on a throwaway copy of each file first: a refusal leaves every file as it was.
            val found = files.flatMapTo(mutableSetOf()) {
                recolorAccentItems(readXml(it), tokens, accentRecolor(wallpaper, target, mutableSetOf()))
            }
            if (found != tokens) throw PatchException(incompleteAccentRefusal(tokens - found))
            // Icons with the red drawn in, each recolored in memory first for the same reason. A picture
            // can't take a color the phone picks later, so with the wallpaper choice each one splits into
            // a white layer and a red one the phone tints.
            decode(*iconNames.map { "res/drawable*/$it.png" }.toTypedArray())
            val drawables = resourceFile("res").listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("drawable") }
            val pictures = iconNames.map { name ->
                name to drawables.map { it.resolve("$name.png") }.filter { it.isFile }
                    .ifEmpty { throw PatchException(missingAccentIconRefusal(name)) }
            }
            val icons = if (wallpaper) emptyList() else pictures.flatMap { (name, files) ->
                files.map { it to (recolorRedPalette(it.readBytes(), target) ?: throw PatchException(missingAccentIconRefusal(name))) }
            }
            val layers = if (!wallpaper) emptyList() else pictures.flatMap { (name, files) ->
                files.map { Triple(name, it, splitRedPalette(it.readBytes()) ?: throw PatchException(missingAccentIconRefusal(name))) }
            }
            // The unread dots and counts fill with a color that much else shares, warnings among
            // them, so each badge's own fill takes the accent instead (#192). Read first, like the rest.
            decode("res/values/$WALLPAPER_COLORS_FILE", "res/values-v31/$WALLPAPER_COLORS_FILE")
            decode(*accentBadges(packageMetadata.versionName).map { "res/drawable*/$it.xml" }.toTypedArray())
            val colorsFile = resourceFile("res").resolve("values").resolve(WALLPAPER_COLORS_FILE)
            val namedColors = if (colorsFile.isFile) colorLiterals(readXml(colorsFile)) else emptyMap()
            val badges = accentBadges(packageMetadata.versionName).flatMap { name ->
                drawables.map { it.resolve("$name.xml") }.filter { it.isFile }
                    .ifEmpty { throw PatchException(missingAccentBadgeRefusal(name)) }
                    .map { it to (badgeFill(readXml(it), namedColors) ?: throw PatchException(missingAccentBadgeRefusal(name))) }
            }
            val wallpaperLiterals = mutableSetOf<String>()
            val colorFiles = if (wallpaper) wallpaperColorPaths(resourceFile("res")) else null
            val lynxFiles = wallpaperColorPaths(resourceFile("res"), LYNX_COLOR_PREFIX)
            val (lynxPlain, lynxSystem) = lynxColorEntries(wallpaper, target)
            for (file in files) {
                document(file.relativeTo(resourceFile(".")).invariantSeparatorsPath).use {
                    // The picker's shades come from TikTok's own values, so they go in before the recolor.
                    if (pickTokens != null) addAccentPickSiblings(it, pickTokens)
                    recolorAccentItems(it, tokens, accentRecolor(wallpaper, target, wallpaperLiterals))
                }
            }
            for ((badge, literal) in badges) {
                val color = accentRecolor(wallpaper, target, wallpaperLiterals)(literal) ?: continue
                document(badge.relativeTo(resourceFile(".")).invariantSeparatorsPath).use { setBadgeFill(it, color) }
            }
            for ((picture, bytes) in icons) picture.writeBytes(bytes)
            for ((name, picture, split) in layers) {
                val (white, tint) = wallpaperIconLayers(name)
                picture.resolveSibling("$white.png").writeBytes(split.first)
                picture.resolveSibling("$tint.png").writeBytes(split.second)
                picture.delete()
            }
            for (name in layers.map { it.first }.distinct()) {
                wallpaperLiterals.add(TIKTOK_ACCENT)
                resourceFile("res").resolve("drawable").apply { mkdirs() }.resolve("$name.xml")
                    .writeText(wallpaperIconDrawable(name, wallpaperReference(TIKTOK_ACCENT)!!), Charsets.UTF_8)
            }
            if (colorFiles != null) writeWallpaperColors(colorFiles, wallpaperLiterals)
            // The names the Lynx text hook looks up when a page asks for one of these reds.
            appendColorEntries(lynxFiles.first, lynxPlain)
            if (lynxSystem != null) appendColorEntries(lynxFiles.second, lynxSystem)
        }
        if (pickTokens != null) {
            if (!recolor) {
                for (file in accentStyleFiles()) {
                    document(file.relativeTo(resourceFile(".")).invariantSeparatorsPath).use { addAccentPickSiblings(it, pickTokens) }
                }
            }
            writeAccentPickResources(pickTokens)
        }
        for ((file, bytes) in reactionPictures) file.writeBytes(bytes)
        BuildDetails.applied(resourceFile(BUILD_DETAILS_ASSET), "accentColor")
        releaseResourceTable()
    }
}

/**
 * The accent tokens per build, by the name TikTok's TUX token table gives each (the method that
 * returns an attr id per token name maps "UIShapePrimary" to attr a15 on 48.1.3): its dark palette
 * literal, then its light one. The semantic attrs point at `?attr/<dark>` in the dark themes and
 * `?attr/<light>` in the light ones, and a few themes send UIShapePrimary and UITextPrimaryDisplay
 * to `?attr/ea`, a green of their own that stays. UIShapeDanger is red too and isn't listed:
 * warnings keep it. Every name moves a place or three from one build to the next.
 * AccentColorPaletteTest holds each declared build's fixture to its entry here.
 */
internal val ACCENT_TOKENS: Map<String, Map<String, Pair<String, String>>> = linkedMapOf(
    "48.1.3" to linkedMapOf(
        "UIShapePrimary" to ("ahf" to "awr"),
        "UIShapePrimary2" to ("ahg" to "aws"),
        "UIShapePrimary3" to ("ahh" to "awt"),
        "UIShapePrimary4" to ("ahi" to "awu"),
        "UIShapePrimary5" to ("ahj" to "awv"),
        "UITextPrimary" to ("aj8" to "ayj"),
        "UITextPrimaryDisplay" to ("aj9" to "ayk"),
    ),
)

/** Every palette item name the patch recolors on this build, or a refusal. */
internal fun accentTokens(versionName: String?): Set<String> {
    val tokens = versionName?.let { ACCENT_TOKENS[it] } ?: throw PatchException(unreadAccentRefusal(versionName))
    return tokens.values.flatMapTo(linkedSetOf()) { listOf(it.first, it.second) }
}

internal fun unreadAccentRefusal(versionName: String?): String {
    val build = if (versionName.isNullOrBlank()) "this TikTok build" else "TikTok $versionName"
    val known = ACCENT_TOKENS.keys.toList()
    val builds = if (known.size == 1) known.single() else known.dropLast(1).joinToString(", ") + " and " + known.last()
    return "Accent color hasn't read the accent palette of $build, so nothing was changed. TikTok " +
        "renames its colors from one build to the next, and a name taken from another build can " +
        "recolor a background or a warning. The palette is known for TikTok $builds."
}

/**
 * Drawables with TikTok's red drawn into their pixels, per build, which the palette rewrite can't
 * reach. On 48.1.3 `btg` is the follow plus under each feed avatar (FeedAvatarDefaultAssem sets it
 * as an icon res, or as a TuxIcon behind a flag) and on a DM's profile card (#84). Each is a
 * palette PNG of TikTok's red, white and the blends between them, so only its palette changes.
 * AccentColorPaletteTest holds each declared build's fixture to its entry here.
 */
internal val ACCENT_ICONS: Map<String, List<String>> = linkedMapOf(
    "48.1.3" to listOf("btg"),
)

/** The drawables to recolor on this build, or a refusal. */
internal fun accentIcons(versionName: String?): List<String> =
    versionName?.let { ACCENT_ICONS[it] } ?: throw PatchException(unreadAccentRefusal(versionName))

internal fun missingAccentIconRefusal(name: String): String =
    "Accent color: this TikTok has no red follow plus picture where the patch looked ($name), so its " +
        "resources aren't the ones this patch read. Nothing was changed."

/**
 * The unread badges per build: shape drawables filled with TikTok's red through a color that many
 * other views use, warnings among them, so the palette rewrite can't reach them and the color itself
 * can't change. On 48.1.3 `bv1` is the count pill the bottom bar puts on the Inbox tab (the tab
 * logic builds it in code and loads it through PreDrawableInflate) and `bw7` is the plain dot on a
 * tab or beside a list row. The LIVE bubble over the Inbox tab reads UIShapePrimary, so without
 * these it took the accent while the count under it stayed red (#192). AccentColorPaletteTest holds
 * each declared build's fixture to its entry here.
 */
internal val ACCENT_BADGES: Map<String, List<String>> = linkedMapOf(
    "48.1.3" to listOf("bv1", "bw7"),
)

/** The badge drawables to recolor on this build, or a refusal. */
internal fun accentBadges(versionName: String?): List<String> =
    versionName?.let { ACCENT_BADGES[it] } ?: throw PatchException(unreadAccentRefusal(versionName))

internal fun missingAccentBadgeRefusal(name: String): String =
    "Accent color: this TikTok has no red unread badge where the patch looked ($name), so its " +
        "resources aren't the ones this patch read. Nothing was changed."

/** Each `<color>` in a values file whose value is a literal, by name. */
internal fun colorLiterals(colors: Document): Map<String, String> {
    val entries = colors.getElementsByTagName("color")
    return (0 until entries.length).map { entries.item(it) as Element }
        .filter { it.textContent.trim().startsWith("#") }
        .associate { it.getAttribute("name") to it.textContent.trim() }
}

/**
 * The red a badge [drawable] fills with: the color of its one `solid`, given as a literal or as a
 * `@color/` name that [colors] holds a literal for. Null when it isn't a shape with one solid fill
 * in TikTok's red family.
 */
internal fun badgeFill(drawable: Document, colors: Map<String, String>): String? {
    if (drawable.documentElement.tagName != "shape") return null
    val solids = drawable.getElementsByTagName("solid")
    if (solids.length != 1) return null
    val value = (solids.item(0) as Element).getAttribute("android:color").trim()
    val literal = if (value.startsWith("@color/")) colors[value.removePrefix("@color/")] else value
    return literal?.takeIf(::isRedLiteral)
}

/** Fills the badge shape [drawable] with [color], a literal or a color reference. */
internal fun setBadgeFill(drawable: Document, color: String) {
    (drawable.getElementsByTagName("solid").item(0) as Element).setAttribute("android:color", color)
}

/**
 * [png] with every palette entry that is TikTok's red, white or a blend of the two moved the same
 * distance from white toward [target]; transparency stays in the PNG's tRNS chunk, so the edges
 * keep their smoothing. Null when [png] isn't a palette PNG or has no red in its palette. Only the
 * PLTE chunk and its checksum change, so no image decoding is needed (Morphe Manager patches on
 * the phone, where there's no image library).
 */
internal fun recolorRedPalette(png: ByteArray, target: String): ByteArray? {
    val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    if (png.size < 33 || !png.copyOfRange(0, 8).contentEquals(signature)) return null
    // IHDR comes first, and its color type 3 is a palette image.
    if (String(png, 12, 4, Charsets.US_ASCII) != "IHDR" || png[25].toInt() != 3) return null
    val to = target.removePrefix("#").takeLast(6).toInt(16)
    val out = png.copyOf()
    var at = 8
    while (at + 12 <= png.size) {
        val length = ((png[at].toInt() and 0xff) shl 24) or ((png[at + 1].toInt() and 0xff) shl 16) or
            ((png[at + 2].toInt() and 0xff) shl 8) or (png[at + 3].toInt() and 0xff)
        if (length < 0 || at + 12 + length > png.size) return null
        if (String(png, at + 4, 4, Charsets.US_ASCII) != "PLTE") {
            at += 12 + length
            continue
        }
        var reds = 0
        for (entry in at + 8 until at + 8 + length - 2 step 3) {
            val rgb = ((png[entry].toInt() and 0xff) shl 16) or ((png[entry + 1].toInt() and 0xff) shl 8) or
                (png[entry + 2].toInt() and 0xff)
            val blend = redBlend(rgb) ?: continue
            if (blend >= 0.5) reds++
            for ((channel, shift) in listOf(16, 8, 0).withIndex()) {
                val wanted = to shr shift and 0xff
                out[entry + channel] = (255 - blend * (255 - wanted)).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        if (reds == 0) return null
        val crc = CRC32().apply { update(out, at + 4, 4 + length) }.value
        for (i in 0 until 4) out[at + 8 + length + i] = (crc shr (24 - 8 * i)).toByte()
        return out
    }
    return null
}

/**
 * [png] as two pictures for the wallpaper choice, drawn one over the other: its white parts, and
 * its red parts in white for the phone to tint. A picture can't take a color the phone picks
 * later, but a tint can (#163). Each palette entry that is TikTok's red, white or a blend splits
 * so the tinted layer over the white one draws that blend: with the entry's alpha a and its share
 * of red t, the top layer keeps a·t and the one under it a·(1−t)/(1−a·t). Other entries stay in
 * the bottom layer as they are. Null when [png] isn't a palette PNG or has no red in its palette.
 * Only PLTE and tRNS change.
 */
internal fun splitRedPalette(png: ByteArray): Pair<ByteArray, ByteArray>? {
    val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
    if (png.size < 33 || !png.copyOfRange(0, 8).contentEquals(signature)) return null
    if (String(png, 12, 4, Charsets.US_ASCII) != "IHDR" || png[25].toInt() != 3) return null
    val chunks = mutableListOf<Pair<String, ByteArray>>()
    var at = 8
    while (at + 12 <= png.size) {
        val length = ((png[at].toInt() and 0xff) shl 24) or ((png[at + 1].toInt() and 0xff) shl 16) or
            ((png[at + 2].toInt() and 0xff) shl 8) or (png[at + 3].toInt() and 0xff)
        if (length < 0 || at + 12 + length > png.size) return null
        chunks += String(png, at + 4, 4, Charsets.US_ASCII) to png.copyOfRange(at + 8, at + 8 + length)
        at += 12 + length
    }
    val palette = chunks.firstOrNull { it.first == "PLTE" }?.second ?: return null
    val count = palette.size / 3
    val alphas = chunks.firstOrNull { it.first == "tRNS" }?.second ?: ByteArray(0)
    val basePalette = palette.copyOf()
    val tintPalette = palette.copyOf()
    val baseAlphas = ByteArray(count)
    val tintAlphas = ByteArray(count)
    var reds = 0
    for (i in 0 until count) {
        val rgb = ((palette[3 * i].toInt() and 0xff) shl 16) or ((palette[3 * i + 1].toInt() and 0xff) shl 8) or
            (palette[3 * i + 2].toInt() and 0xff)
        val a = (if (i < alphas.size) alphas[i].toInt() and 0xff else 255) / 255.0
        val blend = redBlend(rgb)
        if (blend == null) {
            baseAlphas[i] = (a * 255).roundToInt().toByte()
            continue
        }
        if (blend >= 0.5) reds++
        for (channel in 0 until 3) {
            basePalette[3 * i + channel] = -1
            tintPalette[3 * i + channel] = -1
        }
        val top = a * blend
        val under = if (top >= 1.0) 0.0 else a * (1 - blend) / (1 - top)
        tintAlphas[i] = (top * 255).roundToInt().coerceIn(0, 255).toByte()
        baseAlphas[i] = (under * 255).roundToInt().coerceIn(0, 255).toByte()
    }
    if (reds == 0) return null
    fun build(newPalette: ByteArray, newAlphas: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(signature)
        fun write(type: String, data: ByteArray) {
            for (shift in listOf(24, 16, 8, 0)) out.write(data.size shr shift and 0xff)
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            out.write(typeBytes)
            out.write(data)
            val crc = CRC32().apply { update(typeBytes); update(data) }.value
            for (shift in listOf(24, 16, 8, 0)) out.write((crc shr shift and 0xff).toInt())
        }
        for ((type, data) in chunks) {
            when (type) {
                "tRNS" -> continue
                "PLTE" -> {
                    write(type, newPalette)
                    write("tRNS", newAlphas)
                }
                else -> write(type, data)
            }
        }
        return out.toByteArray()
    }
    return build(basePalette, baseAlphas) to build(tintPalette, tintAlphas)
}

/** What the two layers of a split [name] are called, beside the picture they replace. */
internal fun wallpaperIconLayers(name: String): Pair<String, String> =
    "${WALLPAPER_ICON_PREFIX}${name}_white" to "${WALLPAPER_ICON_PREFIX}${name}_tint"

internal const val WALLPAPER_ICON_PREFIX = "hushfeed_wallpaper_"

/**
 * The drawable that takes [name]'s place with the wallpaper choice: its white layer, and over it
 * the red layer tinted with [color], a color that is the system accent on Android 12 and up and
 * TikTok's red below. It keeps [name], so the id TikTok's code loads stays the same.
 */
internal fun wallpaperIconDrawable(name: String, color: String): String {
    val (white, tint) = wallpaperIconLayers(name)
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
        "<layer-list xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
        "    <item android:drawable=\"@drawable/$white\" />\n" +
        "    <item>\n" +
        "        <bitmap android:src=\"@drawable/$tint\" android:tint=\"$color\" />\n" +
        "    </item>\n" +
        "</layer-list>\n"
}

/**
 * How far [rgb] is from white toward TikTok's red, 0 to 1, or null when it isn't white, that red or
 * a blend of the two. The red channel barely moves between them, so green and blue have to agree.
 */
internal fun redBlend(rgb: Int): Double? {
    val red = TIKTOK_ACCENT.substring(1).toInt(16)
    if ((rgb shr 16 and 0xff) < 240) return null
    val green = (255 - (rgb shr 8 and 0xff)).toDouble() / (255 - (red shr 8 and 0xff))
    val blue = (255 - (rgb and 0xff)).toDouble() / (255 - (red and 0xff))
    if (abs(green - blue) > 0.12) return null
    return ((green + blue) / 2).coerceIn(0.0, 1.0)
}

internal fun incompleteAccentRefusal(missing: Set<String>): String =
    "Accent color: this TikTok has no red to change for ${missing.sorted().joinToString(", ")}, so " +
        "its palette isn't the one this patch read. Nothing was changed."

/** The color as `#RRGGBB`, or a refusal that says what to type. */
internal fun checkedAccent(raw: String?, option: String = "Accent color"): String = solidAccent(raw) ?: throw PatchException(
    "$option: '${raw.orEmpty()}' isn't a solid color code. Pick a preset or type six hex " +
        "digits like #2D7FF9. Nothing was changed.",
)

/** `#RRGGBB` or `#FFRRGGBB`, given back as uppercase `#RRGGBB`, or null for anything else. */
internal fun solidAccent(raw: String?): String? {
    val match = Regex("#(?:[fF]{2})?([0-9a-fA-F]{6})").matchEntire(raw?.trim() ?: return null) ?: return null
    return "#" + match.groupValues[1].uppercase(Locale.ROOT)
}

/**
 * Recolors every `<item name="...">` in [names] whose value is a red literal, and returns the
 * names it changed. White (a palette's UIShapePrimary5 in the high-contrast theme), references and
 * anything else that isn't red stay.
 */
internal fun recolorAccentItems(styles: Document, names: Set<String>, target: String): Set<String> =
    recolorAccentItems(styles, names) { literal -> accentShade(literal, target) }

/**
 * The same walk with the new value left to [recolor], which answers null for a literal that
 * stays as it is. Such an item still counts as found, because its red was there to change.
 */
internal fun recolorAccentItems(styles: Document, names: Set<String>, recolor: (String) -> String?): Set<String> {
    val changed = mutableSetOf<String>()
    val items = styles.getElementsByTagName("item")
    for (index in 0 until items.length) {
        val item = items.item(index) as Element
        val name = item.getAttribute("name")
        if (name !in names || !isRedLiteral(item.textContent)) continue
        recolor(item.textContent)?.let { item.textContent = it }
        changed.add(name)
    }
    return changed
}

/** What each accent item becomes: a shade of [target], or with [wallpaper] a reference collected into [literals]. */
internal fun accentRecolor(wallpaper: Boolean, target: String, literals: MutableSet<String>): (String) -> String? =
    if (wallpaper) { literal -> wallpaperReference(literal)?.also { literals.add(literal) } }
    else { literal -> accentShade(literal, target) }

/**
 * The file both wallpaper color tables go into, in `values` and in `values-v31`. The patcher takes
 * a values file's resource type from its name, so a file of our own name fails to encode: the
 * entries join the APK's `colors.xml`, or start one in `values-v31`, which the name makes a color file.
 */
internal const val WALLPAPER_COLORS_FILE = "colors.xml"

/** What every color the wallpaper choice adds is named from. */
internal const val WALLPAPER_COLOR_PREFIX = "hushfeed_accent_"

/**
 * Android's system accent ramp as (tone, step) pairs: `system_accent1_<step>` has a tone (the L*
 * of CIELAB lightness) of about [tone]. Android 12 and up fill the ramp from the wallpaper.
 */
internal val WALLPAPER_STEPS: List<Pair<Int, Int>> = listOf(
    99 to 10, 95 to 50, 90 to 100, 80 to 200, 70 to 300, 60 to 400, 50 to 500, 40 to 600, 30 to 700, 20 to 800, 10 to 900,
)

/**
 * The ramp step that stands in for an accent literal. TikTok's own red sits at tone 50 (step 500),
 * which keeps its white label above 4.5:1, and every other shade moves along the ramp by the
 * lightness it differs from the base red by: lighter text on dark, darker text on light.
 */
internal fun wallpaperStep(literal: String): Int {
    val base = hsl(TIKTOK_ACCENT.substring(1).toInt(16)).l
    val tone = 50 + (hsl(literalRgb(literal) ?: throw IllegalArgumentException("not a color literal: $literal")).l - base) * 100
    return WALLPAPER_STEPS.minByOrNull { abs(it.first - tone) }!!.second
}

/** Whether the literal has no transparency: six digits, or eight starting with ff. */
internal fun isOpaqueLiteral(literal: String): Boolean {
    val hex = literal.trim().removePrefix("#")
    return hex.length == 6 || (hex.length == 8 && hex.startsWith("ff", ignoreCase = true))
}

/** The color resource name for an opaque literal, one per red, however many items hold it. */
internal fun wallpaperColorName(literal: String): String =
    WALLPAPER_COLOR_PREFIX + String.format(Locale.ROOT, "%06x", literalRgb(literal) ?: throw IllegalArgumentException("not a color literal: $literal"))

/**
 * What an item holding [literal] becomes with the wallpaper choice: a reference to a color that
 * is the system accent on Android 12 and up and the literal itself below. Null for a see-through
 * red: a color resource can't take a system color at a fraction of its strength, so those keep
 * their red.
 */
internal fun wallpaperReference(literal: String): String? =
    if (isOpaqueLiteral(literal)) "@color/" + wallpaperColorName(literal) else null

/**
 * The two color files the patch adds names starting with [prefix] to, or a refusal when either
 * already holds one of them or has no closing tag to add them before. It runs before anything is
 * written, so a refusal leaves the APK as it was.
 */
internal fun wallpaperColorPaths(res: File, prefix: String = WALLPAPER_COLOR_PREFIX): Pair<File, File> {
    val files = res.resolve("values").resolve(WALLPAPER_COLORS_FILE) to res.resolve("values-v31").resolve(WALLPAPER_COLORS_FILE)
    for (file in listOf(files.first, files.second).filter { it.isFile }) {
        val text = file.readText(Charsets.UTF_8)
        if (text.contains("name=\"$prefix")) {
            throw PatchException(
                "Accent color: this TikTok already has colors named $prefix* in its resources, so the " +
                    "patch would write over them. Nothing was changed.",
            )
        }
        if (!text.contains("</resources>")) {
            throw PatchException("Accent color: ${file.parentFile.name}/${file.name} has no closing resources tag. Nothing was changed.")
        }
    }
    return files
}

/**
 * The reds Lynx pages draw text in, which no resource holds (#163): the "You may like" words in
 * search are the first on dark and the second on light, the same pair as the palettes' red text.
 */
internal val LYNX_TEXT_REDS = listOf("#FF576F", "#E10543")

/** What the color each Lynx red becomes is named from. The extension looks these names up. */
internal const val LYNX_COLOR_PREFIX = "hushfeed_lynx_"

internal fun lynxColorName(literal: String): String =
    LYNX_COLOR_PREFIX + String.format(Locale.ROOT, "%06x", literalRgb(literal) ?: throw IllegalArgumentException("not a color literal: $literal"))

/**
 * The `<color>` lines for the Lynx reds. In `values` each is the preset's shade, or under the
 * wallpaper choice the red itself, and then `values-v31` points it at the system step for that
 * red as the palette's references do. Without the wallpaper choice there are no `values-v31` lines.
 */
internal fun lynxColorEntries(wallpaper: Boolean, target: String): Pair<String, String?> {
    fun lines(value: (String) -> String) = buildString {
        for (literal in LYNX_TEXT_REDS.sortedBy(::lynxColorName)) {
            append("    <color name=\"${lynxColorName(literal)}\">${value(literal).lowercase(Locale.ROOT)}</color>\n")
        }
    }
    val plain = lines { if (wallpaper) it else accentShade(it, target) }
    return plain to if (wallpaper) lines { "@android:color/system_accent1_${wallpaperStep(it)}" } else null
}

/**
 * The two color tables for [literals]: `values` gives each red back as it was, and `values-v31`
 * points the same names at the system accent step for that red's lightness, so Android 12 and
 * up pick them up and older versions never meet a resource they don't have.
 */
internal fun wallpaperColorTables(literals: Collection<String>): Pair<String, String> {
    val (plain, system) = wallpaperColorEntries(literals)
    return newColorsFile(plain) to newColorsFile(system)
}

private fun newColorsFile(entries: String) = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n$entries</resources>\n"

/** The `<color>` lines of each table, one per opaque red, in name order. */
internal fun wallpaperColorEntries(literals: Collection<String>): Pair<String, String> {
    val reds = literals.filter(::isOpaqueLiteral).associateBy(::wallpaperColorName).toSortedMap()
    fun lines(value: (String) -> String) = buildString {
        for ((name, literal) in reds) append("    <color name=\"$name\">${value(literal)}</color>\n")
    }
    return lines { it.trim().lowercase(Locale.ROOT) } to lines { "@android:color/system_accent1_${wallpaperStep(it)}" }
}

/** Adds each table's entries to the end of its file's `resources`, or writes a new file where there is none. */
internal fun writeWallpaperColors(files: Pair<File, File>, literals: Collection<String>) {
    val (plain, system) = wallpaperColorEntries(literals)
    appendColorEntries(files.first, plain)
    appendColorEntries(files.second, system)
}

/** Adds [entries] to the end of the file's `resources`, or writes a new file where there is none. */
internal fun appendColorEntries(file: File, entries: String) {
    file.parentFile.mkdirs()
    if (!file.isFile) {
        file.writeText(newColorsFile(entries), Charsets.UTF_8)
        return
    }
    val text = file.readText(Charsets.UTF_8)
    val end = text.lastIndexOf("</resources>")
    if (end < 0) throw PatchException("Accent color: ${file.name} has no closing resources tag. Nothing was changed.")
    val lead = if (text.substring(0, end).endsWith("\n")) "" else "\n"
    file.writeText(text.substring(0, end) + lead + entries + text.substring(end), Charsets.UTF_8)
}

/** A `#RRGGBB` or `#AARRGGBB` literal in the red family: a saturated hue within 40 degrees of red. */
internal fun isRedLiteral(value: String): Boolean {
    val rgb = literalRgb(value) ?: return false
    val color = hsl(rgb)
    return color.s >= 0.35 && color.l in 0.15..0.9 && (color.h >= 320.0 || color.h <= 20.0)
}

/**
 * [literal] moved from TikTok's red to [target], keeping its alpha. TikTok's palettes hold
 * lighter reds for text on dark and darker ones for text on light, so each shade keeps its
 * distance from the base red: the hue turns by the target's turn, saturation scales with the
 * target's, and lightness moves by the target's offset. TikTok's own red comes out as [target].
 */
internal fun accentShade(literal: String, target: String): String {
    val hex = literal.trim().removePrefix("#")
    val alpha = if (hex.length == 8) hex.substring(0, 2).lowercase(Locale.ROOT) else ""
    val from = hsl(literalRgb(literal) ?: throw IllegalArgumentException("not a color literal: $literal"))
    val base = hsl(TIKTOK_ACCENT.substring(1).toInt(16))
    val to = hsl(target.removePrefix("#").takeLast(6).toInt(16))
    val hue = ((to.h + from.h - base.h) % 360.0 + 360.0) % 360.0
    val saturation = if (base.s == 0.0) to.s else (from.s * to.s / base.s).coerceIn(0.0, 1.0)
    val lightness = (from.l + to.l - base.l).coerceIn(0.0, 1.0)
    return "#" + alpha + String.format(Locale.ROOT, "%06x", rgb(Hsl(hue, saturation, lightness)))
}

private fun literalRgb(value: String): Int? {
    val hex = value.trim().removePrefix("#")
    if (!value.trim().startsWith("#") || (hex.length != 6 && hex.length != 8)) return null
    if (!hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return hex.takeLast(6).toInt(16)
}

internal class Hsl(val h: Double, val s: Double, val l: Double)

internal fun hsl(rgb: Int): Hsl {
    val r = (rgb shr 16 and 0xff) / 255.0
    val g = (rgb shr 8 and 0xff) / 255.0
    val b = (rgb and 0xff) / 255.0
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val l = (max + min) / 2
    val d = max - min
    if (d == 0.0) return Hsl(0.0, 0.0, l)
    val s = d / (1 - abs(2 * l - 1))
    val h = when (max) {
        r -> 60 * ((g - b) / d)
        g -> 60 * ((b - r) / d + 2)
        else -> 60 * ((r - g) / d + 4)
    }
    return Hsl((h + 360.0) % 360.0, s.coerceIn(0.0, 1.0), l)
}

internal fun rgb(color: Hsl): Int {
    val chroma = (1 - abs(2 * color.l - 1)) * color.s
    val sector = color.h / 60
    val x = chroma * (1 - abs(sector % 2 - 1))
    val (r, g, b) = when {
        sector < 1 -> Triple(chroma, x, 0.0)
        sector < 2 -> Triple(x, chroma, 0.0)
        sector < 3 -> Triple(0.0, chroma, x)
        sector < 4 -> Triple(0.0, x, chroma)
        sector < 5 -> Triple(x, 0.0, chroma)
        else -> Triple(chroma, 0.0, x)
    }
    val m = color.l - chroma / 2
    fun channel(value: Double) = ((value + m) * 255).roundToInt().coerceIn(0, 255)
    return (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
}
