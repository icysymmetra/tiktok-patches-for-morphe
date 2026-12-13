/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.theme

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Like color, Save color and the accent pick's follow plus and unread badges (#591), switched in
 * Hushfeed settings. On each declared build, Lottie opens the like and save animations and their
 * pictures through the extension, TikTok's icon drawable hands the extension each picture before
 * keeping it, and the line the extension reads names files the build has.
 */
class ReactionPickHooksTest {
    @Test
    fun `each declared build's Lottie opens its animations and pictures through the extension`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val methods = allMethods(apk)
            val assetLoaders = methods.filter { it.isLottieAssetLoader() }
            val imageLoaders = methods.filter { it.isLottieImageLoader() }
            assertTrue("$version: no Lottie asset loader", assetLoaders.isNotEmpty())
            assertTrue("$version: no Lottie picture loader", imageLoaders.isNotEmpty())
            for (method in assetLoaders + imageLoaders) {
                val label = "$version ${method.definingClass}->${method.name}"
                val before = method.implementation!!.instructions.toList()
                val opens = before.assetOpens()
                val hooked = MutableMethod(method)
                hooked.openAssetsThroughReactionPick(opens)
                val after = hooked.implementation!!.instructions.toList()
                assertEquals("$label: one call for another, nothing added", before.size, after.size)
                assertTrue("$label: TikTok still opens an asset itself", after.assetOpens().isEmpty())
                for (index in before.indices) {
                    if (index !in opens) {
                        assertEquals("$label: TikTok's own instruction at $index", before[index].opcode, after[index].opcode)
                        continue
                    }
                    val stock = before[index] as FiveRegisterInstruction
                    val call = after[index] as FiveRegisterInstruction
                    assertEquals("$label: the extension's open", Opcode.INVOKE_STATIC, call.opcode)
                    val reference = call.getReference<MethodReference>()!!
                    assertEquals(REACTION_PICK_EXTENSION, reference.definingClass)
                    assertEquals("open", reference.name)
                    assertEquals(listOf("Landroid/content/res/AssetManager;", "Ljava/lang/String;"), reference.parameterTypes.map(Any::toString))
                    assertEquals("Ljava/io/InputStream;", reference.returnType)
                    assertEquals("$label: TikTok's asset manager", stock.registerC, call.registerC)
                    assertEquals("$label: and the path it asked for", stock.registerD, call.registerD)
                    assertEquals(2, call.registerCount)
                    assertEquals("$label: the stream is TikTok's to read", Opcode.MOVE_RESULT_OBJECT, after[index + 1].opcode)
                }
                assertNoNewProblems(label, method, hooked)
            }
        }
    }

    @Test
    fun `each declared build's icon drawable hands its picture to the extension before keeping it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val tux = classes(apk).singleOrNull { it.type == TUX_ICON_DRAWABLE }
            assertNotNull("$version: no $TUX_ICON_DRAWABLE", tux)
            val constructor = tux!!.tuxIconConstructor()
            assertNotNull("$version: no (Context, int) constructor", constructor)
            val keep = constructor!!.tuxIconKeep()
            assertNotNull("$version: the constructor keeps no picture right before its icon id", keep)
            keep!!
            val before = constructor.implementation!!.instructions.toList()
            val store = before[keep.store] as TwoRegisterInstruction
            assertEquals(Opcode.IPUT_OBJECT, before[keep.store].opcode)
            assertEquals("$version: the picture is the one stored", store.registerA, keep.value)
            assertEquals(store.registerB, keep.owner)
            assertEquals("$version: the id is the constructor's int", constructor.implementation!!.registerCount - 1, keep.id)
            assertEquals(keep.id, (before[keep.store + 1] as TwoRegisterInstruction).registerA)
            assertEquals(
                "$version: only the constructor keeps a picture there",
                listOf(constructor.name),
                tux.methods.filter { method ->
                    method.implementation?.instructions?.any {
                        it.opcode == Opcode.IPUT_OBJECT && it.getReference<FieldReference>() == keep.field
                    } == true
                }.map { it.name },
            )

            val hooked = MutableMethod(constructor)
            val landings = hooked.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                .associateWith { it.target.location.instruction }
            hooked.keepTuxIconThroughReactionPick(keep)
            val after = hooked.implementation!!.instructions.toList()
            assertEquals("$version: three instructions", code(before).size + 3, code(after).size)
            val call = after[keep.store + 1] as FiveRegisterInstruction
            assertEquals(Opcode.INVOKE_STATIC, call.opcode)
            val reference = call.getReference<MethodReference>()!!
            assertEquals(REACTION_PICK_EXTENSION, reference.definingClass)
            assertEquals("icon", reference.name)
            assertEquals(listOf("Landroid/graphics/drawable/Drawable;", "I"), reference.parameterTypes.map(Any::toString))
            assertEquals(listOf(keep.value, keep.id), listOf(call.registerC, call.registerD))
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[keep.store + 2].opcode)
            assertEquals(keep.value, (after[keep.store + 2] as OneRegisterInstruction).registerA)
            val again = after[keep.store + 3] as TwoRegisterInstruction
            assertEquals(Opcode.IPUT_OBJECT, after[keep.store + 3].opcode)
            assertEquals("$version: what comes back is what's kept", keep.field, after[keep.store + 3].getReference<FieldReference>())
            assertEquals(listOf(keep.value, keep.owner), listOf(again.registerA, again.registerB))
            assertEquals(
                "$version: TikTok's own code round the hook",
                code(before).map { it.opcode },
                code(after.take(keep.store + 1) + after.drop(keep.store + 4)).map { it.opcode },
            )
            for ((branch, target) in landings) {
                assertSame("$version: a branch still lands where TikTok aimed it", target, branch.target.location.instruction)
            }
            assertTrue("$version: nothing branches onto the hook", landings.values.none { it === after[keep.store + 1] })
            assertNoNewProblems(version, constructor, hooked)
        }
    }

    @Test
    fun `each declared build's home screen hands its tab badges to the extension before the bar gets them`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val cache = classes(apk).singleOrNull { it.type == PRE_DRAWABLE_INFLATE }
            assertNotNull("$version: no $PRE_DRAWABLE_INFLATE", cache)
            val getter = cache!!.preDrawableGetter()
            assertNotNull("$version: no (int, Context) getter that falls back to Context.getDrawable", getter)
            getter!!
            val before = getter.implementation!!.instructions.toList()
            val returns = before.indices.filter { before[it].opcode == Opcode.RETURN_OBJECT }
            assertTrue("$version: the getter has two returns (cached copy, then made ahead or loaded)", returns.size >= 2)
            val id = getter.implementation!!.registerCount - 2

            val hooked = MutableMethod(getter)
            val landings = hooked.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                .associateWith { it.target.location.instruction }
            assertTrue("$version: something branches straight to a return", landings.values.any { it?.opcode == Opcode.RETURN_OBJECT })
            hooked.passHomeBadgesThroughReactionPick()
            val after = hooked.implementation!!.instructions.toList()
            assertEquals("$version: two instructions per return", code(before).size + 2 * returns.size, code(after).size)
            val hookedReturns = after.indices.filter { after[it].opcode == Opcode.RETURN_OBJECT }
            assertEquals(returns.size, hookedReturns.size)
            for (at in hookedReturns) {
                val returned = (after[at] as OneRegisterInstruction).registerA
                val call = after[at - 2] as FiveRegisterInstruction
                assertEquals("$version: the extension's call right before return $at", Opcode.INVOKE_STATIC, call.opcode)
                val reference = call.getReference<MethodReference>()!!
                assertEquals(REACTION_PICK_EXTENSION, reference.definingClass)
                assertEquals("homeBadge", reference.name)
                assertEquals(listOf("Landroid/graphics/drawable/Drawable;", "I"), reference.parameterTypes.map(Any::toString))
                assertEquals("$version: what's returned and the id asked for", listOf(returned, id), listOf(call.registerC, call.registerD))
                assertEquals(Opcode.MOVE_RESULT_OBJECT, after[at - 1].opcode)
                assertEquals(returned, (after[at - 1] as OneRegisterInstruction).registerA)
            }
            assertEquals(
                "$version: TikTok's own code round the hooks",
                code(before).map { it.opcode },
                code(after.filterIndexed { index, _ -> hookedReturns.none { index == it - 2 || index == it - 1 } }).map { it.opcode },
            )
            for ((branch, target) in landings) {
                val now = branch.target.location.instruction
                if (target?.opcode == Opcode.RETURN_OBJECT) {
                    assertEquals("$version: a branch to a return runs the hook first", Opcode.INVOKE_STATIC, now?.opcode)
                    assertEquals("homeBadge", now!!.getReference<MethodReference>()!!.name)
                } else {
                    assertSame("$version: a branch still lands where TikTok aimed it", target, now)
                }
            }
            assertNoNewProblems(version, getter, hooked)
            assertEquals(
                "$version: only one getter of that shape takes the hook",
                1,
                cache.methods.count { it.returnType == "Landroid/graphics/drawable/Drawable;" && it.parameterTypes.map(Any::toString) == listOf("I", "Landroid/content/Context;") &&
                    it.implementation?.instructions?.any { i -> i.getReference<MethodReference>()?.name == "getDrawable" } == true },
            )
        }
    }

    @Test
    fun `the line the extension reads names files each declared build has`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val table = FixtureResourceTable(apk)
            val facts = parse(reactionPickFacts(version, "#FE2C55", "#FACE15", "#FE2C55"))
            assertEquals(
                listOf("like", "save", "accent", "likeIcons", "likeFiles", "saveIcons", "saveFiles", "followIcons", "badges"),
                facts.keys.toList(),
            )
            assertEquals(listOf("#FE2C55"), facts["like"])
            assertEquals(listOf("#FACE15"), facts["save"])
            for (key in listOf("likeIcons", "saveIcons", "followIcons", "badges")) {
                assertTrue("$version: $key is empty", facts.getValue(key).isNotEmpty())
                for (name in facts.getValue(key)) {
                    val type = name.substringBefore('/')
                    val ids = when (type) {
                        "raw" -> table.rawIds
                        "drawable" -> table.drawableIds
                        else -> error("$version: $name is neither raw nor drawable")
                    }
                    assertNotNull("$version: no $name", ids[name.substringAfter('/')])
                }
            }
            ZipFile(apk).use { zip ->
                for (key in listOf("likeFiles", "saveFiles")) {
                    assertTrue("$version: $key is empty", facts.getValue(key).isNotEmpty())
                    for (path in facts.getValue(key)) assertNotNull("$version: no assets/$path", zip.getEntry("assets/$path"))
                }
            }
            assertEquals("the follow plus follows the wallpaper", emptyList<String>(), parse(reactionPickFacts(version, "#FE2C55", "#FACE15", null))["accent"])
        }
    }

    @Test
    fun `the line goes into the extension's stub and an unread build is refused`() {
        val facts = reactionPickFacts("48.1.3", "#2D7FF9", "#FACE15", "#FE2C55")
        val stub = MutableMethod(
            ImmutableMethod(
                REACTION_PICK_EXTENSION, "patchedFacts", listOf(), "Ljava/lang/String;",
                AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(
                    1,
                    listOf(
                        ImmutableInstruction21c(Opcode.CONST_STRING, 0, ImmutableStringReference("")),
                        ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0),
                    ),
                    null,
                    null,
                ),
            ),
        )
        stub.writeReactionPickFacts(facts)
        val written = stub.implementation!!.instructions.toList()
        assertEquals(Opcode.CONST_STRING, written[0].opcode)
        assertEquals(facts, written[0].getReference<StringReference>()!!.string)
        assertEquals(Opcode.RETURN_OBJECT, written[1].opcode)
        assertEquals(0, (written[1] as OneRegisterInstruction).registerA)

        try {
            stub.writeReactionPickFacts("like=\"x")
            fail("a quote went into smali")
        } catch (refusal: PatchException) {
            assertTrue(refusal.message, refusal.message!!.startsWith("Accent color: "))
        }
        try {
            reactionPickFacts("47.6.3", "#2D7FF9", "#FACE15", "#FE2C55")
            fail("an unread build was accepted")
        } catch (refusal: PatchException) {
            assertTrue(refusal.message, refusal.message!!.contains("TikTok 47.6.3"))
        }
    }

    private fun parse(facts: String): Map<String, List<String>> =
        facts.split(';').associate { entry ->
            entry.substringBefore('=') to entry.substringAfter('=').split(',').filter { it.isNotEmpty() }
        }

    /** The method's code with alignment nops left out, which move when the code before them does. */
    private fun code(instructions: List<Instruction>): List<Instruction> = instructions.filter { it.opcode != Opcode.NOP }

    /** The hook adds nothing ART's verifier would refuse that TikTok's own code didn't already have. */
    private fun assertNoNewProblems(label: String, stock: Method, hooked: Method) {
        val known = BridgeTypeFlow.check(stock).map { it.message }.toSet()
        assertEquals("$label: register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
    }

    private fun classes(apk: File): List<ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        return container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }
    }

    private fun allMethods(apk: File): List<Method> =
        classes(apk).asSequence().flatMap { it.methods.asSequence() }.filter { it.implementation != null }.toList()
}
