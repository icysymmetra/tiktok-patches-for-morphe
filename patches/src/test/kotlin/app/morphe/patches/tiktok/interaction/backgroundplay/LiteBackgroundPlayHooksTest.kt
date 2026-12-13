/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.backgroundplay

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.extension.LITE_HOME_ACTIVITY_CLASS
import app.morphe.patches.tiktok.misc.extension.LITE_MAIN_ACTIVITY_CLASS
import app.morphe.patches.tiktok.misc.extension.LiteHomeActivityOnCreateFingerprint
import app.morphe.patches.tiktok.misc.extension.LiteMainActivityOnCreateFingerprint
import app.morphe.util.addInstruction
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Keep playing in the background on TikTok Lite 47.8.2 (#611). Lite has no background play gate,
 * session or menu row for the TikTok patch to turn on, so each pause its feed fragments make of
 * the feed's player goes through the extension instead, and the extension follows Lite's screens
 * from its main screen's onCreate.
 */
class LiteBackgroundPlayHooksTest {
    @get:Rule val temporary = TemporaryFolder()

    private val classes: Map<String, ClassDef> by lazy {
        val container = Fixtures.dexContainer(Fixtures.liteApk())
        container.dexEntryNames.flatMap { name -> checkNotNull(container.getEntry(name)).dexFile.classes }
            .associateBy { it.type }
    }

    private fun mutable(owner: String, method: Method): MutableMethod = MutableClass(classes.getValue(owner)).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    private fun code(method: Method): List<Instruction> = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    private fun Instruction.callsPlayer(player: String, name: String) =
        (opcode == Opcode.INVOKE_INTERFACE || opcode == Opcode.INVOKE_INTERFACE_RANGE) &&
            getReference<MethodReference>()?.let { it.definingClass == player && it.name == name && it.parameterTypes.isEmpty() } == true

    private fun Instruction.isExtensionPause() = opcode == Opcode.INVOKE_STATIC_RANGE &&
        getReference<MethodReference>()?.toString() == "$LITE_EXTENSION->pause(Ljava/lang/Object;)V"

    private fun onCreateOf(type: String): Method = classes.getValue(type).methods.single {
        it.name == "onCreate" && it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Bundle;")
    }

    @Test
    fun `Lite's two feed fragments pause one player, the interface with pause, resume and setLoop`() {
        val sites = litePauseSites { classes[it] }
        assertTrue("no pause found", sites.isNotEmpty())
        val player = sites.map { it.player }.distinct().single()
        assertTrue(isLitePlayer(player) { classes[it] })
        assertTrue("a public interface", AccessFlags.INTERFACE.isSet(classes.getValue(player).accessFlags))
        for (fragment in LITE_FEED_FRAGMENTS) {
            assertTrue("$fragment pauses the player", sites.any { it.owner == fragment })
        }
        // The mini feed pauses in its own onPause; the home feed's onPause reaches its pause through a helper.
        assertTrue(sites.any { it.owner == LITE_FEED_FRAGMENTS[0] && it.method.name == "onPause" })
        // Every pause of the player in those classes is a site, none left behind.
        for (fragment in LITE_FEED_FRAGMENTS) {
            val all = classes.getValue(fragment).methods.sumOf { method ->
                method.implementation?.instructions?.count { it.callsPlayer(player, "pause") } ?: 0
            }
            assertEquals(fragment, all, sites.count { it.owner == fragment })
        }
    }

    @Test
    fun `TikTok's own player interfaces are not taken for Lite's`() {
        assertEquals(false, isLitePlayer(LITE_FEED_FRAGMENTS[0]) { classes[it] })
        assertEquals(false, isLitePlayer("Ljava/lang/Runnable;") { classes[it] })
    }

    @Test
    fun `each pause hands the same player to the extension, with Lite's code around it kept`() {
        litePauseSites { classes[it] }.forEach { site ->
            val stock = code(site.method)
            val hooked = mutable(site.owner, site.method)
            val at = hooked.implementation!!.instructions.toList()
            assertTrue("${site.method.name}: the site is the pause", at[site.index].callsPlayer(site.player, "pause"))

            hooked.replaceInstruction(site.index, litePauseHook(site.register))

            val after = code(hooked)
            assertEquals("${site.method.name}: one for one", stock.size, after.size)
            val calls = after.withIndex().filter { it.value.isExtensionPause() }
            assertEquals("${site.method.name}: one extension pause", 1, calls.size)
            val call = calls.single().value as RegisterRangeInstruction
            assertEquals("the player's register", site.register, call.startRegister)
            assertEquals(1, call.registerCount)
            assertEquals("Lite's own code", stock.map { it.opcode }.filterIndexed { index, _ -> index != calls.single().index },
                after.map { it.opcode }.filterIndexed { index, _ -> index != calls.single().index })
            assertEquals("${site.method.name}: the site's pause is gone", stock.count { it.callsPlayer(site.player, "pause") } - 1,
                after.count { it.callsPlayer(site.player, "pause") })
            val known = BridgeTypeFlow.check(site.method).map { it.message }.toSet()
            assertEquals("${site.method.name}: register types", emptyList<String>(),
                BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
        }
    }

    private fun stub(name: String): Method = ImmutableMethod(LITE_EXTENSION, name,
        listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)), "V",
        AccessFlags.STATIC.value, null, null,
        ImmutableMethodImplementation(1, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null))

    @Test
    fun `the bridges cast to Lite's player and call its own pause and resume`() {
        val player = litePauseSites { classes[it] }.map { it.player }.distinct().single()
        for ((name, call) in listOf("pausePlayer" to "pause", "resumePlayer" to "resume")) {
            val bridge = litePlayerBridge(stub(name), player, call)
            val code = code(bridge)
            assertEquals(name, Opcode.CHECK_CAST, code[0].opcode)
            assertEquals(player, code[0].getReference<TypeReference>()?.type)
            assertEquals("the stub's parameter", 0, (code[0] as OneRegisterInstruction).registerA)
            assertTrue(name, code[1].callsPlayer(player, call))
            assertEquals(Opcode.RETURN_VOID, code[2].opcode)
            assertEquals("no registers added", 1, bridge.implementation!!.registerCount)
            assertEquals(name, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(bridge))
        }
    }

    @Test
    fun `both main screens follow Lite's screens before their own onCreate runs`() {
        for (type in listOf(LITE_HOME_ACTIVITY_CLASS, LITE_MAIN_ACTIVITY_CLASS)) {
            val stock = onCreateOf(type)
            val code = stock.implementation!!.instructions.toList()
            val addresses = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
            val landings = code.indices.filter { code[it] is OffsetInstruction }
                .map { addresses[it] + (code[it] as OffsetInstruction).codeOffset }
            assertTrue("$type: something branches onto its first instruction", 0 !in landings)

            val hooked = mutable(type, stock)
            hooked.addInstruction(0, LITE_FOLLOW_HOOK)

            val first = hooked.implementation!!.instructions.first()
            assertEquals("$LITE_EXTENSION->follow(Landroid/app/Activity;)V", first.getReference<MethodReference>()?.toString())
            assertEquals("p0, the screen", hooked.implementation!!.registerCount - 2, (first as RegisterRangeInstruction).startRegister)
            assertEquals(stock.implementation!!.instructions.map { it.opcode }, hooked.implementation!!.instructions.drop(1).map { it.opcode })
            // The mini MainActivity's own code merges a Fragment and an Object at a label, which
            // the checker reports on the stock method too; the hook must add nothing to that.
            assertEquals(
                "$type: the hook types as Lite's code did",
                BridgeTypeFlow.check(stock).map { it.message },
                BridgeTypeFlow.check(hooked).map { it.message },
            )
        }
    }

    @Test
    fun `the hooks bind on the real Lite APK`() {
        val apk = Fixtures.liteApk()
        var checked = false
        val probe = patch(name = "Lite background play probe") {
            execute {
                val before = litePauseSites { classDefByOrNull(it) }
                val player = hookLiteFeedPauses()
                followLiteScreens()
                assertEquals(before.map { it.player }.distinct().single(), player)
                for (fragment in LITE_FEED_FRAGMENTS) {
                    val methods = classDefBy(fragment).methods
                    val pauses = methods.sumOf { method -> method.implementation?.instructions?.count { it.callsPlayer(player, "pause") } ?: 0 }
                    val hooks = methods.sumOf { method -> method.implementation?.instructions?.count { it.isExtensionPause() } ?: 0 }
                    assertEquals("$fragment: pauses left", 0, pauses)
                    assertEquals("$fragment: hooks", before.count { it.owner == fragment }, hooks)
                }
                for (type in listOf(LITE_HOME_ACTIVITY_CLASS, LITE_MAIN_ACTIVITY_CLASS)) {
                    val onCreate = classDefBy(type).methods.single {
                        it.name == "onCreate" && it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Bundle;")
                    }
                    assertEquals("$type follows first", "$LITE_EXTENSION->follow(Landroid/app/Activity;)V",
                        onCreate.implementation!!.instructions.first().getReference<MethodReference>()?.toString())
                }
                checked = true
            }
        }
        LiteHomeActivityOnCreateFingerprint.clearMatch()
        LiteMainActivityOnCreateFingerprint.clearMatch()
        Patcher(PatcherConfig(apk, temporary.newFolder())).use { patcher ->
            patcher += setOf(probe)
            runBlocking { patcher().collect { result -> result.exception?.let { throw it } } }
        }
        assertTrue("the probe never ran", checked)
    }

    private fun manifest(vararg permissions: String): Document {
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument()
        val root = xml.createElement("manifest")
        xml.appendChild(root)
        permissions.forEach { name ->
            val element = xml.createElement("uses-permission")
            element.setAttribute("android:name", name)
            root.appendChild(element)
        }
        root.appendChild(xml.createElement("application"))
        return xml
    }

    private fun Document.named(tag: String): List<Element> =
        (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }

    @Test
    fun `the notification's service lands once as a media playback service, with its permissions`() {
        val xml = manifest("android.permission.FOREGROUND_SERVICE")
        declareLiteBackgroundPlay(xml)
        declareLiteBackgroundPlay(xml)
        val service = xml.named("service").single()
        assertEquals("app.morphe.extension.tiktok.misc.LiteBackgroundPlayService", service.getAttribute("android:name"))
        assertEquals("mediaPlayback", service.getAttribute("android:foregroundServiceType"))
        assertEquals("false", service.getAttribute("android:exported"))
        val names = xml.named("uses-permission").map { it.getAttribute("android:name") }
        assertEquals(1, names.count { it == "android.permission.FOREGROUND_SERVICE" })
        assertEquals(1, names.count { it == "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" })
    }
}
