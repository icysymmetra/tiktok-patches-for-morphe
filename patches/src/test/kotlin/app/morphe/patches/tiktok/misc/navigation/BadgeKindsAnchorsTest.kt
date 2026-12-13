package app.morphe.patches.tiktok.misc.navigation

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #558: the kinds of notification left out of the Inbox badge and the bubble over Inbox. The tab
 * badge show's three numbers are changed where it has just read the LIVE count, from TikTok's
 * counts by notice group and their attributes; each bubble slot's count where its paths meet.
 */
class BadgeKindsAnchorsTest {
    @Test
    fun `each declared build has one tab badge show whose numbers are the ones it logs and posts`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val show = single(app) { method, classDef -> InboxTabBadgeShowFingerprint.takes(method, classDef) }
            val site = show.tabBadgeSite().also { assertNotNull("no tab badge site in ${show.definingClass}->${show.name}", it) }!!
            val code = show.implementation!!.instructions.toList()

            // The log line "num: <num>, dot: <dot>" appends the registers the hook changes.
            assertEquals("num", appendedAfter(code, ", num: "), site.num)
            assertEquals("dot", appendedAfter(code, ", dot: "), site.dot)
            // Nothing lands on the insert, and the wide constant there writes both scratch registers.
            assertFalse(site.insertAt in show.branchTargets())
            assertEquals(Opcode.CONST_WIDE_16, code[site.insertAt].opcode)
            assertEquals(site.scratch, (code[site.insertAt] as OneRegisterInstruction).registerA)
            // Right after it, the LIVE dot's delayed clear is decided by no red count, a dot and a LIVE count.
            val tests = code.subList(site.insertAt + 1, site.insertAt + 4)
            assertEquals(listOf(Opcode.IF_GTZ, Opcode.IF_LEZ, Opcode.IF_LEZ), tests.map { it.opcode })
            assertEquals(listOf(site.num, site.dot, site.live), tests.map { (it as OneRegisterInstruction).registerA })

