/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.offlinevideos

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.string
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.optimizer.isBranchTarget
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** The extension the offline gear trims go through (#563). */
internal const val OFFLINE_QUALITY_EXTENSION = "Lapp/morphe/extension/tiktok/offline/OfflineVideoQuality;"

internal const val OFFLINE_AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
internal const val OFFLINE_VIDEO = "Lcom/ss/android/ugc/aweme/feed/model/Video;"

/** The offline page's view model, which keeps its name. Four of the page's five trims are in it. */
internal const val OFFLINE_LIST_VM = "Lcom/ss/android/ugc/aweme/offlinemode/viewmodel/OfflineModeListVM;"

/** What the download's trims become: TikTok's count and list, then the aweme and its video. */
internal const val OFFLINE_DOWNLOAD_GEARS =
    "$OFFLINE_QUALITY_EXTENSION->downloadGears(ILjava/util/List;${OFFLINE_AWEME}Ljava/lang/Object;)Ljava/util/List;"

/** What the page's trims become, with the same arguments. */
internal const val OFFLINE_PAGE_GEARS =
    "$OFFLINE_QUALITY_EXTENSION->pageGears(ILjava/util/List;${OFFLINE_AWEME}Ljava/lang/Object;)Ljava/util/List;"

/** The download trims each video twice over, in two loops; the page in four reads and one stash. */
internal const val OFFLINE_DOWNLOAD_TRIMS = 2
internal const val OFFLINE_PAGE_TRIMS = 5

/**
 * TikTok's offline download of a batch of saved videos, found by the line it logs when one of
 * them fails. Each video is trimmed to one gear in it before the preloader saves the file.
 */
internal object OfflineCacheVideosFingerprint : Fingerprint(
    returnType = "V",
    strings = listOf("in cacheVideos()"),
)

/**
 * The offline page's stash of the first videos, a coroutine of the view model's that trims each
 * video the way the page's reads do. Its sibling stashes trim nothing.
 */
internal object OfflineHeadStashFingerprint : Fingerprint(
    name = "invokeSuspend",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        string("ensureHeadStash", StringComparisonType.CONTAINS),
        methodCall(definingClass = OFFLINE_VIDEO, name = "setBitRate"),
    ),
)

/**
 * One `video.setBitRate(takeLast(count, video.getBitRate()))` on an aweme's video, by register.
 * [index] is the takeLast call's.
 */
internal class GearTrim(
    val index: Int,
    val count: Int,
    val list: Int,
    val aweme: Int,
    val video: Int,
    val takeLast: MethodReference,
) {
    val registers get() = listOf(count, list, aweme, video)
}

/** The offline download's trims and the page's, by method. */
internal class OfflineGearTrims(
    val download: Method,
    val downloadTrims: List<GearTrim>,
    val pages: List<Pair<Method, List<GearTrim>>>,
)

/**
 * Every gear trim in [method]: the aweme's `getVideo`, a null check of the video that may be
 * missing, its `getBitRate`, the count put in a register right there or earlier, the static
 * `(I, List) -> List` takeLast, and its answer handed straight back to the same video's
 * `setBitRate`. Nothing may branch into the run between `getVideo` and the trim, so the aweme
 * register still holds the aweme everywhere the new call can be reached from.
 */
internal fun gearTrims(method: Method): List<GearTrim> {
    val instructions = method.implementation?.instructions?.toList() ?: return emptyList()
    return instructions.indices.mapNotNull { index ->
        val (trim, from) = gearTrimAt(instructions, index) ?: return@mapNotNull null
        trim.takeIf { (from..index).none(method::isBranchTarget) }
    }
}

