/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.interaction.gesture

import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.util.addInstruction
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.blockauthor.blockAuthorPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION = "Lapp/morphe/extension/tiktok/interaction/GestureActions;"
private const val MOTION_EVENT = "Landroid/view/MotionEvent;"
private const val EDGE_SPEEDUP = "Lcom/ss/android/ugc/aweme/feed/longvideo/edgespeedup/EdgeSpeedupAssem;"
private const val FEED_PAGE_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/BaseFeedPageParams;"
internal const val DIGG_CLASS = "Lcom/ss/android/ugc/aweme/feed/assem/digg/VideoDiggAssem;"
internal const val LANDSCAPE_CELL = "Lcom/ss/android/ugc/aweme/feed/landscape/LandscapeVideoViewCell;"

/** Whether the method is the coordinate callback: a public final one taking two floats. */
private fun Method.isCoordinateCallback() =
    returnType == "V" &&
        parameterTypes.map(CharSequence::toString) == listOf("F", "F") &&
        accessFlags == (AccessFlags.PUBLIC.value or AccessFlags.FINAL.value)

/**
 * The feed's two coordinate long-press listeners, found by what they are.
 *
 * <p>They were `LX/0QPc;` and `LX/0QPd;` in this patch, which are the 46.2.3 names. On 46.7.3
 * they are `LX/0QYB;` and `LX/0QYC;`, and on 46.8.3 they are back to `LX/0QPc;` and `LX/0QPd;`
 * again, which is worse than a clean break: the literals resolve on the newest build by
 * coincidence and would have hooked whatever else those names landed on if they had not.
 *
 * <p>What holds is the shape. Both carry a `BaseFeedPageParams`, which TikTok did not rename,
 * both implement the same one-method interface, and that method takes the two floats. Exactly
 * two classes match on all three builds and they are the two the literals named. One of them
 * holds a Context and the other an int, which is the ordinary cell against the adapter's; the
 * patch hooks both the same way so it does not need to tell them apart.
 */
internal object CoordinateLongPressCallbackFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("F", "F"),
    // Both first ask that BaseFeedPageParams whether the playlist is in clean mode. The patcher
    // can look the call up, so it reads only the classes that make one (#54).
    filters = listOf(methodCall(definingClass = FEED_PAGE_PARAMS)),
    custom = { _, classDef -> classDef.fields.any { it.type == FEED_PAGE_PARAMS } },
)

internal fun coordinateLongPressCallbacks(): List<MutableMethod> {
    val matches = CoordinateLongPressCallbackFingerprint.matchAllOrNull().orEmpty()
    if (matches.size != 2) {
        throw PatchException(
            "Long-press controls: expected two feed coordinate listeners holding a " +
                "BaseFeedPageParams and one (float, float) callback, found ${matches.size}.",
        )
    }
    val shared = matches[0].originalClassDef.interfaces.toSet() intersect matches[1].originalClassDef.interfaces.toSet()
    val declaresCallback = shared.singleOrNull()?.let { type ->
        classDefByOrNull(type)?.methods?.singleOrNull { method ->
            method.returnType == "V" &&
                method.parameterTypes.map(CharSequence::toString) == listOf("F", "F")
        }
    } != null
    if (!declaresCallback) {
        throw PatchException(
            "Long-press controls: the two feed coordinate listeners no longer share one " +
                "interface declaring the (float, float) callback; they share $shared.",
        )
    }
    return matches.map { it.method }
}

internal fun MutableMethod.hookCoordinateLongPress() {
    check(isCoordinateCallback()) {
        "Long-press controls: unexpected native coordinate callback signature."
    }
    val registers = implementation!!.registerCount
    requireLocals("Long-press controls", 1)
    check(registers <= 16) {
        "Long-press controls: native coordinates no longer fit the gesture hook."
    }
    // 0R9T's existing timer supplies local DOWN x in p1. Native p2/y and the event body survive.
    addInstructionsWithLabels(0, """
        invoke-static { p1 }, $EXTENSION->onLongPress(F)Z
        move-result v0
        if-eqz v0, :native_coordinate_action
        return-void
    """, ExternalLabel("native_coordinate_action", getInstruction(0)))
}

