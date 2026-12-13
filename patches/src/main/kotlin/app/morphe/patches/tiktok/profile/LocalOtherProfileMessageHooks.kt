/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.share.parameterRegister
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val MESSAGE_EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;"
private const val MESSAGE_FEATURE = "Local edits on other profiles"
internal const val MESSAGE_AVATAR_LOADER = "Lcom/ss/android/ugc/aweme/im/avatarloader/api/IDMAvatarLoader;"
internal const val MESSAGE_AVATAR_FACTORY = "Lcom/ss/android/ugc/aweme/im/avatarloader/impl/IMAvatarLoaderImpl;"
internal const val URL_MODEL = "Lcom/ss/android/ugc/aweme/base/model/UrlModel;"
/** What the load's account info prints before its account ID, in its toString. */
internal const val MESSAGE_AVATAR_UID_LABEL = ", uid="

/**
 * One kind of message avatar loader: the class IMAvatarLoaderImpl makes for a view, the field it
 * keeps that view in, and its loads. Every Inbox row, chat top bar and message picture is loaded
 * by one (ChatListIMBaseVH, the chat title bar, AvatarPowerCell and the rest).
 */
internal class MessageAvatarLoader(val type: ClassDef, val view: Field, val loads: List<MessageAvatarLoad>)

/** A load the loader's base leaves to it. [request] is set for the one-account load, whose request names that account. */
internal class MessageAvatarLoad(val method: Method, val request: Int?)

/**
 * The loaders IMAvatarLoaderImpl makes: each factory method that returns an IDMAvatarLoader takes
 * the view first and makes one class extending a base that implements IDMAvatarLoader.
 */
internal fun messageAvatarLoaders(classOf: (String) -> ClassDef?): List<MessageAvatarLoader>? {
    val factory = classOf(MESSAGE_AVATAR_FACTORY) ?: return null
    val makers = factory.methods.filter {
        it.returnType == MESSAGE_AVATAR_LOADER && it.parameterTypes.isNotEmpty() && it.implementation != null
    }
    if (makers.isEmpty()) return null
    return makers.map { maker ->
        val made = maker.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
            .mapNotNull { it.getReference<TypeReference>()?.type }.distinct()
            .mapNotNull(classOf)
            .singleOrNull { loader -> classOf(loader.superclass ?: "")?.interfaces?.contains(MESSAGE_AVATAR_LOADER) == true }
            ?: return null
        val viewType = maker.parameterTypes.first().toString()
        val view = made.fields.singleOrNull { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == viewType }
            ?: return null
        val base = classOf(made.superclass!!)!!
        val loads = base.methods.filter { AccessFlags.ABSTRACT.isSet(it.accessFlags) && it.returnType == "V" &&
            it.parameterTypes.any { type -> type.toString() == URL_MODEL } }.map { abstract ->
            val parameters = abstract.parameterTypes.map(CharSequence::toString)
            val own = made.methods.singleOrNull { it.name == abstract.name &&
                it.parameterTypes.map(CharSequence::toString) == parameters && it.implementation != null } ?: return null
            // The one-account load starts with the picture and ends with the request naming the account.
            val oneAccount = parameters.size >= 2 && parameters.first() == URL_MODEL && parameters.last().startsWith("L") &&
                parameters.last() != "Ljava/lang/String;" && parameters.dropLast(1).none { it == parameters.last() }
            MessageAvatarLoad(own, if (oneAccount) parameters.size - 1 else null)
        }
        if (loads.count { it.request != null } != 1) return null
        MessageAvatarLoader(made, view, loads)
    }
}

/**
 * The String field of the one-account load's request that holds the account ID: the request is
 * made from the loader's base and the account info, and copies the info's ID, which the info's
 * toString prints after [MESSAGE_AVATAR_UID_LABEL].
 */
