/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.schedule

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where Schedule posts answers, held to each declared build (D#364).
 *
 * The fingerprint takes exactly one method, the post page's static schedule check. It reads the
 * shop creator's setting on one path and the non-shop setting on the other; the patch's own rule
 * finds the non-shop read only, and the hook goes in between that read's move-result and its
 * return, so nothing may jump onto that spot (a jump there would skip the switch, or bring the
 * shop answer through it). The check's callers are the post page's schedule pieces, and no other
 * method reads the non-shop key some other way.
 */
class SchedulePostsAnchorsTest {
    @Test
    fun `the post page's schedule check is found and its non-shop read can take the switch on each build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)

            val taken = classes.flatMap { classDef ->
                classDef.methods.filter { ScheduleOfferFingerprint.takes(it, classDef) }.map { classDef.type to it }
            }
            assertEquals("$version: the fingerprint takes ${taken.map { "${it.first}->${it.second.name}" }}",
                1, taken.size)
            val (owner, check) = taken.single()

            val nonShop = check.scheduleReads(NON_SHOP_SCHEDULE_KEY)
            assertEquals("$version: non-shop reads in $owner->${check.name}", 1, nonShop.size)
            assertEquals("$version: shop reads in $owner->${check.name}",
                1, check.scheduleReads(SHOP_SCHEDULE_KEY).size)

            val code = check.implementation!!.instructions.toList()
            val moveResult = nonShop.single()
            val value = (code[moveResult] as OneRegisterInstruction).registerA
            val after = code[moveResult + 1]
            assertEquals("$version: the non-shop answer isn't returned straight away", Opcode.RETURN, after.opcode)
            assertEquals("$version: the return hands back another register",
                value, (after as OneRegisterInstruction).registerA)

            val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
            val hookAt = addresses[moveResult + 1]
            assertFalse("$version: something jumps onto the hook in $owner->${check.name}",
                hookAt in check.branchLandings())
            assertTrue("$version: the check sits in a try block",
                check.implementation!!.tryBlocks.isEmpty())

            // Only the check reads the non-shop key through TikTok's settings. Each pass over a
            // class's methods makes new method objects, so the check is told apart by its reference.
            for (classDef in classes) {
                for (method in classDef.methods) {
                    if (method == check || !method.loads(NON_SHOP_SCHEDULE_KEY)) continue
                    assertFalse("$version: ${classDef.type}->${method.name} names the key and reads TikTok's settings",
                        method.callsSettingsManager())
                }
            }

            // The check answers the post page's schedule pieces, nothing else.
            val callers = classes.flatMap { classDef ->
                classDef.methods.filter { method -> method.calls(owner, check.name) }.map { classDef.type }
            }.toSet()
            assertTrue("$version: nothing calls the schedule check", callers.isNotEmpty())
            assertTrue("$version: the schedule component doesn't call the check: $callers",
                callers.any { classes.single { c -> c.type == it }.mentions(SCHEDULE_COMPONENT_PACKAGE) })
        }
    }

    private fun Method.loads(key: String) =
        implementation?.instructions?.any { it.getReference<StringReference>()?.string == key } == true

    private fun Method.callsSettingsManager() =
        implementation?.instructions?.any {
            it.getReference<MethodReference>()?.definingClass == SCHEDULE_SETTINGS_MANAGER
        } == true

    private fun Method.calls(owner: String, name: String) =
        implementation?.instructions?.any {
            val call = it.getReference<MethodReference>()
            call != null && call.definingClass == owner && call.name == name &&
                call.returnType == "Z" && call.parameterTypes.isEmpty()
        } == true

    /** Whether any method in the class names a type in [pkg], the way the post page's schedule pieces do. */
    private fun ClassDef.mentions(pkg: String) =
        type.startsWith(pkg) || methods.any { method ->
            method.implementation?.instructions?.any { instruction ->
                val reference = instruction.getReference<MethodReference>()
                reference != null && (reference.definingClass.startsWith(pkg) || reference.returnType.startsWith(pkg))
            } == true
        }

    /** Every code address a branch, goto or switch case in the method lands on. */
    private fun Method.branchLandings(): Set<Int> {
        val code = implementation!!.instructions.toList()
        val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
        val byAddress = code.indices.associateBy { addresses[it] }
        val landings = mutableSetOf<Int>()
        for ((index, instruction) in code.withIndex()) {
            if (instruction !is OffsetInstruction || instruction.opcode == Opcode.FILL_ARRAY_DATA) continue
            val target = addresses[index] + instruction.codeOffset
            if (instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH) {
                val payload = byAddress[target]?.let { code[it] } as? SwitchPayload ?: continue
                payload.switchElements.forEach { landings += addresses[index] + it.offset }
            } else {
                landings += target
            }
        }
        return landings
    }

    private companion object {
        const val SCHEDULE_COMPONENT_PACKAGE = "Lcom/ss/android/ugc/aweme/shortvideo/component/schedule/"
    }
}
