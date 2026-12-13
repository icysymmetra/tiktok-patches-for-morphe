/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val LITE_DOWNLOADS_AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
private const val LITE_DOWNLOADS_SHARE = "Lcom/ss/android/ugc/aweme/feed/model/AwemeACLShare;"
private const val LITE_DOWNLOADS_READERS = "Lcom/ss/android/ugc/aweme/gsonopt/OptJsonAdapterFor"
private const val LITE_DOWNLOADS_WHAT = "Downloads in TikTok Lite"

/** The extension call each reader makes with the permissions it read, right before keeping them. */
internal const val LITE_DOWNLOADS_OPEN =
    "Lapp/morphe/extension/tiktok/download/DownloadsPatch;->openLiteDownloads($LITE_DOWNLOADS_SHARE)V"

/**
 * TikTok Lite's generated JSON readers that keep a video's share and download permissions (#588),
 * on 47.8.2 the one for a video and the one for a story collection. Each reads one field per call
 * and stores what it read for `aweme_acl` on the video straight away. Lite reads those entries'
 * fields itself, where TikTok asks getters the full app's patch answers, so the entries are set
 * as they arrive instead.
 */
internal object LiteAclReaderFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf("Ljava/lang/String;", "Ljava/lang/Object;", "L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = LITE_DOWNLOADS_AWEME,
            name = "awemeACLShareInfo",
            type = LITE_DOWNLOADS_SHARE,
        ),
    ),
    custom = { method, _ -> method.definingClass.startsWith(LITE_DOWNLOADS_READERS) },
)

/**
 * Where [method] keeps the permissions on the video: the index of each store. Throws before
 * anything is written when there's none, or when something jumps straight to one (the call in
 * front of it would be skipped).
 */
internal fun planLiteAclStores(method: MutableMethod): List<Int> {
    val implementation = method.implementation
        ?: throw PatchException("$LITE_DOWNLOADS_WHAT: ${method.definingClass} has no code.")
    val stores = implementation.instructions.withIndex().filter { (_, instruction) ->
        instruction.opcode == Opcode.IPUT_OBJECT && instruction.getReference<FieldReference>()?.let {
            it.definingClass == LITE_DOWNLOADS_AWEME && it.name == "awemeACLShareInfo" && it.type == LITE_DOWNLOADS_SHARE
        } == true
    }.map { it.index }
    if (stores.isEmpty()) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: ${method.definingClass} no longer keeps a video's permissions.")
    }
    if (stores.any { implementation.instructions[it].location.labels.isNotEmpty() }) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: something in ${method.definingClass} jumps straight to where it keeps them.")
    }
    return stores
}

/** The extension gets the permissions each store in [stores] is about to keep, in its own register. */
internal fun MutableMethod.openLiteDownloadsAt(stores: List<Int>) {
    // Highest first, so each insert leaves the stores still to come where they were.
    for (store in stores.sortedDescending()) {
        val permissions = getInstruction<TwoRegisterInstruction>(store).registerA
        addInstructions(store, "invoke-static/range { v$permissions .. v$permissions }, $LITE_DOWNLOADS_OPEN")
    }
}

/** Lite's switch for its newer save route, the one that honors the transcode. */
internal const val LITE_SAVE_ROUTE_SETTING = "video_download_opt"

/** The extension call that answers Lite's switch while Remove watermark is on. */
internal const val LITE_SAVE_CLEAN =
    "Lapp/morphe/extension/tiktok/download/DownloadsPatch;->saveLiteVideoClean(Z)Z"

/**
 * TikTok Lite's Save video from the share sheet (#588), on 47.8.2. It asks a setting whether to
 * take the newer route, which reads the download entry's transcode and saves the clean play
 * address for transcode 1. With the setting off, which servers send today, it saves the download
 * address, the copy with the watermark and the end card, whatever the transcode says.
 */
internal object LiteSaveVideoFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Map;", LITE_DOWNLOADS_AWEME, "Ljava/util/Map;", "L"),
    strings = listOf(LITE_SAVE_ROUTE_SETTING, "downloadVideoThenShare", "download_method"),
)

/**
 * Where Save video keeps its answer to [LITE_SAVE_ROUTE_SETTING]: the index of the move-result
 * after the first call returning a boolean once the setting's name is loaded. Throws before
 * anything is written when that read isn't there, or when something jumps to right after it.
 */
