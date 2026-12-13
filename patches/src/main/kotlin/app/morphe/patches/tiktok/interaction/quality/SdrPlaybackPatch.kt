/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.quality

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.gesture.playerLayerPatch
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.misc.theme.declaredVersions
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val SDR = "Lapp/morphe/extension/tiktok/playback/SdrPlayback;"
private const val PLAYER_MODELS = "Lcom/ss/android/ugc/playerkit/simapicommon/model/"

/**
 * TikTok's own answer to "turn HDR off": the accessibility switch keva_is_hdr_off, read only while
 * its experiment is on. The player keeps the SDR gears when this says yes.
 */
internal object ForceHdrOffFingerprint : Fingerprint(
    definingClass = "Lcom/ss/android/ugc/aweme/video/simplayer/PlayerConfigImpl;",
    name = "isForceHdrOff",
    parameters = emptyList(),
    returnType = "Z",
)

/** The one door into the gear list the player kit's SimVideo carries. */
internal object SimVideoSetBitRateFingerprint : Fingerprint(
    definingClass = "${PLAYER_MODELS}SimVideo;",
    name = "setBitRate",
    parameters = listOf("Ljava/util/List;"),
    returnType = "V",
)

/** The one door into the gear list the player's bitrate selectors choose from. */
internal object SimVideoUrlModelSetBitRateFingerprint : Fingerprint(
    definingClass = "${PLAYER_MODELS}SimVideoUrlModel;",
    name = "setBitRate",
    parameters = listOf("Ljava/util/List;"),
    returnType = "V",
)

/**
 * The doors into the adaptive (DASH) models the native engine reads whole and switches gears
 * inside, HDR entries included (#575): two on the player's url model, two on its video.
 */
internal class AdaptiveModelSetterFingerprint(owner: String, setter: String, type: String) : Fingerprint(
    definingClass = "$PLAYER_MODELS$owner;",
    name = setter,
    parameters = listOf(type),
    returnType = "V",
)

internal val adaptiveModelSetters = listOf(
    AdaptiveModelSetterFingerprint("SimVideoUrlModel", "setDashVideoModelMap", "Ljava/util/Map;"),
    AdaptiveModelSetterFingerprint("SimVideoUrlModel", "setDashVideoModelStr", "Ljava/lang/String;"),
    AdaptiveModelSetterFingerprint("SimVideo", "setVideoModelMap", "Ljava/util/Map;"),
    AdaptiveModelSetterFingerprint("SimVideo", "setVideoModelStr", "Ljava/lang/String;"),
)

private const val MEDIA_FORMAT = "Landroid/media/MediaFormat;"
private const val SURFACE = "Landroid/view/Surface;"

/**
 * The player engine's Java decoder setup. It builds the MediaFormat and configures the decoder
 * with it, straight on MediaCodec or through the engine's unified codec. Native code calls it by
 * this name, so the name stays.
 */
internal object DecoderConfigureFingerprint : Fingerprint(
    definingClass = "Lcom/ss/ttm/player/AJMediaCodec;",
    name = "configure",
    returnType = "I",
)

/**
 * Each call in [method] that configures a decoder: a MediaFormat first and a Surface after it
 * (MediaCodec.configure, the unified codec's own). Pairs of the call's index and the register
 * holding the format.
 */
internal fun decoderConfigureCalls(method: Method): List<Pair<Int, Int>> {
    val instructions = method.implementation?.instructions?.toList() ?: emptyList()
    return instructions.indices.mapNotNull { index ->
        val call = instructions[index]
        val reference = (call as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        val types = reference.parameterTypes.map { it.toString() }
        if (types.firstOrNull() != MEDIA_FORMAT || SURFACE !in types) return@mapNotNull null
        val slot = if (call.opcode == Opcode.INVOKE_STATIC || call.opcode == Opcode.INVOKE_STATIC_RANGE) 0 else 1
        val format = when (call) {
            is FiveRegisterInstruction -> listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG)[slot]
            is RegisterRangeInstruction -> call.startRegister + slot
            else -> return@mapNotNull null
        }
        index to format
    }
}

/**
 * Hands the MediaFormat to the extension right before each decoder configure call, so a video
 * decoder is asked for SDR output (#575). Nothing branches past the hook: it sits where the call
 * was, a branch onto the call lands on it first.
 */
internal fun MutableMethod.askDecodersForSdr() {
    val calls = decoderConfigureCalls(this)
    if (calls.isEmpty()) throw PatchException("Play SDR instead of HDR: TikTok's decoder setup configures no decoder.")
    calls.sortedByDescending { it.first }.forEach { (index, format) ->
        addInstructionsAtControlFlowLabel(
            index,
            "invoke-static/range { v$format .. v$format }, $SDR->decodeAsSdr($MEDIA_FORMAT)V",
        )
    }
}

@Suppress("unused")
val sdrPlaybackPatch = bytecodePatch(
    name = "Play SDR instead of HDR",
    description = "Plays the normal version of HDR videos, so your screen doesn't suddenly " +
        "jump to full brightness. Starts off. Turn it on in Metra settings > App behavior.",
    default = true,
) {
    category("Playback")
    compatibleWith(*AppCompatibilities.tiktok())
    // Player layers hands each layer the player hangs to SdrPlayback.holdLayer (#575).
    dependsOn(settingsPatch, sharedExtensionPatch, playerLayerPatch)
    execute {
        ForceHdrOffFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow { opcode == Opcode.RETURN }.forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA
                addInstructionsAtControlFlowLabel(index, """
                    invoke-static/range { v$register .. v$register }, $SDR->forceHdrOff(Z)Z
                    move-result v$register
                """)
            }
        }
        // TikTok's own SDR filter only runs while its experiment is on, so the gear lists are
        // filtered here too. Playback quality's hooks on the same setters drop HDR gears first
        // when the switch is on, so the two agree whichever runs first.
        mapOf(
            SimVideoSetBitRateFingerprint to "filterPlayerVideoGears",
            SimVideoUrlModelSetBitRateFingerprint to "filterPlayerUrlModelGears",
        ).forEach { (fingerprint, callback) ->
            fingerprint.method.addInstructions(0, """
                invoke-static/range { p1 .. p1 }, $SDR->$callback(Ljava/util/List;)Ljava/util/List;
                move-result-object p1
            """)
        }
        // An adaptive video's gear list is empty and the engine picks out of the model instead,
        // so each model loses its HDR entries on the way in too.
        adaptiveModelSetters.forEach { fingerprint ->
            val type = fingerprint.method.parameterTypes.single().toString()
            val callback = if (type == "Ljava/util/Map;") "filterModelMap" else "filterModelJson"
            fingerprint.method.addInstructions(0, """
                invoke-static/range { p1 .. p1 }, $SDR->$callback($type)$type
                move-result-object p1
            """)
        }
        // A stream with no HDR mark still decodes HDR (#575), so the decoder is asked for SDR.
        val decoderSetup = if (packageMetadata.versionName in declaredVersions()) DecoderConfigureFingerprint.method
            else DecoderConfigureFingerprint.methodOrNull
        if (decoderSetup == null) {
            println("[Play SDR instead of HDR] The decoder isn't asked for SDR on ${packageMetadata.versionName}: no decoder setup found.")
        } else {
            decoderSetup.askDecodersForSdr()
        }
        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableSdrPlayback()V")
    }
}