internal fun messageAvatarRequestUid(request: ClassDef, classOf: (String) -> ClassDef?): FieldReference? {
    val made = request.methods.singleOrNull { it.name == "<init>" && it.parameterTypes.size == 2 } ?: return null
    val info = classOf(made.parameterTypes[1].toString()) ?: return null
    val printed = info.methods.singleOrNull { it.name == "toString" && it.parameterTypes.isEmpty() } ?: return null
    val code = printed.implementation!!.instructions.toList()
    val label = code.indexOfFirst { it.getReference<StringReference>()?.string == MESSAGE_AVATAR_UID_LABEL }
    if (label < 0) return null
    val infoUid = code.drop(label + 1).firstOrNull { it.opcode == Opcode.IGET_OBJECT }?.getReference<FieldReference>()
        ?.takeIf { it.definingClass == info.type && it.type == "Ljava/lang/String;" } ?: return null
    val copies = made.implementation!!.instructions.toList()
    val read = copies.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.let { field ->
        field.definingClass == infoUid.definingClass && field.name == infoUid.name } == true }
    if (read < 0) return null
    return copies.drop(read + 1).firstOrNull { it.opcode == Opcode.IPUT_OBJECT }?.getReference<FieldReference>()
        ?.takeIf { it.definingClass == request.type && it.type == "Ljava/lang/String;" }
}

/**
 * Local edits on other profiles, message avatars (#599): at the top of each load of every
 * message avatar loader, hands the extension the view it loads into and the account, so the kept
 * picture goes over the Inbox row, the chat's top bar and the chat's messages. A group's loads,
 * and the loads by a picture's address alone, hand no account and take ours off a reused view.
 */
internal fun hookMessageAvatars() {
    val loaders = messageAvatarLoaders { classDefByOrNull(it) }
        ?: throw PatchException("$MESSAGE_FEATURE: IMAvatarLoaderImpl no longer makes the message avatar loaders it did.")
    for (loader in loaders) {
        val mutable = mutableClassDefBy(loader.type.type)
        for (load in loader.loads) {
            val uid = load.request?.let { index ->
                val request = load.method.parameterTypes[index].toString()
                messageAvatarRequestUid(classDefBy(request)) { classDefByOrNull(it) }
                    ?: throw PatchException("$MESSAGE_FEATURE: $request no longer copies its account ID.")
            }
            mutable.findMutableMethodOf(load.method).addMessageAvatarHook(loader.view, load.request, uid)
        }
    }
}

/** The free locals a load's hook needs at entry: the view, and the account when the load has one. */
internal fun messageAvatarHookRegisters(request: Int?, uid: FieldReference?) = if (request == null || uid == null) 1 else 2

/**
 * At the top of a load, where nothing jumps: the loader's view, and the request's account or null.
 * A load with no account hands only the view, so it needs one free register (48.1.3's string
 * load in the second loader has just the one).
 */
internal fun MutableMethod.addMessageAvatarHook(view: Field, request: Int?, uid: FieldReference?) {
    val needed = messageAvatarHookRegisters(request, uid)
    if (implementation!!.registerCount - numberOfParameterRegisters < needed) {
        throw PatchException("$MESSAGE_FEATURE: $definingClass->$name has no $needed free registers.")
    }
    val view = """
        move-object/from16 v0, p0
        iget-object v0, v0, ${view.definingClass}->${view.name}:${view.type}
    """
    if (request == null || uid == null) {
        addInstructions(0, "$view\ninvoke-static { v0 }, $MESSAGE_EXTENSION->onAccountlessAvatar(Ljava/lang/Object;)V")
        return
    }
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, v${parameterRegister(request)}
            const/4 v1, 0x0
            if-eqz v0, :hushfeed_message_avatar_no_request
            iget-object v1, v0, ${uid.definingClass}->${uid.name}:Ljava/lang/String;
            :hushfeed_message_avatar_no_request
            $view
            invoke-static { v0, v1 }, $MESSAGE_EXTENSION->onMessageAvatar(Ljava/lang/Object;Ljava/lang/String;)V
        """,
    )
}
