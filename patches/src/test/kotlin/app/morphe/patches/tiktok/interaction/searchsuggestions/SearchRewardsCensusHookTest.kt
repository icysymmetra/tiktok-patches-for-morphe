package app.morphe.patches.tiktok.interaction.searchsuggestions

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.inbox.MainActivityOnCreateFingerprint
import app.morphe.takes
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Hide search rewards` and its export (#522), held to every declared build: Shop search's coin
 * pendant, which no rewards service getter reaches, is found by its real name and handed to the
 * extension before TikTok fills it, the main window installs the search page census, and TikTok's
 * search page, a fragment inside the main window on 48.1.3, hands itself to the census too.
 */
class SearchRewardsCensusHookTest {
    @Test
    fun `Shop search's coin pendant hands its view to the extension before TikTok fills it`() {
        Fixtures.forEachDeclared { apk ->
            val (pendant, stock) = taken(apk, SHOP_SEARCH_COIN, ShopSearchCoinViewCreatedFingerprint)
            assertEquals(SHOP_SEARCH_COIN, pendant.type)
            assertFalse("onViewCreated is an instance method", AccessFlags.STATIC.isSet(stock.accessFlags))
            assertTrue("the pendant no longer keeps the view it is handed",
                stock.implementation!!.instructions.first().opcode == Opcode.IPUT_OBJECT)

            val hooked = MutableMethod(stock).apply { hookShopSearchCoin() }
            // p0 is the pendant, p1 its view.
            assertHandsOver(stock, hooked, "hideShopSearchCoin", "Landroid/view/View;",
                stock.implementation!!.registerCount - 1)
        }
    }

    @Test
    fun `the main window installs the search page census before its own work`() {
        Fixtures.forEachDeclared { apk ->
            val (_, stock) = taken(apk, "Lcom/ss/android/ugc/aweme/main/MainActivity;", MainActivityOnCreateFingerprint)
            val hooked = MutableMethod(stock).apply { installSearchRewardsCensus() }
            // p0 is the window, p1 its saved state.
            assertHandsOver(stock, hooked, "install", "Landroid/app/Activity;",
                stock.implementation!!.registerCount - 2)
        }
    }

    @Test
    fun `TikTok's search page in the main window hands itself and its view to the census first`() {
        Fixtures.forEachDeclared { apk ->
            val (_, stock) = taken(apk, "Lcom/ss/android/ugc/aweme/search/middle/BaseDiscoverAndSearchFragmentNew;",
                SearchPageViewCreatedFingerprint)
            assertFalse("onViewCreated is an instance method", AccessFlags.STATIC.isSet(stock.accessFlags))
            val hooked = MutableMethod(stock).apply { watchSearchPage() }
            // p0 is the page, p1 its view, p2 its saved state.
            assertHandsOver(stock, hooked, "watchSearchPage", listOf("Ljava/lang/Object;", "Landroid/view/View;"),
                stock.implementation!!.registerCount - 3)
            val known = BridgeTypeFlow.check(stock).map { it.message }.toSet()
            assertEquals("register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
        }
    }

    private fun assertHandsOver(stock: Method, hooked: MutableMethod, name: String, parameter: String, register: Int) =
        assertHandsOver(stock, hooked, name, listOf(parameter), register)

    private fun assertHandsOver(stock: Method, hooked: MutableMethod, name: String, parameters: List<String>, register: Int) {
        val code = hooked.implementation!!.instructions.toList()
        val call = code.first()
        assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
        val reference = (call as ReferenceInstruction).reference as MethodReference
        assertEquals(SEARCH_REWARDS_CENSUS, reference.definingClass)
        assertEquals(name, reference.name)
        assertEquals(parameters, reference.parameterTypes.map(CharSequence::toString))
        assertEquals("V", reference.returnType)
        call as RegisterRangeInstruction
        assertEquals("the hook is handed the wrong register", register, call.startRegister)
        assertEquals(parameters.size, call.registerCount)
        assertEquals("the hook needs registers the method doesn't have",
            stock.implementation!!.registerCount, hooked.implementation!!.registerCount)
        assertEquals("TikTok's own code changed under the hook",
            stock.implementation!!.instructions.shape(), code.drop(1).shape())
        assertTrue("the hook would sit inside a try block",
            stock.implementation!!.tryBlocks.none { it.startCodeAddress == 0 })
    }

    private fun taken(apk: java.io.File, type: String, fingerprint: Fingerprint): Pair<ClassDef, Method> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val seen = HashSet<String>()
        val taken = container.dexEntryNames.asSequence()
            .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
            .filter { it.type == type && seen.add(it.type) }
            .flatMap { classDef -> classDef.methods.asSequence().map { classDef to it } }
            .filter { (classDef, method) -> fingerprint.takes(method, classDef) }
            .toList()
        assertEquals("${taken.map { "${it.first.type}->${it.second.name}" }}", 1, taken.size)
        return taken.single()
    }

    private fun Iterable<Instruction>.shape(): List<String> =
        filter { it.opcode != Opcode.NOP }.map { instruction ->
            val reference = (instruction as? ReferenceInstruction)?.reference?.toString().orEmpty()
            "${instruction.opcode} $reference"
        }
}
