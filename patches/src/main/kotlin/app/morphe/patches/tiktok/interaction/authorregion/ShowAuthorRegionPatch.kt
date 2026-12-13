/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.interaction.authorregion

import app.morphe.util.addInstruction
import app.morphe.util.getReference
import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.blockauthor.blockAuthorPatch
import app.morphe.patches.tiktok.interaction.publishdate.liteAuthorRowPatch
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.inbox.MainActivityOnCreateFingerprint
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.isTikTokLite
import app.morphe.patches.tiktok.misc.settings.settingsPatch

private const val EXTENSION_CLASS_DESCRIPTOR =
    "Lapp/morphe/extension/tiktok/feed/AuthorRegion;"

/**
 * Videos opened from a profile play in the detail page, and a process restored with a video open
 * can start it with no main feed behind it yet, so the hook in MainActivity.onCreate never runs
 * before it. A share link opens in MainActivity on 47.1.x.
 */
internal object DetailActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/detail/ui/DetailActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

/**
 * The bind of the creator's row, which TikTok's story viewer shows too (#572): the row component's
 * one method taking an Object that isn't the bridge, which reads it as the bound VideoItemParams
 * first thing. Its name is obfuscated (X1 on 48.1.3).
 */
internal object AuthorRowBindFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/feed/assem/videoauthorinfo/VideoAuthorInfoRelationAssem;",
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    custom = { method, _ ->
        !AccessFlags.BRIDGE.isSet(method.accessFlags) && !AccessFlags.SYNTHETIC.isSet(method.accessFlags) &&
            method.implementation?.instructions?.take(3)?.any {
                it.opcode == Opcode.CHECK_CAST &&
                    it.getReference<TypeReference>()?.type == "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;"
            } == true
    },
)

/**
 * Installs the creator's row decoration in both windows a video plays in. Show author region and
 * Show engagement rate share it, so a build with both installs the row once and each adds its
 * part. Depends on the block author patch only for its tracking of which video is on screen; what
 * the row shows is read from that Aweme, so it follows the player rather than the feed's prefetch.
 */
internal val authorRowPatch = bytecodePatch {
    dependsOn(sharedExtensionPatch, blockAuthorPatch)

    execute {
        // TikTok Lite has neither activity's row. Show author region writes the country into
        // Lite's own author row there (#502).
        if (isTikTokLite(packageMetadata.packageName)) return@execute
        // p0 is the activity. /range because a parameter register is usually above v15.
        listOf(MainActivityOnCreateFingerprint, DetailActivityOnCreateFingerprint).forEach {
            it.method.addInstruction(
                0,
                "invoke-static/range { p0 .. p0 }, " +
                    "$EXTENSION_CLASS_DESCRIPTOR->install(Landroid/app/Activity;)V",
            )
        }
    }
}

@Suppress("unused")
val showAuthorRegionPatch = bytecodePatch(
    name = "Show author region",
    description = "Shows the country a video was posted from next to the creator's name. " +
        "Starts off. Turn it on in Metra settings > Interface.",
) {
    category("Feed")
    // Lite's author row is hooked once for this and Always show publish date.
    dependsOn(settingsPatch, sharedExtensionPatch, authorRowPatch, liteAuthorRowPatch)

    compatibleWith(*AppCompatibilities.tiktokAndLite())

    execute {
        val lite = if (isTikTokLite(packageMetadata.packageName)) planLiteRegions() else null
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, " +
                "Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableAuthorRegion()V",
        )
        if (lite != null) {
            lite.write()
            return@execute
        }
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, " +
                "Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableAuthorRegionFullRow()V",
        )
        // The story viewer's row is the feed's (#572). Each bind hands over the row and its item, which
        // says which story the row is showing. An instance method taking one Object: p0 and p1.
        AuthorRowBindFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, " +
                "$EXTENSION_CLASS_DESCRIPTOR->onRowBound(Ljava/lang/Object;Ljava/lang/Object;)V",
        )
    }
}
