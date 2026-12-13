package app.morphe.patches.tiktok.misc.comment

import app.morphe.Fixtures
import app.morphe.takes
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.translation.CommentListLoadedFingerprint
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import org.junit.Assert.*
import org.junit.Test

class CommentResponseOwnershipFixturesTest {
    @Test fun `native request ownership survives register hoisting and captures the video id`() {
        Fixtures.forEachDeclared { apk ->
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }
            val response = classes.flatMap { owner ->
                owner.methods.filter { CommentListLoadedFingerprint.takes(it, owner) }
            }.single()
            val method = MutableMethod(response)
            val requested = method.requestedVideoParameter()
            assertEquals("Ljava/lang/String;", response.parameterTypes[requested - 1])
            // The exact target passes the video's id as p4, distinct from the other String inputs.
            assertEquals(4, requested)
            val publisher = classes.single { owner -> owner.methods.any { ctor ->
                ctor.name == "<init>" && ctor.parameterTypes.take(3) ==
                    listOf(response.definingClass, "Z", "Ljava/util/List;") &&
                    ctor.parameterTypes.count { it == "Lcom/ss/android/ugc/aweme/comment/model/CommentItemList;" } == 1 &&
                    ctor.parameterTypes.last() == "Ljava/lang/String;"
            } }
            val capture = capturedRequestField(publisher.methods.single { it.name == "<init>" })
            val invoke = publisher.methods.single { it.name == "invoke" && it.parameterTypes.isEmpty() }
            assertTrue(invoke.implementation!!.instructions.any { it.getReference<FieldReference>() == capture })
            // Reject a changed parameter contract instead of silently guarding a different String.
            method.addInstructions(0, "const/16 p$requested, 0x0")
            assertThrows(PatchException::class.java) { method.requestedVideoParameter() }
        }
    }
}
