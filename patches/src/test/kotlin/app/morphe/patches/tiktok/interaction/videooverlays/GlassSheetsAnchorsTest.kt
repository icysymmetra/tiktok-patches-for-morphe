/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DEFAULT_COMMENT_PAGE =
    "Lcom/ss/android/ugc/aweme/commentv2/commentpage/commonvideo/DefaultCommentPageContainerFragment;"

/**
 * What Glass sheets and menus hooks (#549), held to each declared build: every TUX sheet's
 * onStart where it has read its dialog, the comment sheet's base onViewCreated, and both profile
 * menu pages' onViewCreated, onNodeShow and onNodeHide, each call put in front of TikTok's code
 * and the rest of each body as it was.
 */
class GlassSheetsAnchorsTest {
    private val wanted = setOf(TUX_BASE_SHEET, COMMENT_PAGE_BASE, DEFAULT_COMMENT_PAGE, SIDEBAR_MENU_PAGE, PROFILE_PAGE_MENU)

    @Test
    fun `each declared build has every sheet's hook in one place`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            assertEquals("$version: found ${classes.keys}", wanted, classes.keys)

            val tux = classes.getValue(TUX_BASE_SHEET)
            assertEquals("$version: BaseSheet.onStart", 1, tux.methods.count(::isSheetStart))
            assertTrue("$version: onStart reads no dialog", tuxSheetDialogIndex(tux.methods.single(::isSheetStart)) > 0)

            val comments = classes.getValue(COMMENT_PAGE_BASE)
            assertEquals("$version: the comment sheet's onViewCreated", 1, comments.methods.count(::isViewCreated))
            // The sheet the feed opens is the default one, and its onViewCreated runs the base's first.
            val default = classes.getValue(DEFAULT_COMMENT_PAGE)
            assertEquals(COMMENT_PAGE_BASE, default.superclass)
            val callsBase = default.methods.single(::isViewCreated).implementation!!.instructions.any { instruction ->
                instruction.opcode == Opcode.INVOKE_SUPER && instruction.getReference<MethodReference>()?.let {
                    it.definingClass == COMMENT_PAGE_BASE && it.name == "onViewCreated"
                } == true
            }
            assertTrue("$version: the default comment sheet skips the base's onViewCreated", callsBase)

            for (page in listOf(SIDEBAR_MENU_PAGE, PROFILE_PAGE_MENU)) {
                val menu = classes.getValue(page)
                assertEquals("$version: $page onViewCreated", 1, menu.methods.count(::isViewCreated))
                assertEquals("$version: $page onNodeShow", 1, menu.methods.count(::isNodeShow))
                assertEquals("$version: $page onNodeHide", 1, menu.methods.count(::isNodeHide))
            }

            val resolved = resolveGlassSheets("Hide video overlays", true) { type ->
                classes[type]?.let { MutableClass(it) }
            }
            assertEquals(
                listOf("tuxSheetHooked", "commentSheetHooked", "sidebarMenuHooked", "pageMenuHooked"),
                resolved.map { it.marker },
            )
        }
    }

    @Test
    fun `the TUX sheet hook takes the dialog onStart just read and leaves the body as it was`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val native = classesOf(apk).getValue(TUX_BASE_SHEET).methods.single(::isSheetStart)
            val before = native.implementation!!.instructions.toList()
            val at = tuxSheetDialogIndex(native)
            val dialog = (before[at] as OneRegisterInstruction).registerA

            val hooked = MutableMethod(native)
            hooked.hookTuxSheetStart("Hide video overlays")
            val after = hooked.implementation!!.instructions.toList()

            val call = after[at + 1]
            assertCall("$version: onStart", call, "tuxSheetShown", listOf("Landroid/app/Dialog;"), dialog, 1)
            assertEquals("$version: the getDialog call before it", Opcode.INVOKE_VIRTUAL, after[at - 1].opcode)
            assertEquals(before.map { it.opcode }, after.filterIndexed { index, _ -> index != at + 1 }.map { it.opcode })
        }
    }

    @Test
    fun `the comment and menu hooks go first with the fragment and its view`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)

            val created = classes.getValue(COMMENT_PAGE_BASE).methods.single(::isViewCreated)
            checkFirst("$version: comment sheet", created, "commentSheetCreated", listOf("Landroid/view/View;"), 1, 1) {
                it.hookCommentSheetCreated()
            }
            for (page in listOf(SIDEBAR_MENU_PAGE, PROFILE_PAGE_MENU)) {
                val menu = classes.getValue(page)
                checkFirst("$version: $page created", menu.methods.single(::isViewCreated), "menuPageCreated",
                    listOf("Ljava/lang/Object;", "Landroid/view/View;"), 0, 2) { it.hookMenuPageCreated() }
                checkFirst("$version: $page shown", menu.methods.single(::isNodeShow), "menuPageShown",
                    listOf("Ljava/lang/Object;"), 0, 1) { it.hookMenuPageShown() }
                checkFirst("$version: $page hidden", menu.methods.single(::isNodeHide), "menuPageHidden",
                    listOf("Ljava/lang/Object;"), 0, 1) { it.hookMenuPageHidden() }
            }
        }
    }

    @Test
    fun `a build without one sheet leaves that one out and keeps the others`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classesOf(apk)
            val resolved = resolveGlassSheets("Hide video overlays", false) { type ->
                if (type == SIDEBAR_MENU_PAGE) null else classes[type]?.let { MutableClass(it) }
            }
            assertEquals(listOf("tuxSheetHooked", "commentSheetHooked", "pageMenuHooked"), resolved.map { it.marker })
            assertFalse(resolved.any { it.marker == "sidebarMenuHooked" })
        }
    }

    /** Puts one hook in a copy of {@code native} and checks it went in at 0 with the parameters it names. */
    private fun checkFirst(
        what: String,
        native: Method,
        name: String,
        parameters: List<String>,
        firstParameter: Int,
        count: Int,
        hook: (MutableMethod) -> Unit,
    ) {
        val before = native.implementation!!.instructions.toList()
        val hooked = MutableMethod(native)
        hook(hooked)
        val after = hooked.implementation!!.instructions.toList()
        // p0 is this, and none of these methods takes a wide parameter.
        val p0 = native.implementation!!.registerCount - (1 + native.parameterTypes.size)
        assertCall(what, after[0], name, parameters, p0 + firstParameter, count)
        assertEquals(what, before.map { it.opcode }, after.drop(1).map { it.opcode })
    }

    private fun assertCall(what: String, call: Instruction, name: String, parameters: List<String>, first: Int, count: Int) {
        assertEquals(what, Opcode.INVOKE_STATIC_RANGE, call.opcode)
        val reference = call.getReference<MethodReference>()!!
        assertEquals(what, GLASS_SHEETS_EXTENSION, reference.definingClass)
        assertEquals(what, name, reference.name)
        assertEquals(what, parameters, reference.parameterTypes.map { it.toString() })
        assertEquals(what, "V", reference.returnType)
        assertEquals(what, first, (call as RegisterRangeInstruction).startRegister)
        assertEquals(what, count, call.registerCount)
    }

    /** The classes the hooks live in, from one build, walked once. */
    private fun classesOf(apk: File): Map<String, ClassDef> {
        val found = mutableMapOf<String, ClassDef>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                if (classDef.type in wanted) found[classDef.type] = classDef
            }
        }
        return found
    }
}