internal fun planLiteSaveRoute(method: MutableMethod): Int {
    val instructions = method.implementation?.instructions?.toList()
        ?: throw PatchException("$LITE_DOWNLOADS_WHAT: ${method.definingClass} has no code.")
    val name = instructions.indexOfFirst {
        it.opcode in setOf(Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO) &&
            it.getReference<StringReference>()?.string == LITE_SAVE_ROUTE_SETTING
    }
    val read = if (name < 0) null else (name + 1 until instructions.size).firstOrNull {
        instructions[it].getReference<MethodReference>()?.returnType == "Z"
    }
    val kept = (read ?: -2) + 1
    if (read == null || kept >= instructions.size || instructions[kept].opcode != Opcode.MOVE_RESULT) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: Save video no longer reads $LITE_SAVE_ROUTE_SETTING.")
    }
    if (kept + 1 < instructions.size && instructions[kept + 1].location.labels.isNotEmpty()) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: something in Save video jumps past its $LITE_SAVE_ROUTE_SETTING answer.")
    }
    return kept
}

/** The extension answers in place of Lite's setting, in the register the answer is kept in. */
internal fun MutableMethod.takeLiteCleanRouteAt(kept: Int) {
    val answer = getInstruction<OneRegisterInstruction>(kept).registerA
    addInstructions(
        kept + 1,
        """
            invoke-static/range { v$answer .. v$answer }, $LITE_SAVE_CLEAN
            move-result v$answer
        """,
    )
}

/** The extension calls that name the address Lite's video download takes, and its fallbacks. */
internal const val LITE_SAVE_URL =
    "Lapp/morphe/extension/tiktok/download/DownloadsPatch;->liteSaveUrl(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;Ljava/util/List;)Ljava/lang/String;"
internal const val LITE_SAVE_URLS =
    "Lapp/morphe/extension/tiktok/download/DownloadsPatch;->liteSaveUrls(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;Ljava/util/List;)Ljava/util/List;"

/**
 * TikTok Lite's video download (#588), on 47.8.2, where every Save video route meets: the share
 * sheet's, the Lynx and web pages' download button, and download-then-share. It takes the video,
 * where the save came from, the address to download and the ones to fall back on, all picked
 * by the route. A route that picked the download address saved the copy with the watermark and
 * the end card, whatever Remove watermark said.
 */
internal object LiteVideoDownloadFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf(
        LITE_DOWNLOADS_AWEME, "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/util/List;",
        "Ljava/lang/String;", "Ljava/lang/String;", "Z", "L", "L",
    ),
    strings = listOf("VideoDownloadManager downloadVideoInternal activity is null"),
)

/**
 * The register the download's first parameter, the video, arrives in; the route's address and
 * fallbacks follow it. Throws before anything is written when the method's shape moved or
 * something jumps to its start.
 */
internal fun planLiteVideoDownload(method: MutableMethod): Int {
    val implementation = method.implementation
        ?: throw PatchException("$LITE_DOWNLOADS_WHAT: ${method.definingClass} has no download code.")
    val types = method.parameterTypes.map { it.toString() }
    if (types.take(4) != listOf(LITE_DOWNLOADS_AWEME, "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/util/List;")) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: the video download no longer takes the video and its addresses first.")
    }
    val parameterRegisters = types.sumOf { if (it == "J" || it == "D") 2 else 1 }
    val first = implementation.registerCount - parameterRegisters
    val start = implementation.instructions.firstOrNull()
    if (first < 0 || start == null) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: the video download has no room for its parameters.")
    }
    if (start.location.labels.isNotEmpty()) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: something in the video download jumps to its start.")
    }
    return first
}

/** The extension names the address the download takes and its fallbacks, before Lite reads either. */
internal fun MutableMethod.takeLiteCleanAddressAt(first: Int) {
    addInstructions(
        0,
        """
            invoke-static/range { v$first .. v${first + 3} }, $LITE_SAVE_URL
            move-result-object v${first + 2}
            invoke-static/range { v$first .. v${first + 3} }, $LITE_SAVE_URLS
            move-result-object v${first + 3}
        """,
    )
}

/**
 * Downloads in TikTok Lite (#588): every reader of a video's permissions hands them to the
 * extension, which opens the download entries, Save video takes Lite's clean route while Remove
 * watermark is on, the video download every Save video route meets takes the clean address, and
 * the Downloads page offers Remove watermark. Everything is planned before anything is written.
 */
internal fun openDownloadsOnLite() {
    val readers = LiteAclReaderFingerprint.matchAllOrNull().orEmpty().map { it.method }
    if (readers.isEmpty()) {
        throw PatchException("$LITE_DOWNLOADS_WHAT: found none of Lite's readers of a video's permissions.")
    }
    val plans = readers.map { it to planLiteAclStores(it) }
    val save = LiteSaveVideoFingerprint.method
    val route = planLiteSaveRoute(save)
    val download = LiteVideoDownloadFingerprint.method
    val first = planLiteVideoDownload(download)
    plans.forEach { (reader, stores) -> reader.openLiteDownloadsAt(stores) }
    save.takeLiteCleanRouteAt(route)
    download.takeLiteCleanAddressAt(first)
    SettingsStatusLoadFingerprint.method.addInstruction(
        0,
        "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLiteDownloads()V",
    )
}
