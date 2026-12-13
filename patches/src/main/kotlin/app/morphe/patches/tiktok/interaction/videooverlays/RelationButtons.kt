/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.checkBooleanWhenOn
import app.morphe.patches.tiktok.shared.returnBooleanWhenOn
import app.morphe.patches.tiktok.shared.returnNullWhenOn
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * The bottom-button trigger behind the Not interested, Interested and Follow buttons TikTok puts
 * under some videos (#439). They are TikTok's "relation buttons": res/b/b5y.xml on 48.1.3, one
 * frame holding the two pills and a Follow button, mounted in the feed's bottom button container.
 * The Anole interest_feedback component Hide surveys already drops is another renderer of the same
 * question, and the buttons kept showing for people TikTok sent this one.
 */
internal const val RELATION_BUTTON_TRIGGER = "Lcom/ss/android/ugc/aweme/feed/assem/relationbtn/VideoRelationBtnTrigger;"
internal const val RELATION_BUTTONS_SWITCH = "Lapp/morphe/extension/tiktok/feed/FeedOverlayControls;->relationButtonsHidden()Z"
private const val RELATION_VIDEO_ITEM_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;"
private const val RELATION_VIDEO = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
private const val RELATION_KIND = "Ljava/lang/Integer;"

/** The trigger's should-mount question; the two strings are the button kinds it mounts. */
internal object RelationButtonTriggerFingerprint : Fingerprint(
    definingClass = RELATION_BUTTON_TRIGGER,
    returnType = "Z",
    parameters = listOf(RELATION_VIDEO_ITEM_PARAMS),
    strings = listOf("bottom_button_promote_follow", "bottom_button_user_suggestion"),
)

/**
 * The one static call in the trigger's question that reads which relation button a video gets:
 * handed the video, answering a boxed kind (social or ad) or null for none. Null when the trigger
 * no longer asks that way.
 */
internal fun relationKindReader(instructions: List<Instruction>): MethodReference? =
    instructions.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { it.getReference<MethodReference>() }
        .filter { it.returnType == RELATION_KIND && it.parameterTypes.map(CharSequence::toString) == listOf(RELATION_VIDEO) }
        .distinct()
        .singleOrNull()

/** The reader itself, in the class [reader] names. */
internal fun isRelationKindReader(method: Method, reader: MethodReference): Boolean =
    method.definingClass == reader.definingClass && method.name == reader.name &&
        method.returnType == reader.returnType &&
        method.parameterTypes.map(CharSequence::toString) == reader.parameterTypes.map(CharSequence::toString)

/**
 * The reader's sibling that answers whether a video shows a given kind, reading the kind itself
 * when it's handed none. TikTok's standardized button (FeedRelationStandardButtonAssem) and the
 * button's view model ask this one with a kind they kept, so the reader alone wouldn't cover them.
 */
internal fun isRelationShownCheck(method: Method, reader: MethodReference): Boolean =
    method.definingClass == reader.definingClass &&
        AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType == "Z" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(RELATION_VIDEO, RELATION_KIND) &&
        method.implementation?.instructions?.any { instruction ->
            instruction.getReference<MethodReference>()?.let { isSameMethod(it, reader) } == true
        } == true

private fun isSameMethod(a: MethodReference, b: MethodReference) =
    a.definingClass == b.definingClass && a.name == b.name && a.returnType == b.returnType &&
        a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

/** Both places that answer for the relation buttons, found from the trigger. */
internal class RelationButtonHooks(val reader: MutableMethod, val check: MutableMethod) {
    /**
     * With Hide surveys on, the reader answers null, which is what a video with no relation button
     * gets, and the check answers false. Every route TikTok mounts the buttons by asks one of the
     * two: the trigger and the view model ask the reader, the standardized assem asks the check,
     * and a false there makes it take the buttons down. With the switch off both run as TikTok
     * wrote them.
     */
    fun dropRelationButtons(patch: String) {
        check.checkBooleanWhenOn(patch)
        reader.returnNullWhenOn(patch, RELATION_BUTTONS_SWITCH)
        check.returnBooleanWhenOn(patch, RELATION_BUTTONS_SWITCH, false)
    }
}

/**
 * The early feedback trigger: TikTok's onboarding survey asking about a new account's first
 * videos, drawn as a Not interested pill and an Interested pill (common_feed_layout_video_
 * interested_notintersted_btn) in the same bottom button container. Its assem, or the
 * standardized one it picks instead, only mounts when this trigger answers the cell trigger
 * base's question with true. kamik-hub's pills on 0.86.0 (#439) were these.
 */
internal const val EARLY_FEEDBACK_TRIGGER = "Lcom/ss/android/ugc/aweme/feed/assem/earlyfeedback/EarlyFeedbackButtonTrigger;"
internal const val EARLY_FEEDBACK_SWITCH = "Lapp/morphe/extension/tiktok/feed/FeedOverlayControls;->feedbackButtonsHidden()Z"

/** The early feedback trigger's answer to [base]'s mount question; [methodsOf] as below. */
internal fun resolveEarlyFeedbackButtons(
    patch: String,
    base: ClassDef,
    methodsOf: (String) -> Iterable<MutableMethod>?,
): MutableMethod {
    val question = mountQuestionName(base)
        ?: throw PatchException("$patch: $CELL_TRIGGER no longer has one question deciding a mount.")
    val answer = methodsOf(EARLY_FEEDBACK_TRIGGER)?.mountAnswer(question)
        ?: throw PatchException("$patch: $EARLY_FEEDBACK_TRIGGER doesn't answer $question.")
    answer.checkBooleanWhenOn(patch)
    return answer
}

/** With Hide surveys on the trigger answers false, which is what a video with no survey gets. */
internal fun MutableMethod.dropEarlyFeedbackButtons(patch: String) =
    returnBooleanWhenOn(patch, EARLY_FEEDBACK_SWITCH, false)

/** Finds both from the trigger's question; [methodsOf] lists a class's methods by type, or null. */
internal fun resolveRelationButtons(
    patch: String,
    trigger: Method,
    methodsOf: (String) -> Iterable<MutableMethod>?,
): RelationButtonHooks {
    val reader = relationKindReader(trigger.implementation!!.instructions.toList())
        ?: throw PatchException("$patch: ${trigger.definingClass}->${trigger.name} no longer reads which relation button a video gets.")
    val methods = methodsOf(reader.definingClass)?.toList()
        ?: throw PatchException("$patch: ${reader.definingClass} isn't in this TikTok.")
    val read = methods.singleOrNull { isRelationKindReader(it, reader) }
        ?: throw PatchException("$patch: ${reader.definingClass} has no ${reader.name}.")
    val checks = methods.filter { isRelationShownCheck(it, reader) }
    if (checks.size != 1) {
        throw PatchException("$patch: ${reader.definingClass} has ${checks.size} relation button checks, not one.")
    }
    return RelationButtonHooks(read, checks.single())
}
