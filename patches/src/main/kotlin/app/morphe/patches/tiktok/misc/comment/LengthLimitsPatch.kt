/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.comment

import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val LIMITS = "Lapp/morphe/extension/tiktok/comment/LengthLimits;"
private const val KEYBOARD = "Lcom/ss/android/ugc/aweme/comment/keyboard/keyboardv2/refactor/"
internal const val LONG_COMMENT_MAX_INPUT =
    "Lcom/ss/android/ugc/aweme/comment/experiment/LongCommentWritingConfig;->maxInputLimit:J"
internal const val PROFILE_EDIT = "Lcom/ss/android/ugc/profile/business/ur/ui/"

/** The bio length TikTok's bio editor stops at on 47.x. */
internal const val BIO_LIMIT = 160

/** The classes whose onViewCreated gives a repost note box, or the reply box under a repost, its length filter. */
internal val REPOST_NOTE_INPUTS = listOf(
    "Lcom/ss/android/ugc/aweme/upvote/detail/input/RepostInputFragment;",
    "Lcom/ss/android/ugc/aweme/feed/adapter/widget/repost/RepostAddNoteInputFragment;",
    "Lcom/ss/android/ugc/aweme/upvote/detail/replypanel/assem/RepostReplyKeyboard;",
)

/** The classes of the bio editor that compare the bio with its limit. */
internal val BIO_EDITOR_CLASSES = listOf("${PROFILE_EDIT}ProfileEditBioViewModel;", "${PROFILE_EDIT}ProfileEditBioAssem;")

/**
 * The comment box's limit: the getter the comment keyboard sizes its length filter and its
 * counter with, which answers the long comment experiment's maxInputLimit or the comment
 * character limit config. R8 renames it (ht on 47.0.3, gt on 47.1.x).
 */
internal object CommentInputLimitFingerprint : Fingerprint(
    definingClass = "${KEYBOARD}PortraitInputKeyboard;",
    parameters = emptyList(),
    returnType = "I",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_WIDE,
            definingClass = "Lcom/ss/android/ugc/aweme/comment/experiment/LongCommentWritingConfig;",
            name = "maxInputLimit",
            type = "J",
        ),
    ),
)

private val ON_VIEW_CREATED = listOf("Landroid/view/View;", "Landroid/os/Bundle;")

/** onViewCreated of each repost note box. */
internal val repostNoteInputFingerprints = REPOST_NOTE_INPUTS.map { type ->
    Fingerprint(definingClass = type, name = "onViewCreated", parameters = ON_VIEW_CREATED, returnType = "V")
}

/**
 * The indices of each `new <filter>(int max, Function0 onFull)` constructor call whose class is
 * an InputFilter. There are two such filters, each renamed by R8 every build: the emoji-aware one
 * (0XbP on 47.0.3, 0pG2 on 47.1.3, 12Rw on 47.1.4), which also builds the comment box's filter,
 * and a plain one (0XXO, 0Viw, 0Vjf) the repost note box and the repost reply box build instead
 * when TikTok's emoji counting is off. The LIVE repost note box only builds the first.
 */
internal fun List<Instruction>.lengthFilterConstructions(isInputFilter: (String) -> Boolean): List<Int> =
    indices.filter { index ->
        val instruction = this[index]
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        (instruction.opcode == Opcode.INVOKE_DIRECT || instruction.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
            reference != null && reference.name == "<init>" && reference.returnType == "V" &&
            reference.parameterTypes.map { it.toString() } == listOf("I", "Lkotlin/jvm/functions/Function0;") &&
            isInputFilter(reference.definingClass)
    }

/** The register that carries the max into the filter's constructor. */
internal fun Instruction.lengthFilterMaxRegister(): Int = when (this) {
    is FiveRegisterInstruction -> registerD
    is RegisterRangeInstruction -> startRegister + 1
    else -> throw IllegalStateException("Not an invoke: $opcode")
}

/** The indices of the constants that load the bio limit. */
internal fun List<Instruction>.bioLimitConstants(): List<Int> = indices.filter { index ->
    val instruction = this[index]
    (instruction.opcode == Opcode.CONST_16 || instruction.opcode == Opcode.CONST) &&
        (instruction as NarrowLiteralInstruction).narrowLiteral == BIO_LIMIT
}

/** The server setting TikTok reads the post editor's hashtag cap from (5 in its hashtag limit test, 0 by default). */
internal const val HASHTAG_CAP_SETTING = "studio_publish_hashtag_max_limit"

/**
 * The post editor's hashtag cap getter, the one place TikTok reads [HASHTAG_CAP_SETTING]. The
 * caption box's hashtag watcher (it erases a "#" typed at the cap and strips pasted hashtags past
 * it), the hashtag button, the hashtags the post and edit post pages add themselves and the check
 * that stops a post before it's sent all ask it. R8 renames it and its class.
 */
internal object HashtagCapFingerprint : Fingerprint(
    parameters = emptyList(),
    returnType = "I",
    strings = listOf(HASHTAG_CAP_SETTING),
)

/**
 * The upload failure banner. When TikTok's server turns a post down for too many hashtags it
 * names the cap, read from the getter, so it keeps naming TikTok's own.
 */
internal object UploadRecoverViewFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/services/AVPublishServiceImpl;",
    name = "setUploadRecoverViewInfo",
    returnType = "V",
)

