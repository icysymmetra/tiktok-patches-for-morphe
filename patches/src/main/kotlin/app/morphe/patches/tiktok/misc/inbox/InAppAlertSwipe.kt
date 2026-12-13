/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.guardAtEntry
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** The frame TikTok's in-app alert banner sits in; it kept its name. */
internal const val IN_APP_ALERT_LAYOUT = "Lcom/ss/android/ugc/aweme/innerpush/ui/InnerPushPullUpLayout;"
internal const val IN_APP_ALERT_SWIPE = "Lapp/morphe/extension/tiktok/inbox/InAppAlertSwipe;"
private const val MOTION_EVENT = "Landroid/view/MotionEvent;"

/** The banner frame's onInterceptTouchEvent: it takes upward drags from the banner's content. */
internal object InAppAlertInterceptFingerprint : Fingerprint(
    definingClass = IN_APP_ALERT_LAYOUT,
    name = "onInterceptTouchEvent",
    returnType = "Z",
    parameters = listOf(MOTION_EVENT),
)

/** The banner frame's onTouchEvent: on release after a push up it calls its pull-up listener to dismiss. */
internal object InAppAlertTouchFingerprint : Fingerprint(
    definingClass = IN_APP_ALERT_LAYOUT,
    name = "onTouchEvent",
    returnType = "Z",
    parameters = listOf(MOTION_EVENT),
)

/**
 * TikTok's own dismiss in the banner's onTouchEvent: the pull-up listener [field] read off `this`
 * and its no-argument [call] (`LX/19tV;->LLJJIJIL:LX/03Jc;` and `LX/03Jc;->LIZJ()V` on 48.1.3),
 * which the swipe up runs once it's pushed far enough. Both names are obfuscated, so they're read
 * from the swipe up itself.
 */
internal data class AlertDismiss(val field: FieldReference, val call: MethodReference)

/** The one listener read and call pair in [touch], or null when there isn't exactly one. */
internal fun alertDismissOf(touch: Method): AlertDismiss? {
    val body = touch.implementation ?: return null
    val self = body.registerCount - touch.numberOfParameterRegisters
    val instructions = body.instructions.toList()
    val reads = instructions
        .filter { it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerB == self }
        .mapNotNull { it.getReference<FieldReference>() }
    val calls = instructions
        .filter { it.opcode == Opcode.INVOKE_INTERFACE }
        .mapNotNull { it.getReference<MethodReference>() }
        .filter { it.returnType == "V" && it.parameterTypes.isEmpty() }
    return calls
        .flatMap { call -> reads.filter { it.type == call.definingClass }.map { AlertDismiss(it, call) } }
        .distinctBy { "${it.field.definingClass}->${it.field.name}:${it.field.type} ${it.call}" }
        .singleOrNull()
}

/**
 * Puts [IN_APP_ALERT_SWIPE] in front of both touch methods (#577). The intercept takes a sideways
 * drag; the touch method follows it, and when the extension answers 2 runs TikTok's own [dismiss],
 * so the alert goes the way a swipe up sends it. With the switch off both answer "not mine" and
 * TikTok's code runs as it always did.
 */
internal fun swipeAlertsSideways(patch: String, intercept: MutableMethod, touch: MutableMethod, dismiss: AlertDismiss) {
    // Both frames are checked before either changes, so a refusal leaves neither half hooked.
    intercept.requireLocals(patch, 1)
    touch.requireLocals(patch, 2)
    intercept.guardAtEntry(
        patch,
        "invoke-static/range { p0 .. p1 }, $IN_APP_ALERT_SWIPE->intercept(Landroid/view/View;${MOTION_EVENT})Z",
        """
            const/4 v0, 0x1
            return v0
        """,
    )
    val field = dismiss.field
    val call = dismiss.call
    touch.addInstructionsWithLabels(
        0,
        """
            invoke-static/range { p0 .. p1 }, $IN_APP_ALERT_SWIPE->touch(Landroid/view/View;${MOTION_EVENT})I
            move-result v0
            if-eqz v0, :morphe_alert_swipe_through
            const/4 v1, 0x2
            if-ne v0, v1, :morphe_alert_swipe_used
            move-object/from16 v1, p0
            iget-object v0, v1, ${field.definingClass}->${field.name}:${field.type}
            if-eqz v0, :morphe_alert_swipe_used
            invoke-interface { v0 }, ${call.definingClass}->${call.name}()V
            :morphe_alert_swipe_used
            const/4 v0, 0x1
            return v0
            :morphe_alert_swipe_through
            nop
        """,
    )
}

/** Finds the dismiss in [touch] and hooks both methods, or says what moved. */
internal fun resolveAlertSwipe(patch: String, intercept: MutableMethod, touch: MutableMethod) {
    val dismiss = alertDismissOf(touch) ?: throw PatchException(
        "$patch: the in-app alert's onTouchEvent no longer calls one pull-up listener read off itself.",
    )
    swipeAlertsSideways(patch, intercept, touch, dismiss)
}
