/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.misc.update

import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.diagnostics.BUILD_DETAILS_ASSET
import app.morphe.patches.tiktok.misc.diagnostics.BuildChoice
import app.morphe.patches.tiktok.misc.diagnostics.BuildDetails
import app.morphe.patches.tiktok.misc.diagnostics.buildChoicePatch
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.privacy.invokeSitesOf
import app.morphe.util.addInstructions
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.releaseResourceTable
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.w3c.dom.Document
import org.w3c.dom.Node

private const val MAX_VERSION_CODE = Int.MAX_VALUE

internal const val STOCK_VERSION_EXTENSION = "Lapp/morphe/extension/tiktok/misc/StockVersionCode;"
private const val PACKAGE_MANAGER = "Landroid/content/pm/PackageManager;"
private const val PACKAGE_INFO = "Landroid/content/pm/PackageInfo;"
private const val PACKAGE_INFO_FLAGS = "Landroid/content/pm/PackageManager\$PackageInfoFlags;"
private const val VERSIONED_PACKAGE = "Landroid/content/pm/VersionedPackage;"

/** The extension method each PackageInfo read hands its answer to. */
internal const val RESTORE_STOCK_VERSION = "$STOCK_VERSION_EXTENSION->restore($PACKAGE_INFO)$PACKAGE_INFO"

/**
 * Every PackageManager call that answers with one package's PackageInfo. TikTok 48.1.3 makes the
 * first two only: five in its cached self-package lookup and one in its Android 13 privacy proxy,
 * and every other read of a package in its code goes through one of those two methods.
 */
internal val PACKAGE_INFO_READS = setOf(
    "$PACKAGE_MANAGER->getPackageInfo(Ljava/lang/String;I)$PACKAGE_INFO",
    "$PACKAGE_MANAGER->getPackageInfo(Ljava/lang/String;$PACKAGE_INFO_FLAGS)$PACKAGE_INFO",
    "$PACKAGE_MANAGER->getPackageInfo(${VERSIONED_PACKAGE}I)$PACKAGE_INFO",
    "$PACKAGE_MANAGER->getPackageInfo($VERSIONED_PACKAGE$PACKAGE_INFO_FLAGS)$PACKAGE_INFO",
)

@Suppress("unused")
val hidePlayStoreUpdatePatch = patch(
    name = "Hide Play Store update offer",
    description = "Stops the Play Store offering to swap the patched TikTok for the store " +
        "version. The catch: a build with a lower version number won't install over it, and " +
        "uninstalling to go back can erase TikTok's data on your phone.",
    default = false,
) {
    category("Performance")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(buildChoicePatch(BuildChoice.VERSION_CODE), sharedExtensionPatch)

    execute {
        val stockVersionCode = document("AndroidManifest.xml").use { xml ->
            val versionCode = versionCodeOf(xml)
            if (AppCompatibilities.TIKTOK_VERSION_CODES.none { it.toString() == versionCode.nodeValue }) {
                throw PatchException("Unexpected TikTok version code ${versionCode.nodeValue}; refusing to change it")
            }
            versionCode.nodeValue.toInt()
        }
        // TikTok's own reads of its package keep the code read above, and only then is the
        // manifest raised: a run that fails here leaves the manifest alone rather than installing
        // a raised code TikTok's servers see (#506).
        keepStockVersionInProcess(stockVersionCode)
        document("AndroidManifest.xml").use { xml -> versionCodeOf(xml).nodeValue = MAX_VERSION_CODE.toString() }
        document("AndroidManifest.xml").use { xml ->
            check(versionCodeOf(xml).nodeValue == MAX_VERSION_CODE.toString()) { "Raised TikTok version code was not saved" }
        }
        BuildDetails.raisedVersionCode(resourceFile(BUILD_DETAILS_ASSET))
        releaseResourceTable()
    }
}

/** The manifest's android:versionCode attribute. */
private fun versionCodeOf(xml: Document): Node {
    val attributes = xml.documentElement.attributes
    return (0 until attributes.length)
        .map { attributes.item(it) }
        .singleOrNull { it.nodeName.substringAfterLast(':') == "versionCode" }
        ?: throw PatchException("TikTok manifest has no version code")
}

/**
 * The raised code is for the Play Store, which reads the installed package. TikTok reads it too
 * and sends it out: the security SDK's bridge hands it to the SDK's native side, TikTok Shop's
 * verification request sends it as manifest_version_code, and crash reports and Cronet's build
 * info carry it. Shop shows ERROR LOADING for a version no TikTok ever had (#506). Every
 * PackageInfo read in TikTok's code hands its answer to the extension, which gives TikTok's own
 * package back with [stockVersionCode], the code this run read from the manifest.
 */
private fun keepStockVersionInProcess(stockVersionCode: Int) {
    val stub = mutableClassDefBy(STOCK_VERSION_EXTENSION).methods.singleOrNull {
        it.name == "patchedStock" && it.returnType == "I" && it.parameterTypes.isEmpty()
    } ?: throw PatchException("Hide Play Store update offer: the extension has no patchedStock to fill in.")
    stub.returnEarly(stockVersionCode)

    // One pass per method: TikTok's self-package lookup holds five of the reads, and the pass
    // covers each read in the method it's given.
    val readers = invokeSitesOf(PACKAGE_INFO_READS).distinctBy { site ->
        site.owner.type + "->" + site.method.name + site.method.parameterTypes.joinToString("", "(", ")") +
            site.method.returnType
    }
    var covered = 0
    readers.forEach { site ->
        covered += mutableClassDefBy(site.owner).findMutableMethodOf(site.method).restoreStockVersionAfterReads()
    }
    if (covered == 0) {
        throw PatchException("Hide Play Store update offer: no package read was found to keep TikTok's own version code.")
    }
    println("[Hide Play Store update offer] TikTok reads its own version code as $stockVersionCode at $covered package reads.")
}

/**
 * Where each PackageInfo read in [method] hands over its answer: the index of the
 * move-result-object right after the call, with the register it fills. A read whose answer is
 * dropped has nothing to keep.
 */
internal fun packageInfoResults(method: Method): List<Pair<Int, Int>> {
    val instructions = method.implementation?.instructions?.toList() ?: return emptyList()
    return instructions.indices.mapNotNull { index ->
        val call = instructions[index]
        if (call.opcode != Opcode.INVOKE_VIRTUAL && call.opcode != Opcode.INVOKE_VIRTUAL_RANGE) return@mapNotNull null
        val target = call.getReference<MethodReference>() ?: return@mapNotNull null
        // The name first, so a scan of every method doesn't write each call out as a descriptor.
        if (target.name != "getPackageInfo" || target.toString() !in PACKAGE_INFO_READS) return@mapNotNull null
        val result = instructions.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT }
            ?: return@mapNotNull null
        index + 1 to (result as OneRegisterInstruction).registerA
    }
}

/**
 * Hands each PackageInfo read in this method to the extension right after its move-result, and
 * keeps what comes back in the read's own register, so nothing else in the method changes and no
 * register is added. A branch to the instruction after the move-result skips the call, which is
 * right: it didn't come from the read. Returns how many reads it covered.
 */
internal fun MutableMethod.restoreStockVersionAfterReads(): Int {
    val results = packageInfoResults(this)
    // From the last read back, so an earlier one's index still holds.
    results.asReversed().forEach { (resultAt, register) ->
        addInstructions(
            resultAt + 1,
            """
                invoke-static/range { v$register .. v$register }, $RESTORE_STOCK_VERSION
                move-result-object v$register
            """,
        )
    }
    return results.size
}
