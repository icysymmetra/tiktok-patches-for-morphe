package app.morphe.patches.tiktok.misc.spoof.sim

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #415 came back on 0.86.0 with the report only able to say "task canceled" and "native error".
 * With Log diagnostics on, IMAGE LOADS now says which address each picture fetch reached and
 * where that address came from. On every declared build the image loader's request callbacks, its
 * DNS cache and backup list, and its URL dispatch result each hand their parameters to the
 * extension first thing, with nothing else moved. TikTok Lite has only the DNS cache, and the
 * hooks it lacks are left out instead of failing SIM spoof.
 */
class ImageRoutesAnchorsTest {
    private fun classes(apk: java.io.File): Map<String, ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        return container.dexEntryNames.asSequence()
            .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
            .associateBy { it.type }
    }

    private fun key(spec: ImageRouteSpec) = "${spec.owner}->${spec.name}${spec.parameters}"

    @Test
    fun `each declared build hands the image loader's routes and answers to the report`() {
        Fixtures.forEachDeclared { apk ->
            val hooks = checkHooks(apk.name, classes(apk))
            assertEquals("${apk.name}: every hook found", IMAGE_ROUTE_SPECS.map(::key), hooks.map { key(it.spec) })
            // Without the request starts the report can't tell a phone where the server leaves the media loader off
            // from one where it took every picture and answered none of them.
            val start = hooks.singleOrNull { it.spec.name == "start" }
            assertEquals("${apk.name}: the image request's start reaches the report",
                "Lcom/ss/mediakit/image/MIOImageRequest;->start[Lcom/ss/mediakit/image/MIOImageCallback;]",
                start?.let { key(it.spec) })
        }
    }

    @Test
    fun `TikTok Lite hands only its DNS cache to the report`() {
        val apk = Fixtures.liteApk()
        val hooks = checkHooks(apk.name, classes(apk))
        assertTrue("${apk.name}: the DNS cache's own entries, $hooks", hooks.any { it.spec.name == "put" })
        assertEquals("${apk.name}: nothing but the DNS cache", setOf("Lcom/ss/mediakit/net/IPCache;"),
            hooks.map { it.spec.owner }.toSet())
    }

    @Test
    fun `a build without the image loader writes nothing and still patches`() {
        assertEquals(emptyList<ImageRouteHook>(), planImageRouteHooks { null })
    }

    private fun checkHooks(build: String, classes: Map<String, ClassDef>): List<ImageRouteHook> {
        val hooks = planImageRouteHooks { classes[it] }
        for (hook in hooks) {
            val method = MutableClass(classes.getValue(hook.spec.owner)).methods.single { hook.spec.matches(it) }
            val label = "$build: ${hook.spec.owner}->${hook.spec.name}"
            val original = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
            method.writeImageRouteHook(hook.spec)

            val code = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }
            val call = code[0]
            val reference = (call as ReferenceInstruction).reference as MethodReference
            assertEquals("$label: first thing", Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals("$label: the extension's", IMAGE_ROUTES_DESCRIPTOR, reference.definingClass)
            assertEquals("$label: through ${hook.spec.bridge}", hook.spec.bridge,
                reference.name + reference.parameterTypes.joinToString("", "(", ")") + reference.returnType)
            // this, then each parameter in one register: the hook takes the ones the spec names.
            val self = method.implementation!!.registerCount - method.parameterTypes.size - 1
            assertEquals("$label: with its own parameters", listOf(self + hook.spec.from, hook.spec.count),
                listOf((call as RegisterRangeInstruction).startRegister, call.registerCount))
            assertEquals("$label: nothing else moves", original.map { it.opcode }, code.drop(1).map { it.opcode })
            assertEquals(label, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
        return hooks
    }
}
