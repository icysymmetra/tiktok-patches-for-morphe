/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val ACTIVITY_LOG_PATCH = "Activity status log"

/** The response of TikTok's activity status fetch, a real class name on every declared build. */
internal const val ACTIVITY_STATUS_RESULT = "Lcom/ss/android/ugc/aweme/im/activestatus/api/network/Result;"

/** The response's list of statuses, one per person, a real field name on every declared build. */
internal const val ACTIVITY_STATUSES = "activityStatuses"

internal const val ACTIVITY_LOG_SEEN = "Lapp/morphe/extension/tiktok/inbox/ActivityLog;->seen(Ljava/lang/Object;)V"

/**
 * The indexes of the instructions in this method that read the response's status list into a
 * register. The response's own equals, hashCode and toString read it too, and are left alone.
 * Shared with ActivityLogAnchorsTest, so the test holds the patch's own rule to each declared build.
 */
internal fun Method.activityStatusesReads(): List<Int> {
    if (definingClass == ACTIVITY_STATUS_RESULT) return emptyList()
    return implementation?.instructions?.mapIndexedNotNull { index, instruction ->
        val field = instruction.getReference<FieldReference>()
        if (instruction.opcode == Opcode.IGET_OBJECT && field?.definingClass == ACTIVITY_STATUS_RESULT &&
            field.name == ACTIVITY_STATUSES
        ) index else null
    } ?: emptyList()
}

private object ActivityStatusesReadFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(definingClass = ACTIVITY_STATUS_RESULT, name = ACTIVITY_STATUSES, opcode = Opcode.IGET_OBJECT),
    ),
    custom = { _, classDef -> classDef.type != ACTIVITY_STATUS_RESULT },
)

@Suppress("unused")
val activityStatusLogPatch = bytecodePatch(
    // A literal, not ACTIVITY_LOG_PATCH: the README and default-selection tests find patches by reading it.
    name = "Activity status log",
    description = "Keeps a log of when TikTok showed people in your inbox as active, on this phone " +
        "only, so you can look back at it. TikTok only shows this for people who share their " +
        "activity status with you. Starts off. Turn it on in Metra settings > Inbox.",
    default = true,
) {
    category("Inbox")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        val readers = ActivityStatusesReadFingerprint.matchAllOrNull().orEmpty()
            .map { it.originalClassDef to it.originalMethod }
            .distinctBy { (classDef, method) -> "${classDef.type}->${method.name}${method.parameterTypes}" }
            .filter { (_, method) -> method.activityStatusesReads().isNotEmpty() }
        if (readers.isEmpty()) {
            throw PatchException("$ACTIVITY_LOG_PATCH: nothing reads $ACTIVITY_STATUS_RESULT->$ACTIVITY_STATUSES.")
        }
        // Each place TikTok reads a response's statuses hands the list over; the extension skips
        // a list it has already seen, since the inbox reads one response once per person.
        for ((classDef, method) in readers) {
            val mutable = mutableClassDefBy(classDef).findMutableMethodOf(method)
            for (read in method.activityStatusesReads().asReversed()) {
                val list = (method.implementation!!.instructions.elementAt(read) as TwoRegisterInstruction).registerA
                mutable.addInstruction(read + 1, "invoke-static/range { v$list .. v$list }, $ACTIVITY_LOG_SEEN")
            }
        }

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableActivityLog()V",
        )
    }
}
