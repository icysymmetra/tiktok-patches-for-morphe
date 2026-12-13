package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.Fixtures
import app.morphe.patcher.Fingerprint
import app.morphe.patches.tiktok.profile.RELATION_USER_CELL
import app.morphe.patches.tiktok.profile.RelationCellBindFingerprint
import app.morphe.takes
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Export on someone's Followers and Following lists (#549), held to every declared build: each
 * list screen has one view-made method, one anti-crawler event and one error page for the hooks
 * at their first instruction, nothing jumps back onto that instruction, the list's owner is the
 * one account field the screens share, and the follow list cell binds exactly one row type that
 * holds an account, which is how suggested accounts stay out of the file.
 */
class FollowListExportAnchorsTest {
    private val hooks: List<Triple<Fingerprint, String, String?>> = listOf(
        Triple(FollowersViewFingerprint, FOLLOWERS_SCREEN, "onViewCreated"),
        Triple(FollowingViewFingerprint, FOLLOWING_SCREEN, "onViewCreated"),
        Triple(FollowersAntiCrawlerFingerprint, FOLLOWERS_SCREEN, "onAntiCrawlerEvent"),
        Triple(FollowingAntiCrawlerFingerprint, FOLLOWING_SCREEN, "onAntiCrawlerEvent"),
        Triple(FollowersErrorFingerprint, FOLLOWERS_SCREEN, null),
        Triple(FollowingErrorFingerprint, FOLLOWING_SCREEN, null),
    )

    @Test
    fun `each list screen has one method for every hook, and nothing jumps onto its first instruction`() {
        Fixtures.forEachDeclared { apk ->
            val build = Build(apk)
            for ((fingerprint, screen, name) in hooks) {
                val label = "${apk.name}: ${fingerprint.javaClass.simpleName}"
                val screenClass = build.byType[screen]
                assertNotNull("$label: no $screen", screenClass)
                val taken = build.methods.filter { (classDef, method) -> fingerprint.takes(method, classDef) }.toList()
                assertEquals("$label: ${taken.map { "${it.first.type}->${it.second.name}" }}", 1, taken.size)
                val method = taken.single().second
                assertEquals(label, screen, method.definingClass)
                if (name != null) assertEquals(label, name, method.name)
                assertTrue("$label: something branches onto the first instruction", branchTargets(method).none { it == 0 })
            }
        }
    }

    @Test
    fun `the anti-crawler event is the one TikTok posts for the follow list pages`() {
        Fixtures.forEachDeclared { apk ->
            val build = Build(apk)
            for (fingerprint in listOf(FollowersAntiCrawlerFingerprint, FollowingAntiCrawlerFingerprint)) {
                val method = build.methods.single { (classDef, method) -> fingerprint.takes(method, classDef) }.second
                val strings = method.implementation?.instructions?.toList().orEmpty()
                    .mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
                assertTrue("${apk.name}: ${method.definingClass} checks $strings", strings.any { "/aweme/v1/user/follow" in it })
            }
        }
    }

    @Test
    fun `the list's owner is the one account field both screens share`() {
        Fixtures.forEachDeclared { apk ->
            val build = Build(apk)
            val bases = listOf(FOLLOWERS_SCREEN, FOLLOWING_SCREEN).map { screen ->
                val classDef = build.byType.getValue(screen)
                assertEquals("${apk.name}: $screen declares its own account", 0, classDef.fields.count { it.type == USER })
                classDef.superclass
            }.toSet()
            assertEquals("${apk.name}: the screens' bases $bases", setOf(BASE_RELATION_SCREEN), bases)
            val base = build.byType.getValue(BASE_RELATION_SCREEN)
            assertEquals("${apk.name}: account fields in the base", 1, base.fields.count { it.type == USER })
        }
    }

    @Test
    fun `the follow list cell holds one row type with an account, the type it binds`() {
        Fixtures.forEachDeclared { apk ->
            val build = Build(apk)
            val cell = build.byType.getValue(RELATION_USER_CELL)
            val holding = cell.fields.map { it.type }.filter { type ->
                type != cell.type && type.length > 1 && !type.startsWith("[") && !platform(type) && build.holdsUser(type)
            }.toSet()
            assertEquals("${apk.name}: row types $holding", 1, holding.size)
            val bind = build.methods.single { (classDef, method) -> RelationCellBindFingerprint.takes(method, classDef) }.second
            val first = bind.implementation!!.instructions.first()
            assertEquals(apk.name, Opcode.CHECK_CAST, first.opcode)
            assertEquals(apk.name, holding.single(), ((first as ReferenceInstruction).reference as TypeReference).type)
        }
    }

