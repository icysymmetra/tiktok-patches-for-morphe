/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.promobanners

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PATCH = "Hide profile shortcuts"
private const val BALANCE = "content_section_cell_balance"
private const val MINIS_ICONS = "content_section_cell_tiktok_minis_rich_card"
private const val GUARD_SIZE = 6
private const val SEMI_POP_BALANCE = "settings_semi_pop_up_balance"
private const val PLATFORM_COMPONENTS = "Lcom/ss/android/ugc/profile/platform/base/data/ProfileComponents;"
private const val PLATFORM_ACTION = "Lcom/ss/android/ugc/profile/platform/base/data/Action;"
private const val PLATFORM_ROUTER = "Lcom/ss/android/ugc/profile/platform/base/data/Action\$RouterInfo;"
private const val GENERIC_MENU_CELL =
    "Lcom/ss/android/ugc/profile/business/profile/menu/business/content/business/base/ContentCellNewBaseUIComponent;"

/**
 * What Hide Balance in the profile menu (#194) hooks, held to each declared build: the one static
 * question the menu asks about each cell by id, guarded at entry with the id handed to the
 * extension, and the Balance and Minis icon card ids the extension compares against, present in
 * the build.
 */
class ProfileMenuCellsAnchorsTest {
    @Test
    fun `the menu asks one question per cell and the guard hands it the cell id`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val taken = mutableListOf<Method>()
            val idsLoaded = mutableSetOf<String>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (ProfileMenuCellFingerprint.takes(method, classDef)) taken += method
                        method.implementation?.instructions?.forEach {
                            val loaded = it.getReference<StringReference>()?.string
                            if (loaded != null && (loaded == BALANCE || loaded == MINIS_ICONS)) idsLoaded += loaded
                        }
                    }
                }
            }
            assertEquals("$version: cell questions ${taken.map { it.definingClass }}", 1, taken.size)
            assertTrue("$version: no method loads the Balance cell id $BALANCE", BALANCE in idsLoaded)
            assertTrue("$version: no method loads the Minis icon card id $MINIS_ICONS (#230)", MINIS_ICONS in idsLoaded)

            val native = taken.single()
            val registers = native.implementation!!.registerCount
            // Static (cell data, id): two parameter registers with the id last, and v0 a local.
            assertTrue("$version: $registers registers leave no local", registers - 2 >= 1)
            val before = native.implementation!!.instructions.toList()
            val patched = MutableMethod(native)
            patched.hideProfileMenuCells(PATCH)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(
                "$version: the guard",
                listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN, Opcode.NOP),
                after.take(GUARD_SIZE).map { it.opcode },
            )
            val call = after[0].getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/tiktok/profile/ProfileMenuCells;", call.definingClass)
            assertEquals("hide", call.name)
            assertEquals(listOf("Ljava/lang/String;"), call.parameterTypes.map { it.toString() })
            assertEquals("Z", call.returnType)
            val id = after[0] as RegisterRangeInstruction
            assertEquals("$version: the id is p1", registers - 1, id.startRegister)
            assertEquals(1, id.registerCount)
            assertEquals(0, (after[1] as OneRegisterInstruction).registerA)
            assertEquals("$version: the branch tests the answer", 0, (after[2] as OneRegisterInstruction).registerA)
            assertEquals("$version: a hidden cell answers false", 0, (after[3] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$version: and it is the one returned", 0, (after[4] as OneRegisterInstruction).registerA)
            assertEquals("$version: a no skips to TikTok's own code", GUARD_SIZE - 1, (after[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals(before.map { it.opcode }, after.drop(GUARD_SIZE).map { it.opcode })
        }
    }

    /**
     * #194 on the newer, server-built menu some accounts get: one method builds every container's
     * children from the list its server sent, and the menu's content and its sections both build
     * through it. The hook hands that list (p1) to the extension and builds from the answer,
     * leaving TikTok's code after it as it was.
     */
    @Test
    fun `the newer menu's lists go through the extension before they are built`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val taken = mutableListOf<Method>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (ProfilePlatformAssembleFingerprint.takes(method, classDef)) taken += method
                    }
                }
            }
            assertEquals("$version: assemble methods ${taken.map { it.name }}", 1, taken.size)
            val native = taken.single()
            assertEquals(PROFILE_PLATFORM_CONTAINER, native.definingClass)

            val menuCallers = mutableSetOf<String>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    if (!classDef.type.startsWith("Lcom/ss/android/ugc/profile/business/profile/menu/business/content/")) continue
                    for (method in classDef.methods) {
                        val calls = method.implementation?.instructions?.any { instruction ->
                            instruction.getReference<MethodReference>()?.let {
                                it.definingClass == native.definingClass && it.name == native.name &&
                                    it.parameterTypes.map { type -> type.toString() } == listOf("Ljava/util/List;")
                            } == true
                        } == true
                        if (calls) menuCallers += classDef.type.substringAfterLast('/')
                    }
                }
            }
            assertTrue("$version: the menu's content builds its sections there, callers $menuCallers",
                "ContentBaseContainerComponent;" in menuCallers)
            assertTrue("$version: and each section its cells, callers $menuCallers",
                "ContentSectionListBaseComponent;" in menuCallers)

            val registers = native.implementation!!.registerCount
            val before = native.implementation!!.instructions.toList()
            val patched = MutableMethod(native)
            patched.filterProfilePlatformComponents()
            val after = patched.implementation!!.instructions.toList()
            assertEquals("$version: the hook", listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT_OBJECT), after.take(2).map { it.opcode })
            val call = after[0].getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/tiktok/profile/ProfileMenuCells;", call.definingClass)
            assertEquals("components", call.name)
            assertEquals(listOf("Ljava/util/List;"), call.parameterTypes.map { it.toString() })
            assertEquals("Ljava/util/List;", call.returnType)
            val list = after[0] as RegisterRangeInstruction
            assertEquals("$version: the list is p1", registers - 1, list.startRegister)
            assertEquals(1, list.registerCount)
            assertEquals("$version: and the answer is what TikTok builds from", registers - 1, (after[1] as OneRegisterInstruction).registerA)
            assertEquals(before.map { it.opcode }, after.drop(2).map { it.opcode })
        }
    }

    /**
     * #194: the menu's sections, so one left empty by a hidden cell collapses. The section class
     * keeps its real name, makes its view in onViewCreated, and the hook hands that view (p1) to
     * the extension before anything else runs, leaving TikTok's code as it was.
     */
    @Test
    fun `each menu section hands its view to the extension as it is made`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val taken = mutableListOf<Method>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (ProfileMenuSectionViewFingerprint.takes(method, classDef)) taken += method
                    }
                }
            }
            assertEquals("$version: section views ${taken.map { it.definingClass }}", 1, taken.size)
            val native = taken.single()
            assertEquals(PROFILE_SIDEBAR_SECTION, native.definingClass)
            assertFalse("$version: onViewCreated is static", AccessFlags.STATIC.isSet(native.accessFlags))
            val registers = native.implementation!!.registerCount
            val before = native.implementation!!.instructions.toList()
            val patched = MutableMethod(native)
            patched.watchProfileMenuSections()
            val after = patched.implementation!!.instructions.toList()
            assertEquals("$version: the hook", Opcode.INVOKE_STATIC_RANGE, after[0].opcode)
            val call = after[0].getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/tiktok/profile/ProfileMenuCells;", call.definingClass)
            assertEquals("section", call.name)
            assertEquals(listOf("Landroid/view/View;"), call.parameterTypes.map { it.toString() })
            assertEquals("V", call.returnType)
            val view = after[0] as RegisterRangeInstruction
            assertEquals("$version: the view is p1", registers - 1, view.startRegister)
            assertEquals(1, view.registerCount)
            assertEquals(before.map { it.opcode }, after.drop(1).map { it.opcode })
        }
    }

    /**
     * #194, the black menu on 48.0.2: a section collapses only when its own list was filled with
     * nothing because a cell was hidden. The list class keeps its real name. It asks the cell
     * question once, in its loop over the cells, and the hook hands the answer it read to the
     * extension, then the list's view (p1) before every return. TikTok's code runs as it was.
     */
    @Test
    fun `each menu list reports what it kept and when it is filled`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val lists = mutableListOf<Method>()
            val questions = mutableListOf<Method>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (ProfileMenuListFillFingerprint.takes(method, classDef)) lists += method
                        if (ProfileMenuCellFingerprint.takes(method, classDef)) questions += method
                    }
                }
            }
            assertEquals("$version: list fills ${lists.map { it.definingClass + "->" + it.name }}", 1, lists.size)
            val native = lists.single()
            assertEquals(PROFILE_SIDEBAR_LIST, native.definingClass)
            assertFalse("$version: the fill is static", AccessFlags.STATIC.isSet(native.accessFlags))
            val registers = native.implementation!!.registerCount
            val before = native.implementation!!.instructions.toList()
            val patched = MutableMethod(native)
            patched.reportProfileMenuListFill(PATCH, questions.single())
            val after = patched.implementation!!.instructions.toList()

            val asked = after.indices.single { index ->
                after[index].getReference<MethodReference>()?.let {
                    it.definingClass == questions.single().definingClass && it.name == questions.single().name
                } == true
            }
            assertEquals("$version: the answer is read", Opcode.MOVE_RESULT, after[asked + 1].opcode)
            val answer = (after[asked + 1] as OneRegisterInstruction).registerA
            val report = after[asked + 2]
            val reportCall = report.getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/tiktok/profile/ProfileMenuCells;", reportCall.definingClass)
            assertEquals("cellAnswered", reportCall.name)
            assertEquals(listOf("Z"), reportCall.parameterTypes.map { it.toString() })
            assertEquals("$version: the answer it read", answer,
                (report as? RegisterRangeInstruction)?.startRegister
                    ?: (report as com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction).registerC)

            val returns = after.indices.filter { after[it].opcode == Opcode.RETURN_VOID }
            assertTrue("$version: no return", returns.isNotEmpty())
            for (index in returns) {
                val filled = after[index - 1]
                assertEquals("$version: before the return at $index", Opcode.INVOKE_STATIC_RANGE, filled.opcode)
                val call = filled.getReference<MethodReference>()!!
                assertEquals("listFilled", call.name)
                assertEquals(listOf("Landroid/view/View;"), call.parameterTypes.map { it.toString() })
                assertEquals("$version: the view is p1", registers - 2, (filled as RegisterRangeInstruction).startRegister)
                assertEquals(1, filled.registerCount)
            }
            val added = setOf(asked + 2) + returns.map { it - 1 }
            assertEquals(before.map { it.opcode }, after.indices.filter { it !in added }.map { after[it].opcode })
        }
    }

    /**
     * #194, Balance back as "Wallet": the extension knows a menu cell by the page its router action
     * opens, read through TikTok's own field names, which hold on each declared build. A cell
     * without a component of its own opens exactly that page, and the Balance row id of the sheet
     * the same button opens on some accounts is in the build.
     */
    @Test
    fun `a menu cell's page is read through TikTok's own fields`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val wanted = setOf(PLATFORM_COMPONENTS, PLATFORM_ACTION, PLATFORM_ROUTER, GENERIC_MENU_CELL)
            val classes = mutableMapOf<String, ClassDef>()
            var sheetIdLoaded = false
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    if (classDef.type in wanted) classes[classDef.type] = classDef
                    if (sheetIdLoaded || !classDef.type.startsWith("Lcom/ss/android/ugc/profile/business/")) continue
                    sheetIdLoaded = classDef.methods.any { method ->
                        method.implementation?.instructions?.any { it.getReference<StringReference>()?.string == SEMI_POP_BALANCE } == true
                    }
                }
            }
            fun field(type: String, name: String) = classes[type]?.fields?.singleOrNull { it.name == name }?.type
            assertEquals("$version: ProfileComponents.actions", "Ljava/util/List;", field(PLATFORM_COMPONENTS, "actions"))
            assertEquals("$version: Action.type", "Ljava/lang/String;", field(PLATFORM_ACTION, "type"))
            assertEquals("$version: Action.router", PLATFORM_ROUTER, field(PLATFORM_ACTION, "router"))
            assertEquals("$version: RouterInfo.url", "Ljava/lang/String;", field(PLATFORM_ROUTER, "url"))
            assertTrue("$version: no method loads the sheet's Balance id $SEMI_POP_BALANCE", sheetIdLoaded)

            val cell = classes[GENERIC_MENU_CELL]
            assertTrue("$version: $GENERIC_MENU_CELL is gone", cell != null)
            val opens = cell!!.methods.any { method ->
                val code = method.implementation?.instructions?.toList() ?: return@any false
                code.any { it.getReference<FieldReference>()?.let { f -> f.definingClass == PLATFORM_COMPONENTS && f.name == "actions" } == true } &&
                    code.any { it.getReference<MethodReference>()?.let { m -> m.definingClass == PLATFORM_ROUTER && m.name == "getUrl" } == true } &&
                    code.any { it.getReference<MethodReference>()?.let { m -> m.definingClass == "Lcom/bytedance/router/SmartRouter;" && m.name == "buildRoute" } == true }
            }
            assertTrue("$version: a cell without a component of its own no longer opens its router action's page", opens)
        }
    }

    @Test
    fun `only a static question that asks a cell provider is taken`() {
        assertTrue("the question", isProfileMenuCellQuestion(question(static = true, asks = PROFILE_SIDEBAR_CELL_PROVIDER)))
        assertFalse("not static", isProfileMenuCellQuestion(question(static = false, asks = PROFILE_SIDEBAR_CELL_PROVIDER)))
        assertFalse("asks something else", isProfileMenuCellQuestion(question(static = true, asks = "LX/0Other;")))
        assertFalse("asks a provider for something other than a yes or no",
            isProfileMenuCellQuestion(question(static = true, asks = PROFILE_SIDEBAR_CELL_PROVIDER, returns = "I")))
    }

    /** The cell question cut down to its provider call: `provider.LIZIZ()`, its answer returned. */
    private fun question(static: Boolean, asks: String, returns: String = "Z"): Method {
        val parameters = listOf("LX/0Gson;", "Ljava/lang/String;")
        return ImmutableMethod(
            "LX/0Ypp;", "LIZ", parameters.map { ImmutableMethodParameter(it, null, null) }, "Z",
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0), null, null,
            ImmutableMethodImplementation(
                1 + parameters.size + (if (static) 0 else 1),
                listOf(
                    ImmutableInstruction35c(Opcode.INVOKE_INTERFACE, 1, 0, 0, 0, 0, 0,
                        ImmutableMethodReference(asks, "LIZIZ", listOf(), returns)),
                    ImmutableInstruction11x(Opcode.MOVE_RESULT, 0),
                    ImmutableInstruction11x(Opcode.RETURN, 0),
                ),
                null,
                null,
            ),
        )
    }
}
