/*
 * Forked from:
 * https://github.com/hxreborn/hxreborn-tiktok-patches/blob/56a335ce780de6da2d03d2b6dd8b00b98f22e26c/patches/src/main/kotlin/app/morphe/patches/tiktok/misc/telemetry/DisableTelemetryPatch.kt
 * (GPL-3.0, a fork of tiktok-patches-for-morphe). Its header cites a ReVanced path that never
 * held this file.
 * Npth task coverage adapted from kveld9/kveld-morphe-patches at
 * fcb1768620b8f98a6dd31e801074589ce9a63356 (GPL-3.0):
 * https://github.com/kveld9/kveld-morphe-patches/tree/fcb1768620b8f98a6dd31e801074589ce9a63356
 */
package app.morphe.patches.tiktok.misc.telemetry

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.Fingerprint
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.cloneMutable
import app.morphe.util.cloneMutableAndPreserveParameters
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import app.morphe.util.numberOfParameterRegistersLogical
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val EXTENSION_CLASS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/telemetry/DisableTelemetryPatch;"
private const val BD_LOCATION_CONFIG_DESCRIPTOR = "Lcom/bytedance/bdlocation/client/BDLocationConfig;"

private fun Method.returnEarlyIfTelemetryDisabled(disabledInstructions: (register: Int) -> String) {
    val scratchRegister = implementation?.registerCount
        ?: throw PatchException("Cannot guard a method without an implementation: $this")
    val guardIndex = numberOfParameterRegistersLogical

    val guardedMethod = if (numberOfParameterRegisters == 0) {
        cloneMutable(additionalRegisters = 1).also { clonedMethod ->
            mutableClassDefBy(definingClass).methods.apply {
                remove(this@returnEarlyIfTelemetryDisabled)
                add(clonedMethod)
            }
        }
    } else {
        // Keep the original parameters intact when the guard uses a shifted parameter register
        cloneMutableAndPreserveParameters()
    }

    guardedMethod.addInstructionsWithLabels(
        guardIndex,
        """
            invoke-static {}, $EXTENSION_CLASS_DESCRIPTOR->isTelemetryDisabled()Z
            move-result v$scratchRegister
            if-eqz v$scratchRegister, :morphe_telemetry_enabled
            ${disabledInstructions(scratchRegister)}
        """,
        ExternalLabel(
            "morphe_telemetry_enabled",
            guardedMethod.getInstruction(guardIndex),
        ),
    )
}

@Suppress("unused")
val disableTelemetryPatch = bytecodePatch(
    name = "Disable telemetry",
    description = "Stops TikTok sending usage statistics and crash reports to TikTok and the " +
        "tracking services it uses, so less of what you do in the app leaves your phone. Starts " +
        "off. Turn it on in Metra settings > Privacy. TikTok can see this one.",
) {
    category("Privacy")
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableDisableTelemetry()V",
        )

        listOf(
            AppLogOnEventFingerprint,
            AppLogOnEventV3StringFingerprint,
            AppLogOnEventV3JsonFingerprint,
            AppLogOnEventV3BundleFingerprint,
            AppLogOnMiscEventFingerprint,
            AppLogFlushFingerprint,
            AppLogFlushAsyncFingerprint,
            AppLogOnActivityPauseFingerprint,
        ).forEach { fingerprint ->
            fingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }
        }

        InitAppsFlyerRunFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }

        // AppsFlyer declares its API methods as abstract, so patch the singleton's concrete overrides.
        val appsFlyerImplementationClass = AppsFlyerGetInstanceFingerprint.method.implementation
            ?.instructions
            ?.firstNotNullOfOrNull { instruction -> instruction.getReference<MethodReference>() }
            ?.definingClass
            ?: throw PatchException("Could not resolve the AppsFlyer implementation class")
        val appsFlyerClass = mutableClassDefBy(appsFlyerImplementationClass)

        listOf(
            AppsFlyerLogEventFingerprint,
            AppsFlyerLogLocationFingerprint,
        ).forEach { fingerprint ->
            appsFlyerClass.findMutableMethodOf(fingerprint.originalMethod)
                .returnEarlyIfTelemetryDisabled { "return-void" }
        }

        // This SDK is not bundled in the global APK, but some package variants may include it.
        BDLocationSetUploadFingerprint.methodOrNull?.returnEarlyIfTelemetryDisabled { register ->
            """
                const/16 v$register, 0x0
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sIsUpload:Z
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sIsUploadGPS:Z
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sIsUploadLocation:Z
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sIsUploadBaseSite:Z
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sIsUploadWIFI:Z
                sput-boolean v$register, $BD_LOCATION_CONFIG_DESCRIPTOR->sUploadMccAndSystemRegionInfo:Z
                return-void
            """
        }

        listOf(
            BDLocationIsUploadFingerprint,
            BDLocationIsUploadGPSFingerprint,
            BDLocationIsUploadLocationFingerprint,
        ).forEach { fingerprint ->
            fingerprint.methodOrNull?.returnEarlyIfTelemetryDisabled { register ->
                """
                    const/16 v$register, 0x0
                    return v$register
                """
            }
        }

        FirebaseSetCurrentScreenFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }
        MonitorCrashReportCustomErrFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }
        MonitorCrashReportEventFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }
        NpthCoreInitTaskFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }
        NpthSecondInitTaskFingerprint.method.returnEarlyIfTelemetryDisabled { "return-void" }

        TELEMETRY_SEND_GUARDS.forEach { guard ->
            guard.fingerprint.method.returnEarlyIfTelemetryDisabled(guard.answer)
        }

        // Orbu's log upload (#379). It answers Unit when it's done, and both callers only compare
        // the answer with the suspended marker, so handing Unit back drops the batch quietly.
        OrbuLogSendFingerprint.methodOrNull?.let { send ->
            val unit = orbuUnitField(send)
                ?: throw PatchException("Orbu's log send no longer ends with Unit: $send")
            send.returnEarlyIfTelemetryDisabled { register ->
                """
                    sget-object v$register, $unit
                    return-object v$register
                """
            }
        }

        // The DNS resolver lookups (#379), each answered by the phone itself with the switch on.
        ResolverLookupFingerprint.matchAllOrNull().orEmpty().forEach { match ->
            match.method.redirectResolverLookups()
        }

        // Orbu's sampling and challenge uploads (#379) post to the same proxy.telemetry host as
        // its log upload. Every base URL a request is built on comes from a server type's default
        // or a server config, so both point the telemetry host at the phone with the switch on.
        OrbuServerTypeBaseUrlFingerprint.methodOrNull?.let { getter ->
            getter.implementation!!.instructions.withIndex()
                .filter { it.value.opcode == Opcode.RETURN_OBJECT }
                .map { it.index }
                .reversed()
                .forEach { index ->
                    val register = getter.getInstruction<OneRegisterInstruction>(index).registerA
                    getter.addInstructions(
                        index,
                        """
                            invoke-static { v$register }, $EXTENSION_CLASS_DESCRIPTOR->orbuBaseUrl(Ljava/lang/String;)Ljava/lang/String;
                            move-result-object v$register
                        """,
                    )
                }
        }
        OrbuServerConfigInitFingerprint.methodOrNull?.addInstructions(
            0,
            """
                invoke-static { p2 }, $EXTENSION_CLASS_DESCRIPTOR->orbuBaseUrl(Ljava/lang/String;)Ljava/lang/String;
                move-result-object p2
            """,
        )
    }
}

