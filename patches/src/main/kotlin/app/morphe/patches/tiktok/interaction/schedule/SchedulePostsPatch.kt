/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.schedule

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/**
 * The server setting the post page's schedule check reads for an account that isn't a shop
 * creator. TikTok's default is no, so most accounts never see the Schedule row.
 */
internal const val NON_SHOP_SCHEDULE_KEY = "non_ec_creator_sv_should_enable_schedule_post"

/** The shop creator's own schedule setting, read by the same check and never touched. */
internal const val SHOP_SCHEDULE_KEY = "ec_sv_should_enable_schedule_post"

/** TikTok's typed read of a server setting, (key, fallback) -> boolean. A real name on every declared build. */
internal const val SCHEDULE_SETTINGS_MANAGER = "Lcom/bytedance/ies/abmock/SettingsManager;"

internal const val SCHEDULE_OFFER = "Lapp/morphe/extension/tiktok/upload/ScheduledPosts;->offer(I)Z"

/**
 * The post page's schedule check: a static ()Z that, for a shop creator, answers
 * [SHOP_SCHEDULE_KEY] and otherwise [NON_SHOP_SCHEDULE_KEY]. The Schedule row on the post page
 * is VISIBLE when it says yes and GONE when it says no, and the schedule component asks it again
 * before taking a preset schedule time.
 */
internal object ScheduleOfferFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    strings = listOf(NON_SHOP_SCHEDULE_KEY),
)

/**
 * The indexes of the move-results that take [key]'s value in this method: the key loaded into a
 * register, the next static call a `(String, boolean) -> boolean` read on
 * [SCHEDULE_SETTINGS_MANAGER] handing that register over as the key, and a move-result straight
 * after. Shared with SchedulePostsAnchorsTest, so the test holds the patch's own rule to each
 * declared build.
 */
internal fun Method.scheduleReads(key: String): List<Int> {
    val instructions = implementation?.instructions?.toList() ?: return emptyList()
    val reads = mutableListOf<Int>()
    for ((index, instruction) in instructions.withIndex()) {
        if (instruction.getReference<StringReference>()?.string != key) continue
        val keyRegister = (instruction as OneRegisterInstruction).registerA
        val read = (index + 1 until instructions.size).firstOrNull {
            val opcode = instructions[it].opcode
            opcode == Opcode.INVOKE_STATIC || opcode == Opcode.INVOKE_STATIC_RANGE
        } ?: continue
        val call = instructions[read].getReference<MethodReference>() ?: continue
        if (call.definingClass != SCHEDULE_SETTINGS_MANAGER || call.returnType != "Z") continue
        if (call.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/String;", "Z")) continue
        if (instructions[read].firstRegister() != keyRegister) continue
        if (instructions.getOrNull(read + 1)?.opcode != Opcode.MOVE_RESULT) continue
        reads += read + 1
    }
    return reads
}

/** The first register an invoke hands over: C for the 35c form, the range's start for 3rc. */
private fun Instruction.firstRegister(): Int? = when (this) {
    is FiveRegisterInstruction -> registerC
    is RegisterRangeInstruction -> startRegister
    else -> null
}

@Suppress("unused")
val schedulePostsPatch = bytecodePatch(
    name = "Schedule posts",
    description = "Shows TikTok's own Schedule option on the post page for accounts TikTok hasn't " +
        "offered it to, so you can pick a date and time for a post. TikTok's servers still decide " +
        "whether a scheduled post goes up. Starts off. Turn it on in Metra settings > App.",
) {
    category("Interaction")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        // Everything is found and checked before the first write: the patcher doesn't take a
        // failed patch's writes back out.
        val check = ScheduleOfferFingerprint.method
        val reads = check.scheduleReads(NON_SHOP_SCHEDULE_KEY)
        if (reads.size != 1) {
            throw PatchException(
                "Schedule posts: ${check.definingClass}->${check.name} no longer reads " +
                    "$NON_SHOP_SCHEDULE_KEY exactly once through $SCHEDULE_SETTINGS_MANAGER " +
                    "(found ${reads.size}).",
            )
        }

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableSchedulePosts()V",
        )
        // Only the non-shop read: a shop creator's answer stays TikTok's.
        val moveResult = reads.single()
        val value = (check.implementation!!.instructions.elementAt(moveResult) as OneRegisterInstruction).registerA
        check.addInstructions(
            moveResult + 1,
            """
                invoke-static/range { v$value .. v$value }, $SCHEDULE_OFFER
                move-result v$value
            """,
        )
    }
}
