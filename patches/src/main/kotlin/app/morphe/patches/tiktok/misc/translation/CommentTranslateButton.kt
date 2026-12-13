/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.translation

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Match
import app.morphe.patcher.methodCall
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.LazyAbGateSearch
import app.morphe.patches.tiktok.shared.checkBooleanWhenOn
import app.morphe.patches.tiktok.shared.findLazyAbGate
import app.morphe.patches.tiktok.shared.returnBooleanWhenOn
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.findMutableMethodOf
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val PATCH_NAME = "Translate comments"

internal const val COMMENT_TRANSLATE_BUTTON = "Lapp/morphe/extension/tiktok/translation/CommentTranslateButton;"

/** The switch in front of both gates the button is built behind. */
internal const val COMMENT_TRANSLATE_BUTTON_SWITCH = "$COMMENT_TRANSLATE_BUTTON->isOn()Z"

/**
 * The setting TikTok builds its comment auto translation behind, the translate button in the
 * comment header among it. Its default is off; TikTok turns it on per account.
 */
internal const val AUTO_TRANSLATION_KEY = "comment_auto_translation_enabled"

/** The key TikTok keeps the comment header's translate toggle under, in its own storage. */
internal const val TOGGLE_STATE_KEY = "key_is_comment_translation_on"

private object CommentTranslateToggleFingerprint : Fingerprint(
    strings = listOf(TOGGLE_STATE_KEY),
)

/**
 * Whether [method] is the gate's enabled read: static, takes nothing, answers a boolean, and
 * reads the lazy value and unwraps a Boolean from it. On 47.1.4 it is `LIZIZ` on the class that
 * reads [AUTO_TRANSLATION_KEY]. Its sibling that also asks TikTok's v2 rollout takes nothing and
 * answers a boolean too, but reads no lazy value of its own, so it isn't this.
 */
internal fun Method.isAutoTranslationEnabledRead(): Boolean {
    if (returnType != "Z" || parameterTypes.isNotEmpty() || !AccessFlags.STATIC.isSet(accessFlags)) return false
    val calls = implementation?.instructions?.mapNotNull { it.getReference<MethodReference>() } ?: return false
    val readsValue = calls.any {
        it.name == "getValue" && it.returnType == "Ljava/lang/Object;" && it.parameterTypes.isEmpty()
    }
    val unwrapsBoolean = calls.any {
        it.definingClass == "Ljava/lang/Boolean;" && it.name == "booleanValue" && it.returnType == "Z"
    }
    return readsValue && unwrapsBoolean
}

/**
 * Whether [method] is the gate's answer to whether the header shows the button: static, takes
 * one boolean (whether the reader wrote the video) and answers one, and asks [enabledRead] on
 * its own class. On 47.1.4 it is `LIZ(Z)Z`, which also wants a style number of 2 from TikTok.
 */
internal fun Method.isButtonStyleAnswer(enabledRead: Method): Boolean {
    if (returnType != "Z" || !AccessFlags.STATIC.isSet(accessFlags)) return false
    if (parameterTypes.map(CharSequence::toString) != listOf("Z")) return false
    return implementation?.instructions?.any { instruction ->
        instruction.opcode == Opcode.INVOKE_STATIC &&
            instruction.getReference<MethodReference>()?.let {
                it.definingClass == enabledRead.definingClass && it.name == enabledRead.name &&
                    it.parameterTypes.isEmpty() && it.returnType == "Z"
            } == true
    } == true
}

/** Whether [method] spells [TOGGLE_STATE_KEY]. */
private fun Method.holdsToggleKey(): Boolean =
    implementation?.instructions?.any { it.getReference<StringReference>()?.string == TOGGLE_STATE_KEY } == true

/** The toggle's read: static, takes nothing, answers a boolean, and spells the key. */
internal fun Method.isToggleStateRead(): Boolean =
    returnType == "Z" && parameterTypes.isEmpty() && AccessFlags.STATIC.isSet(accessFlags) && holdsToggleKey()

