/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.privacy

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TikTok's puzzle check reads the motion sensors while it's being solved (#612), and Block motion
 * sensors refused them, so a puzzle could keep coming back. The puzzle's SDK names a permission
 * certificate each time it registers or unregisters those sensors, and the governor follows the
 * puzzle by those loads: it lets the sensors through between the two. Read off each declared
 * build, never a copy of its shape.
 */
class PuzzleSensorsFixtureTest {
    private val governor = "Lapp/morphe/extension/tiktok/privacy/ResourceBatteryGovernor;"
    private val sensorManager = "Landroid/hardware/SensorManager;"

    private fun classes(apk: File): List<ClassDef> {
        val container = Fixtures.dexContainer(apk)
        return container.dexEntryNames.flatMap { name -> checkNotNull(container.getEntry(name)).dexFile.classes }
    }

    private fun loading(classes: List<ClassDef>, certificate: String): List<Pair<ClassDef, Method>> =
        classes.flatMap { classDef ->
            classDef.methods.filter { puzzleCertificateLoads(it, certificate).isNotEmpty() }.map { classDef to it }
        }

    private fun mutable(classDef: ClassDef, method: Method): MutableMethod = MutableClass(classDef).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    private fun code(method: Method): List<Instruction> = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    private fun kind(opcode: Opcode) = when (opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> opcode
    }

    private fun Instruction.isHook(call: String) = opcode == Opcode.INVOKE_STATIC &&
        getReference<MethodReference>()?.toString() == "$governor->$call()V"

    private fun Instruction.takesSensorManager() = getReference<MethodReference>()
        ?.parameterTypes?.any { it.toString() == sensorManager } == true

    private val certificates = listOf(
        Triple(PuzzleSensorsRegisterFingerprint, PUZZLE_SENSORS_REGISTER, "puzzleSensorsNext"),
        Triple(PuzzleSensorsUnregisterFingerprint, PUZZLE_SENSORS_UNREGISTER, "puzzleSensorsDone"),
    )

    @Test
    fun `the fingerprints take each method that names a puzzle certificate and nothing else`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            for ((fingerprint, certificate, _) in certificates) {
                val expected = loading(classes, certificate).map { it.second.toString() }.toSet()
                assertTrue("$certificate is loaded somewhere", expected.isNotEmpty())
                val taken = classes.flatMap { classDef ->
                    classDef.methods.filter { fingerprint.takes(it, classDef) }
                }.map { it.toString() }.toSet()
                assertEquals(certificate, expected, taken)
            }
            // Each register has its unregister, the dialog and the two collectors alike.
            assertEquals(loading(classes, PUZZLE_SENSORS_REGISTER).map { it.first.type }.toSet(),
                loading(classes, PUZZLE_SENSORS_UNREGISTER).map { it.first.type }.toSet())
        }
    }

    @Test
    fun `each certificate covers a sensor call that follows it`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            for ((_, certificate, _) in certificates) {
                for ((_, method) in loading(classes, certificate)) {
                    val instructions = method.implementation!!.instructions.toList()
                    for (load in puzzleCertificateLoads(method, certificate)) {
                        assertTrue("$method: a SensorManager call after the load",
                            instructions.drop(load + 1).any { it.takesSensorManager() })
                    }
                }
            }
        }
    }

    @Test
    fun `the hook goes in front of each load, on its label, with TikTok's code around it kept`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            for ((_, certificate, call) in certificates) {
                for ((classDef, method) in loading(classes, certificate)) {
                    val stock = code(method)
                    val hooked = mutable(classDef, method)
                    // Branch targets are live, so the branches onto each load are read before the hook goes in.
                    val before = hooked.implementation!!.instructions.toList()
                    val loads = puzzleCertificateLoads(hooked, certificate)
                    val onto = before.filterIsInstance<BuilderOffsetInstruction>()
                        .filter { it.target.location.index in loads }

                    assertEquals("$method: every load hooked", loads.size, hookPuzzleSensors(hooked, certificate, call))

                    val after = hooked.implementation!!.instructions.toList()
                    val moved = puzzleCertificateLoads(hooked, certificate)
                    assertEquals(loads.size, moved.size)
                    for (load in moved) {
                        assertTrue("$method: the hook sits right before the load", after[load - 1].isHook(call))
                    }
                    val hooks = after.withIndex().filter { it.value.isHook(call) }.map { it.index }.toSet()
                    assertEquals("$method: one hook per load", moved.map { it - 1 }.toSet(), hooks)
                    for (branch in onto) {
                        assertTrue("$method: a branch onto the load now runs the hook first",
                            branch.target.location.index in hooks)
                    }
                    val kept = code(hooked).filter { !it.isHook(call) }
                    assertEquals("$method: TikTok's own code", stock.map { kind(it.opcode) }, kept.map { kind(it.opcode) })
                    val known = BridgeTypeFlow.check(method).map { it.message }.toSet()
                    assertEquals("$method: register types", emptyList<String>(),
                        BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
                }
            }
        }
    }
}
