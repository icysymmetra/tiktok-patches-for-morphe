/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.privacy

import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.argumentRegister
import app.morphe.util.cloneMutable
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

internal const val ACCOUNT_CLEANUP_SOURCES = "Lapp/morphe/extension/tiktok/privacy/AccountCleanupSources;"
private const val SERVICE_MANAGER = "Lcom/ss/android/ugc/aweme/framework/services/ServiceManager;"

/** The profile's Liked tab request. */
internal const val LIKED_LIST_PATH = "/aweme/v1/aweme/favorite/"
/** Adds a video to Favorites or takes it out. */
internal const val COLLECT_PATH = "/aweme/v1/aweme/collect/"
/** The Favorites page's video list. */
internal const val LIST_COLLECTION_PATH = "/aweme/v1/aweme/listcollection/"
/** What the Favorites page's "unavailable" notice sends to clear saved videos deleted since. */
internal const val REMOVE_UNAVAILABLE_PATH = "/aweme/v1/aweme/collect/removeinvalid"

@Suppress("unused")
val accountCleanupPatch = bytecodePatch(
    name = "Account cleanup",
    description = "Adds Remove all reposts, Remove all likes, Clear Favorites, Remove all comments, " +
        "Remove selected comments and Unfollow accounts that don't follow you back to Metra " +
        "settings > Privacy. Each one takes items off your account one at a time through TikTok's own " +
        "requests, with a pause between them, and stops on the first error. A switch there also lets " +
        "one tap remove a video from your own Liked videos, Favorites or Reposts.",
) {
    category("Privacy")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())
    execute {
        val liked = mutableSetOf<String>()
        val favorites = mutableSetOf<String>()
        val unavailable = mutableSetOf<String>()
        classDefForEach { classDef ->
            if (isLikedListService(classDef)) liked += classDef.type
            if (isFavoritesService(classDef)) favorites += classDef.type
            if (isUnavailableFavoritesService(classDef)) unavailable += classDef.type
        }
        // The repost and like services keep their names and the extension reaches them itself.
        // These three are renamed in every build, so their bridges make them the way TikTok does.
        val likedService = liked.singleOrPatchException("Account cleanup: liked videos list service")
        val apiHost = serviceRecipe(likedService, "liked videos list")
        fillServiceBridge("likedListService", likedService, apiHost)
        val favoritesService = favorites.singleOrPatchException("Account cleanup: Favorites service")
        fillServiceBridge("favoritesService", favoritesService, serviceRecipe(favoritesService, "Favorites"))
        val unavailableService = unavailable.singleOrPatchException("Account cleanup: unavailable Favorites service")
        fillServiceBridge("unavailableFavoritesService", unavailableService,
            serviceRecipe(unavailableService, "unavailable Favorites"))
        // No named service lists or deletes your comments (#442). TikTok's general request
        // service asks any path, and made on the liked list's client it asks the same API host.
        if (classDefByOrNull(NETWORK_API)?.let(::isNetworkApi) != true) {
            throw PatchException("Account cleanup: TikTok's general request service ($NETWORK_API) changed")
        }
        fillServiceBridge("networkService", NETWORK_API, apiHost)
        // The profile's Reposts tab asks for your reposts with three things more on your own
        // profile, and only that list says when you made each (#598). TikTok works them out
        // with renamed calls, so these bridges make the same calls.
        val repostsTab = repostsTabRequest(classDefBy(REPOSTS_TAB_VIEW_MODEL)) { type -> classDefByOrNull(type) }
        fillRepostsTabBridge("ownRepostsTabScene", repostsTab.sceneSmali())
        fillRepostsTabBridge("repostsTabCarriers", callSmali(repostsTab.carriers))
        fillRepostsTabBridge("repostsTabExperiments", callSmali(repostsTab.experiments))
        if (hookQuickRemove(packageMetadata.versionName)) {
            SettingsStatusLoadFingerprint.method.addInstruction(0,
                "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableQuickRemove()V")
        }
        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableAccountCleanup()V")
    }
}

/** How TikTok makes [service], which has to be one way. */
private fun serviceRecipe(service: String, what: String): ServiceRecipe =
    // Only a method that casts to the service can make it, and the patcher's type index finds
    // those without reading the rest of TikTok.
    Fingerprint(filters = listOf(checkCast(service))).matchAllOrNull().orEmpty()
        .flatMap { match -> serviceRecipes(match.originalMethod) }
        .filter { (made, _) -> made == service }
        .map { (_, recipe) -> recipe }
        .distinct()
        .singleOrPatchException("Account cleanup: how TikTok makes the $what service")

