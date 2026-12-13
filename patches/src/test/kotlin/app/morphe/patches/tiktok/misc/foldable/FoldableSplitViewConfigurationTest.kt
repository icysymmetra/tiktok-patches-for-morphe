/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.foldable

import app.morphe.Fixtures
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
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21s
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction23x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

private const val FEED_ACTIVITY = "Lcom/ss/android/ugc/aweme/main/MainActivity;"
private const val EXTENSION = "Lapp/morphe/extension/tiktok/foldable/FoldableSplitView;"
private const val MARGINS = "Landroid/view/ViewGroup\$MarginLayoutParams;"

/** The feed activity's configuration change reaches the split view first (issue #26). */
class FoldableSplitViewConfigurationTest {
    @Test
    fun `each declared build's feed activity hands its configuration change to the split view`() {
        Fixtures.forEachDeclared { apk ->
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = HashMap<String, ClassDef>()
            container.dexEntryNames.forEach { entry ->
                container.getEntry(entry)!!.dexFile.classes.forEach { classes.putIfAbsent(it.type, it) }
            }

            val method = configurationChangeOf(FEED_ACTIVITY) { classes[it] }
            assertNotNull("nothing between the feed activity and Activity takes configuration changes", method)
            val chain = generateSequence(FEED_ACTIVITY) { classes[it]?.superclass }.toList()
            assertTrue("${method!!.definingClass} is not above the feed activity", method.definingClass in chain)

            val mutable = MutableMethod(method)
            val body = mutable.implementation!!.instructions.map { it.opcode }
            mutable.handConfigurationChangesToSplitView()
            assertHandsOverFirst(mutable, body)
        }
    }

    @Test
    fun `the walk takes the nearest override that runs and skips what cannot take the change`() {
        val classes = mapOf(
            classOf("LX/Feed;", "LX/Static;"),
            classOf("LX/Static;", "LX/Abstract;", change(static = true)),
            classOf("LX/Abstract;", "LX/Base;", change(implemented = false)),
            classOf("LX/Base;", "Landroid/app/Activity;", change()),
        )
        val found = configurationChangeOf("LX/Feed;") { classes[it] }
        assertEquals("LX/Base;", found?.definingClass)

        val mutable = MutableMethod(found!!)
        val body = mutable.implementation!!.instructions.map { it.opcode }
        mutable.handConfigurationChangesToSplitView()
        assertHandsOverFirst(mutable, body)
    }

    @Test
    fun `a chain that leaves the app before any override finds nothing`() {
        val classes = mapOf(classOf("LX/Feed;", "Landroid/app/Activity;"))
        assertNull(configurationChangeOf("LX/Feed;") { classes[it] })
        // A damaged chain that loops ends too.
        val looped = mapOf(classOf("LX/A;", "LX/B;"), classOf("LX/B;", "LX/A;"))
        assertNull(configurationChangeOf("LX/A;") { looped[it] })
    }

    /** TikTok's server sends 1 there, and the feed then registers its container only on a tablet. */
    @Test
    fun `each declared build's feed hands its server value to the split view before registering its container`() {
        Fixtures.forEachDeclared { apk ->
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val found = mutableListOf<Method>()
            container.dexEntryNames.forEach { entry ->
                container.getEntry(entry)!!.dexFile.classes.forEach { classDef ->
                    classDef.methods.filterTo(found) { it.matchesFeedSplitContainer() }
                }
            }
            assertEquals("methods that look like the feed's split container builder", 1, found.size)

            val mutable = MutableMethod(found.single())
            val read = mutable.splitContainerInitRead()
            val value = mutable.implementation!!.instructions.elementAt(read).let { (it as OneRegisterInstruction).registerA }
            val body = mutable.implementation!!.instructions.map { it.opcode }
            mutable.registerSplitContainerOnWideWindows(read)

            val instructions = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed more than the read",
                body.take(read + 1) + listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_WIDE) + body.drop(read + 1),
                instructions.map { it.opcode })
            val call = instructions[read + 1] as RegisterRangeInstruction
            assertEquals("the call does not take the value just read", value, call.startRegister)
            assertEquals(2, call.registerCount)
            val target = call.getReference<MethodReference>()!!
            assertEquals(EXTENSION, target.definingClass)
            assertEquals("splitContainerInit", target.name)
            assertEquals(listOf("J"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("J", target.returnType)
            assertEquals("the answer does not replace the value TikTok compares", value,
                (instructions[read + 2] as OneRegisterInstruction).registerA)
        }
    }

