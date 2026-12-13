/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.share.parameterRegister
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val NAMES_EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfileNames;"
private const val NAMES_FEATURE = "Local edits on other profiles"
internal const val ACCOUNT_USER_NAME_PROTOCOL = "Lcom/ss/android/ugc/profile/business/ur/platform/AccountUserNameProtocol;"
internal const val CHAT_LIST_ROW = "Lcom/ss/android/ugc/aweme/im/chatlist/impl/ui/viewholder/chatlistvo/ChatListIMBaseVH;"
internal const val CHAT_TITLE_BAR = "Lcom/ss/android/ugc/aweme/im/chatroom/common/titlebar/BaseSingleChatTitleBarCenterAssem;"
internal const val IM_USER = "Lcom/ss/android/ugc/aweme/im/contacts/api/model/IMUser;"
private const val NAME_STRING = "Ljava/lang/String;"
private const val NAME_VIEW = "Landroid/view/View;"
private const val NAME_HOOK_PARAMETERS = "Landroid/view/View;Ljava/lang/Object;Ljava/lang/String;"
private const val SET_TEXT = "Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V"

private fun Instruction.callsName(descriptor: String) = getReference<MethodReference>()?.let {
    "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == descriptor
} == true

private fun Instruction.argumentRegisters(): List<Int> = (this as? FiveRegisterInstruction)?.let {
    listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
} ?: emptyList()

/** True when something other than the instruction before it can reach [index]: a branch, a goto or a switch arm. */
internal fun Method.jumpedTo(index: Int): Boolean {
    val flow = ControlFlow.of(this)
    return flow.normal.indices.any { from ->
        index in flow.normal[from] && (from != index - 1 || flow.instructions[from].opcode in
            setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32))
    }
}

/** Registers below v16 that are locals, hold nothing read later at [index], and aren't in [taken]. */
internal fun Method.freeLocalsAt(index: Int, taken: Set<Int>): List<Int> {
    val live = RegisterLiveness.of(this).liveInto(index)
    val locals = implementation!!.registerCount - numberOfParameterRegisters
    return (0 until minOf(16, locals)).filter { it !in live && it !in taken }
}

// ---- the @username under a profile's name ----

/** AccountUserNameProtocol's bind (48.1.3 [PROTOCOL_BIND]): takes nothing, answers whether it drew, and sets the @username. */
internal fun ClassDef.profileUsernameBind(): Method? = methods.singleOrNull {
    it.name == PROTOCOL_BIND && it.parameterTypes.isEmpty() && it.returnType == "Z" && it.implementation != null
}

/** Where the @username is final: [index] is the first instruction after its last write, [text] its register. */
internal class ProfileUsernameSite(val index: Int, val setText: Int, val text: Int, val scratch: List<Int>)

/**
 * The bind reads the @username from the server's text, the profile's username or the account's
 * unique ID, and all three meet at one instruction before TikTok compares it with the view's text
 * and sets it. The hook goes there, so the compare and the set both see what the hook hands back.
 */
internal fun Method.profileUsernameSite(): ProfileUsernameSite? {
    val code = implementation?.instructions?.toList() ?: return null
    val setText = code.indices.singleOrNull { code[it].callsName(SET_TEXT) } ?: return null
    val text = code[setText].argumentRegisters().getOrNull(1) ?: return null
    if (text > 15) return null
    fun writes(at: Int) = code[at].opcode.setsRegister() && (code[at] as? OneRegisterInstruction)?.registerA == text
    val lastWrite = (setText - 1 downTo 0).firstOrNull(::writes) ?: return null
    val index = lastWrite + 1
    if (index >= setText) return null
    // Every way to the set passes through the site: nothing before it jumps past it.
    val flow = ControlFlow.of(this)
    if (flow.normal.indices.any { from -> from < index && flow.normal[from].any { it in index + 1..setText } }) return null
    val scratch = freeLocalsAt(index, setOf(text)).take(2)
    if (scratch.size < 2) return null
    return ProfileUsernameSite(index, setText, text, scratch)
}

