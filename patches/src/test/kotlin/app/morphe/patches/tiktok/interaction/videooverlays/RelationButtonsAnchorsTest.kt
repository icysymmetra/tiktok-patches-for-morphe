/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val STANDARD_RELATION_ASSEM = "Lcom/ss/android/ugc/aweme/feed/assem/relationbtn/FeedRelationStandardButtonAssem;"
private const val RELATION_VIEW_MODEL = "Lcom/ss/android/ugc/aweme/feed/assem/relationbtn/VideoRelationBtnVM;"
private const val RELATION_GUARD_SIZE = 6
private const val EARLY_FEEDBACK_ASSEM = "Lcom/ss/android/ugc/aweme/feed/assem/earlyfeedback/EarlyFeedbackButtonAssem;"
private const val EARLY_FEEDBACK_STANDARD_ASSEM = "Lcom/ss/android/ugc/aweme/feed/assem/earlyfeedback/EarlyFeedbackStandardButtonAssem;"

/**
 * What Hide surveys hooks for the relation buttons (#439), held to each declared build: the
 * Not interested, Interested and Follow buttons TikTok mounts in a feed video's bottom button
 * container. The trigger reads which kind of button a video gets through one static reader, and a
 * check beside it answers for a kind TikTok kept; every route that mounts the buttons asks one of
 * the two, so both answer "none" with the switch on.
 */
