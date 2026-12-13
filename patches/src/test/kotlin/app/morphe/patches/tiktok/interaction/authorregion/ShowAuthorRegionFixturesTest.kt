package app.morphe.patches.tiktok.interaction.authorregion

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.patches.tiktok.misc.inbox.MainActivityOnCreateFingerprint
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Both windows the country is shown in are hooked where they're created, on every declared host. */
class ShowAuthorRegionFixturesTest {
    @Test
    fun `the feed and the detail page each have one onCreate to install from`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.asSequence()
                .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
                .toList()
            val expected = mapOf(
                MainActivityOnCreateFingerprint to "Lcom/ss/android/ugc/aweme/main/MainActivity;->onCreate",
                DetailActivityOnCreateFingerprint to "Lcom/ss/android/ugc/aweme/detail/ui/DetailActivity;->onCreate",
            )
            for ((fingerprint, method) in expected) {
                val taken = classes.flatMap { classDef ->
                    classDef.methods.filter { fingerprint.takes(it, classDef) }.map { "${classDef.type}->${it.name}" }
                }
                assertEquals(version, listOf(method), taken)
            }
        }
    }

    /**
     * The story viewer's country (#572) rests on three things TikTok could change: the viewer's
     * title slot holds the feed's own creator row, that row has one bind that reads its Object as
     * the bound VideoItemParams, and the row's view is reachable through its real-named getter.
     */
    @Test
    fun `the story viewer shows the feed's creator row, whose bind is found once`() {
        val row = "Lcom/ss/android/ugc/aweme/feed/assem/videoauthorinfo/VideoAuthorInfoRelationAssem;"
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val byType = classes.associateBy { it.type }

            // The slot TikTok's story top area names for its first row's title, and the component it puts there.
            val slots = classes.filter { classDef ->
                classDef.methods.any { method ->
                    method.returnType == "Ljava/lang/String;" && method.implementation?.instructions?.any {
                        it.opcode == Opcode.CONST_STRING &&
                            it.getReference<StringReference>()?.string == "top_story_center_row_one_container_title"
                    } == true
                }
            }
            assertEquals("$version: story title slots", 1, slots.size)
            val placed = slots.single().methods.flatMap { method ->
                method.implementation?.instructions?.filter { it.opcode == Opcode.CONST_CLASS }
                    ?.mapNotNull { it.getReference<TypeReference>()?.type }.orEmpty()
            }
            assertEquals("$version: what the story title slot holds", listOf(row), placed)

            val binds = classes.flatMap { classDef ->
                classDef.methods.filter { AuthorRowBindFingerprint.takes(it, classDef) }.map { classDef to it }
            }
            assertEquals("$version: creator row binds", 1, binds.size)
            val (owner, bind) = binds.single()
            assertEquals(row, owner.type)
            // The hook hands over p0 and p1 as a range: an instance method whose one parameter is the item.
            assertTrue("$version: the row's bind became static", !AccessFlags.STATIC.isSet(bind.accessFlags))
            assertEquals(listOf("Ljava/lang/Object;"), bind.parameterTypes.map { it.toString() })

            fun containerGetter(type: String?): Boolean {
                val classDef = type?.let { byType[it] } ?: return false
                return classDef.methods.any {
                    it.name == "getContainerView" && it.parameterTypes.isEmpty() &&
                        it.returnType == "Landroid/view/View;" && AccessFlags.PUBLIC.isSet(it.accessFlags)
                } || containerGetter(classDef.superclass)
            }
            assertTrue("$version: $row has no getContainerView()", containerGetter(row))
        }
    }
}
