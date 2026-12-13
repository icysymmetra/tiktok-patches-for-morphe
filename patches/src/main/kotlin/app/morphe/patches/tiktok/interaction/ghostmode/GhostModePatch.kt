/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 * Follows eduardo3677-ai/tiktok-patches-for-morphe.
 */
package app.morphe.patches.tiktok.interaction.ghostmode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.live.ENTER_ROOM_CONFIG
import app.morphe.patches.tiktok.interaction.live.LIVE_PLAY_FRAGMENT
import app.morphe.patches.tiktok.interaction.live.LivePlayFragmentResumeFingerprint
import app.morphe.patches.tiktok.interaction.publishdate.LikedListRequestFingerprint
import app.morphe.patches.tiktok.misc.theme.declaredVersions
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.navigation.MainNewIntentFingerprint
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.isTikTokLite
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.shared.guardAtEntry
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import app.morphe.util.cloneMutable
import app.morphe.util.findMutableMethodOf
import app.morphe.util.singleOrPatchException
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

// The classes each reporter lives in, a suffix like /Name;, shared by its fingerprint and the
// narrowed search below.
internal const val STORY_API = "/StoryApi;"
internal const val PROFILE_VIEWER_API = "/ProfileViewerApiService;"
internal const val TYPING_STATUS_SENDER = "/TypingStatusSenderTimer;"

/**
 * Reports that a story was seen, opened or interacted with.
 *
 * <p>definingClass repeats what the custom block checks so the search reads only the classes it
 * names (matchAllInDefiningClasses); without it every method of TikTok was tried (#54).
 */
internal object StoryViewReportFingerprint : Fingerprint(
    definingClass = STORY_API,
    custom = { method, classDef ->
        classDef.endsWith(STORY_API) &&
            method.name in setOf("reportStoryViewed", "reportUserInteraction", "reportStoryReveal")
    },
)

/** Records a profile visit against the profile's viewer list. */
internal object ProfileViewReportFingerprint : Fingerprint(
    definingClass = PROFILE_VIEWER_API,
    custom = { method, classDef ->
        classDef.endsWith(PROFILE_VIEWER_API) && method.name == "reportView"
    },
)

/** Pushes the "typing…" indicator into a conversation. */
internal object TypingStatusSenderFingerprint : Fingerprint(
    definingClass = TYPING_STATUS_SENDER,
    custom = { method, classDef ->
        classDef.endsWith(TYPING_STATUS_SENDER) &&
            method.parameterTypes.size == 1 &&
            method.parameterTypes[0] == "Ljava/lang/String;" &&
            method.returnType == "V"
    },
)

/**
 * TikTok's play report sender (/aweme/v1/aweme/stats/). Every story view sends one with the
 * story's aid, play_delta=1 and story_consumption_type, beside the StoryApi report above, so a
 * viewer list still filled with only that one blocked (#39). R8 names it on every build (47.0.3
 * LX/09gS.LIZIZ, 47.1.3 LX/09b8.LIZIZ); its monitor string and its shape find it.
 */
internal object AwemeStatsSenderFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "Ljava/lang/String;", "I", "Ljava/lang/String;", "I",
        "Lcom/ss/android/ugc/aweme/feed/model/Aweme;", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function1;",
    ),
    strings = listOf("aweme_stats_monitor"),
    custom = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) },
)

internal const val STORY_USER = "Lcom/ss/android/ugc/aweme/profile/model/User;"
internal const val STORY_FILTER_INFO = "Lcom/ss/android/ugc/aweme/profile/model/UserFilterStoryInfo;"
internal const val STORY_ALL_METADATA = "Lcom/ss/android/ugc/aweme/profile/model/UserAllStoryMetadata;"
internal const val STORY_READS_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/StoryReads;"

/**
 * TikTok working out a person's story ring (#427). It takes the person's story status, or on
 * another branch each story's viewed flag, and its answer goes into the status store the inbox,
 * the profile and the feed all draw their rings from. R8 names it (48.0.2 LX/0AMB;->LJIILLIIL); its
 * log line and its three model parameters find it.
 */
internal object StoryStatusComputeFingerprint : Fingerprint(
    parameters = listOf(STORY_USER, STORY_FILTER_INFO, STORY_ALL_METADATA),
    strings = listOf("computeStoryStatusByMetaData, previousStatus: "),
)

/**
 * Hands the person and the stories TikTok leaves out of the ring to [STORY_READS_EXTENSION] at
 * the top of the method, so the stories Ghost mode kept unreported are already marked watched
 * when TikTok reads the status and the flags.
 */
