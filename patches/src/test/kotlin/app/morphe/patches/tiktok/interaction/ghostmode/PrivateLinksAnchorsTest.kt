/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.ghostmode

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.navigation.MainNewIntentFingerprint
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where Open shared links privately takes a link from outside, held to each declared build (#613).
 *
 * Each place is found once, and the hook goes at its top: the startup check that sends a cold
 * start's short link to TikTok's link service, the link screen's onCreate and onNewIntent, and the
 * main screen's onNewIntent. Nothing may jump onto a method's first instruction, since the hook
 * sits there. The startup check is a whole method the hook can end, so it must be the one method
 * TikTok wrote, with no switch over merged classes' bodies.
 */
class PrivateLinksAnchorsTest {
    private val places = listOf(
        "the startup check" to StartupLinkCheckFingerprint,
        "the link screen's onCreate" to LinkScreenCreateFingerprint,
        "the link screen's onNewIntent" to LinkScreenNewIntentFingerprint,
        "the main screen's onNewIntent" to MainNewIntentFingerprint,
    )

    @Test
    fun `each place a shared link reaches TikTok is found once with nothing jumping onto its top`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((label, fingerprint) in places) {
                val method = classes.only(fingerprint, "$version: $label")
                assertFalse("$version: something jumps onto the top of $label", 0 in method.branchLandings())
            }

            val check = classes.only(StartupLinkCheckFingerprint, "$version: the startup check")
            val code = check.implementation!!.instructions.toList()
            assertTrue("$version: the startup check writes its gate line",
                code.any { it.getReference<StringReference>()?.string == STARTUP_LINK_GATE_LOG })
            assertFalse("$version: the startup check switches over merged bodies",
                code.any { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH })
            assertFalse("$version: the startup check tells classes apart",
                code.any { it.opcode == Opcode.INSTANCE_OF })

            // The newer link screen starts links through the one the hook is in.
            val handler = classes.firstOrNull { it.type == APP_LINK_HANDLER }
            if (handler != null) {
                assertEquals("$version: $APP_LINK_HANDLER's parent", LINK_SCREEN, handler.superclass)
                val create = handler.methods.firstOrNull { it.name == "onCreate" && it.implementation != null }
                if (create != null) {
                    assertTrue("$version: $APP_LINK_HANDLER's onCreate runs the link screen's",
                        create.implementation!!.instructions.any {
                            val call = it.getReference<MethodReference>()
                            it.opcode == Opcode.INVOKE_SUPER && call?.name == "onCreate"
                        })
                }
            }
        }
    }

    @Test
    fun `each place hands its link over first and the startup check ends on a yes`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)

            val stockCheck = classes.only(StartupLinkCheckFingerprint, "$version: the startup check")
            val check = MutableMethod(stockCheck)
            check.holdStartupLinks()
            val code = check.implementation!!.instructions.toList()
            val registers = stockCheck.implementation!!.registerCount
            assertEquals("$version: the start's Intent is asked about",
                "$PRIVATE_LINKS_EXTENSION->holdStartupLink(Landroid/content/Intent;)Z", code[0].callee())
            assertEquals("$version: p1 is the Intent", registers - 1, (code[0] as RegisterRangeInstruction).startRegister)
            assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID, Opcode.NOP),
                code.subList(1, 5).map { it.opcode })
            val answer = (code[1] as OneRegisterInstruction).registerA
            assertEquals(answer, (code[2] as OneRegisterInstruction).registerA)
            assertEquals("$version: a no goes on into TikTok's own check", address(code, 4),
                address(code, 2) + (code[2] as OffsetInstruction).codeOffset)
            assertEquals(stockCheck.implementation!!.instructions.map { it.opcode.kind() },
                code.drop(5).map { it.opcode.kind() })

            val handOvers = listOf(
                Triple(LinkScreenCreateFingerprint, ON_LINK_SCREEN_CREATE, "onLinkScreenCreate(Landroid/app/Activity;)V" to 2),
                Triple(LinkScreenNewIntentFingerprint, ON_NEW_LINK, "onNewLink(Landroid/content/Intent;)V" to 1),
                Triple(MainNewIntentFingerprint, ON_NEW_LINK, "onNewLink(Landroid/content/Intent;)V" to 1),
            )
            for ((fingerprint, call, expected) in handOvers) {
                val (callee, fromEnd) = expected
                val stock = classes.only(fingerprint, "$version: $callee")
                val method = MutableMethod(stock)
                method.handLinksOverFirst(call)
                val patched = method.implementation!!.instructions.toList()
                assertEquals("$PRIVATE_LINKS_EXTENSION->$callee", patched[0].callee())
                assertEquals("$version: $callee gets ${if (fromEnd == 2) "the screen" else "the Intent"}",
                    stock.implementation!!.registerCount - fromEnd,
                    (patched[0] as RegisterRangeInstruction).startRegister)
                assertEquals(1, (patched[0] as RegisterRangeInstruction).registerCount)
                assertEquals(stock.implementation!!.instructions.map { it.opcode.kind() },
                    patched.drop(1).map { it.opcode.kind() })
            }
        }
    }

    private fun List<ClassDef>.only(fingerprint: Fingerprint, what: String): Method {
        val taken = flatMap { classDef -> classDef.methods.filter { fingerprint.takes(it, classDef) }.map { classDef.type to it } }
        assertEquals("$what: the fingerprint takes ${taken.map { "${it.first}->${it.second.name}" }}", 1, taken.size)
        return taken.single().second
    }

    private fun Instruction.callee(): String? = getReference<MethodReference>()?.let {
        "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}"
    }

    private fun address(code: List<Instruction>, index: Int) = code.take(index).sumOf { it.codeUnits }

    /** A widened goto reads as a goto. */
    private fun Opcode.kind() = when (this) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> this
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
        const val APP_LINK_HANDLER = "Lcom/ss/android/ugc/aweme/deeplink/AppLinkHandlerV2;"
    }
}