/** The field the method reads its Unit answer from. Its name differs per build. */
internal fun orbuUnitField(method: Method): String? = method.implementation?.instructions
    ?.firstNotNullOfOrNull { instruction ->
        instruction.getReference<FieldReference>()
            ?.takeIf { it.definingClass == "Lkotlin/Unit;" && it.type == "Lkotlin/Unit;" }
    }?.let { "${it.definingClass}->${it.name}:${it.type}" }

/** Puts the extension's host choice between each load of the name and TikTok's lookup. */
internal fun MutableMethod.redirectResolverLookups() {
    implementation!!.instructions.withIndex()
        .filter { it.value.getReference<StringReference>()?.string == RESOLVER_LOOKUP_HOST }
        .map { it.index }
        .reversed()
        .forEach { load ->
            val register = getInstruction<OneRegisterInstruction>(load).registerA
            addInstructions(
                load + 1,
                """
                    invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS_DESCRIPTOR->resolverLookupHost(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$register
                """,
            )
        }
}

/** What a guarded send answers with the switch on, in place of its request. */
internal class TelemetrySendGuard(val fingerprint: Fingerprint, val answer: (register: Int) -> String)

/** The status the AppLog pack send answers with, which both of its callers read as sent. */
internal const val PACK_SENT_STATUS = 200

/** What the install SDK's activation helper answers with: true, the job's success. */
internal const val ACTIVE_CHECK_PASSED = 1

/**
 * The sends that still reached the log hosts with every entry point above guarded (10 requests,
 * 134 KB over 20 videos on the S22 with the switch on), each answered the way its caller reads
 * success so nothing is kept to retry or send later.
 */
internal val TELEMETRY_SEND_GUARDS = listOf(
    // The AppLog packs: the session's launch and terminate events, and events fed through entry
    // points the facade does not route. The worker takes a 200 as delivered and clears the pack.
    TelemetrySendGuard(AppLogSendPackFingerprint) { register ->
        """
            const/16 v$register, $PACK_SENT_STATUS
            return v$register
        """
    },
    // The forward mirrors. The forward worker deletes its rows and then posts them through the
    // SDK's network client rather than the pack send, so a pair of forward requests (26 KB on the
    // S22) outlived the guard above. Returning before the post leaves nothing behind.
    TelemetrySendGuard(AppLogForwardSendFingerprint) { "return-void" },
    // The install SDK's activation check: a fetch of the log host's app_alert_check path once a
    // start, with the advertising id, carrier, SIM region and time zone in the query. The job only
    // reads the reply for the word success, so the helper answers success without the fetch.
    // Device registration is a different job and is not touched.
    TelemetrySendGuard(InstallActiveCheckFingerprint) { register ->
        """
            const/4 v$register, $ACTIVE_CHECK_PASSED
            return v$register
        """
    },
    // The priority uploader posts events ahead of the pack queue through the network client too.
    // None went out on the S22, but a priority config stored before the switch went on could
    // still turn it on, and the pack send's guard means no newer config arrives to turn it off.
    TelemetrySendGuard(AppLogPrioritySendFingerprint) { register ->
        """
            invoke-static {}, $EXTENSION_CLASS_DESCRIPTOR->deliveredPriorityResponse()Ljava/lang/Object;
            move-result-object v$register
            check-cast v$register, Lcom/bytedance/applog/priority/PriorityHttpResponse;
            return-object v$register
        """
    },
)
