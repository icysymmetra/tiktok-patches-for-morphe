/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.callThroughLocals
import app.morphe.patches.tiktok.shared.guardAtEntry
import app.morphe.patches.tiktok.shared.objectIn
import app.morphe.util.addInstructions
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10t
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

internal const val INBOX_LIVE_CELL = "Lcom/ss/android/ugc/aweme/inbox/adapter/InboxLiveRVCell;"
internal const val INBOX_LIVE_DOUBLE_CELL = "Lcom/ss/android/ugc/aweme/inbox/adapter/InboxLiveDoubleRVCell;"
internal const val WIDGET_GUIDE_CELL = "Lcom/ss/android/ugc/aweme/story/widget/guide/StoryWidgetGuideInboxCell;"
internal const val THOUGHT_INBOX_CELL = "Lcom/ss/android/ugc/aweme/social/thought/inbox/ThoughtInboxCell;"
internal const val STORY_INBOX_CELL = "Lcom/ss/android/ugc/aweme/story/inbox/view/StoryInboxCell;"
internal const val STORY_SKYLIGHT_CELL = "Lcom/ss/android/ugc/aweme/business/story/ui/cell/StorySkylightCell;"
internal const val INBOX_STORY_LIST_MODEL = "Lcom/ss/android/ugc/aweme/inbox/skylight/plat/SkylightListViewModel;"
internal const val FEED_STORY_LIST_MODEL = "Lcom/ss/android/ugc/aweme/base/vm/FeedSkylightListViewModel;"
internal const val STORY_INBOX_ITEM = "Lcom/ss/android/ugc/aweme/story/inbox/StoryInboxItem;"
internal const val SKYLIGHT_FOLLOWING_USER_ITEM = "Lcom/ss/android/ugc/aweme/model/SkylightFollowingUserItem;"
private const val AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
private const val INBOX_FILTER = "Lapp/morphe/extension/tiktok/inbox/InboxFilter;"

/**
 * The LIVE circles in the Inbox's stories tray (#449): one account going LIVE, or the cell that
 * stacks several. TikTok mixes in LIVEs from accounts the viewer doesn't follow, and its own item
 * answers that through `isUnfollow()`, so the extension asks the item rather than the user model.
 */
internal object InboxLiveBindFingerprint : Fingerprint(
    definingClass = INBOX_LIVE_CELL,
    name = "onBindItemView",
    returnType = "V",
)

internal object InboxLiveDoubleBindFingerprint : Fingerprint(
    definingClass = INBOX_LIVE_DOUBLE_CELL,
    name = "onBindItemView",
    returnType = "V",
)

/**
 * A story circle in the Inbox's tray (#462). Its item answers `isUnfollow()` like the LIVE ones, so
 * recommended stories from accounts the viewer doesn't follow can be told from the rest.
 */
internal object StoryInboxBindFingerprint : Fingerprint(
    definingClass = STORY_INBOX_CELL,
    name = "onBindItemView",
    returnType = "V",
)

/** The Widget circle at the end of the stories tray, which offers TikTok's home screen widget (#449). */
internal object StoryWidgetGuideBindFingerprint : Fingerprint(
    definingClass = WIDGET_GUIDE_CELL,
    name = "onBindItemView",
    returnType = "V",
)

/**
 * A Thoughts circle in the Inbox's stories tray, the note bubble an account posted over its
 * picture (#449). TikTok's Thoughts layer for the tray builds only this cell.
 */
internal object ThoughtInboxBindFingerprint : Fingerprint(
    definingClass = THOUGHT_INBOX_CELL,
    name = "onBindItemView",
    returnType = "V",
)

/**
 * Hands the LIVE cell and the item it's about to show to the Inbox filter before TikTok binds it.
 * Both cell classes take the same call; a recycled cell gets asked again on every bind, so a
 * followed account's LIVE that lands in a cell a suggested one used gets its size back.
 */
internal fun MutableMethod.reportInboxLiveBind(patch: String) = addInstructions(
    0,
    callThroughLocals(
        patch,
        "invoke-static",
        "Lapp/morphe/extension/tiktok/inbox/InboxFilter;->onLiveCellBound(Ljava/lang/Object;Ljava/lang/Object;)V",
        objectIn("p0"),
        objectIn("p1"),
    ),
)

/** Hands a story cell and its item to the Inbox filter before TikTok binds it, the way the LIVE ones go. */
internal fun MutableMethod.reportInboxStoryBind(patch: String) = addInstructions(
    0,
    callThroughLocals(
        patch,
        "invoke-static",
        "Lapp/morphe/extension/tiktok/inbox/InboxFilter;->onStoryCellBound(Ljava/lang/Object;Ljava/lang/Object;)V",
        objectIn("p0"),
        objectIn("p1"),
    ),
)

/**
 * A story circle in the tray above the Following feed (#449). Its item answers `isUnfollow()` and
 * `getUid()` but has no `isMe()`, so the extension holds the uid against the signed-in account's.
 */
internal object StorySkylightBindFingerprint : Fingerprint(
    definingClass = STORY_SKYLIGHT_CELL,
    name = "onBindItemView",
    returnType = "V",
)

/** Whether [method] maps one tray item to the story it opens, telling [itemType] apart by `instance-of`. */
private fun mapsTrayItem(method: Method, itemType: String) =
    method.parameterTypes.size == 1 && !AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.implementation?.instructions?.any {
            it.opcode == Opcode.INSTANCE_OF && it.getReference<TypeReference>()?.type == itemType
        } == true

/**
 * The full-screen story viewer the Inbox's tray opens builds its pages from the tray's items, one
 * at a time, through this mapping (#449): a story item gives its story, and anything else null,
 * which the viewer's list skips. TikTok's name for it changes with every build, so it's found by
 * what it does.
 */
