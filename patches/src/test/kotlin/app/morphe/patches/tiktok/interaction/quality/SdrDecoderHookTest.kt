/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.quality

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Play SDR instead of HDR asks the decoder for SDR output (#575): on each declared build the
 * player engine's Java decoder setup, AJMediaCodec.configure, hands the MediaFormat it built to
 * the extension right before every call that configures a decoder with it, MediaCodec.configure
 * included. TikTok's own code is otherwise the stock code, and a branch onto a configure call
 * lands on its hook.
 */
class SdrDecoderHookTest {
    private val ask = "Lapp/morphe/extension/tiktok/playback/SdrPlayback;->decodeAsSdr(Landroid/media/MediaFormat;)V"
    private val mediaCodecConfigure =
        "Landroid/media/MediaCodec;->configure(Landroid/media/MediaFormat;Landroid/view/Surface;Landroid/media/MediaCrypto;I)V"

    @Test
    fun `each declared build hands the decoder's format to the extension before every configure call`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val setups = Fixtures.dexContainer(apk, Opcodes.getDefault()).let { container ->
                container.dexEntryNames.flatMap { entry ->
                    container.getEntry(entry)!!.dexFile.classes.flatMap { classDef ->
                        classDef.methods.filter { DecoderConfigureFingerprint.takes(it, classDef) }
                    }
                }
            }.distinctBy { it.toString() }
            assertEquals("$version: decoder setups", 1, setups.size)
            val stock = setups.single()
            val stockCode = stock.implementation!!.instructions.toList()
            val calls = decoderConfigureCalls(stock).sortedBy { it.first }
            assertTrue(
                "$version: MediaCodec.configure is among the calls",
                calls.any { (index, _) -> stockCode[index].reference() == mediaCodecConfigure },
            )
            val built = stockCode.filter {
                it.opcode == Opcode.NEW_INSTANCE && it.reference() == "Landroid/media/MediaFormat;"
            }.map { (it as OneRegisterInstruction).registerA }.toSet()
            for ((index, format) in calls) {
                assertTrue("$version: the call at $index hands over the format the setup built", format in built)
            }

            val method = MutableMethod(stock)
            val before = method.implementation!!.instructions.toList()
            val landings = before.filterIsInstance<BuilderOffsetInstruction>()
                .associateWith { before[it.target.location.index] }
            method.askDecodersForSdr()
            val code = method.implementation!!.instructions.toList()

            assertEquals("$version: one hook per call", stockCode.size + calls.size, code.size)
            calls.forEachIndexed { n, (index, format) ->
                val hook = code[index + n]
                assertEquals("$version: the hook before the call at $index", ask, hook.reference())
                val range = hook as RegisterRangeInstruction
                assertEquals(listOf(format, 1), listOf(range.startRegister, range.registerCount))
                assertEquals("$version: the call follows its hook", stockCode[index].reference(), code[index + n + 1].reference())
            }
            assertEquals(
                "$version: TikTok's own code is the stock code",
                stockCode.map { it.opcode.kind() },
                code.filter { it.reference() != ask }.map { it.opcode.kind() },
            )
            // The helper moves a configure call behind its hook as a copy, so a branch that
            // landed on one now lands on the hook, the copy right after it.
            for ((branch, landing) in landings) {
                val now = branch.target.location.index
                if (code[now] === landing) continue
                assertEquals("$version: a branch onto a configure call lands on its hook", ask, code[now].reference())
                assertEquals(landing.reference(), code[now + 1].reference())
                assertEquals(landing.opcode, code[now + 1].opcode)
            }
            assertEquals(
                "$version: the hook adds no register type trouble",
                BridgeTypeFlow.check(stock).map { it.message },
                BridgeTypeFlow.check(method).map { it.message },
            )
        }
    }

    @Test
    fun `a decoder setup that configures nothing stops the patch`() {
        val nothing = ImmutableMethod(
            "Lcom/ss/ttm/player/AJMediaCodec;",
            "configure",
            null,
            "I",
            AccessFlags.PUBLIC.value,
            null,
            null,
            ImmutableMethodImplementation(
                1,
                listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN, 0)),
                null,
                null,
            ),
        )
        assertTrue(decoderConfigureCalls(nothing).isEmpty())
        assertThrows(PatchException::class.java) { MutableMethod(nothing).askDecodersForSdr() }
    }

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this
}
