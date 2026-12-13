/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.update

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.privacy.SelfPackageInfoCacheFingerprint
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Hide Play Store update offer's stock version code rests on (#506), held to each declared
 * build. Every getPackageInfo answer in TikTok's code goes to the extension right after its
 * move-result, and nothing else in the method moves. The self-package lookup still matches the
 * fingerprint Look like the store app answers from, so the two patches apply in either order. And
 * the readers that send the version code out (the security SDK's two bridges, Shop's verification
 * request, crash reports and Cronet's build info) each take their package from a covered method.
 * On 48.1.3 that's six reads in two methods, and every one of those readers calls the first.
 */
class StockVersionCodeAnchorsTest {
    @Test
    fun `every package read takes the stock code and the readers that send it go through one`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }
            var kept = 0
            var covered = 0
            var selfLookups = 0
            val coveredMethods = mutableSetOf<String>()
            for (classDef in classes) {
                for (method in classDef.methods) {
                    val instructions = method.implementation?.instructions?.toList() ?: continue
                    val keptHere = instructions.indices.count { index ->
                        val target = instructions[index].getReference<MethodReference>()
                        target != null && target.name == "getPackageInfo" && target.toString() in PACKAGE_INFO_READS &&
                            instructions.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
                    }
                    if (keptHere == 0) continue
                    kept += keptHere
                    val results = packageInfoResults(method)
                    if (results.isEmpty()) continue
                    val where = "$version: ${signature(classDef, method)}"

                    val mutable = MutableMethod(method)
                    assertEquals("$where: reads covered", results.size, mutable.restoreStockVersionAfterReads())
                    val after = mutable.implementation!!.instructions.toList()
                    val inserted = mutableSetOf<Int>()
                    results.forEachIndexed { n, (resultAt, register) ->
                        // Each earlier read put two instructions in ahead of this one.
                        val at = resultAt + 1 + 2 * n
                        val call = after[at]
                        assertEquals("$where: read $n's call", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                        assertEquals("$where: read $n's call", RESTORE_STOCK_VERSION, call.getReference<MethodReference>().toString())
                        assertEquals("$where: read $n's register", register, (call as RegisterRangeInstruction).startRegister)
                        assertEquals("$where: read $n's register count", 1, call.registerCount)
                        assertEquals("$where: read $n's result", Opcode.MOVE_RESULT_OBJECT, after[at + 1].opcode)
                        assertEquals("$where: read $n's result register", register, (after[at + 1] as OneRegisterInstruction).registerA)
                        inserted += at
                        inserted += at + 1
                    }
                    assertEquals(
                        "$where: the method's own code around the calls",
                        kinds(instructions),
                        kinds(after.filterIndexed { index, _ -> index !in inserted }),
                    )
                    if (SelfPackageInfoCacheFingerprint.takes(method, classDef)) {
                        selfLookups++
                        assertTrue(
                            "$where: Look like the store app no longer finds the self-package lookup once it's covered",
                            SelfPackageInfoCacheFingerprint.takes(mutable, classDef),
                        )
                    }
                    covered += results.size
                    coveredMethods += signature(classDef, method)
                }
            }
            assertTrue("$version: no package read found", covered > 0)
            assertEquals("$version: package reads whose answer TikTok keeps", kept, covered)
            assertEquals("$version: covered self-package lookups", 1, selfLookups)

            // Each reader TikTok sends the code out from reads it off a package a covered method gave.
            val senders = mutableMapOf<String, MutableList<String>>()
            for (classDef in classes) {
                for (method in classDef.methods) {
                    if (!readsVersionCode(method)) continue
                    val sender = SENDERS[classDef.type]
                        ?: SHOP_VERIFY.takeIf { method.parameterTypes.any { it.toString() == BD_TURING_CALLBACK } }
                        ?: continue
                    val calls = method.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>()?.toString() }
                    assertTrue(
                        "$version: ${signature(classDef, method)} ($sender) reads the version code off no covered package read",
                        calls.any { it in coveredMethods },
                    )
                    senders.getOrPut(sender) { mutableListOf() } += signature(classDef, method)
                }
            }
            assertEquals("$version: readers that send the code out", (SENDERS.values + SHOP_VERIFY).toSortedSet(), senders.keys.toSortedSet())
        }
    }

    private fun readsVersionCode(method: Method): Boolean = method.implementation?.instructions?.any { instruction ->
        val field = instruction.getReference<FieldReference>()
        val call = instruction.getReference<MethodReference>()
        (field != null && field.definingClass == PACKAGE_INFO && field.name == "versionCode") ||
            (call != null && call.definingClass == PACKAGE_INFO && call.name == "getLongVersionCode")
    } == true

    /** Opcodes as the method means them: a goto the longer code widened is still a goto, and alignment nops aren't code. */
    private fun kinds(instructions: List<Instruction>) = instructions.filter { it.opcode != Opcode.NOP }.map {
        when (it.opcode) {
            Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
            else -> it.opcode
        }
    }

    private fun signature(classDef: ClassDef, method: Method) =
        "${classDef.type}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

    private companion object {
        const val PACKAGE_INFO = "Landroid/content/pm/PackageInfo;"
        const val BD_TURING_CALLBACK = "Lcom/tts/oecverify/BdTuringCallback;"
        const val SHOP_VERIFY = "Shop's oecverify request"

        /** The readers with names that hold across builds, by what they send the code out in. */
        val SENDERS = mapOf(
            "Lms/bd/o/t0;" to "the security SDK's bridge",
            "Lcs/bd/o/y;" to "the security SDK's second bridge",
            "Lcom/bytedance/crash/general/AppInfo;" to "crash reports",
            "Lcom/ttnet/org/chromium/base/BuildInfo;" to "Cronet's build info",
        )
    }
}
