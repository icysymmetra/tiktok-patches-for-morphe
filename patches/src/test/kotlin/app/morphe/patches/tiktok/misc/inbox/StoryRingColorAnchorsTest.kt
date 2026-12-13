/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RING = "Lapp/morphe/extension/tiktok/inbox/StoryRingColor;"

/**
 * Story ring color (#449), held to each declared build. TikTok's story colors are built once in
 * the method that logs "color json: ", and the ring is the first color the holder takes; every
 * color is a theme attribute, read by a resolver beside the method that makes the ring's gradient.
 */
class StoryRingColorAnchorsTest {
    private class Found(val colors: List<Method>, val resolvers: List<Method>)

    private fun found(apk: java.io.File): Found {
        val colors = ArrayList<Method>()
        val resolvers = ArrayList<Method>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                for (method in classDef.methods) {
                    if (method.returnType == "I" && method.parameterTypes.size == 2 &&
                        StoryColorResolveFingerprint.takes(method, classDef)
                    ) {
                        resolvers += method
                    }
                    val loadsLog = method.implementation?.instructions?.any {
                        it.opcode == Opcode.CONST_STRING && it.getReference<StringReference>()?.string == "color json: "
                    } == true
                    if (loadsLog && StoryRingColorsFingerprint.takes(method, classDef)) colors += method
                }
            }
        }
        return Found(colors, resolvers)
    }

    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    private fun opcodes(instructions: List<Instruction>) = instructions.filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) }

    @Test
    fun `each declared build has one story colors build and one resolver that reads theme attributes`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = found(apk)
            assertEquals("$version: story colors builds ${found.colors.map { "${it.definingClass}->${it.name}" }}", 1, found.colors.size)
            assertEquals("$version: resolvers ${found.resolvers.map { "${it.definingClass}->${it.name}" }}", 1, found.resolvers.size)

            val colors = found.colors.single()
            val build = colors.implementation!!.instructions.elementAt(storyColorsBuild(colors)!!) as FiveRegisterInstruction
            val holder = build.getReference<MethodReference>()!!
            assertEquals(
                "$version: the holder takes four story colors, the ring first",
                List(4) { STORY_COLOR_CONFIG },
                holder.parameterTypes.map(CharSequence::toString),
            )
            assertEquals(5, build.registerCount)

            val resolver = found.resolvers.single()
            assertTrue(AccessFlags.STATIC.isSet(resolver.accessFlags))
            assertTrue(
                "$version: the resolver reads its value as a theme attribute",
                resolver.implementation!!.instructions.any { instruction ->
                    instruction.opcode == Opcode.INVOKE_STATIC && instruction.getReference<MethodReference>()?.let {
                        it.parameterTypes.map(CharSequence::toString) == listOf("I", "Landroid/content/Context;") &&
                            it.returnType == "Ljava/lang/Integer;"
                    } == true
                },
            )
        }
    }

    @Test
    fun `the ring goes through the extension right before the holder is built and every path to the build lands on the call`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val native = found(apk).colors.single()
            val index = storyColorsBuild(native)!!
            val ring = (native.implementation!!.instructions.elementAt(index) as FiveRegisterInstruction).registerD
            val stock = native.implementation!!.instructions.toList()

            val patched = MutableMethod(native)
            val landings = patched.implementation!!.instructions.filter {
                (it as? BuilderOffsetInstruction)?.target?.location?.index == index
            }
            assertTrue("$version: TikTok jumps onto the build from its other color paths", landings.isNotEmpty())
            patched.recolorStoryRing("Hide inbox items")
            val after = patched.implementation!!.instructions.toList()

            val call = after[index]
            assertEquals(Opcode.INVOKE_STATIC, call.opcode)
            val target = call.getReference<MethodReference>()!!
            assertEquals(RING, target.definingClass)
            assertEquals("ringColor", target.name)
            assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("Ljava/lang/Object;", target.returnType)
            assertEquals(1, (call as FiveRegisterInstruction).registerCount)
            assertEquals("$version: the ring's register goes over", ring, call.registerC)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[index + 1].opcode)
            assertEquals(ring, (after[index + 1] as OneRegisterInstruction).registerA)
            assertEquals(Opcode.CHECK_CAST, after[index + 2].opcode)
            assertEquals(ring, (after[index + 2] as OneRegisterInstruction).registerA)
            assertEquals(STORY_COLOR_CONFIG, after[index + 2].getReference<TypeReference>()!!.type)
            assertEquals(Opcode.INVOKE_DIRECT, after[index + 3].opcode)
            for (landing in landings) {
                assertEquals(
                    "$version: a path to the build now lands on the call",
                    index,
                    (landing as BuilderOffsetInstruction).target.location.index,
                )
            }
            assertEquals(
                opcodes(stock),
                opcodes(after.subList(0, index) + after.subList(index + 3, after.size)),
            )
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched))
        }
    }

    @Test
    fun `the resolver hands back the extension's own colors and reads everything else as before`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val native = found(apk).resolvers.single()
            val stock = native.implementation!!.instructions.toList()
            val value = native.implementation!!.registerCount - 1

            val patched = MutableMethod(native).apply { passOwnRingColors("Hide inbox items") }
            val after = patched.implementation!!.instructions.toList()

            val ask = after[0] as FiveRegisterInstruction
            val target = after[0].getReference<MethodReference>()!!
            assertEquals(RING, target.definingClass)
            assertEquals("ownColor", target.name)
            assertEquals(listOf("Ljava/lang/Integer;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("Z", target.returnType)
            assertEquals("$version: the value goes over", value, ask.registerC)
            assertEquals(Opcode.MOVE_RESULT, after[1].opcode)
            assertEquals(Opcode.IF_EQZ, after[2].opcode)
            assertEquals("$version: a theme attribute goes to TikTok's own reading", 6, (after[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals(Opcode.INVOKE_VIRTUAL, after[3].opcode)
            assertEquals("intValue", after[3].getReference<MethodReference>()!!.name)
            assertEquals(value, (after[3] as FiveRegisterInstruction).registerC)
            assertEquals(Opcode.MOVE_RESULT, after[4].opcode)
            assertEquals(Opcode.RETURN, after[5].opcode)
            assertEquals((after[4] as OneRegisterInstruction).registerA, (after[5] as OneRegisterInstruction).registerA)
            assertFalse("$version: the answer never lands on the value", (after[4] as OneRegisterInstruction).registerA == value)
            assertEquals(opcodes(stock), opcodes(after.drop(6)))
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched))
        }
    }
}
