/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.promobanners

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.tiktok.misc.externalbrowser.SparkActivityOnCreateFingerprint
import app.morphe.util.addInstruction
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.findFreeRegister
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val COIN_PURCHASE_PAGES = "Lapp/morphe/extension/tiktok/profile/CoinPurchasePages;"
internal const val RECHARGE_FRAGMENT = "Lcom/bytedance/pipo/ttpay/recharge/RechargeFragment;"

/**
 * The pay SDK's recharge page (#565), the native list of the store's coin packages. TikTok shows
 * it as a full screen or as a sheet (its `ui_type` argument says which), and either way the
 * fragment's view is made here.
 */
internal object RechargeFragmentViewCreatedFingerprint : Fingerprint(
    definingClass = RECHARGE_FRAGMENT,
    name = "onViewCreated",
    returnType = "V",
    parameters = listOf("Landroid/view/View;", "Landroid/os/Bundle;"),
)

/**
 * Where Hide coin purchases (#565) goes: right after SparkActivity's super.onCreate, where the Get
 * Coins web page can still finish before it builds anything, and right after RechargeFragment's
 * super.onViewCreated.
 */
internal class CoinPurchaseHooks(
    val spark: MutableMethod,
    val sparkSuper: Int,
    val recharge: MutableMethod,
    val rechargeSuper: Int,
)

/** The index of the method's call to its own super [name], or a PatchException naming [what]. */
internal fun Method.superCallIndex(name: String, what: String): Int {
    val index = implementation!!.instructions.indexOfFirst {
        (it.opcode == Opcode.INVOKE_SUPER || it.opcode == Opcode.INVOKE_SUPER_RANGE) &&
            it.getReference<MethodReference>()?.name == name
    }
    if (index < 0) throw PatchException("$what no longer calls super.$name")
    return index
}

/** Both hook points, found before either is written. Throws when either has moved. */
internal fun resolveCoinPurchaseHooks(): CoinPurchaseHooks =
    coinPurchaseHooksOf(SparkActivityOnCreateFingerprint.method, RechargeFragmentViewCreatedFingerprint.method)

internal fun coinPurchaseHooksOf(spark: MutableMethod, recharge: MutableMethod): CoinPurchaseHooks {
    val rechargeSuper = recharge.superCallIndex("onViewCreated", "The coin recharge page")
    // The page reads its arguments right after the super call, so nothing has run that a closed
    // page would leave half done.
    if (rechargeSuper != 0) throw PatchException("The coin recharge page now runs code before super.onViewCreated")
    return CoinPurchaseHooks(spark, spark.superCallIndex("onCreate", "SparkActivity"), recharge, rechargeSuper)
}

internal fun CoinPurchaseHooks.install() {
    // Past index 0 a local can be live, so the result goes in a register nothing holds there, as
    // Open external links directly does at the same spot.
    val result = spark.findFreeRegister(sparkSuper + 1)
    spark.addInstructionsWithLabels(
        sparkSuper + 1,
        """
            invoke-static/range {p0 .. p0}, $COIN_PURCHASE_PAGES->closeSparkPage(Landroid/app/Activity;)Z
            move-result v$result
            if-eqz v$result, :coin_purchase_spark_original
            return-void
        """,
        ExternalLabel("coin_purchase_spark_original", spark.getInstruction(sparkSuper + 1)),
    )
    recharge.addInstruction(
        rechargeSuper + 1,
        "invoke-static/range {p0 .. p0}, $COIN_PURCHASE_PAGES->closeRechargePage(Ljava/lang/Object;)V",
    )
}