class RelationButtonsAnchorsTest {
    @Test
    fun `each declared build has one trigger, its reader and one check beside it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = relationClasses(apk)
            val trigger = found.getValue(RELATION_BUTTON_TRIGGER)
            val questions = trigger.methods.filter { RelationButtonTriggerFingerprint.takes(it, trigger) }
            assertEquals("$version: the fingerprint took ${questions.map { it.name }}", 1, questions.size)
            val reader = relationKindReader(questions.single().implementation!!.instructions.toList())
            assertNotNull("$version: the trigger's question no longer reads the kind", reader)
            val holder = relationClasses(apk, setOf(reader!!.definingClass)).getValue(reader.definingClass)
            val read = holder.methods.single { isRelationKindReader(it, reader) }
            assertTrue("$version: the reader is static", AccessFlags.STATIC.isSet(read.accessFlags))
            assertTrue("$version: the reader answers null for no button",
                read.implementation!!.instructions.any { it.opcode == Opcode.RETURN_OBJECT })
            assertEquals("$version: one check beside the reader", 1, holder.methods.count { isRelationShownCheck(it, reader) })

            val hooks = resolveRelationButtons("Hide video overlays", questions.single()) { type ->
                relationClasses(apk, setOf(type))[type]?.methods?.map(::MutableMethod)
            }
            assertEquals(reader.name, hooks.reader.name)
            assertEquals(listOf("Lcom/ss/android/ugc/aweme/feed/model/Aweme;", "Ljava/lang/Integer;"),
                hooks.check.parameterTypes.map(CharSequence::toString))
        }
    }

    @Test
    fun `every route that mounts the buttons asks the reader or the check`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = relationClasses(apk)
            val trigger = found.getValue(RELATION_BUTTON_TRIGGER)
            val reader = relationKindReader(trigger.methods.single { RelationButtonTriggerFingerprint.takes(it, trigger) }
                .implementation!!.instructions.toList())!!
            val check = relationClasses(apk, setOf(reader.definingClass)).getValue(reader.definingClass)
                .methods.single { isRelationShownCheck(it, reader) }
            // The standardized button takes itself down on the check's false; the view model reads both.
            for (route in listOf(STANDARD_RELATION_ASSEM, RELATION_VIEW_MODEL)) {
                val asks = found.getValue(route).methods.any { method ->
                    method.implementation?.instructions?.any { instruction ->
                        instruction.getReference<MethodReference>()?.let { call ->
                            call.definingClass == reader.definingClass && (call.name == reader.name || call.name == check.name)
                        } == true
                    } == true
                }
                assertTrue("$version: $route mounts the buttons without asking", asks)
            }
        }
    }

    @Test
    fun `with the switch on the reader answers null and the check false, and the rest stays`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val trigger = relationClasses(apk).getValue(RELATION_BUTTON_TRIGGER)
            val question = trigger.methods.single { RelationButtonTriggerFingerprint.takes(it, trigger) }
            val stock = mutableMapOf<String, Method>()
            val hooks = resolveRelationButtons("Hide video overlays", question) { type ->
                relationClasses(apk, setOf(type))[type]?.methods?.map { stock[it.name + it.parameterTypes] = it; MutableMethod(it) }
            }
            val readerStock = stock.getValue(hooks.reader.name + hooks.reader.parameterTypes)
            val checkStock = stock.getValue(hooks.check.name + hooks.check.parameterTypes)
            hooks.dropRelationButtons("Hide video overlays")

            val reader = hooks.reader.implementation!!.instructions.toList()
            assertGuarded(version, reader, Opcode.RETURN_OBJECT)
            assertKept(readerStock, reader)
            val check = hooks.check.implementation!!.instructions.toList()
            assertGuarded(version, check, Opcode.RETURN)
            assertKept(checkStock, check)
        }
    }

    /**
     * kamik-hub's pills on 0.86.0: the onboarding survey's Not interested and Interested, mounted
     * by the early feedback trigger. It picks one of its two assems, so its answer covers both.
     */
    @Test
    fun `the early feedback trigger answers false first with the switch on, and the rest stays`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = relationClasses(apk, setOf(CELL_TRIGGER, EARLY_FEEDBACK_TRIGGER))
            val trigger = found.getValue(EARLY_FEEDBACK_TRIGGER)
            assertEquals("$version: the trigger moved off the cell trigger base", CELL_TRIGGER, trigger.superclass)
            val picks = trigger.methods.flatMap { method ->
                method.implementation?.instructions?.mapNotNull { it.getReference<TypeReference>()?.type } ?: emptyList()
            }
            assertTrue("$version: the trigger no longer picks the pill assems",
                EARLY_FEEDBACK_ASSEM in picks && EARLY_FEEDBACK_STANDARD_ASSEM in picks)
            val question = mountQuestionName(found.getValue(CELL_TRIGGER))!!
            val stock = trigger.methods.mountAnswer(question)
            assertNotNull("$version: the trigger doesn't answer $question", stock)
            val hooked = resolveEarlyFeedbackButtons("Hide video overlays", found.getValue(CELL_TRIGGER)) { type ->
                found[type]?.methods?.map(::MutableMethod)
            }
            assertEquals(question, hooked.name)
            hooked.dropEarlyFeedbackButtons("Hide video overlays")
            val after = hooked.implementation!!.instructions.toList()
            assertGuarded(version, after, Opcode.RETURN, EARLY_FEEDBACK_SWITCH)
            assertKept(stock!!, after)
        }
        assertThrows(PatchException::class.java) {
            resolveEarlyFeedbackButtons("Hide video overlays", relationBase()) { null }
        }
    }

    @Test
    fun `a trigger that no longer reads the kind stops the patch`() {
        val moved = ImmutableMethod(
            RELATION_BUTTON_TRIGGER, "Dr",
            listOf(ImmutableMethodParameter("Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;", null, null)), "Z",
            AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, null, null,
            ImmutableMethodImplementation(
                3,
                listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN, 0)),
                null, null,
            ),
        )
        assertNull(relationKindReader(moved.implementation!!.instructions.toList()))
        assertThrows(PatchException::class.java) {
            resolveRelationButtons("Hide video overlays", moved) { emptyList() }
        }
    }

    /** A cell trigger base with its one abstract question, for the refusal case. */
    private fun relationBase() = ImmutableClassDef(
        CELL_TRIGGER, AccessFlags.ABSTRACT.value, "Ljava/lang/Object;", null, null, null, null,
        listOf(ImmutableMethod(CELL_TRIGGER, "Dr",
            listOf(ImmutableMethodParameter("Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;", null, null)), "Z",
            AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value, null, null, null)),
    )

    private fun assertGuarded(
        version: String,
        after: List<Instruction>,
        returns: Opcode,
        switch: String = RELATION_BUTTONS_SWITCH,
    ) {
        val target = after[0].getReference<MethodReference>()!!
        assertEquals("$version: the switch is asked first", Opcode.INVOKE_STATIC, after[0].opcode)
        assertEquals(switch,"${target.definingClass}->${target.name}()${target.returnType}")
        assertEquals(0, target.parameterTypes.size)
        assertEquals("$version: a yes leaves with none, a no falls through",
            listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, returns, Opcode.NOP),
            after.subList(1, RELATION_GUARD_SIZE).map { it.opcode })
        assertEquals("$version: the branch tests the answer",
            (after[1] as OneRegisterInstruction).registerA, (after[2] as OneRegisterInstruction).registerA)
        assertEquals("$version: a no skips to TikTok's own code", RELATION_GUARD_SIZE - 1, (after[2] as BuilderOffsetInstruction).target.location.index)
        assertEquals("$version: the answer is null or false", 0, (after[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals((after[3] as OneRegisterInstruction).registerA, (after[4] as OneRegisterInstruction).registerA)
    }

    private fun assertKept(stock: Method, after: List<Instruction>) {
        assertEquals(stock.implementation!!.instructions.map { it.opcode }.filter { it != Opcode.NOP },
            after.drop(RELATION_GUARD_SIZE).map { it.opcode }.filter { it != Opcode.NOP })
    }

    /** The named classes of one build, walked once and never held (the dex has millions of methods). */
    private fun relationClasses(
        apk: File,
        types: Set<String> = setOf(RELATION_BUTTON_TRIGGER, STANDARD_RELATION_ASSEM, RELATION_VIEW_MODEL),
    ): Map<String, ClassDef> {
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
