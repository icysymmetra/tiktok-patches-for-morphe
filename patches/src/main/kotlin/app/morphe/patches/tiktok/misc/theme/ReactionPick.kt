/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.theme

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.navigation.branchTargets
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.getReference
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val REACTION_PICK_EXTENSION = "Lapp/morphe/extension/tiktok/theme/ReactionPick;"

/** TikTok's icon drawable, which loads the liked heart, the saved bookmark and the follow plus. */
internal const val TUX_ICON_DRAWABLE = "Lcom/bytedance/tux/drawable/TuxIconDrawable;"

/** What Lottie throws when an animation's pictures have no folder, loaded only where it opens them. */
internal const val LOTTIE_NO_IMAGES_FOLDER = "You must set an images folder before loading an image. " +
    "Set it with LottieComposition#setImagesFolder or LottieDrawable#setImagesFolder"

private const val ASSET_MANAGER = "Landroid/content/res/AssetManager;"
private const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"
private const val REACTION_OPEN = "$REACTION_PICK_EXTENSION->open(${ASSET_MANAGER}Ljava/lang/String;)Ljava/io/InputStream;"
private const val REACTION_ICON = "$REACTION_PICK_EXTENSION->icon(${DRAWABLE}I)$DRAWABLE"
private const val REACTION_HOME_BADGE = "$REACTION_PICK_EXTENSION->homeBadge(${DRAWABLE}I)$DRAWABLE"

/**
 * TikTok's home screen drawable cache. It makes the bottom bar's Inbox count and dot at launch and
 * hands them to the tab when it builds a badge.
 */
internal const val PRE_DRAWABLE_INFLATE = "Lcom/ss/android/ugc/aweme/homepage/ui/inflate/PreDrawableInflate;"

/** The index of every `AssetManager.open(String)` call in these instructions. */
internal fun List<Instruction>.assetOpens(): List<Int> = indices.filter { index ->
    val call = this[index]
    call.opcode == Opcode.INVOKE_VIRTUAL && call.getReference<MethodReference>()?.let {
        it.definingClass == ASSET_MANAGER && it.name == "open" &&
            it.parameterTypes.map(Any::toString) == listOf("Ljava/lang/String;")
    } == true
}

private fun Method.loadedStrings(): List<String> =
    implementation?.instructions?.mapNotNull { it.getReference<StringReference>()?.string }.orEmpty()

/**
 * Lottie's asset loader: static, takes the context, the asset's name and a cache key, tells a zip
 * from an animation by the name's ending, and opens the asset.
 */
internal fun Method.isLottieAssetLoader(): Boolean =
    AccessFlags.STATIC.isSet(accessFlags) &&
        parameterTypes.map(Any::toString) == listOf("Landroid/content/Context;", "Ljava/lang/String;", "Ljava/lang/String;") &&
        loadedStrings().let { ".zip" in it && ".lottie" in it } &&
        implementation!!.instructions.toList().assetOpens().isNotEmpty()

/** Where Lottie opens an animation's pictures from its images folder. */
internal fun Method.isLottieImageLoader(): Boolean =
    LOTTIE_NO_IMAGES_FOLDER in loadedStrings() && implementation!!.instructions.toList().assetOpens().isNotEmpty()

/** Opens each asset at [opens] through the extension instead, with TikTok's own registers. */
internal fun MutableMethod.openAssetsThroughReactionPick(opens: List<Int>) {
    val instructions = implementation!!.instructions.toList()
    for (index in opens) {
        val call = instructions[index] as FiveRegisterInstruction
        replaceInstruction(index, "invoke-static { v${call.registerC}, v${call.registerD} }, $REACTION_OPEN")
    }
}

/**
 * Where TikTok's icon drawable keeps the picture it loaded: the store into its drawable field
 * right before it records the icon's resource id. [value] holds the picture, [owner] the drawable
 * and [id] the resource id.
 */
internal class TuxIconKeep(val store: Int, val value: Int, val owner: Int, val field: FieldReference, val id: Int)

/** The icon drawable's (Context, int) constructor. */
internal fun ClassDef.tuxIconConstructor(): Method? = methods.singleOrNull {
    it.name == "<init>" && it.parameterTypes.map(Any::toString) == listOf("Landroid/content/Context;", "I")
}

