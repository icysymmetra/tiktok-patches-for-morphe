/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.engagement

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
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #588: TikTok Lite 47.8.2's profile grid cell. It's found once, and its view count goes through
 * the same extension call TikTok's grids use, with the cell's own video, then onto its view
 * through the extension, with nothing else moved.
 */
class LiteGridCountTest {
    private val classes: Map<String, ClassDef> by lazy {
        val container = Fixtures.dexContainer(Fixtures.liteApk())
        container.dexEntryNames.flatMap { name -> checkNotNull(container.getEntry(name)).dexFile.classes }
            .associateBy { it.type }
    }

    private fun cell(): MutableMethod {
        val found = classes.values.flatMap { owner ->
            owner.methods.filter { LiteProfileGridBindFingerprint.takes(it, owner) }.map { owner to it }
        }
        assertEquals("grid cells: ${found.map { "${it.first.type}->${it.second.name}" }}", 1, found.size)
        val (owner, method) = found.single()
        return MutableClass(owner).methods.single {
            it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }
    }

    /** Every instruction, payload alignment nops included, so a site's index reads as the patch's. */
    private fun code(method: Method) = method.implementation!!.instructions.toList()

    private fun withoutNops(opcodes: List<Opcode>) = opcodes.filter { it != Opcode.NOP }

    private fun called(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference as? MethodReference

    private fun registers(instruction: Instruction) = (instruction as FiveRegisterInstruction).let {
        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
    }

    private fun extension(instruction: Instruction, name: String) = called(instruction)?.let {
        it.definingClass == "Lapp/morphe/extension/tiktok/feed/ProfileGridCount;" && it.name == name
    } == true

    @Test
    fun `Lite's grid cell sends its count through the extension with its own video, then onto its view`() {
        val method = cell()
        val stock = code(method)
        val before = BridgeTypeFlow.check(method).map { it.message }
        val site = planLiteGridCount(method)
        val aweme = method.implementation!!.registerCount - 1
        assertEquals("the cell's own video, p1", aweme, site.awemeRegister)
        val set = stock[site.showAt]
        assertEquals("setText", called(set)?.name)
        assertEquals("the count's view and its text", listOf(site.viewRegister, site.textRegister), registers(set))
        val read = stock[site.showAt - 3]
        assertEquals("playCount", ((read as ReferenceInstruction).reference as FieldReference).name)
        method.hookLiteGridCount(site)

        val code = code(method)
        val texts = code.indices.filter { extension(code[it], "text") }
        assertEquals(1, texts.size)
        val text = texts.single()
        assertEquals("right after the count's formatter", site.showAt, text)
        assertEquals("with the count and the cell's video", listOf(site.textRegister, aweme), registers(code[text]))
        assertEquals(Opcode.MOVE_RESULT_OBJECT, code[text + 1].opcode)
        assertEquals(site.textRegister, (code[text + 1] as OneRegisterInstruction).registerA)
        val show = code[text + 2]
        assertTrue("the view's setText goes through the extension", extension(show, "showOnLite"))
        assertEquals(Opcode.INVOKE_STATIC, show.opcode)
        assertEquals("with the count's view and the new text", listOf(site.viewRegister, site.textRegister), registers(show))
        assertEquals("no setText of its own is left", 0,
            code.count { called(it)?.let { call -> call.name == "setText" && call.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/CharSequence;") } == true && registers(it) == listOf(site.viewRegister, site.textRegister) })

        val expected = stock.map { it.opcode }.toMutableList().apply {
            this[site.showAt] = Opcode.INVOKE_STATIC
            addAll(site.showAt, listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT))
        }
        assertEquals("nothing else moves", withoutNops(expected), withoutNops(code.map { it.opcode }))
        assertEquals("the hooks add no type problem", before, BridgeTypeFlow.check(method).map { it.message })
    }

    @Test
    fun `a method without the grid count fails the patch by name`() {
        val method = cell()
        val constructor = MutableClass(classes.getValue(method.definingClass)).methods.first { it.name == "<init>" }
        val thrown = assertThrows(PatchException::class.java) { planLiteGridCount(constructor) }
        assertTrue(thrown.message, thrown.message!!.startsWith("TikTok Lite's profile grid: "))
    }
}