/**
 * EdgeSpeedupAssem keeps its name and its eligibility check does not: it was `NU1` on 46.2.3
 * and is `J22` on 46.8.3. It is the class's only public final method taking two floats and
 * answering a boolean, and the custom clause holds it to being the only one, so a second
 * arriving is a failure to read rather than a coin toss.
 */
private object EdgeSpeedupEligibilityFingerprint : Fingerprint(
    definingClass = EDGE_SPEEDUP,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    parameters = listOf("F", "F"),
    returnType = "Z",
    custom = { _, classDef -> classDef.methods.count { it.isEdgeSpeedupEligibility() } == 1 },
)

/** Whether the method is the edge-speedup eligibility check: public final, two floats, boolean. */
private fun Method.isEdgeSpeedupEligibility() =
    returnType == "Z" &&
        parameterTypes.map(CharSequence::toString) == listOf("F", "F") &&
        accessFlags == (AccessFlags.PUBLIC.value or AccessFlags.FINAL.value)

internal fun MutableMethod.preserveConfiguredLongPressFromEdgeSpeedup() {
    check(definingClass == EDGE_SPEEDUP && isEdgeSpeedupEligibility()) {
        "Long-press controls: unexpected native edge-speedup eligibility signature."
    }
    val registers = implementation!!.registerCount
    requireLocals("Long-press controls", 1)
    check(registers <= 16) {
        "Long-press controls: edge-speedup coordinates no longer fit the gesture hook."
    }
    // Native NU1 gets local DOWN x in p1. False prevents its earlier 300 ms speedup timer.
    addInstructionsWithLabels(0, """
        invoke-static { p1 }, $EXTENSION->allowNativeEdgeSpeedup(F)Z
        move-result v0
        if-nez v0, :native_edge_speedup
        return v0
    """, ExternalLabel("native_edge_speedup", getInstruction(0)))
}

/**
 * The feed's gesture listener. Its class name is obfuscated and changes between builds, so
 * it is found by shape: the OnGestureListener whose {@code onDoubleTap} hands the event to
 * the real-named {@code handleDoubleClick(MotionEvent)}, the one VideoViewCell installs on its
 * gradual-mask view. Ordinary cells also have a separate coordinate timer hooked above. On
 * 47.1.4 the landscape cell's listener reaches handleDoubleClick too, so it's told apart by the
 * LandscapeVideoViewCell it holds rather than by which of the two the patcher meets first.
 */
internal object FeedLongPressFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        name = "onDoubleTap",
        parameters = listOf(MOTION_EVENT),
        returnType = "Z",
        filters = listOf(
            methodCall(
                name = "handleDoubleClick",
                parameters = listOf(MOTION_EVENT),
                returnType = "V",
            ),
        ),
        custom = { _, classDef -> classDef.fields.none { it.type == LANDSCAPE_CELL } },
    ),
    name = "onLongPress",
    parameters = listOf(MOTION_EVENT),
    returnType = "V",
)

/**
 * The heart's assem, which kept its name as the comment assem did. Like the video presses the
 * heart in the cell of the comment button a gesture picks, so the heart's view is registered the
 * way Double-tap controls registers the comment button's. The press itself goes through the
 * ability the assem implements, found by shape at the time of the press.
 */
internal object LikeViewFingerprint : Fingerprint(
    definingClass = DIGG_CLASS,
    name = "onViewCreated",
    parameters = listOf("Landroid/view/View;"),
    returnType = "V",
)

/**
 * Runs before TikTok's own long press handling, which is the 2x hold and the quick share
 * sheet. When the setting asks for something else the gesture is swallowed here, so those
 * two features and their switches only ever see a long press when the setting is left on
 * TikTok's own action.
 */
