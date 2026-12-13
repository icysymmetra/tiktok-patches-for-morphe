/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spoof.sim

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructions
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.MethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/** The request TikTok's region service sends, on TikTok and TikTok Lite alike. */
internal const val REGION_REQUEST_MODEL = "Lcom/bytedance/i18n/region/network/model/RequestModel;"

/** The SIM block inside it, one per SIM TikTok could read. */
internal const val REGION_SIM_INFO_MODEL = "Lcom/bytedance/i18n/region/network/model/SimInfoModel;"

/** The phone setting the region request reads beside the SIM. Its builder is the one method loading it. */
internal const val REGION_REQUEST_STRING = "auto_time_zone"

internal const val SIM_STATE_BRIDGE_CLASS = "Lapp/morphe/extension/tiktok/spoof/sim/SpoofSimPatch;"

private const val TELEPHONY_MANAGER = "Landroid/telephony/TelephonyManager;"

/** TelephonyManager.SIM_STATE_READY, the answer the region request waits for before it reads a SIM. */
private const val SIM_STATE_READY = 5L

/** How many calls down from the region request a SIM reader may sit. Both declared apps need one. */
private const val SIM_READER_DEPTH = 2

/** The most instructions TikTok puts between reading the SIM state and comparing it. */
private const val GATE_WINDOW = 4

private val IF_COMPARES = setOf(Opcode.IF_EQ, Opcode.IF_NE)
private val SMALL_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

/**
 * The region request's builder: the method that makes both the request and its SIM block and
 * reads the automatic time zone setting. `X.0D0P.LIZ` returning the request on TikTok 48.1.3, the
 * region task's `X.0J4.run` on TikTok Lite 47.8.2.
 */
internal object RegionRequestFingerprint : Fingerprint(
    strings = listOf(REGION_REQUEST_STRING),
    custom = { method, _ -> method.buildsRegionRequest() },
)

internal fun Method.buildsRegionRequest(): Boolean {
    val code = implementation?.instructions ?: return false
    var request = false
    var simBlock = false
    var setting = false
    for (instruction in code) {
        when (instruction.opcode) {
            Opcode.NEW_INSTANCE -> when (instruction.getReference<TypeReference>()?.type) {
                REGION_REQUEST_MODEL -> request = true
                REGION_SIM_INFO_MODEL -> simBlock = true
            }
            Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO ->
                if (instruction.getReference<StringReference>()?.string == REGION_REQUEST_STRING) setting = true
            else -> {}
        }
    }
    return request && simBlock && setting
}

internal fun Instruction.readsSimState(): Boolean {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val reference = getReference<MethodReference>() ?: return false
    return reference.definingClass == TELEPHONY_MANAGER && reference.name == "getSimState" &&
        reference.parameterTypes.isEmpty() && reference.returnType == "I"
}

/** One SIM state read TikTok compares with ready: where the call is and the register its answer lands in. */
internal class SimReadyGate(val read: Int, val register: Int)

/** Whether [register] holds [value] at [at], going by the last write to it before [at] in code order. */
private fun List<Instruction>.holdsLiteral(register: Int, at: Int, value: Long): Boolean {
    for (index in at - 1 downTo 0) {
        val instruction = this[index]
        val opcode = instruction.opcode
        val target = (instruction as? OneRegisterInstruction)?.registerA ?: continue
        val writes = (opcode.setsRegister() && target == register) ||
            (opcode.setsWideRegister() && target + 1 == register)
        if (!writes) continue
        return opcode in SMALL_CONSTANTS && (instruction as WideLiteralInstruction).wideLiteral == value
    }
    return false
}

/**
 * Each `TelephonyManager.getSimState()` read in [code] whose answer TikTok compares with
 * SIM_STATE_READY within a few instructions, with nothing but constants in between. A read
 * compared with anything else (a has-a-SIM check, a count) isn't one.
 */
internal fun simReadyGates(code: List<Instruction>): List<SimReadyGate> = code.indices.mapNotNull { read ->
    if (!code[read].readsSimState()) return@mapNotNull null
    val move = code.getOrNull(read + 1)
    if (move?.opcode != Opcode.MOVE_RESULT) return@mapNotNull null
    val register = (move as OneRegisterInstruction).registerA
    var at = read + 2
    while (at < code.size && at < read + 2 + GATE_WINDOW && code[at].opcode in SMALL_CONSTANTS + Opcode.NOP) {
        if ((code[at] as? OneRegisterInstruction)?.registerA == register) return@mapNotNull null
        at++
    }
    val compare = code.getOrNull(at) ?: return@mapNotNull null
    if (compare.opcode !in IF_COMPARES) return@mapNotNull null
    val (a, b) = (compare as TwoRegisterInstruction).let { it.registerA to it.registerB }
    val other = when (register) {
        a -> b
        b -> a
        else -> return@mapNotNull null
    }
    if (!code.holdsLiteral(other, at, SIM_STATE_READY)) return@mapNotNull null
    SimReadyGate(read, register)
}

private fun Method.key() = definingClass + "->" + name + parameterTypes.joinToString("", "(", ")") + returnType

