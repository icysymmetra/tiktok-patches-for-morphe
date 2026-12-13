/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.share

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sanitize sharing links in TikTok Lite (#588): Lite's two share link builders are found, each
 * hands its link to the extension first and returns what comes back, and builds TikTok's short
 * link as before when that's null. TikTok's own builder still returns the rewrite at once.
 */
class ShareLinkSitesTest {
    private val lite: List<ClassDef> by lazy { classesOf(Fixtures.liteApk()) }

    private fun taken(classes: List<ClassDef>, fingerprint: Fingerprint): List<Pair<ClassDef, Method>> =
        classes.flatMap { owner -> owner.methods.filter { fingerprint.takes(it, owner) }.map { owner to it } }

    private fun mutable(owner: ClassDef, method: Method): MutableMethod = MutableClass(owner).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    private fun code(method: Method) = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    private fun called(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference as? MethodReference

    private fun first(instruction: Instruction) = when (instruction) {
        is RegisterRangeInstruction -> instruction.startRegister
        is FiveRegisterInstruction -> instruction.registerC
        else -> error("$instruction names no registers")
    }

    private fun loads(method: Method, string: String) = code(method).any {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string
    }

    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this

    /** The register Lite's own code parses the link from: the one moved into Uri.parse's argument. */
    private fun parsedFrom(method: Method): Int {
        val code = code(method)
        val parse = code.indexOfFirst { called(it)?.let { ref -> ref.definingClass == "Landroid/net/Uri;" && ref.name == "parse" } == true }
        assertTrue("${method.name} parses no link", parse > 0)
        val move = code[parse - 1] as TwoRegisterInstruction
        assertEquals(Opcode.MOVE_OBJECT_FROM16, move.opcode)
        assertEquals("the move fills Uri.parse's argument", first(code[parse]), move.registerA)
        return move.registerB
    }

    @Test
    fun `Lite's two share link builders are found, and TikTok's fingerprint takes the QR code link there`() {
        val builders = taken(lite, LiteShareLinkFingerprint)
        assertEquals("builders: ${builders.map { "${it.first.type}->${it.second.name}" }}", 2, builders.size)
        for (site in liteShareLinkSites(builders.map { (owner, method) -> mutable(owner, method) })) {
            val where = "${site.method.definingClass}->${site.method.name}"
            assertEquals("$where: the link Lite parses", parsedFrom(site.method), site.urlRegister)
            assertTrue("$where asks for a short link", code(site.method).any { called(it)?.name == "getShortLinkRequestV2" })
            assertNotEquals("$where: v0 is a local, not the link", 0, site.urlRegister)
            assertTrue(site.buildsWhenLeft)
        }

        val tikToks = taken(lite, ShareUrlTrackerFingerprint)
        assertEquals(1, tikToks.size)
        val (_, qr) = tikToks.single()
        assertTrue("TikTok's fingerprint takes Lite's QR code link", loads(qr, "client_scan_code"))
        assertFalse(builders.any { it.second == qr })
    }

    @Test
    fun `each Lite builder returns the extension's link, and builds its own on null`() {
        for (site in liteShareLinkSites(taken(lite, LiteShareLinkFingerprint).map { (owner, method) -> mutable(owner, method) })) {
            val hooked = site.method
            val stock = code(hooked)
            val link = parsedFrom(hooked)
            val before = BridgeTypeFlow.check(hooked).map { it.message }
            site.hook()

            val all = hooked.implementation!!.instructions.toList()
            val ask = all[0]
            assertEquals(Opcode.INVOKE_STATIC_RANGE, ask.opcode)
            assertEquals("rewriteLiteShareUrl", called(ask)!!.name)
            assertEquals("${hooked.definingClass}: with the link", link, first(ask))
            assertEquals(Opcode.MOVE_RESULT_OBJECT, all[1].opcode)
            assertEquals(0, (all[1] as OneRegisterInstruction).registerA)
            assertEquals(Opcode.IF_EQZ, all[2].opcode)
            assertEquals(0, (all[2] as OneRegisterInstruction).registerA)
            assertEquals("null goes on to Lite's own first instruction", 4, (all[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals(Opcode.RETURN_OBJECT, all[3].opcode)
            assertEquals(0, (all[3] as OneRegisterInstruction).registerA)
            assertEquals("the rest is Lite's", stock.map { it.opcode.kind() }, code(hooked).drop(4).map { it.opcode.kind() })
            assertEquals("the hook adds no type problem", before, BridgeTypeFlow.check(hooked).map { it.message })
        }
    }

    @Test
    fun `anything but Lite's two builders is refused before a write`() {
        val builders = taken(lite, LiteShareLinkFingerprint).map { (o, m) -> mutable(o, m) }
        assertThrows(PatchException::class.java) { liteShareLinkSites(builders.take(1)) }
        assertThrows(PatchException::class.java) { liteShareLinkSites(builders + builders.take(1)) }
    }

    @Test
    fun `TikTok's builder still returns the rewrite of its link at once`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = taken(classesOf(apk), ShareUrlTrackerFingerprint)
            assertEquals("$version: builders", 1, found.size)
            val (owner, method) = found.single()
            // TikTok's own code first asks whether the link it was given is empty.
            val asked = code(method).first { called(it)?.name == "isEmpty" }
            val site = tikTokShareLinkSite(mutable(owner, method))
            assertEquals("$version: the link TikTok checks", first(asked), site.urlRegister)
            assertFalse(site.buildsWhenLeft)

            site.hook()
            val all = site.method.implementation!!.instructions.toList()
            assertEquals("rewriteShareUrl", called(all[0])!!.name)
            assertEquals(site.urlRegister, first(all[0]))
            assertEquals(listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), all.subList(1, 3).map { it.opcode })
        }
    }
}
