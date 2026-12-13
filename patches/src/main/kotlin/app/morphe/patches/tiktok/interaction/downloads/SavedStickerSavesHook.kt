/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.tiktok.misc.comment.STICKER_API
import app.morphe.patches.tiktok.misc.comment.isSavedStickersRead
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsWithLabels
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

internal const val SAVED_STICKER_SAVES = "Lapp/morphe/extension/tiktok/download/SavedStickerSaves;"
internal const val SAVED_STICKER_ITEM = "Lcom/ss/android/ugc/aweme/im/common/model/StickerItem;"
private const val SAVED_STICKER_OBJECT = "Ljava/lang/Object;"

/**
 * The add to Saved that every way of saving a sticker ends in (#597): BasicStickerRepository's
 * addFavouriteSticker (17P2 on TikTok 48.0.2), which puts the sticker at the top of the Saved list.
 * The server's add calls it once it went through, and so do Create and Photo to sticker. The
 * interface keeps the name. Of its other implementations, one hands the add on to the repository
 * and one is an empty stand-in, so the one that does the work calls no other add and has more than
 * a return. Once TikTok has loaded its chat module, the module's repository does the add instead.
 */
internal fun Method.isSavedStickerAdd(): Boolean {
    if (name != "addFavouriteSticker" || returnType != "V" ||
        parameterTypes.map { it.toString() } != listOf(SAVED_STICKER_ITEM) ||
        AccessFlags.STATIC.isSet(accessFlags) || AccessFlags.ABSTRACT.isSet(accessFlags)
    ) return false
    val instructions = implementation?.instructions?.toList() ?: return false
    return instructions.size > 1 && instructions.none {
        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "addFavouriteSticker"
    }
}

internal object SavedStickerAddFingerprint : Fingerprint(
    name = "addFavouriteSticker",
    returnType = "V",
    parameters = listOf(SAVED_STICKER_ITEM),
    custom = { method, _ -> method.isSavedStickerAdd() },
)

/** Hands the added sticker to the extension before the repository does anything with it. */
internal fun MutableMethod.addSavedStickerHook() {
    addInstructions(0, "invoke-static/range { p1 .. p1 }, $SAVED_STICKER_SAVES->onAdded(Ljava/lang/Object;)V")
}

/**
 * The sticker store's front (0Hfv on TikTok 48.0.4), whose addFavouriteSticker hands the sticker on
 * to whichever repository the store service names, through the interface it implements. Once
 * TikTok has loaded its chat module, the module's own sticker store and repository do the add, and
 * the patch never sees the module's code (a dex packed as lib/<abi>/libdex_df_im_bootfinish.so,
 * which TikTok loads itself), so the add's start and the base repository's add above never run
 * then. The module still puts every add it read back from the server through this front, a
 * comment's Save sticker included (#597).
 */
internal fun Method.isSavedStickerStoreFront(classDef: ClassDef): Boolean {
    if (name != "addFavouriteSticker" || returnType != "V" ||
        parameterTypes.map { it.toString() } != listOf(SAVED_STICKER_ITEM) ||
        AccessFlags.STATIC.isSet(accessFlags) || AccessFlags.ABSTRACT.isSet(accessFlags)
    ) return false
    val adds = implementation?.instructions?.mapNotNull { it.methodCall() }
        ?.filter { it.name == "addFavouriteSticker" } ?: return false
    val handedOn = adds.singleOrNull() ?: return false
    return handedOn.definingClass in classDef.interfaces && handedOn.returnType == "V" &&
        handedOn.parameterTypes.map { it.toString() } == listOf(SAVED_STICKER_ITEM)
}

internal object SavedStickerStoreFrontFingerprint : Fingerprint(
    name = "addFavouriteSticker",
    returnType = "V",
    parameters = listOf(SAVED_STICKER_ITEM),
    custom = { method, classDef -> method.isSavedStickerStoreFront(classDef) },
)

/** Hands the sticker to the extension before the front hands it on. */
internal fun MutableMethod.addSavedStickerStoreFrontHook() {
    addInstructions(0, "invoke-static/range { p1 .. p1 }, $SAVED_STICKER_SAVES->onStoreAdded(Ljava/lang/Object;)V")
}

internal const val RETROFIT = "Lcom/bytedance/retrofit2/Retrofit;"

/**
 * The InvocationHandler behind every Retrofit service of TikTok's (06Q1 on 48.0.4): its invoke takes
 * the proxy, the service method and the arguments, and loads the method's request from Retrofit.
 * StickerApiV2's favorites/update runs through it whichever module sends it.
 */
internal object RetrofitInvokeFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/reflect/Method;", "[Ljava/lang/Object;"),
    custom = { method, _ ->
        method.implementation?.instructions?.any {
            it.methodCall()?.let { call -> call.definingClass == RETROFIT && call.name == "loadServiceMethod" } == true
        } == true
    },
)

