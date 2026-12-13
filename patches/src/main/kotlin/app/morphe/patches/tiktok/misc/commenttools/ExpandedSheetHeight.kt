/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.commenttools

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.optimizer.isBranchTarget
import app.morphe.util.addInstructions
import app.morphe.util.getFreeRegisterProvider
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val COMMENT_PAGE_CONTAINER =
    "Lcom/ss/android/ugc/aweme/commentv2/commentpage/commonvideo/DefaultCommentPageContainerFragment;"
internal const val EXPANDED_COMMENTS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/comment/ExpandedComments;"
private const val VIEW_GROUP = "Landroid/view/ViewGroup;"
private const val ON_CLICK_LISTENER = "Landroid/view/View\$OnClickListener;"

/**
 * The click on the comment sheet's expand chevron (`LX/1Szk;->onClick` on 48.0.2, `LX/17fI;` on
 * 47.9.3), which the container builds when `comment_panel_full_page` is 1. Expanding, it animates
 * the sheet from its height to the window's height (the second of a Pair of the window's bounds)
 * less 8dp, and collapsing it animates back. The listener holds the container and the sheet.
 */
internal object CommentSheetExpandClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = COMMENT_PAGE_CONTAINER),
        methodCall(definingClass = "Lkotlin/Pair;", name = "getSecond"),
        methodCall(definingClass = "Landroid/animation/ValueAnimator;", name = "ofInt"),
    ),
    custom = { _, classDef -> "Landroid/view/View\$OnClickListener;" in classDef.interfaces },
)

/**
 * Where the expand click has the height it stretches the sheet to: [index] is just past the
 * `sub-int/2addr` that takes the gap ([gap]) off the window's height ([height]), the listener's
 * [sheet] field is the view it grows.
 */
internal class ExpandedSheetSite(val index: Int, val height: Int, val gap: Int, val sheet: FieldReference)

/**
 * The one subtraction between the window's height and the first `ofInt`, with the sheet field the
 * listener reads in between to turn the 8dp into pixels. Throws when the click is shaped another
 * way, so a build that moved it fails at patch time instead of hooking the wrong number.
 */
