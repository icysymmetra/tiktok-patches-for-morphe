/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import java.io.File

/** The declared builds' classes and the checks the profile hooks' fixture tests share (#599). */
internal object ProfileFixtures {
    private val cache = mutableMapOf<String, Map<String, ClassDef>>()

    fun classes(apk: File): Map<String, ClassDef> = synchronized(cache) {
        cache.getOrPut(apk.absolutePath) {
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = HashMap<String, ClassDef>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) classes.putIfAbsent(classDef.type, classDef)
            }
            classes
        }
    }

    /** [free] locals below v16 at entry, nothing branching onto the first instruction, and no try block starting there. */
    fun assertEntryIsFree(version: String, method: Method, free: Int = 2) {
        val implementation = method.implementation!!
        assertTrue("$version: ${method.name} has no $free free registers",
            implementation.registerCount - method.numberOfParameterRegisters >= free)
        var offset = 0
        for (instruction in implementation.instructions) {
            if (instruction is OffsetInstruction) {
                assertNotEquals("$version: something in ${method.name} jumps to its first instruction",
                    0, offset + instruction.codeOffset)
            }
            offset += instruction.codeUnits
        }
        assertTrue("$version: a try block starts at ${method.name}'s first instruction",
            implementation.tryBlocks.none { it.startCodeAddress == 0 })
    }

    /** The patched body is the stock one with [added] instructions put in at [at], NOP padding aside. */
    fun assertStockKept(stock: Method, patched: MutableMethod, added: Int, at: Int = 0) {
        val before = stock.implementation!!.instructions.filter { it.opcode != Opcode.NOP }.map { kind(it) }
        val all = patched.implementation!!.instructions.toList()
        val after = (all.take(at) + all.drop(at + added)).filter { it.opcode != Opcode.NOP }.map { kind(it) }
        assertEquals(before, after)
    }

    /** What an instruction does, with a widened goto still a goto. */
    private fun kind(instruction: Instruction) = when (instruction.opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> instruction.opcode
    }

    /** The hook writes nothing anywhere: no field or array store, and calls only [allowed]. */
    fun assertOnlyReads(hook: List<Instruction>, allowed: Set<String>) {
        val stores = setOf(Opcode.IPUT, Opcode.IPUT_OBJECT, Opcode.IPUT_BOOLEAN, Opcode.IPUT_WIDE, Opcode.SPUT,
            Opcode.SPUT_OBJECT, Opcode.SPUT_BOOLEAN, Opcode.SPUT_WIDE, Opcode.APUT, Opcode.APUT_OBJECT)
        assertTrue("the hook stores something: ${hook.map { it.opcode }}", hook.none { it.opcode in stores })
        for (call in hook.mapNotNull { it.getReference<MethodReference>() }) {
            assertTrue("the hook calls $call", "${call.definingClass}->${call.name}" in allowed)
        }
    }

    fun chain(classes: Map<String, ClassDef>, type: String): List<String> {
        val types = mutableListOf(type)
        var current = classes[type]
        while (current != null && types.size < 16) {
            val parent = current.superclass ?: break
            types += parent
            current = classes[parent]
        }
        return types
    }

    /** The first framework class above [type] is one of [framework]. */
    fun extendsFramework(classes: Map<String, ClassDef>, type: String, framework: Set<String>): Boolean =
        chain(classes, type).firstOrNull { it.startsWith("Landroid/") } in framework

    /** [type] is a View, or an interface a View implements (the hook's extension checks which it got). */
    fun isViewType(classes: Map<String, ClassDef>, type: String): Boolean {
        fun view(of: String) = chain(classes, of).any { it.startsWith("Landroid/view/") || it.startsWith("Landroid/widget/") }
        if (view(type)) return true
        return classes.values.any { classDef ->
            classDef.interfaces.contains(type) && view(classDef.type)
        }
    }
}
