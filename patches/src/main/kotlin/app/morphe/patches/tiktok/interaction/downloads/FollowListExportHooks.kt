/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.theme.declaredVersions
import app.morphe.util.addInstruction

/** The Followers and Following lists a profile opens, in its Following, Followers and Suggested page. */
internal const val FOLLOWERS_SCREEN = "Lcom/ss/android/ugc/profile/business/ur/following/ui/FollowerRelationFragment;"
internal const val FOLLOWING_SCREEN = "Lcom/ss/android/ugc/profile/business/ur/following/ui/FollowingRelationFragment;"
internal const val FOLLOW_LIST_EXPORT = "Lapp/morphe/extension/tiktok/profile/FollowListExport;"

private val VIEW_CREATED = listOf("Landroid/view/View;", "Landroid/os/Bundle;")

/** The screen's view, made and not yet filled: where the Export button starts watching it. */
internal object FollowersViewFingerprint : Fingerprint(
    definingClass = FOLLOWERS_SCREEN,
    name = "onViewCreated",
    returnType = "V",
    parameters = VIEW_CREATED,
)

internal object FollowingViewFingerprint : Fingerprint(
    definingClass = FOLLOWING_SCREEN,
    name = "onViewCreated",
    returnType = "V",
    parameters = VIEW_CREATED,
)

/**
 * TikTok's anti-crawler event, which each list screen subscribes to by this name: TikTok's
 * network layer posts it when a follower or following page comes back asking for a check.
 */
internal object FollowersAntiCrawlerFingerprint : Fingerprint(
    definingClass = FOLLOWERS_SCREEN,
    name = "onAntiCrawlerEvent",
    returnType = "V",
    parameters = listOf("L"),
)

internal object FollowingAntiCrawlerFingerprint : Fingerprint(
    definingClass = FOLLOWING_SCREEN,
    name = "onAntiCrawlerEvent",
    returnType = "V",
    parameters = listOf("L"),
)

/** The list's error page: the status view is handed the failure. Its name changes every build. */
internal object FollowersErrorFingerprint : Fingerprint(
    definingClass = FOLLOWERS_SCREEN,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Exception;"),
)

internal object FollowingErrorFingerprint : Fingerprint(
    definingClass = FOLLOWING_SCREEN,
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Exception;"),
)

/**
 * Export on someone's Followers and Following lists (#549). Each screen hands its view over as
 * it is made, and both screens' anti-crawler event and error page stop a running export. None
 * of the hooks changes what TikTok does next. Every declared build must have all six; another
 * build keeps the rest of Advanced downloads without the ones it lacks.
 */
internal fun hookFollowListExport() {
    val declared = packageMetadata.versionName in declaredVersions()
    fun Fingerprint.target(): MutableMethod? = if (declared) method else methodOrNull

    FollowersViewFingerprint.target()?.addInstruction(
        0,
        "invoke-static/range { p0 .. p1 }, $FOLLOW_LIST_EXPORT->onFollowersView(Ljava/lang/Object;Landroid/view/View;)V",
    )
    FollowingViewFingerprint.target()?.addInstruction(
        0,
        "invoke-static/range { p0 .. p1 }, $FOLLOW_LIST_EXPORT->onFollowingView(Ljava/lang/Object;Landroid/view/View;)V",
    )
    listOf(FollowersAntiCrawlerFingerprint, FollowingAntiCrawlerFingerprint).forEach {
        it.target()?.addInstruction(0, "invoke-static {}, $FOLLOW_LIST_EXPORT->onAntiCrawler()V")
    }
    listOf(FollowersErrorFingerprint, FollowingErrorFingerprint).forEach {
        it.target()?.addInstruction(0, "invoke-static {}, $FOLLOW_LIST_EXPORT->onListError()V")
    }
}