internal fun Method.expandedSheetSite(): ExpandedSheetSite {
    fun fail(why: String): Nothing = throw PatchException("Comment tools: the expand click $why.")
    val instructions = implementation?.instructions?.toList() ?: fail("has no body")
    val windowHeight = instructions.indexOfFirst {
        it.getReference<MethodReference>()?.let { call -> call.definingClass == "Lkotlin/Pair;" && call.name == "getSecond" } == true
    }
    val animator = instructions.indexOfFirst {
        it.opcode == Opcode.INVOKE_STATIC &&
            it.getReference<MethodReference>()?.let { call -> call.definingClass == "Landroid/animation/ValueAnimator;" && call.name == "ofInt" } == true
    }
    if (windowHeight < 0 || animator < windowHeight) fail("no longer reads the window's height before its animation")
    val between = (windowHeight + 1 until animator)
    val subtractions = between.filter { instructions[it].opcode == Opcode.SUB_INT_2ADDR }
    val subtraction = subtractions.singleOrNull() ?: fail("takes ${subtractions.size} numbers off the window's height, not one")
    val sheets = between.mapNotNull { at ->
        val instruction = instructions[at]
        if (instruction.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        instruction.getReference<FieldReference>()?.takeIf { it.definingClass == definingClass && it.type == VIEW_GROUP }
    }.distinctBy { it.name }
    val sheet = sheets.singleOrNull() ?: fail("reads ${sheets.size} sheet views before its animation, not one")
    val sub = instructions[subtraction] as TwoRegisterInstruction
    if (sub.registerA > 15 || sub.registerB > 15) fail("keeps its height out of a 4-bit register")
    if (isBranchTarget(subtraction + 1)) fail("is branched onto after its height")
    return ExpandedSheetSite(subtraction + 1, sub.registerA, sub.registerB, sheet)
}

/**
 * Keeps the sheet the chevron stretches below the status bar (#556): the height it animates to
 * goes through CommentSheetGates.expandedHeight with the sheet and the gap, in a register that
 * is free there.
 */
internal fun MutableMethod.resolveExpandedSheetHeight(): CommentToolsWrite {
    val site = expandedSheetSite()
    val view = getFreeRegisterProvider(site.index, 1, listOf(site.height, site.gap)).getFreeRegister4Bit()
    return {
        addInstructions(
            site.index,
            """
                move-object/from16 v$view, p0
                iget-object v$view, v$view, ${site.sheet.definingClass}->${site.sheet.name}:${site.sheet.type}
                invoke-static {v$view, v${site.height}, v${site.gap}}, $COMMENT_SHEET_GATES_DESCRIPTOR->expandedHeight(Landroid/view/View;II)I
                move-result v${site.height}
            """,
        )
    }
}

/**
 * The cell ability the comment sheet reports its height to, so the feed can shrink the video into
 * the room above it. Its name is kept by every declared build.
 */
internal const val VIDEO_SHRINK_ABILITY = "Lcom/ss/android/ugc/feed/platform/cell/shrink/VideoShrinkAbility;"

/**
 * The ability's report of the sheet (`Ou(FFLX/0LqJ;)V` on 48.1.3): how much of the sheet shows,
 * how tall it is, and the shrink's options. The one abstract method that takes two floats and one
 * object and returns nothing. Throws on any other count, so a build that reports the sheet some
 * other way fails at patch time.
 */
internal fun ClassDef.sheetShownReport(): Method {
    val reports = methods.filter { method ->
        AccessFlags.ABSTRACT.isSet(method.accessFlags) && method.returnType == "V" &&
            method.parameterTypes.map { it.toString() }.let { it.size == 3 && it[0] == "F" && it[1] == "F" && it[2].startsWith("L") }
    }
    return reports.singleOrNull()
        ?: throw PatchException("Comment tools: the video shrink takes the sheet's heights in ${reports.size} methods, not one.")
}

/**
 * The [report] in each class of [classes] that implements [VIDEO_SHRINK_ABILITY]: the feed cell's
 * own shrink and the shop video's on 48.1.3. Throws when none has a body to hook.
 */
internal fun <C : ClassDef> sheetShownReports(classes: Iterable<C>, report: Method): List<Method> {
    val parameters = report.parameterTypes.map { it.toString() }
    val found = classes.filter { VIDEO_SHRINK_ABILITY in it.interfaces }.mapNotNull { owner ->
        owner.methods.singleOrNull { method ->
            method.name == report.name && method.returnType == report.returnType &&
                method.parameterTypes.map { it.toString() } == parameters && method.implementation != null
        }
    }
    if (found.isEmpty()) throw PatchException("Comment tools: no video shrink takes the sheet's heights any more.")
    return found
}

/**
 * The video kept full size behind a stretched comment sheet (#556): the height of the sheet that
 * shows goes through CommentSheetGates.shrinkShown with the sheet's full height first thing in
 * the report, so the video and the cell's padding both read the answer. The two floats are the
 * first two parameters, next to each other, so the range form reaches them in any frame size.
 */
internal fun MutableMethod.resolveStretchedSheetVideo(): CommentToolsWrite {
    if (isBranchTarget(0)) throw PatchException("Comment tools: the video shrink branches back to its first line.")
    return {
        addInstructions(
            0,
            """
                invoke-static/range {p1 .. p2}, $COMMENT_SHEET_GATES_DESCRIPTOR->shrinkShown(FF)F
                move-result p1
            """,
        )
    }
}

/**
 * Where the expand click sets the length of the animation that stretches the sheet: the index of
 * the first `setDuration` after the first `ofInt`, and the low register of the long it takes.
 * Throws when the stretch has no such call before the click's second animation, or when the long
 * is out of a 4-bit pair, so a click shaped another way fails at patch time.
 */
internal fun Method.stretchDurationSite(): Pair<Int, Int> {
    fun fail(why: String): Nothing = throw PatchException("Comment tools: the expand click $why.")
    val instructions = implementation?.instructions?.toList() ?: fail("has no body")
    fun calls(at: Int, owner: String, name: String) =
        instructions[at].getReference<MethodReference>()?.let { it.definingClass == owner && it.name == name } == true
    val animators = instructions.indices.filter { calls(it, "Landroid/animation/ValueAnimator;", "ofInt") }
    val first = animators.firstOrNull() ?: fail("no longer animates the sheet")
    val end = animators.getOrNull(1) ?: instructions.size
    val site = (first + 1 until end).firstOrNull { calls(it, "Landroid/animation/ValueAnimator;", "setDuration") }
        ?: fail("no longer sets how long the sheet takes to stretch")
    val call = instructions[site] as FiveRegisterInstruction
    if (call.registerCount != 3 || call.registerE != call.registerD + 1 || call.registerE > 15) {
        fail("keeps the stretch's length out of a 4-bit register pair")
    }
    if (isBranchTarget(site)) fail("is branched onto at the stretch's length")
    return site to call.registerD
}

/**
 * Remember expanded comments opens the sheet at full height in one step (#558): the length of
 * the stretch goes through ExpandedComments.stretchDuration, which takes it to 0 for a tap made
 * for the reader. Looked up again at write time, since the writes before it move the click.
 */
internal fun MutableMethod.resolveInstantStretch(): CommentToolsWrite {
    stretchDurationSite()
    return {
        val (site, low) = stretchDurationSite()
        addInstructions(
            site,
            """
                invoke-static {v$low, v${low + 1}}, $EXPANDED_COMMENTS_DESCRIPTOR->stretchDuration(J)J
                move-result-wide v$low
            """,
        )
    }
}

/**
 * The expand click's two writes of the container's expanded flag (`LLLLIIL` on 48.1.3), true as
 * it stretches the sheet and false as it lets it back down, as the index of each write and the
 * register it writes. Throws on any other count, so a click that keeps its state some other way
 * fails at patch time instead of remembering the wrong thing.
 */
internal fun Method.expandFlagWrites(): List<Pair<Int, Int>> {
    fun fail(why: String): Nothing = throw PatchException("Comment tools: the expand click $why.")
    val instructions = implementation?.instructions?.toList() ?: fail("has no body")
    val writes = instructions.indices.filter {
        instructions[it].opcode == Opcode.IPUT_BOOLEAN &&
            instructions[it].getReference<FieldReference>()?.definingClass == COMMENT_PAGE_CONTAINER
    }
    val flags = writes.mapNotNull { instructions[it].getReference<FieldReference>()?.name }.distinct()
    if (writes.size != 2 || flags.size != 1) fail("writes ${flags.size} container flags ${writes.size} times, not one flag twice")
    return writes.map { at ->
        val value = (instructions[at] as TwoRegisterInstruction).registerA
        if (value > 15) fail("keeps its expanded flag out of a 4-bit register")
        at to value
    }
}

/**
 * Where the container hands the expand button a new click: [index] is just past the call that
 * sets it, and [button] and [sheet] hold the button and the sheet that click grows.
 */
internal class ExpandButtonBindSite<M : Method>(val method: M, val index: Int, val button: Int, val sheet: Int)

/**
 * The one place among the container's [methods] that builds the [click] and passes it straight on
 * to the button (`KY` news `LX/18gC` and calls `LX/00ig;->o9(TuxIconView, OnClickListener)`, which
 * sets it, on 48.1.3). The sheet is the click's ViewGroup argument. Throws unless there is exactly
 * one, so a container that hands the click over some other way fails at patch time.
 */
internal fun <M : Method> expandButtonBindSite(methods: Iterable<M>, click: String): ExpandButtonBindSite<M> {
    val sites = methods.flatMap { method ->
        val instructions = method.implementation?.instructions?.toList().orEmpty()
        instructions.indices.mapNotNull { at -> expandButtonBindAt(method, instructions, at, click) }
    }
    return sites.singleOrNull() ?: throw PatchException(
        "Comment tools: the comment container hands the expand button its click in ${sites.size} places, not one.",
    )
}

private fun <M : Method> expandButtonBindAt(method: M, instructions: List<Instruction>, at: Int, click: String): ExpandButtonBindSite<M>? {
    val built = instructions[at]
    if (built.opcode != Opcode.INVOKE_DIRECT) return null
    val constructor = built.getReference<MethodReference>()?.takeIf { it.definingClass == click && it.name == "<init>" } ?: return null
    val parameters = constructor.parameterTypes.map { it.toString() }
    val sheetAt = parameters.indexOf(VIEW_GROUP).takeIf { it >= 0 } ?: return null
    val handed = instructions.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.INVOKE_STATIC } ?: return null
    val setter = handed.getReference<MethodReference>() ?: return null
    if (setter.returnType != "V" || setter.parameterTypes.map { it.toString() }.let { it.size != 2 || it[1] != ON_CLICK_LISTENER }) return null
    val init = built as FiveRegisterInstruction
    val call = handed as FiveRegisterInstruction
    // The call has to take the click just built, not some other listener.
    if (call.registerD != init.registerC) return null
    // The new instance comes first, then each argument, a long or a double taking two registers.
    val before = parameters.take(sheetAt)
    val sheet = registerOf(init, 1 + before.size + before.count { it == "J" || it == "D" }) ?: return null
    return ExpandButtonBindSite(method, at + 2, call.registerC, sheet)
}

