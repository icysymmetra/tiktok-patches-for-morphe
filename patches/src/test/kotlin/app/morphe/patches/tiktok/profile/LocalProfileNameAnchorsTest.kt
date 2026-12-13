/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertEntryIsFree
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertOnlyReads
import app.morphe.patches.tiktok.profile.ProfileFixtures.assertStockKept
import app.morphe.patches.tiktok.profile.ProfileFixtures.chain
import app.morphe.patches.tiktok.profile.ProfileFixtures.classes
import app.morphe.util.RegisterLiveness
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The kept name and @username (#599), held to each declared build: each place a profile, an Inbox
 * row or a chat shows another account's name hands the extension the text right before TikTok
 * puts it on screen, and shows what comes back. TikTok's own models, and what it copies or sends
 * from them, keep the real values.
 */
class LocalProfileNameAnchorsTest {
    private companion object {
        const val EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfileNames;"
        const val PARAMETERS = "(Landroid/view/View;Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/String;"
        const val USER_PROFILE_INFO = "Lcom/ss/android/ugc/profile/platform/base/data/UserProfileInfo;"
        /** What the @username's long press loads before it copies the username. */
        const val COPY_USERNAME = "profile_copy_user_name"
    }

    private fun Instruction.registers(): List<Int> = (this as? FiveRegisterInstruction)?.let {
        listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
    } ?: emptyList()

    private fun Instruction.called(): String? = getReference<MethodReference>()?.toString()

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun commonInfo(classes: Map<String, ClassDef>) = classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!

    @Test fun `the @username bind hands its final text to the extension before TikTok compares and sets it`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val owner = classes.getValue(ACCOUNT_USER_NAME_PROTOCOL)
            // The hook reads the profile's root view and info through ProfilePlatformProtocol.
            assertTrue(PROFILE_PROTOCOL in chain(classes, owner.type))
            val bind = owner.profileUsernameBind()
            assertNotNull("$version: AccountUserNameProtocol has no bind", bind)
            val site = bind!!.profileUsernameSite()
            assertNotNull("$version: the @username no longer meets at one place before it's set", site)
            val stock = bind.code()
            assertEquals(site!!.text, stock[site.setText].registers()[1])
            // TikTok compares the view's text with the @username between the site and the set, so a
            // kept @username already on screen isn't set again.
            assertTrue("$version: no compare with the view's text", (site.index until site.setText).any {
                stock[it].getReference<MethodReference>()?.let { call ->
                    call.name == "getText" && call.returnType == "Ljava/lang/CharSequence;"
                } == true
            })
            val live = RegisterLiveness.of(bind).liveInto(site.index)
            assertTrue(site.scratch.none { it in live || it == site.text })

            val getter = commonInfo(classes)
            val patched = MutableMethod(bind).apply { addProfileUsernameHook(site, getter) }
            val code = patched.code()
            val hook = code.subList(site.index, site.index + 6)
            assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT,
                Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT), hook.map { it.opcode })
            assertEquals("p0", bind.implementation!!.registerCount - bind.numberOfParameterRegisters,
                (hook[0] as TwoRegisterInstruction).registerB)
            assertEquals("$EXTENSION->profileUsername$PARAMETERS", hook[4].called())
            assertEquals(site.text, hook[4].registers()[2])
            assertEquals(site.text, (hook[5] as OneRegisterInstruction).registerA)
            assertOnlyReads(hook, setOf("$PROFILE_PROTOCOL->${getter.name}", "$EXTENSION->profileUsername"))
            assertStockKept(bind, patched, 6, at = site.index)
            // ART's verifier: every text that meets at the site reaches the call as a String.
            assertEquals(emptyList<BridgeTypeFlow.Problem>(),
                BridgeTypeFlow.check(patched).filter { it.index in site.index until site.index + 6 })
            // Every branch that met at the site now meets at the hook, so no way to the set skips it.
            val landings = code.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
            assertTrue("$version: nothing met at the site", site.index in landings)
            assertFalse("$version: a branch skips the hook", site.index + 6 in landings)
        }
    }

    @Test fun `copying the @username still copies TikTok's own username, not what the screen shows`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val owner = classes.getValue(ACCOUNT_USER_NAME_PROTOCOL)
            val bind = owner.profileUsernameBind()!!
            val copy = owner.methods.single { method ->
                method.implementation?.instructions?.any { it.getReference<StringReference>()?.string?.contains(COPY_USERNAME) == true } == true
            }
            val callers = owner.methods.filter { method ->
                method.implementation?.instructions?.any { it.called() == "${owner.type}->${copy.name}(Ljava/lang/String;)V" } == true
            }
            assertTrue("$version: nothing copies the @username", callers.isNotEmpty())
            for (caller in callers) {
                assertFalse("$version: the bind copies the @username", caller == bind)
                val code = caller.code()
                for (call in code.indices.filter { code[it].called() == "${owner.type}->${copy.name}(Ljava/lang/String;)V" }) {
                    // Walk the copied text back: a move from the model's getUsername, never a view's text.
                    var register = code[call].registers()[1]
                    var from = call - 1
                    while (from >= 0) {
                        val at = code[from]
                        if (at.opcode.setsRegister() && (at as? OneRegisterInstruction)?.registerA == register) {
                            if (at.opcode == Opcode.MOVE_OBJECT || at.opcode == Opcode.MOVE_OBJECT_FROM16) {
                                register = (at as TwoRegisterInstruction).registerB
                            } else {
                                break
                            }
                        }
                        from--
                    }
                    assertTrue("$version: ${caller.name} copies a value it never read", from > 0)
                    assertEquals("$version: ${caller.name} copies something else", Opcode.MOVE_RESULT_OBJECT, code[from].opcode)
                    assertEquals("$USER_PROFILE_INFO->getUsername()Ljava/lang/String;", code[from - 1].called())
                }
            }
            // Only the bind reads the view's text, to compare it; nothing else in the class takes the screen's @username.
            for (method in owner.methods.filter { it != bind && it.implementation != null }) {
                assertFalse("$version: ${method.name} reads the @username's view", method.code().any {
                    it.getReference<MethodReference>()?.let { call ->
                        call.name == "getText" && call.returnType == "Ljava/lang/CharSequence;"
                    } == true
                })
            }
        }
    }

    @Test fun `the profile name renderers draw the name the extension hands back`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val renderers = profileNameRenderers(classes.getValue(NICKNAME_OWNER), classes.getValue(NAVBAR_NICKNAME_OWNER))
            assertNotNull("$version: a profile name renderer is gone", renderers)
            assertEquals(listOf(NICKNAME_OWNER, NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER), renderers!!.map { it.definingClass })
            assertEquals(listOf(NICKNAME_RENDER, NAVBAR_RENDER), listOf(renderers[0].name, renderers[2].name))
            val getter = commonInfo(classes)
            for (renderer in renderers) {
                assertTrue("$version: ${renderer.definingClass} isn't a ProfilePlatformProtocol",
                    PROFILE_PROTOCOL in chain(classes, renderer.definingClass))
                assertEntryIsFree(version, renderer, free = 3)
                val index = renderer.renderedNameIndex()
                assertEquals("Ljava/lang/String;", renderer.parameterTypes[index].toString())
                val self = renderer.implementation!!.registerCount - renderer.numberOfParameterRegisters
                val before = renderer.parameterTypes.take(index).map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }.sum()
                val name = self + 1 + before
                // The renderer uses the name it's handed.
                assertTrue("$version: ${renderer.name} never reads its name", renderer.code().any { instruction ->
                    name in instruction.registers() || (instruction as? TwoRegisterInstruction)?.registerB == name
                })

                val patched = MutableMethod(renderer).apply { addProfileNameHook(getter) }
                val hook = patched.code().take(8)
                assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT,
                    Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.MOVE_OBJECT_FROM16),
                    hook.map { it.opcode })
                assertEquals(self, (hook[0] as TwoRegisterInstruction).registerB)
                assertEquals(name, (hook[4] as TwoRegisterInstruction).registerB)
                assertEquals("$EXTENSION->profileName$PARAMETERS", hook[5].called())
                assertEquals(name, (hook[7] as TwoRegisterInstruction).registerA)
                assertOnlyReads(hook, setOf("$PROFILE_PROTOCOL->${getter.name}", "$EXTENSION->profileName"))
                assertStockKept(renderer, patched, 8)
            }
        }
    }

    /**
     * #599 on 48.0.4: someone else's profile draws its big name and its top bar name through
     * ProfileInfoOtherNicknameProtocol and ProfileNavbarOtherNicknameProtocol, never through the
     * renderers above, so the saved name never showed. Each bind's describe text, nickname and
     * empty case meet at one instruction, and the hook there hands the extension the name the
     * bind goes on to measure and set.
     */
    @Test fun `someone else's profile name binds draw the name the extension hands back`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val getter = commonInfo(classes)
            for (owner in listOf(OTHER_NICKNAME_OWNER, NAVBAR_OTHER_NICKNAME_OWNER)) {
                assertTrue("$version: $owner isn't a ProfilePlatformProtocol", PROFILE_PROTOCOL in chain(classes, owner))
                val bind = classes.getValue(owner).otherProfileNameBind()
                assertNotNull("$version: $owner has no name bind", bind)
                val site = bind!!.otherProfileNameSite()
                assertNotNull("$version: $owner's name no longer meets at one place", site)
                val stock = bind.code()
                // The nickname read lands in the name register right before the join.
                assertEquals("$USER_PROFILE_INFO->getNickname()Ljava/lang/String;", stock[site!!.index - 2].called())
                assertEquals(site.name, (stock[site.index - 1] as OneRegisterInstruction).registerA)
                // The describe text lands in the same register on its way to the join.
                val describe = stock.indices.first {
                    stock[it].called() == "Lcom/ss/android/ugc/profile/platform/base/data/Describe;->getText()Ljava/lang/String;"
                }
                assertTrue("$version: the describe text comes after the join", describe < site.index)
                assertEquals(site.name, (stock[describe + 1] as OneRegisterInstruction).registerA)
                // The protocol's own register at the join is this: it reads the protocol's data there.
                assertEquals(PROFILE_PROTOCOL, stock[site.index].getReference<FieldReference>()!!.definingClass)
                val live = RegisterLiveness.of(bind).liveInto(site.index)
                assertTrue("$version: the name isn't read after the join", site.name in live)
                assertTrue(site.scratch.none { it in live || it == site.name || it == site.self })
                // The bind hands the name on after the join, to be measured and drawn.
                assertTrue("$version: $owner never hands its name on", stock.drop(site.index).any { site.name in it.registers() })

                val patched = MutableMethod(bind).apply { addOtherProfileNameHook(site, getter) }
                val code = patched.code()
                val hook = code.subList(site.index, site.index + 6)
                assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT,
                    Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT), hook.map { it.opcode })
                assertEquals(site.self, (hook[0] as TwoRegisterInstruction).registerB)
                assertEquals("$EXTENSION->otherProfileName$PARAMETERS", hook[4].called())
                assertEquals(site.name, hook[4].registers()[2])
                assertEquals(site.name, (hook[5] as OneRegisterInstruction).registerA)
                assertOnlyReads(hook, setOf("$PROFILE_PROTOCOL->${getter.name}", "$EXTENSION->otherProfileName"))
                assertStockKept(bind, patched, 6, at = site.index)
                assertEquals(emptyList<BridgeTypeFlow.Problem>(),
                    BridgeTypeFlow.check(patched).filter { it.index in site.index until site.index + 6 })
                // Every way to the join (describe text, nickname, none) now runs through the hook.
                val landings = code.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertTrue("$version: nothing met at the join", site.index in landings)
                assertFalse("$version: a branch skips the hook", site.index + 6 in landings)
            }
        }
    }

    @Test fun `the Inbox row hands its item's name to the extension right before setting it`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val site = classes.getValue(CHAT_LIST_ROW).inboxNameSite()
            assertNotNull("$version: the Inbox row no longer sets its item's name in one place", site)
            val method = site!!.method
            assertEquals(method.implementation!!.registerCount - method.numberOfParameterRegisters + 1, site.item)
            // A one-to-one chat's item knows the other account, which the extension reads by name.
            val item = method.parameterTypes.single().toString()
            assertTrue("$version: no Inbox item names its account", classes.values.any { classDef ->
                chain(classes, classDef.type).any { classes[it]?.interfaces?.contains(item) == true } &&
                    classDef.methods.any { it.name == "getInboxUid" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/String;" }
            })
            val stock = method.code()
            val set = stock[site.index]

            val patched = MutableMethod(method).apply { addInboxNameHook(site) }
            val code = patched.code()
            assertEquals(Opcode.INVOKE_STATIC, code[site.index].opcode)
            assertEquals("$EXTENSION->inboxName$PARAMETERS", code[site.index].called())
            assertEquals(listOf(site.view, site.item, site.name), code[site.index].registers())
            assertEquals(site.name, (code[site.index + 1] as OneRegisterInstruction).registerA)
            assertEquals(set.called(), code[site.index + 2].called())
            assertEquals(set.registers(), code[site.index + 2].registers())
            assertOnlyReads(code.subList(site.index, site.index + 2), setOf("$EXTENSION->inboxName"))
            assertStockKept(method, patched, 2, at = site.index)
        }
    }

    @Test fun `the chat title shows the name the extension hands back, built from the real account`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val bind = classes.getValue(CHAT_TITLE_BAR).chatTitleBind()
            assertNotNull("$version: the chat title bar has no IMUser bind", bind)
            val site = bind!!.chatTitleSite()
            assertNotNull("$version: the chat title bar no longer sets one title", site)
            val stock = bind.code()
            // TikTok makes the title from the account's own ID and display name; the hook comes after.
            val made = (site!!.index - 1 downTo 0).first {
                stock[it].opcode.setsRegister() && (stock[it] as? OneRegisterInstruction)?.registerA == site.text &&
                    stock[it].opcode == Opcode.MOVE_RESULT_OBJECT
            }
            assertEquals("Ljava/lang/String;", stock[made - 1].getReference<MethodReference>()!!.returnType)
            assertTrue(stock.take(made).any { it.getReference<MethodReference>()?.name == "getDisplayName" })
            assertFalse(RegisterLiveness.of(bind).liveInto(site.index).contains(site.scratch))
            assertTrue(site.scratch != site.view && site.scratch != site.text)

            val patched = MutableMethod(bind).apply { addChatTitleHook(site) }
            val code = patched.code()
            val hook = code.subList(site.index, site.index + 3)
            assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT), hook.map { it.opcode })
            assertEquals(bind.implementation!!.registerCount - bind.numberOfParameterRegisters + 1,
                (hook[0] as TwoRegisterInstruction).registerB)
            assertEquals("$EXTENSION->chatTitle$PARAMETERS", hook[1].called())
            assertEquals(listOf(site.view, site.scratch, site.text), hook[1].registers())
            assertEquals(site.text, (hook[2] as OneRegisterInstruction).registerA)
            assertEquals("Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V", code[site.index + 3].called())
            assertOnlyReads(hook, setOf("$EXTENSION->chatTitle"))
            assertStockKept(bind, patched, 3, at = site.index)
        }
    }
}