/** The indices of the calls to the hashtag cap getter [name] of [definingClass]. */
internal fun List<Instruction>.hashtagCapCalls(definingClass: String, name: String): List<Int> =
    indices.filter { index ->
        val reference = (this[index] as? ReferenceInstruction)?.reference as? MethodReference
        this[index].opcode == Opcode.INVOKE_VIRTUAL && reference != null &&
            reference.definingClass == definingClass && reference.name == name &&
            reference.returnType == "I" && reference.parameterTypes.isEmpty()
    }

private fun MutableMethod.limitBefore(index: Int, register: Int, hook: String = "limit") =
    addInstructionsAtControlFlowLabel(index, """
        invoke-static/range { v$register .. v$register }, $LIMITS->$hook(I)I
        move-result v$register
    """)

@Suppress("unused")
val liftLengthLimitsPatch = bytecodePatch(
    name = "Lift text length limits",
    description = "Lets you write longer comments, repost notes and bios than the app " +
        "normally allows, and put more hashtags in a post's caption than its cap. TikTok can " +
        "still refuse a text that's too long or a post with too many hashtags. Starts off. Turn " +
        "it on in Metra settings > Comments.",
    default = true,
) {
    category("Comments")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(settingsPatch, sharedExtensionPatch)
    execute {
        CommentInputLimitFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow { opcode == Opcode.RETURN }.forEach { index ->
                limitBefore(index, getInstruction<OneRegisterInstruction>(index).registerA)
            }
        }

        val isInputFilter = { type: String ->
            classDefByOrNull(type)?.interfaces?.contains("Landroid/text/InputFilter;") == true
        }
        repostNoteInputFingerprints.forEach { fingerprint ->
            fingerprint.method.apply {
                val sites = instructions.toList().lengthFilterConstructions(isInputFilter)
                if (sites.isEmpty()) throw PatchException("$definingClass no longer builds a length filter")
                sites.reversed().forEach { index -> limitBefore(index, getInstruction<Instruction>(index).lengthFilterMaxRegister()) }
            }
        }

        var bioSites = 0
        BIO_EDITOR_CLASSES.forEach { type ->
            mutableClassDefBy(type).methods.forEach { method ->
                if (method.implementation == null) return@forEach
                method.instructions.toList().bioLimitConstants().reversed().forEach { index ->
                    val register = method.getInstruction<OneRegisterInstruction>(index).registerA
                    method.addInstructions(index + 1, """
                        invoke-static/range { v$register .. v$register }, $LIMITS->limit(I)I
                        move-result v$register
                    """)
                    bioSites++
                }
            }
        }
        // The overflow check, the mention check and the counter, plus (47.5.3) the cursor clamp after the
        // at-sign button inserts a mention, `min(160, length)` in ProfileEditBioAssem.
        if (bioSites != 4) throw PatchException("The bio editor compares with $BIO_LIMIT at $bioSites places, not 4")

        val hashtagCap = HashtagCapFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow { opcode == Opcode.RETURN }.forEach { index ->
                limitBefore(index, getInstruction<OneRegisterInstruction>(index).registerA, "hashtagLimit")
            }
        }
        UploadRecoverViewFingerprint.method.apply {
            val reads = instructions.toList().hashtagCapCalls(hashtagCap.definingClass, hashtagCap.name)
            if (reads.size != 1) throw PatchException("The upload failure banner reads the hashtag cap at ${reads.size} places, not 1")
            val result = reads.single() + 1
            if (getInstruction<Instruction>(result).opcode != Opcode.MOVE_RESULT) {
                throw PatchException("The upload failure banner drops the hashtag cap it reads")
            }
            val register = getInstruction<OneRegisterInstruction>(result).registerA
            addInstructions(result + 1, """
                invoke-static/range { v$register .. v$register }, $LIMITS->tiktokHashtagLimit(I)I
                move-result v$register
            """)
        }

        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLengthLimits()V")
    }
}
