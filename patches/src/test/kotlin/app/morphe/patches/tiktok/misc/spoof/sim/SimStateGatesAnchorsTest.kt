package app.morphe.patches.tiktok.misc.spoof.sim

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.takes
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #607: on a phone with no SIM card, SIM spoof did nothing. TikTok's region request reads the SIM
 * only after `TelephonyManager.getSimState()` says it's ready (5), and with no SIM the phone says
 * absent (1): on one modem the request's own check fails, on two the per-subscription map is
 * empty and its fallback SIM info reader runs the same check. So the request carried no SIM block
 * and TikTok went by the connection's region. On every declared build and on TikTok Lite, each of
 * those checks hands its answer to the extension and nothing else moves, while TTNet, the security
 * SDK and the startup SIM change task keep the phone's own answer.
 */
class SimStateGatesAnchorsTest {
    private class Build(
        val name: String,
        val classes: Map<String, ClassDef>,
        val simStateReaders: List<Method>,
        val regionRequests: List<Method>,
    )

    /**
     * Every class, every method that reads the SIM state, and every method the patch's own region
     * request fingerprint takes anywhere in the app, each read from the dexes that name it.
     */
    private fun build(apk: File): Build {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val classes = HashMap<String, ClassDef>()
        val readers = mutableListOf<Method>()
        val requests = mutableListOf<Method>()
        for (entry in container.dexEntryNames) {
            val dex = container.getEntry(entry)!!.dexFile
            val names = dex.classes
            names.associateByTo(classes) { it.type }
            if (REGION_REQUEST_STRING in dex.stringSection) {
                names.flatMapTo(requests) { owner -> owner.methods.filter { RegionRequestFingerprint.takes(it, owner) } }
            }
            if ("getSimState" !in dex.stringSection) continue
            names.flatMapTo(readers) { owner ->
                owner.methods.filter { method -> method.implementation?.instructions?.any { it.readsSimState() } == true }
            }
        }
        return Build(apk.name, classes, readers, requests)
    }

    private fun Method.key() = "$definingClass->$name" + parameterTypes.joinToString("", "(", ")") + returnType
    private fun MethodReference.key() = "$definingClass->$name" + parameterTypes.joinToString("", "(", ")") + returnType

    /** An insert can push a branch past a plain goto's reach, and dexlib2 widens it. */
    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    /** The patch hands every method its fingerprint takes to the plan, which wants exactly one. */
    private fun regionRequests(build: Build) = build.regionRequests

    /** Who the phone's own answer is left for: TTNet, the security SDK and the startup SIM change task. */
    private fun keepsRealStateOf(method: Method) = when {
        method.definingClass.startsWith("Lms/bd/o/") || method.definingClass.startsWith("Lcs/bd/o/") -> "security"
        method.definingClass.startsWith("Lcom/ttnet/") ||
            method.parameterTypes.any { it.toString().startsWith("Lcom/ttnet/") } -> "TTNet"
        method.definingClass == "Lcom/ss/android/ugc/aweme/legoImpl/task/CheckSIMChangeTask;" -> "SIM change task"
        else -> null
    }

    private fun simStateReads(method: Method) = method.implementation!!.instructions.count { it.readsSimState() }

    private fun calls(method: Method): List<MethodReference> = method.implementation!!.instructions.mapNotNull {
        (it as? ReferenceInstruction)?.reference as? MethodReference
    }

    @Test
    fun `each declared build hands the region request's SIM ready checks to the extension`() {
        Fixtures.forEachDeclared { apk ->
            val build = build(apk)
            val request = regionRequests(build).single()
            assertEquals("${build.name}: TikTok's builder returns the request", REGION_REQUEST_MODEL, request.returnType)
            checkHooks(build, request)
        }
    }

    /** TikTok Lite builds the request inside the region task's run, with the carrier checks inlined. */
    @Test
    fun `TikTok Lite hands the region request's SIM ready checks to the extension`() {
        val build = build(Fixtures.liteApk())
        val request = regionRequests(build).single()
        assertEquals("${build.name}: Lite builds it inside a task's run", "V", request.returnType)
        checkHooks(build, request)
    }