/**
 * The toggle's write: static, void, takes the new state as a Boolean and the source of the
 * change as some object, and spells the key. The header's buttons hand over no source; TikTok's
 * server sync and its after-a-few-taps trigger hand over one.
 */
internal fun Method.isToggleStateWrite(): Boolean =
    returnType == "V" && AccessFlags.STATIC.isSet(accessFlags) && parameterTypes.size == 2 &&
        parameterTypes[0].toString() == "Ljava/lang/Boolean;" && parameterTypes[1].startsWith("L") &&
        holdsToggleKey()

/** The four methods the button needs, found before any of them is changed. */
internal class CommentTranslateButtonTargets(
    val enabledRead: Method,
    val styleAnswer: Method,
    val stateRead: Method,
    val stateWrite: Method,
)

/**
 * Finds the button's gate and its toggle over whatever [classes] walks and [classOf] can look up.
 * Separate from the patch context so a test can run it over a build's own classes.
 *
 * <p>The gate is the class whose lazy value reads [AUTO_TRANSLATION_KEY], and on it exactly one
 * enabled read and exactly one style answer. The toggle is exactly one read and one write of
 * [TOGGLE_STATE_KEY], both on one class. TikTok's change listener also spells the key, but it is
 * an instance method of another class and takes neither shape.
 */
internal fun findCommentTranslateButtonTargets(
    classOf: (String) -> ClassDef?,
    classes: ((ClassDef) -> Unit) -> Unit,
): CommentTranslateButtonTargets = findCommentTranslateButtonTargets(classOf, null, classes)

internal fun findCommentTranslateButtonTargets(
    classOf: (String) -> ClassDef?,
    toggleFingerprintMatches: (() -> List<Match>)?,
    classes: ((ClassDef) -> Unit) -> Unit,
): CommentTranslateButtonTargets {
    val (gate, enabledRead) = LazyAbGateSearch(classOf).find(
        "$PATCH_NAME (translate button)",
        AUTO_TRANSLATION_KEY,
        { method, _ -> method.isAutoTranslationEnabledRead() },
        classes,
    )
    val styleAnswers = gate.methods.filter { it.isButtonStyleAnswer(enabledRead) }
    if (styleAnswers.size != 1) {
        throw PatchException(
            "$PATCH_NAME: expected one answer to whether the comment header shows the translate " +
                "button on ${gate.type}, found ${styleAnswers.size}.",
        )
    }

    val reads = mutableListOf<Method>()
    val writes = mutableListOf<Method>()
    if (toggleFingerprintMatches != null) {
        for (match in toggleFingerprintMatches()) {
            val method = match.originalMethod
            if (method.isToggleStateRead()) reads += method
            if (method.isToggleStateWrite()) writes += method
        }
    } else {
        classes { classDef ->
            for (method in classDef.methods) {
                if (method.isToggleStateRead()) reads += method
                if (method.isToggleStateWrite()) writes += method
            }
        }
    }
    if (reads.size != 1 || writes.size != 1) {
        throw PatchException(
            "$PATCH_NAME: expected one read and one write of \"$TOGGLE_STATE_KEY\", " +
                "found ${reads.size} and ${writes.size}.",
        )
    }
    if (reads.single().definingClass != writes.single().definingClass) {
        throw PatchException(
            "$PATCH_NAME: the translate toggle's read and write are on different classes: " +
                "${reads.single().definingClass} and ${writes.single().definingClass}.",
        )
    }
    return CommentTranslateButtonTargets(enabledRead, styleAnswers.single(), reads.single(), writes.single())
}

/**
 * Where the write's report goes: right after the write reads the toggle through [stateRead] to
 * compare the stored state with, so null when the write doesn't open with that read and its
 * move-result into a register that isn't a parameter. TikTok refreshes the comment list only when
 * the read after storing differs from that first one, and the report can change what the read
 * answers (#282), so it has to come after the first read.
 */
