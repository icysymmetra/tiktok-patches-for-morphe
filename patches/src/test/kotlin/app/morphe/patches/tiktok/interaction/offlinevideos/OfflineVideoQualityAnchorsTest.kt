/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.offlinevideos

import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Best quality for Offline videos (#563), held to each declared build: the offline download's two
 * gear trims and the offline page's five are found, they are every gear trim the app has, so no
 * offline read is left asking for TikTok's pick, and each one becomes the extension's call with
 * TikTok's count and list, the aweme and its video, the rest of its method untouched.
 */
class OfflineVideoQualityAnchorsTest {
    @Test
    fun `each declared build has the seven offline gear trims, and all seven go through the extension`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val downloads = mutableListOf<Method>()
            val stashes = mutableListOf<Method>()
            val pageMethods = mutableListOf<Method>()
            val everyTrim = mutableMapOf<String, Int>()
            walk(apk) { classDef, method ->
                if (OfflineCacheVideosFingerprint.takes(method, classDef)) downloads += method
                if (OfflineHeadStashFingerprint.takes(method, classDef)) stashes += method
                if (classDef.type == OFFLINE_LIST_VM) pageMethods += method
                // Only a method that both trims a list and sets a video's gears can hold one.
                if (method.calls("setBitRate")) {
                    val trims = gearTrims(method)
                    if (trims.isNotEmpty()) everyTrim[name(method)] = trims.size
                }
            }
            assertEquals("$version: downloads ${downloads.map(::name)}", 1, downloads.size)
            assertEquals("$version: stashes ${stashes.map(::name)}", 1, stashes.size)

            val found = offlineGearTrims(downloads.single(), pageMethods + stashes.single(), "Custom offline videos limit")
            val sites = listOf(found.download to found.downloadTrims) + found.pages
            assertEquals(
                "$version: a gear trim the patch doesn't take would leave an offline read on TikTok's pick",
                everyTrim,
                sites.associate { (method, trims) -> name(method) to trims.size },
            )
            assertEquals("$version: page methods ${found.pages.map { name(it.first) }}", 5, found.pages.size)

            for ((method, trims) in sites) {
                val target = if (method === found.download) OFFLINE_DOWNLOAD_GEARS else OFFLINE_PAGE_GEARS
                val before = method.implementation!!.instructions.toList()
                val after = MutableMethod(method).apply { retargetGearTrims(trims, target) }
                    .implementation!!.instructions.toList()
                assertEquals("$version: ${name(method)} changed length", before.size, after.size)
                val trimmed = trims.associateBy { it.index }
                for (index in before.indices) {
                    val trim = trimmed[index]
                    if (trim == null) {
                        assertEquals("$version: ${name(method)} @$index changed", before[index].opcode, after[index].opcode)
                        assertEquals(
                            "$version: ${name(method)} @$index changed",
                            before[index].getReference<MethodReference>()?.toString(),
                            after[index].getReference<MethodReference>()?.toString(),
                        )
                        continue
                    }
                    val original = before[index] as FiveRegisterInstruction
                    assertEquals("$version: ${name(method)} @$index", listOf(trim.count, trim.list),
                        listOf(original.registerC, original.registerD))
                    val call = after[index] as FiveRegisterInstruction
                    assertEquals(Opcode.INVOKE_STATIC, after[index].opcode)
                    assertEquals("$version: ${name(method)} @$index", target, smali(after[index].getReference<MethodReference>()!!))
                    assertEquals(
                        "$version: ${name(method)} @$index hands the wrong registers",
                        trim.registers,
                        listOf(call.registerC, call.registerD, call.registerE, call.registerF).take(call.registerCount),
                    )
                    // The aweme is the one whose video is trimmed, and the video is the one set back.
                    val setBack = before[index + 2] as FiveRegisterInstruction
                    assertEquals(trim.video, setBack.registerC)
                    assertTrue(trim.registers.all { it <= 15 })
                }
            }
        }
    }

    @Test
    fun `both trim shapes are found, with the registers the extension is handed`() {
        // The download's second loop: the count put in a register right before the trim.
        val here = trims(TRIM)
        assertEquals(1, here.size)
        with(here.single()) {
            assertEquals(listOf(6, 4, 0, 2, 1), listOf(index, count, list, aweme, video))
            assertEquals(TAKE_LAST, smali(takeLast))
        }
        // The page's reads: the count set long before, and no null check.
        val earlier = trims(
            """
                const/4 v4, 0x1
                invoke-virtual {v2}, $GET_VIDEO
                move-result-object v1
                invoke-virtual {v1}, $GET_GEARS
                move-result-object v0
                invoke-static {v4, v0}, $TAKE_LAST
                move-result-object v0
                invoke-virtual {v1, v0}, $SET_GEARS
                return-void
            """,
        )
        assertEquals(listOf(5), earlier.map { it.index })

        val patched = method(TRIM).apply { retargetGearTrims(here, OFFLINE_PAGE_GEARS) }
        val call = patched.implementation!!.instructions.elementAt(6)
        assertEquals(OFFLINE_PAGE_GEARS, smali(call.getReference<MethodReference>()!!))
        val registers = call as FiveRegisterInstruction
        assertEquals(listOf(4, 0, 2, 1), listOf(registers.registerC, registers.registerD, registers.registerE, registers.registerF))
    }

    @Test
    fun `a trim whose aweme is written over, whose run is branched into, or whose list goes elsewhere is refused`() {
        val overwritten = TRIM.replace("move-result-object v0\n                const/4", "move-result-object v2\n                const/4")
            .replace("invoke-static {v4, v0}", "invoke-static {v4, v2}")
        assertTrue("the gears went into the aweme's register", trims(overwritten).isEmpty())

        val branched = "if-eqz v3, :inside\n" + TRIM.replace(
            "invoke-virtual {v1}, $GET_GEARS",
            ":inside\n                invoke-virtual {v1}, $GET_GEARS",
        )
        assertTrue("a branch lands between the aweme's getVideo and the trim", trims(branched).isEmpty())

        val elsewhere = TRIM.replace("invoke-virtual {v1, v0}, $SET_GEARS", "invoke-virtual {v3, v0}, $SET_GEARS")
        assertTrue("the trimmed list went to another video", trims(elsewhere).isEmpty())

        val notTheGears = TRIM.replace("invoke-virtual {v1}, $GET_GEARS", "invoke-virtual {v1}, $OTHER_LIST")
        assertTrue("the list wasn't the video's gears", trims(notTheGears).isEmpty())
    }

    @Test
    fun `the patch takes all seven trims or none`() {
        val one = method(TRIM)
        val error = assertThrows(PatchException::class.java) { offlineGearTrims(one, listOf(one), "Custom offline videos limit") }
        assertTrue(error.message, error.message!!.contains("expected 2 gear trims"))
    }

    private fun trims(smali: String) = gearTrims(method(smali))

    private fun method(smali: String) = MutableMethod(
        ImmutableMethod(
            "Lfixture/Offline;", "trim", emptyList<ImmutableMethodParameter>(), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(5, emptyList(), null, null),
        ),
    ).apply { addInstructionsWithLabels(0, smali) }

    private companion object {
        const val GET_VIDEO = "$OFFLINE_AWEME->getVideo()$OFFLINE_VIDEO"
        const val GET_GEARS = "$OFFLINE_VIDEO->getBitRate()Ljava/util/List;"
        const val OTHER_LIST = "$OFFLINE_VIDEO->getBitRateAudio()Ljava/util/List;"
        const val SET_GEARS = "$OFFLINE_VIDEO->setBitRate(Ljava/util/List;)V"
        const val TAKE_LAST = "Lfixture/Kt;->takeLast(ILjava/util/List;)Ljava/util/List;"

        /** cacheVideos' second loop on 48.1.3, by shape. */
        const val TRIM = """
                invoke-virtual {v2}, $GET_VIDEO
                move-result-object v1
                if-eqz v1, :skip
                invoke-virtual {v1}, $GET_GEARS
                move-result-object v0
                const/4 v4, 0x1
                invoke-static {v4, v0}, $TAKE_LAST
                move-result-object v0
                invoke-virtual {v1, v0}, $SET_GEARS
                :skip
                return-void
            """
    }

    private fun Method.calls(name: String) = implementation?.instructions?.any {
        it.getReference<MethodReference>()?.let { reference ->
            reference.definingClass == OFFLINE_VIDEO && reference.name == name
        } == true
    } == true

    private fun name(method: Method) =
        "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

    private fun smali(reference: MethodReference) =
        "${reference.definingClass}->${reference.name}(${reference.parameterTypes.joinToString("")})${reference.returnType}"

    /** Every method of one build, walked once and never held (the dex has millions). */
    private fun walk(apk: File, visit: (ClassDef, Method) -> Unit) {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                for (method in classDef.methods) visit(classDef, method)
            }
        }
    }
}
