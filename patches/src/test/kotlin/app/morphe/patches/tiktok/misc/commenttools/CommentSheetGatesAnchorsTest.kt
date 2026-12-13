/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.commenttools

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.absettings.APP_AB_INT
import app.morphe.patches.tiktok.misc.absettings.MethodShape
import app.morphe.takes
import app.morphe.util.getFreeRegisterProvider
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CONTAINER =
    "Lcom/ss/android/ugc/aweme/commentv2/commentpage/commonvideo/DefaultCommentPageContainerFragment;"
private const val TUX_ICON = "Lcom/bytedance/tux/icon/TuxIconView;"
private const val SHRINK_LISTENERS = "[setShowHeightChangeListenerForCommentDialog], scope not valid"
private const val SHRINK_ABILITY = "Lcom/ss/android/ugc/feed/platform/cell/shrink/VideoShrinkAbility;"
private const val SHRINK_COMPONENT = "Lcom/ss/android/ugc/feed/platform/cell/shrink/VideoShrinkComponent;"

/** Two-register branches compare a value with another register; the zero tests compare with 0. */
private val TWO_REGISTER_BRANCHES = setOf(Opcode.IF_EQ, Opcode.IF_NE, Opcode.IF_LT, Opcode.IF_GE, Opcode.IF_GT, Opcode.IF_LE)
private val ZERO_BRANCHES = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_LTZ, Opcode.IF_GEZ, Opcode.IF_GTZ, Opcode.IF_LEZ)

/**
 * What CommentSheetGates' two answers rely on (#479), held to every declared build. Both keys
 * are read through the App AB int getter into a lazy holder (AppAbTwinFixturesTest holds the
 * getter to a hooked class). The sheet builds its expand button only when
 * `comment_panel_full_page` is 1, and the feed hands the comment sheet its video shrink listeners
 * only when `video_shrink_by_comment` is 1, so answering 1 and 0 is what turns each on and off.
 */
class CommentSheetGatesAnchorsTest {
    @Test
    fun `the expand button is built when comment_panel_full_page is 1`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val holder = holderOf(classes, "comment_panel_full_page", version)

