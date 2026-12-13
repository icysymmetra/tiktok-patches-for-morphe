/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.ghostmode

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.interaction.publishdate.LikedListRequestFingerprint
import app.morphe.takes
import app.morphe.util.addInstructions
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kept likes on your own Liked tab (#615): on each declared build TikTok's Liked list request
 * hands p1 to p9 (the ids, type, wide cursor, counts and the own-page flag) to the extension at
 * its start, after Jump to a date's cursor when that's in first, and every list it returns goes
 * through the extension from a block past every try range. TikTok's own code is otherwise the
 * stock code, a goto standing where each return was.
 */
class KeptLikesTabHookTest {
    private val asked = "$KEPT_LIKES_TAB_EXTENSION->likedListAsked(Ljava/lang/String;Ljava/lang/String;IJIIII)V"
    private val merge = "$KEPT_LIKES_TAB_EXTENSION->likedList(Lcom/ss/android/ugc/aweme/feed/model/FeedItemList;)V"
    private val jump = "Lapp/morphe/extension/tiktok/feed/LikedJump;->cursor(Ljava/lang/String;Ljava/lang/String;IJ)J"

    @Test
    fun `each declared build hands the Liked list request's ask and every list it returns to the extension`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val requests = Fixtures.dexContainer(apk, Opcodes.getDefault()).let { container ->
                container.dexEntryNames.flatMap { entry ->
                    container.getEntry(entry)!!.dexFile.classes.flatMap { classDef ->
                        classDef.methods.filter { LikedListRequestFingerprint.takes(it, classDef) }
                    }
                }
            }.distinctBy { it.toString() }
            assertEquals("$version: Liked list requests", 1, requests.size)
            val stock = requests.single()
            assertTrue(AccessFlags.STATIC.isSet(stock.accessFlags))
            val stockCode = stock.implementation!!.instructions.toList()
            val stockReturns = stockCode.indices.filter { stockCode[it].opcode == Opcode.RETURN_OBJECT }
            assertTrue("$version: the request returns its list", stockReturns.isNotEmpty())
            val ins = stock.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }
            val p1 = stock.implementation!!.registerCount - ins + 1

            for (jumpFirst in listOf(false, true)) {
                val case = "$version, jump ${if (jumpFirst) "in first" else "not in"}"
                val method = MutableMethod(stock)
                if (jumpFirst) {
                    method.addInstructions(
                        0,
                        """
                            invoke-static/range { p1 .. p5 }, $jump
                            move-result-wide p4
                        """,
                    )
                }
                assertSame(method, planKeptLikesTab(method))
                method.showKeptLikesOnLikedTab()
                val code = method.implementation!!.instructions.toList()

                val at = if (jumpFirst) 2 else 0
                if (jumpFirst) {
                    assertEquals("$case: the date jump's cursor comes first", jump, code[0].reference())
                    assertEquals(Opcode.MOVE_RESULT_WIDE, code[1].opcode)
                }
                assertEquals("$case: the ask", asked, code[at].reference())
                val call = code[at] as RegisterRangeInstruction
                assertEquals("$case: p1 to p9", p1, call.startRegister)
                assertEquals(9, call.registerCount)
                assertEquals("$case: the request asks once", 1, code.count { it.reference() == asked })

                val offset = at + 1
                val gotos = stockReturns.map { it + offset }
                val blockStart = stockCode.size + offset
                for ((stockIndex, index) in stockReturns.zip(gotos)) {
                    val branch = code[index]
                    assertEquals("$case: a goto stands at return $stockIndex", Opcode.GOTO, branch.opcode.kind())
                    val target = (branch as BuilderOffsetInstruction).target.location.index
                    assertTrue("$case: the block is past TikTok's code", target >= blockStart)
                    val register = (stockCode[stockIndex] as OneRegisterInstruction).registerA
                    val handOver = code[target] as RegisterRangeInstruction
                    assertEquals(merge, code[target].reference())
                    assertEquals(listOf(register, 1), listOf(handOver.startRegister, handOver.registerCount))
                    assertEquals(Opcode.RETURN_OBJECT, code[target + 1].opcode)
                    assertEquals(register, (code[target + 1] as OneRegisterInstruction).registerA)
                }
                val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
                assertTrue("$case: only the blocks return", returns.all { it > blockStart })
                assertEquals(
                    "$case: one block per register",
                    stockReturns.map { (stockCode[it] as OneRegisterInstruction).registerA }.distinct().size,
                    returns.size,
                )

                val endOfTries = method.implementation!!.tryBlocks.maxOfOrNull { it.startCodeAddress + it.codeUnitCount } ?: 0
                assertTrue("$case: the blocks are past every try range", address(code, blockStart) >= endOfTries)

                val tiktoks = code.subList(offset, blockStart)
                assertEquals(
                    stockCode.map { if (it.opcode == Opcode.RETURN_OBJECT) Opcode.GOTO else it.opcode.kind() },
                    tiktoks.map { it.opcode.kind() },
                )
                assertEquals(
                    "$case: the hook adds no register type trouble",
                    BridgeTypeFlow.check(stock).map { it.message },
                    BridgeTypeFlow.check(method).map { it.message },
                )
            }
        }
    }

    @Test
    fun `a request that returns no list stops the patch, and no request leaves the tab alone`() {
        val noList: Method = ImmutableMethod(
            "LX/07Ej;",
            "LJIIIIZZ",
            null,
            "Lcom/ss/android/ugc/aweme/feed/model/FeedItemList;",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
            null,
            null,
            ImmutableMethodImplementation(1, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
        )
        assertThrows(PatchException::class.java) { planKeptLikesTab(noList) }
        assertNull(planKeptLikesTab<Method>(null))
    }

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this

    private fun address(code: List<Instruction>, index: Int) = code.take(index).sumOf { it.codeUnits }
}
