/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val QUICK_COMMENT_GUARD_SIZE = 6
private const val QUICK_COMMENT_TEST_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;"

/**
 * What Hide the quick comment bar hooks (#576), held to each declared build: the "Comment..." bar
 * with one-tap emoji under friends' videos. Every feed cell trigger answers one abstract question
 * of its base before TikTok mounts its component, and the bar's three triggers each answer false
 * with the switch on, before any of their own code runs.
 */
class QuickCommentBarAnchorsTest {
    @Test
    fun `each declared build has the base's one question and every quick comment trigger answers it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = triggerClasses(apk)
            val question = mountQuestionName(found.getValue(CELL_TRIGGER))
            assertNotNull("$version: the trigger base has no one mount question", question)
            // The required trigger also forwards to the question from a method of the same shape.
            val sameShape = found.getValue(QUICK_COMMENT_TRIGGER).methods.filter {
                it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == listOf(QUICK_COMMENT_TEST_PARAMS)
            }
            assertTrue("$version: ${sameShape.map { it.name }}", sameShape.size >= 2)
            for (type in listOf(QUICK_COMMENT_TRIGGER) + QUICK_COMMENT_OTHER_TRIGGERS) {
                val classDef = found[type]
                assertNotNull("$version: $type is gone", classDef)
                assertEquals("$version: $type", CELL_TRIGGER, classDef!!.superclass)
                assertNotNull("$version: $type doesn't answer $question", classDef.methods.mountAnswer(question!!))
            }
            val hooked = resolveQuickCommentBar("Hide video overlays", found.getValue(CELL_TRIGGER)) { type ->
                found[type]?.methods?.map(::MutableMethod)
            }
            assertEquals(3, hooked.size)
            assertTrue(hooked.all { it.name == question })
        }
    }

    @Test
    fun `with the switch on each trigger answers false first, and the rest stays`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = triggerClasses(apk)
            val hooked = resolveQuickCommentBar("Hide video overlays", found.getValue(CELL_TRIGGER)) { type ->
                found[type]?.methods?.map(::MutableMethod)
            }
            val stock = hooked.map { method -> method.implementation!!.instructions.map { it.opcode } }
            hooked.dropQuickCommentBar("Hide video overlays")
            hooked.forEachIndexed { index, method ->
                val after = method.implementation!!.instructions.toList()
                val target = after[0].getReference<MethodReference>()!!
                assertEquals("$version: ${method.definingClass} asks the switch first", Opcode.INVOKE_STATIC, after[0].opcode)
                assertEquals(QUICK_COMMENT_BAR_SWITCH, "${target.definingClass}->${target.name}()${target.returnType}")
                assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN, Opcode.NOP),
                    after.subList(1, QUICK_COMMENT_GUARD_SIZE).map { it.opcode })
                assertEquals((after[1] as OneRegisterInstruction).registerA, (after[2] as OneRegisterInstruction).registerA)
                assertEquals(QUICK_COMMENT_GUARD_SIZE - 1, (after[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$version: the answer is false", 0, (after[3] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals((after[3] as OneRegisterInstruction).registerA, (after[4] as OneRegisterInstruction).registerA)
                assertEquals(stock[index].filter { it != Opcode.NOP }, after.drop(QUICK_COMMENT_GUARD_SIZE).map { it.opcode }.filter { it != Opcode.NOP })
            }
        }
    }

    @Test
    fun `a base with no one question, or a trigger that no longer answers it, stops the patch`() {
        val abstractQuestion = question("Dr", AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value)
        val base = ImmutableClassDef(CELL_TRIGGER, AccessFlags.ABSTRACT.value, "Ljava/lang/Object;", null, null, null, null,
            listOf(abstractQuestion))
        assertEquals("Dr", mountQuestionName(base))
        val twoQuestions = ImmutableClassDef(CELL_TRIGGER, AccessFlags.ABSTRACT.value, "Ljava/lang/Object;", null, null, null, null,
            listOf(abstractQuestion, question("Er", AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value)))
        assertNull(mountQuestionName(twoQuestions))
        assertThrows(PatchException::class.java) { resolveQuickCommentBar("Hide video overlays", twoQuestions) { null } }
        // The required trigger renamed its answer: nothing to hook.
        assertThrows(PatchException::class.java) {
            resolveQuickCommentBar("Hide video overlays", base) { type ->
                if (type == QUICK_COMMENT_TRIGGER) listOf(MutableMethod(question("Fr", AccessFlags.PUBLIC.value))) else null
            }
        }
    }

    private fun question(name: String, flags: Int) = ImmutableMethod(
        CELL_TRIGGER, name, listOf(ImmutableMethodParameter(QUICK_COMMENT_TEST_PARAMS, null, null)), "Z", flags, null, null, null,
    )

    /** The base and the three triggers of one build, walked once and never held. */
    private fun triggerClasses(apk: File): Map<String, ClassDef> {
        val types = setOf(CELL_TRIGGER, QUICK_COMMENT_TRIGGER) + QUICK_COMMENT_OTHER_TRIGGERS
        val found = mutableMapOf<String, ClassDef>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                if (classDef.type in types) found[classDef.type] = classDef
            }
        }
        return found
    }
}
