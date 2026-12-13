/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.interaction.confirmation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.util.addInstruction
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.blockauthor.blockAuthorPatch
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.follow.followDiagnosticsPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.findFreeRegister
import app.morphe.util.getReference
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val TAP_CONFIRMATION = "Lapp/morphe/extension/tiktok/interaction/TapConfirmation;"

private object FollowClickFingerprint : Fingerprint(
    strings = listOf("VIDEO_CANCEL_REPORT_SKIP_BEHAVIOR", "click_add", "guide_dm"),
    parameters = listOf("Landroid/view/View;"),
    returnType = "V",
    custom = { method, _ -> method.name == "onClick" },
)

private object LikeClickFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/feed/assem/digg/VideoDiggAssem;",
    strings = listOf("click_like", "long_press_like"),
    parameters = listOf("Landroid/view/View;", "Ljava/lang/String;"),
    returnType = "V",
)

/** TikTok logs this as a comment's like is tapped, from each of the three comment like controls. */
internal const val COMMENT_LIKE_LOG = "onLikeClicked: comment id "
internal const val COMMENT_MODEL = "Lcom/ss/android/ugc/aweme/comment/model/Comment;"

/**
 * The comment list's like and dislike view (TikTok's log calls it LikeAndHateView), a
 * FrameLayout of its own. Its like handler takes where the like came from: click_button for a
 * tap on the heart, double_tap for a double tap on the comment.
 */
internal object CommentLikeClickFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    strings = listOf(COMMENT_LIKE_LOG),
    custom = { _, classDef -> classDef.superclass == "Landroid/widget/FrameLayout;" },
)

internal const val PHOTO_COMMENT_DIGG_ASSEM = "Lcom/ss/android/ugc/aweme/comment/photocomment/CommentInnerDiggAssem;"

/**
 * A photo post's comment like. It doesn't keep the comment where the list's view does: it reads it
 * off the item the photo post's like component is bound to, before anything else happens. 48.1.3
 * folded the component's handler into one of TikTok's generated click listeners, a static method
 * that casts the listener's captured object to the component (LY/ACListenerS130S0100000_35_I1;
 * onClick$19), and dropped the second version (CommentInnerDiggAssemV2) 48.0.4 still had.
 */
internal object PhotoCommentLikeClickFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Landroid/view/View;"),
    strings = listOf(COMMENT_LIKE_LOG),
    filters = listOf(checkCast(PHOTO_COMMENT_DIGG_ASSEM)),
    custom = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) },
)

internal const val STORY_DIGG_ASSEM = "Lcom/ss/android/ugc/aweme/story/feed/immersive/digg/ImmersiveStoryDiggAssem;"
private const val VIDEO_DIGG_VM = "Lcom/ss/android/ugc/aweme/feed/assem/digg/VideoDiggVM;"
private const val VIDEO_ITEM_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;"

/**
 * A story's like. The story's like buttons share one of TikTok's generated click listeners,
 * whose onClick serves many call sites told apart by an index, and each index leads to a static
 * method of its own. This is the one that casts to the story's like component, reads the story's
 * video and asks the like view model to toggle it. The listener class, the index and the method
 * name all change between builds (84 on 47.0.3, 99 on 46.9.3, 48 on 46.2.3); what it does doesn't.
 */
internal object StoryLikeClickFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Landroid/view/View;"),
    filters = listOf(checkCast(STORY_DIGG_ASSEM)),
    custom = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) && method.isStoryLikeToggle() },
)

internal fun Method.isStoryLikeToggle(): Boolean {
    val instructions = implementation?.instructions ?: return false
    var story = false
    var video = false
    var toggle = false
    for (instruction in instructions) {
        if (instruction.opcode == Opcode.CHECK_CAST &&
            instruction.getReference<TypeReference>()?.type == STORY_DIGG_ASSEM
        ) story = true
        val call = instruction.getReference<MethodReference>() ?: continue
        if (call.definingClass == VIDEO_ITEM_PARAMS && call.name == "getAweme") video = true
        if (call.definingClass == VIDEO_DIGG_VM &&
            call.parameterTypes.map(CharSequence::toString) == listOf("Lkotlin/jvm/functions/Function2;")
        ) toggle = true
    }
    return story && video && toggle
}

/**
 * TikTok's one-tap repost from the bar under a feed video. The bar's repost button calls it with the
 * flag set and the repost guide on the same bar calls it with the flag clear. Either way the repost
 * goes out at once: the flag only picks the log label, quick_repost or normal. A repost with a note
 * is sent by its own panel and never comes here.
 */
internal object QuickRepostFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/upvote/detail/whitebar/UpvoteVideoAssemNew;",
    returnType = "V",
    parameters = listOf("Ljava/lang/String;", "Z", "Lkotlin/jvm/functions/Function1;"),
    strings = listOf("quick_repost"),
)