/** Hands the extension the service method and its arguments first thing, for the sticker request log. */
internal fun MutableMethod.addStickerRequestLog() {
    addInstructions(0, "invoke-static/range { p2 .. p3 }, $SAVED_STICKER_SAVES->onApiCall(Ljava/lang/reflect/Method;[Ljava/lang/Object;)V")
}

/**
 * The sticker store helper in the app's own code, whose add to Saved every Save sticker runs while
 * TikTok's chat module isn't loaded (#597). Once it is, the module's helper takes its place.
 */
internal const val SAVED_STICKER_HELPER = "Lcom/ss/android/ugc/aweme/im/sticker/basic/stickerstore/BasicStickerStoreHelper;"

private fun Instruction.methodCall(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference
private fun Instruction.fieldRead(): FieldReference? = (this as? ReferenceInstruction)?.reference as? FieldReference
private fun Instruction.typeNamed(): String? = ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type
private fun registersOf(type: String) = if (type == "J" || type == "D") 2 else 1

/**
 * StickerApiV2's im/sticker/favorites/update, the server's add to and removal from Saved: the
 * sticker's id, its type, the action, the id as text, a flag, a string and the continuation.
 */
internal fun MethodReference.isSavedStickerUpdate(): Boolean {
    val parameters = parameterTypes.map { it.toString() }
    return definingClass == STICKER_API && returnType == SAVED_STICKER_OBJECT && parameters.size == 7 &&
        parameters.subList(0, 6) == listOf("J", "I", "I", "Ljava/lang/String;", "Z", "Ljava/lang/String;")
}

/**
 * The start of TikTok's add to Saved (#597): the sticker store helper's addFavSticker, which every
 * Save sticker runs (a comment's, from the sticker menu or the long-press sheet, a chat sticker's
 * or GIF's favourite, the sticker panel's own add) and the only method that sends the server an
 * add. It takes the sticker's id, that id as text and its type in a row, and the continuation
 * last. As a suspend function it runs again each time it resumes, then with its own continuation
 * class and nothing in the other parameters. Each number here is a p register.
 */
internal class SavedStickerAddStart(val continuation: String, val id: Int, val textId: Int, val type: Int, val last: Int)

/** The add's start, or null for any other method. */
internal fun savedStickerAddStart(method: Method): SavedStickerAddStart? {
    if (AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != SAVED_STICKER_OBJECT) return null
    val types = method.parameterTypes.map { it.toString() }
    val code = method.implementation?.instructions?.toList() ?: return null
    val update = code.mapNotNull { it.methodCall() }.filter { it.isSavedStickerUpdate() }.singleOrNull() ?: return null
    if (types.lastOrNull() != update.parameterTypes.last().toString()) return null
    val adds = code.any { instruction ->
        instruction.opcode == Opcode.SGET_OBJECT &&
            instruction.fieldRead()?.let { it.name == "ADD" && it.type == it.definingClass } == true
    }
    if (!adds || types.count { it == "J" } != 1) return null
    val id = types.indexOf("J")
    if (types.getOrNull(id + 1) != "Ljava/lang/String;" || types.getOrNull(id + 2) != "I") return null
    val tested = code.filter { it.opcode == Opcode.INSTANCE_OF }.mapNotNull { it.typeNamed() }.toSet()
    val made = code.filter { it.opcode == Opcode.NEW_INSTANCE }.mapNotNull { it.typeNamed() }.toSet()
    val continuation = tested.intersect(made).singleOrNull() ?: return null
    fun p(index: Int) = 1 + types.take(index).sumOf(::registersOf)
    return SavedStickerAddStart(continuation, p(id), p(id + 1), p(id + 2), p(types.size - 1))
}

internal object SavedStickerAddStartFingerprint : Fingerprint(
    definingClass = SAVED_STICKER_HELPER,
    returnType = SAVED_STICKER_OBJECT,
    custom = { method, _ -> savedStickerAddStart(method) != null },
)

/**
 * Hands the extension the sticker's id, id as text and type first thing, before any check of
 * TikTok's, where none of the method's own registers is in use yet. A resume (its own continuation
 * in the last parameter) skips the call, so one add is one call.
 */
internal fun MutableMethod.addSavedStickerAddStartHook(start: SavedStickerAddStart) {
    val implementation = implementation ?: throw PatchException("Downloads: the add to Saved's start has no code")
    val parameters = 1 + parameterTypes.sumOf { registersOf(it.toString()) }
    if (implementation.registerCount - parameters < 4) {
        throw PatchException("Downloads: the add to Saved's start has too few registers for its hook")
    }
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v0, p${start.last}
            instance-of v0, v0, ${start.continuation}
            if-nez v0, :saved_sticker_add_resumed
            move-wide/from16 v0, p${start.id}
            move-object/from16 v2, p${start.textId}
            move/from16 v3, p${start.type}
            invoke-static { v0, v1, v2, v3 }, $SAVED_STICKER_SAVES->onAddStarted(JLjava/lang/String;I)V
        """,
        ExternalLabel("saved_sticker_add_resumed", getInstruction(0)),
    )
}

/** The sticker API's static getter and its saved stickers read, with the invoke the read takes. */
internal class SavedStickerRead(val getter: MethodReference, val read: MethodReference, val invoke: String) {
    val continuation: String get() = read.parameterTypes.last().toString()
}

private fun MethodReference.savedDescriptor() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

/**
 * The read SavedStickerSaves' bridge makes: StickerApiV2's im/sticker/favorites call (cursor,
 * count, in-house Tenor flag, source, continuation), through the getter Create stickers uses.
 */
internal fun savedStickerRead(apiGetter: Method, api: ClassDef): SavedStickerRead {
    if (api.type != STICKER_API) throw PatchException("Downloads: ${api.type} is not the sticker API")
    if (!AccessFlags.STATIC.isSet(apiGetter.accessFlags) || apiGetter.returnType != STICKER_API ||
        apiGetter.parameterTypes.isNotEmpty()
    ) throw PatchException("Downloads: the sticker API getter isn't a static getter")
    val reads = api.methods.filter { it.isSavedStickersRead() }
    if (reads.size != 1) throw PatchException("Downloads: the sticker API declares ${reads.size} saved sticker reads, expected 1")
    val read = reads.single()
    val invoke = if (AccessFlags.INTERFACE.isSet(api.accessFlags)) "invoke-interface" else "invoke-virtual"
    return SavedStickerRead(
        ImmutableMethodReference(apiGetter.definingClass, apiGetter.name, apiGetter.parameterTypes, apiGetter.returnType),
        ImmutableMethodReference(read.definingClass, read.name, read.parameterTypes, read.returnType),
        invoke,
    )
}

/** A bridge with [locals] registers of its own ahead of its parameters, a long taking two. */
private fun savedStickerBridge(name: String, parameters: List<String>, returnType: String, locals: Int, accessFlags: Int, smali: String) =
    MutableMethod(
        ImmutableMethod(
            SAVED_STICKER_SAVES, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType, accessFlags,
            null, null,
            ImmutableMethodImplementation(locals + parameters.sumOf { if (it == "J" || it == "D") 2 else 1 }, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, smali) }

/** The bodies SavedStickerSaves' two stubs get, by name. */
internal fun savedStickerBridges(
    read: SavedStickerRead,
    flagsFor: (String) -> Int = { AccessFlags.STATIC.value },
): List<MutableMethod> = listOf(
    // The API object, the cursor and count (two registers each), the flag TikTok's load more
    // passes, no source and the continuation, copied into one range of eight locals ahead of the
    // stub's five parameter registers.
    savedStickerBridge(
        "readSaved", listOf("J", "J", SAVED_STICKER_OBJECT), SAVED_STICKER_OBJECT, 8, flagsFor("readSaved"),
        """
            invoke-static { }, ${read.getter.savedDescriptor()}
            move-result-object v0
            move-wide/from16 v1, p0
            move-wide/from16 v3, p2
            const/4 v5, 0x1
            const/4 v6, 0x0
            move-object/from16 v7, p4
            check-cast v7, ${read.continuation}
            ${read.invoke}/range { v0 .. v7 }, ${read.read.savedDescriptor()}
            move-result-object v0
            return-object v0
        """,
    ),
    savedStickerBridge(
        "continuationType", listOf(), "Ljava/lang/Class;", 1, flagsFor("continuationType"),
        """
            const-class v0, ${read.continuation}
            return-object v0
        """,
    ),
)

/** Puts the bridges in place of SavedStickerSaves' stubs, each keeping its stub's flags as R8 left them. */
internal fun MutableClass.swapSavedStickerStubs(read: SavedStickerRead) {
    val stubs = savedStickerBridges(read).associate { shape ->
        val stub = methods.singleOrNull {
            it.name == shape.name && it.returnType == shape.returnType &&
                it.parameterTypes.map { type -> type.toString() } == shape.parameterTypes.map { type -> type.toString() }
        } ?: throw PatchException("Downloads: SavedStickerSaves has no ${shape.name} stub")
        if (!AccessFlags.STATIC.isSet(stub.accessFlags)) throw PatchException("Downloads: the ${shape.name} stub isn't static")
        shape.name to stub
    }
    for (bridge in savedStickerBridges(read) { name -> stubs.getValue(name).accessFlags }) {
        methods.remove(stubs.getValue(bridge.name))
        methods.add(bridge)
    }
}