internal fun MutableMethod.keepWatchedStoriesWatched() {
    if (parameterTypes.map { it.toString() }.take(2) != listOf(STORY_USER, STORY_FILTER_INFO)) {
        throw PatchException("Ghost mode: the story ring no longer starts with the person and the left-out stories.")
    }
    val user = if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    addInstructions(
        0,
        "invoke-static/range {p$user .. p${user + 1}}, " +
            "$STORY_READS_EXTENSION->markWatched(Ljava/lang/Object;Ljava/lang/Object;)V",
    )
}

internal const val CALL_SERVER_INTERCEPTOR = "Lcom/bytedance/retrofit2/CallServerInterceptor;"
/** TikTok's lancet around every request its network layer sends, the static form with the interceptor first. */
internal const val NETWORK_EXECUTE_CALL =
    "com_bytedance_retrofit2_CallServerInterceptor_com_ss_android_ugc_aweme_feed_lancet_NetworkUtilsLancet_executeCall"
/** The interceptor's own send, which the lancet calls inside its try. */
internal const val NETWORK_EXECUTE_CALL_TWIN = "com_bytedance_retrofit2_CallServerInterceptor__executeCall\$___twin___"
internal const val LIVE_UNSEEN_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/LiveUnseen;"
internal const val LIVE_UNSEEN_BUTTON_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/LiveUnseenButton;"

/**
 * The LIVE room page's leave (#420), which takes the reason (an obfuscated enum: ENTER_FAILED,
 * USER_CLOSE_CLICK, PLAYER_ERROR and the rest keep their names), a message and a code. A failed
 * room enter reaches it as ENTER_FAILED, and it then shows the "Unstable connection" toast and
 * slides on to the next LIVE. Its log lines for a paid room and the jump to another room are
 * only in this method on 47.9.3.
 */
internal object LiveRoomLeaveFingerprint : Fingerprint(
    definingClass = LIVE_PLAY_FRAGMENT,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/String;", "I"),
    strings = listOf("paid room fail to enter the room", "jump to other room"),
)

/**
 * The LIVE room page's room enter (#420), which takes the room id and whether a tap opened it.
 * It makes the enter's callback from the page and the room id, keeps it on the page, and hands
 * it to the page's send. That callback's success builds the room's chat, host bar and close
 * button. Its log keys for the enter's start time and the pre-enter cache meet only here on 47.9.3.
 */
internal object LiveRoomEnterFingerprint : Fingerprint(
    definingClass = LIVE_PLAY_FRAGMENT,
    returnType = "V",
    parameters = listOf("J", "Z"),
    strings = listOf("param_live_enter_room_api_start_time", "pre_enter_cache"),
)

internal const val LIVE_UNSEEN_BAR_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/LiveUnseenRoomBar;"
internal const val LIVE_FEED_EXTRA = "Lcom/bytedance/android/live/base/model/feed/FeedExtra;"

/**
 * The enter TikTok builds for a LIVE opened from a list of LIVEs (#554). The For You page's LIVE
 * button hands it the LIVE feed's items as TikTok loaded them, with the feed's extra, the enter's
 * source, a time and its log fields, and it builds the first room's enter config. Its caller then
 * reads the first room's host for the follow status it passes along, so the list's rooms carry
 * their hosts, while the room page they open names none until its enter is answered. Static, and
 * the only method of that shape loading its live_square and related_live_tag log keys on 48.1.3.
 */
internal object LiveListEnterFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = ENTER_ROOM_CONFIG,
    parameters = listOf("Ljava/util/List;", LIVE_FEED_EXTRA, "Ljava/lang/String;", "J", "Ljava/util/Map;"),
    strings = listOf("live_square", "related_live_tag"),
)

/** Hands the LIVE list (p0) to the bar's host lookup first (#554); nothing is read back. */
internal fun MutableMethod.noteLiveList() {
    addInstruction(
        0,
        "invoke-static/range {p0 .. p0}, $LIVE_UNSEEN_BAR_EXTENSION->noteLiveList(Ljava/lang/Object;)V",
    )
}

/** The room page's reset of an enter still pending, which cancels it and logs the room. */
internal object LiveRoomEnterResetFingerprint : Fingerprint(
    definingClass = LIVE_PLAY_FRAGMENT,
    returnType = "V",
    parameters = listOf(),
    strings = listOf("resetEnterRoom -> roomId="),
)

/**
 * The LIVE room page's setUserVisibleHint, which the room pager calls with true on the page it
 * moves onto. In TikTok's small window the room's activity stays paused, so a room the window's
 * arrows move to never resumes, and this is how the eye's line learns of it (#554).
 */
