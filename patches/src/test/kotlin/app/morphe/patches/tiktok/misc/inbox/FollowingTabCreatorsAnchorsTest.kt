package app.morphe.patches.tiktok.misc.inbox

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide suggested accounts on the Following tab (#449). When the Following feed comes back empty,
 * TikTok asks for accounts to fill its "Trending creators" grid, and on every declared build the
 * callback that reads that answer is found once. The extension gets the answer right after TikTok
 * casts it, on a path nothing jumps into, and TikTok's own test of it for null follows, so a null
 * from the switch takes the branch that hides the grid and its title.
 */
class FollowingTabCreatorsAnchorsTest {
    @Test
    fun `the Following tab's Trending creators answer goes through the extension before TikTok reads it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val build = Build(apk)
            val taken = build.methods.filter { (classDef, method) ->
                FollowingTabCreatorsAnswerFingerprint.takes(method, classDef)
            }.toList()
            assertEquals("$version: ${taken.map { "${it.first.type}->${it.second.name}" }}", 1, taken.size)

            val native = taken.single().second
            val before = native.implementation!!.instructions.toList()
            val patched = MutableMethod(native)
            val cast = patched.dropFollowingTabCreators()
            val after = patched.implementation!!.instructions.toList()

            assertEquals(Opcode.CHECK_CAST, before[cast].opcode)
            assertEquals(SUPER_ACCOUNT_LIST, before[cast].getReference<TypeReference>()!!.type)
            val answer = (before[cast] as OneRegisterInstruction).registerA

            val call = after[cast + 1]
            assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals("$version: the call reads the cast answer", answer, (call as RegisterRangeInstruction).startRegister)
            assertEquals(1, call.registerCount)
            val target = call.getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/tiktok/inbox/SuggestedAccountCells;", target.definingClass)
            assertEquals("followingTabCreators", target.name)
            assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map { it.toString() })
            assertEquals("Ljava/lang/Object;", target.returnType)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[cast + 2].opcode)
            assertEquals(answer, (after[cast + 2] as OneRegisterInstruction).registerA)
            assertEquals(Opcode.CHECK_CAST, after[cast + 3].opcode)
            assertEquals(answer, (after[cast + 3] as OneRegisterInstruction).registerA)
            assertEquals(SUPER_ACCOUNT_LIST, after[cast + 3].getReference<TypeReference>()!!.type)
            assertEquals("$version: TikTok's code is unchanged around the call",
                before.map { it.opcode }, after.take(cast + 1).map { it.opcode } + after.drop(cast + 4).map { it.opcode })

            // Nothing in the method jumps past the call into the answer's later uses.
            after.forEachIndexed { index, instruction ->
                val landing = (instruction as? BuilderOffsetInstruction)?.target?.location?.index ?: return@forEachIndexed
                assertTrue("$version: [$index] jumps to $landing, past the call", landing !in cast + 1..cast + 4)
            }

            // TikTok's own null test of the answer comes before any read of it, and leads away.
            val test = (cast + 4 until after.size).first { index -> answer in after[index].registersNamed() }
            assertEquals("$version: the first use of the answer is its null test", Opcode.IF_EQZ, after[test].opcode)
            val empty = (after[test] as BuilderOffsetInstruction).target.location.index
            assertTrue("$version: the empty branch lies ahead", empty > test)
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched))
        }
    }

    /**
     * The For You "Follow your friends" prompt (#449) is raised through TikTok's popup layer under
     * the label `follow_your_friends_dialog`, the layer Block popups watches, so it's listed there
     * and dropped once ticked rather than needing a hook of its own.
     */
    @Test
    fun `the Follow your friends prompt is queued through the popup layer Block popups watches`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val build = Build(apk)
            val raised = build.methods.filter { (classDef, method) ->
                classDef.type == "Lcom/ss/android/ugc/aweme/recommend/RecUserPopupInMainActivityController;" &&
                    method.queuesPopup(FOLLOW_YOUR_FRIENDS)
            }.toList()
            assertEquals("$version: ${raised.map { it.second.name }}", 1, raised.size)
        }
    }

    /** Every register the instruction names, read or written. */
    private fun Instruction.registersNamed(): List<Int> = when (this) {
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is ThreeRegisterInstruction -> listOf(registerA, registerB, registerC)
        is TwoRegisterInstruction -> listOf(registerA, registerB)
        is OneRegisterInstruction -> listOf(registerA)
        else -> emptyList()
    }

    private fun Method.queuesPopup(label: String): Boolean {
        val code = implementation?.instructions?.toList() ?: return false
        val load = code.indexOfFirst {
            (it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO) &&
                it.getReference<StringReference>()?.string == label
        }
        if (load < 0) return false
        return code.drop(load + 1).any {
            (it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                it.getReference<MethodReference>()?.let { called ->
                    called.definingClass == POPUP_MANAGER && "Ljava/lang/String;" in called.parameterTypes.map { type -> type.toString() }
                } == true
        }
    }

    private class Build(apk: File) {
        val byType = HashMap<String, ClassDef>()

        init {
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) byType.putIfAbsent(classDef.type, classDef)
            }
        }

        val methods: Sequence<Pair<ClassDef, Method>>
            get() = byType.values.asSequence().flatMap { classDef -> classDef.methods.asSequence().map { classDef to it } }
    }

    private companion object {
        const val SUPER_ACCOUNT_LIST = "Lcom/ss/android/ugc/aweme/friends/model/SuperAccountList;"
        const val POPUP_MANAGER = "Lcom/bytedance/poplayer/core/PopupManager;"
        const val FOLLOW_YOUR_FRIENDS = "follow_your_friends_dialog"
    }
}