internal fun MutableMethod.addProfileUsernameHook(site: ProfileUsernameSite, commonInfo: Method) {
    val (self, root) = site.scratch
    val self16 = implementation!!.registerCount - numberOfParameterRegisters
    addInstructionsAtControlFlowLabel(
        site.index,
        """
            move-object/from16 v$self, v$self16
            iget-object v$root, v$self, $PROFILE_PROTOCOL->$PROTOCOL_ROOT:$NAME_VIEW
            invoke-virtual { v$self }, $PROFILE_PROTOCOL->${commonInfo.name}()$PROFILE_COMMON_INFO
            move-result-object v$self
            invoke-static { v$root, v$self, v${site.text} }, $NAMES_EXTENSION->profileUsername($NAME_HOOK_PARAMETERS)$NAME_STRING
            move-result-object v${site.text}
        """,
    )
}

// ---- the name at the top of a profile and in its top bar ----

/** The renderers TikTok draws a profile's name with: the header's, its measured layout and the top bar's. */
internal fun profileNameRenderers(nickname: ClassDef, navbar: ClassDef): List<Method>? {
    fun ClassDef.named(name: String, parameters: List<String>) = methods.singleOrNull {
        it.name == name && it.returnType == "V" && !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == parameters && it.implementation != null
    }
    val header = nickname.named(NICKNAME_RENDER, listOf("I", "I", NAME_STRING)) ?: return null
    // The measured layout the header hands its name to; Local profile appearance adds a bridge of the same shape.
    val measured = nickname.methods.singleOrNull {
        !it.name.startsWith("hushfeed") && it.returnType == "V" && !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Integer;", NAME_STRING, "I", "Z") &&
            it.implementation != null
    } ?: return null
    val top = navbar.named(NAVBAR_RENDER, listOf("I", "I", NAME_STRING, NAME_STRING, "Z")) ?: return null
    return listOf(header, measured, top)
}

/** The renderer's name: its first String parameter. */
internal fun Method.renderedNameIndex(): Int = parameterTypes.map(CharSequence::toString).indexOf(NAME_STRING)

/** At the renderer's top, where nothing jumps: swaps the name it was handed for the one to show. */
internal fun MutableMethod.addProfileNameHook(commonInfo: Method) {
    if (implementation!!.registerCount - numberOfParameterRegisters < 3) {
        throw PatchException("$NAMES_FEATURE: $definingClass->$name has no three free registers.")
    }
    val self = implementation!!.registerCount - numberOfParameterRegisters
    val name = parameterRegister(renderedNameIndex())
    addInstructions(
        0,
        """
            move-object/from16 v0, v$self
            iget-object v1, v0, $PROFILE_PROTOCOL->$PROTOCOL_ROOT:$NAME_VIEW
            invoke-virtual { v0 }, $PROFILE_PROTOCOL->${commonInfo.name}()$PROFILE_COMMON_INFO
            move-result-object v0
            move-object/from16 v2, v$name
            invoke-static { v1, v0, v2 }, $NAMES_EXTENSION->profileName($NAME_HOOK_PARAMETERS)$NAME_STRING
            move-result-object v2
            move-object/from16 v$name, v2
        """,
    )
}

// ---- the name at the top of someone else's profile and in its top bar ----

/** The 48.1.3 header protocol that draws someone else's name; the renderers above draw only your own. */
internal const val OTHER_NICKNAME_OWNER = "Lcom/ss/android/ugc/profile/business/ur/nickname/ProfileInfoOtherNicknameProtocol;"
/** Its top bar twin, which draws that name once the header scrolls away. */
internal const val NAVBAR_OTHER_NICKNAME_OWNER = "Lcom/ss/android/ugc/profile/business/ur/ProfileNavbarOtherNicknameProtocol;"
internal const val PLATFORM_USER_PROFILE_INFO = "Lcom/ss/android/ugc/profile/platform/base/data/UserProfileInfo;"

/** The other-profile name bind ([PROTOCOL_BIND]): takes nothing and answers whether it drew. */
internal fun ClassDef.otherProfileNameBind(): Method? = methods.singleOrNull {
    it.name == PROTOCOL_BIND && it.parameterTypes.isEmpty() && it.returnType == "Z" && it.implementation != null
}

/** Where the name is final: [index] is the join, [name] the name's register, [self] the protocol's. */
internal class OtherProfileNameSite(val index: Int, val name: Int, val self: Int, val scratch: List<Int>)

/**
 * The bind takes the server's describe text, or the profile's nickname when there's none, or
 * nothing, and the three meet at the instruction right after the nickname read, where TikTok
 * reads its NickNameData for the badge. The hook goes there, so the layout TikTok measures and
 * the text it sets both get what the hook hands back (#599: on 48.0.4 the big name on someone
 * else's profile comes only from here, never from the renderers above).
 */