    /**
     * The export ends when TikTok's list says it has no more (#549): the screen keeps its list
     * view model behind a lazy, the model's state getter hands back a payload, and the payload
     * holds one object whose only field is the yes or no the model's own load-more logs as
     * "hasMore". The extension finds each of these by that shape.
     */
    @Test
    fun `each list screen's view model keeps TikTok's has-more flag where the extension reads it`() {
        Fixtures.forEachDeclared { apk ->
            val build = Build(apk)
            val lazy = build.byType.getValue(VM_LAZY)
            assertTrue("${apk.name}: lazy made test", lazy.methods.any { it.name == "isInitialized" && it.parameterTypes.isEmpty() && it.returnType == "Z" })
            assertTrue("${apk.name}: lazy value", lazy.methods.any { it.name == "getValue" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;" })
            val base = build.byType.getValue(VIEW_MODEL)
            assertTrue("${apk.name}: state getter", base.methods.any { it.name == "getState" && it.parameterTypes.isEmpty() && it.returnType.startsWith("L") })
            for ((screen, model, state) in listOf(
                Triple(FOLLOWERS_SCREEN, FOLLOWER_LIST_MODEL, FOLLOWER_STATE),
                Triple(FOLLOWING_SCREEN, FOLLOWING_LIST_MODEL, FOLLOWING_STATE),
            )) {
                val label = "${apk.name}: $model"
                assertTrue("$label is no AssemListViewModel", build.chain(model).any { it == LIST_VIEW_MODEL })
                val screenClass = build.byType.getValue(screen)
                val lazies = screenClass.fields.filter { it.type == VM_LAZY }.map { it.name }.toSet()
                val castsFromLazy = screenClass.methods.any { method ->
                    val body = method.implementation?.instructions?.toList().orEmpty()
                    body.any { (it as? ReferenceInstruction)?.reference.let { ref -> ref is FieldReference && ref.name in lazies && ref.definingClass == screen } } &&
                        body.any { it.opcode == Opcode.CHECK_CAST && ((it as ReferenceInstruction).reference as TypeReference).type == model }
                }
                assertTrue("$label: the screen's lazies $lazies never give it", castsFromLazy)

                val payload = build.byType.getValue(state).methods
                    .single { it.name == "getPayload" && it.parameterTypes.isEmpty() }.returnType
                val holders = build.instanceFields(payload)
                    .filter { field -> field.type.startsWith("L") && !platform(field.type) }
                    .filter { field ->
                        val inner = build.instanceFields(field.type)
                        inner.size == 1 && inner.single().type == "Z"
                    }
                assertEquals("$label: one-flag objects in $payload", 1, holders.size)
                val flag = build.instanceFields(holders.single().type).single()
                val logsIt = build.byType.getValue(model).methods.any { method ->
                    val body = method.implementation?.instructions?.toList().orEmpty()
                    body.any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string?.contains("hasMore") == true } &&
                        body.any { (it as? ReferenceInstruction)?.reference.let { ref -> ref is FieldReference && ref.definingClass == flag.definingClass && ref.name == flag.name } }
                }
                assertTrue("$label never reads ${flag.definingClass}->${flag.name} beside its hasMore log", logsIt)
            }
        }
    }

    @Test
    fun `the extension's names for the cell and the account match the patches'`() {
        val root = File("../extensions/tiktok/src/main/java").takeIf { it.isDirectory }
            ?: File("extensions/tiktok/src/main/java")
        val source = File(root, "app/morphe/extension/tiktok/profile/FollowListExport.java").readText()
        assertTrue(source.contains("\"" + RELATION_USER_CELL.removePrefix("L").removeSuffix(";").replace('/', '.') + "\""))
        assertTrue(source.contains("\"" + USER.removePrefix("L").removeSuffix(";").replace('/', '.') + "\""))
        assertTrue(source.contains("\"" + LIST_VIEW_MODEL.substringAfterLast('/').removeSuffix(";") + "\""))
        assertTrue(FOLLOW_LIST_EXPORT.startsWith("Lapp/morphe/extension/tiktok/profile/FollowListExport"))
    }

    /** Every code address a branch, a switch case or a catch lands on, in code units. */
    private fun branchTargets(method: Method): List<Int> {
        val body = method.implementation ?: return emptyList()
        val targets = ArrayList<Int>()
        val switches = HashMap<Int, Int>()
        var address = 0
        for (instruction in body.instructions) {
            if (instruction is OffsetInstruction) {
                val target = address + instruction.codeOffset
                if (instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH) {
                    switches[target] = address
                } else {
                    targets += target
                }
            }
            if (instruction is SwitchPayload) {
                val from = switches[address]
                if (from != null) instruction.switchElements.forEach { targets += from + it.offset }
            }
            address += instruction.codeUnits
        }
        body.tryBlocks.forEach { block -> block.exceptionHandlers.forEach { targets += it.handlerCodeAddress } }
        return targets
    }

    private fun platform(type: String) =
        listOf("Ljava/", "Ljavax/", "Landroid/", "Lkotlin/").any { type.startsWith(it) }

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

        /** The type and its superclasses in this dex, the type first. */
        fun chain(type: String): List<String> {
            val types = ArrayList<String>()
            var current: String? = type
            while (current != null && current !in types) {
                types += current
                current = byType[current]?.superclass
            }
            return types
        }

        /** The instance fields the type and its superclasses in this dex declare. */
        fun instanceFields(type: String): List<Field> = chain(type)
            .flatMap { byType[it]?.fields?.toList() ?: emptyList() }
            .filter { it.accessFlags and AccessFlags.STATIC.value == 0 }

        fun holdsUser(type: String): Boolean {
            var current = byType[type]
            while (current != null) {
                if (current.fields.any { it.type == USER }) return true
                current = current.superclass?.let { byType[it] }
            }
            return false
        }
    }

    private companion object {
        const val USER = "Lcom/ss/android/ugc/aweme/profile/model/User;"
        const val BASE_RELATION_SCREEN = "Lcom/ss/android/ugc/aweme/following/ui/BaseRelationFragment;"
        const val VM_LAZY = "Lcom/bytedance/assem/arch/viewModel/AssemVMLazy;"
        const val VIEW_MODEL = "Lcom/bytedance/assem/arch/viewModel/AssemViewModel;"
        const val LIST_VIEW_MODEL = "Lcom/bytedance/ext_power_list/AssemListViewModel;"
        const val MODELS = "Lcom/ss/android/ugc/profile/business/ur/following/ui/viewmodel/"
        const val FOLLOWER_LIST_MODEL = "${MODELS}FollowerListViewModel;"
        const val FOLLOWING_LIST_MODEL = "${MODELS}FollowingListViewModel;"
        const val FOLLOWER_STATE = "${MODELS}states/FollowerRelationState;"
        const val FOLLOWING_STATE = "${MODELS}states/FollowingRelationState;"
    }
}