/** The bridge's name comes first so ExtensionBridgeLookupTest can read it at each call. */
private fun fillServiceBridge(name: String, service: String, recipe: ServiceRecipe) = run {
    val sources = mutableClassDefBy(ACCOUNT_CLEANUP_SOURCES)
    val original = sources.methods.filter { it.name == name }
        .singleOrPatchException("Account cleanup: extension $name bridge")
    val bridge = original.cloneMutable(additionalRegisters = 2)
    sources.methods.remove(original)
    sources.methods.add(bridge)
    bridge.makeService(service, recipe)
}

/**
 * How TikTok makes one of its request services: the network factory taken from ServiceManager
 * by its class, a client for one host from that factory, and the service from the client.
 */
internal data class ServiceRecipe(
    val factory: MethodReference,
    val factoryCall: Opcode,
    val host: FieldReference,
    val create: MethodReference,
    val createCall: Opcode,
)

private fun Method.annotatedWith(path: String) = annotations.any { annotation ->
    annotation.elements.any { (it.value as? StringEncodedValue)?.value == path }
}

/** The query or form name each parameter's request annotation gives it. */
private fun Method.requestNames(): List<String?> = parameters.map { parameter ->
    parameter.annotations.firstNotNullOfOrNull { annotation ->
        annotation.elements.firstNotNullOfOrNull { (it.value as? StringEncodedValue)?.value }
    }
}

/** The service behind the profile's Liked tab: its list request takes a secure uid and a cursor. */
internal fun isLikedListService(classDef: ClassDef) = AccessFlags.INTERFACE.isSet(classDef.accessFlags) &&
    classDef.methods.any { method ->
        method.annotatedWith(LIKED_LIST_PATH) &&
            method.requestNames().containsAll(listOf("sec_user_id", "max_cursor", "count"))
    }

/** The service the Favorites page lists with and takes a video out of Favorites with. */
internal fun isFavoritesService(classDef: ClassDef) = AccessFlags.INTERFACE.isSet(classDef.accessFlags) &&
    classDef.methods.any { it.annotatedWith(COLLECT_PATH) && it.requestNames() == listOf("aweme_id", "action") } &&
    classDef.methods.any { it.annotatedWith(LIST_COLLECTION_PATH) }

/**
 * TikTok's general request service, kept by name: a GET or a form POST to any path on its
 * client's host, the answer's body a String. The comment cleanup (#442) calls these by name.
 */
internal const val NETWORK_API = "Lcom/bytedance/ttnet/INetworkApi;"
private val DO_GET = listOf("Z", "I", "Ljava/lang/String;", "Ljava/util/Map;", "Ljava/util/List;", "Ljava/lang/Object;")
private val DO_POST = listOf("I", "Ljava/lang/String;", "Ljava/util/Map;", "Ljava/util/Map;", "Ljava/util/List;", "Ljava/lang/Object;")

/** The general request service with the one doGet and one doPost the extension calls. */
internal fun isNetworkApi(classDef: ClassDef): Boolean {
    if (classDef.type != NETWORK_API || !AccessFlags.INTERFACE.isSet(classDef.accessFlags) ||
        !AccessFlags.PUBLIC.isSet(classDef.accessFlags)) return false
    // The extension finds each by name and parameter count, so an overload would be a guess.
    fun only(name: String, parameters: List<String>) = classDef.methods.filter { it.name == name }
        .let { found -> found.size == 1 && found.single().parameterTypes.map { it.toString() } == parameters }
    return only("doGet", DO_GET) && only("doPost", DO_POST)
}

/** The service the Favorites page's "unavailable" notice clears deleted saved videos with, from a cursor. */
internal fun isUnavailableFavoritesService(classDef: ClassDef) = AccessFlags.INTERFACE.isSet(classDef.accessFlags) &&
    classDef.methods.any { it.annotatedWith(REMOVE_UNAVAILABLE_PATH) && it.requestNames() == listOf("cursor") }

/** A two-register call through an interface or a virtual method, or null. */
private fun Instruction.twoRegisterCall(): MethodReference? {
    if (opcode != Opcode.INVOKE_INTERFACE && opcode != Opcode.INVOKE_VIRTUAL) return null
    if ((this as FiveRegisterInstruction).registerCount != 2) return null
    return (this as ReferenceInstruction).reference as? MethodReference
}

private fun Instruction.classLoaded(): String? =
    if (opcode == Opcode.CONST_CLASS) ((this as ReferenceInstruction).reference as? TypeReference)?.type else null

private fun Instruction.isCreateCall(): Boolean {
    val call = twoRegisterCall() ?: return false
    return call.name == "create" && call.returnType == "Ljava/lang/Object;" &&
        call.parameterTypes.map { it.toString() } == listOf("Ljava/lang/Class;")
}

/**
 * Each service [method] makes the way TikTok makes its request services, with the service's
 * type. The shape, in order: a static String field read (the host), a factory call taking it
 * whose answer becomes the client, `const-class` of the service, and the client's
 * `create(Class)` taking that class. The factory has to come from ServiceManager by its class
 * earlier in the method.
 */