internal fun Method.toggleWriteReportIndex(stateRead: Method): Int? {
    val instructions = implementation?.instructions?.toList() ?: return null
    if (instructions.size < 2) return null
    val call = instructions[0]
    val target = call.getReference<MethodReference>() ?: return null
    if (call.opcode != Opcode.INVOKE_STATIC || target.definingClass != stateRead.definingClass ||
        target.name != stateRead.name || target.parameterTypes.isNotEmpty() || target.returnType != "Z"
    ) {
        return null
    }
    val result = instructions[1]
    if (result.opcode != Opcode.MOVE_RESULT) return null
    val firstParameter = implementation!!.registerCount - 2
    if ((result as OneRegisterInstruction).registerA >= firstParameter) return null
    return 2
}

/** Refuses a write that doesn't read the toggle first, before anything is hooked. */
internal fun Method.checkToggleStateWrite(stateRead: Method) {
    if (toggleWriteReportIndex(stateRead) == null) {
        throw PatchException(
            "$PATCH_NAME: $definingClass->$name doesn't open with a read of the toggle " +
                "(${stateRead.definingClass}->${stateRead.name}) to report the write after.",
        )
    }
}

/**
 * The write tells the extension what the toggle is being set to and where from, right after
 * TikTok reads the toggle to compare with and before it stores the new state. That is how the
 * extension knows which toggle Hushfeed's button turned on, and when the reader turned comment
 * translation off.
 */
internal fun MutableMethod.reportToggleWrite(stateRead: Method) {
    val index = toggleWriteReportIndex(stateRead)
        ?: throw PatchException("$PATCH_NAME: $definingClass->$name has no read of the toggle to report the write after.")
    addInstructionsAtControlFlowLabel(
        index,
        """
            invoke-static/range {p0 .. p1}, $COMMENT_TRANSLATE_BUTTON->onToggleWritten(Ljava/lang/Boolean;Ljava/lang/Object;)V
        """,
    )
}

/** Refuses a read with no return to send through the extension, before anything is hooked. */
internal fun Method.checkToggleStateRead() {
    if (implementation?.instructions?.any { it.opcode == Opcode.RETURN } != true) {
        throw PatchException("$PATCH_NAME: $definingClass->$name has no return to send the toggle's state through.")
    }
}

