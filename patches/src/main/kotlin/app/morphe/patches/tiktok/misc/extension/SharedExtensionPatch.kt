/*
 * Forked from:
 * https://gitlab.com/ReVanced/revanced-patches/-/blob/main/patches/src/main/kotlin/app/revanced/patches/tiktok/misc/extension/ExtensionPatch.kt
 * https://gitlab.com/ReVanced/revanced-patches/-/blob/main/patches/src/main/kotlin/app/revanced/patches/tiktok/misc/extension/Hooks.kt
 */

/*
 * By way of
 * https://github.com/RookieEnough/De-Vanced/blob/9ac979883a6b6eeab5cefb4fc5d955073f2f2bc2/patches/src/main/kotlin/app/morphe/patches/tiktok/misc/extension/SharedExtensionPatch.kt
 * (GPL-3.0) and
 * https://github.com/icysymmetra/tiktok-patches-for-morphe/blob/ebf6296845cb889608cdc6681348ccb2e550f2bc/patches/src/main/kotlin/app/morphe/patches/tiktok/misc/extension/SharedExtensionPatch.kt
 * The tiktok-patches-for-morphe copy adds a second Forked from line naming a ReVanced
 * SharedExtensionPatch.kt that never existed.
 */
package app.morphe.patches.tiktok.misc.extension

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.shared.misc.extension.ExtensionHook
import app.morphe.patches.shared.misc.extension.sharedExtensionPatch as extendShared
import app.morphe.patches.tiktok.misc.diagnostics.buildDetailsPatch
import app.morphe.patches.tiktok.misc.diagnostics.finishControlTrial
import app.morphe.patches.tiktok.misc.diagnostics.ownClassesPatch
import app.morphe.patches.tiktok.misc.diagnostics.targetBuildPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.getReference
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val MAIN_ACTIVITY_CLASS = "Lcom/ss/android/ugc/aweme/main/MainActivity;"
private const val HOST_APPLICATION_CLASS = "Lcom/ss/android/ugc/aweme/app/host/AwemeHostApplication;"
private const val JATO_INIT_TASK_CLASS = "Lcom/ss/android/ugc/aweme/legoImp/task/JatoInitTask;"
private const val STORE_REGION_INIT_TASK_CLASS = "Lcom/ss/android/ugc/aweme/legoImp/task/StoreRegionInitTask;"

