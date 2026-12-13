/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.promobanners

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.externalbrowser.SparkActivityOnCreateFingerprint
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Hide coin purchases (#565) hooks, held to each declared build: SparkActivity's onCreate,
 * which the Get Coins web page opens in, and the pay SDK's recharge page, each taken once, with the
 * guard landing right after their super calls and the original code following it untouched.
 */
class CoinPurchasePagesAnchorsTest {
    @Test
    fun `the spark page and the recharge page each take one guard after their super call`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val sparks = mutableListOf<Method>()
            val recharges = mutableListOf<Method>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (SparkActivityOnCreateFingerprint.takes(method, classDef)) sparks += method
                        if (RechargeFragmentViewCreatedFingerprint.takes(method, classDef)) recharges += method
                    }
                }
            }
            assertEquals("$version: SparkActivity.onCreate", 1, sparks.size)
            assertEquals("$version: RechargeFragment.onViewCreated", 1, recharges.size)

            val sparkBefore = sparks.single().implementation!!.instructions.toList()
            val rechargeBefore = recharges.single().implementation!!.instructions.toList()
            val hooks = coinPurchaseHooksOf(MutableMethod(sparks.single()), MutableMethod(recharges.single()))
            assertEquals("$version: the recharge page's super call", 0, hooks.rechargeSuper)
            hooks.install()

            val spark = hooks.spark.implementation!!.instructions.toList()
            val at = hooks.sparkSuper + 1
            assertEquals(
                "$version: the spark guard",
                listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                spark.subList(at, at + 4).map { it.opcode },
            )
            val sparkCall = spark[at].getReference<MethodReference>()!!
            assertEquals(COIN_PURCHASE_PAGES, sparkCall.definingClass)
            assertEquals("closeSparkPage", sparkCall.name)
            assertEquals(
                "$version: the spark page's own code after the guard",
                sparkBefore.map { it.opcode },
                spark.subList(0, at).map { it.opcode } + spark.drop(at + 4).map { it.opcode },
            )

            val recharge = hooks.recharge.implementation!!.instructions.toList()
            assertTrue("$version: super first", recharge[0].opcode.let { it == Opcode.INVOKE_SUPER || it == Opcode.INVOKE_SUPER_RANGE })
            val rechargeCall = recharge[1].getReference<MethodReference>()!!
            assertEquals(COIN_PURCHASE_PAGES, rechargeCall.definingClass)
            assertEquals("closeRechargePage", rechargeCall.name)
            assertEquals(
                "$version: the recharge page's own code after the guard",
                rechargeBefore.map { it.opcode },
                listOf(recharge[0].opcode) + recharge.drop(2).map { it.opcode },
            )
        }
    }
}
