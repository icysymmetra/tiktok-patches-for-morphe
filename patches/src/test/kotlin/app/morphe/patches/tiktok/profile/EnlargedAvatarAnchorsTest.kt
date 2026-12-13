/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertEntryIsFree
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertStockKept
import app.morphe.patches.tiktok.profile.ProfileFixtures.classes
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The full-size profile picture (#599), held to each declared build: a tap on a profile's avatar
 * opens one of two screens, each keeps the picture's AvatarComponentView and the User it shows in
 * one field each, set before onResume, and the hook at the top of onResume hands both on.
 */
class EnlargedAvatarAnchorsTest {
    private companion object {
        const val EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;"
    }

    @Test fun `each full-size picture screen hands its picture view and User on when it shows`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val screens = ENLARGED_AVATAR_SCREENS.mapNotNull(classes::get)
            assertTrue("$version: no full-size picture screen", screens.isNotEmpty())
            for (screen in screens) {
                val avatar = screen.enlargedAvatarField(AVATAR_COMPONENT_VIEW)
                assertNotNull("$version: ${screen.type} keeps no single AvatarComponentView", avatar)
                val user = screen.enlargedAvatarField(PROFILE_USER)
                assertNotNull("$version: ${screen.type} keeps no single User", user)
                val created = screen.methods.single { it.name == "onCreate" && it.parameterTypes.size == 1 }
                // onCreate sets both before the screen resumes, so the hook reads what the screen shows.
                for (field in listOf(avatar!!, user!!)) {
                    assertTrue("$version: ${screen.type}.onCreate never sets ${field.name}",
                        created.implementation!!.instructions.any { it.opcode == Opcode.IPUT_OBJECT &&
                            it.getReference<FieldReference>()?.name == field.name &&
                            it.getReference<FieldReference>()?.definingClass == screen.type })
                }
                // The picture's view is the one the screen loads the avatar into.
                assertTrue("$version: ${screen.type} never uses the picture view", screen.methods.any { method ->
                    method.implementation?.instructions?.any {
                        it.getReference<MethodReference>()?.definingClass == AVATAR_COMPONENT_VIEW
                    } == true
                })
                val resume = screen.enlargedAvatarResume()
                assertNotNull("$version: ${screen.type} has no onResume", resume)
                assertEntryIsFree(version, resume!!)

                val patched = MutableMethod(resume).apply { addEnlargedAvatarHook(avatar, user) }
                val head = patched.implementation!!.instructions.take(4)
                assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC),
                    head.map { it.opcode })
                val self = resume.implementation!!.registerCount - resume.numberOfParameterRegisters
                assertEquals("p0", self, (head[0] as TwoRegisterInstruction).registerB)
                assertEquals(avatar.name, head[1].getReference<FieldReference>()!!.name)
                assertEquals(user.name, head[2].getReference<FieldReference>()!!.name)
                assertEquals("$EXTENSION->onEnlargedAvatar(Landroid/view/View;Ljava/lang/Object;)V",
                    head[3].getReference<MethodReference>().toString())
                val call = head[3] as FiveRegisterInstruction
                assertEquals((head[1] as TwoRegisterInstruction).registerA, call.registerC)
                assertEquals((head[2] as TwoRegisterInstruction).registerA, call.registerD)
                assertStockKept(resume, patched, 4)
            }
        }
    }
}
