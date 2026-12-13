/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.engagement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructions
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val LITE_GRID_EXTENSION = "Lapp/morphe/extension/tiktok/feed/ProfileGridCount;"
private const val LITE_GRID_AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
private const val LITE_GRID_STATISTICS = "Lcom/ss/android/ugc/aweme/feed/model/AwemeStatistics;"
private const val LITE_GRID_VIEW_MODEL = "Lcom/ss/android/ugc/aweme/profile/tab/ProfileAwemeViewModel;"
private const val LITE_GRID_TEXT_VIEW = "Landroid/widget/TextView;"
private const val LITE_GRID_WHAT = "TikTok Lite's profile grid"

/**
 * TikTok Lite's profile grid cell bind (`LX/IYJ;->LLJIZL(Aweme)V` on 47.8.2), #588. Lite's grids
 * are its own: the cell reads its video's statistics field, runs the playCount through a static
 * (J)String formatter and sets that on the count's TuxTextView, with the play icon as a view of
 * its own in front of it. The cell tells ProfileAwemeViewModel about the video, which Lite's other
 * views that format a playCount the same way don't.
 */
internal object LiteProfileGridBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(LITE_GRID_AWEME),
    filters = listOf(
        fieldAccess(definingClass = LITE_GRID_STATISTICS, name = "playCount"),
        methodCall(parameters = listOf("J"), returnType = "Ljava/lang/String;"),
        methodCall(definingClass = LITE_GRID_TEXT_VIEW, name = "setText", parameters = listOf("Ljava/lang/CharSequence;")),
    ),
    custom = { method, _ ->
        method.implementation?.instructions?.any {
            it.getReference<MethodReference>()?.definingClass == LITE_GRID_VIEW_MODEL
        } == true
    },
)

/**
 * Where Lite's grid cell sets its count: [showAt] is the setText that puts the formatted count in
 * [textRegister] on the view in [viewRegister], and [awemeRegister] is the cell's video, the
 * method's own parameter.
 */
internal class LiteGridCountSite(
    val showAt: Int,
    val textRegister: Int,
    val viewRegister: Int,
    val awemeRegister: Int,
)

private fun Instruction.liteGridWrites(register: Int): Boolean {
    if (!opcode.setsRegister()) return false
    val destination = (this as? OneRegisterInstruction)?.registerA ?: return false
    return destination == register || (opcode.setsWideRegister() && destination + 1 == register)
}

/**
 * Finds the count's read, its formatter and the setText right after them. Throws before anything
 * is written when one is gone or moved apart, when the count isn't read from the cell's own
 * video, when the video's register is ever written, when something jumps straight to the setText
 * (it would skip the text's hook in front of it), or when a register is out of a plain invoke's
 * reach.
 */
internal fun planLiteGridCount(method: MutableMethod): LiteGridCountSite {
    val implementation = method.implementation
        ?: throw PatchException("$LITE_GRID_WHAT: the cell bind has no code.")
    val code = implementation.instructions.toList()
    val types = method.parameterTypes.map { it.toString() }
    if (AccessFlags.STATIC.isSet(method.accessFlags) || types != listOf(LITE_GRID_AWEME)) {
        throw PatchException("$LITE_GRID_WHAT: the cell bind no longer takes just its video.")
    }
    val aweme = implementation.registerCount - 1

    val reads = code.indices.filter { index ->
        code[index].opcode == Opcode.IGET_WIDE && code[index].getReference<FieldReference>()?.let {
            it.definingClass == LITE_GRID_STATISTICS && it.name == "playCount"
        } == true
    }
    val read = reads.singleOrNull()
        ?: throw PatchException("$LITE_GRID_WHAT: expected one view count read in the cell bind, found ${reads.size}.")
    val count = (code[read] as TwoRegisterInstruction).registerA
    val holder = (code[read] as TwoRegisterInstruction).registerB
    val loaded = (read - 1 downTo 0).firstOrNull { code[it].liteGridWrites(holder) }
    val statistics = loaded?.let { code[it] }
    val field = statistics?.getReference<FieldReference>()
    if (statistics?.opcode != Opcode.IGET_OBJECT || field?.definingClass != LITE_GRID_AWEME ||
        field.name != "statistics" || (statistics as? TwoRegisterInstruction)?.registerB != aweme
    ) {
        throw PatchException("$LITE_GRID_WHAT: the view count isn't read from the cell's own video.")
    }

    val format = code.getOrNull(read + 1)
    val formatter = format?.getReference<MethodReference>()
    if (format?.opcode != Opcode.INVOKE_STATIC || formatter?.returnType != "Ljava/lang/String;" ||
        formatter.parameterTypes.map(CharSequence::toString) != listOf("J") ||
        (format as? FiveRegisterInstruction)?.registerC != count
    ) {
        throw PatchException("$LITE_GRID_WHAT: the view count isn't formatted right after it's read.")
    }
    val kept = code.getOrNull(read + 2)
    if (kept?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("$LITE_GRID_WHAT: the cell doesn't keep the count it formats.")
    }
    val text = (kept as OneRegisterInstruction).registerA

    val showAt = read + 3
    val show = code.getOrNull(showAt)
    val shown = show?.getReference<MethodReference>()
    if (show?.opcode != Opcode.INVOKE_VIRTUAL || shown?.definingClass != LITE_GRID_TEXT_VIEW || shown.name != "setText" ||
        shown.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/CharSequence;") ||
        (show as? FiveRegisterInstruction)?.registerD != text
    ) {
        throw PatchException("$LITE_GRID_WHAT: the formatted count isn't set on its view right away.")
    }
    val view = (show as FiveRegisterInstruction).registerC
    if (implementation.instructions[showAt].location.labels.isNotEmpty()) {
        throw PatchException("$LITE_GRID_WHAT: something jumps straight to where the count is set.")
    }
    if (code.any { it.liteGridWrites(aweme) }) {
        throw PatchException("$LITE_GRID_WHAT: the cell bind writes over its video.")
    }
    if (text > 15 || view > 15 || aweme > 15) {
        throw PatchException("$LITE_GRID_WHAT: the count, its view or the video is out of reach.")
    }
    return LiteGridCountSite(showAt, text, view, aweme)
}

/**
 * The count's text goes through the same call TikTok's grids use (the date, the length, the rate
 * and the saved mark), then onto its view through the extension, which takes Lite's play icon
 * away with a hidden count.
 */
internal fun MutableMethod.hookLiteGridCount(site: LiteGridCountSite) {
    replaceInstruction(
        site.showAt,
        "invoke-static { v${site.viewRegister}, v${site.textRegister} }, " +
            "$LITE_GRID_EXTENSION->showOnLite(Landroid/widget/TextView;Ljava/lang/CharSequence;)V",
    )
    addInstructions(
        site.showAt,
        """
            invoke-static { v${site.textRegister}, v${site.awemeRegister} }, $LITE_GRID_EXTENSION->text(Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/String;
            move-result-object v${site.textRegister}
        """,
    )
}

/** Lite's one profile grid cell bind, or the patch fails by name. */
internal fun liteProfileGridBind(): MutableMethod {
    val cells = LiteProfileGridBindFingerprint.matchAllOrNull().orEmpty().map { it.method }
    return cells.singleOrNull()
        ?: throw PatchException("$LITE_GRID_WHAT: expected one cell bind in TikTok Lite, found ${cells.size}.")
}