internal object MainActivityOnCreateFingerprint : Fingerprint(
    definingClass = MAIN_ACTIVITY_CLASS,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

internal object HostApplicationAttachBaseContextFingerprint : Fingerprint(
    definingClass = HOST_APPLICATION_CLASS,
    name = "attachBaseContext",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

internal object JatoInitTaskRunFingerprint : Fingerprint(
    definingClass = JATO_INIT_TASK_CLASS,
    name = "run",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

internal object StoreRegionInitTaskRunFingerprint : Fingerprint(
    definingClass = STORE_REGION_INIT_TASK_CLASS,
    name = "run",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

/** TikTok Lite's application and launcher activity (#48): Lite starts up through its own classes. */
internal const val LITE_APPLICATION_CLASS = "Lcom/zhiliaoapp/musically/go/mini/MiniApplication;"
internal const val LITE_MAIN_ACTIVITY_CLASS = "Lcom/zhiliaoapp/musically/go/mini/MainActivity;"

/**
 * The main screen Lite really opens. Its Instrumentation creates this class in place of
 * [LITE_MAIN_ACTIVITY_CLASS] whenever the feature module is in the APK, which it always is in a
 * patched one, so a hook only on the launcher's own onCreate never ran.
 */
internal const val LITE_HOME_ACTIVITY_CLASS = "Lcom/ss/android/ugc/aweme/main/homepage/MainActivity;"

internal object LiteApplicationAttachBaseContextFingerprint : Fingerprint(
    definingClass = LITE_APPLICATION_CLASS,
    name = "attachBaseContext",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
)

internal object LiteMainActivityOnCreateFingerprint : Fingerprint(
    definingClass = LITE_MAIN_ACTIVITY_CLASS,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

internal object LiteHomeActivityOnCreateFingerprint : Fingerprint(
    definingClass = LITE_HOME_ACTIVITY_CLASS,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

/**
 * Each onCreate the app's main screen can start from: TikTok's MainActivity, or in Lite (#48) the
 * home screen it opens and the launcher it falls back to without its feature module.
 */
internal fun launcherOnCreates(packageName: String): List<MutableMethod> =
    if (packageName == AppCompatibilities.TIKTOK_LITE_PACKAGE) {
        listOf(LiteHomeActivityOnCreateFingerprint.method, LiteMainActivityOnCreateFingerprint.method)
    } else {
        listOf(MainActivityOnCreateFingerprint.method)
    }

private val TIKTOK_ONLY = setOf(AppCompatibilities.TIKTOK_PACKAGE)
private val LITE_ONLY = setOf(AppCompatibilities.TIKTOK_LITE_PACKAGE)

/** Right after the application's call to Application.attachBaseContext, so the base context is set. */
internal fun afterSuperAttachBaseContext(method: Method): Int = method.indexOfFirstInstructionOrThrow {
    getReference<MethodReference>()?.let { reference ->
        reference.definingClass == "Landroid/app/Application;" &&
            reference.name == "attachBaseContext" &&
            reference.parameterTypes == listOf("Landroid/content/Context;")
    } == true
} + 1

// The Home tab's long press into Hushfeed's settings follows the main activity from here; it
// stays inert unless Feed tab navigation is in the bundle.
private val initHook = ExtensionHook(
    fingerprint = MainActivityOnCreateFingerprint,
    postContextClassDescriptor = "Lapp/morphe/extension/tiktok/MetraStartup;",
    postContextMethodName = "onActivity",
    packageNames = TIKTOK_ONLY,
)

private val hostApplicationInitHook = ExtensionHook(
    fingerprint = HostApplicationAttachBaseContextFingerprint,
    insertIndexResolver = ::afterSuperAttachBaseContext,
    contextRegisterResolver = { "p1" },
    postContextClassDescriptor = "Lapp/morphe/extension/tiktok/MetraStartup;",
    postContextMethodName = "onContextReady",
    packageNames = TIKTOK_ONLY,
)

private val jatoInitHook = ExtensionHook(
    fingerprint = JatoInitTaskRunFingerprint,
    contextRegisterResolver = { "p1" },
    packageNames = TIKTOK_ONLY,
)

private val storeRegionInitHook = ExtensionHook(
    fingerprint = StoreRegionInitTaskRunFingerprint,
    contextRegisterResolver = { "p1" },
    packageNames = TIKTOK_ONLY,
)

// Lite has no Jato or store-region start-up tasks, and none of Hushfeed's saved-video cache
// yet, so the context is all its application and launcher hand over.
private val liteApplicationInitHook = ExtensionHook(
    fingerprint = LiteApplicationAttachBaseContextFingerprint,
    insertIndexResolver = ::afterSuperAttachBaseContext,
    contextRegisterResolver = { "p1" },
    packageNames = LITE_ONLY,
)

private val liteInitHook = ExtensionHook(
    fingerprint = LiteMainActivityOnCreateFingerprint,
    packageNames = LITE_ONLY,
)

private val liteHomeInitHook = ExtensionHook(
    fingerprint = LiteHomeActivityOnCreateFingerprint,
    packageNames = LITE_ONLY,
)

private val tiktokExtensionPatch = extendShared(
    extensionName = "tiktok",
    isYouTubeOrYouTubeMusic = false,
    hostApplicationInitHook,
    initHook,
    jatoInitHook,
    storeRegionInitHook,
    liteApplicationInitHook,
    liteInitHook,
    liteHomeInitHook,
    afterHooks = { context -> with(context) { finishControlTrial() } },
)

val sharedExtensionPatch = bytecodePatch {
    dependsOn(targetBuildPatch, buildDetailsPatch, ownClassesPatch, tiktokExtensionPatch)
}
