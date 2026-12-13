/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.privacy

import app.morphe.util.addInstruction
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch

private const val EXTENSION = "Lapp/morphe/extension/tiktok/privacy/ResourceBatteryGovernor;"
private const val MANAGER = "Landroid/hardware/SensorManager;"
private const val LISTENER_AND_SENSOR = "Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;"

/**
 * The permission certificates TikTok's puzzle check names as it registers and unregisters the
 * motion sensors it reads while it's being solved (#612). 48.1.3 loads the first in three methods
 * (the puzzle dialog's onCreate and its two sensor collectors) and the second in their three
 * counterparts, each right before the call it covers.
 */
internal const val PUZZLE_SENSORS_REGISTER = "bpea-oec_turing_sdk_register_sensor_info"
internal const val PUZZLE_SENSORS_UNREGISTER = "bpea-oec_turing_sdk_unregister_sensor_info"

internal object PuzzleSensorsRegisterFingerprint : Fingerprint(strings = listOf(PUZZLE_SENSORS_REGISTER))
internal object PuzzleSensorsUnregisterFingerprint : Fingerprint(strings = listOf(PUZZLE_SENSORS_UNREGISTER))

/** The call put in front of each load of a puzzle certificate. */
internal fun puzzleSensorHook(call: String) = "invoke-static {}, $EXTENSION->$call()V"

/** Where [method] loads [certificate], first to last. */
internal fun puzzleCertificateLoads(method: Method, certificate: String): List<Int> =
    method.implementation?.instructions?.withIndex()?.filter { (_, instruction) ->
        (instruction.opcode == Opcode.CONST_STRING || instruction.opcode == Opcode.CONST_STRING_JUMBO) &&
            instruction.getReference<StringReference>()?.string == certificate
    }?.map { it.index } ?: emptyList()

/**
 * Puts [call] in front of each load of [certificate] in [method], on the load's own label so a
 * branch to the load runs it too. The last load goes first, so no earlier index moves.
 */
internal fun hookPuzzleSensors(method: MutableMethod, certificate: String, call: String): Int {
    val loads = puzzleCertificateLoads(method, certificate)
    loads.sortedDescending().forEach { index ->
        method.addInstructionsAtControlFlowLabel(index, puzzleSensorHook(call))
    }
    return loads.size
}

@Suppress("unused")
val resourceBatteryGovernorPatch = bytecodePatch(
    name = "Resource and battery governor",
    description = "Stops TikTok reading your phone's motion sensors, which it can use to " +
        "identify your phone, and stops a background speed test that can use a lot of memory. " +
        "Starts off. Turn it on in Metra settings > App behavior.",
) {
    category("Privacy")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableResourceGovernor()V",
        )

        // The plain form and the Handler form are both reached on 46.2.3; the batching form
        // is the other one a build may use.
        val replacements = mapOf(
            "$MANAGER->registerListener(${LISTENER_AND_SENSOR}I)Z" to
                "$EXTENSION->interceptSensorRegistration($MANAGER${LISTENER_AND_SENSOR}I)Z",
            "$MANAGER->registerListener(${LISTENER_AND_SENSOR}ILandroid/os/Handler;)Z" to
                "$EXTENSION->interceptSensorRegistration($MANAGER${LISTENER_AND_SENSOR}ILandroid/os/Handler;)Z",
            "$MANAGER->registerListener(${LISTENER_AND_SENSOR}II)Z" to
                "$EXTENSION->interceptSensorRegistration($MANAGER${LISTENER_AND_SENSOR}II)Z",
        )
        val sites = invokeSitesOf(replacements.keys)
        if (sites.isEmpty()) {
            throw PatchException("Resource and battery governor: no SensorManager.registerListener call site was found.")
        }
        replaceSites(sites, replacements)
        println("[Resource and battery governor] Intercepted ${sites.size} sensor registration sites.")

        // #612: TikTok's puzzle check reads the motion sensors while it's being solved, and one
        // that gets none comes back however often it's solved. Each of its registrations and
        // unregistrations names its permission certificate first, so the extension learns there
        // when the puzzle opens and closes. A build without them keeps the sensor block as is.
        val puzzle = listOf(
            Triple(PuzzleSensorsRegisterFingerprint, PUZZLE_SENSORS_REGISTER, "puzzleSensorsNext"),
            Triple(PuzzleSensorsUnregisterFingerprint, PUZZLE_SENSORS_UNREGISTER, "puzzleSensorsDone"),
        ).sumOf { (fingerprint, certificate, call) ->
            fingerprint.matchAllOrNull().orEmpty().sumOf { hookPuzzleSensors(it.method, certificate, call) }
        }
        println("[Resource and battery governor] Followed the puzzle check's sensors at $puzzle places.")

        // Shared startup owns benchmark reconciliation, including updates omitting this patch.
    }
}
