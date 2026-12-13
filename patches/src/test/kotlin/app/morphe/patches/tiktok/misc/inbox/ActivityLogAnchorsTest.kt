/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Activity status log reads, held to each declared build (#594).
 *
 * The extension reads each status's userID, activeTime and inactiveTime by name, compiled against
 * a stand-in class, so those public fields have to be on TikTok's own class with those types or
 * the first status would end in NoSuchFieldError. The patch's own rule finds every read of the
 * response's list, one of them is where TikTok turns the statuses into what the inbox shows, and
 * the hook after each read can't be jumped over.
 */
class ActivityLogAnchorsTest {
    @Test
    fun `the status fields and every status list read are there on each build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)

            val status = classes.single { it.type == ACTIVITY_STATUS }
            for ((name, type) in listOf("userID" to "Ljava/lang/String;", "activeTime" to "J", "inactiveTime" to "J")) {
                val field = status.fields.singleOrNull { it.name == name }
                assertTrue("$version: $ACTIVITY_STATUS has no $name", field != null)
                assertEquals("$version: $name's type", type, field!!.type)
                assertTrue("$version: $name isn't public", AccessFlags.PUBLIC.isSet(field.accessFlags))
                assertFalse("$version: $name is static", AccessFlags.STATIC.isSet(field.accessFlags))
            }
            val result = classes.single { it.type == ACTIVITY_STATUS_RESULT }
            assertEquals("$version: the response's status list", "Ljava/util/List;",
                result.fields.single { it.name == ACTIVITY_STATUSES }.type)

            val readers = classes.flatMap { classDef ->
                classDef.methods.filter { it.activityStatusesReads().isNotEmpty() }.map { classDef.type to it }
            }
            assertTrue("$version: nothing reads the status list", readers.isNotEmpty())
            assertTrue("$version: no reader turns the statuses into the inbox's: ${readers.map { it.first }}",
                readers.any { (_, method) -> method.readsField(ACTIVITY_STATUS, "activeTime") })

            for ((owner, method) in readers) {
                val code = method.implementation!!.instructions.toList()
                val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
                val landings = method.branchLandings()
                val handlers = method.implementation!!.tryBlocks
                    .flatMap { block -> block.exceptionHandlers.map { it.handlerCodeAddress } }.toSet()
                for (read in method.activityStatusesReads()) {
                    assertEquals("$version: $owner->${method.name}", Opcode.IGET_OBJECT, code[read].opcode)
                    val hookAt = addresses[read + 1]
                    assertFalse("$version: something jumps past the hook in $owner->${method.name}", hookAt in landings)
                    assertFalse("$version: a handler lands on the hook in $owner->${method.name}", hookAt in handlers)
                }
            }
        }
    }

    private fun Method.readsField(owner: String, name: String) = implementation?.instructions?.any {
        val field = it.getReference<FieldReference>()
        field?.definingClass == owner && field.name == name
    } == true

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
        const val ACTIVITY_STATUS = "Lcom/ss/android/ugc/aweme/im/activestatus/api/model/ActivityStatus;"
    }
}