        val builders = classes.getValue(CONTAINER).methods.filter { method ->
            method.code().any { it.storesIcon() } && method.code().any { it.reads(holder) }
        }
        assertEquals("$version: the container method that builds the expand button", 1, builders.size)
        val code = builders.single().code()
        val atOne = comparisons(code, holder).filter { (_, literal) -> literal == 1 }.map { it.first }
        val store = code.indexOfFirst { it.storesIcon() }
        assertTrue("$version: the expand button no longer waits on comment_panel_full_page == 1", atOne.any { it < store })
    }

    @Test
    fun `the comment sheet shrinks the video only when video_shrink_by_comment is 1`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val holder = holderOf(classes, "video_shrink_by_comment", version)

        val gates = classes.values.flatMap { classDef ->
            classDef.methods.filter { it.name != "<clinit>" && it.code().any { instruction -> instruction.reads(holder) } }
        }
        assertEquals("$version: methods that read video_shrink_by_comment", 1, gates.size)
        val gate = gates.single()
        assertEquals("$version: the shrink gate's shape", "(II)Z", gate.parameterTypes.joinToString("", "(", ")") + gate.returnType)
        assertTrue(
            "$version: the shrink gate no longer asks for 1",
            comparisons(gate.code(), holder).any { (_, literal) -> literal == 1 },
        )

        // Two tablet getters in the same panel log the same line, so the installer is the one
        // that also asks the cell for its shrink ability.
        val installers = classes.values.flatMap { classDef ->
            classDef.methods.filter { method ->
                method.code().any { it.getReference<StringReference>()?.string == SHRINK_LISTENERS } &&
                    method.code().any { it.opcode == Opcode.CONST_CLASS && it.getReference<TypeReference>()?.type == SHRINK_ABILITY }
            }
        }
        assertEquals("$version: the comment sheet's shrink listener installer", 1, installers.size)
        assertTrue(
            "$version: the shrink listener installer no longer asks the gate",
            installers.single().code().any { instruction ->
                instruction.getReference<MethodReference>()?.let {
                    it.name == gate.name && it.parameterTypes.joinToString("") == "II" && it.returnType == "Z"
                } == true
            },
        )
    }

    /**
     * #556: the expand click has one height worked out before its animation, the window's height
     * less a gap of 8dp, and that height is the animation's end value. The hook reads the sheet
     * off the listener and needs one free 4-bit register there.
     */
    @Test
    fun `the expand click stretches the sheet to one height the hook can reach`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val clicks = classes.values.flatMap { classDef ->
            classDef.methods.filter { CommentSheetExpandClickFingerprint.takes(it, classDef) }.map { classDef to it }
        }
        assertEquals("$version: expand clicks ${clicks.map { it.first.type }}", 1, clicks.size)
        val (listener, click) = clicks.single()
        val site = click.expandedSheetSite()
        val code = click.code()

        assertEquals("$version: the sheet is the listener's own view", listener.type, site.sheet.definingClass)
        assertEquals("$version: the sheet's type", "Landroid/view/ViewGroup;", site.sheet.type)
        val windowHeight = code.indexOfFirst { it.getReference<MethodReference>()?.name == "getSecond" }
        assertTrue(
            "$version: the gap is no longer 8dp",
            (windowHeight until site.index).any { (code[it] as? NarrowLiteralInstruction)?.narrowLiteral == 8 },
        )

        // The animation runs from the sheet's height (index 0) to the hooked height (index 1).
        val animator = code.indexOfFirst {
            it.opcode == Opcode.INVOKE_STATIC && it.getReference<MethodReference>()?.name == "ofInt"
        }
        val ends = (site.index until animator).filter { at ->
            val put = code[at]
            put.opcode == Opcode.APUT && put is ThreeRegisterInstruction &&
                literalIn(code, at, put.registerC) == 1
        }
        assertEquals("$version: the animation's end values", 1, ends.size)
        assertEquals("$version: the end value is not the hooked height", site.height, (code[ends.single()] as OneRegisterInstruction).registerA)
        assertTrue(
            "$version: the height is written again before the animation reads it",
            (site.index until ends.single()).none { at ->
                code[at].opcode.setsRegister() && (code[at] as? OneRegisterInstruction)?.registerA == site.height
            },
        )

        val free = click.getFreeRegisterProvider(site.index, 1, listOf(site.height, site.gap)).getFreeRegister4Bit()
        assertTrue("$version: v$free is the height or the gap", free != site.height && free != site.gap)
    }

    /**
     * #558: Remember expanded comments records the expand click's own state and taps the button
     * again. The click writes one container flag, true on its way to stretching the sheet and
     * false on its way back, and reads that flag to pick the way. The container hands the button
     * a new click in one place: the click is built with the sheet and passed straight to a call
     * that sets it on the TuxIconView the container keeps, which the click updates too.
     */
    @Test
    fun `the expand click's state and the button it is handed to can be reached`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val (listener, click) = classes.values.flatMap { classDef ->
            classDef.methods.filter { CommentSheetExpandClickFingerprint.takes(it, classDef) }.map { classDef to it }
        }.single()
        val code = click.code()

        val writes = click.expandFlagWrites()
        assertEquals(
            "$version: what the expanded flag is set to, write by write",
            listOf(setOf(1), setOf(0)),
            writes.map { (at, value) -> literalsReaching(code, at, value) },
        )
        val flag = code[writes.first().first].getReference<FieldReference>()!!
        assertEquals("$version: the flag's type", "Z", flag.type)
        val read = code.indexOfFirst { it.opcode == Opcode.IGET_BOOLEAN && it.getReference<FieldReference>()?.name == flag.name }
        assertTrue("$version: the click no longer reads its flag before writing it", read in 0 until writes.first().first)
        val windowHeight = code.indexOfFirst { it.getReference<MethodReference>()?.name == "getSecond" }
        assertTrue(
            "$version: the true write is no longer on the way that stretches the sheet",
            writes.first().first < windowHeight && windowHeight < writes.last().first,
        )

        val site = expandButtonBindSite(classes.getValue(CONTAINER).methods, listener.type)
        val bind = site.method.code()
        val button = lastWrite(bind, site.index - 1, site.button)?.takeIf { it.opcode == Opcode.IGET_OBJECT }
            ?.getReference<FieldReference>()
        assertEquals("$version: the button's field", CONTAINER, button?.definingClass)
        assertEquals("$version: the button's type", TUX_ICON, button?.type)
        assertTrue(
            "$version: the click no longer updates the button the container hands it to",
            code.any { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.name == button!!.name },
        )

        // The listener keeps the sheet it was built with in the field the click measures.
        val init = bind[site.index - 2].getReference<MethodReference>()!!
        val sheetParameter = init.parameterTypes.map { it.toString() }.indexOf("Landroid/view/ViewGroup;")
        val constructor = listener.methods.single { it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == init.parameterTypes.map(CharSequence::toString) }
        val stored = constructor.code().single { put ->
            put.opcode == Opcode.IPUT_OBJECT && (put as TwoRegisterInstruction).registerA == constructor.implementation!!.registerCount - init.parameterTypes.size + sheetParameter
        }.getReference<FieldReference>()!!
        assertEquals("$version: the field the listener keeps the sheet in", "Landroid/view/ViewGroup;", stored.type)
        assertTrue(
            "$version: the click no longer measures the sheet it was built with",
            code.any { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.name == stored.name },
        )

        // The call after the build sets the click on its first argument, the button.
        val setter = bind[site.index - 1].getReference<MethodReference>()!!
        val body = classes.getValue(setter.definingClass).methods.single {
            it.name == setter.name && it.parameterTypes.map(CharSequence::toString) == setter.parameterTypes.map(CharSequence::toString)
        }
        val firstArgument = body.implementation!!.registerCount - 2
        assertTrue(
            "$version: the call after the build no longer sets the click on the button",
            body.code().any { set ->
                set.getReference<MethodReference>()?.name == "setOnClickListener" &&
                    (set as? FiveRegisterInstruction)?.registerC == firstArgument
            },
        )
    }

    /**
     * #556 follow-up: the feed shrinks the video by how much of the sheet shows out of its
     * height, the two floats the ability's report takes. Every class that implements it takes
     * them first, the feed cell hands them on unchanged to the call that scales the video, and
     * the hook rewrites the shown height before any line reads it, leaving the rest of each body
     * as it was.
     */
    @Test
    fun `the video shrink reads the sheet's heights where the hook rewrites them`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val report = classes.getValue(SHRINK_ABILITY).sheetShownReport()
        val reports = sheetShownReports(classes.values, report)
        val cell = reports.singleOrNull { it.definingClass == SHRINK_COMPONENT }
        assertTrue("$version: the feed cell's own shrink is among ${reports.map { it.definingClass }}", cell != null)

        // this, then the two floats and the options: the shown height is three from the end.
        val shown = cell!!.implementation!!.registerCount - 3
        assertTrue(
            "$version: the feed cell no longer scales the video by the shown height and the sheet's",
            cell.code().any { call ->
                val reference = call.getReference<MethodReference>()
                call is FiveRegisterInstruction && call.registerCount >= 3 && call.registerD == shown && call.registerE == shown + 1 &&
                    reference?.parameterTypes?.take(2)?.map { it.toString() } == listOf("F", "F")
            },
        )
        assertTrue(
            "$version: the feed cell writes over the shown height",
            cell.code().none { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == shown },
        )

        reports.forEach { found ->
            val first = found.implementation!!.registerCount - 3
            val hooked = MutableMethod(found)
            hooked.resolveStretchedSheetVideo()()
            val code = hooked.code()
            val call = code[0] as RegisterRangeInstruction
            assertEquals("$version ${found.definingClass}: the hook", "shrinkShown", code[0].getReference<MethodReference>()?.name)
            assertEquals("$version ${found.definingClass}: the floats it takes", first to 2, call.startRegister to call.registerCount)
            assertEquals(Opcode.MOVE_RESULT, code[1].opcode)
            assertEquals("$version ${found.definingClass}: the answer goes back into", first, (code[1] as OneRegisterInstruction).registerA)
            assertEquals("$version ${found.definingClass}: the rest of the body", found.code().kinds(), code.drop(2).kinds())
        }
    }

    /**
     * #558 follow-up: Remember expanded comments stretches the sheet in one step. The length the
     * stretch takes is the 200 ms the first animation is given, and the hook sits on that call
     * with the length in a 4-bit pair, after the height and flag hooks the patch writes first.
     */
    @Test
    fun `the stretch's length can be cut where the click sets it`() = Fixtures.forEachDeclared { apk ->
        val version = Fixtures.versionOf(apk)
        val classes = classes(apk)
        val (listener, click) = classes.values.flatMap { classDef ->
            classDef.methods.filter { CommentSheetExpandClickFingerprint.takes(it, classDef) }.map { classDef to it }
        }.single()
        val code = click.code()
        val (site, low) = click.stretchDurationSite()
        val length = (lastWrite(code, site, low) as? WideLiteralInstruction)?.wideLiteral
        assertEquals("$version: the stretch's length", 200L, length)
        val writes = click.expandFlagWrites()
        assertTrue(
            "$version: the length is no longer set on the way that stretches the sheet",
            click.expandedSheetSite().index < site && site < writes.last().first,
        )

        // The writes in the patch's order, on one copy of the click.
        val hooked = MutableMethod(click)
        val container = classes.getValue(CONTAINER).methods.map(::MutableMethod)
        val height = hooked.resolveExpandedSheetHeight()
        val remember = hooked.resolveRememberExpandedComments(container)
        val instant = hooked.resolveInstantStretch()
        height(); remember(); instant()
        val after = hooked.code()
        val hook = after.indexOfFirst { it.getReference<MethodReference>()?.name == "stretchDuration" }
        assertTrue("$version: the stretch hook is missing", hook >= 0)
        assertEquals("$version: only one", 1, after.count { it.getReference<MethodReference>()?.name == "stretchDuration" })
        assertEquals("$version: the length it takes", low to low + 1, (after[hook] as FiveRegisterInstruction).let { it.registerC to it.registerD })
        assertEquals(Opcode.MOVE_RESULT_WIDE, after[hook + 1].opcode)
        assertEquals(low, (after[hook + 1] as OneRegisterInstruction).registerA)
        assertEquals("$version: the call it feeds", "setDuration", after[hook + 2].getReference<MethodReference>()?.name)
        assertTrue(
            "$version: the sheet's height hook no longer comes before the stretch hook",
            after.indexOfFirst { it.getReference<MethodReference>()?.name == "expandedHeight" } in 0 until hook,
        )
        assertEquals("$version: ${listener.type} lost lines", code.kinds().size + 4 + 2 + 2, after.kinds().size)
    }

    private fun List<Instruction>.kinds(): List<Opcode> = filter { it.opcode != Opcode.NOP }.map {
        when (it.opcode) {
            Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
            else -> it.opcode
        }
    }

    /**
     * The narrow literal in [register] on each way into [index]: falling in from the line above
     * and every branch that lands on it, since a write a branch jumps to is fed from that branch.
     */
    private fun literalsReaching(code: List<Instruction>, index: Int, register: Int): Set<Int?> {
        val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
        val branches = code.indices.filter { at ->
            (code[at] as? OffsetInstruction)?.let { addresses[at] + it.codeOffset == addresses[index] } == true
        }
        val fallsIn = index > 0 && code[index - 1].opcode.canContinue()
        return (branches + listOfNotNull(index.takeIf { fallsIn })).map { literalIn(code, it, register) }.toSet()
    }

    /** The static lazy field a key's reader goes into: `<clinit>` news the reader and stores it. */
    private fun holderOf(classes: Map<String, ClassDef>, key: String, version: String): FieldReference {
        val readers = classes.values.filter { classDef ->
            classDef.methods.any { method ->
                method.name == "invoke" && method.code().let { code ->
                    code.any { it.getReference<StringReference>()?.string == key } &&
                        code.any { instruction ->
                            instruction.getReference<MethodReference>()?.let {
                                MethodShape(it.returnType, it.parameterTypes.map(CharSequence::toString)) == APP_AB_INT
                            } == true
                        }
                }
            }
        }
        assertEquals("$version: lazy readers of $key through the App AB int getter", 1, readers.size)
        val reader = readers.single().type
        val stores = classes.values.flatMap { classDef ->
            val code = classDef.methods.singleOrNull { it.name == "<clinit>" }?.code() ?: return@flatMap emptyList()
            code.withIndex()
                .filter { (_, instruction) -> instruction.opcode == Opcode.NEW_INSTANCE && instruction.getReference<TypeReference>()?.type == reader }
                .mapNotNull { (index, _) ->
                    code.drop(index).take(8).firstOrNull { it.opcode == Opcode.SPUT_OBJECT }?.getReference<FieldReference>()
                }
        }
        assertEquals("$version: the lazy holder of $key", 1, stores.size)
        return stores.single()
    }

    /**
     * Each value read of [holder] with the branch after it and the literal that branch compares
     * with. A read is the lazy's `getValue()` on a register the holder's field was last loaded
     * into, since a method that checks the value twice loads the field once (`wZ` on 47.9.3).
     */
    private fun comparisons(code: List<Instruction>, holder: FieldReference): List<Pair<Int, Int?>> =
        code.withIndex().filter { (index, instruction) ->
            val call = instruction as? FiveRegisterInstruction ?: return@filter false
            instruction.getReference<MethodReference>()?.name == "getValue" && call.registerCount == 1 &&
                lastWrite(code, index, call.registerC)?.reads(holder) == true
        }.mapNotNull { (index, _) ->
            val branch = (index + 1 until minOf(code.size, index + 12))
                .firstOrNull { code[it].opcode in TWO_REGISTER_BRANCHES || code[it].opcode in ZERO_BRANCHES }
                ?: return@mapNotNull null
            val compare = code[branch]
            val literal = if (compare is TwoRegisterInstruction && compare.opcode in TWO_REGISTER_BRANCHES) {
                literalIn(code, branch, compare.registerB) ?: literalIn(code, branch, compare.registerA)
            } else {
                0
            }
            branch to literal
        }

    /** The narrow literal last written to [register] before [index], if a constant wrote it. */
    private fun literalIn(code: List<Instruction>, index: Int, register: Int): Int? =
        (lastWrite(code, index, register) as? NarrowLiteralInstruction)?.narrowLiteral

    /** The last instruction before [index] in code order that writes [register]. */
    private fun lastWrite(code: List<Instruction>, index: Int, register: Int): Instruction? {
        for (at in index - 1 downTo 0) {
            val write = code[at]
            if (write.opcode.setsRegister() && (write as? OneRegisterInstruction)?.registerA == register) return write
        }
        return null
    }

    private fun Instruction.reads(holder: FieldReference) = opcode == Opcode.SGET_OBJECT &&
        getReference<FieldReference>()?.let { it.definingClass == holder.definingClass && it.name == holder.name } == true

    private fun Instruction.storesIcon() = opcode == Opcode.IPUT_OBJECT && getReference<FieldReference>()?.type == TUX_ICON

    private fun Method.code() = implementation?.instructions?.toList() ?: emptyList()

    private fun classes(apk: File): Map<String, ClassDef> {
        val byType = HashMap<String, ClassDef>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) byType.putIfAbsent(classDef.type, classDef)
        }
        return byType
    }
}