/** Where [this], the icon drawable's constructor, keeps its picture, or null. */
internal fun Method.tuxIconKeep(): TuxIconKeep? {
    val instructions = implementation?.instructions?.toList() ?: return null
    val iconRes = instructions.indexOfFirst { instruction ->
        instruction.opcode == Opcode.IPUT && instruction.getReference<FieldReference>()?.let {
            it.definingClass == TUX_ICON_DRAWABLE && it.name == "iconRes" && it.type == "I"
        } == true
    }
    if (iconRes < 1) return null
    val keep = instructions[iconRes - 1]
    if (keep.opcode != Opcode.IPUT_OBJECT) return null
    val field = keep.getReference<FieldReference>() ?: return null
    if (field.definingClass != TUX_ICON_DRAWABLE || field.type != DRAWABLE) return null
    keep as TwoRegisterInstruction
    return TuxIconKeep(iconRes - 1, keep.registerA, keep.registerB, field, (instructions[iconRes] as TwoRegisterInstruction).registerA)
}

/**
 * Hands the picture the icon drawable just kept to the extension and keeps what comes back, right
 * after TikTok's own store, where nothing branches.
 */
internal fun MutableMethod.keepTuxIconThroughReactionPick(keep: TuxIconKeep) {
    if (keep.store + 1 in branchTargets()) {
        throw PatchException("Accent color: something jumps between the icon drawable's two stores, so the icon colors can't go in there.")
    }
    if (maxOf(keep.value, keep.owner, keep.id) > 15) {
        throw PatchException("Accent color: the icon drawable keeps its picture past v15, which the hook can't name.")
    }
    addInstructions(
        keep.store + 1,
        """
            invoke-static { v${keep.value}, v${keep.id} }, $REACTION_ICON
            move-result-object v${keep.value}
            iput-object v${keep.value}, v${keep.owner}, ${keep.field}
        """,
    )
}

/**
 * The home screen cache's getter for one drawable, `(int id, Context)`: the one that falls back to
 * `Context.getDrawable(id)` when nothing was made ahead (LIZ on 48.1.3). Its sibling with the same
 * signature only copies what's cached and goes through this one, so it isn't it.
 */
internal fun ClassDef.preDrawableGetter(): Method? = methods.singleOrNull { method ->
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == DRAWABLE &&
        method.parameterTypes.map(Any::toString) == listOf("I", "Landroid/content/Context;") &&
        method.implementation?.instructions?.any { instruction ->
            instruction.getReference<MethodReference>()?.let {
                it.definingClass == "Landroid/content/Context;" && it.name == "getDrawable" &&
                    it.parameterTypes.map(Any::toString) == listOf("I")
            } == true
        } == true
}

/**
 * Hands each drawable the home screen cache's getter returns, with the id it was asked for, to the
 * extension, and returns what comes back, so the bottom bar's Inbox count and dot take the accent
 * the Inbox rows already take (#591). Each hook takes over its return's label, so a branch to the
 * return runs it too.
 */
