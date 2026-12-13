/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertEntryIsFree
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertStockKept
import app.morphe.patches.tiktok.profile.ProfileFixtures.classes
import app.morphe.patches.tiktok.profile.ProfileFixtures.isViewType
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Message avatars (#599), held to each declared build: every avatar on an Inbox row, a chat's top
 * bar and its messages is loaded by a loader IMAvatarLoaderImpl makes, each loader keeps the view
 * it loads into, and its one-account load carries a request naming that account.
 */
class MessageAvatarAnchorsTest {
    private companion object {
        const val CALL = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;->onMessageAvatar(Ljava/lang/Object;Ljava/lang/String;)V"
        const val ACCOUNTLESS = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;->onAccountlessAvatar(Ljava/lang/Object;)V"
        const val INBOX_ROW = "Lcom/ss/android/ugc/aweme/im/chatlist/impl/ui/viewholder/chatlistvo/ChatListIMBaseVH;"
    }

    @Test fun `every message avatar loader keeps its view and names the account it loads`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val loaders = messageAvatarLoaders(classes::get)
            assertNotNull("$version: IMAvatarLoaderImpl's loaders changed", loaders)
            assertTrue("$version: fewer than two loaders", loaders!!.size >= 2)
            for (loader in loaders) {
                assertTrue("$version: ${loader.type.type} keeps no View", isViewType(classes, loader.view.type))
                assertEquals(3, loader.loads.size)
                val oneAccount = loader.loads.single { it.request != null }
                val request = classes.getValue(oneAccount.method.parameterTypes[oneAccount.request!!].toString())
                // The account ID the request copies from the info that prints it after ", uid=".
                val uid = messageAvatarRequestUid(request, classes::get)
                assertNotNull("$version: ${request.type} no longer copies the account ID", uid)
                assertEquals("Ljava/lang/String;", uid!!.type)
            }
        }
    }

    @Test fun `the Inbox row loads its avatar through one of those loaders`() {
        Fixtures.forEachDeclared { apk ->
            val row = classes(apk).getValue(INBOX_ROW)
            // 48.1.3 keeps the loader behind a lazy, so the row's getter (H6) only casts the lazy's value.
            assertTrue("the Inbox row no longer asks IMAvatarLoaderImpl for its loader", row.methods.any { method ->
                method.returnType == MESSAGE_AVATAR_LOADER && method.implementation != null ||
                    method.implementation?.instructions?.any {
                        it.getReference<MethodReference>()?.let { call ->
                            call.definingClass == MESSAGE_AVATAR_LOADER || call.returnType == MESSAGE_AVATAR_LOADER
                        } == true
                    } == true
            })
        }
    }

    @Test fun `the one-account load hands the view and the request's account on, the others only the view`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            for (loader in messageAvatarLoaders(classes::get)!!) {
                for (load in loader.loads) {
                    val uid = load.request?.let { index ->
                        messageAvatarRequestUid(classes.getValue(load.method.parameterTypes[index].toString()), classes::get)
                    }
                    // 48.1.3's second loader loads a picture by its address with one free register.
                    assertEntryIsFree(version, load.method, free = messageAvatarHookRegisters(load.request, uid))
                    val patched = MutableMethod(load.method).apply { addMessageAvatarHook(loader.view, load.request, uid) }
                    val code = patched.implementation!!.instructions.toList()
                    if (uid == null) {
                        assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC),
                            code.take(3).map { it.opcode })
                        assertEquals(0, (code[0] as TwoRegisterInstruction).registerA)
                        assertEquals(loader.view.name, code[1].getReference<FieldReference>()!!.name)
                        assertEquals(ACCOUNTLESS, code[2].getReference<MethodReference>().toString())
                        assertEquals(listOf(1, 0), (code[2] as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC) })
                        assertStockKept(load.method, patched, 3)
                        continue
                    }
                    assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.CONST_4, Opcode.IF_EQZ, Opcode.IGET_OBJECT,
                        Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC), code.take(7).map { it.opcode })
                    // The request's own register: after `this` and the parameters before it, a long or double taking two.
                    val before = load.method.parameterTypes.take(load.request!!)
                        .map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }.sum()
                    val request = load.method.implementation!!.registerCount - load.method.numberOfParameterRegisters + 1 + before
                    assertEquals(request, (code[0] as TwoRegisterInstruction).registerB)
                    assertEquals(uid.name, code[3].getReference<FieldReference>()!!.name)
                    assertEquals(1, (code[3] as TwoRegisterInstruction).registerA)
                    // No request skips only the read: the call still runs, with no account.
                    assertEquals(4, (code[2] as BuilderOffsetInstruction).target.location.index)
                    assertEquals(loader.view.name, code[5].getReference<FieldReference>()!!.name)
                    assertEquals(CALL, code[6].getReference<MethodReference>().toString())
                    assertEquals(listOf(0, 1), (code[6] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) })
                    assertStockKept(load.method, patched, 7)
                    // ART's verifier: the account and the null on the skip meet at the call as a String.
                    assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(patched).filter { it.index < 7 })
                }
            }
        }
    }

    @Test fun `a group's load hands no account, though it carries a request too`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            for (loader in messageAvatarLoaders(classes::get)!!) {
                // A group's picture is the group's own: a member's kept picture never goes over it.
                val group = loader.loads.singleOrNull { it.method.parameterTypes.first().toString() == "Ljava/lang/String;" &&
                    it.method.parameterTypes.size > 2 }
                assertNotNull("$version: ${loader.type.type} has no group load", group)
                assertNull(group!!.request)
            }
        }
    }
}
