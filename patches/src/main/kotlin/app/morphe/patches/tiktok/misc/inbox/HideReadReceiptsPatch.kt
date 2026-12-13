/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.shared.callThroughLocals
import app.morphe.patches.tiktok.shared.guardAtEntry
import app.morphe.patches.tiktok.shared.objectIn
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.addInstruction
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val HIDE_READ_RECEIPTS = "Lapp/morphe/extension/tiktok/inbox/HideReadReceipts;"
private const val HIDE_READ_RECEIPTS_PATCH = "Hide read receipts"
private const val REQUEST_BODY = "Lcom/bytedance/im/core/proto/RequestBody;"
private const val REQUEST = "Lcom/bytedance/im/core/proto/Request;"

/**
 * The method every chat request handler in TikTok's IM SDK sends its request through: the inbox type, the request
 * body, a callback and extras, answering the id of the request. The class and method names are obfuscated, so it
 * is found by what it takes, and the body type, which keeps its readable name, tells it from other methods. A
 * second family of handlers has a final override of the same shape that sends through another queue. Chat read
 * marks never go through it, so only the method that isn't final is wanted.
 */
internal object ChatRequestSendFingerprint : Fingerprint(
    returnType = "J",
    custom = { method, _ ->
        val types = method.parameterTypes.map { it.toString() }
        types.size == 4 && types[0] == "I" && types[1] == REQUEST_BODY && types[3] == "[Ljava/lang/Object;" &&
            (method.accessFlags and AccessFlags.FINAL.value) == 0
    },
)

/** The same sender, for the handlers that add headers of their own to the request. */
internal object ChatRequestSendWithHeadersFingerprint : Fingerprint(
    returnType = "V",
    // It copies the built request's headers before adding its own, and the request keeps its
    // readable name, so the patcher's index finds the few methods that read them.
    filters = listOf(fieldAccess(definingClass = REQUEST, name = "headers")),
    custom = { method, _ ->
        val types = method.parameterTypes.map { it.toString() }
        types.size == 5 && types[0] == "I" && types[1] == REQUEST_BODY && types[3] == "Ljava/util/Map;" &&
            types[4] == "[Ljava/lang/Object;"
    },
)

/** The log line the read use case writes once its request went out, just before it builds the result it hands back. */
internal const val READ_SENT_LOG = "Mark conversation read request completed successfully"

/** The read use case's result: whether it went out, the server's log id, a code and the failure. */
internal val READ_RESULT_PARAMETERS = listOf("Z", "Ljava/lang/String;", "I", "Ljava/lang/Exception;")

private const val KOTLIN_UNIT = "Lkotlin/Unit;"

/**
 * TikTok's newer chat layer marks a chat read through a coroutine use case that builds its own
 * request and hands it to the remote fetcher, past both senders above (#595). Every one of its
 * sends goes through this method: a chat opened, a thread's parent, and a send the read queue
 * replays later. It takes the request and the coroutine's continuation and hands back a result,
 * and is found by its log lines.
 */
internal object ReadUseCaseSendFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    strings = listOf("MarkConversationReadUseCase", "read.request conversation=", READ_SENT_LOG),
    custom = { method, _ ->
        method.parameterTypes.size == 2 && method.parameterTypes[0].toString() == REQUEST
    },
)

/**
 * The newer chat layer's batch handler, which tells the server several chats were read in one
 * request and sends nothing else. It takes the chats and the continuation and hands back Unit.
 */
internal object BatchReadSendFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    strings = listOf("BatchMarkConversationReadHandler", "network request success, failed requests num: "),
    custom = { method, _ ->
        method.parameterTypes.size == 2 && method.parameterTypes[0].toString() == "Ljava/util/List;"
    },
)

/** The result the read use case builds for a request that went out: its type, constructor and code. */
internal class ReadSentResult(val type: String, val constructor: String, val code: Int)

/**
 * Reads the "went out" result from the use case's own code: the constructor of the result type
 * called after [READ_SENT_LOG], and the code that call passes, from the constant written into its
 * register. Both are obfuscated or build specific, so neither is written down here.
 */
internal fun Method.readSentResult(): ReadSentResult {
    val instructions = implementation?.instructions?.toList()
        ?: throw PatchException("$HIDE_READ_RECEIPTS_PATCH: the read use case has no body")
    val logged = instructions.indexOfFirst { it.getReference<StringReference>()?.string == READ_SENT_LOG }
    if (logged < 0) throw PatchException("$HIDE_READ_RECEIPTS_PATCH: the read use case no longer logs its send")
    val call = (logged + 1 until instructions.size).firstOrNull { index ->
        val reference = instructions[index].takeIf { it.opcode == Opcode.INVOKE_DIRECT }?.getReference<MethodReference>()
        reference != null && reference.name == "<init>" &&
            reference.parameterTypes.map { it.toString() } == READ_RESULT_PARAMETERS
    } ?: throw PatchException("$HIDE_READ_RECEIPTS_PATCH: the read use case builds no result after its send")
    val invoke = instructions[call] as FiveRegisterInstruction
    val constructor = invoke.getReference<MethodReference>()!!
    // The code is the fourth argument: register F after the result itself, the flag and the log id.
    val written = (call - 1 downTo logged + 1).map { instructions[it] }
        .firstOrNull { it is OneRegisterInstruction && it.registerA == invoke.registerF }
    if (written !is NarrowLiteralInstruction || written.opcode !in CODE_CONSTANTS) {
        throw PatchException("$HIDE_READ_RECEIPTS_PATCH: the read use case's success code is no longer a constant")
    }
    return ReadSentResult(
        constructor.definingClass,
        "${constructor.definingClass}->${constructor.name}(${READ_RESULT_PARAMETERS.joinToString("")})V",
        written.narrowLiteral,
    )
}