    @Test
    fun `anything but one read of the server value ahead of the registration fails the patch`() {
        val good = feedBuilder(read(6) + minusOne(1) + compare(6, 1) + registration())
        assertEquals(0, good.splitContainerInitRead())

        val shapes = mapOf(
            "no read" to feedBuilder(registration()),
            "two reads" to feedBuilder(read(6) + minusOne(1) + compare(6, 1) + read(4) + minusOne(2) + compare(4, 2) + registration()),
            "a compare of other registers" to feedBuilder(read(6) + minusOne(1) + compare(4, 1) + registration()),
            "a compare with another value" to feedBuilder(read(6) + listOf(ImmutableInstruction21s(Opcode.CONST_WIDE_16, 1, 0)) + compare(6, 1) + registration()),
            "the read after the registration" to feedBuilder(registration() + read(6) + minusOne(1) + compare(6, 1)),
        )
        shapes.forEach { (shape, method) ->
            try {
                method.splitContainerInitRead()
                fail("$shape was taken for the server value's read")
            } catch (expected: PatchException) {
            }
        }
    }

    @Test
    fun `the patch hands the configuration change over`() {
        val root = File("src/main/kotlin").takeIf { it.isDirectory } ?: File("patches/src/main/kotlin")
        val source = File(root, "app/morphe/patches/tiktok/misc/foldable/FoldableSplitViewPatch.kt").readText()
        val execute = source.indexOf("execute {", source.indexOf("val foldableSplitViewPatch"))
        assertTrue("the patch has no execute block", execute >= 0)
        assertTrue("the patch no longer hands the feed activity's configuration change over",
            source.indexOf(".handConfigurationChangesToSplitView()", execute) > execute)
        assertTrue("the configuration change is no longer found before anything is written",
            source.indexOf("configurationChangeOf(FEED_ACTIVITY)", execute) in execute until
                source.indexOf(".addInstructions(", execute))
        assertTrue("the feed's server value is no longer found before anything is written",
            source.indexOf(".splitContainerInitRead()", execute) in execute until
                source.indexOf(".addInstructions(", execute))
        assertTrue("the patch no longer hands the feed's server value over",
            source.indexOf(".registerSplitContainerOnWideWindows(", execute) > execute)
        // Comment panel width and side (#589) are found before anything is written, too.
        listOf("SplitPanelWidthFingerprint.method", "SplitControllerFingerprint.method").forEach { lookup ->
            assertTrue("$lookup is no longer found before anything is written",
                source.indexOf(lookup, execute) in execute until source.indexOf(".addInstructions(", execute))
        }
        assertTrue(source.indexOf(".routeSplitPanelWidth()", execute) > execute)
        assertTrue(source.indexOf(".placeSplitPanel()", execute) > execute)
    }