/** Every answer of the read goes through the extension, at the return's own label. */
internal fun MutableMethod.sendToggleStateThroughExtension() {
    findInstructionIndicesReversedOrThrow { opcode == Opcode.RETURN }.forEach { index ->
        val register = getInstruction<OneRegisterInstruction>(index).registerA
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range {v$register .. v$register}, $COMMENT_TRANSLATE_BUTTON->toggleOn(Z)Z
                move-result v$register
            """,
        )
    }
}

/** The page the comment header's buttons belong to. Each of its two translate buttons holds it. */
internal const val COMMENT_HEADER_PAGE = "Lcom/ss/android/ugc/aweme/commentv2/actionbar/CommentPageActionBarAssem;"

/** TikTok's caption and translation settings service, which the header's buttons write the toggle through. */
internal const val CAPTION_SETTINGS_SERVICE = "Lcom/ss/android/ugc/aweme/service/ICaptionKevaService;"

/** Hands the header's toggle writes a tap's source (#561). */
private const val HEADER_SOURCE = "$COMMENT_TRANSLATE_BUTTON->headerSource(Ljava/lang/Class;Ljava/lang/Boolean;)Ljava/lang/Object;"

/**
 * One of the comment header's translate buttons writing the toggle: the method, the index of its
 * call to [CAPTION_SETTINGS_SERVICE], and the registers that call hands the new state and the
 * source in. The source register holds null there.
 */
internal class HeaderToggleWrite(
    val method: Method,
    val index: Int,
    val valueRegister: Int,
    val sourceRegister: Int,
    val sourceType: String,
)

/**
 * The header's writes of the toggle in this method, for a toggle whose write takes its source as
 * [sourceType]: calls to [CAPTION_SETTINGS_SERVICE] that take a Boolean and a [sourceType], answer
 * nothing, and hand over a source register the method last set to null. None unless [classDef]
 * holds the header's page, the way each of its click listeners does.
 */
internal fun Method.headerToggleWrites(classDef: ClassDef, sourceType: String): List<HeaderToggleWrite> {
    if (classDef.fields.none { it.type == COMMENT_HEADER_PAGE }) return emptyList()
    val instructions = implementation?.instructions?.toList() ?: return emptyList()
    val parameters = listOf("Ljava/lang/Boolean;", sourceType)
    return instructions.mapIndexedNotNull { index, instruction ->
        if (instruction.opcode != Opcode.INVOKE_INTERFACE) return@mapIndexedNotNull null
        val target = instruction.getReference<MethodReference>() ?: return@mapIndexedNotNull null
        if (target.definingClass != CAPTION_SETTINGS_SERVICE || target.returnType != "V" ||
            target.parameterTypes.map(CharSequence::toString) != parameters
        ) {
            return@mapIndexedNotNull null
        }
        val call = instruction as FiveRegisterInstruction
        if (call.registerCount != 3) return@mapIndexedNotNull null
        val value = call.registerD
        val source = call.registerE
        if (source == value || source == call.registerC || !instructions.setsNullBefore(index, source)) {
            return@mapIndexedNotNull null
        }
        HeaderToggleWrite(this, index, value, source, sourceType)
    }
}

/** Whether the last instruction ahead of [index] that sets [register] puts a zero in it. */
private fun List<Instruction>.setsNullBefore(index: Int, register: Int): Boolean {
    for (at in index - 1 downTo 0) {
        val instruction = this[at]
        if (!instruction.opcode.setsRegister() || (instruction as? OneRegisterInstruction)?.registerA != register) continue
        return instruction.opcode == Opcode.CONST_4 && (instruction as NarrowLiteralInstruction).narrowLiteral == 0
    }
    return false
}

/** Every header write of the toggle that [stateWrite] stores, over whatever [classes] walks. */
internal fun findHeaderToggleWrites(stateWrite: Method, classes: ((ClassDef) -> Unit) -> Unit): List<HeaderToggleWrite> {
    val sourceType = stateWrite.parameterTypes[1].toString()
    val found = mutableListOf<HeaderToggleWrite>()
    classes { classDef -> classDef.methods.forEach { found += it.headerToggleWrites(classDef, sourceType) } }
    return found
}

private object CommentHeaderToggleWriteFingerprint : Fingerprint(
    // The filter repeats a reference the custom block requires, so the patcher reads only the
    // classes that make it.
    filters = listOf(methodCall(definingClass = CAPTION_SETTINGS_SERVICE, returnType = "V")),
    custom = { _, classDef -> classDef.fields.any { it.type == COMMENT_HEADER_PAGE } },
)

/**
 * The header's write goes to TikTok with a tap's source instead of none (#561). TikTok's newer
 * comment translation keeps the toggle by where a change came from and stores nothing for a change
 * with no source, so on an account in it the header's buttons did nothing: no comment was
 * translated and the icon stayed as it was. The extension builds the source TikTok's own Always
 * translate comments toggle hands over, or answers null and TikTok gets what it always did. The
 * source register goes back to null right after the call, since the method uses it as a null
 * again further on; a branch to the next instruction skips that, and its register is null already.
 */
internal fun MutableMethod.sendHeaderToggleWriteAsATap(write: HeaderToggleWrite) {
    val source = write.sourceRegister
    addInstructionsAtControlFlowLabel(
        write.index,
        """
            const-class v$source, ${write.sourceType}
            invoke-static { v$source, v${write.valueRegister} }, $HEADER_SOURCE
            move-result-object v$source
            check-cast v$source, ${write.sourceType}
        """,
    )
    addInstructions(write.index + 5, "const/4 v$source, 0x0")
}

/**
 * TikTok's translate button in the comment header (#85): the 文A icon beside the comment count
 * and sort icon that translates every loaded comment on one tap and shows the originals on the
 * next. It is TikTok's own, built for accounts that have its comment auto translation, and the
 * translation is TikTok's own service.
 *
 * <p>Two gates decide whether the header builds it, and both answer yes with the switch on. The
 * enabled read is answered rather than the AB value under it, because it also turns the feature
 * off for accounts in TikTok's reverse translation rollout (the test account is one), and setting
 * that rollout's value would change See translation on captions too. The style answer is the
 * second condition on top. With the switch off, and while Hushfeed is paused, both read
 * TikTok's own values.
 *
 * <p>The toggle is TikTok's too, and it stays where TikTok stores it when the switch goes off.
 * A toggle left on would keep TikTok translating comments with no button left to turn it off, so
 * the read goes through the extension, which answers off for a toggle Hushfeed's button turned
 * on once the switch is off. The toggle is also the one switch for comment translation across the
 * app (#282), and the extension's answer to the read can change with a write, so the write is
 * reported after TikTok's own comparison read: a change still refreshes the comment list. Fails
 * closed: everything is found and checked before anything is changed.
 */
internal fun commentTranslateButtonTargets(): CommentTranslateButtonTargets {
    val (gate, enabledRead) = findLazyAbGate(
        "$PATCH_NAME (translate button)",
        AUTO_TRANSLATION_KEY,
    ) { method, _ -> method.isAutoTranslationEnabledRead() }
    val styleAnswers = gate.methods.filter { it.isButtonStyleAnswer(enabledRead) }
    if (styleAnswers.size != 1) {
        throw PatchException(
            "$PATCH_NAME: expected one answer to whether the comment header shows the translate " +
                "button on ${gate.type}, found ${styleAnswers.size}.",
        )
    }

    val reads = mutableListOf<Method>()
    val writes = mutableListOf<Method>()
    for (match in CommentTranslateToggleFingerprint.matchAll()) {
        val method = match.originalMethod
        if (method.isToggleStateRead()) reads += method
        if (method.isToggleStateWrite()) writes += method
    }
    if (reads.size != 1 || writes.size != 1) {
        throw PatchException(
            "$PATCH_NAME: expected one read and one write of \"$TOGGLE_STATE_KEY\", " +
                "found ${reads.size} and ${writes.size}.",
        )
    }
    if (reads.single().definingClass != writes.single().definingClass) {
        throw PatchException(
            "$PATCH_NAME: the translate toggle's read and write are on different classes: " +
                "${reads.single().definingClass} and ${writes.single().definingClass}.",
        )
    }
    return CommentTranslateButtonTargets(enabledRead, styleAnswers.single(), reads.single(), writes.single())
}

internal fun installCommentTranslateButton() {
    val targets = commentTranslateButtonTargets()
    fun mutable(method: Method) = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)

    val enabledRead = mutable(targets.enabledRead)
    val styleAnswer = mutable(targets.styleAnswer)
    val stateRead = mutable(targets.stateRead)
    val stateWrite = mutable(targets.stateWrite)
    // Both gates and the toggle's read and write are checked before anything is hooked, so a
    // refusal leaves no hook behind.
    enabledRead.checkBooleanWhenOn(PATCH_NAME)
    styleAnswer.checkBooleanWhenOn(PATCH_NAME)
    stateRead.checkToggleStateRead()
    stateWrite.checkToggleStateWrite(targets.stateRead)
    val sourceType = targets.stateWrite.parameterTypes[1].toString()
    val headerWrites = CommentHeaderToggleWriteFingerprint.matchAll().flatMap {
        it.originalMethod.headerToggleWrites(it.originalClassDef, sourceType)
    }
    if (headerWrites.isEmpty()) {
        throw PatchException("$PATCH_NAME: found no write of the toggle from the comment header's translate buttons.")
    }

    enabledRead.returnBooleanWhenOn(PATCH_NAME, COMMENT_TRANSLATE_BUTTON_SWITCH, true)
    styleAnswer.returnBooleanWhenOn(PATCH_NAME, COMMENT_TRANSLATE_BUTTON_SWITCH, true)
    stateWrite.reportToggleWrite(targets.stateRead)
    stateRead.sendToggleStateThroughExtension()
    // From the last call up, so a second write in one method keeps its index.
    headerWrites.sortedByDescending { it.index }.forEach { mutable(it.method).sendHeaderToggleWriteAsATap(it) }
}