internal fun liveRoomPageShown(classDefByOrNull: (String) -> ClassDef?): Method {
    val page = classDefByOrNull(LIVE_PLAY_FRAGMENT)
        ?: throw PatchException("Ghost mode: the LIVE room page $LIVE_PLAY_FRAGMENT is gone")
    return page.methods.singleOrNull { method ->
        method.name == "setUserVisibleHint" && method.returnType == "V" && method.implementation != null &&
            method.parameterTypes.map(CharSequence::toString) == listOf("Z")
    } ?: throw PatchException("Ghost mode: the LIVE room page no longer takes the pager's shown hint")
}

/** Hands the page and its hint to the eye's line first, as an int (a hook never takes Z). */
internal fun MutableMethod.noteLiveRoomPageShown() {
    addInstruction(
        0,
        "invoke-static/range {p0 .. p1}, $LIVE_UNSEEN_BUTTON_EXTENSION->notePageShown(Ljava/lang/Object;I)V",
    )
}

/** What the eye's second enter is made of, all read off the page's own room enter (#420). */
internal class LiveReEnter(
    /** The page's reset of a pending enter, so its send doesn't stop at the held one. */
    val reset: MethodReference,
    /** The enter callback's constructor, which takes the page and the room id. */
    val callback: MethodReference,
    /** The page field the room enter keeps that callback in. */
    val kept: FieldReference,
    /** The page's send, which takes the room id and the callback. */
    val send: MethodReference,
)

/**
 * Reads the eye's second enter off the page's room enter: the one callback it makes from the page
 * and the room id, the one page field it keeps that callback in, and the one page call taking the
 * room id and an interface the callback implements. The extension calls each piece from its own
 * package, so every one has to be public. Throws by name when any is gone, doubled or hidden, so
 * a moved room enter fails Ghost mode with nothing written.
 */
internal fun planLiveReEnter(enter: Method, reset: Method, classOf: (String) -> ClassDef?): LiveReEnter {
    val page = enter.definingClass
    val code = enter.implementation?.instructions?.toList()
        ?: throw PatchException("Ghost mode: the LIVE room enter has no body.")
    fun <T> List<T>.one(what: String): T = distinctBy { it.toString() }.singleOrNull()
        ?: throw PatchException("Ghost mode: expected one $what in the LIVE room enter, found ${distinctBy { it.toString() }.size}.")
    fun refused(what: String): Nothing =
        throw PatchException("Ghost mode: the LIVE room's $what isn't public, so the eye can't enter the room again.")

    val callback = code.filter { it.opcode == Opcode.INVOKE_DIRECT }
        .mapNotNull { it.getReference<MethodReference>() }
        .filter { it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf(page, "J") }
        .one("enter callback made from the page and the room id")
    val kept = code.filter { it.opcode == Opcode.IPUT_OBJECT }
        .mapNotNull { it.getReference<FieldReference>() }
        .filter { it.definingClass == page && it.type == callback.definingClass }
        .one("page field keeping the enter callback")
    val callbackClass = classOf(callback.definingClass)
        ?: throw PatchException("Ghost mode: the LIVE enter callback ${callback.definingClass} isn't in the app.")
    val send = code.filter { it.opcode == Opcode.INVOKE_VIRTUAL }
        .mapNotNull { it.getReference<MethodReference>() }
        .filter {
            it.definingClass == page && it.returnType == "V" && it.parameterTypes.size == 2 &&
                it.parameterTypes[0].toString() == "J" && it.parameterTypes[1].toString() in callbackClass.interfaces
        }
        .one("send taking the room id and the enter callback")

    val pageClass = classOf(page) ?: throw PatchException("Ghost mode: the LIVE room page $page isn't in the app.")
    fun Int.public() = AccessFlags.PUBLIC.isSet(this)
    fun ClassDef.method(reference: MethodReference) = methods.firstOrNull {
        it.name == reference.name && it.returnType == reference.returnType &&
            it.parameterTypes.map(CharSequence::toString) == reference.parameterTypes.map(CharSequence::toString)
    }
    if (!pageClass.accessFlags.public()) refused("page")
    if (!callbackClass.accessFlags.public() || callbackClass.method(callback)?.accessFlags?.public() != true) {
        refused("enter callback")
    }
    if (pageClass.fields.firstOrNull { it.name == kept.name && it.type == kept.type }?.accessFlags?.public() != true) {
        refused("enter callback field")
    }
    if (pageClass.method(send)?.accessFlags?.public() != true) refused("send")
    if (reset.definingClass != page || !reset.accessFlags.public() || AccessFlags.STATIC.isSet(reset.accessFlags)) {
        refused("enter reset")
    }
    return LiveReEnter(reset, callback, kept, send)
}

