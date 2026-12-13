/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.ghostmode

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.guardAtEntry
import app.morphe.util.addInstruction
import com.android.tools.smali.dexlib2.AccessFlags

/*
 * Open shared links privately (#613). A link from outside reaches TikTok in four places, and each
 * gets the extension first:
 *
 * - The startup check a cold start runs on its link before the screen opens. For a short link it
 *   asks TikTok's link service (/tiktok/linker/target/get/v1/) where it points, signed in. The
 *   extension's answer can end the check before that, the way TikTok's own "not now" answers do.
 * - The main screen's onCreate, reached through the shared extension hook (HomeTabSettingsShortcut,
 *   after the task guard), and its onNewIntent.
 * - The onCreate and onNewIntent of TikTok's link screen, which some builds start links in
 *   instead (AppLinkHandlerV2 is one, and it runs this onCreate through super).
 */

internal const val PRIVATE_LINKS_EXTENSION = "Lapp/morphe/extension/tiktok/ghostmode/PrivateLinks;"

/** The log line TikTok writes when its startup gate turns a link away; one method writes it. */
internal const val STARTUP_LINK_GATE_LOG = "evaluateRuntime false: startup entry gate uri="

internal const val DEEPLINK_SDK_SERVICE = "Lcom/ss/android/ugc/aweme/deeplink/sdk/DeeplinkSdkServiceImpl;"

internal const val LINK_SCREEN = "Lcom/ss/android/ugc/aweme/deeplink/DeepLinkActivityV2;"

/** The startup check: DeeplinkSdkServiceImpl's one method that takes the start's Intent and logs the gate. */
internal object StartupLinkCheckFingerprint : Fingerprint(
    definingClass = DEEPLINK_SDK_SERVICE,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;"),
    strings = listOf(STARTUP_LINK_GATE_LOG),
)

internal object LinkScreenCreateFingerprint : Fingerprint(
    definingClass = LINK_SCREEN,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

internal object LinkScreenNewIntentFingerprint : Fingerprint(
    definingClass = LINK_SCREEN,
    name = "onNewIntent",
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;"),
)

internal const val HOLD_STARTUP_LINK =
    "invoke-static/range {p1 .. p1}, $PRIVATE_LINKS_EXTENSION->holdStartupLink(Landroid/content/Intent;)Z"
internal const val ON_LINK_SCREEN_CREATE =
    "invoke-static/range {p0 .. p0}, $PRIVATE_LINKS_EXTENSION->onLinkScreenCreate(Landroid/app/Activity;)V"
internal const val ON_NEW_LINK =
    "invoke-static/range {p1 .. p1}, $PRIVATE_LINKS_EXTENSION->onNewLink(Landroid/content/Intent;)V"

/** The startup check asks first and ends at once on a yes, before TikTok reads the start's link. */
internal fun MutableMethod.holdStartupLinks() = guardAtEntry("Ghost mode", HOLD_STARTUP_LINK, "return-void")

/** The screen hands its link over first thing, before any of its own code reads it. */
internal fun MutableMethod.handLinksOverFirst(call: String) = addInstruction(0, call)
