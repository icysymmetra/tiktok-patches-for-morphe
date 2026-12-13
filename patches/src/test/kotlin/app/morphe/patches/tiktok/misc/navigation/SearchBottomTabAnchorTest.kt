/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.navigation

import app.morphe.Fixtures
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search in the bottom bar (#558) adds no hook. The extension's SearchBottomTab puts a view of its
 * own at the end of TikTok's bottom bar, which only works while the bar is what 48.1.3 builds: a
 * horizontal LinearLayout that TikTok clears and refills with one cell per tab, each given a
 * weight of 1 so the cells share the width, and never read back by position (a sixth view there
 * would then be cast to TikTok's tab cell). The cell's icon and name getters are what the Search
 * tab copies its look from. Held to every declared build, so an update that changes the bar fails
 * here rather than on a phone.
 */
class SearchBottomTabAnchorTest {
    @Test
    fun `each declared build refills a LinearLayout bar with evenly weighted tab cells`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = load(apk)
            val (filler, bar) = bar(version, classes)
            val fills = filler.methods.filter { method -> clearedFields(instructions(method)).any { same(it, bar) } }
            assertTrue("$version: ${filler.type} no longer clears its bar", fills.isNotEmpty())
            for (fill in fills) {
                val code = instructions(fill)
                val where = "$version: ${fill.definingClass}->${fill.name}"
                assertTrue(
                    "$where: the cells no longer go into the bar it cleared",
                    fieldsCalled(code, "addView", "(Landroid/view/View;)V").any { same(it, bar) },
                )
                val params = code.indexOfFirst { constructs(it, LINEAR_PARAMS, "(II)") }
                assertTrue("$where: no LinearLayout.LayoutParams(width, height) for the cells", params >= 0)
                val weight = code.indexOfFirst { writes(it, LINEAR_PARAMS, "weight") }
                assertTrue("$where: the cells' weight is no longer set", weight > params)
                val literal = code.subList(params, weight).lastOrNull { it is NarrowLiteralInstruction }
                assertTrue("$where: the cells' weight isn't a constant", literal != null)
                assertEquals(
                    "$where: the cells' weight isn't 1, so a sixth cell wouldn't take an even share",
                    1f, java.lang.Float.intBitsToFloat((literal as NarrowLiteralInstruction).narrowLiteral), 0f,
                )
                assertFalse("$where: the bar now gets a weight sum, which a sixth cell would overflow",
                    code.any { calls(it, "setWeightSum") })
                val cell = referencedTypes(code).mapNotNull(classes::get).filter { type ->
                    type.methods.any { it.name == "getTabIcon" && it.parameterTypes.isEmpty() } &&
                        type.methods.any { it.name == "getTabTitleView" && it.parameterTypes.isEmpty() }
                }
                assertTrue("$where: no tab cell with getTabIcon and getTabTitleView, the Search tab's model", cell.isNotEmpty())
            }
        }
    }

    @Test
    fun `each declared build never reads a bar cell back by position`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = load(apk)
            val (filler, bar) = bar(version, classes)
            val below = superclasses(classes, bar.type).takeWhile { it != LINEAR_LAYOUT }.mapNotNull(classes::get)
            for (type in listOf(filler) + below) {
                val readers = type.methods.filter { method -> instructions(method).any { calls(it, "getChildAt") } }
                assertTrue(
                    "$version: ${type.type} now reads children by position (${readers.map { it.name }}), " +
                        "which could cast the Search tab to TikTok's cell",
                    readers.isEmpty(),
                )
                if (type == filler) continue
                assertFalse(
                    "$version: ${type.type} now measures or lays out the bar itself",
                    type.methods.any { it.name == "onMeasure" || it.name == "onLayout" },
                )
            }
        }
    }

    /** The class whose method logs [TAG_LOG], and the LinearLayout field that method clears. */
    private fun bar(version: String, classes: Map<String, ClassDef>): Pair<ClassDef, FieldReference> {
        val logging = classes.values.flatMap { it.methods }.filter { method ->
            instructions(method).any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == TAG_LOG }
        }
        assertEquals("$version: the methods that log \"$TAG_LOG\"", 1, logging.size)
        val method = logging.single()
        val cleared = clearedFields(instructions(method))
        val bar = cleared.firstOrNull { superclasses(classes, it.type).contains(LINEAR_LAYOUT) }
        assertTrue(
            "$version: ${method.definingClass}->${method.name} no longer clears a LinearLayout field " +
                "(it clears ${cleared.map { it.type }})",
            bar != null,
        )
        return classes.getValue(method.definingClass) to bar!!
    }

    private fun clearedFields(code: List<Instruction>) = fieldsCalled(code, "removeAllViews", "()V")

    private fun instructions(method: Method): List<Instruction> = method.implementation?.instructions?.toList() ?: emptyList()

    /** The fields a call named [name] with [descriptor] is made on: an iget-object of the field just before the call. */
    private fun fieldsCalled(code: List<Instruction>, name: String, descriptor: String): List<FieldReference> {
        val found = ArrayList<FieldReference>()
        for ((index, instruction) in code.withIndex()) {
            val method = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: continue
            if (method.name != name || signature(method) != descriptor) continue
            val read = code.subList(maxOf(0, index - 3), index).lastOrNull {
                it.opcode == Opcode.IGET_OBJECT && (it as ReferenceInstruction).reference is FieldReference
            } ?: continue
            found += (read as ReferenceInstruction).reference as FieldReference
        }
        return found
    }

    private fun same(a: FieldReference, b: FieldReference) =
        a.definingClass == b.definingClass && a.name == b.name && a.type == b.type

    private fun signature(method: MethodReference) =
        method.parameterTypes.joinToString("", "(", ")") { it.toString() } + method.returnType

    private fun constructs(instruction: Instruction, type: String, parameters: String): Boolean {
        val method = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return method.definingClass == type && method.name == "<init>" &&
            method.parameterTypes.joinToString("", "(", ")") { it.toString() } == parameters
    }

    private fun writes(instruction: Instruction, type: String, name: String): Boolean {
        if (instruction.opcode != Opcode.IPUT) return false
        val field = (instruction as ReferenceInstruction).reference as? FieldReference ?: return false
        return field.definingClass == type && field.name == name
    }

    private fun calls(instruction: Instruction, name: String): Boolean =
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.name == name

    private fun referencedTypes(code: List<Instruction>): Set<String> = code.flatMap { instruction ->
        when (val reference = (instruction as? ReferenceInstruction)?.reference) {
            is TypeReference -> listOf(reference.type)
            is MethodReference -> listOf(reference.definingClass) + reference.parameterTypes.map { it.toString() }
            is FieldReference -> listOf(reference.definingClass, reference.type)
            else -> emptyList()
        }
    }.toSet()

    /** [type] and its superclasses, as far as the APK has them, then the first one it doesn't. */
    private fun superclasses(classes: Map<String, ClassDef>, type: String): List<String> {
        val chain = ArrayList<String>()
        var at: String? = type
        while (at != null && chain.size < 12) {
            chain += at
            at = classes[at]?.superclass
        }
        return chain
    }

    private fun load(apk: java.io.File): Map<String, ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val classes = HashMap<String, ClassDef>()
        container.dexEntryNames.forEach { entry ->
            container.getEntry(entry)!!.dexFile.classes.forEach { classes.putIfAbsent(it.type, it) }
        }
        return classes
    }

    private companion object {
        /** The log line in the method that refills the bar, on 48.1.3 X.055v.LJJLIIIJJI. */
        const val TAG_LOG = "updateViewExpWithVirtualItem current bottom tab tag:"
        const val LINEAR_LAYOUT = "Landroid/widget/LinearLayout;"
        const val LINEAR_PARAMS = "Landroid/widget/LinearLayout\$LayoutParams;"
    }
}