/**
 * Fills the extension's enterAgain(Object, long) stub with the page's own room enter: the pending
 * enter reset, a new callback kept where the room enter keeps it, and the send. Answers true once
 * the enter is on its way; the callback's success then builds the rest of the room.
 */
internal fun MutableMethod.enterLiveRoomAgain(plan: LiveReEnter) {
    if (returnType != "Z" || parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/Object;", "J")) {
        throw PatchException("Ghost mode: the extension's LIVE re-enter bridge isn't (Object, long) to boolean.")
    }
    val page = plan.send.definingClass
    addInstructions(
        0,
        """
            check-cast p0, $page
            invoke-virtual { p0 }, ${plan.reset.definingClass}->${plan.reset.name}()V
            new-instance v0, ${plan.callback.definingClass}
            invoke-direct { v0, p0, p1, p2 }, ${plan.callback}
            iput-object v0, p0, ${plan.kept}
            invoke-virtual { p0, p1, p2, v0 }, ${plan.send}
            const/4 v0, 0x1
            return v0
        """,
    )
}

/** Where the LIVE enter hold goes: in front of the lancet's send, with the send's two registers. */
internal class LiveEnterHold(val index: Int, val interceptor: Int, val chain: Int)

/**
 * Finds the one call to the interceptor's own send in the lancet, and checks that a try covers
 * it whose handler takes an Exception, so the IOException the hold throws reaches TikTok's own
 * failed-request path rather than crashing the call (#420). Throws by name when the send is gone,
 * doubled, or outside such a try, so a moved lancet fails Ghost mode with nothing written.
 */
internal fun planLiveEnterHold(method: Method): LiveEnterHold {
    val implementation = method.implementation
        ?: throw PatchException("Ghost mode: TikTok's network call has no body.")
    val code = implementation.instructions.toList()
    val sends = code.indices.filter { index ->
        code[index].opcode == Opcode.INVOKE_VIRTUAL &&
            code[index].getReference<MethodReference>()?.name == NETWORK_EXECUTE_CALL_TWIN
    }
    val index = sends.singleOrNull()
        ?: throw PatchException("Ghost mode: expected one network send to hold LIVE enters at, found ${sends.size}.")
    val send = code[index] as FiveRegisterInstruction
    if (send.registerCount != 2) {
        throw PatchException("Ghost mode: the network send takes ${send.registerCount} registers, not the interceptor and its chain.")
    }
    var address = 0
    for (i in 0 until index) address += code[i].codeUnits
    val covered = implementation.tryBlocks.any { block ->
        address >= block.startCodeAddress && address < block.startCodeAddress + block.codeUnitCount &&
            block.exceptionHandlers.any {
                it.exceptionType in setOf(null, "Ljava/lang/Exception;", "Ljava/io/IOException;", "Ljava/lang/Throwable;")
            }
    }
    if (!covered) {
        throw PatchException("Ghost mode: the network send is no longer inside a try that takes a failed request.")
    }
    return LiveEnterHold(index, send.registerC, send.registerD)
}

/**
 * Writes the hold. It takes the send's labels and its place at the start of the try, so it runs
 * on every path that reaches the send, and what it throws goes to the same handler.
 */
internal fun MutableMethod.holdLiveEnters(hold: LiveEnterHold) {
    addInstructionsAtControlFlowLabel(
        hold.index,
        "invoke-static {v${hold.interceptor}, v${hold.chain}}, " +
            "$LIVE_UNSEEN_EXTENSION->holdEnter(Ljava/lang/Object;Ljava/lang/Object;)V",
    )
}

internal const val LOCAL_LIKES_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/LocalLikes;"
internal const val AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"

/**
 * Where a like kept on the phone is answered: the lancet's send, its interceptor and chain
 * registers, the register its answer moves into, and the type the lancet hands back.
 */
internal class LocalLikeAnswer(val index: Int, val interceptor: Int, val chain: Int, val result: Int, val type: String)

/**
 * Finds the lancet's one send, after anything already written in front of it, and the
 * move-result that takes its answer. A kept like's answer goes in that register and is returned
 * the way the send's would be. Throws by name when the send is gone or doubled, takes other
 * registers, or hands its answer back some other way, so a moved lancet fails Ghost mode.
 */
