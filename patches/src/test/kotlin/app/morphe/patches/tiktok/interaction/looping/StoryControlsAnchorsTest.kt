package app.morphe.patches.tiktok.interaction.looping

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.takes
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Story controls hooks, held to each declared build: one enum declares all five of the story
 * play mode constants, the real-named story pager reads a field of that enum (the mode the loop
 * switch swaps), and the pager has the one onPlayCompleted(String) the photo hold stands in front
 * of, with registers to spare below its parameters.
 */
class StoryControlsAnchorsTest {
    @Test
    fun `the story pager reads one play mode enum and has one play completed callback`() {
        Fixtures.forEachDeclared { apk ->
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.asSequence()
                .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
                .filter { it.type == STORY_PAGER || isStoryPlayModeEnum(it) }
                .toList()
            val enums = classes.filter(::isStoryPlayModeEnum)
            assertEquals("$apk: play mode enums ${enums.map { it.type }}", 1, enums.size)
            val pager: ClassDef? = classes.firstOrNull { it.type == STORY_PAGER }
            assertNotNull("$apk: no $STORY_PAGER", pager)

            val reads = pager!!.methods.sumOf { method ->
                method.implementation?.instructions?.playModeReads(enums.single().type)?.size ?: 0
            }
            assertTrue("$apk: the pager reads its play mode $reads time(s)", reads >= 1)

            val completed = pager.playCompletedMethod()
            assertNotNull("$apk: no onPlayCompleted(String) on the pager", completed)
            val registers = completed!!.implementation!!.registerCount
            assertTrue("$apk: onPlayCompleted has $registers register(s), none free below p0 and p1", registers >= 3)
        }
    }

    /**
     * Show likes on stories (#586): the story like button has the one bind the hook goes in
     * front of, an instance method taking the item, and its view is reachable through the
     * real-named getContentView(). A like of your own reaches the count because the like
     * button's view model writes the new count into the story's statistics.
     */
    @Test
    fun `the story like button has one bind, a content view and a like that writes the count`() {
        val viewModel = "Lcom/ss/android/ugc/aweme/feed/assem/digg/VideoDiggVM;"
        val setCount = "Lcom/ss/android/ugc/aweme/feed/model/AwemeStatistics;->setDiggCount(J)V"
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val byType = classes.associateBy { it.type }

            val binds = classes.flatMap { classDef ->
                classDef.methods.filter { StoryLikeBindFingerprint.takes(it, classDef) }.map { classDef to it }
            }
            assertEquals("$version: story like binds ${binds.map { "${it.first.type}->${it.second.name}" }}", 1, binds.size)
            val (owner, bind) = binds.single()
            assertEquals(STORY_LIKE_BUTTON, owner.type)
            assertTrue("$version: the bind became static", !AccessFlags.STATIC.isSet(bind.accessFlags))
            assertEquals(listOf("Ljava/lang/Object;"), bind.parameterTypes.map { it.toString() })

            fun contentGetter(type: String?): Boolean {
                val classDef = type?.let { byType[it] } ?: return false
                return classDef.methods.any {
                    it.name == "getContentView" && it.parameterTypes.isEmpty() &&
                        it.returnType == "Landroid/view/View;" && AccessFlags.PUBLIC.isSet(it.accessFlags)
                } || contentGetter(classDef.superclass)
            }
            assertTrue("$version: $STORY_LIKE_BUTTON has no getContentView()", contentGetter(STORY_LIKE_BUTTON))

            val writes = byType[viewModel]?.methods?.count { method ->
                method.implementation?.instructions?.any {
                    (it as? ReferenceInstruction)?.reference?.let { ref -> ref is MethodReference && ref.toString() == setCount } == true
                } == true
            } ?: 0
            assertTrue("$version: $viewModel never writes a like count", writes >= 1)
        }
    }
}