    private fun checkHooks(build: Build, request: Method) {
        val label = build.name
        val hooks = planSimStateHooks(listOf(request)) { build.classes[it] }
        val byKey = hooks.associateBy { it.method.key() }

        // Every SIM state read in the builder itself is a ready check, and each one is hooked.
        assertTrue("$label: the builder reads the SIM state", simStateReads(request) > 0)
        assertEquals("$label: each of the builder's reads", simStateReads(request), byKey[request.key()]?.gates)

        // The SIM info reader the request calls with the phone and a list of roles: what the
        // two-modem path falls back to with no subscription set up, and the one-modem path calls.
        val readers = build.simStateReaders.associateBy { it.key() }
        val simInfoReaders = calls(request).filter {
            it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/telephony/TelephonyManager;", "Ljava/util/List;")
        }.mapNotNull { readers[it.key()] }.distinctBy { it.key() }
        assertEquals("$label: one SIM info reader", 1, simInfoReaders.size)
        assertEquals("$label: its ready check is hooked", 1, byKey[simInfoReaders.single().key()]?.gates)

        // The per-subscription reader, which the two-modem path calls first.
        val subscriptionReaders = calls(request).filter {
            it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/telephony/TelephonyManager;") &&
                it.returnType == "Ljava/util/List;"
        }.mapNotNull { readers[it.key()] }.distinctBy { it.key() }
        assertEquals("$label: one per-subscription reader", 1, subscriptionReaders.size)
        assertTrue("$label: it's hooked", byKey[subscriptionReaders.single().key()] != null)

        // Only SIM state readers are hooked, and none of the ones that keep the phone's own answer.
        assertTrue("$label: every hook reads the SIM state", byKey.keys.all { it in readers })
        val kept = build.simStateReaders.filter { keepsRealStateOf(it) != null }
        assertTrue("$label: TTNet reads the SIM state", kept.any { keepsRealStateOf(it) == "TTNet" })
        assertTrue("$label: the security SDK reads the SIM state", kept.any { keepsRealStateOf(it) == "security" })
        for (method in kept) {
            assertFalse("$label: ${method.key()} keeps the phone's own answer", method.key() in byKey)
        }

        for (hook in hooks) {
            val owner = MutableClass(build.classes.getValue(hook.method.definingClass))
            val method = owner.methods.single { it.key() == hook.method.key() }
            val where = "$label: ${method.key()}"
            val original = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
            val reads = original.indices.filter { original[it].readsSimState() }
            method.writeSimStateHooks(hook.gates)

            val code = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
            val bridges = code.indices.filter {
                ((code[it] as? ReferenceInstruction)?.reference as? MethodReference)?.definingClass == SIM_STATE_BRIDGE_CLASS
            }
            assertEquals("$where: one call per ready check", hook.gates, bridges.size)
            for (bridge in bridges) {
                val reference = (code[bridge] as ReferenceInstruction).reference as MethodReference
                assertEquals("$where: through getSimState(I)I", "getSimState(I)I",
                    reference.name + reference.parameterTypes.joinToString("", "(", ")") + reference.returnType)
                assertTrue("$where: right after TikTok's own read", code[bridge - 2].readsSimState())
                val register = (code[bridge - 1] as OneRegisterInstruction).registerA
                assertEquals("$where: of its answer", Opcode.MOVE_RESULT, code[bridge - 1].opcode)
                assertEquals("$where: hands that answer over", register, (code[bridge] as RegisterRangeInstruction).startRegister)
                assertEquals("$where: one register", 1, (code[bridge] as RegisterRangeInstruction).registerCount)
                assertEquals("$where: takes the answer back", Opcode.MOVE_RESULT, code[bridge + 1].opcode)
                assertEquals("$where: into the same register", register, (code[bridge + 1] as OneRegisterInstruction).registerA)
            }
            assertEquals("$where: only ready checks, which every read here is", reads.size, hook.gates)
            val added = bridges.flatMap { listOf(it, it + 1) }.toSet()
            assertEquals("$where: nothing else moves",
                original.map { kind(it.opcode) }, code.filterIndexed { index, _ -> index !in added }.map { kind(it.opcode) })
            assertEquals(where, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
    }

    @Test
    fun `a build whose region request stops checking the SIM fails the patch by name`() {
        Fixtures.forEachDeclared { apk ->
            val build = build(apk)
            val request = regionRequests(build).single()
            fun refused(requests: List<Method>, classOf: (String) -> ClassDef?) {
                val thrown = assertThrows(PatchException::class.java) { planSimStateHooks(requests, classOf) }
                assertTrue(thrown.message, thrown.message!!.startsWith("SIM spoof: "))
            }
            // No builder, or two.
            refused(emptyList()) { build.classes[it] }
            refused(listOf(request, request)) { build.classes[it] }
            // A builder with no ready check of its own: the security SDK's reader stands in.
            refused(listOf(build.simStateReaders.first { keepsRealStateOf(it) == "security" })) { build.classes[it] }
            // A builder whose SIM readers are gone.
            refused(listOf(request)) { if (it == request.definingClass) build.classes[it] else null }
        }
    }
}