private fun registerOf(call: FiveRegisterInstruction, position: Int): Int? = when (position) {
    0 -> call.registerC
    1 -> call.registerD
    2 -> call.registerE
    3 -> call.registerF
    4 -> call.registerG
    else -> null
}

/**
 * Remember expanded comments (#558): each write of the expanded flag in the expand click goes on
 * to ExpandedComments.leftExpanded, and the container handing the button a new click goes on to
 * ExpandedComments.bindExpandButton with the button and the sheet. On 48.1.3 the call after the
 * hand-over lands in front of an instruction other paths branch onto, and those paths keep
 * skipping it, which is right: they never gave the button a click.
 */
internal fun MutableMethod.resolveRememberExpandedComments(container: Iterable<MutableMethod>): CommentToolsWrite {
    expandFlagWrites()
    expandButtonBindSite(container, definingClass)
    return {
        // Both looked up again here: the expanded sheet height write before this one moved the
        // click's lines. From the last write up, so each index still holds when it is used.
        expandFlagWrites().asReversed().forEach { (at, value) ->
            addInstructions(at + 1, "invoke-static {v$value}, $EXPANDED_COMMENTS_DESCRIPTOR->leftExpanded(Z)V")
        }
        val bind = expandButtonBindSite(container, definingClass)
        bind.method.addInstructions(
            bind.index,
            "invoke-static {v${bind.button}, v${bind.sheet}}, $EXPANDED_COMMENTS_DESCRIPTOR->bindExpandButton(Landroid/view/View;Landroid/view/ViewGroup;)V",
        )
    }
}