/** The trim at [index], with the first index after its `getVideo`, or null. */
private fun gearTrimAt(instructions: List<Instruction>, index: Int): Pair<GearTrim, Int>? {
    val call = instructions[index]
    if (call.opcode != Opcode.INVOKE_STATIC) return null
    val takeLast = call.getReference<MethodReference>() ?: return null
    if (takeLast.returnType != "Ljava/util/List;" ||
        takeLast.parameterTypes.map(CharSequence::toString) != listOf("I", "Ljava/util/List;")
    ) {
        return null
    }
    val arguments = call as? FiveRegisterInstruction ?: return null
    if (arguments.registerCount != 2) return null
    val count = arguments.registerC
    val list = arguments.registerD

    // After: the trimmed list goes straight back into the video it came from.
    val result = instructions.getOrNull(index + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) return null
    val trimmed = (result as OneRegisterInstruction).registerA
    val set = instructions.getOrNull(index + 2) as? FiveRegisterInstruction ?: return null
    if (set.opcode != Opcode.INVOKE_VIRTUAL || !set.calls(OFFLINE_VIDEO, "setBitRate", "V", "Ljava/util/List;") ||
        set.registerCount != 2 || set.registerD != trimmed
    ) {
        return null
    }
    val video = set.registerC

    // Before: the list is that video's gears, and the video is an aweme's.
    var at = index - 1
    val countSetHere = instructions.getOrNull(at)?.let { it.isConstInto(count) } == true
    if (countSetHere) at--
    val gearsResult = instructions.getOrNull(at) as? OneRegisterInstruction ?: return null
    if (gearsResult.opcode != Opcode.MOVE_RESULT_OBJECT || gearsResult.registerA != list) return null
    val gears = instructions.getOrNull(at - 1) as? FiveRegisterInstruction ?: return null
    if (gears.opcode != Opcode.INVOKE_VIRTUAL || !gears.calls(OFFLINE_VIDEO, "getBitRate", "Ljava/util/List;") ||
        gears.registerCount != 1 || gears.registerC != video
    ) {
        return null
    }
    at -= 2
    val check = instructions.getOrNull(at)
    if (check?.opcode == Opcode.IF_EQZ && (check as OneRegisterInstruction).registerA == video) at--
    val videoResult = instructions.getOrNull(at) as? OneRegisterInstruction ?: return null
    if (videoResult.opcode != Opcode.MOVE_RESULT_OBJECT || videoResult.registerA != video) return null
    val getVideo = instructions.getOrNull(at - 1) as? FiveRegisterInstruction ?: return null
    if (getVideo.opcode != Opcode.INVOKE_VIRTUAL || !getVideo.calls(OFFLINE_AWEME, "getVideo", OFFLINE_VIDEO) ||
        getVideo.registerCount != 1
    ) {
        return null
    }
    val aweme = getVideo.registerC
    // The run between writes the video, the list and maybe the count; the aweme has to survive it.
    if (aweme == video || aweme == list || (countSetHere && aweme == count)) return null
    return GearTrim(index, count, list, aweme, video, takeLast) to at
}

/**
 * The offline download's trims and the page's, held to the counts the declared builds have and
 * to one takeLast between them. All of them are taken or none: a page read left on TikTok's
 * trim asks for a gear the download never saved, and the video can't play offline.
 */
internal fun offlineGearTrims(download: Method, pages: List<Method>, patch: String): OfflineGearTrims {
    val downloadTrims = gearTrims(download)
    val pageTrims = pages.map { it to gearTrims(it) }.filter { it.second.isNotEmpty() }
    val pageCount = pageTrims.sumOf { it.second.size }
    if (downloadTrims.size != OFFLINE_DOWNLOAD_TRIMS || pageCount != OFFLINE_PAGE_TRIMS) {
        throw PatchException(
            "$patch: expected $OFFLINE_DOWNLOAD_TRIMS gear trims in the offline download and " +
                "$OFFLINE_PAGE_TRIMS on the offline page, found ${downloadTrims.size} in " +
                "${describeTrimmed(download)} and $pageCount in ${pageTrims.map { describeTrimmed(it.first) }}.",
        )
    }
    val all = downloadTrims + pageTrims.flatMap { it.second }
    val takeLasts = all.map { describeCall(it.takeLast) }.distinct()
    if (takeLasts.size != 1) {
        throw PatchException("$patch: the offline gear trims call $takeLasts instead of one takeLast.")
    }
    // The call takes four registers, which only fit a plain invoke when each is under 16.
    all.firstOrNull { trim -> trim.registers.any { it > 15 } }?.let { trim ->
        throw PatchException("$patch: an offline gear trim at ${trim.index} reads ${trim.registers}, past v15.")
    }
    return OfflineGearTrims(download, downloadTrims, pageTrims)
}

/** Each trim becomes the extension's call, which answers TikTok's own takeLast when it has nothing to say. */
internal fun MutableMethod.retargetGearTrims(trims: List<GearTrim>, target: String) {
    for (trim in trims) {
        replaceInstruction(
            trim.index,
            "invoke-static {v${trim.count}, v${trim.list}, v${trim.aweme}, v${trim.video}}, $target",
        )
    }
}

/** The writes: the download's trims to [OFFLINE_DOWNLOAD_GEARS], the page's to [OFFLINE_PAGE_GEARS]. */
internal fun retargetOfflineGearTrims(found: OfflineGearTrims) {
    mutableOf(found.download).retargetGearTrims(found.downloadTrims, OFFLINE_DOWNLOAD_GEARS)
    for ((method, trims) in found.pages) mutableOf(method).retargetGearTrims(trims, OFFLINE_PAGE_GEARS)
}

private fun mutableOf(method: Method): MutableMethod = method as? MutableMethod
    ?: mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

private fun Instruction.calls(owner: String, name: String, returnType: String, vararg parameters: String) =
    getReference<MethodReference>()?.let {
        it.definingClass == owner && it.name == name && it.returnType == returnType &&
            it.parameterTypes.map(CharSequence::toString) == parameters.toList()
    } == true

private fun Instruction.isConstInto(register: Int) =
    (opcode == Opcode.CONST_4 || opcode == Opcode.CONST_16 || opcode == Opcode.CONST) &&
        (this as? OneRegisterInstruction)?.registerA == register

private fun describeTrimmed(method: Method) = "${method.definingClass}->${method.name}"

private fun describeCall(reference: MethodReference) =
    "${reference.definingClass}->${reference.name}(${reference.parameterTypes.joinToString("")})${reference.returnType}"