internal fun planLocalLikeAnswer(method: Method): LocalLikeAnswer {
    val code = method.implementation?.instructions?.toList()
        ?: throw PatchException("Ghost mode: TikTok's network call has no body.")
    val sends = code.indices.filter { index ->
        code[index].opcode == Opcode.INVOKE_VIRTUAL &&
            code[index].getReference<MethodReference>()?.name == NETWORK_EXECUTE_CALL_TWIN
    }
    val index = sends.singleOrNull()
        ?: throw PatchException("Ghost mode: expected one network send to answer likes at, found ${sends.size}.")
    val send = code[index] as FiveRegisterInstruction
    val moved = code.getOrNull(index + 1)
    if (send.registerCount != 2 || moved?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("Ghost mode: the network send no longer hands its answer straight back.")
    }
    val result = (moved as OneRegisterInstruction).registerA
    if (result > 15 || result == send.registerC || result == send.registerD) {
        throw PatchException("Ghost mode: the network send's answer goes in v$result, where a like's answer can't.")
    }
    val returned = code[index].getReference<MethodReference>()!!.returnType
    if (returned != method.returnType) {
        throw PatchException("Ghost mode: the network call returns ${method.returnType}, not its send's $returned.")
    }
    return LocalLikeAnswer(index, send.registerC, send.registerD, result, returned)
}

/**
 * Writes the answer. The extension is asked on every path that reaches the send, inside the
 * send's try, and a kept like's answer is returned in place of the send's. Null, for every
 * other request, goes on to the send as before.
 */
internal fun MutableMethod.answerLikesLocally(plan: LocalLikeAnswer) {
    addInstructionsAtControlFlowLabel(
        plan.index,
        """
            invoke-static {v${plan.interceptor}, v${plan.chain}}, $LOCAL_LIKES_EXTENSION->answer(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v${plan.result}
        """,
    )
    val send = plan.index + 2
    addInstructionsWithLabels(
        send,
        """
            if-eqz v${plan.result}, :send
            check-cast v${plan.result}, ${plan.type}
            return-object v${plan.result}
        """,
        ExternalLabel("send", implementation!!.instructions.elementAt(send)),
    )
}

/**
 * TikTok's read and write of a video's like, Aweme.getUserDigg and setUserDigg, which every
 * heart draws from and every like and unlike sets. Both keep their names on every build.
 */
internal fun <M : Method> planLikeState(methods: Iterable<M>): Pair<M, M> {
    fun one(name: String, parameters: List<String>, returns: String) = methods.filter {
        it.name == name && it.returnType == returns && it.implementation != null &&
            it.parameterTypes.map { type -> type.toString() } == parameters
    }.singleOrPatchException("Ghost mode: Aweme.$name")
    val read = one("getUserDigg", emptyList(), "I")
    if (read.implementation!!.instructions.none { it.opcode == Opcode.RETURN }) {
        throw PatchException("Ghost mode: Aweme.getUserDigg returns no like to read.")
    }
    return read to one("setUserDigg", listOf("I"), "V")
}

