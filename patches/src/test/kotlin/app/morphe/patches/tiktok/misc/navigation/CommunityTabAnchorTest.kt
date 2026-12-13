/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.navigation

import app.morphe.Fixtures
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Community in the bottom bar (#558) adds no hook. It puts "explore" in the second spot of the
 * layout the Discover tab already edits and takes it out of the top row, and TikTok's own
 * Community tabs do the rest: the bottom one is on while a spot lists "explore", the top one while
 * the top row does. Held to every declared build, so an update that drops either tab or stops
 * reading the layout fails here rather than on a phone.
 */
class CommunityTabAnchorTest {
    @Test
    fun `each declared build has a Community bottom tab that the layout's explore key turns on`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = load(apk)
            val bottom = classes[BOTTOM_PROTOCOL]
            assertNotNull("$version: no $BOTTOM_PROTOCOL", bottom)
            assertEquals("$version: what the bottom tab extends", BOTTOM_TAB_PROTOCOL, bottom!!.superclass)
            assertTrue("$version: the bottom tab's tag", references(bottom.methods).contains(TAG))
            assertTrue(
                "$version: the page the bottom tab opens",
                references(bottom.methods).contains(PAGE),
            )

            val read = fieldsReadFrom(classes, enable(bottom))
            assertTrue("$version: the bottom tab never asks for EXPLORE", read.any { explore(classes, it) })
            assertTrue("$version: the bottom tab never reads the layout's spots", "$TAB_CONFIG->bottomTab" in read.map(::name))
            assertTrue("$version: the bottom tab never reads a spot's key", "$BOTTOM_TAB->bottomTabKey" in read.map(::name))
        }
    }

    @Test
    fun `each declared build turns the Community top tab off with explore out of the top row`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = load(apk)
            val top = classes[TOP_PROTOCOL]
            assertNotNull("$version: no $TOP_PROTOCOL", top)
            assertEquals("$version: what the top tab extends", TOP_TAB_PROTOCOL, top!!.superclass)
            assertTrue("$version: the top tab's tag, which the filter knows", references(top.methods).contains(TAG))

            val read = fieldsReadFrom(classes, enable(top))
            assertTrue("$version: the top tab never asks for EXPLORE", read.any { explore(classes, it) })
            assertTrue("$version: the top tab never reads the row", "$TOP_TAB->topTabList" in read.map(::name))
            assertTrue("$version: the top tab never reads an item's key", "$TOP_TAB_ITEM->topTabKey" in read.map(::name))
        }
    }

    private fun enable(protocol: ClassDef): Method =
        protocol.methods.single { it.name == "enable" && it.parameterTypes.isEmpty() && it.returnType == "Z" }

    /** The tab type TikTok's tabs ask the layout about, an enum constant whose key is "explore". */
    private fun explore(classes: Map<String, ClassDef>, field: FieldReference): Boolean {
        if (field.name != "EXPLORE" || field.type != field.definingClass) return false
        val type = classes[field.definingClass] ?: return false
        return type.superclass == "Ljava/lang/Enum;" &&
            references(type.methods.filter { it.name == "<clinit>" }).contains("explore")
    }

    /** Every field the method reads, and what it calls reads, a few calls deep. */
    private fun fieldsReadFrom(classes: Map<String, ClassDef>, start: Method): List<FieldReference> {
        val read = ArrayList<FieldReference>()
        val seen = HashSet<String>()
        var level = listOf(start)
        repeat(DEPTH) {
            val next = ArrayList<Method>()
            for (method in level) {
                if (!seen.add(key(method))) continue
                val code = method.implementation ?: continue
                for (instruction in code.instructions) {
                    when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                        is FieldReference -> read += reference
                        is MethodReference -> classes[reference.definingClass]?.methods?.firstOrNull {
                            it.name == reference.name && it.returnType == reference.returnType &&
                                it.parameterTypes.map(CharSequence::toString) ==
                                reference.parameterTypes.map(CharSequence::toString)
                        }?.let(next::add)
                        else -> {}
                    }
                }
            }
            level = next
        }
        return read
    }

    private fun key(method: Method) =
        "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

    private fun name(field: FieldReference) = "${field.definingClass}->${field.name}"

    /** The strings and classes the methods load. */
    private fun references(methods: Iterable<Method>): Set<String> = methods.flatMap { method ->
        method.implementation?.instructions?.mapNotNull { instruction ->
            when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                is StringReference -> reference.string
                is TypeReference -> reference.type
                else -> null
            }
        } ?: emptyList()
    }.toSet()

    private fun load(apk: java.io.File): Map<String, ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val classes = HashMap<String, ClassDef>()
        container.dexEntryNames.forEach { entry ->
            container.getEntry(entry)!!.dexFile.classes.forEach { classes.putIfAbsent(it.type, it) }
        }
        return classes
    }

    private companion object {
        const val BOTTOM_PROTOCOL = "Lcom/ss/android/ugc/aweme/explore/entrance/ExploreBottomTabProtocol;"
        const val TOP_PROTOCOL = "Lcom/ss/android/ugc/aweme/explore/entrance/ExploreXTabProtocol;"
        const val BOTTOM_TAB_PROTOCOL = "Lcom/bytedance/tiktok/homepage/mainfragment/BottomTabProtocol;"
        const val TOP_TAB_PROTOCOL = "Lcom/bytedance/tiktok/homepage/mainfragment/TopTabProtocol;"
        const val PAGE = "Lcom/ss/android/ugc/aweme/explore/ui/container/Explore2TabFeedFragment;"
        const val TAB_CONFIG = "Lcom/ss/android/ugc/aweme/experiment/TabConfig;"
        const val BOTTOM_TAB = "Lcom/ss/android/ugc/aweme/experiment/BottomTab;"
        const val TOP_TAB = "Lcom/ss/android/ugc/aweme/experiment/TopTab;"
        const val TOP_TAB_ITEM = "Lcom/ss/android/ugc/aweme/experiment/TopTabItem;"

        /** The tag both tabs carry; the bottom and feed tab filters key on it. */
        const val TAG = "homepage_explore"

        /** enable(), the gate, the layout check, the layout scan, and one call to spare. */
        const val DEPTH = 5
    }
}