internal fun serviceRecipes(method: Method): List<Pair<String, ServiceRecipe>> {
    val instructions = method.implementation?.instructions ?: return emptyList()
    if (instructions.none { it.isCreateCall() }) return emptyList()
    val code = instructions.toList()
    val found = mutableListOf<Pair<String, ServiceRecipe>>()
    for (index in 3 until code.size - 1) {
        val service = code[index].classLoaded() ?: continue
        val createCall = code[index + 1]
        if (!createCall.isCreateCall()) continue
        val create = createCall.twoRegisterCall()!!
        createCall as FiveRegisterInstruction
        if (createCall.registerD != (code[index] as OneRegisterInstruction).registerA) continue
        val client = code[index - 1]
        if (client.opcode != Opcode.MOVE_RESULT_OBJECT ||
            (client as OneRegisterInstruction).registerA != createCall.registerC) continue
        val factoryCall = code[index - 2]
        val factory = factoryCall.twoRegisterCall() ?: continue
        if (factory.returnType != create.definingClass ||
            factory.parameterTypes.map { it.toString() } != listOf("Ljava/lang/String;")) continue
        val hostRead = code[index - 3]
        if (hostRead.opcode != Opcode.SGET_OBJECT) continue
        val host = (hostRead as ReferenceInstruction).reference as FieldReference
        if (host.type != "Ljava/lang/String;" ||
            (hostRead as OneRegisterInstruction).registerA != (factoryCall as FiveRegisterInstruction).registerD) continue
        val before = code.subList(0, index - 3)
        if (before.none { it.classLoaded() == factory.definingClass }) continue
        if (before.none { instruction ->
                val called = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                called != null && called.definingClass == SERVICE_MANAGER && called.name == "getService"
            }) continue
        found += service to ServiceRecipe(
            ImmutableMethodReference.of(factory), factoryCall.opcode,
            ImmutableFieldReference.of(host),
            ImmutableMethodReference.of(create), createCall.opcode,
        )
    }
    return found
}

private fun callMnemonic(opcode: Opcode) = when (opcode) {
    Opcode.INVOKE_INTERFACE -> "invoke-interface"
    Opcode.INVOKE_VIRTUAL -> "invoke-virtual"
    else -> throw PatchException("Account cleanup: TikTok makes its services with $opcode")
}

private fun MethodReference.descriptor() =
    "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

/**
 * Fills a static bridge that answers Object with the service made the way [recipe] says, in two
 * scratch registers and straight-line code.
 */
internal fun MutableMethod.makeService(service: String, recipe: ServiceRecipe) {
    val factoryClass = recipe.factory.definingClass
    addInstructions(0, """
        invoke-static {}, $SERVICE_MANAGER->get()$SERVICE_MANAGER
        move-result-object v0
        const-class v1, $factoryClass
        invoke-virtual {v0, v1}, $SERVICE_MANAGER->getService(Ljava/lang/Class;)Ljava/lang/Object;
        move-result-object v0
        check-cast v0, $factoryClass
        sget-object v1, ${recipe.host.definingClass}->${recipe.host.name}:${recipe.host.type}
        ${callMnemonic(recipe.factoryCall)} {v0, v1}, ${recipe.factory.descriptor()}
        move-result-object v0
        const-class v1, $service
        ${callMnemonic(recipe.createCall)} {v0, v1}, ${recipe.create.descriptor()}
        move-result-object v0
        return-object v0
    """)
}

/** The profile's Reposts tab, which lists your reposts with when you made each (#598). */
internal const val REPOSTS_TAB_VIEW_MODEL = "Lcom/ss/android/ugc/aweme/upvote/detail/reposttab/RepostListViewModel;"
/** The tab's list request, the plain list's path with what the tab adds. */
private const val MERGED_REPOST_LIST = "getRepostVideoListMerged"
/** The tab's scene for your own profile, as TikTok's scene list names it. */
private const val OWN_REPOSTS_TAB = "MY_UPVOTE_TAB"

/**
 * What the Reposts tab adds to its list request on your own profile, as TikTok works it out:
 * its scene for your own tab (an entry of TikTok's scene list and the getter of its number), and
 * the static calls whose answers it sends as the carrier types and the experiment flags.
 */
internal data class RepostsTabRequest(
    val ownTab: FieldReference,
    val sceneNumber: MethodReference,
    val carriers: MethodReference,
    val experiments: MethodReference,
)