/** Hands what getUserDigg returns to the extension, which answers liked for a video kept on the phone. */
internal fun MutableMethod.readKeptLikes() {
    val code = implementation!!.instructions.toList()
    code.indices.filter { code[it].opcode == Opcode.RETURN }.sortedDescending().forEach { index ->
        val register = (code[index] as OneRegisterInstruction).registerA
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static {p0, v$register}, $LOCAL_LIKES_EXTENSION->userDigg(Ljava/lang/Object;I)I
                move-result v$register
            """,
        )
    }
}

/** Hands each like and unlike TikTok sets on a video to the extension, before it's set. */
internal fun MutableMethod.noteLikeChanges() {
    addInstructions(0, "invoke-static {p0, p1}, $LOCAL_LIKES_EXTENSION->setUserDigg(Ljava/lang/Object;I)V")
}

internal const val KEPT_LIKES_TAB_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/KeptLikesTab;"
private const val KEPT_LIKES_FEED_LIST = "Lcom/ss/android/ugc/aweme/feed/model/FeedItemList;"
private const val KEPT_LIKES_DATE_JUMP = "Lapp/morphe/extension/tiktok/feed/LikedJump;"

/**
 * TikTok's Liked list request for kept likes on your own Liked tab (#615), on a declared build
 * always and elsewhere where it's found. Throws by name when the request no longer returns its
 * list, so nothing is written for a moved one.
 */
internal fun <M : Method> planKeptLikesTab(request: M?): M? {
    if (request == null) return null
    val code = request.implementation?.instructions?.toList()
        ?: throw PatchException("Ghost mode: TikTok's Liked list request has no body.")
    if (code.none { it.opcode == Opcode.RETURN_OBJECT }) {
        throw PatchException("Ghost mode: TikTok's Liked list request returns no list.")
    }
    return request
}

/**
 * Kept likes on your own Liked tab (#615). The Liked list request hands what it was asked for to
 * the extension at its start, after Jump to a date's cursor where that's in, so the extension
 * reads the cursor the request goes out with. Its p1 to p9 are the user id, the secure user id,
 * the type, the wide cursor, the count, the two invalid-item counts and whether TikTok calls the
 * page your own, a boolean taken as an int. Each `return-object` becomes a goto to one trailing
 * block per register, past every try range, that hands the list to the extension, which puts the
 * kept likes first in place, and returns it, so every label and handler stays where it was.
 */
internal fun MutableMethod.showKeptLikesOnLikedTab() {
    val code = implementation ?: throw PatchException("Ghost mode: TikTok's Liked list request has no body.")
    val returns = code.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_OBJECT }
        .map { it.index to (it.value as OneRegisterInstruction).registerA }
    val merge = ImmutableMethodReference(KEPT_LIKES_TAB_EXTENSION, "likedList", listOf(KEPT_LIKES_FEED_LIST), "V")
    val blocks = returns.map { it.second }.distinct().associateWith { register ->
        val block = code.instructions.size
        code.addInstruction(BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, register, 1, merge))
        code.addInstruction(BuilderInstruction11x(Opcode.RETURN_OBJECT, register))
        block
    }
    returns.forEach { (index, register) ->
        code.replaceInstruction(index, BuilderInstruction10t(Opcode.GOTO, code.newLabelForIndex(blocks.getValue(register))))
    }
    val instructions = code.instructions.toList()
    val jumped = instructions.getOrNull(0)?.takeIf { it.opcode == Opcode.INVOKE_STATIC_RANGE }
        ?.getReference<MethodReference>()?.let { it.definingClass == KEPT_LIKES_DATE_JUMP && it.name == "cursor" } == true &&
        instructions.getOrNull(1)?.opcode == Opcode.MOVE_RESULT_WIDE
    addInstructions(
        if (jumped) 2 else 0,
        "invoke-static/range { p1 .. p9 }, $KEPT_LIKES_TAB_EXTENSION->likedListAsked(Ljava/lang/String;Ljava/lang/String;IJIIII)V",
    )
}

/**
 * The two coroutine bodies that send TikTok's activity status report (/tiktok/v1/activity_status/
 * report, the call that lights the green dot and "Active now" for your friends). The regular
 * poll runs in doReport$1, and the reportAdditional and cancelPolling paths go through
 * doReport$2. Each is the only caller of the report service in its dex. R8 renames every class,
 * but the trace tag each body opens with names the original class and lambda, and it is the
 * same on 47.0.3, 47.1.3 and 47.1.4.
 */
internal const val ONLINE_STATUS_REGULAR_TAG = "ActivityStatusReporter@261e.doReport\$1"
internal const val ONLINE_STATUS_IRREGULAR_TAG = "ActivityStatusReporter@261e.doReport\$2"

internal object OnlineStatusRegularReportFingerprint : Fingerprint(
    name = "invokeSuspend",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    strings = listOf(ONLINE_STATUS_REGULAR_TAG),
)

internal object OnlineStatusIrregularReportFingerprint : Fingerprint(
    name = "invokeSuspend",
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    strings = listOf(ONLINE_STATUS_IRREGULAR_TAG),
)

/**
 * Returns from a reporter before it sends anything, when the extension says to.
 *
 * <p>Only a reporter that returns nothing can take this. One that hands something back is
 * handing back a lazy `Call`, `Observable` or `Single` that its caller goes on to `enqueue` or
 * `subscribe`, and the only value this could put there is a null. That null was the crash on
 * opening a story with Ghost mode on, and the reason other people's profiles showed no
 * follower counts. Those reporters are suppressed where they are called instead, by stepping
 * over the whole send: see [skipReportsAtEveryCallSite].
 *
 * @return true when the guard was injected; false for an abstract method, one with no local
 *         register to hold the answer, or one that returns anything at all.
 */
internal fun MutableMethod.returnBeforeReporting(guard: String): Boolean {
    if (returnType != "V") return false
    val implementation = implementation ?: return false
    if (implementation.registerCount - numberOfParameterRegisters < 1) return false

    guardAtEntry(
        "Ghost mode",
        "invoke-static {}, $GHOST_MODE_EXTENSION->$guard()Z",
        "return-void",
    )
    return true
}

/**
 * Stops the reports that tell other people what you looked at: story views, profile
 * views and the typing indicator. It suppresses the client's own
 * reporting only; nothing here changes what the server already knows.
 */
@Suppress("unused")
val ghostModePatch = bytecodePatch(
    name = "Ghost mode",
    description = "Stops TikTok telling people you viewed their story or profile, or that " +
        "you're typing. What TikTok already recorded stays. Each of the three has its own switch " +
        "under it, and separate ones hide your online status, let you watch LIVEs unseen, " +
        "keep your likes on the phone and open shared links without saying who shared them. " +
        "Starts off. Turn it on in Metra settings > Privacy. TikTok can see all of these but " +
        "keeping your likes on the phone.",
) {
    category("Privacy")
    dependsOn(settingsPatch, sharedExtensionPatch)

    compatibleWith(*AppCompatibilities.tiktokAndLite())

    execute {
        if (isTikTokLite(packageMetadata.packageName)) {
            ghostModeOnLite()
            return@execute
        }

        // Worked out before the first write, so a build that moved TikTok's network lancet
        // fails Ghost mode by name with nothing written.
        val lancets = classDefByOrNull(CALL_SERVER_INTERCEPTOR)?.methods
            ?.filter { it.name == NETWORK_EXECUTE_CALL && it.implementation != null }.orEmpty()
        val lancet = lancets.singleOrNull()
            ?.let { mutableClassDefBy(it.definingClass).findMutableMethodOf(it) }
            ?: throw PatchException("Ghost mode: expected one network call to hold LIVE enters in, found ${lancets.size}.")
        val liveEnterHold = planLiveEnterHold(lancet)
        // Checked here so nothing is written for a moved send; planned again once the hold is in.
        planLocalLikeAnswer(lancet)
        val (likeRead, likeWrite) = planLikeState(mutableClassDefBy(AWEME).methods)
        val likedList = planKeptLikesTab(
            if (packageMetadata.versionName in declaredVersions()) LikedListRequestFingerprint.method
            else LikedListRequestFingerprint.methodOrNull,
        )
        if (likedList == null) {
            println("[Ghost mode] Kept likes stay off the Liked tab on ${packageMetadata.versionName}: no Liked list request found.")
        }
        val roomResume = LivePlayFragmentResumeFingerprint.method
        val roomLeave = LiveRoomLeaveFingerprint.method
        val roomEnters = LiveRoomEnterFingerprint.matchAllOrNull().orEmpty().map { it.method }
        val roomResets = LiveRoomEnterResetFingerprint.matchAllOrNull().orEmpty().map { it.method }
        if (roomEnters.size != 1 || roomResets.size != 1) {
            throw PatchException(
                "Ghost mode: expected one LIVE room enter and one enter reset, found ${roomEnters.size} and ${roomResets.size}.",
            )
        }
        val liveLists = LiveListEnterFingerprint.matchAllOrNull().orEmpty().map { it.method }
        if (liveLists.size != 1) {
            throw PatchException("Ghost mode: expected one enter for a LIVE opened from a list, found ${liveLists.size}.")
        }
        val reEnter = planLiveReEnter(roomEnters.single(), roomResets.single()) { classDefByOrNull(it) }
        val unseen = mutableClassDefBy(LIVE_UNSEEN_EXTENSION)
        val reEnterStub = unseen.methods.filter { it.name == "enterAgain" }
            .singleOrPatchException("Ghost mode: extension bridge enterAgain")
        // Open shared links privately (#613): the startup check and TikTok's link screen.
        val startupLinkCheck = StartupLinkCheckFingerprint.method
        val linkScreenCreate = LinkScreenCreateFingerprint.method
        val linkScreenNewIntent = LinkScreenNewIntentFingerprint.method

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, " +
                "Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableGhostMode()V",
        )
        // So the export carries the ghost mode family even on a run where no reporter is
        // reached. Without it a family that is simply absent says both "this build has no
        // ghost mode" and "nothing called it", and an export taken while a profile showed no
        // follower counts could not tell those apart.
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, $GHOST_MODE_EXTENSION->installed()V",
        )
        // TikTok Lite has neither, so their rows are offered only where they're hooked.
        SettingsStatusLoadFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableGhostModeLiveViews()V
                invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableGhostModeLocalLikes()V
            """,
        )

        listOf(
            StoryViewReportFingerprint to "shouldBlockStoryView",
            ProfileViewReportFingerprint to "shouldBlockProfileView",
            TypingStatusSenderFingerprint to "shouldBlockTypingStatus",
        ).forEach { (fingerprint, guard) ->
            // Retrofit declarations have no body. Every concrete reporting method is mandatory.
            val matches = fingerprint.matchAll().filter { it.originalMethod.implementation != null }
            val reporters = matches.map { it.method }
            if (reporters.isEmpty()) {
                throw PatchException("Ghost mode: no concrete reporter for $guard.")
            }
            val (silent, lazy) = reporters.partition { it.returnType == "V" }
            if (silent.any { !it.returnBeforeReporting(guard) }) {
                throw PatchException("Ghost mode: could not install every $guard hook.")
            }
            if (lazy.isNotEmpty()) skipReportsAtEveryCallSite(lazy, guard)
        }

        // The activity status report. Each body is a launched coroutine whose result nobody
        // reads, so a null return ends it before it sends; the guard answers false unless
        // Ghost mode and Hide online status are both on, and the answer is read on every
        // report, so the switch needs no restart.
        listOf(OnlineStatusRegularReportFingerprint, OnlineStatusIrregularReportFingerprint).forEach { fingerprint ->
            val senders = fingerprint.matchAllOrNull().orEmpty().map { it.method }
            if (senders.size != 1) {
                throw PatchException("Ghost mode: expected one activity status sender, found ${senders.size}.")
            }
            senders.single().guardAtEntry(
                "Ghost mode",
                "invoke-static {}, $GHOST_MODE_EXTENSION->shouldBlockOnlineStatus()Z",
                "const/4 v0, 0x0\nreturn-object v0",
            )
        }

        // The play report a story view also sends. The guard asks about the Aweme (p4) and lets
        // every feed video's report through; it returns before the report is built, so the
        // callback that stamps the story's consumption type never runs either.
        val statsSenders = AwemeStatsSenderFingerprint.matchAllOrNull().orEmpty().map { it.method }
        if (statsSenders.size != 1) {
            throw PatchException("Ghost mode: expected one play report sender, found ${statsSenders.size}.")
        }
        statsSenders.single().guardAtEntry(
            "Ghost mode",
            "invoke-static/range {p4 .. p4}, " +
                "$GHOST_MODE_EXTENSION->shouldBlockStoryStats(Lcom/ss/android/ugc/aweme/feed/model/Aweme;)Z",
            "return-void",
        )

        // A story whose report is held back above comes back unwatched from the server once
        // TikTok's own record of the play is gone. Its ring is worked out as watched (#427).
        StoryStatusComputeFingerprint.method.keepWatchedStoriesWatched()

        // Watch LIVEs unseen (#420): a room enter, the request that puts you on the host's
        // viewer list, fails on the phone while it's held. Other patches hook this lancet too
        // and each finds its own anchors by name when it runs.
        lancet.holdLiveEnters(liveEnterHold)
        // Keep likes on this phone: a like is answered at the same send while it's kept here,
        // and a video's like reads liked for one kept here.
        lancet.answerLikesLocally(planLocalLikeAnswer(lancet))
        likeRead.readKeptLikes()
        likeWrite.noteLikeChanges()
        // And your own Liked tab shows the kept likes first, on this phone only (#615).
        likedList?.showKeptLikesOnLikedTab()
        // TikTok takes the held enter as a failed one and leaves the room for the next LIVE.
        // The page stays when the failed enter was one Ghost mode held for its room.
        roomLeave.guardAtEntry(
            "Ghost mode",
            "invoke-static/range {p0 .. p1}, " +
                "$LIVE_UNSEEN_EXTENSION->keepRoom(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "return-void",
        )
        // The eye has the page enter the room again through its own enter, whose success builds
        // the chat, host bar and close button the held enter never brought.
        val reEnterBridge = reEnterStub.cloneMutable(additionalRegisters = 1)
        unseen.methods.remove(reEnterStub)
        unseen.methods.add(reEnterBridge)
        reEnterBridge.enterLiveRoomAgain(reEnter)
        // The room's eye button, which lets the host of the room you're in see you.
        roomResume.addInstruction(
            0,
            "invoke-static/range {p0 .. p0}, $LIVE_UNSEEN_BUTTON_EXTENSION->noteRoomFragment(Ljava/lang/Object;)V",
        )
        // And each room the pager moves onto, since one the small window moves to never resumes (#554).
        val roomShown = liveRoomPageShown { classDefByOrNull(it) }
        mutableClassDefBy(roomShown.definingClass).findMutableMethodOf(roomShown).noteLiveRoomPageShown()
        // The hosts of the LIVE list a room opens from, for a room page that names none (#554).
        liveLists.single().noteLiveList()

        // Open shared links privately (#613). A link from outside gets the extension before
        // TikTok reads it: the startup check, which sends a cold start's short link to TikTok's
        // link service early, ends at once for one (p1 is the start's Intent); the link screen's
        // onCreate and onNewIntent, and the main screen's onNewIntent, hand theirs over first
        // thing. The main screen's onCreate is the shared extension hook's, after the task guard.
        startupLinkCheck.holdStartupLinks()
        linkScreenCreate.handLinksOverFirst(ON_LINK_SCREEN_CREATE)
        linkScreenNewIntent.handLinksOverFirst(ON_NEW_LINK)
        MainNewIntentFingerprint.method.handLinksOverFirst(ON_NEW_LINK)
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableGhostModePrivateLinks()V",
        )
    }
}
