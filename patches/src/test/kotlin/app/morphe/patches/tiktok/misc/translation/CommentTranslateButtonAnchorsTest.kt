/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.translation

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * What the translate button hooks (#85), held to each declared build: one class whose lazy value
 * reads [AUTO_TRANSLATION_KEY], with one enabled read and one answer to whether the header shows
 * the button on it, and one read and one write of the toggle's key on one class. The write tells
 * the extension what it is about to store right after TikTok reads the toggle to compare with
 * (#282), and every answer of the read goes through the extension, with TikTok's own instructions
 * left in their order.
 *
 * <p>That both gates ask the switch first and keep TikTok's code behind it is read back by
 * SwitchedReturnFixturesTest, with the real hook put on each build.
 */
class CommentTranslateButtonAnchorsTest {
    @Test
    fun `each declared build has the button's two gates and one toggle read and write`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val byType = HashMap<String, ClassDef>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    byType.putIfAbsent(classDef.type, classDef)
                }
            }
            val targets = findCommentTranslateButtonTargets(byType::get) { visit -> byType.values.forEach(visit) }

            assertEquals("$version: the two gates are on one class",
                targets.enabledRead.definingClass, targets.styleAnswer.definingClass)
            assertEquals("$version: the toggle's read and write are on one class",
                targets.stateRead.definingClass, targets.stateWrite.definingClass)
            assertNotEquals("$version: the gate and the toggle are different classes",
                targets.enabledRead.definingClass, targets.stateRead.definingClass)

            assertWriteReported(version, targets.stateWrite, targets.stateRead)
            assertReadPassedThrough(version, targets.stateRead)
        }
    }

    private fun assertWriteReported(version: String, write: Method, read: Method) {
        val before = write.implementation!!.instructions.toList()
        assertEquals("$version: the write opens with a read of the toggle to compare with",
            2, write.toggleWriteReportIndex(read))
        val hooked = MutableMethod(write)
        hooked.reportToggleWrite(read)
        val after = hooked.implementation!!.instructions.toList()
        assertEquals("$version: one instruction added to the write", before.size + 1, after.size)

        val call = after[2]
        assertEquals("$version: the write is reported after TikTok's comparison read (#282)",
            Opcode.INVOKE_STATIC_RANGE, call.opcode)
        call as RegisterRangeInstruction
        val firstParameter = hooked.implementation!!.registerCount - 2
        assertEquals("$version: hands over the value and the source as TikTok got them",
            firstParameter, call.startRegister)
        assertEquals(2, call.registerCount)
        val target = call.getReference<MethodReference>()!!
        assertEquals(COMMENT_TRANSLATE_BUTTON, target.definingClass)
        assertEquals("onToggleWritten", target.name)
        assertEquals("V", target.returnType)
        assertEquals(listOf("Ljava/lang/Boolean;", "Ljava/lang/Object;"), target.parameterTypes.map { it.toString() })
        assertEquals("$version: TikTok's own write keeps its order",
            before.map { it.opcode }, after.filterIndexed { index, _ -> index != 2 }.map { it.opcode })
    }

    @Test
    fun `the write is reported after it reads the toggle, and only then`() {
        val read = toggleRead()
        assertEquals(2, toggleWrite(opening = READS_TOGGLE).toggleWriteReportIndex(read))
        val hooked = toggleWrite(opening = READS_TOGGLE)
        hooked.checkToggleStateWrite(read)
        hooked.reportToggleWrite(read)
        val after = hooked.implementation!!.instructions.toList()
        assertEquals(Opcode.INVOKE_STATIC, after[0].opcode)
        assertEquals(Opcode.MOVE_RESULT, after[1].opcode)
        assertEquals("onToggleWritten", after[2].getReference<MethodReference>()!!.name)
        assertEquals("the value and the source, as TikTok got them",
            hooked.implementation!!.registerCount - 2, (after[2] as RegisterRangeInstruction).startRegister)

        refused("no read first") { toggleWrite().checkToggleStateWrite(read) }
        refused("a read of another method") {
            toggleWrite(opening = "invoke-static {}, $TOGGLE_OWNER->LJI()Z\nmove-result v1").checkToggleStateWrite(read)
        }
        refused("a read on another class") {
            toggleWrite(opening = "invoke-static {}, LX/0Else;->LIZLLL()Z\nmove-result v1").checkToggleStateWrite(read)
        }
        refused("the answer left unread") {
            toggleWrite(opening = "invoke-static {}, $TOGGLE_OWNER->LIZLLL()Z\nnop").checkToggleStateWrite(read)
        }
        refused("the answer over the value") {
            toggleWrite(opening = "invoke-static {}, $TOGGLE_OWNER->LIZLLL()Z\nmove-result p0").checkToggleStateWrite(read)
        }
        refused("hooking a write with no read") { toggleWrite().reportToggleWrite(read) }
    }

    private fun assertReadPassedThrough(version: String, read: Method) {
        val before = read.implementation!!.instructions.toList()
        val returns = before.count { it.opcode == Opcode.RETURN }
        assertTrue("$version: the toggle read returns nothing", returns > 0)
        val hooked = MutableMethod(read)
        hooked.sendToggleStateThroughExtension()
        val after = hooked.implementation!!.instructions.toList()
        assertEquals("$version: two instructions per return", before.size + 2 * returns, after.size)
        val added = mutableSetOf<Int>()
        after.forEachIndexed { index, instruction ->
            if (instruction.opcode != Opcode.RETURN) return@forEachIndexed
            val register = (instruction as OneRegisterInstruction).registerA
            val call = after[index - 2]
            assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals("$version: hands over the answer it returns",
                register, (call as RegisterRangeInstruction).startRegister)
            assertEquals(1, call.registerCount)
            val target = call.getReference<MethodReference>()!!
            assertEquals(COMMENT_TRANSLATE_BUTTON, target.definingClass)
            assertEquals("toggleOn", target.name)
            assertEquals("Z", target.returnType)
            assertEquals(listOf("Z"), target.parameterTypes.map { it.toString() })
            assertEquals(Opcode.MOVE_RESULT, after[index - 1].opcode)
            assertEquals("$version: the answer is moved back where it's returned from",
                register, (after[index - 1] as OneRegisterInstruction).registerA)
            added += index - 2
            added += index - 1
        }
        assertEquals(
            "$version: TikTok's own instructions keep their order",
            before.map { it.opcode },
            after.filterIndexed { index, _ -> index !in added }.map { it.opcode },
        )
    }

    @Test
    fun `the enabled read takes nothing and unwraps a Boolean from the lazy value`() {
        assertTrue(enabledRead().isAutoTranslationEnabledRead())
        assertFalse("unwraps a number", enabledRead(unwrap = NUMBER_UNWRAP).isAutoTranslationEnabledRead())
        assertFalse("reads no lazy value", enabledRead(readsLazy = false).isAutoTranslationEnabledRead())
        assertFalse("not static", enabledRead(static = false).isAutoTranslationEnabledRead())
        assertFalse("takes an argument", enabledRead(parameters = listOf("Z")).isAutoTranslationEnabledRead())
    }

    @Test
    fun `the style answer takes the author flag and asks the enabled read on its own class`() {
        val read = enabledRead()
        assertTrue(styleAnswer(read).isButtonStyleAnswer(read))
        assertFalse("asks some other gate", styleAnswer(read, asks = "LIZJ").isButtonStyleAnswer(read))
        assertFalse("asks a read on another class",
            styleAnswer(read, askOwner = "LX/0Other;").isButtonStyleAnswer(read))
        assertFalse("takes no flag", styleAnswer(read, parameters = emptyList()).isButtonStyleAnswer(read))
        assertFalse("takes something else", styleAnswer(read, parameters = listOf("I")).isButtonStyleAnswer(read))
    }

    @Test
    fun `only a static read and a static write of the key are the toggle`() {
        assertTrue(toggleRead().isToggleStateRead())
        assertFalse("another key", toggleRead(key = "key_comment_translation_on_by_click").isToggleStateRead())
        assertFalse("an instance method", toggleRead(static = false).isToggleStateRead())

        assertTrue(toggleWrite().isToggleStateWrite())
        assertFalse("another key", toggleWrite(key = "hide_caption").isToggleStateWrite())
        assertFalse("an instance method, like TikTok's change listener", toggleWrite(static = false).isToggleStateWrite())
        assertFalse("takes the value only",
            toggleWrite(parameters = listOf("Ljava/lang/Boolean;")).isToggleStateWrite())
        assertFalse("takes a primitive value",
            toggleWrite(parameters = listOf("Z", "Ljava/lang/Object;")).isToggleStateWrite())
        assertFalse("read and write shapes don't cross", toggleRead().isToggleStateWrite())
        assertFalse(toggleWrite().isToggleStateRead())
    }

    @Test
    fun `a second toggle read or a write on another class is refused`() {
        val gateType = "LX/0Gate;"
        val read = enabledRead(owner = gateType)
        val gate = classDef(gateType, gateInitializer(gateType), read, styleAnswer(read))
        fun search(vararg classes: ClassDef) {
            val byType = (listOf(gate) + classes).associateBy { it.type }
            findCommentTranslateButtonTargets(byType::get) { visit -> byType.values.forEach(visit) }
        }

        search(classDef(TOGGLE_OWNER, toggleRead(), toggleWrite()))
        refused("two reads") {
            search(classDef(TOGGLE_OWNER, toggleRead(), toggleRead(name = "LJI"), toggleWrite()))
        }
        refused("no write") { search(classDef(TOGGLE_OWNER, toggleRead())) }
        refused("the write elsewhere") {
            search(classDef(TOGGLE_OWNER, toggleRead()), classDef("LX/0Else;", toggleWrite(owner = "LX/0Else;")))
        }
        refused("two style answers") {
            val doubled = classDef(gateType, gateInitializer(gateType), read, styleAnswer(read),
                styleAnswer(read, name = "LIZLLL"))
            val byType = listOf(doubled, classDef(TOGGLE_OWNER, toggleRead(), toggleWrite())).associateBy { it.type }
            findCommentTranslateButtonTargets(byType::get) { visit -> byType.values.forEach(visit) }
        }
    }

    /**
     * The header's buttons hand TikTok's settings service the toggle with no source, which TikTok's
     * newer comment translation stores nowhere (#561). On each declared build there are two, on and
     * off, the service passes them to the toggle's write, and TikTok's source class can be built as
     * the tap the extension hands over instead.
     */
    @Test
    fun `each declared build's header buttons write the toggle with no source, and go over as a tap`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val byType = HashMap<String, ClassDef>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    byType.putIfAbsent(classDef.type, classDef)
                }
            }
            val targets = findCommentTranslateButtonTargets(byType::get) { visit -> byType.values.forEach(visit) }
            val writes = findHeaderToggleWrites(targets.stateWrite) { visit -> byType.values.forEach(visit) }
            assertEquals("$version: the header's on and off buttons", 2, writes.size)
            val handed = writes.map { write ->
                val before = write.method.implementation!!.instructions.toList().subList(0, write.index)
                before.last {
                    it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == write.valueRegister
                }.getReference<FieldReference>()?.let { "${it.definingClass}->${it.name}" }
            }
            assertEquals("$version: one turns translation on, the other off",
                setOf("Ljava/lang/Boolean;->TRUE", "Ljava/lang/Boolean;->FALSE"), handed.toSet())

            val sourceType = targets.stateWrite.parameterTypes[1].toString()
            val call = writes.first().method.implementation!!.instructions.toList()[writes.first().index]
                .getReference<MethodReference>()!!
            val serviceWrites = byType.values.filter { CAPTION_SETTINGS_SERVICE in it.interfaces }.flatMap { service ->
                service.methods.filter {
                    it.name == call.name && it.implementation != null &&
                        it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Boolean;", sourceType)
                }
            }
            assertEquals("$version: one service takes the header's write", 1, serviceWrites.size)
            assertTrue("$version: the service hands the header's write to the toggle's write",
                serviceWrites.single().implementation!!.instructions.any { instruction ->
                    instruction.getReference<MethodReference>()?.let {
                        it.definingClass == targets.stateWrite.definingClass && it.name == targets.stateWrite.name
                    } == true
                })

            val makers = byType.getValue(sourceType).methods.filter { maker ->
                val parameters = maker.parameterTypes.map(CharSequence::toString)
                maker.name == "<init>" && parameters.isNotEmpty() &&
                    byType[parameters[0]]?.fields?.any {
                        it.name == TAP_SOURCE && it.type == parameters[0] && AccessFlags.STATIC.isSet(it.accessFlags)
                    } == true &&
                    parameters.drop(1).all { it == "I" || it.startsWith("L") || it.startsWith("[") }
            }
            assertTrue("$version: $sourceType can be built as a tap on the toggle", makers.isNotEmpty())
            assertTrue("$version: the header's listeners may name $sourceType in const-class and check-cast",
                AccessFlags.PUBLIC.isSet(byType.getValue(sourceType).accessFlags))

            writes.forEach { assertSentAsATap(version, it) }
        }
    }

    /**
     * The hook ahead of the call puts the extension's source in the source register, and the
     * register is null again right after it for the rest of the method; every branch lands where
     * it did, so one aimed past the call skips the reset.
     */
    private fun assertSentAsATap(version: String, write: HeaderToggleWrite) {
        val stock = MutableMethod(write.method)
        val stockLandings = stock.landings()
        val stockOpcodes = stock.implementation!!.instructions.map { it.opcode }
        val hooked = MutableMethod(write.method)
        hooked.sendHeaderToggleWriteAsATap(write)
        val after = hooked.implementation!!.instructions.toList()
        val at = write.index
        val source = write.sourceRegister
        assertEquals("$version: five instructions added", stockOpcodes.size + 5, after.size)

        assertEquals(Opcode.CONST_CLASS, after[at].opcode)
        assertEquals(source, (after[at] as OneRegisterInstruction).registerA)
        assertEquals(write.sourceType, after[at].getReference<TypeReference>()!!.type)
        val ask = after[at + 1] as FiveRegisterInstruction
        assertEquals(Opcode.INVOKE_STATIC, after[at + 1].opcode)
        assertEquals("$version: hands over the source's class and the value",
            listOf(source, write.valueRegister), listOf(ask.registerC, ask.registerD))
        assertEquals(2, ask.registerCount)
        val target = after[at + 1].getReference<MethodReference>()!!
        assertEquals(COMMENT_TRANSLATE_BUTTON, target.definingClass)
        assertEquals("headerSource", target.name)
        assertEquals(listOf("Ljava/lang/Class;", "Ljava/lang/Boolean;"), target.parameterTypes.map { it.toString() })
        assertEquals("Ljava/lang/Object;", target.returnType)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, after[at + 2].opcode)
        assertEquals(source, (after[at + 2] as OneRegisterInstruction).registerA)
        assertEquals("$version: cast before TikTok takes it", Opcode.CHECK_CAST, after[at + 3].opcode)
        assertEquals(source, (after[at + 3] as OneRegisterInstruction).registerA)
        assertEquals(write.sourceType, after[at + 3].getReference<TypeReference>()!!.type)
        assertEquals("$version: TikTok's call, its registers as they were",
            Opcode.INVOKE_INTERFACE, after[at + 4].opcode)
        assertEquals(source, (after[at + 4] as FiveRegisterInstruction).registerE)
        assertEquals("$version: the register is null again after the call", Opcode.CONST_4, after[at + 5].opcode)
        assertEquals(source, (after[at + 5] as OneRegisterInstruction).registerA)
        assertEquals(0, (after[at + 5] as NarrowLiteralInstruction).narrowLiteral)

        val added = setOf(at, at + 1, at + 2, at + 3, at + 5)
        assertEquals("$version: TikTok's own instructions keep their order",
            stockOpcodes, after.filterIndexed { index, _ -> index !in added }.map { it.opcode })
        assertEquals("$version: every branch lands where it did, past the reset when past the call",
            stockLandings.map { if (it <= at) it else it + 5 }, hooked.landings())
        assertEquals("$version: ART's verifier takes the hooked method",
            emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(hooked))
    }

    /** Where each branch of the method lands, read now, since a builder's targets move with edits. */
    private fun MutableMethod.landings(): List<Int> =
        implementation!!.instructions.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }

    @Test
    fun `only a call from the header's page with a null source is the header's write`() {
        // One branch lands on the call and one past it, so both landings are checked after the hook.
        val tap = """
            const/4 v1, 0x0
            sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
            if-nez v4, :past
            if-eqz v2, :call
            sget-object v0, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;
            :call
            invoke-interface { v3, v0, v1 }, $CAPTION_SETTINGS_SERVICE->LJJIJIIJI(Ljava/lang/Boolean;$SOURCE)V
            :past
            move-object v0, v1
            return-void
        """
        val write = listenerWrites(tap).single()
        assertEquals(5, write.index)
        assertEquals(0, write.valueRegister)
        assertEquals(1, write.sourceRegister)
        assertEquals(SOURCE, write.sourceType)
        assertSentAsATap("a header button", write)

        assertTrue("a class without the header's page", listenerWrites(tap, withPage = false).isEmpty())
        assertTrue("a source of TikTok's own",
            listenerWrites(tap.replace("const/4 v1, 0x0", "new-instance v1, $SOURCE")).isEmpty())
        val setAgain = "sget-object v0, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;"
        assertTrue("a source register set again",
            listenerWrites(tap.replace(setAgain, "$setAgain\nmove-object v1, v3")).isEmpty())
        assertTrue("another source type", listenerWrites(tap.replace("$SOURCE)V", "LX/0Other;)V")).isEmpty())
        assertTrue("another service", listenerWrites(tap.replace(CAPTION_SETTINGS_SERVICE, "LX/0Service;")).isEmpty())
    }

    /** A header button's click: this in v2, TikTok's settings service in v3, whether it's on in v4. */
    private fun listenerWrites(body: String, withPage: Boolean = true): List<HeaderToggleWrite> {
        val click = method("LIZ", listOf(CAPTION_SETTINGS_SERVICE, "Z"), "V", 5, owner = LISTENER, static = false).apply {
            addInstructionsWithLabels(0, body)
        }
        val page = ImmutableField(LISTENER, "LLJJIJIL", COMMENT_HEADER_PAGE, AccessFlags.PUBLIC.value, null, null, null)
        val owner = ImmutableClassDef(
            LISTENER, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null,
            if (withPage) listOf(page) else null, listOf(click),
        )
        return click.headerToggleWrites(owner, SOURCE)
    }

    private fun refused(what: String, block: () -> Unit) {
        try {
            block()
            fail("$what was accepted")
        } catch (_: PatchException) {
        }
    }

    private fun gateInitializer(owner: String) = method("<clinit>", emptyList(), "V", 1, owner = owner).apply {
        addInstructionsWithLabels(
            0,
            """
                const-string v0, "$AUTO_TRANSLATION_KEY"
                return-void
            """,
        )
    }

    private fun enabledRead(
        owner: String = GATE_OWNER,
        unwrap: String = BOOLEAN_UNWRAP,
        readsLazy: Boolean = true,
        static: Boolean = true,
        parameters: List<String> = emptyList(),
    ) = method("LIZIZ", parameters, "Z", 2, owner = owner, static = static).apply {
        val value = if (readsLazy) {
            "invoke-interface { v0 }, LX/01v8;->getValue()Ljava/lang/Object;\nmove-result-object v0"
        } else {
            "const/4 v0, 0x0"
        }
        addInstructionsWithLabels(
            0,
            """
                sget-object v0, $owner->LIZ:LX/01v8;
                $value
                $unwrap
                return v0
            """,
        )
    }

    private fun styleAnswer(
        read: Method,
        asks: String = read.name,
        askOwner: String = read.definingClass,
        parameters: List<String> = listOf("Z"),
        name: String = "LIZ",
    ) = method(name, parameters, "Z", 3, owner = read.definingClass).apply {
        addInstructionsWithLabels(
            0,
            """
                invoke-static {}, $askOwner->$asks()Z
                move-result v0
                return v0
            """,
        )
    }

    private fun toggleRead(
        key: String = TOGGLE_STATE_KEY,
        static: Boolean = true,
        name: String = "LIZLLL",
    ) = method(name, emptyList(), "Z", 2, owner = TOGGLE_OWNER, static = static).apply {
        addInstructionsWithLabels(
            0,
            """
                const-string v0, "$key"
                const/4 v1, 0x0
                return v1
            """,
        )
    }

    private fun toggleWrite(
        key: String = TOGGLE_STATE_KEY,
        static: Boolean = true,
        parameters: List<String> = listOf("Ljava/lang/Boolean;", "LX/0oRP;"),
        owner: String = TOGGLE_OWNER,
        opening: String = "",
    ) = method("LJIIL", parameters, "V", 4, owner = owner, static = static).apply {
        addInstructionsWithLabels(
            0,
            """
                $opening
                const-string v0, "$key"
                return-void
            """,
        )
    }

    private fun method(
        name: String,
        parameters: List<String>,
        returnType: String,
        registers: Int,
        owner: String,
        static: Boolean = true,
    ) = MutableMethod(
        ImmutableMethod(
            owner,
            name,
            parameters.map { ImmutableMethodParameter(it, null, null) },
            returnType,
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0),
            null,
            null,
            ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    )

    private fun classDef(type: String, vararg methods: Method): ClassDef = ImmutableClassDef(
        type,
        AccessFlags.PUBLIC.value,
        "Ljava/lang/Object;",
        null,
        null,
        null,
        null,
        methods.toList(),
    )

    private companion object {
        const val GATE_OWNER = "LX/0Gate;"
        const val TOGGLE_OWNER = "LX/0Toggle;"
        const val LISTENER = "LX/0HeaderButton;"
        const val SOURCE = "LX/0Source;"

        /** What TikTok names a change made by tapping its Always translate comments toggle. */
        const val TAP_SOURCE = "CLICK_COMMENT_TRANSLATION_TOGGLE"
        const val READS_TOGGLE = "invoke-static {}, $TOGGLE_OWNER->LIZLLL()Z\nmove-result v1"
        const val BOOLEAN_UNWRAP =
            "check-cast v0, Ljava/lang/Boolean;\ninvoke-virtual { v0 }, Ljava/lang/Boolean;->booleanValue()Z\nmove-result v0"
        const val NUMBER_UNWRAP =
            "check-cast v0, Ljava/lang/Number;\ninvoke-virtual { v0 }, Ljava/lang/Number;->intValue()I\nmove-result v0"
    }
}