    @Suppress("PrivatePropertyName")
    private val PLACE_PANEL = listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC)

    /** Comment panel width (#589): every width TikTok works out for its comments panel goes through the extension first. */
    @Test
    fun `each declared build's comments panel width goes through the split view`() {
        Fixtures.forEachDeclared { apk ->
            val found = declaredMethods(apk).filter { it.isSplitPanelWidth() }
            assertEquals("methods that look like the comments panel width", 1, found.size)

            val mutable = MutableMethod(found.single())
            val stock = mutable.implementation!!.instructions.toList()
            val returned = stock.filter { it.opcode == Opcode.RETURN }.map { (it as OneRegisterInstruction).registerA }
            assertTrue("the width never returns", returned.isNotEmpty())
            mutable.routeSplitPanelWidth()

            val patched = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed more than what comes back",
                stock.flatMap { if (it.opcode == Opcode.RETURN) listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.RETURN) else listOf(it.opcode) }.filter { it != Opcode.NOP }.map(::kind),
                patched.map { it.opcode }.filter { it != Opcode.NOP }.map(::kind))
            val returns = patched.withIndex().filter { it.value.opcode == Opcode.RETURN }
            assertEquals(returned, returns.map { (it.value as OneRegisterInstruction).registerA })
            returns.forEach { (index, instruction) ->
                assertRoutesWidth(patched, index, (instruction as OneRegisterInstruction).registerA)
            }
        }
    }

    /** A jump straight onto a return still goes through the extension. */
    @Test
    fun `a width jumped to still goes through the split view`() {
        val method = MutableMethod(ImmutableMethod(
            "LX/Width;", "LIZ", emptyList(), "I", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(2, listOf(
                ImmutableInstruction11n(Opcode.CONST_4, 0, 1),
                ImmutableInstruction21t(Opcode.IF_EQZ, 1, 3),
                ImmutableInstruction11n(Opcode.CONST_4, 0, 2),
                ImmutableInstruction11x(Opcode.RETURN, 0),
            ), null, null),
        ))
        method.routeSplitPanelWidth()

        val patched = method.implementation!!.instructions.toList()
        assertEquals(listOf(Opcode.CONST_4, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.RETURN),
            patched.map { it.opcode })
        assertEquals("the jump skips the extension", 3, (patched[1] as BuilderOffsetInstruction).target.location.index)
        assertRoutesWidth(patched, 5, 0)
    }

    /** Comment panel side (#589): the split, once built, goes to the extension with the feed in it. */
    @Test
    fun `each declared build's split controller hands its drawer and feed to the split view`() {
        Fixtures.forEachDeclared { apk ->
            val found = declaredMethods(apk).filter { it.isSplitController() }
            assertEquals("constructors that look like the split controller", 1, found.size)

            val stock = found.single()
            val drawer = stock.splitDrawerField()!!
            val feed = stock.splitFeedField()!!
            assertEquals(SPLIT_DRAWER, drawer.type)
            assertEquals("Landroid/view/View;", feed.type)
            val mutable = MutableMethod(stock)
            val body = mutable.implementation!!.instructions.toList()
            mutable.placeSplitPanel()

            val patched = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed TikTok's own constructor",
                body.flatMap { if (it.opcode == Opcode.RETURN_VOID) PLACE_PANEL + Opcode.RETURN_VOID else listOf(it.opcode) }.filter { it != Opcode.NOP }.map(::kind),
                patched.map { it.opcode }.filter { it != Opcode.NOP }.map(::kind))
            val self = mutable.implementation!!.registerCount - mutable.parameterTypes.size - 1 -
                mutable.parameterTypes.count { it.toString() == "J" || it.toString() == "D" }
            patched.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.forEach { (index, _) ->
                assertPlacesPanel(patched, index, self, drawer.name, feed.name)
            }
        }
    }

    @Test
    fun `a constructor that jumps to its end still places the panel, and one that writes over this is refused`() {
        val method = MutableMethod(splitController(writesThis = false))
        method.placeSplitPanel()

        val patched = method.implementation!!.instructions.toList()
        val end = patched.indexOfFirst { it.opcode == Opcode.RETURN_VOID }
        assertEquals("the jump skips the extension", end - PLACE_PANEL.size,
            (patched.single { it.opcode == Opcode.IF_EQZ } as BuilderOffsetInstruction).target.location.index)
        assertPlacesPanel(patched, end, 2, "d", "f")

        try {
            MutableMethod(splitController(writesThis = true)).placeSplitPanel()
            fail("a constructor that writes over this was hooked")
        } catch (expected: PatchException) {
        }
    }

    /**
     * Comment panel side (#589): TikTok's tab bar keeps room for the panel at its end, so with the
     * comments moved left it covered the comment box. Its read and write of that room go through
     * the split view, with TikTok's own registers, and nothing else in the observer changes.
     */
    @Test
    fun `each declared build's tab bar asks the split view which side the panel's room goes on`() {
        Fixtures.forEachDeclared { apk ->
            val found = declaredMethods(apk).filter { it.isTabBarPanelRoom() }
            assertEquals("observers that look like the tab bar's room for the panel", 1, found.size)

            val mutable = MutableMethod(found.single())
            val read = mutable.marginCalls("getMarginEnd").single()
            val write = mutable.marginCalls("setMarginEnd").single()
            val stock = mutable.implementation!!.instructions.toList()
            val stockOpcodes = stock.map { it.opcode }
            val params = (stock[read] as FiveRegisterInstruction).registerC
            val written = (stock[write] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) }
            val landings = branchLandings(stock)
            mutable.givePanelRoomOnItsSide()

            val patched = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed more than the bar's end margin",
                stockOpcodes.mapIndexed { index, opcode -> if (index == read || index == write) Opcode.INVOKE_STATIC else opcode },
                patched.map { it.opcode })
            assertEquals(landings, branchLandings(patched))
            assertCallsExtension(patched[read], "panelRoom", listOf(MARGINS), "I", listOf(params))
            assertEquals("TikTok no longer compares the room it reads", Opcode.MOVE_RESULT, patched[read + 1].opcode)
            assertCallsExtension(patched[write], "givePanelRoom", listOf(MARGINS, "I"), "V", written)
            assertTrue("TikTok no longer applies the room it gave", patched.drop(write + 1).any {
                it.getReference<MethodReference>()?.name == "setLayoutParams"
            })
        }
    }

    /**
     * Comment panel side (#589): TikTok narrows the seek bar's layers to the window less the
     * panel and leaves them at the window's start. The split view hears the panel's width and
     * the layers first, on every way into the method.
     */
    @Test
    fun `each declared build's seek layers reach the split view before TikTok sizes them`() {
        Fixtures.forEachDeclared { apk ->
            val found = declaredMethods(apk).filter { it.isSeekLayersBesidePanel() }
            assertEquals("methods that look like the seek layers' sizing", 1, found.size)

            val mutable = MutableMethod(found.single())
            val stock = mutable.implementation!!.instructions.toList()
            val stockOpcodes = stock.map { it.opcode }
            val landings = branchLandings(stock)
            assertTrue("something jumps back to the first instruction", 0 !in landings.values)
            mutable.moveSeekLayersBesidePanel()

            val patched = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed TikTok's own sizing",
                stockOpcodes.filter { it != Opcode.NOP }.map(::kind),
                patched.drop(1).map { it.opcode }.filter { it != Opcode.NOP }.map(::kind))
            assertEquals(landings.map { (from, to) -> from + 1 to to + 1 }.toMap(), branchLandings(patched))
            val call = patched[0] as RegisterRangeInstruction
            assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
            val first = mutable.implementation!!.registerCount - 3
            assertEquals("the call does not take the panel's width and the layers", first + 1, call.startRegister)
            assertEquals(2, call.registerCount)
            assertCallsExtension(call, "besidePanel", listOf("I", "Ljava/util/List;"), "V", null)
        }
    }

    /**
     * Comment panel side (#589): the seek bar's room for the panel, given at its end through
     * TikTok's margin helper, goes to the split view right after; TikTok's jump past the helper
     * when the view is missing goes past the hand-over too.
     */
    @Test
    fun `each declared build's seek bar hands the view it gave room to the split view`() {
        Fixtures.forEachDeclared { apk ->
            val found = declaredMethods(apk).filter { it.isSeekPanelRoom() }
            assertEquals("observers that look like the seek bar's room for the panel", 1, found.size)

            val mutable = MutableMethod(found.single())
            val helper = mutable.marginHelperCalls().single()
            val stock = mutable.implementation!!.instructions.toList()
            val stockOpcodes = stock.map { it.opcode }
            val view = (stock[helper] as? RegisterRangeInstruction)?.startRegister
                ?: (stock[helper] as FiveRegisterInstruction).registerC
            val landings = branchLandings(stock)
            mutable.moveSeekBarRoom()

            val patched = mutable.implementation!!.instructions.toList()
            assertEquals("the hook changed TikTok's own observer",
                (stockOpcodes.take(helper + 1) + Opcode.INVOKE_STATIC_RANGE + stockOpcodes.drop(helper + 1))
                    .filter { it != Opcode.NOP }.map(::kind),
                patched.map { it.opcode }.filter { it != Opcode.NOP }.map(::kind))
            val moved = { index: Int -> if (index > helper) index + 1 else index }
            assertEquals("a jump lands somewhere new, or on the hand-over",
                landings.map { (from, to) -> moved(from) to moved(to) }.toMap(), branchLandings(patched))
            val call = patched[helper + 1] as RegisterRangeInstruction
            assertEquals("the hand-over does not take the view TikTok just moved", view, call.startRegister)
            assertEquals(1, call.registerCount)
            assertCallsExtension(call, "movePanelRoom", listOf("Landroid/view/View;"), "V", null)
        }
    }

    /** Where each jump in a body lands, by index, read before anything moves (the targets are live). */
    private fun branchLandings(instructions: List<Instruction>): Map<Int, Int> =
        instructions.withIndex().mapNotNull { (index, instruction) ->
            (instruction as? BuilderOffsetInstruction)?.let { index to it.target.location.index }
        }.toMap()

    private fun assertCallsExtension(
        instruction: Instruction, name: String, parameters: List<String>, returnType: String, registers: List<Int>?,
    ) {
        val target = instruction.getReference<MethodReference>()!!
        assertEquals(EXTENSION, target.definingClass)
        assertEquals(name, target.name)
        assertEquals(parameters, target.parameterTypes.map(CharSequence::toString))
        assertEquals(returnType, target.returnType)
        if (registers != null) {
            val call = instruction as FiveRegisterInstruction
            assertEquals("$name does not take TikTok's own registers", registers,
                listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount))
        }
    }

    private fun declaredMethods(apk: File): List<Method> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val found = mutableListOf<Method>()
        container.dexEntryNames.forEach { entry ->
            container.getEntry(entry)!!.dexFile.classes.forEach { classDef -> found += classDef.methods }
        }
        return found
    }

    /** dexlib2 widens a goto an insert pushes out of reach, which is still the same jump. */
    private fun kind(opcode: Opcode): Opcode =
        if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    private fun assertRoutesWidth(patched: List<Instruction>, returnAt: Int, register: Int) {
        val call = patched[returnAt - 2] as RegisterRangeInstruction
        assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
        assertEquals("the call does not take the width returned", register, call.startRegister)
        assertEquals(1, call.registerCount)
        val target = call.getReference<MethodReference>()!!
        assertEquals(EXTENSION, target.definingClass)
        assertEquals("panelWidth", target.name)
        assertEquals(listOf("I"), target.parameterTypes.map(CharSequence::toString))
        assertEquals("I", target.returnType)
        assertEquals(Opcode.MOVE_RESULT, patched[returnAt - 1].opcode)
        assertEquals("the answer is not what comes back", register, (patched[returnAt - 1] as OneRegisterInstruction).registerA)
    }

    private fun assertPlacesPanel(patched: List<Instruction>, returnAt: Int, self: Int, drawer: String, feed: String) {
        val hook = patched.subList(returnAt - PLACE_PANEL.size, returnAt)
        assertEquals(PLACE_PANEL, hook.map { it.opcode })
        val copy = hook[0] as TwoRegisterInstruction
        assertEquals("the hook does not read this", self, copy.registerB)
        val holder = copy.registerA
        val feedRead = hook[1] as TwoRegisterInstruction
        assertEquals(holder, feedRead.registerB)
        assertEquals(feed, feedRead.getReference<FieldReference>()!!.name)
        val drawerRead = hook[2] as TwoRegisterInstruction
        assertEquals(holder, drawerRead.registerB)
        assertEquals(drawer, drawerRead.getReference<FieldReference>()!!.name)
        val call = hook[3] as FiveRegisterInstruction
        assertEquals(2, call.registerCount)
        assertEquals("the drawer does not go first", drawerRead.registerA, call.registerC)
        assertEquals("the feed does not go second", feedRead.registerA, call.registerD)
        assertTrue("the feed is read over before the call", feedRead.registerA != drawerRead.registerA)
        val target = call.getReference<MethodReference>()!!
        assertEquals(EXTENSION, target.definingClass)
        assertEquals("placePanel", target.name)
        assertEquals(listOf("Landroid/view/View;", "Landroid/view/View;"), target.parameterTypes.map(CharSequence::toString))
    }

    /** `<init>(View)`: keeps a drawer and the feed, adds the feed, and jumps to its end when the feed is null. */
    private fun splitController(writesThis: Boolean): Method = ImmutableMethod(
        "LX/Split;", "<init>", listOf(ImmutableMethodParameter("Landroid/view/View;", null, null)), "V",
        AccessFlags.PUBLIC.value or AccessFlags.CONSTRUCTOR.value, null, null,
        ImmutableMethodImplementation(4, listOfNotNull(
            ImmutableInstruction21c(Opcode.NEW_INSTANCE, 0, ImmutableTypeReference(SPLIT_DRAWER)),
            ImmutableInstruction22c(Opcode.IPUT_OBJECT, 0, 2, ImmutableFieldReference("LX/Split;", "d", SPLIT_DRAWER)),
            ImmutableInstruction22c(Opcode.IPUT_OBJECT, 3, 2, ImmutableFieldReference("LX/Split;", "f", "Landroid/view/View;")),
            ImmutableInstruction35c(Opcode.INVOKE_VIRTUAL, 2, 0, 3, 0, 0, 0,
                ImmutableMethodReference("Landroid/view/ViewGroup;", "addView", listOf("Landroid/view/View;"), "V")),
            ImmutableInstruction21t(Opcode.IF_EQZ, 3, 3),
            ImmutableInstruction11n(Opcode.CONST_4, if (writesThis) 2 else 1, 0),
            ImmutableInstruction10x(Opcode.RETURN_VOID),
        ), null, null),
    )

    /** What FeedSplitContainerFingerprint matches on, read straight off the dex. */
    private fun Method.matchesFeedSplitContainer(): Boolean =
        returnType == "Landroid/view/View;" &&
            parameterTypes.map(CharSequence::toString) ==
            listOf("Lcom/bytedance/ies/uikit/base/AbsFragment;", "Landroid/view/LayoutInflater;") &&
            implementation?.instructions?.any { it.getReference<StringReference>()?.string == "HOME_" } == true &&
            registersSplitContainer()

    private fun read(register: Int) = listOf(ImmutableInstruction21c(Opcode.SGET_WIDE, register,
        ImmutableFieldReference("LX/Server;", "LIZ", "J")))
    private fun minusOne(register: Int) = listOf(ImmutableInstruction21s(Opcode.CONST_WIDE_16, register, -1))
    private fun compare(value: Int, literal: Int) = listOf(ImmutableInstruction23x(Opcode.CMP_LONG, 0, value, literal))
    private fun registration() = listOf(ImmutableInstruction35c(Opcode.INVOKE_STATIC, 4, 0, 9, 5, 4, 0,
        ImmutableMethodReference(SPLIT_CONTAINER_MANAGER, "LIZ",
            listOf("Ljava/lang/String;", "Landroidx/fragment/app/Fragment;", "Landroid/view/View;", "Z"), "LX/Container;")))

    private fun feedBuilder(code: List<Instruction>): Method = ImmutableMethod(
        "LX/Feed;", "LIZ",
        listOf(ImmutableMethodParameter("Lcom/bytedance/ies/uikit/base/AbsFragment;", null, null),
            ImmutableMethodParameter("Landroid/view/LayoutInflater;", null, null)),
        "Landroid/view/View;", AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, null, null,
        ImmutableMethodImplementation(11, code + ImmutableInstruction11x(Opcode.RETURN_OBJECT, 5), null, null),
    )

    /** The call is a prefix: TikTok's own handler, `super` call included, still runs after it. */
    private fun assertHandsOverFirst(method: MutableMethod, originalBody: List<Opcode>) {
        val instructions = method.implementation!!.instructions.toList()
        assertEquals("the hook changed TikTok's own handler", originalBody, instructions.drop(1).map { it.opcode })
        val first = instructions.first()
        assertEquals(Opcode.INVOKE_STATIC_RANGE, first.opcode)
        val range = first as RegisterRangeInstruction
        assertEquals("the call does not take this and the configuration", 2, range.registerCount)
        assertEquals("the call does not start at p0", method.implementation!!.registerCount - 2, range.startRegister)
        val target = first.getReference<MethodReference>()!!
        assertEquals(EXTENSION, target.definingClass)
        assertEquals("onConfigurationChanged", target.name)
        assertEquals(listOf("Landroid/app/Activity;", "Landroid/content/res/Configuration;"),
            target.parameterTypes.map(CharSequence::toString))
    }

    private fun classOf(type: String, superclass: String, vararg methods: (String) -> Method): Pair<String, ClassDef> =
        type to ImmutableClassDef(
            type, AccessFlags.PUBLIC.value, superclass, null, null, null, emptyList(),
            methods.map { it(type) },
        )

    private fun change(static: Boolean = false, implemented: Boolean = true): (String) -> Method = { owner ->
        ImmutableMethod(
            owner, "onConfigurationChanged",
            listOf(ImmutableMethodParameter("Landroid/content/res/Configuration;", null, null)), "V",
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0) or
                (if (implemented) 0 else AccessFlags.ABSTRACT.value),
            null, null,
            if (implemented) {
                ImmutableMethodImplementation(if (static) 1 else 2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null)
            } else {
                null
            },
        )
    }
}