@Suppress("unused")
val longPressPatch = bytecodePatch(
    name = "Long-press controls",
    description = "Lets a long press on a video like it, open the comments, copy the link, save " +
        "the sound or the frame on screen, name the song with Shazam, or set a sleep timer, and can " +
        "give a creator's videos For You's full long-press menu. Starts off. Pick an action in Metra settings > Feed screen.",
) {
    category("Interaction")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(settingsPatch, blockAuthorPatch, doubleTapPatch)

    execute {
        EdgeSpeedupEligibilityFingerprint.method.preserveConfiguredLongPressFromEdgeSpeedup()
        // A long press on Comment, Share or Favorites can play at the hold speed (upstream #87).
        // TikTok's hold check asks each side button whether a press is on it, and the extension
        // answers no for a chosen one. That button's own long press, its menu, is skipped for a
        // press the check let through, until TikTok drops the hold it meant to start.
        EdgeSpeedupEligibilityFingerprint.method.answerRailHitTests()
        HoldTouchFingerprint.method.routeHoldDrops()
        CommentMenuFingerprint.method.skipCommentMenuWhenHeld()
        FavoritesMenuFingerprint.method.skipFavoritesMenuWhenHeld()
        // Hold TikTok's save button to download counts a hold anywhere on the button, past
        // TikTok's icon check some accounts get (#499).
        val favoritesTouch = favoritesTouchListenerType(FavoritesTouchTimerFingerprint.classDef) { classDefByOrNull(it) }
        mutableClassDefBy(favoritesTouch).methods.single { method ->
            method.name == "onTouch" && method.returnType == "Z" &&
                method.parameterTypes.map(CharSequence::toString) == listOf("Landroid/view/View;", "Landroid/view/MotionEvent;")
        }.letFavoritesPressAnywhere()
        // Signed out, in the landscape feed and on a post still going out, TikTok gives Favorites
        // only a click and no long press at all, so the hold save brings one of its own (#499).
        FavoritesBindFingerprint.method.giveFavoritesItsOwnHold()
        // Signed out, Favorites told the hold check a press was never on it, and some accounts
        // measure only its icon, so a hold the save took was held at the hold speed too (#499).
        // With the hold save on, it looks where the press is, across the whole button.
        val favoritesHit = favoritesHitTest { classDefByOrNull(it) }
        mutableClassDefBy(favoritesHit.definingClass).findMutableMethodOf(favoritesHit).apply {
            letFavoritesHitTestSignedOut()
            letFavoritesHitTestTakeTheButton()
        }
        // A hold on Like, beside the save button, ran TikTok's own long press like, which liked
        // the video as the press ended. With the hold save on, that press does nothing (#499).
        LikeLongPressFingerprint.method.takeLikeHoldWhenSaving()
        ShareViewCreatedFingerprint.method.routeLongClicks("setShareLongClick")
        // A creator's videos can get For You's full long-press menu instead of the small sheet (#120).
        LongPressSceneFingerprint.method.aliasProfileLongPressScene()
        coordinateLongPressCallbacks().forEach(MutableMethod::hookCoordinateLongPress)

        FeedLongPressFingerprint.method.apply {
            // v0 is scratch; the check keeps it a local rather than a parameter register.
            requireLocals("Long-press controls", 1)
            addInstructionsWithLabels(
                0,
                """
                    invoke-static/range { p1 .. p1 }, $EXTENSION->onLongPress($MOTION_EVENT)Z
                    move-result v0
                    if-eqz v0, :original
                    return-void
                """,
                ExternalLabel("original", getInstruction(0)),
            )
        }

        LikeViewFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, " +
                "$EXTENSION->registerLikeView(Ljava/lang/Object;Landroid/view/View;)V",
        )

        // Seek from the edges reads the player's progress, which Double-tap controls records for
        // its own seek (#555), and this patch depends on it.

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLongPress()V",
        )
    }
}
