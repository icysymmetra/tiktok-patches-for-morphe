/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FILTER = "Lapp/morphe/extension/tiktok/inbox/InboxFilter;"

/**
 * What the stories tray switches of #449 hook, held to each declared build: the binds of the
 * tray's two LIVE cells, its Widget cell and its Thoughts cell. Each cell goes to the extension before TikTok binds
 * it, the LIVE ones with the item, and TikTok's own bind follows untouched.
 */
class InboxTrayCellsAnchorsTest {
    private val liveCells = listOf(
        INBOX_LIVE_CELL to InboxLiveBindFingerprint,
        INBOX_LIVE_DOUBLE_CELL to InboxLiveDoubleBindFingerprint,
    )
    /** The tray cells that go over without their item. */
    private val singleCells = listOf(
        WIDGET_GUIDE_CELL to StoryWidgetGuideBindFingerprint,
        THOUGHT_INBOX_CELL to ThoughtInboxBindFingerprint,
    )

    @Test
    fun `each declared build has the tray's cells and each fingerprint takes exactly its bind`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((type, fingerprint) in liveCells + singleCells) {
                val bind = bindOf(version, classes, type, fingerprint)
                assertFalse("$version: $type's bind is static", AccessFlags.STATIC.isSet(bind.accessFlags))
                assertEquals("$version: $type", 1, bind.parameterTypes.size)
            }
        }
    }

    @Test
    fun `the item each LIVE cell binds answers isUnfollow`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((type, fingerprint) in liveCells) {
                val bind = bindOf(version, classes, type, fingerprint)
                val cast = bind.implementation!!.instructions.first { it.opcode == Opcode.CHECK_CAST }
                val itemType = cast.getReference<TypeReference>()!!.type
                var current: ClassDef? = classes[itemType]
                var answers = false
                while (current != null && !answers) {
                    answers = current.methods.any {
                        it.name == "isUnfollow" && it.returnType == "Z" && it.parameterTypes.isEmpty() &&
                            !AccessFlags.STATIC.isSet(it.accessFlags)
                    }
                    current = current.superclass?.let(classes::get)
                }
                assertTrue("$version: $type binds $itemType, which has no isUnfollow()", answers)
            }
        }
    }

    @Test
    fun `each cell goes to the extension first and its bind keeps its body`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((type, fingerprint) in liveCells) {
                val native = bindOf(version, classes, type, fingerprint)
                val (first, body) = hooked(native) { reportInboxLiveBind("Hide inbox items") }
                val call = first.getReference<MethodReference>()!!
                assertEquals(FILTER, call.definingClass)
                assertEquals("onLiveCellBound", call.name)
                assertEquals(
                    listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
                    call.parameterTypes.map(CharSequence::toString),
                )
                val registers = first as FiveRegisterInstruction
                assertEquals("$version: $type hands over the cell and the item", 2, registers.registerCount)
                assertEquals(body.registerCount - 2, registers.registerC)
                assertEquals(body.registerCount - 1, registers.registerD)
            }
            val native = bindOf(version, classes, WIDGET_GUIDE_CELL, StoryWidgetGuideBindFingerprint)
            val (first, body) = hooked(native) { reportWidgetGuideBind("Hide inbox items") }
            val call = first.getReference<MethodReference>()!!
            assertEquals(FILTER, call.definingClass)
            assertEquals("onWidgetGuideBound", call.name)
            assertEquals(listOf("Ljava/lang/Object;"), call.parameterTypes.map(CharSequence::toString))
            assertEquals(1, (first as FiveRegisterInstruction).registerCount)
            assertEquals(body.registerCount - 2, first.registerC)
        }
    }

    /**
     * #449: a Thoughts circle in the Inbox tray goes to the extension before TikTok binds it. Its
     * bind has a frame too big for a plain call to name the cell, so the cell is first copied into
     * a local, which nothing holds yet at the top of the method.
     */
    @Test
    fun `the Thoughts cell goes to the extension first and its bind keeps its body`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val native = bindOf(version, classesOf(apk), THOUGHT_INBOX_CELL, ThoughtInboxBindFingerprint)
            val body = native.implementation!!
            val before = body.instructions.filter { it.opcode != Opcode.NOP }
            val method = MutableMethod(native)
            method.reportThoughtBind("Hide inbox items")
            val after = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
            val call = after.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC }
            assertTrue("$version: the call comes first, after at most one copy", call in 0..1)
            assertEquals("$version: TikTok's bind follows untouched", before.map { it.opcode }, after.drop(call + 1).map { it.opcode })
            val invoke = after[call]
            val target = invoke.getReference<MethodReference>()!!
            assertEquals(FILTER, target.definingClass)
            assertEquals("onThoughtCellBound", target.name)
            assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("$version: only the cell goes over", 1, (invoke as FiveRegisterInstruction).registerCount)
            val self = body.registerCount - 2
            if (call == 0) {
                assertEquals(self, invoke.registerC)
            } else {
                val copy = after[0]
                assertEquals(Opcode.MOVE_OBJECT_FROM16, copy.opcode)
                assertEquals("$version: the copy reads this", self, (copy as TwoRegisterInstruction).registerB)
                assertEquals(copy.registerA, invoke.registerC)
                assertTrue("$version: the copy lands in a local", copy.registerA < body.registerCount - 2)
            }
        }
    }

    @Test
    fun `the story cell goes to the extension first with an item that can say whose it is`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val native = bindOf(version, classes, STORY_INBOX_CELL, StoryInboxBindFingerprint)
            assertFalse("$version: the story bind is static", AccessFlags.STATIC.isSet(native.accessFlags))
            assertEquals("$version: the story bind takes the item and its payloads", 2, native.parameterTypes.size)

            val cast = native.implementation!!.instructions.first { it.opcode == Opcode.CHECK_CAST }
            val itemType = cast.getReference<TypeReference>()!!.type
            val item = classes[itemType]
            assertNotNull("$version: no $itemType", item)
            for ((name, returns) in listOf(
                "isUnfollow" to "Z",
                "isMe" to "Z",
                "getUser" to "Lcom/ss/android/ugc/aweme/profile/model/User;",
            )) {
                assertTrue(
                    "$version: $itemType has no $name()",
                    item!!.methods.any {
                        it.name == name && it.returnType == returns && it.parameterTypes.isEmpty() &&
                            !AccessFlags.STATIC.isSet(it.accessFlags)
                    },
                )
            }

            val (first, body) = hooked(native) { reportInboxStoryBind("Hide inbox items") }
            val call = first.getReference<MethodReference>()!!
            assertEquals(FILTER, call.definingClass)
            assertEquals("onStoryCellBound", call.name)
            assertEquals(
                listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
                call.parameterTypes.map(CharSequence::toString),
            )
            val registers = first as FiveRegisterInstruction
            assertEquals("$version: the cell and the item go over", 2, registers.registerCount)
            assertEquals(body.registerCount - 3, registers.registerC)
            assertEquals(body.registerCount - 2, registers.registerD)
        }
    }

    @Test
    fun `the Following feed's story cell goes to the extension first with an item that says its uid`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val native = bindOf(version, classes, STORY_SKYLIGHT_CELL, StorySkylightBindFingerprint)
            assertFalse("$version: the story bind is static", AccessFlags.STATIC.isSet(native.accessFlags))
            assertEquals("$version: the story bind takes the item and its payloads", 2, native.parameterTypes.size)

            val cast = native.implementation!!.instructions.first { it.opcode == Opcode.CHECK_CAST }
            val itemType = cast.getReference<TypeReference>()!!.type
            val item = classes[itemType]
            assertNotNull("$version: no $itemType", item)
            for ((name, returns) in listOf(
                "isUnfollow" to "Z",
                "getUid" to "Ljava/lang/String;",
                "getUser" to "Lcom/ss/android/ugc/aweme/profile/model/User;",
            )) {
                assertTrue(
                    "$version: $itemType has no $name()",
                    item!!.methods.any {
                        it.name == name && it.returnType == returns && it.parameterTypes.isEmpty() &&
                            !AccessFlags.STATIC.isSet(it.accessFlags)
                    },
                )
            }

            val (first, body) = hooked(native) { reportInboxStoryBind("Hide inbox items") }
            val call = first.getReference<MethodReference>()!!
            assertEquals(FILTER, call.definingClass)
            assertEquals("onStoryCellBound", call.name)
            val registers = first as FiveRegisterInstruction
            assertEquals("$version: the cell and the item go over", 2, registers.registerCount)
            assertEquals(body.registerCount - 3, registers.registerC)
            assertEquals(body.registerCount - 2, registers.registerD)
        }
    }

    /**
     * #449: the full-screen viewer each tray opens maps the tray's items to its pages one at a time,
     * and its list skips an item the mapping answers null for. The guard asks the extension about
     * the item first and answers that null for a dropped one; a kept one runs TikTok's own mapping.
     */
    @Test
    fun `each story viewer's page mapping asks the extension first and answers null for a dropped item`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((type, fingerprint) in listOf(
                INBOX_STORY_LIST_MODEL to InboxStoryPageFingerprint,
                FEED_STORY_LIST_MODEL to FeedStoryPageFingerprint,
            )) {
                val classDef = classes[type]
                assertNotNull("$version: no $type", classDef)
                val taken = classDef!!.methods.filter { fingerprint.takes(it, classDef) }
                assertEquals("$version: $type mappings matched ${taken.map { it.name }}", 1, taken.size)
                val native = taken.single()
                assertEquals(1, native.parameterTypes.size)
                val stock = native.implementation!!.instructions.toList()
                assertTrue(
                    "$version: $type's mapping answers null for an item it has no story for",
                    stock.withIndex().any { (index, instruction) ->
                        instruction.opcode == Opcode.RETURN_OBJECT && stock.subList(0, index).any {
                            it.opcode == Opcode.CONST_4 && (it as OneRegisterInstruction).registerA ==
                                (instruction as OneRegisterInstruction).registerA && (it as NarrowLiteralInstruction).narrowLiteral == 0
                        }
                    },
                )

                val patched = MutableMethod(native).apply { dropSuggestedStoryPages("Hide inbox items") }
                val after = patched.implementation!!.instructions.toList()
                val call = after[0] as RegisterRangeInstruction
                val target = after[0].getReference<MethodReference>()!!
                assertEquals(FILTER, target.definingClass)
                assertEquals("dropStoryPage", target.name)
                assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
                assertEquals("Z", target.returnType)
                assertEquals("$version: $type hands over its item", native.implementation!!.registerCount - 1, call.startRegister)
                assertEquals(1, call.registerCount)
                assertEquals(Opcode.MOVE_RESULT, after[1].opcode)
                assertEquals(Opcode.IF_EQZ, after[2].opcode)
                assertEquals("$version: a kept item runs TikTok's own mapping", 5, (after[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals(Opcode.CONST_4, after[3].opcode)
                assertEquals(0, (after[3] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals(Opcode.RETURN_OBJECT, after[4].opcode)
                assertEquals((after[3] as OneRegisterInstruction).registerA, (after[4] as OneRegisterInstruction).registerA)
                assertEquals(Opcode.NOP, after[5].opcode)
                assertEquals(stock.map { it.opcode }, after.drop(6).map { it.opcode })
                assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched))
            }
        }
    }

    /**
     * #449: behind one of TikTok's experiments the Inbox viewer reads its stories straight from the
     * tray's data, past the mapping. Its model goes to the extension as the list is read, and each
     * list it returns goes through the extension's filter in a block after the body, the way the
     * Following feed's loader is filtered, so TikTok's own code and labels keep their places.
     */
    @Test
    fun `the Inbox viewer's list goes to the extension and every list it returns is filtered`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val classDef = classes[INBOX_STORY_LIST_MODEL]
            assertNotNull("$version: no $INBOX_STORY_LIST_MODEL", classDef)
            val taken = classDef!!.methods.filter { InboxStoryListFingerprint.takes(it, classDef) }
            assertEquals("$version: list reads matched ${taken.map { it.name }}", 1, taken.size)
            val native = taken.single()
            val stock = native.implementation!!.instructions.toList()
            val returns = stock.indices.filter { stock[it].opcode == Opcode.RETURN_OBJECT }
            assertTrue("$version: the list read returns nothing", returns.isNotEmpty())

            val patched = MutableMethod(native).apply { filterStoryViewerList("Hide inbox items") }
            val after = patched.implementation!!.instructions.toList()
            val read = after[0].getReference<MethodReference>()!!
            assertEquals(FILTER, read.definingClass)
            assertEquals("onStoryListRead", read.name)
            assertEquals(listOf("Ljava/lang/Object;"), read.parameterTypes.map(CharSequence::toString))
            assertEquals(
                "$version: the model goes over",
                native.implementation!!.registerCount - 1,
                (after[0] as FiveRegisterInstruction).registerC,
            )
            fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode
            val body = after.subList(1, stock.size + 1)
            assertEquals(
                "$version: TikTok's body, each return now a jump",
                stock.map { if (it.opcode == Opcode.RETURN_OBJECT) Opcode.GOTO else it.opcode },
                body.map { kind(it.opcode) },
            )
            for (index in returns) {
                val register = (stock[index] as OneRegisterInstruction).registerA
                val block = (body[index] as BuilderOffsetInstruction).target.location.index
                assertTrue("$version: the return at $index jumps past TikTok's body", block > stock.size)
                val filter = after[block] as RegisterRangeInstruction
                val pages = after[block].getReference<MethodReference>()!!
                assertEquals(FILTER, pages.definingClass)
                assertEquals("storyPages", pages.name)
                assertEquals(listOf("Ljava/util/List;"), pages.parameterTypes.map(CharSequence::toString))
                assertEquals("Ljava/util/List;", pages.returnType)
                assertEquals("$version: the return at $index hands over its own list", register, filter.startRegister)
                assertEquals(1, filter.registerCount)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, after[block + 1].opcode)
                assertEquals(register, (after[block + 1] as OneRegisterInstruction).registerA)
                assertEquals(Opcode.RETURN_OBJECT, after[block + 2].opcode)
                assertEquals(register, (after[block + 2] as OneRegisterInstruction).registerA)
            }
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched))
        }
    }

    /**
     * #449: the LIVE circles in the tray above the Following feed, for Stories tray shows and Story
     * circle size. Each class TikTok picks between binds its own item; only the cell goes over.
     */
    @Test
    fun `each Following tray LIVE cell goes to the extension first and its bind keeps its body`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            for ((type, fingerprint) in FOLLOWING_LIVE_CELLS.zip(FollowingLiveBindFingerprints)) {
                val native = bindOf(version, classes, type, fingerprint)
                assertFalse("$version: $type's bind is static", AccessFlags.STATIC.isSet(native.accessFlags))
                assertEquals("$version: $type", 1, native.parameterTypes.size)
                val body = native.implementation!!
                val before = body.instructions.filter { it.opcode != Opcode.NOP }
                val method = MutableMethod(native)
                method.reportTrayLiveBind("Hide inbox items")
                val after = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
                // A bind whose frame is too big for a plain call to name the cell (one of them on
                // 48.1.3) copies it into a local first, which nothing holds yet at the top.
                val call = after.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC }
                assertTrue("$version: $type's call comes first, after at most one copy", call in 0..1)
                assertEquals("$version: $type's bind follows untouched",
                    before.map { it.opcode }, after.drop(call + 1).map { it.opcode })
                val target = after[call].getReference<MethodReference>()!!
                assertEquals(FILTER, target.definingClass)
                assertEquals("onTrayLiveCellBound", target.name)
                assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
                val invoke = after[call] as FiveRegisterInstruction
                assertEquals("$version: $type hands over the cell", 1, invoke.registerCount)
                val self = body.registerCount - 2
                if (call == 0) {
                    assertEquals(self, invoke.registerC)
                } else {
                    val copy = after[0]
                    assertEquals(Opcode.MOVE_OBJECT_FROM16, copy.opcode)
                    assertEquals("$version: $type's copy reads the cell", self, (copy as TwoRegisterInstruction).registerB)
                    assertEquals(copy.registerA, invoke.registerC)
                    assertTrue("$version: $type's copy lands in a local", copy.registerA < self)
                }
            }
        }
    }

    /** Hooks a copy of [native] and checks the hook is the one new instruction, ahead of TikTok's body. */
    private fun hooked(
        native: com.android.tools.smali.dexlib2.iface.Method,
        hook: MutableMethod.() -> Unit,
    ): Pair<com.android.tools.smali.dexlib2.iface.instruction.Instruction, com.android.tools.smali.dexlib2.iface.MethodImplementation> {
        val before = native.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
        val method = MutableMethod(native)
        method.hook()
        val after = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
        assertEquals(Opcode.INVOKE_STATIC, after.first().opcode)
        assertEquals(before.size + 1, after.size)
        assertEquals(before.map { it.opcode }, after.drop(1).map { it.opcode })
        return after.first() to native.implementation!!
    }

    private fun bindOf(
        version: String,
        classes: Map<String, ClassDef>,
        type: String,
        fingerprint: Fingerprint,
    ): com.android.tools.smali.dexlib2.iface.Method {
        val classDef = classes[type]
        assertNotNull("$version: no $type", classDef)
        val taken = classDef!!.methods.filter { fingerprint.takes(it, classDef) }
        assertEquals("$version: $type binds matched ${taken.map { it.name }}", 1, taken.size)
        assertEquals("onBindItemView", taken.single().name)
        return taken.single()
    }

    private val cellTypes = setOf(
        INBOX_LIVE_CELL, INBOX_LIVE_DOUBLE_CELL, WIDGET_GUIDE_CELL, THOUGHT_INBOX_CELL, STORY_INBOX_CELL, STORY_SKYLIGHT_CELL,
    ) + FOLLOWING_LIVE_CELLS

    /** The cells and the two story viewers' models, then each class a cell casts its item to and that class's superclasses. */
    private fun classesOf(apk: java.io.File): Map<String, ClassDef> {
        val found = HashMap<String, ClassDef>()
        var wanted: Set<String> = cellTypes + setOf(INBOX_STORY_LIST_MODEL, FEED_STORY_LIST_MODEL)
        repeat(4) {
            if (wanted.isEmpty()) return found
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    if (classDef.type in wanted) found.putIfAbsent(classDef.type, classDef)
                }
            }
            wanted = found.values.flatMap { classDef ->
                val casts = if (classDef.type in cellTypes) {
                    classDef.methods.flatMap { method ->
                        method.implementation?.instructions?.filter { it.opcode == Opcode.CHECK_CAST }
                            ?.mapNotNull { it.getReference<TypeReference>()?.type } ?: emptyList()
                    }
                } else {
                    emptyList()
                }
                casts + listOfNotNull(classDef.superclass)
            }.filter { it !in found && it.startsWith("L") && !it.startsWith("Ljava/") && !it.startsWith("Landroid") }.toSet()
        }
        return found
    }
}