/** The first read of a comment in this method, or -1. */
internal fun Method.firstCommentRead(): Int = implementation?.instructions?.indexOfFirst {
    it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.type == COMMENT_MODEL
} ?: -1

/** The register p0 names: `this` in an instance method, the first parameter in a static one. */
internal fun Method.firstParameterRegister(): Int = implementation!!.registerCount -
    parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 } -
    (if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1)

/**
 * Asks with the comment the method has just read, before it has done anything else. p0 is what the
 * second tap has to come from: the like component on a build that keeps the handler there, the
 * generated listener that holds it on one that folds the handler into a static method (48.1.3).
 */
internal fun MutableMethod.hookAfterCommentRead() {
    val read = firstCommentRead()
    if (read < 0) throw PatchException("Confirm interactions: $definingClass no longer reads the comment it likes")
    val comment = getInstruction<TwoRegisterInstruction>(read).registerA
    val owner = firstParameterRegister()
    val at = read + 1
    val answer = findFreeRegister(at, comment, owner)
    addInstructionsWithLabels(at, """
        invoke-static { p0, v$comment }, $TAP_CONFIRMATION->commentLike(Ljava/lang/Object;Ljava/lang/Object;)Z
        move-result v$answer
        if-nez v$answer, :allow_comment_like
        return-void
    """, ExternalLabel("allow_comment_like", getInstruction(at)))
}

/**
 * Asks after the story's video is read, so the extension judges that story rather than the
 * feed video behind the story viewer, and before TikTok asks the view model to like it.
 */
internal fun MutableMethod.hookStoryLike() {
    val read = indexOfFirstInstructionOrThrow {
        getReference<MethodReference>()?.let { it.definingClass == VIDEO_ITEM_PARAMS && it.name == "getAweme" } == true
    }
    val result = getInstruction(read + 1)
    if (result.opcode != Opcode.MOVE_RESULT_OBJECT || result !is OneRegisterInstruction) {
        throw PatchException("Confirm interactions: the story like no longer keeps the video it reads")
    }
    val video = result.registerA
    val at = read + 2
    val answer = findFreeRegister(at, video)
    addInstructionsWithLabels(at, """
        invoke-static { p1, v$video }, $TAP_CONFIRMATION->storyLike(Landroid/view/View;Ljava/lang/Object;)Z
        move-result v$answer
        if-nez v$answer, :allow_story_like
        return-void
    """, ExternalLabel("allow_story_like", getInstruction(at)))
}

@Suppress("unused")
val confirmInteractionsPatch = bytecodePatch(
    name = "Confirm feed interactions",
    description = "Asks for a second tap before Follow, a like, or a quick repost goes " +
        "through, so a stray tap doesn't count. It can also count the likes and follows you " +
        "send each day and hold one that comes too soon after the last. Starts off. Turn it on " +
        "in Metra settings > Feed screen.",
) {
    category("Interaction")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(settingsPatch, sharedExtensionPatch, blockAuthorPatch, followDiagnosticsPatch)
    execute {
        listOf(FollowClickFingerprint to "follow", LikeClickFingerprint to "like").forEach { (fingerprint, callback) ->
            val method = fingerprint.method
            method.requireLocals("Confirm interactions", 1)
            method.addInstructionsWithLabels(0, """
                invoke-static/range { p1 .. p1 }, $TAP_CONFIRMATION->$callback(Landroid/view/View;)Z
                move-result v0
                if-nez v0, :original
                return-void
            """, ExternalLabel("original", method.getInstruction(0)))
        }
        // The comment list's like view reads its comment late, after its tracing has started, so
        // it asks on the way in and the extension reads the comment off the view.
        CommentLikeClickFingerprint.method.apply {
            requireLocals("Confirm interactions", 1)
            addInstructionsWithLabels(0, """
                invoke-static/range { p0 .. p0 }, $TAP_CONFIRMATION->commentLike(Ljava/lang/Object;)Z
                move-result v0
                if-nez v0, :original
                return-void
            """, ExternalLabel("original", getInstruction(0)))
        }
        PhotoCommentLikeClickFingerprint.method.hookAfterCommentRead()
        StoryLikeClickFingerprint.method.hookStoryLike()
        // Every repost the bar sends asks, from its repost button and from its guide alike.
        QuickRepostFingerprint.method.apply {
            requireLocals("Confirm interactions", 1)
            addInstructionsWithLabels(0, """
                invoke-static/range { p0 .. p0 }, $TAP_CONFIRMATION->quickRepost(Ljava/lang/Object;)Z
                move-result v0
                if-nez v0, :original
                return-void
            """, ExternalLabel("original", getInstruction(0)))
        }
        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableConfirmInteractions()V")
    }
}
