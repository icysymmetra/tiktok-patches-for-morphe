/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.DexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MultiDexContainer
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.value.IntEncodedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NOTICE_BEAN = "Lcom/ss/android/ugc/aweme/notice/repo/list/bean/"
private const val ENTRANCE_CELL = "${NOTICE_BEAN}InboxEntranceCell;"

/**
 * #558, Keep out of the Inbox: the page handler InboxKinds hooks, and every member InboxKinds and
 * InboxModelFilter.kindFor read by name, held to the declared build so a rename fails here and
 * not as notices that quietly stay on a phone.
 */
class InboxKindsAnchorsTest {
    @Test
    fun `the notice fields InboxKinds reads keep their names and types`() {
        Fixtures.forEachDeclared { apk ->
            val dex = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val base = "${NOTICE_BEAN}BaseNotice;"
            assertEquals("${apk.name}: MusNotice's fields are BaseNotice's", base, dex.classOf("${NOTICE_BEAN}MusNotice;").superclass)
            dex.field(apk.name, base, "type", "I")
            for ((name, type) in listOf(
                "diggNotice" to "DiggNotice", "commentNotice" to "CommentNotice", "atMe" to "AtMe",
                "followNotice" to "FollowNotice", "followApproveNotice" to "FollowApproveNotice",
                "announcement" to "AnnouncementNotice",
            )) dex.field(apk.name, base, name, "$NOTICE_BEAN$type;")
            // InboxKinds.RECOMMEND_LIVE_TYPE is this constant's value.
            val live = dex.classOf(base).fields.single { it.name == "RECOMMEND_LIVE" }
            assertTrue(AccessFlags.STATIC.isSet(live.accessFlags))
            assertEquals("${apk.name}: RECOMMEND_LIVE", 50, (live.initialValue as IntEncodedValue).value)

            dex.field(apk.name, NOTICE_LISTS_RESPONSE_DESCRIPTOR, "notices", "Ljava/util/List;")
            dex.field(apk.name, "${NOTICE_BEAN}NoticeItems;", "items", "Ljava/util/List;")
            dex.field(apk.name, "${NOTICE_BEAN}NoticeItems;", "group", "I")
            assertTrue(dex.classOf(NOTIFICATION_RESULT_VM_DESCRIPTOR).methods
                .any { it.name == "getGroupType" && it.parameterTypes.isEmpty() && it.returnType == "I" })
        }
    }

    @Test
    fun `the entrance cell keeps the fields and predicates kindFor reads`() {
        Fixtures.forEachDeclared { apk ->
            val dex = Fixtures.dexContainer(apk, Opcodes.getDefault())
            dex.field(apk.name, "Lcom/ss/android/ugc/aweme/inbox/widget/multi/InboxEntrancePod;", "entranceCell", ENTRANCE_CELL)
            dex.field(apk.name, ENTRANCE_CELL, "cellId", "I")
            dex.field(apk.name, ENTRANCE_CELL, "group", "I")
            val cell = dex.classOf(ENTRANCE_CELL)
            fun predicate(name: String): Method =
                cell.methods.single { it.name == name && it.parameterTypes.isEmpty() && it.returnType == "Z" }
            listOf("isFollower", "isActivity", "isTako").forEach { predicate(it) }
            // The System notifications cell is the one whose server id is 3.
            val code = predicate("isSystemNoticeBox").implementation!!.instructions.toList()
            assertTrue("${apk.name}: isSystemNoticeBox reads cellId", code.any {
                it.opcode == Opcode.IGET && it.getReference<FieldReference>()?.name == "cellId"
            })
            assertEquals("${apk.name}: isSystemNoticeBox compares with", 3,
                code.first { it.opcode == Opcode.CONST_4 }.let { (it as NarrowLiteralInstruction).narrowLiteral })
        }
    }

    @Test
    fun `the page hook hands InboxKinds the handler's three parameters before TikTok's code`() {
        Fixtures.forEachDeclared { apk ->
            val dex = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val vm = dex.classOf(NOTIFICATION_RESULT_VM_DESCRIPTOR)
            val handler = vm.methods.filter { NotificationPageHandlerFingerprint.takes(it, vm) }
                .also { assertEquals("${apk.name}: page handlers", 1, it.size) }.single()
            val stock = handler.implementation!!.instructions.toList()
            val registers = handler.implementation!!.registerCount

            val hooked = MutableMethod(handler)
            hooked.keepKindsOutBeforePage()
            hooked.assertCallsFirst(apk.name, INBOX_KINDS_DESCRIPTOR, registers, at = 0)
            assertEquals("TikTok's own code follows", stock[0].opcode, hooked.implementation!!.instructions.toList()[1].opcode)

            // With Group likes per comment the two hooks run back to back and both read p0..p2.
            val both = MutableMethod(handler)
            both.bundleLikesBeforePage()
            both.keepKindsOutBeforePage()
            both.assertCallsFirst(apk.name, INBOX_KINDS_DESCRIPTOR, registers, at = 0)
            both.assertCallsFirst(apk.name, "Lapp/morphe/extension/tiktok/inbox/ActivityLikeBundler;", registers, at = 1)
            assertEquals(stock[0].opcode, both.implementation!!.instructions.toList()[2].opcode)
        }
    }

    private fun MutableMethod.assertCallsFirst(apk: String, owner: String, registers: Int, at: Int) {
        val call = implementation!!.instructions.toList()[at]
        assertEquals("$apk: hook $at", Opcode.INVOKE_STATIC_RANGE, call.opcode)
        val target = call.getReference<MethodReference>()!!
        assertEquals(owner, target.definingClass)
        assertEquals("onPage", target.name)
        assertEquals(List(3) { "Ljava/lang/Object;" }, target.parameterTypes.map(CharSequence::toString))
        val range = call as RegisterRangeInstruction
        assertEquals("$apk: p0", registers - 3, range.startRegister)
        assertEquals(3, range.registerCount)
    }

    private fun MultiDexContainer<out DexFile>.field(apk: String, owner: String, name: String, type: String) {
        // Declared on the class or a superclass, the way Reflect.field looks it up.
        var current: ClassDef? = classOf(owner)
        while (current != null) {
            val found = current.fields.firstOrNull { it.name == name && !AccessFlags.STATIC.isSet(it.accessFlags) }
            if (found != null) {
                assertEquals("$apk: $owner.$name", type, found.type)
                return
            }
            current = current.superclass?.let { classOrNull(it) }
        }
        throw AssertionError("$apk: $owner has no field $name")
    }

    private fun MultiDexContainer<out DexFile>.classOrNull(type: String): ClassDef? =
        dexEntryNames.asSequence().flatMap { getEntry(it)!!.dexFile.classes.asSequence() }.firstOrNull { it.type == type }

    private fun MultiDexContainer<out DexFile>.classOf(type: String): ClassDef =
        classOrNull(type) ?: throw AssertionError("no class $type")
}