internal object InboxStoryPageFingerprint : Fingerprint(
    definingClass = INBOX_STORY_LIST_MODEL,
    returnType = AWEME,
    custom = { method, _ -> mapsTrayItem(method, STORY_INBOX_ITEM) },
)

/** The same mapping for the viewer the Following feed's tray opens (#449). */
internal object FeedStoryPageFingerprint : Fingerprint(
    definingClass = FEED_STORY_LIST_MODEL,
    returnType = AWEME,
    custom = { method, _ -> mapsTrayItem(method, SKYLIGHT_FOLLOWING_USER_ITEM) },
)

/**
 * The Inbox story viewer's whole list (#449). Behind one of TikTok's experiments it reads the
 * stories straight from the tray's data rather than through [InboxStoryPageFingerprint], so its
 * answer is filtered too.
 */
internal object InboxStoryListFingerprint : Fingerprint(
    definingClass = INBOX_STORY_LIST_MODEL,
    name = "getAwemeList",
    returnType = "Ljava/util/List;",
    parameters = listOf(),
)

/**
 * Answers null from a story page mapping before it runs when the extension drops the item, the
 * answer TikTok's own mapping gives an item with no story, so the viewer's list skips it.
 */
internal fun MutableMethod.dropSuggestedStoryPages(patch: String) = guardAtEntry(
    patch,
    "invoke-static/range {p1 .. p1}, $INBOX_FILTER->dropStoryPage(Ljava/lang/Object;)Z",
    "const/4 v0, 0x0\nreturn-object v0",
)

/**
 * Hands the Inbox story viewer's model to the extension as its list is read, so every tray item
 * is asked, then hands each list it returns to the extension's filter. Each `return-object vN`
 * becomes a goto to one trailing block per register that filters vN and returns it, the way
 * `filterFollowFeedReturns` does, so the call never sits in a try range and every label stays
 * where it was.
 */
internal fun MutableMethod.filterStoryViewerList(patch: String) {
    val code = implementation ?: throw PatchException("$patch: $definingClass->$name has no implementation")
    val returns = code.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_OBJECT }
        .map { it.index to (it.value as OneRegisterInstruction).registerA }
    if (returns.isEmpty()) throw PatchException("$patch: $definingClass->$name never returns its list")

    val pages = ImmutableMethodReference(INBOX_FILTER, "storyPages", listOf("Ljava/util/List;"), "Ljava/util/List;")
    val blocks = returns.map { it.second }.distinct().associateWith { register ->
        val blockIndex = code.instructions.size
        code.addInstruction(BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, register, 1, pages))
        code.addInstruction(BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, register))
        code.addInstruction(BuilderInstruction11x(Opcode.RETURN_OBJECT, register))
        blockIndex
    }
    returns.forEach { (index, register) ->
        code.replaceInstruction(index, BuilderInstruction10t(Opcode.GOTO, code.newLabelForIndex(blocks.getValue(register))))
    }
    addInstructions(
        0,
        callThroughLocals(
            patch,
            "invoke-static",
            "$INBOX_FILTER->onStoryListRead(Ljava/lang/Object;)V",
            objectIn("p0"),
        ),
    )
}

/** Hands the Widget cell to the Inbox filter before TikTok binds it, the way On this day's is. */
internal fun MutableMethod.reportWidgetGuideBind(patch: String) = addInstructions(
    0,
    callThroughLocals(
        patch,
        "invoke-static",
        "Lapp/morphe/extension/tiktok/inbox/InboxFilter;->onWidgetGuideBound(Ljava/lang/Object;)V",
        objectIn("p0"),
    ),
)

/** Hands a Thoughts cell to the Inbox filter before TikTok binds it, the way the Widget cell is. */
internal fun MutableMethod.reportThoughtBind(patch: String) = addInstructions(
    0,
    callThroughLocals(
        patch,
        "invoke-static",
        "Lapp/morphe/extension/tiktok/inbox/InboxFilter;->onThoughtCellBound(Ljava/lang/Object;)V",
        objectIn("p0"),
    ),
)

/**
 * The LIVE circles in the tray above the Following feed (#449): one account going LIVE, the cell
 * that stacks several, the LIVE event circle and the variants TikTok's experiments pick between.
 * Each binds its own item, and Stories tray shows and Story circle size only need the cell, so the
 * same call goes in front of each one's bind.
 */
internal val FOLLOWING_LIVE_CELLS = listOf(
    "Lcom/ss/android/ugc/aweme/business/live/cell/LiveSkylightBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/LiveSkylightDoubleBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/LiveSkylightWidgetCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/FollowingLiveSkylightBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/FollowingLiveSkylightDoubleBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/FollowingLiveOnlySkylightBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/FollowingLiveOnlySkylightDoubleBigAvatarCell;",
    "Lcom/ss/android/ugc/aweme/business/live/cell/FollowingLiveEventSkylightCell;",
)

/** One bind per cell class in [FOLLOWING_LIVE_CELLS], in the same order. */
internal val FollowingLiveBindFingerprints = FOLLOWING_LIVE_CELLS.map { type ->
    Fingerprint(definingClass = type, name = "onBindItemView", returnType = "V")
}

/** Hands a Following tray LIVE cell to the Inbox filter before TikTok binds it. */
internal fun MutableMethod.reportTrayLiveBind(patch: String) = addInstructions(
    0,
    callThroughLocals(
        patch,
        "invoke-static",
        "$INBOX_FILTER->onTrayLiveCellBound(Ljava/lang/Object;)V",
        objectIn("p0"),
    ),
)
