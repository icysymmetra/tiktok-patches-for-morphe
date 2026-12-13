/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.settings

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #604: TikTok Lite 47.8.2's profile menu, the sheet that lists Settings and privacy. It's found
 * once, and a Hushfeed row built like Settings and privacy's row, with the extension's tap, goes
 * to the extension right after the menu's row list is made, so it can go first. The added smali is
 * straight-line and nothing else moves.
 */
class LiteProfileMenuRowTest {
    private val classes: Map<String, ClassDef> by lazy {
        val container = Fixtures.dexContainer(Fixtures.liteApk())
        container.dexEntryNames.flatMap { name -> checkNotNull(container.getEntry(name)).dexFile.classes }
            .associateBy { it.type }
    }

    private fun menu(): MutableMethod {
        val found = classes.values.flatMap { owner ->
            owner.methods.filter { LiteProfileMenuFingerprint.takes(it, owner) }.map { owner to it }
        }
        assertEquals("profile menus: ${found.map { "${it.first.type}->${it.second.name}" }}", 1, found.size)
        val (owner, method) = found.single()
        return MutableClass(owner).methods.single {
            it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }
    }

    private fun plan(method: MutableMethod) = planLiteMenuRow(method) { classes[it] }

    /** Every instruction, payload alignment nops included, so a site's index reads as the patch's. */
    private fun code(method: Method) = method.implementation!!.instructions.toList()

    private fun withoutNops(opcodes: List<Opcode>) = opcodes.filter { it != Opcode.NOP }

    private fun called(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference as? MethodReference

    private fun type(instruction: Instruction) = ((instruction as ReferenceInstruction).reference as TypeReference).type

    private fun registers(instruction: Instruction) = (instruction as FiveRegisterInstruction).let {
        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
    }

    private fun isListAdd(instruction: Instruction) = instruction.opcode == Opcode.INVOKE_VIRTUAL &&
        called(instruction)?.let { it.definingClass == "Ljava/util/ArrayList;" && it.name == "add" } == true

    private fun shortcut(instruction: Instruction, name: String) = instruction.opcode == Opcode.INVOKE_STATIC &&
        called(instruction)?.let {
            it.definingClass == "Lapp/morphe/extension/tiktok/settings/LauncherSettingsShortcut;" && it.name == name
        } == true

    @Test
    fun `Lite's profile menu gets a Hushfeed row built like Settings and privacy's, ahead of Lite's rows`() {
        val method = menu()
        val stock = code(method)
        val before = BridgeTypeFlow.check(method).map { it.message }
        val site = plan(method)

        val listMade = stock[site.addAt - 1]
        assertEquals("right after the row list is made", "<init>", called(listMade)?.name)
        assertEquals("Ljava/util/ArrayList;", called(listMade)?.definingClass)
        assertEquals("the list the rows go on", listOf(site.listRegister), registers(listMade))
        assertEquals("the list starts empty: no row goes on it before the Hushfeed row", 0,
            stock.take(site.addAt).count(::isListAdd))
        val sheet = stock.indexOfFirst {
            it.opcode == Opcode.NEW_INSTANCE && type(it) == "Lcom/bytedance/tux/sheet/actionsheet/TuxActionSheet;"
        }
        val settingsAdd = (sheet - 1 downTo 0).first { isListAdd(stock[it]) && registers(stock[it])[0] == site.listRegister }
        val settingsRow = registers(stock[settingsAdd])[1]
        val settingsMade = (settingsAdd - 1 downTo 0).first {
            stock[it].opcode == Opcode.NEW_INSTANCE && (stock[it] as OneRegisterInstruction).registerA == settingsRow
        }
        assertEquals("Settings and privacy's row class", type(stock[settingsMade]), site.rowType)
        assertEquals("the title is the row's text", "Ljava/lang/String;", site.titleField.type)
        assertEquals("the sheet runs the row's click listener", "Landroid/view/View\$OnClickListener;", site.tapField.type)
        assertTrue("the listener is the row's or its parent's",
            site.tapField.definingClass == site.rowType || site.tapField.definingClass == classes.getValue(site.rowType).superclass)
        val iconAt = (settingsMade until settingsAdd).single {
            called(stock[it]) == site.iconSetter && registers(stock[it])[0] == settingsRow
        }
        assertEquals("Settings and privacy's icon", (stock[iconAt - 1] as NarrowLiteralInstruction).narrowLiteral, site.icon)

        method.addLiteMenuRow(site)

        val code = code(method)
        val added = code.subList(site.addAt, site.addAt + 10)
        val row = (added[0] as OneRegisterInstruction).registerA
        val value = (added[2] as OneRegisterInstruction).registerA
        assertNotEquals("a free register for the row, not the list", site.listRegister, row)
        assertNotEquals("a free register for its values, not the list", site.listRegister, value)
        assertNotEquals(row, value)
        assertEquals(Opcode.NEW_INSTANCE, added[0].opcode)
        assertEquals(site.rowType, type(added[0]))
        assertEquals(Opcode.INVOKE_DIRECT, added[1].opcode)
        assertEquals(site.rowConstructor, called(added[1]))
        assertEquals(listOf(row), registers(added[1]))
        assertEquals("Settings and privacy's icon", site.icon, (added[2] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(site.iconSetter, called(added[3]))
        assertEquals(listOf(row, value), registers(added[3]))
        assertEquals(Opcode.CONST_STRING, added[4].opcode)
        assertEquals("TikTok's own Hushfeed row title", "Hushfeed", ((added[4] as ReferenceInstruction).reference as StringReference).string)
        assertEquals(value, (added[4] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.IPUT_OBJECT, added[5].opcode)
        assertEquals(site.titleField, (added[5] as ReferenceInstruction).reference as FieldReference)
        assertEquals(listOf(value, row), (added[5] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertTrue("the tap comes from the extension", shortcut(added[6], "menuRowTap"))
        assertEquals(Opcode.MOVE_RESULT_OBJECT, added[7].opcode)
        assertEquals(value, (added[7] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.IPUT_OBJECT, added[8].opcode)
        assertEquals(site.tapField, (added[8] as ReferenceInstruction).reference as FieldReference)
        assertEquals(listOf(value, row), (added[8] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
        assertTrue("the extension decides whether the row goes on", shortcut(added[9], "addMenuRowFirst"))
        assertEquals("with the menu's list and the row", listOf(site.listRegister, row), registers(added[9]))
        assertSame("the menu's own code follows unchanged", stock[site.addAt], code[site.addAt + 10])
        assertTrue("straight-line: nothing branches in or out of the row", added.none { it is OffsetInstruction })
        assertEquals("one Hushfeed row", 1, code.count { shortcut(it, "addMenuRowFirst") })

        val expected = stock.map { it.opcode }.toMutableList().apply { addAll(site.addAt, added.map { it.opcode }) }
        assertEquals("nothing else moves", withoutNops(expected), withoutNops(code.map { it.opcode }))
        assertEquals("the hook adds no type problem", before, BridgeTypeFlow.check(method).map { it.message })
    }

    @Test
    fun `a method without the menu's row list fails the patch by name`() {
        val method = menu()
        val other = MutableClass(classes.getValue(method.definingClass)).methods.first {
            it.name != method.name && it.implementation != null
        }
        val thrown = assertThrows(PatchException::class.java) { plan(other) }
        assertTrue(thrown.message, thrown.message!!.startsWith("TikTok Lite's profile menu: "))
    }
}
