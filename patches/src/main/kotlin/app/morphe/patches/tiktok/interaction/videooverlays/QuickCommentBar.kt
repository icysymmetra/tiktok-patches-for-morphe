/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.checkBooleanWhenOn
import app.morphe.patches.tiktok.shared.returnBooleanWhenOn
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

/** The base of every feed cell trigger; its one abstract question decides whether a component mounts. */
internal const val CELL_TRIGGER = "Lcom/ss/android/ugc/feed/platform/cell/BaseCellTriggerComponent;"
internal const val QUICK_COMMENT_BAR_SWITCH = "Lapp/morphe/extension/tiktok/feed/FeedOverlayControls;->quickCommentBarHidden()Z"
private const val QUICK_COMMENT_VIDEO_ITEM_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;"

/**
 * The quick comment bar under a feed video, "Comment..." with a couple of emoji to send in one tap
 * (#576). TikTok mounts it from three triggers in the feed's bottom button container: the friends
 * and social one, the one for a video with no comments yet, and the one asking for help on a post.
 * The first is required; the other two are hooked wherever the build has them.
 */
internal const val QUICK_COMMENT_TRIGGER = "Lcom/ss/android/ugc/aweme/feed/assem/quickcomment/VideoQuickCommentTrigger;"
internal val QUICK_COMMENT_OTHER_TRIGGERS = listOf(
    "Lcom/ss/android/ugc/aweme/feed/assem/quickcomment/ZeroCommentQuickCommentTrigger;",
    "Lcom/ss/android/ugc/aweme/feed/assem/quickcomment/HelpPostQuickCommentTrigger;",
)

/** The name of the trigger base's should-mount question, or null when it no longer has one. */
internal fun mountQuestionName(base: ClassDef): String? =
    base.methods.filter { isMountShape(it) && AccessFlags.ABSTRACT.isSet(it.accessFlags) }
        .singleOrNull()?.name

/** A trigger's answer to that question. Its other (VideoItemParams)Z methods only forward to it. */
internal fun <M : Method> Iterable<M>.mountAnswer(question: String): M? =
    filter { it.name == question && isMountShape(it) && !AccessFlags.ABSTRACT.isSet(it.accessFlags) }.singleOrNull()

private fun isMountShape(method: Method) =
    method.returnType == "Z" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(QUICK_COMMENT_VIDEO_ITEM_PARAMS)

/**
 * Finds each quick comment trigger's answer. [methodsOf] lists a class's methods by type, or null
 * when the build doesn't have it.
 */
internal fun resolveQuickCommentBar(
    patch: String,
    base: ClassDef,
    methodsOf: (String) -> Iterable<MutableMethod>?,
): List<MutableMethod> {
    val question = mountQuestionName(base)
        ?: throw PatchException("$patch: $CELL_TRIGGER no longer has one question deciding a mount.")
    val required = methodsOf(QUICK_COMMENT_TRIGGER)?.mountAnswer(question)
        ?: throw PatchException("$patch: $QUICK_COMMENT_TRIGGER doesn't answer $question.")
    val others = QUICK_COMMENT_OTHER_TRIGGERS.mapNotNull { type ->
        val methods = methodsOf(type) ?: return@mapNotNull null
        methods.mountAnswer(question) ?: throw PatchException("$patch: $type doesn't answer $question.")
    }
    return (listOf(required) + others).onEach { it.checkBooleanWhenOn(patch) }
}

/**
 * With Hide the quick comment bar on, each trigger answers false, which is what a video TikTok
 * gives no bar gets: the container mounts nothing there. With it off the triggers answer as
 * TikTok wrote them.
 */
internal fun List<MutableMethod>.dropQuickCommentBar(patch: String) =
    forEach { it.returnBooleanWhenOn(patch, QUICK_COMMENT_BAR_SWITCH, false) }
