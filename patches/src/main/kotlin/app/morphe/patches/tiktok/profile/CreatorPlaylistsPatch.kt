/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val PLAYLISTS_PATCH = "Enable creator playlists"

/** The server setting TikTok gives creator playlists by: 1 for an account in the rollout. */
internal const val CREATOR_PLAYLIST_KEY = "can_exp_playlist"

/** TikTok's typed read of a server setting, (key, fallback) -> int. A real name on every declared build. */
internal const val SETTINGS_MANAGER = "Lcom/bytedance/ies/abmock/SettingsManager;"

internal const val CREATOR_PLAYLISTS_PERMISSION =
    "Lapp/morphe/extension/tiktok/profile/CreatorPlaylists;->permission(I)I"

/**
 * The indexes of the move-results that take [CREATOR_PLAYLIST_KEY]'s value in this method: the
 * key loaded into a register, a static `(String, int) -> int` read on [SETTINGS_MANAGER] that
 * hands that register over as the key, and a move-result straight after. The registry that lists
 * the key with its defaults and the static key list load the string without reading it, so they
 * have none. Shared with CreatorPlaylistsAnchorsTest, so the test holds the patch's own rule to
 * each declared build.
 */
internal fun Method.creatorPlaylistReads(): List<Int> {
    val instructions = implementation?.instructions?.toList() ?: return emptyList()
    val reads = mutableListOf<Int>()
    for ((index, instruction) in instructions.withIndex()) {
        if (instruction.getReference<StringReference>()?.string != CREATOR_PLAYLIST_KEY) continue
        val keyRegister = (instruction as OneRegisterInstruction).registerA
        val read = (index + 1 until instructions.size).firstOrNull {
            val opcode = instructions[it].opcode
            opcode == Opcode.INVOKE_STATIC || opcode == Opcode.INVOKE_STATIC_RANGE
        } ?: continue
        val call = instructions[read].getReference<MethodReference>() ?: continue
        if (call.definingClass != SETTINGS_MANAGER || call.returnType != "I") continue
        if (call.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/String;", "I")) continue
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

/** The methods loading the key, through the patcher's string index. */
private object CreatorPlaylistKeyFingerprint : Fingerprint(
    strings = listOf(CREATOR_PLAYLIST_KEY),
)

@Suppress("unused")
val enableCreatorPlaylistsPatch = bytecodePatch(
    // A literal, not PLAYLISTS_PATCH: the README and default-selection tests find patches by reading it.
    name = "Enable creator playlists",
    description = "Lets you turn on TikTok's own playlists, so you can group your videos into " +
        "playlists on your profile, for accounts TikTok hasn't offered them to yet. TikTok's servers " +
        "may still refuse to save one. Starts off. Turn it on in Metra settings > App.",
    default = true,
) {
    category("Interaction")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        val readers = CreatorPlaylistKeyFingerprint.matchAllOrNull().orEmpty()
            .map { it.originalClassDef to it.originalMethod }
            .distinctBy { (classDef, method) -> "${classDef.type}->${method.name}${method.parameterTypes}" }
            .filter { (_, method) -> method.creatorPlaylistReads().isNotEmpty() }
        if (readers.isEmpty()) {
            throw PatchException(
                "$PLAYLISTS_PATCH: no method reads $CREATOR_PLAYLIST_KEY through $SETTINGS_MANAGER into a move-result.",
            )
        }
        // The profile's playlist row, Add to playlist and Creator tools each read the value for
        // themselves, so every read gets the switch's answer.
        for ((classDef, method) in readers) {
            val mutable = mutableClassDefBy(classDef).findMutableMethodOf(method)
            for (moveResult in method.creatorPlaylistReads().asReversed()) {
                val value = (method.implementation!!.instructions.elementAt(moveResult) as OneRegisterInstruction).registerA
                mutable.addInstructions(
                    moveResult + 1,
                    """
                        invoke-static/range { v$value .. v$value }, $CREATOR_PLAYLISTS_PERMISSION
                        move-result v$value
                    """,
                )
            }
        }

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableCreatorPlaylists()V",
        )
    }
}
