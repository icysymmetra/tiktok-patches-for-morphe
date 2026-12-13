/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.originalaudio

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The auto dubbing stubs (#463) filled in the extension the build compiled. d8 gives a stub whose
 * parameters go unused no register past them, so a filled body has no scratch register of its own:
 * the setter's hook once loaded the caption service into v0, which was the switch's answer, and
 * every call stored MANUALLY_ON. OriginalAudioAnchorsTest fills a stand-in of this shape on each
 * declared build; this holds the real extension to it.
 */
class OriginalAudioStubsTest {
    @Test
    fun `the setter hands TikTok the switch's answer it was given`() {
        val extension = MutableClass(builtOriginalAudio())
        extension.fillAutoDubbingStubs(STATE_READ, SERVICE_GETTER, SETTER)

        val setStub = extension.methods.single { it.name == "setTikTokDubbing" }
        val code = setStub.implementation!!.instructions.toList()
        val callAt = code.indexOfFirst { instruction ->
            instruction.opcode == Opcode.INVOKE_INTERFACE &&
                instruction.getReference<MethodReference>()?.let {
                    it.definingClass == CAPTION_KEVA_SERVICE && it.name == SETTER
                } == true
        }
        assertTrue("the stub calls TikTok's setter", callAt >= 0)
        val call = code[callAt] as FiveRegisterInstruction
        val answer = setStub.implementation!!.registerCount - 1
        assertEquals("the setter's flag is the switch's answer", answer, call.registerD)
        val written = code.take(callAt).filter { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == answer }
        assertEquals("nothing before the call writes the switch's answer", emptyList<Any>(), written.map { it.opcode })
        assertEquals("the service it was handed", answer - 1, call.registerC)
        assertEquals(listOf("Ljava/lang/Object;", "Z"), setStub.parameterTypes.map(Any::toString))
        assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(setStub))

        val serviceStub = extension.methods.single { it.name == "tiktokCaptionService" }
        val serviceCode = serviceStub.implementation!!.instructions.toList()
        assertEquals(
            listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
            serviceCode.take(3).map { it.opcode },
        )
        assertEquals(SERVICE_GETTER.name, serviceCode[0].getReference<MethodReference>()!!.name)
        assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(serviceStub))

        val stateStub = extension.methods.single { it.name == "tiktokDubbingState" }
        assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(stateStub))
    }

    @Test
    fun `each stub has no register past its parameters, as the anchors test's stand-in has`() {
        val extension = builtOriginalAudio()
        for (name in listOf("tiktokDubbingState", "tiktokCaptionService", "setTikTokDubbing")) {
            val stub = extension.methods.single { it.name == name }
            val parameterRegisters = stub.parameterTypes.sumOf { if (it.toString() in setOf("J", "D")) 2 else 1 }
            assertEquals("$name's registers", maxOf(1, parameterRegisters), stub.implementation!!.registerCount)
        }
    }

    /** OriginalAudio as the build compiled it, from the extension on the test classpath. */
    private fun builtOriginalAudio(): ClassDef {
        val stream = javaClass.getResourceAsStream("/extensions/tiktok.mpe")
        assertTrue("no built extension on the test classpath", stream != null)
        val dex = File.createTempFile("tiktok-extension", ".dex").apply { deleteOnExit() }
        stream!!.use { input -> dex.outputStream().use { input.copyTo(it) } }
        val container = Fixtures.dexContainer(dex, Opcodes.getDefault())
        return container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }.singleOrNull { it.type == ORIGINAL_AUDIO }
            ?: error("the built extension has no $ORIGINAL_AUDIO")
    }

    private companion object {
        // TikTok 48.1.3's names, which OriginalAudioAnchorsTest finds on each declared build.
        val STATE_READ = ImmutableMethod(
            "LX/05GN;", "LIZIZ", emptyList(), "LX/05HV;", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, null,
        )
        val SERVICE_GETTER = ImmutableMethod(
            "LX/05IK;", "LIZ", emptyList(), CAPTION_KEVA_SERVICE, AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, null,
        )
        const val SETTER = "LJIILL"
    }
}