/** The methods [this] calls that the app itself defines, outside the extension. */
private fun Method.callees(classOf: (String) -> ClassDef?): List<Method> =
    implementation?.instructions?.mapNotNull { instruction ->
        val reference = instruction.getReference<MethodReference>() ?: return@mapNotNull null
        if (reference.definingClass.startsWith("Lapp/morphe/extension/")) return@mapNotNull null
        classOf(reference.definingClass)?.methods?.firstOrNull {
            it.name == reference.name && it.returnType == reference.returnType &&
                it.parameterTypes.map(CharSequence::toString) == reference.parameterTypes.map(CharSequence::toString)
        }
    }?.toList() ?: emptyList()

/** A method of the region request whose SIM ready checks go through the extension, and how many it has. */
internal class SimStateHook(val method: Method, val gates: Int)

/**
 * #607: TikTok's region request carries a SIM block only when the phone says its SIM is ready,
 * so on a phone with no SIM card SIM spoof's preset never reached it and TikTok went by the
 * connection's region. Finds every SIM ready check in the region request's builder and in the
 * methods it calls, up to [SIM_READER_DEPTH] calls down: on TikTok 48.1.3 the builder's own
 * single-modem check, the SIM info reader `X.0Czk.LIZ` that the two-modem path falls back to
 * when no subscription is set up, the per-subscription reader `X.0Czk.LIZIZ`, and the two
 * carrier code readers `X.0C28.LIZ` and `LIZJ`. Nothing else in the app gets the ready answer:
 * TTNet, the security SDK and the on-device model keep the phone's own.
 *
 * <p>Throws before anything is written when there's no single builder, when the builder no
 * longer checks the SIM itself, when nothing it calls does, or when something jumps to right
 * after a check's read.
 */
internal fun planSimStateHooks(requests: List<Method>, classOf: (String) -> ClassDef?): List<SimStateHook> {
    val request = requests.singleOrNull()
        ?: throw PatchException("SIM spoof: expected one region request, found ${requests.size}")
    if (request.implementation?.readyGates(request).isNullOrEmpty()) {
        throw PatchException("SIM spoof: the region request no longer checks that the SIM is ready")
    }
    val reached = linkedMapOf(request.key() to request)
    var frontier = listOf(request)
    repeat(SIM_READER_DEPTH) {
        frontier = frontier.flatMap { it.callees(classOf) }.filter { reached.putIfAbsent(it.key(), it) == null }
    }
    val hooks = reached.values.mapNotNull { method ->
        val gates = method.implementation?.readyGates(method)?.size ?: 0
        if (gates > 0) SimStateHook(method, gates) else null
    }
    if (hooks.none { it.method.key() != request.key() }) {
        throw PatchException("SIM spoof: nothing the region request calls checks that the SIM is ready")
    }
    return hooks
}

/** Hands each SIM ready check's answer to the extension right after TikTok reads it. */
internal fun MutableMethod.writeSimStateHooks(expected: Int) {
    // Counted again on the method as it stands now: SIM spoof's string hooks went in first and
    // moved everything after them.
    val gates = implementation!!.readyGates(this)
    if (gates.size != expected) {
        throw PatchException("SIM spoof: $definingClass->$name has ${gates.size} SIM ready checks, not $expected")
    }
    // Last first, so each insert leaves the earlier reads where they were counted.
    for (gate in gates.sortedByDescending { it.read }) {
        addInstructions(
            gate.read + 2,
            """
                invoke-static/range { v${gate.register} .. v${gate.register} }, $SIM_STATE_BRIDGE_CLASS->getSimState(I)I
                move-result v${gate.register}
            """,
        )
    }
}

/**
 * The SIM ready checks in this code, refusing any whose hook point a branch, a switch case or a
 * catch lands on: code that jumps there would skip the hook and reach the compare with the
 * phone's own answer, or with whatever the register held on that path.
 */
private fun MethodImplementation.readyGates(method: Method): List<SimReadyGate> {
    val code = instructions.toList()
    if (code.none { it.readsSimState() }) return emptyList()
    val landings = landings(code)
    return simReadyGates(code).onEach { gate ->
        if (gate.read + 2 in landings) {
            throw PatchException(
                "SIM spoof: something jumps to right after ${method.definingClass}->${method.name} reads the SIM state",
            )
        }
    }
}

/** The indices in [code] that a branch, a switch case or a catch handler lands on. */
private fun MethodImplementation.landings(code: List<Instruction>): Set<Int> {
    val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
    val indexAt = addresses.withIndex().associate { (index, address) -> address to index }
    val targets = mutableSetOf<Int>()
    code.forEachIndexed { index, instruction ->
        if (instruction !is OffsetInstruction) return@forEachIndexed
        val target = addresses[index] + instruction.codeOffset
        when (instruction.opcode) {
            // A switch's cases count from the switch itself, not from its table.
            Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH -> (code[indexAt.getValue(target)] as SwitchPayload)
                .switchElements.forEach { targets.add(addresses[index] + it.offset) }
            Opcode.FILL_ARRAY_DATA -> Unit
            else -> targets.add(target)
        }
    }
    tryBlocks.forEach { block -> block.exceptionHandlers.forEach { targets += it.handlerCodeAddress } }
    return targets.mapNotNull(indexAt::get).toSet()
}
