/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Downloads in TikTok Lite 47.8.2 (#588). Lite's video and story collection readers are the
 * readers of a video's permissions found, and each hands what it read to the extension right
 * before keeping it, in the register it keeps, with nothing else moved.
 */
class LiteDownloadsHooksTest {
    private val classes: Map<String, ClassDef> by lazy {
        val container = Fixtures.dexContainer(Fixtures.liteApk())
        container.dexEntryNames.flatMap { name -> checkNotNull(container.getEntry(name)).dexFile.classes }
            .associateBy { it.type }
    }

    private fun readers(): List<Pair<ClassDef, Method>> = classes.values.flatMap { owner ->
        owner.methods.filter { LiteAclReaderFingerprint.takes(it, owner) }.map { owner to it }
    }

    private fun mutable(owner: ClassDef, method: Method): MutableMethod = MutableClass(owner).methods.single {
        it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
    }

    private fun code(method: Method): List<Instruction> = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    private fun Instruction.keepsPermissions() = opcode == Opcode.IPUT_OBJECT && getReference<FieldReference>()?.let {
        it.definingClass == "Lcom/ss/android/ugc/aweme/feed/model/Aweme;" && it.name == "awemeACLShareInfo"
    } == true

    private fun saves(): List<Pair<ClassDef, Method>> = classes.values.flatMap { owner ->
        owner.methods.filter { LiteSaveVideoFingerprint.takes(it, owner) }.map { owner to it }
    }

    @Test
    fun `Save video asks the extension right after reading its route setting`() {
        // #588: Lite's share sheet Save video saved the download address (watermark and end card)
        // because its route setting came back off, whatever the transcode said.
        val (owner, method) = saves().single()
        val stock = code(method)
        val hooked = mutable(owner, method)
        val kept = planLiteSaveRoute(hooked)
        val answer = (method.implementation!!.instructions.toList()[kept] as OneRegisterInstruction).registerA

        hooked.takeLiteCleanRouteAt(kept)

        val after = code(hooked)
        assertEquals("one call and its result added", stock.size + 2, after.size)
        val at = after.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC_RANGE && it.getReference<MethodReference>()?.toString() == LITE_SAVE_CLEAN }
        val name = after.indexOfFirst { it.getReference<StringReference>()?.string == LITE_SAVE_ROUTE_SETTING }
        assertEquals("the setting's read sits between its name and the call", true, name in 0 until at - 2)
        assertEquals("Z", after[at - 2].getReference<MethodReference>()?.returnType)
        assertEquals(Opcode.MOVE_RESULT, after[at - 1].opcode)
        assertEquals("Lite's answer", answer, (after[at - 1] as OneRegisterInstruction).registerA)
        val call = after[at] as RegisterRangeInstruction
        assertEquals("handed to the extension", answer, call.startRegister)
        assertEquals(1, call.registerCount)
        assertEquals(Opcode.MOVE_RESULT, after[at + 1].opcode)
        assertEquals("kept where Lite kept it", answer, (after[at + 1] as OneRegisterInstruction).registerA)
        assertEquals("Lite branches on the extension's answer", Opcode.IF_EQZ, after[at + 2].opcode)
        assertEquals(answer, (after[at + 2] as OneRegisterInstruction).registerA)
        assertEquals("TikTok's own code", stock.map { it.opcode }, after.filterIndexed { index, _ -> index != at && index != at + 1 }.map { it.opcode })
        val known = BridgeTypeFlow.check(method).map { it.message }.toSet()
        assertEquals("register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
    }

    @Test
    fun `Save video's clean route reads the transcode and its other route the download address`() {
        val (_, method) = saves().single()
        val calls = code(method).mapNotNull { it.getReference<MethodReference>() }
        assertEquals(
            "the clean route asks for the address the transcode names",
            2,
            calls.count {
                it.definingClass == "Lcom/ss/android/ugc/aweme/main/homepage/utils/LynxPageUriParser;" &&
                    it.returnType == "Ljava/lang/String;" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("Lcom/ss/android/ugc/aweme/feed/model/Aweme;", "Z")
            },
        )
        val fields = code(method).mapNotNull { it.getReference<FieldReference>() }
        assertEquals(true, fields.any { it.definingClass == "Lcom/ss/android/ugc/aweme/feed/model/Video;" && it.name == "downloadAddr" })
    }

    private fun downloads(): List<Pair<ClassDef, Method>> = classes.values.flatMap { owner ->
        owner.methods.filter { LiteVideoDownloadFingerprint.takes(it, owner) }.map { owner to it }
    }

    private fun Method.reference() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    private fun callersOf(method: Method): List<Method> {
        val reference = method.reference()
        return classes.values.flatMap { owner ->
            owner.methods.filter { caller ->
                caller.implementation?.instructions?.any { it.getReference<MethodReference>()?.toString() == reference } == true
            }
        }
    }

    private fun Method.loads(text: String) =
        implementation?.instructions?.any { it.getReference<StringReference>()?.string == text } == true

    @Test
    fun `every Save video route meets in the one video download`() {
        // #588: one save came out clean and another with "TikTok Lite @handle" and the end card;
        // the share sheet, the pages' download button and download-then-share each pick an address
        // and hand it to this one download.
        val (_, download) = downloads().single()
        val (_, save) = saves().single()
        val callers = callersOf(download)
        assertEquals("Save video and Lite's route helper", 2, callers.size)
        assertEquals("the share sheet's Save video", 1, callers.count { it.reference() == save.reference() })
        val helper = callers.single { it.reference() != save.reference() }
        val routes = callersOf(helper)
        assertEquals("the pages' download button", true, routes.any { it.loads("XDownloadVideoMethod") })
        assertEquals("download then share", true, routes.any { it.loads("downloadVideoForShare") })
    }

    @Test
    fun `the video download asks the extension for its address and fallbacks before reading either`() {
        val (owner, method) = downloads().single()
        val stock = code(method)
        val hooked = mutable(owner, method)
        val first = planLiteVideoDownload(hooked)
        val moves = stock.filter { it.opcode == Opcode.MOVE_OBJECT_FROM16 }.map { (it as TwoRegisterInstruction).registerB }
        assertEquals("Lite reads the route's address from the third parameter", true, first + 2 in moves)
        assertEquals("and its fallbacks from the fourth", true, first + 3 in moves)

        hooked.takeLiteCleanAddressAt(first)

        val after = code(hooked)
        assertEquals("two calls and their results added", stock.size + 4, after.size)
        for ((at, call) in listOf(0 to LITE_SAVE_URL, 2 to LITE_SAVE_URLS)) {
            assertEquals(Opcode.INVOKE_STATIC_RANGE, after[at].opcode)
            assertEquals(call, after[at].getReference<MethodReference>()?.toString())
            val range = after[at] as RegisterRangeInstruction
            assertEquals("the video, where it came from, the address and the fallbacks", first, range.startRegister)
            assertEquals(4, range.registerCount)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[at + 1].opcode)
        }
        assertEquals("the address kept where Lite reads it", first + 2, (after[1] as OneRegisterInstruction).registerA)
        assertEquals("the fallbacks kept where Lite reads them", first + 3, (after[3] as OneRegisterInstruction).registerA)
        assertEquals("TikTok's own code", stock.map { it.opcode }, after.drop(4).map { it.opcode })
        val known = BridgeTypeFlow.check(method).map { it.message }.toSet()
        assertEquals("register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
    }

    @Test
    fun `the video and story collection readers are the ones found`() {
        assertEquals(
            listOf(
                "Lcom/ss/android/ugc/aweme/gsonopt/OptJsonAdapterFor\$com\$ss\$android\$ugc\$aweme\$feed\$model\$Aweme;",
                "Lcom/ss/android/ugc/aweme/gsonopt/OptJsonAdapterFor\$com\$ss\$android\$ugc\$aweme\$story\$aweme\$StoryCollection;",
            ),
            readers().map { it.first.type }.sorted(),
        )
    }

    @Test
    fun `each reader hands the permissions to the extension right before keeping them`() {
        for ((owner, method) in readers()) {
            val label = owner.type
            val stock = code(method)
            val hooked = mutable(owner, method)
            val stores = planLiteAclStores(hooked)
            assertEquals("$label: one store", 1, stores.size)
            val store = stores.single()
            val kept = (method.implementation!!.instructions.toList()[store] as TwoRegisterInstruction).registerA

            hooked.openLiteDownloadsAt(stores)

            val after = code(hooked)
            assertEquals("$label: one call added", stock.size + 1, after.size)
            val at = after.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC_RANGE && it.getReference<MethodReference>()?.toString() == LITE_DOWNLOADS_OPEN }
            val call = after[at] as RegisterRangeInstruction
            assertEquals("$label: the permissions it read", kept, call.startRegister)
            assertEquals(1, call.registerCount)
            val next = after[at + 1]
            assertEquals("$label: kept right after", true, next.keepsPermissions())
            assertEquals("$label: from the same register", kept, (next as TwoRegisterInstruction).registerA)
            assertEquals("$label: TikTok's own code", stock.map { it.opcode }, after.filterIndexed { index, _ -> index != at }.map { it.opcode })
            val known = BridgeTypeFlow.check(method).map { it.message }.toSet()
            assertEquals("$label: register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
        }
    }
}
