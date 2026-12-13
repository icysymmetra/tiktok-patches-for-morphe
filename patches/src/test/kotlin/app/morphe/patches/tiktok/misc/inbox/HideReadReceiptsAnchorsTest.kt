/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REQUEST_BODY = "Lcom/bytedance/im/core/proto/RequestBody;"
private const val READ_RECEIPTS_EXTENSION = "Lapp/morphe/extension/tiktok/inbox/HideReadReceipts;"

/**
 * Hide read receipts puts its question in front of the two methods every chat request handler of
 * TikTok's IM SDK sends its request through. Their names are obfuscated, so they are found by what
 * they take. Each is held to be found exactly once on each declared build, where a rename or a
 * second method of the same shape would otherwise only show on a phone, as a "Seen" that still
 * goes out or a request that is held back by mistake.
 */
class HideReadReceiptsAnchorsTest {
    @Test
    fun `the request sender is found once on each build and returns a long`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val matches = ArrayList<Pair<ClassDef, Method>>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (method.parameterTypes.any { it.toString() == REQUEST_BODY } &&
                            ChatRequestSendFingerprint.takes(method, classDef)
                        ) matches.add(classDef to method)
                    }
                }
            }
            assertEquals("$version: request senders matched", 1, matches.size)
            val (owner, method) = matches.single()
            assertEquals("$version: the sender returns the request id", "J", method.returnType)
            assertTrue("$version: the sender has a body to put the question in front of", method.implementation != null)
            // The question writes v0 and v1 for the answer of a skipped request.
            val body = method.implementation!!
            val locals = body.registerCount - (method.parameterTypes.size + 1)
            assertTrue("$version: ${owner.type} has only $locals locals", locals >= 2)
        }
    }

    @Test
    fun `the sender with headers is found once on each build and returns nothing`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val matches = ArrayList<Pair<ClassDef, Method>>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (method.parameterTypes.any { it.toString() == REQUEST_BODY } &&
                            ChatRequestSendWithHeadersFingerprint.takes(method, classDef)
                        ) matches.add(classDef to method)
                    }
                }
            }
            assertEquals("$version: senders with headers matched", 1, matches.size)
            val (owner, method) = matches.single()
            assertEquals("$version: it returns nothing", "V", method.returnType)
            val locals = method.implementation!!.registerCount - (method.parameterTypes.size + 1)
            assertTrue("$version: ${owner.type} has only $locals locals", locals >= 1)
        }
    }

    /**
     * #595: the newer chat layer's read use case reads the mark-read body off the request it was
     * handed and sends it through the remote fetcher, an interface call that is neither sender
     * above, so a "Seen" went out with the switch on. The patch asks first and hands back the
     * result the use case builds for a request that went out.
     */
    @Test
    fun `the read use case sends past both senders and the patch answers for it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val matches = classes.flatMap { classDef ->
                classDef.methods.filter { it.parameterTypes.size == 2 && ReadUseCaseSendFingerprint.takes(it, classDef) }
                    .map { classDef to it }
            }
            assertEquals("$version: read use case sends matched", 1, matches.size)
            val method = matches.single().second
            val stock = method.implementation!!.instructions.toList()

            // The reproduction: the request's mark-read body is what it sends, and nothing it calls is a guarded sender.
            assertTrue("$version: the use case doesn't read the mark-read body", stock.any {
                it.getReference<FieldReference>()?.let { field -> field.definingClass == REQUEST_BODY && field.name == "mark_conversation_read_body" } == true
            })
            val guarded = guardedSenders(classes)
            assertEquals("$version: guarded senders", 2, guarded.size)
            val calls = stock.mapNotNull { it.getReference<MethodReference>()?.toString() }
            assertTrue("$version: the use case calls a guarded sender after all", calls.none { it in guarded })
            assertTrue("$version: the use case doesn't send through an interface", stock.any {
                it.opcode == Opcode.INVOKE_INTERFACE && it.getReference<MethodReference>()?.parameterTypes?.getOrNull(1)?.toString() == "Z"
            })

            // The result the use case builds once its request went out, which the patch hands back instead.
            val result = method.readSentResult()
            val resultClass = classes.single { it.type == result.type }
            assertTrue("$version: ${result.type} has no (ZLjava/lang/String;ILjava/lang/Exception;)V constructor",
                resultClass.methods.any { it.name == "<init>" && it.parameterTypes.map { p -> p.toString() } == READ_RESULT_PARAMETERS })
            // The failures build the same type, after the send threw, never after the "went out" log.
            val logged = stock.indexOfFirst { it.getReference<StringReference>()?.string == READ_SENT_LOG }
            val built = stock.withIndex().filter {
                it.value.opcode == Opcode.INVOKE_DIRECT && it.value.getReference<MethodReference>()?.toString() == result.constructor
            }.map { it.index }
            assertTrue("$version: the result isn't built both on success and on failure", built.size >= 2)
            assertTrue("$version: nothing is built after the log", built.any { it > logged })
            assertEntryIsFree(version, method)

            val patched = MutableMethod(method).apply { hookReadUseCase(result) }
            val body = patched.implementation!!.instructions.toList()
            val ask = body.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC }
            assertEquals("$READ_RECEIPTS_EXTENSION->shouldSkipRequest(Ljava/lang/Object;)Z", body[ask].getReference<MethodReference>().toString())
            assertEquals("$version: it asks about something other than the request it was handed",
                requestRegister(method, body, ask), (body[ask] as FiveRegisterInstruction).registerC)
            assertEquals(
                listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.NEW_INSTANCE, Opcode.CONST_4, Opcode.CONST_STRING,
                    Opcode.CONST, Opcode.CONST_4, Opcode.INVOKE_DIRECT, Opcode.RETURN_OBJECT),
                body.subList(ask + 1, ask + 10).map { it.opcode },
            )
            assertEquals(result.type, body[ask + 3].getReference<TypeReference>()?.type)
            assertEquals(result.code, (body[ask + 6] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals(1, (body[ask + 4] as NarrowLiteralInstruction).narrowLiteral)
            val answer = body[ask + 8] as FiveRegisterInstruction
            assertEquals(result.constructor, answer.getReference<MethodReference>().toString())
            assertEquals(listOf(0, 1, 2, 3, 4), listOf(answer.registerC, answer.registerD, answer.registerE, answer.registerF, answer.registerG))
            assertEquals("$version: the answer stays a send when it says no", ask + 10, branchTarget(body, ask + 2))
            assertStockKept(stock, body.drop(ask + 10))
        }
    }

    /** The batch handler marks chats read on the server and nothing else; held back, it's done at once. */
    @Test
    fun `the batch read handler is found once and the patch answers for it`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val matches = classes.flatMap { classDef ->
                classDef.methods.filter { it.parameterTypes.size == 2 && BatchReadSendFingerprint.takes(it, classDef) }
                    .map { classDef to it }
            }
            assertEquals("$version: batch read handlers matched", 1, matches.size)
            val method = matches.single().second
            val stock = method.implementation!!.instructions.toList()
            assertTrue("$version: the batch handler doesn't build a batch read body", stock.any {
                it.getReference<FieldReference>()?.type == "Lcom/bytedance/im/core/proto/BatchMarkConversationReadRequestBody;"
            })
            val guarded = guardedSenders(classes)
            assertTrue("$version: the batch handler calls a guarded sender after all",
                stock.mapNotNull { it.getReference<MethodReference>()?.toString() }.none { it in guarded })
            assertEquals("$version: the handler returns something other than Unit when done", "Lkotlin/Unit;",
                stock.last { it.opcode == Opcode.SGET_OBJECT }.getReference<FieldReference>()?.type)
            assertEntryIsFree(version, method)

            val unit = method.batchUnitField()
            val patched = MutableMethod(method).apply { hookBatchRead(unit) }
            val body = patched.implementation!!.instructions.toList()
            val ask = body.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC }
            assertEquals("$READ_RECEIPTS_EXTENSION->shouldSkipBatch(Ljava/lang/Object;)Z", body[ask].getReference<MethodReference>().toString())
            assertEquals("$version: it asks about something other than the chats it was handed",
                requestRegister(method, body, ask), (body[ask] as FiveRegisterInstruction).registerC)
            assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.SGET_OBJECT, Opcode.RETURN_OBJECT),
                body.subList(ask + 1, ask + 5).map { it.opcode })
            assertEquals(unit, body[ask + 3].getReference<FieldReference>().toString())
            assertEquals(ask + 5, branchTarget(body, ask + 2))
            assertStockKept(stock, body.drop(ask + 5))
        }
    }

    /** The two methods the patch already guarded, as "Lowner;->name(params)ret". */
    private fun guardedSenders(classes: List<ClassDef>): Set<String> = classes.flatMap { classDef ->
        classDef.methods.filter { method ->
            method.parameterTypes.any { it.toString() == REQUEST_BODY } &&
                (ChatRequestSendFingerprint.takes(method, classDef) || ChatRequestSendWithHeadersFingerprint.takes(method, classDef))
        }.map { method ->
            "${classDef.type}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"
        }
    }.toSet()

    /**
     * The register the question reads: p1, the method's first parameter after this, either named
     * directly or copied into a local by the instruction just before the question.
     */
    private fun requestRegister(stock: Method, body: List<Instruction>, ask: Int): Int {
        val implementation = stock.implementation!!
        val p1 = implementation.registerCount - stock.numberOfParameterRegisters + 1
        if (ask == 0) return p1
        val copy = body[ask - 1] as TwoRegisterInstruction
        assertEquals(Opcode.MOVE_OBJECT_FROM16, body[ask - 1].opcode)
        assertEquals("the copy isn't of p1", p1, copy.registerB)
        return copy.registerA
    }

    /** The index of the instruction the branch at [index] of a patched body lands on. */
    private fun branchTarget(body: List<Instruction>, index: Int): Int =
        (body[index] as BuilderOffsetInstruction).target.location.index

    /** Nothing branches onto the first instruction and no try block starts there, so a guard can go in front. */
    private fun assertEntryIsFree(version: String, method: Method) {
        var offset = 0
        for (instruction in method.implementation!!.instructions) {
            if (instruction is OffsetInstruction) {
                assertTrue("$version: something in ${method.name} jumps to its first instruction",
                    offset + instruction.codeOffset != 0)
            }
            offset += instruction.codeUnits
        }
        assertTrue("$version: a try block starts at ${method.name}'s first instruction",
            method.implementation!!.tryBlocks.none { it.startCodeAddress == 0 })
    }

    /** The stock body follows the guard unchanged, NOP padding and widened gotos aside. */
    private fun assertStockKept(stock: List<Instruction>, rest: List<Instruction>) {
        fun kinds(list: List<Instruction>) = list.filter { it.opcode != Opcode.NOP }.map { it.opcode.kind() }
        assertEquals(kinds(stock), kinds(rest))
    }

    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this
}
