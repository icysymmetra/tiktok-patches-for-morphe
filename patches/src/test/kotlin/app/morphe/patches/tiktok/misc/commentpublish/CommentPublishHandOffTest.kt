package app.morphe.patches.tiktok.misc.commentpublish

import app.morphe.Fixtures
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comment publish diagnostics refuses to patch a build whose publish entry never hands the comment
 * on, and Comment send fix goes down with it. 48.1.3 dropped the request builder call the patch
 * looked for (the release apply step was the first to see it), so every fixture is held to an entry
 * that hands the comment on, and 48.1.3 to both of its routes.
 */
class CommentPublishHandOffTest {
    @Test
    fun `the publish entry hands the comment on in every fixture`() {
        val apks = Fixtures.apks()
        assertTrue("no fixture APKs in ${Fixtures.VARIABLE}", apks.isNotEmpty())
        for (apk in apks) {
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val parts = container.dexEntryNames.flatMap { name ->
                container.getEntry(name)!!.dexFile.classes
                    .filter { it.type.endsWith(PUBLISH_VIEW_MODEL_SUFFIX) }
                    .flatMap { classDef -> classDef.methods.filter { it.isPublishEntryPart() }.map { classDef.type to it } }
            }
            assertTrue("${apk.name}: ${parts.size} publish entry parts", parts.size in 1..2)
            val handOffs = parts.flatMap { (owner, method) ->
                method.implementation!!.instructions.filter { it.isHandOff(owner) }
            }
            assertTrue("${apk.name}: the publish entry never hands the comment on", handOffs.isNotEmpty())
            if (apk.name.contains("_48.1.3-")) {
                assertEquals(
                    "${apk.name}: the text route's coroutine block and the gift route",
                    listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_DIRECT_RANGE),
                    handOffs.map { it.opcode },
                )
            }
        }
    }
}