internal fun MutableMethod.passHomeBadgesThroughReactionPick() {
    val instructions = implementation!!.instructions.toList()
    val id = implementation!!.registerCount - 2
    if (AccessFlags.STATIC.isSet(accessFlags) || id < 1) {
        throw PatchException("Accent color: the home screen's drawable getter isn't the one this patch read.")
    }
    if (instructions.any { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == id }) {
        throw PatchException("Accent color: the home screen's drawable getter reuses the id it was asked for.")
    }
    val returns = instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
    if (returns.isEmpty()) throw PatchException("Accent color: the home screen's drawable getter has no return.")
    for ((index, instruction) in returns.sortedByDescending { it.index }) {
        val drawable = (instruction as OneRegisterInstruction).registerA
        if (maxOf(drawable, id) > 15) {
            throw PatchException("Accent color: the home screen's drawable getter returns past v15, which the hook can't name.")
        }
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$drawable, v$id }, $REACTION_HOME_BADGE
                move-result-object v$drawable
            """,
        )
    }
}

/**
 * The line the extension reads (ReactionPick.patchedFacts): the colors this patch left the like
 * heart, the save bookmark and the follow plus in, and the files that draw them and the unread
 * badges on this build. [accent] is null when the follow plus follows the wallpaper, which leaves
 * it a picture of two layers the extension doesn't recolor.
 */
internal fun reactionPickFacts(versionName: String?, like: String, save: String, accent: String?): String {
    val likeFiles = versionName?.let { LIKE_FILES[it] } ?: throw PatchException(unreadReactionRefusal("Like color", versionName))
    val saveFiles = versionName?.let { SAVE_FILES[it] } ?: throw PatchException(unreadReactionRefusal("Save color", versionName))
    fun icons(files: ReactionFiles) = files.rawIcons.map { "raw/$it" } + files.drawables.map { "drawable/$it" }
    fun paths(files: ReactionFiles) = files.pictures + files.animations
    return listOf(
        "like" to listOf(like),
        "save" to listOf(save),
        "accent" to listOfNotNull(accent),
        "likeIcons" to icons(likeFiles),
        "likeFiles" to paths(likeFiles),
        "saveIcons" to icons(saveFiles),
        "saveFiles" to paths(saveFiles),
        "followIcons" to accentIcons(versionName).map { "drawable/$it" },
        "badges" to accentBadges(versionName).map { "drawable/$it" },
    ).joinToString(";") { (key, values) -> key + "=" + values.joinToString(",") }
}

/** Writes [facts] into the extension's stub, which answers an empty line until then. */
internal fun MutableMethod.writeReactionPickFacts(facts: String) {
    if (facts.any { it == '"' || it == '\\' || it < ' ' }) {
        throw PatchException("Accent color: the icon colors' file list holds a character smali can't carry.")
    }
    returnEarly(facts)
}

/**
 * Like color and Save color in Hushfeed settings, and the Accent color pick's follow plus and
 * unread badges (#591), while [active] (the patch's inAppPicker option). Lottie's asset loader and
 * the loader for an animation's pictures open their files through the extension, TikTok's icon
 * drawable hands it each picture it loads, and the extension recolors the ones [facts] names. Every
 * method is found before anything is written.
 */
internal fun reactionPickPatch(active: () -> Boolean, facts: (String?) -> String) = bytecodePatch {
    dependsOn(settingsPatch, sharedExtensionPatch)
    execute {
        if (!active()) return@execute
        val line = facts(packageMetadata.versionName)
        val assetLoaders = Fingerprint(
            strings = listOf(".zip", ".lottie"),
            custom = { method: Method, _: ClassDef -> method.isLottieAssetLoader() },
        ).matchAllOrNull().orEmpty()
        if (assetLoaders.isEmpty()) throw PatchException("Accent color: couldn't find Lottie's asset loader for the like and save animations.")
        val imageLoaders = Fingerprint(
            strings = listOf(LOTTIE_NO_IMAGES_FOLDER),
            custom = { method: Method, _: ClassDef -> method.isLottieImageLoader() },
        ).matchAllOrNull().orEmpty()
        if (imageLoaders.isEmpty()) throw PatchException("Accent color: couldn't find where Lottie opens an animation's pictures.")
        val keep = classDefByOrNull(TUX_ICON_DRAWABLE)?.tuxIconConstructor()?.tuxIconKeep()
            ?: throw PatchException("Accent color: couldn't find where TikTok's icon drawable keeps its picture.")
        classDefByOrNull(PRE_DRAWABLE_INFLATE)?.preDrawableGetter()
            ?: throw PatchException("Accent color: couldn't find where TikTok's home screen hands out the tab badges it made ahead.")
        classDefByOrNull(REACTION_PICK_EXTENSION)?.methods?.singleOrNull { it.name == "patchedFacts" }
            ?: throw PatchException("Accent color: the extension has no place for the icon colors' file list.")

        for (match in assetLoaders + imageLoaders) {
            match.method.openAssetsThroughReactionPick(match.method.implementation!!.instructions.toList().assetOpens())
        }
        (mutableClassDefBy(TUX_ICON_DRAWABLE).tuxIconConstructor() as MutableMethod).keepTuxIconThroughReactionPick(keep)
        (mutableClassDefBy(PRE_DRAWABLE_INFLATE).preDrawableGetter() as MutableMethod).passHomeBadgesThroughReactionPick()
        mutableClassDefBy(REACTION_PICK_EXTENSION).methods.single { it.name == "patchedFacts" }.writeReactionPickFacts(line)
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableReactionPick()V",
        )
    }
}