internal fun Method.otherProfileNameSite(): OtherProfileNameSite? {
    val code = implementation?.instructions?.toList() ?: return null
    val read = code.indices.singleOrNull { at ->
        code[at].getReference<MethodReference>()?.let {
            it.definingClass == PLATFORM_USER_PROFILE_INFO && it.name == "getNickname" && it.parameterTypes.isEmpty()
        } == true
    } ?: return null
    val result = code.getOrNull(read + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        ?: return null
    val index = read + 2
    val join = code.getOrNull(index)?.takeIf { it.opcode == Opcode.IGET_OBJECT } ?: return null
    val data = join.getReference<FieldReference>() ?: return null
    if (data.definingClass != PROFILE_PROTOCOL || data.name != PROTOCOL_DATA) return null
    val name = result.registerA
    val self = (join as TwoRegisterInstruction).registerB
    if (name > 15) return null
    val scratch = freeLocalsAt(index, setOf(name, self)).take(2)
    if (scratch.size < 2) return null
    return OtherProfileNameSite(index, name, self, scratch)
}

/** At the join, so every way through it passes the hook: swaps the name for the one to show. */
internal fun MutableMethod.addOtherProfileNameHook(site: OtherProfileNameSite, commonInfo: Method) {
    val (self, root) = site.scratch
    addInstructionsAtControlFlowLabel(
        site.index,
        """
            move-object/from16 v$self, v${site.self}
            iget-object v$root, v$self, $PROFILE_PROTOCOL->$PROTOCOL_ROOT:$NAME_VIEW
            invoke-virtual { v$self }, $PROFILE_PROTOCOL->${commonInfo.name}()$PROFILE_COMMON_INFO
            move-result-object v$self
            invoke-static { v$root, v$self, v${site.name} }, $NAMES_EXTENSION->otherProfileName($NAME_HOOK_PARAMETERS)$NAME_STRING
            move-result-object v${site.name}
        """,
    )
}

// ---- the Inbox row ----

/** Where an Inbox row reads its item's name and hands it to the row's name view. */
internal class InboxNameSite(val method: Method, val index: Int, val item: Int, val view: Int, val name: Int)

/**
 * ChatListIMBaseVH's name bind (48.1.3 `J6`): the one method that asks its item for getName,
 * takes the answer and sets it on the row's name view with one static call.
 */
internal fun ClassDef.inboxNameSite(): InboxNameSite? = methods.mapNotNull { method ->
    if (method.parameterTypes.size != 1 || AccessFlags.STATIC.isSet(method.accessFlags)) return@mapNotNull null
    val code = method.implementation?.instructions?.toList() ?: return@mapNotNull null
    val item = method.implementation!!.registerCount - method.numberOfParameterRegisters + 1
    val reads = code.indices.filter { at ->
        code[at].opcode == Opcode.INVOKE_INTERFACE && code[at].getReference<MethodReference>()?.let {
            it.name == "getName" && it.parameterTypes.isEmpty() && it.returnType == NAME_STRING &&
                it.definingClass == method.parameterTypes.single().toString()
        } == true && code[at].argumentRegisters() == listOf(item)
    }
    val read = reads.singleOrNull() ?: return@mapNotNull null
    val result = code.getOrNull(read + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        ?: return@mapNotNull null
    val set = code.getOrNull(read + 2)?.takeIf { it.opcode == Opcode.INVOKE_STATIC } ?: return@mapNotNull null
    val target = set.getReference<MethodReference>() ?: return@mapNotNull null
    if (target.returnType != "V" || target.parameterTypes.map(CharSequence::toString) !=
        listOf("Landroid/widget/TextView;", "Ljava/lang/CharSequence;")) return@mapNotNull null
    val (view, name) = set.argumentRegisters().takeIf { it.size == 2 } ?: return@mapNotNull null
    if (name != result.registerA || listOf(view, item, name).any { it > 15 } || method.jumpedTo(read + 2)) {
        return@mapNotNull null
    }
    InboxNameSite(method, read + 2, item, view, name)
}.singleOrNull()

internal fun MutableMethod.addInboxNameHook(site: InboxNameSite) {
    addInstructions(
        site.index,
        """
            invoke-static { v${site.view}, v${site.item}, v${site.name} }, $NAMES_EXTENSION->inboxName($NAME_HOOK_PARAMETERS)$NAME_STRING
            move-result-object v${site.name}
        """,
    )
}

// ---- the chat's title ----

/** The chat title bar's bind of the other person (48.1.3 `ms`): its one method handed an IMUser. */
internal fun ClassDef.chatTitleBind(): Method? = methods.singleOrNull {
    !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(IM_USER)
}

/** The bind's one setText: the title view, the text, and a register free just before it. */
internal class ChatTitleSite(val index: Int, val view: Int, val text: Int, val scratch: Int)

internal fun Method.chatTitleSite(): ChatTitleSite? {
    val code = implementation?.instructions?.toList() ?: return null
    val set = code.indices.singleOrNull { code[it].callsName(SET_TEXT) } ?: return null
    val (view, text) = code[set].argumentRegisters().takeIf { it.size == 2 } ?: return null
    if (view > 15 || text > 15 || jumpedTo(set)) return null
    val scratch = freeLocalsAt(set, setOf(view, text)).firstOrNull() ?: return null
    return ChatTitleSite(set, view, text, scratch)
}

internal fun MutableMethod.addChatTitleHook(site: ChatTitleSite) {
    val user = implementation!!.registerCount - numberOfParameterRegisters + 1
    addInstructions(
        site.index,
        """
            move-object/from16 v${site.scratch}, v$user
            invoke-static { v${site.view}, v${site.scratch}, v${site.text} }, $NAMES_EXTENSION->chatTitle($NAME_HOOK_PARAMETERS)$NAME_STRING
            move-result-object v${site.text}
        """,
    )
}

/**
 * Local edits on other profiles, names (#599): hands the extension the @username and the name a
 * profile shows, the name on its Inbox row and the one over its chat, each just before TikTok
 * puts it on screen, and shows what the extension hands back. TikTok's models aren't touched, so
 * what TikTok sends (a mention, a share, a copied link, a search) still carries the real ones.
 */
internal fun hookLocalOtherProfileNames() {
    val protocolInfo = classDefBy(PROFILE_PROTOCOL).commonInfoGetter()
        ?: throw PatchException("$NAMES_FEATURE: ProfilePlatformProtocol has no single profile info getter.")

    val username = classDefBy(ACCOUNT_USER_NAME_PROTOCOL)
    val usernameBind = username.profileUsernameBind()
        ?: throw PatchException("$NAMES_FEATURE: AccountUserNameProtocol has no bind.")
    val usernameSite = usernameBind.profileUsernameSite()
        ?: throw PatchException("$NAMES_FEATURE: the @username bind no longer sets one final text.")
    mutableClassDefBy(ACCOUNT_USER_NAME_PROTOCOL).findMutableMethodOf(usernameBind).addProfileUsernameHook(usernameSite, protocolInfo)

    val renderers = profileNameRenderers(classDefBy(NICKNAME_OWNER), classDefBy(NAVBAR_NICKNAME_OWNER))
        ?: throw PatchException("$NAMES_FEATURE: missing a profile name renderer.")
    for (renderer in renderers) {
        mutableClassDefBy(renderer.definingClass).findMutableMethodOf(renderer).addProfileNameHook(protocolInfo)
    }

    for (owner in listOf(OTHER_NICKNAME_OWNER, NAVBAR_OTHER_NICKNAME_OWNER)) {
        val bind = classDefBy(owner).otherProfileNameBind()
            ?: throw PatchException("$NAMES_FEATURE: $owner has no name bind.")
        val site = bind.otherProfileNameSite()
            ?: throw PatchException("$NAMES_FEATURE: $owner's name no longer meets at one place before it's drawn.")
        mutableClassDefBy(owner).findMutableMethodOf(bind).addOtherProfileNameHook(site, protocolInfo)
    }

    val inbox = classDefBy(CHAT_LIST_ROW).inboxNameSite()
        ?: throw PatchException("$NAMES_FEATURE: the Inbox row no longer sets its item's name in one place.")
    mutableClassDefBy(CHAT_LIST_ROW).findMutableMethodOf(inbox.method).addInboxNameHook(inbox)

    val titleBind = classDefBy(CHAT_TITLE_BAR).chatTitleBind()
        ?: throw PatchException("$NAMES_FEATURE: the chat title bar has no single IMUser bind.")
    val titleSite = titleBind.chatTitleSite()
        ?: throw PatchException("$NAMES_FEATURE: the chat title bar no longer sets one title.")
    mutableClassDefBy(CHAT_TITLE_BAR).findMutableMethodOf(titleBind).addChatTitleHook(titleSite)
}