private val CODE_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST, Opcode.CONST_HIGH16)

/** The Unit the batch handler hands back once it's done, read from its own last return. */
internal fun Method.batchUnitField(): String {
    val unit = implementation?.instructions?.lastOrNull {
        it.opcode == Opcode.SGET_OBJECT && it.getReference<FieldReference>()?.type == KOTLIN_UNIT
    }?.getReference<FieldReference>()
        ?: throw PatchException("$HIDE_READ_RECEIPTS_PATCH: the batch read handler no longer returns Unit")
    return "${unit.definingClass}->${unit.name}:${unit.type}"
}

/**
 * Asks before the read use case sends [p1], its request; null is the same send resuming after it
 * went out. A request held back returns the "went out" result at once, which a suspend function
 * may do instead of suspending. The result takes v0 to v4, all locals at index 0.
 */
internal fun MutableMethod.hookReadUseCase(result: ReadSentResult) {
    requireLocals(HIDE_READ_RECEIPTS_PATCH, 5)
    guardAtEntry(
        HIDE_READ_RECEIPTS_PATCH,
        callThroughLocals(
            HIDE_READ_RECEIPTS_PATCH,
            "invoke-static",
            "$HIDE_READ_RECEIPTS->shouldSkipRequest(Ljava/lang/Object;)Z",
            objectIn("p1"),
        ),
        """
            new-instance v0, ${result.type}
            const/4 v1, 0x1
            const-string v2, ""
            const v3, ${result.code}
            const/4 v4, 0x0
            invoke-direct {v0, v1, v2, v3, v4}, ${result.constructor}
            return-object v0
        """,
    )
}

/** Asks before the batch handler marks [p1], its chats, read on the server; held back, it returns Unit. */
internal fun MutableMethod.hookBatchRead(unit: String) {
    guardAtEntry(
        HIDE_READ_RECEIPTS_PATCH,
        callThroughLocals(
            HIDE_READ_RECEIPTS_PATCH,
            "invoke-static",
            "$HIDE_READ_RECEIPTS->shouldSkipBatch(Ljava/lang/Object;)Z",
            objectIn("p1"),
        ),
        """
            sget-object v0, $unit
            return-object v0
        """,
    )
}

@Suppress("unused")
val hideReadReceiptsPatch = bytecodePatch(
    name = "Hide read receipts",
    description = "Stops TikTok telling people you've read their messages. Your own unread badges still " +
        "clear as usual. Starts off. Turn it on in Metra settings > Inbox. TikTok can see this one.",
) {
    category("Inbox")
    dependsOn(settingsPatch, sharedExtensionPatch)

    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        // Both senders ask first. A request that marks a chat as read is answered as if it had been sent, so the
        // handler carries on: your phone has already marked the chat read, and the other person is never told.
        ChatRequestSendFingerprint.method.apply {
            // The question writes v0 for its answer, and the answer for a skipped request is a long, which takes v0 and v1.
            requireLocals(HIDE_READ_RECEIPTS_PATCH, 2)
            guardAtEntry(
                HIDE_READ_RECEIPTS_PATCH,
                callThroughLocals(
                    HIDE_READ_RECEIPTS_PATCH,
                    "invoke-static",
                    "$HIDE_READ_RECEIPTS->shouldSkip(Ljava/lang/Object;)Z",
                    objectIn("p2"),
                ),
                """
                    const-wide/16 v0, 0x0
                    return-wide v0
                """,
            )
        }
        ChatRequestSendWithHeadersFingerprint.method.apply {
            requireLocals(HIDE_READ_RECEIPTS_PATCH, 1)
            guardAtEntry(
                HIDE_READ_RECEIPTS_PATCH,
                callThroughLocals(
                    HIDE_READ_RECEIPTS_PATCH,
                    "invoke-static",
                    "$HIDE_READ_RECEIPTS->shouldSkip(Ljava/lang/Object;)Z",
                    objectIn("p2"),
                ),
                "return-void",
            )
        }
        // The newer chat layer's read use case: a request it holds back is answered with the
        // result it builds for one that went out, so it carries on and nothing retries (#595).
        ReadUseCaseSendFingerprint.method.apply { hookReadUseCase(readSentResult()) }
        // The batch handler sends nothing but read marks, so it is done before it starts.
        BatchReadSendFingerprint.method.apply { hookBatchRead(batchUnitField()) }

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, " +
                "Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableHideReadReceipts()V",
        )
    }
}