            // Nothing after the hook writes the three again before TikTok's badge runnable takes them.
            val runnable = (site.insertAt until code.size).first { code[it].opcode == Opcode.INVOKE_DIRECT_RANGE }
            val range = code[runnable] as RegisterRangeInstruction
            assertEquals("the badge runnable takes num, dot and LIVE first", listOf(site.num, site.dot, site.live),
                (1..3).map { range.startRegister + it })
            val numbers = setOf(site.num, site.dot, site.live)
            val writes = (site.insertAt until runnable).filter { index -> writes(code[index]).any { it in numbers } }
            assertEquals("the three are written again at", emptyList<Int>(), writes)
        }
    }

    @Test
    fun `each declared build finds the manager's counts by group and their attributes`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val show = single(app) { method, classDef -> InboxTabBadgeShowFingerprint.takes(method, classDef) }
            val site = show.tabBadgeSite()!!
            val manager = app.getValue(site.manager)
            val maps = noticeCountMaps(manager).also { assertNotNull("no maps on ${manager.type}", it) }!!
            assertNotEquals(maps.counts, maps.attrs)

            // The LIVE count the show reads comes from the counts map, and the manager's attributes
            // of one group from the other one.
            val liveRead = code(show)[site.insertAt - 2].getReference<MethodReference>()!!
            assertTrue("$liveRead doesn't read ${maps.counts}", maps.counts in calls(manager.methods.single {
                it.name == liveRead.name && it.parameterTypes.map(CharSequence::toString) == listOf("I", "Z")
            }, manager.type))
            val attrsOf = manager.methods.single {
                it.parameterTypes.map(CharSequence::toString) == listOf("I") && it.returnType == NOTICE_GROUP_ATTRS
            }
            assertEquals(listOf(maps.attrs), calls(attrsOf, manager.type))
            val attrs = app.getValue(NOTICE_GROUP_ATTRS).fields.map { it.name }
            assertTrue("$attrs", attrs.containsAll(listOf("showType", "muteType")))
        }
    }

    @Test
    fun `each declared build takes the tab badge hook at its site`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val show = single(app) { method, classDef -> InboxTabBadgeShowFingerprint.takes(method, classDef) }
            val site = show.tabBadgeSite()!!
            val maps = noticeCountMaps(app.getValue(site.manager))!!
            val hooked = MutableMethod(show)
            hooked.addInstructions(site.insertAt, site.smali(maps))
            val code = hooked.implementation!!.instructions.toList()

            val hook = code.subList(site.insertAt, site.insertAt + HOOK_SIZE)
            val calls = hook.filter { it.opcode == Opcode.INVOKE_STATIC }.map { it.getReference<MethodReference>()!!.name }
            assertEquals(listOf(maps.counts, maps.attrs, "badgeNum", "badgeDot"), calls)
            val results = hook.filter { it.opcode == Opcode.MOVE_RESULT || it.opcode == Opcode.MOVE_RESULT_OBJECT }
                .map { (it as OneRegisterInstruction).registerA }
            assertEquals(listOf(site.scratch, site.scratch + 1, site.num, site.dot), results)
            assertEquals("TikTok's own code follows", Opcode.CONST_WIDE_16, code[site.insertAt + HOOK_SIZE].opcode)
            val numArgs = hook[4] as FiveRegisterInstruction
            assertEquals(listOf(site.scratch, site.scratch + 1, site.num), listOf(numArgs.registerC, numArgs.registerD, numArgs.registerE))
            val dotArgs = hook[6] as FiveRegisterInstruction
            assertEquals(listOf(site.scratch, site.scratch + 1, site.dot), listOf(dotArgs.registerC, dotArgs.registerD, dotArgs.registerE))
            // Nothing jumps into the hook.
            val landings = code.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
            assertTrue(landings.none { it in site.insertAt + 1 until site.insertAt + HOOK_SIZE })
        }
    }

    @Test
    fun `each declared build has one bubble slot store where all its paths meet`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val show = single(app) { method, classDef -> InboxNoticeBubbleFingerprint.takes(method, classDef) }
            val site = show.bubbleSlotSite().also { assertNotNull("no slot site", it) }!!
            val code = code(show)
            assertEquals(Opcode.APUT, code[site.index].opcode)
            val store = code[site.index] as ThreeRegisterInstruction
            assertEquals(site.count, store.registerA)
            // The array is the bubble's slot counts, an int array field, read back right after to
            // skip a slot of 0.
            val array = code.subList(0, site.index).last {
                it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerA == store.registerB
            }
            assertEquals("[I", array.getReference<FieldReference>()!!.type)
            assertEquals(Opcode.IGET_OBJECT, code[site.index + 1].opcode)
            assertEquals(array.getReference<FieldReference>().toString(), code[site.index + 1].getReference<FieldReference>().toString())

            // The group register is the one tested for followers (7), LIVE (260) and messages (30004).
            val addresses = addresses(code)
            val indexAt = addresses.withIndex().associate { it.value to it.index }
            val groupTests = code.indices.filter { index ->
                code[index].opcode == Opcode.IF_EQ && (code[index] as TwoRegisterInstruction).registerA == site.group &&
                    code.literalAt(index, (code[index] as TwoRegisterInstruction).registerB, index - 8) in setOf(7, 260, 30004)
            }
            assertEquals("group tests at $groupTests", 3, groupTests.size)

            // The other paths jump onto the store, so the hook goes in at its label, and none of
            // them writes the group register on the way.
            val jumps = code.indices.filter { index ->
                val jump = code[index] as? OffsetInstruction ?: return@filter false
                indexAt[addresses[index] + jump.codeOffset] == site.index
            }
            assertTrue("jumps onto the store: $jumps", jumps.size >= 3)
            val firstPath = groupTests.minOf { indexAt.getValue(addresses[it] + (code[it] as OffsetInstruction).codeOffset) }
            val pathWrites = (firstPath..jumps.max()).filter { index -> site.group in writes(code[index]) }
            assertEquals("the group register is written on a path at", emptyList<Int>(), pathWrites)
        }
    }

    @Test
    fun `each declared build takes the bubble slot hook where the paths meet`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val show = single(app) { method, classDef -> InboxNoticeBubbleFingerprint.takes(method, classDef) }
            val site = show.bubbleSlotSite()!!
            val stock = code(show)
            val addresses = addresses(stock)
            val indexAt = addresses.withIndex().associate { it.value to it.index }
            val jumps = stock.indices.filter { index ->
                val jump = stock[index] as? OffsetInstruction ?: return@filter false
                indexAt[addresses[index] + jump.codeOffset] == site.index
            }
            assertTrue(jumps.all { it > site.index })

            val hooked = MutableMethod(show)
            hooked.addInstructionsAtControlFlowLabel(site.index, site.smali())
            val code = hooked.implementation!!.instructions.toList()
            val call = code[site.index] as FiveRegisterInstruction
            assertEquals(Opcode.INVOKE_STATIC, call.opcode)
            assertEquals("bubbleCount", call.getReference<MethodReference>()!!.name)
            assertEquals(listOf(site.group, site.count), listOf(call.registerC, call.registerD))
            assertEquals(Opcode.MOVE_RESULT, code[site.index + 1].opcode)
            assertEquals(site.count, (code[site.index + 1] as OneRegisterInstruction).registerA)
            assertEquals(Opcode.APUT, code[site.index + 2].opcode)
            // Every path that jumped onto the store now runs the hook first.
            jumps.forEach { jump ->
                assertEquals("the jump at $jump", site.index, (code[jump + 2] as BuilderOffsetInstruction).target.location.index)
            }
        }
    }

    private companion object {
        /** The tab badge hook's instructions: two map reads, then the count's and the dot's calls. */
        const val HOOK_SIZE = 8
    }

    private fun code(method: Method): List<Instruction> = method.implementation!!.instructions.toList()

    private fun addresses(code: List<Instruction>): IntArray {
        val addresses = IntArray(code.size)
        var address = 0
        code.forEachIndexed { index, instruction ->
            addresses[index] = address
            address += instruction.codeUnits
        }
        return addresses
    }

    /** The registers [instruction] writes. */
    private fun writes(instruction: Instruction): List<Int> {
        val opcode = instruction.opcode
        if (!opcode.setsRegister()) return emptyList()
        val register = (instruction as? OneRegisterInstruction)?.registerA ?: return emptyList()
        return if (opcode.setsWideRegister()) listOf(register, register + 1) else listOf(register)
    }

    /** The static getters on [owner] that [method] calls, in order. */
    private fun calls(method: Method, owner: String): List<String> = code(method).filter { it.opcode == Opcode.INVOKE_STATIC }
        .mapNotNull { it.getReference<MethodReference>() }
        .filter { it.definingClass == owner && it.parameterTypes.isEmpty() }
        .map { it.name }

    private fun appendedAfter(code: List<Instruction>, label: String): Int {
        val load = code.indexOfFirst { it.getReference<StringReference>()?.string == label }
        assertTrue("no \"$label\"", load >= 0)
        val append = code.drop(load + 1).first { instruction ->
            instruction.getReference<MethodReference>()?.let {
                it.name == "append" && it.parameterTypes.map(CharSequence::toString) == listOf("I")
            } == true
        } as FiveRegisterInstruction
        return append.registerD
    }

    private fun single(app: Map<String, ClassDef>, takes: (Method, ClassDef) -> Boolean): Method {
        val taken = app.values.flatMap { classDef -> classDef.methods.filter { takes(it, classDef) } }
        assertEquals("methods taken: ${taken.map { "${it.definingClass}->${it.name}" }}", 1, taken.size)
        return taken.single()
    }

    private fun load(apk: java.io.File): Map<String, ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val classes = HashMap<String, ClassDef>()
        container.dexEntryNames.forEach { entry ->
            container.getEntry(entry)!!.dexFile.classes.forEach { classes.putIfAbsent(it.type, it) }
        }
        return classes
    }
}