private fun Instruction.mergedRepostList(): MethodReference? =
    ((this as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { it.name == MERGED_REPOST_LIST }

/**
 * Reads [RepostsTabRequest] off the one method of [viewModel] that sends the tab's list request.
 * The request's own declaration, which [classOf] finds on the API or one of its interfaces, names
 * each argument, and the carrier types and the experiment flags each have to be the answer of a
 * static call that takes nothing.
 */
internal fun repostsTabRequest(viewModel: ClassDef, classOf: (String) -> ClassDef?): RepostsTabRequest {
    val senders = viewModel.methods.filter { method -> method.implementation?.instructions?.any { it.mergedRepostList() != null } == true }
    val sender = senders.singleOrNull()
        ?: throw PatchException("Account cleanup: ${senders.size} Reposts tab methods send its list request, expected 1")
    val code = sender.implementation!!.instructions.toList()
    val at = code.indexOfFirst { it.mergedRepostList() != null }
    val request = code[at].mergedRepostList()!!
    val types = request.parameterTypes.map { it.toString() }
    val api = classOf(request.definingClass)
        ?: throw PatchException("Account cleanup: no ${request.definingClass} for the Reposts tab's request")
    val declared = (listOf(api) + api.interfaces.mapNotNull(classOf)).flatMap { it.methods }.firstOrNull { method ->
        method.name == MERGED_REPOST_LIST && method.parameterTypes.map { it.toString() } == types && method.requestNames().any { it != null }
    } ?: throw PatchException("Account cleanup: the Reposts tab's request has no declaration naming its arguments")
    val names = declared.requestNames()

    /** The static call whose answer the request sends as [name]. */
    fun answerOf(name: String): MethodReference {
        val index = names.indexOf(name)
        if (index < 0 || types[index] != "Ljava/lang/String;") {
            throw PatchException("Account cleanup: the Reposts tab's request sends no $name text")
        }
        val slot = 1 + types.take(index).sumOf { if (it == "J" || it == "D") 2 else 1 }
        val register = code[at].argumentRegister(slot)
            ?: throw PatchException("Account cleanup: the Reposts tab's request has no register for $name")
        val written = (at - 1 downTo 1).firstOrNull { step ->
            val instruction = code[step]
            instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == register
        } ?: throw PatchException("Account cleanup: nothing gives the Reposts tab's $name")
        val call = (code[written - 1] as? ReferenceInstruction)?.reference as? MethodReference
        if (code[written].opcode != Opcode.MOVE_RESULT_OBJECT || code[written - 1].opcode != Opcode.INVOKE_STATIC ||
            call == null || call.parameterTypes.isNotEmpty() || call.returnType != "Ljava/lang/String;"
        ) throw PatchException("Account cleanup: the Reposts tab's $name isn't a static call's answer")
        return ImmutableMethodReference.of(call)
    }

    val ownTabs = code.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.SGET_OBJECT) return@mapNotNull null
        ((instruction as ReferenceInstruction).reference as FieldReference).takeIf { it.name == OWN_REPOSTS_TAB }
    }.distinct()
    val ownTab = ownTabs.singleOrNull()
        ?: throw PatchException("Account cleanup: the Reposts tab reads ${ownTabs.size} $OWN_REPOSTS_TAB scenes, expected 1")
    val numbers = code.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.INVOKE_VIRTUAL) return@mapNotNull null
        ((instruction as ReferenceInstruction).reference as MethodReference).takeIf { call ->
            call.definingClass == ownTab.type && call.parameterTypes.isEmpty() && call.returnType == "I"
        }
    }.distinct()
    val sceneNumber = numbers.singleOrNull()
        ?: throw PatchException("Account cleanup: the Reposts tab reads its scene's number ${numbers.size} ways, expected 1")
    return RepostsTabRequest(
        ImmutableFieldReference.of(ownTab), ImmutableMethodReference.of(sceneNumber),
        answerOf("carrier_type"), answerOf("experiment_map"),
    )
}

/** The scene bridge's body: the tab's scene for your own profile, as a number. */
internal fun RepostsTabRequest.sceneSmali() = """
    sget-object v0, ${ownTab.definingClass}->${ownTab.name}:${ownTab.type}
    invoke-virtual {v0}, ${sceneNumber.descriptor()}
    move-result v0
    return v0
"""

/** A text bridge's body: what [call] answers. */
internal fun callSmali(call: MethodReference) = """
    invoke-static {}, ${call.descriptor()}
    move-result-object v0
    return-object v0
"""

/** Puts [smali] ahead of the stub's own body. The bridge's name comes first for ExtensionBridgeLookupTest. */
private fun fillRepostsTabBridge(name: String, smali: String) = run {
    val sources = mutableClassDefBy(ACCOUNT_CLEANUP_SOURCES)
    val original = sources.methods.filter { it.name == name }
        .singleOrPatchException("Account cleanup: extension $name bridge")
    val bridge = original.cloneMutable(additionalRegisters = 1)
    sources.methods.remove(original)
    sources.methods.add(bridge)
    bridge.addInstructions(0, smali)
}
