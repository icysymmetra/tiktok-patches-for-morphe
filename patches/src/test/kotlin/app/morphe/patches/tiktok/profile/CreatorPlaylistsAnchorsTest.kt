/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Enable creator playlists answers, held to each declared build (#593).
 *
 * The patch's own rule picks every read of can_exp_playlist. Those reads are the playlist row on
 * your own profile (the playlist service's own-profile check), Add to playlist on the post page
 * and in a video's menu, and Playlists in Creator tools, so answering them is what shows TikTok's
 * playlist screens. The hook goes in after each read's move-result, so nothing may jump onto
 * that spot, and every other method that names the key must not read it some other way.
 */
class CreatorPlaylistsAnchorsTest {
    @Test
    fun `every can_exp_playlist read is found and can take the switch on each build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val loading = classes.flatMap { classDef ->
                classDef.methods.filter { it.loads(CREATOR_PLAYLIST_KEY) }.map { "${classDef.type}->${it.name}" to it }
            }
            val readers = loading.filter { (_, method) -> method.creatorPlaylistReads().isNotEmpty() }
            val names = readers.map { it.first }.toSet()

            assertTrue("$version: Add to playlist isn't a read: $names",
                "$MIX_FEED_SERVICE->$ADD_TO_PLAYLIST" in names)
            assertTrue("$version: Creator tools isn't a read: $names",
                names.any { it.startsWith("$CREATOR_TOOLS->") })
            val service = names.filter { it.startsWith("$MIX_FEED_SERVICE->") }
            assertEquals("$version: playlist service reads $names", 2, service.size)

            // The other read in the playlist service is the check your own profile asks before it
            // fetches your playlists, which is what puts the playlist row on it.
            val ownProfileCheck = service.single { !it.endsWith("->$ADD_TO_PLAYLIST") }.substringAfter("->")
            val profileTab = classes.single { it.type == PROFILE_TAB_HANDLER }
            val asks = profileTab.methods.filter { it.name == "handleMessage" }.flatMap { method ->
                method.implementation?.instructions?.mapNotNull { it.getReference<MethodReference>() }.orEmpty()
            }.filter { it.definingClass == MIX_FEED_SERVICE_API && it.returnType == "Z" && it.parameterTypes.isEmpty() }
            assertTrue("$version: the profile tab asks ${asks.map { it.name }}, not $ownProfileCheck",
                asks.any { it.name == ownProfileCheck })

            for ((name, method) in loading) {
                val reads = method.creatorPlaylistReads()
                if (reads.isEmpty()) {
                    assertFalse("$version: $name names the key and reads TikTok's settings another way",
                        method.callsSettingsManager())
                    continue
                }
                val code = method.implementation!!.instructions.toList()
                val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
                val landings = method.branchLandings()
                val handlers = method.implementation!!.tryBlocks
                    .flatMap { block -> block.exceptionHandlers.map { it.handlerCodeAddress } }.toSet()
                for (moveResult in reads) {
                    assertEquals("$version: $name", Opcode.MOVE_RESULT, code[moveResult].opcode)
                    val hookAt = addresses[moveResult + 1]
                    assertFalse("$version: something jumps past the hook in $name", hookAt in landings)
                    assertFalse("$version: a handler lands on the hook in $name", hookAt in handlers)
                }
            }
        }
    }

    private fun Method.loads(key: String) =
        implementation?.instructions?.any { it.getReference<StringReference>()?.string == key } == true

    private fun Method.callsSettingsManager() =
        implementation?.instructions?.any { it.getReference<MethodReference>()?.definingClass == SETTINGS_MANAGER } == true

    /** Every code address a branch, goto or switch case in the method lands on. */
    private fun Method.branchLandings(): Set<Int> {
        val code = implementation!!.instructions.toList()
        val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
        val byAddress = code.indices.associateBy { addresses[it] }
        val landings = mutableSetOf<Int>()
        for ((index, instruction) in code.withIndex()) {
            if (instruction !is OffsetInstruction || instruction.opcode == Opcode.FILL_ARRAY_DATA) continue
            val target = addresses[index] + instruction.codeOffset
            if (instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH) {
                val payload = byAddress[target]?.let { code[it] } as? SwitchPayload ?: continue
                payload.switchElements.forEach { landings += addresses[index] + it.offset }
            } else {
                landings += target
            }
        }
        return landings
    }

    private companion object {
        const val MIX_FEED_SERVICE = "Lcom/ss/android/ugc/aweme/mix/services/MixFeedService;"
        const val MIX_FEED_SERVICE_API = "Lcom/ss/android/ugc/aweme/mix/services/IMixFeedService;"
        const val ADD_TO_PLAYLIST = "needShowAddOrRemoveButton"
        const val CREATOR_TOOLS = "Lcom/ss/android/ugc/aweme/creatortools/CreatorToolsActivity;"
        const val PROFILE_TAB_HANDLER =
            "Lcom/ss/android/ugc/profile/business/profile/tab/AwemeListFragmentImpl\$1;"
    }
}
