package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.comment.STICKER_API
import app.morphe.patches.tiktok.misc.comment.StickerApiGetterFingerprint
import app.morphe.takes
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Save all saved stickers and Save stickers as you save them (#597): the sticker API's read of the
 * Saved list, its static getter, the repository's add to Saved, the start of the add, the sticker
 * store's front the chat module's add ends in, and the Retrofit handler the sticker request log
 * hooks. TikTok's fixtures hold each to one method, and the bridges and the hooks to what the
 * verifier takes.
 */
class SavedStickerSavesAnchorsTest {
    @Test
    fun `the add to Saved, the API getter and its saved read are one method each in every retained fixture`() {
        fixtures { apk, classes ->
            assertEquals("$apk: add to Saved", 1, taken(SavedStickerAddFingerprint, classes).size)
            assertEquals("$apk: sticker API getter", 1, taken(StickerApiGetterFingerprint, classes).size)
            val read = read(classes)
            assertEquals("$apk: the read's continuation", 5, read.read.parameterTypes.size)
            assertTrue("$apk: ${read.continuation}", classes.any { it.type == read.continuation })
        }
    }

    @Test
    fun `the added sticker reaches the extension before the repository uses it`() {
        fixtures { apk, classes ->
            val stock = taken(SavedStickerAddFingerprint, classes).single()
            val method = MutableMethod(stock)
            method.addSavedStickerHook()
            val code = method.implementation!!.instructions.toList()
            val hook = code.first()
            val target = (hook as ReferenceInstruction).reference as MethodReference
            assertEquals(apk, Opcode.INVOKE_STATIC_RANGE, hook.opcode)
            assertEquals(apk, "$SAVED_STICKER_SAVES->onAdded(Ljava/lang/Object;)V",
                "${target.definingClass}->${target.name}(${target.parameterTypes.joinToString("")})${target.returnType}")
            val registers = method.implementation!!.registerCount
            val range = hook as RegisterRangeInstruction
            assertEquals("$apk: the hook takes p1, the sticker", (registers - 1) to 1, range.startRegister to range.registerCount)
            assertEquals("$apk: the stock body follows unchanged",
                stock.implementation!!.instructions.map { it.opcode }, code.drop(1).map { it.opcode })
            assertEquals(apk, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
    }

    @Test
    fun `the start of the add to Saved is one method in every retained fixture, the only one that sends an add`() {
        fixtures { apk, classes ->
            val starts = taken(SavedStickerAddStartFingerprint, classes)
            assertEquals("$apk: the add's start", 1, starts.size)
            val stock = starts.single()
            val senders = classes.flatMap { it.methods }.filter { method ->
                val code = method.implementation?.instructions?.toList().orEmpty()
                code.any { it.methodCall()?.isSavedStickerUpdate() == true } &&
                    code.any { it.opcode == Opcode.SGET_OBJECT && it.fieldRead()?.name == "ADD" }
            }
            assertEquals("$apk: only the add's start sends an add to Saved", listOf(stock.signature()), senders.map { it.signature() })

            // The request sends as sticker_id, sticker_type and str_sticker_id what the add took in
            // the parameters the hook reads: the prologue copies each one into a local, and the
            // request's own registers are filled from those locals.
            val start = savedStickerAddStart(stock)!!
            val parameters = Parameters(stock)
            assertEquals("$apk: the id", "J", parameters.type(start.id))
            assertEquals("$apk: the id as text", "Ljava/lang/String;", parameters.type(start.textId))
            assertEquals("$apk: the type", "I", parameters.type(start.type))
            assertEquals("$apk: the continuation", start.last, parameters.last)
            val code = stock.implementation!!.instructions.toList()
            val prologue = code.takeWhile { it.opcode !in BRANCHES }
            fun local(p: Int): Int = prologue.filterIsInstance<TwoRegisterInstruction>()
                .single { it.opcode in MOVES && it.registerB == parameters.register(p) }.registerA
            val sent = code.indexOfFirst { it.methodCall()?.isSavedStickerUpdate() == true }
            val request = code[sent] as RegisterRangeInstruction
            fun filled(argument: Int): Int = code.subList(0, sent).filterIsInstance<TwoRegisterInstruction>()
                .last { it.opcode in MOVES && it.registerA == request.startRegister + argument }.registerB
            assertEquals("$apk: sticker_id", local(start.id), filled(1))
            assertEquals("$apk: sticker_type", local(start.type), filled(3))
            assertEquals("$apk: str_sticker_id", local(start.textId), filled(5))
        }
    }

    /**
     * The way in through the app's own code (#597): a comment's Save sticker, from the comment
     * list's sticker menu and from the long-press sheet, walked to the add's start: the comment
     * sticker click helper, its addStickerToFavourite coroutine, the sticker store helper
     * interface and the helper behind it. A chat sticker's and a chat GIF's favourite and the
     * sticker panel's own add reach the same method. That helper only runs while TikTok's chat
     * module isn't loaded; the next test follows the module's own.
     */
    @Test
    fun `a comment's Save sticker, a chat's and the sticker panel's add all reach the hooked start`() {
        fixtures { apk, classes ->
            val calls = Calls(classes)
            val start = taken(SavedStickerAddStartFingerprint, classes).single()
            val routes = mapOf(
                "comment list sticker menu" to classes.flatMap { it.methods }.filter { method ->
                    val code = method.implementation?.instructions?.toList().orEmpty()
                    code.any { it.fieldRead()?.name == "MULTI_GENRE_QUICK_MENU" } &&
                        code.any { call -> call.methodCall()?.parameterTypes?.any { it.toString() == COMMENT_STICKER } == true }
                },
                "comment long-press sheet" to classes.filter { it.type.endsWith("/CommentLongPressRepository;") }
                    .flatMap { it.methods }.filter { method ->
                        method.implementation?.instructions?.any { it.loadedString() == "save_sticker" } == true
                    },
                "chat sticker favourite" to coroutines(classes, "StoreStickerCardProtocolKt\$buildStoreStickerFavouriteAction"),
                "chat GIF favourite" to coroutines(classes, "GifCardProtocolKt\$buildGifFavouriteAction"),
                "sticker panel add" to coroutines(classes, "StickerGridPageWithinPowerCell\$updateStickerFavV2"),
                "sticker panel menu" to coroutines(classes, "StickerGridPageWithinPowerCell\$onPopupActionClicked"),
            )
            val paths = routes.mapValues { (route, from) ->
                assertTrue("$apk: no $route found", from.isNotEmpty())
                calls.path(from, start) ?: throw AssertionError("$apk: the $route never reaches ${start.signature()}")
            }
            val comment = paths.getValue("comment list sticker menu")
            val shown = comment.joinToString(" > ") { it.signature() }
            assertTrue("$apk: the comment's add goes through the comment sticker click helper: $shown",
                comment.any { method -> method.parameterTypes.any { it.toString() == COMMENT_STICKER } })
            assertTrue("$apk: and through its coroutine: $shown", comment.any { it.name == "invokeSuspend" })
            assertTrue("$apk: the long-press sheet ends in the same click helper: ${paths.getValue("comment long-press sheet")}",
                paths.getValue("comment long-press sheet").any { method -> method.parameterTypes.any { it.toString() == COMMENT_STICKER } })
        }
    }

    /**
     * Why the routes above aren't the phone's (#597): the sticker store helper they reach is
     * TikTok's stand-in for while its chat module isn't loaded. The app names the module's own
     * helper for the service, the module ships as a dex inside lib/<abi>/libdex_df_im_bootfinish.so,
     * which TikTok loads itself and the patcher never opens, and it sends its own add to Saved. Its add still ends in the
     * sticker store's front in the app's own code, which is one method and takes the hook.
     */
    @Test
    fun `the chat module's own add to Saved, out of the patch's reach, ends in the hooked store front`() {
        fixtures { apk, classes ->
            val module = moduleClasses(apk, "im_bootfinish")
            val types = classes.map { it.type }.toSet()
            val service = classes.single { it.type == SAVED_STICKER_HELPER }.interfaces.single { it.endsWith("/IStickerStoreHelper;") }
            // The helper and its $Service wrapper both take the interface; the wrapper is what the app names.
            val implementers = module.filter { service in it.interfaces }
            val helper = implementers.single { !it.type.endsWith("\$Service;") }
            assertEquals("$apk: the helper and its service", setOf(helper.type, helper.type.removeSuffix(";") + "\$Service;"),
                implementers.map { it.type }.toSet())
            assertTrue("$apk: ${helper.type} is the module's own, not the app's", helper.type !in types)
            val named = "${helper.type.removePrefix("L").removeSuffix(";").replace('/', '.')}\$Service"
            assertTrue("$apk: the app names the module's helper ($named) for the service", classes.any { classDef ->
                classDef.methods.any { method -> method.implementation?.instructions?.any { it.loadedString() == named } == true }
            })

            val sends = module.flatMap { it.methods }.filter { method ->
                val code = method.implementation?.instructions?.toList().orEmpty()
                code.any { it.methodCall()?.isSavedStickerUpdate() == true } &&
                    code.any { it.opcode == Opcode.SGET_OBJECT && it.fieldRead()?.name == "ADD" }
            }
            assertTrue("$apk: the module sends no add of its own", sends.isNotEmpty())
            val adds = helper.methods.filter { method ->
                method.implementation?.instructions?.any { call -> sends.any { it.signature() == call.methodCall()?.signature() } } == true
            }
            assertTrue("$apk: ${helper.type} never sends the add", adds.isNotEmpty())

            val fronts = taken(SavedStickerStoreFrontFingerprint, classes)
            assertEquals("$apk: the store front", 1, fronts.size)
            val front = fronts.single()
            Calls(classes + module).path(adds, front)
                ?: throw AssertionError("$apk: the module's add never reaches ${front.signature()}")
            val store = classes.single { it.type == front.definingClass }.interfaces
            assertTrue("$apk: the module hands its adds to the store the front stands for", module.flatMap { it.methods }.any { method ->
                method.implementation?.instructions?.any { call ->
                    call.methodCall()?.let { it.name == "addFavouriteSticker" && it.definingClass in store } == true
                } == true
            })
        }
    }

    @Test
    fun `the store front is one method, apart from the repository's add, and hands the sticker over first`() {
        fixtures { apk, classes ->
            val stock = taken(SavedStickerStoreFrontFingerprint, classes).single()
            val owner = classes.single { it.type == stock.definingClass }
            assertTrue("$apk: the front isn't the repository's add",
                stock.signature() !in taken(SavedStickerAddFingerprint, classes).map { it.signature() })
            val handedOn = stock.implementation!!.instructions.mapNotNull { it.methodCall() }.single { it.name == "addFavouriteSticker" }
            assertTrue("$apk: ${handedOn.definingClass} is the front's own interface", handedOn.definingClass in owner.interfaces)

            val method = MutableMethod(stock)
            method.addSavedStickerStoreFrontHook()
            val code = method.implementation!!.instructions.toList()
            val hook = code.first() as RegisterRangeInstruction
            assertEquals(apk, Opcode.INVOKE_STATIC_RANGE, code.first().opcode)
            assertEquals(apk, "$SAVED_STICKER_SAVES->onStoreAdded(Ljava/lang/Object;)V", code.first().methodCall()!!.signature())
            val registers = method.implementation!!.registerCount
            assertEquals("$apk: the hook takes p1, the sticker", (registers - 1) to 1, hook.startRegister to hook.registerCount)
            assertEquals("$apk: the stock body follows unchanged",
                stock.implementation!!.instructions.map { it.opcode }, code.drop(1).map { it.opcode })
            assertEquals(apk, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
    }

    /**
     * The sticker request log: every call to a Retrofit service of TikTok's, StickerApiV2's
     * favorites/update among them, runs one InvocationHandler's invoke, which the log hooks first
     * thing with the service method and its arguments.
     */
    @Test
    fun `TikTok's Retrofit handler is one method and hands the log the service method and arguments first`() {
        fixtures { apk, classes ->
            val handlers = taken(RetrofitInvokeFingerprint, classes)
            assertEquals("$apk: the Retrofit handler", 1, handlers.size)
            val stock = handlers.single()
            assertTrue("$apk: ${stock.definingClass} is an InvocationHandler",
                "Ljava/lang/reflect/InvocationHandler;" in classes.single { it.type == stock.definingClass }.interfaces)
            val api = classes.single { it.type == STICKER_API }
            assertTrue("$apk: the sticker API is a service interface Retrofit proxies", AccessFlags.INTERFACE.isSet(api.accessFlags))
            assertTrue("$apk: with its favorites/update", api.methods.any { method ->
                ImmutableMethodReference(method.definingClass, method.name, method.parameterTypes, method.returnType).isSavedStickerUpdate()
            })

            val method = MutableMethod(stock)
            method.addStickerRequestLog()
            val code = method.implementation!!.instructions.toList()
            val hook = code.first() as RegisterRangeInstruction
            assertEquals(apk, "$SAVED_STICKER_SAVES->onApiCall(Ljava/lang/reflect/Method;[Ljava/lang/Object;)V",
                code.first().methodCall()!!.signature())
            val registers = method.implementation!!.registerCount
            assertEquals("$apk: the hook takes p2 and p3, the method and its arguments", (registers - 2) to 2,
                hook.startRegister to hook.registerCount)
            assertEquals("$apk: the stock body follows unchanged",
                stock.implementation!!.instructions.map { it.opcode }, code.drop(1).map { it.opcode })
            assertEquals(apk, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
    }

    @Test
    fun `the add's start hands the extension its id, id text and type first, and skips TikTok resuming it`() {
        fixtures { apk, classes ->
            val stock = taken(SavedStickerAddStartFingerprint, classes).single()
            val start = savedStickerAddStart(stock)!!
            val parameters = Parameters(stock)
            val method = MutableMethod(stock)
            method.addSavedStickerAddStartHook(start)
            val code = method.implementation!!.instructions.toList()
            assertEquals(apk, listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INSTANCE_OF, Opcode.IF_NEZ, Opcode.MOVE_WIDE_FROM16,
                Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_FROM16, Opcode.INVOKE_STATIC), code.take(HOOK_SIZE).map { it.opcode })

            val id = parameters.types.indexOf("J")
            assertEquals("$apk: the continuation tested is the last parameter", parameters.register(parameters.last),
                (code[0] as TwoRegisterInstruction).registerB)
            assertEquals(apk, start.continuation, ((code[1] as ReferenceInstruction).reference as TypeReference).type)
            assertEquals("$apk: TikTok resuming the add skips to its own first line", HOOK_SIZE,
                (code[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals("$apk: the id", parameters.register(parameters.p(id)), (code[3] as TwoRegisterInstruction).registerB)
            assertEquals("$apk: the id as text", parameters.register(parameters.p(id + 1)), (code[4] as TwoRegisterInstruction).registerB)
            assertEquals("$apk: the type", parameters.register(parameters.p(id + 2)), (code[5] as TwoRegisterInstruction).registerB)
            val hook = code[6] as FiveRegisterInstruction
            assertEquals(apk, listOf(4, 0, 1, 2, 3), listOf(hook.registerCount, hook.registerC, hook.registerD, hook.registerE, hook.registerF))
            assertEquals(apk, "$SAVED_STICKER_SAVES->onAddStarted(JLjava/lang/String;I)V", hook.methodCall()!!.signature())

            // The continuation the hook tests for is the add's own: its body calls the add again
            // each time the add resumes, with nothing in the arguments.
            val own = classes.single { it.type == start.continuation }
            assertTrue("$apk: ${own.type} resumes the add", own.methods.any { body ->
                body.name == "invokeSuspend" && body.implementation?.instructions?.any { it.methodCall()?.signature() == stock.signature() } == true
            })
            assertEquals("$apk: the stock body follows unchanged",
                stock.implementation!!.instructions.map { kind(it.opcode) }.filter { it != Opcode.NOP },
                code.drop(HOOK_SIZE).map { kind(it.opcode) }.filter { it != Opcode.NOP })
            assertEquals(apk, emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(method))
        }
    }

    @Test
    fun `the bridges call what TikTok calls and pass the verifier's typing`() {
        val lines = mapOf("readSaved" to 11, "continuationType" to 2)
        val registers = mapOf("readSaved" to 13, "continuationType" to 1)
        fixtures { apk, classes ->
            val methods = classes.flatMap { classDef -> classDef.methods.map { it.signature() } }.toSet()
            val bridges = savedStickerBridges(read(classes))
            assertEquals(apk, lines.keys, bridges.map { it.name }.toSet())
            for (bridge in bridges) {
                val code = bridge.implementation!!
                assertEquals("$apk: ${bridge.name} keeps every line", lines.getValue(bridge.name), code.instructions.count())
                assertEquals("$apk: ${bridge.name} registers", registers.getValue(bridge.name), code.registerCount)
                assertEquals("$apk: ${bridge.name}", emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(bridge))
                for (reference in code.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }) {
                    assertTrue("$apk: ${bridge.name} calls ${reference.signature()}", reference.signature() in methods)
                }
            }
        }
    }

    /** The shipped dex has R8's public static stubs, not the source's package-private ones. */
    @Test
    fun `the bridges replace public static stubs with their flags kept and refuse an instance stub`() {
        val publicStatic = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
        fixtures { apk, classes ->
            val read = read(classes)
            val stubs = savedStickerBridges(read) { publicStatic }
            val extension = MutableClass(savedStickerSaves(stubs))
            extension.swapSavedStickerStubs(read)
            assertEquals(apk, stubs.map { it.name }.toSet(), extension.methods.map { it.name }.toSet())
            for (bridge in extension.methods) {
                assertEquals("$apk: ${bridge.name}", publicStatic, bridge.accessFlags)
                assertTrue("$apk: ${bridge.name} is the bridge", stubs.none { stub -> stub === bridge })
            }

            val instance = savedStickerBridges(read) { name ->
                if (name == "readSaved") AccessFlags.PUBLIC.value else publicStatic
            }
            val refused = assertThrows(PatchException::class.java) {
                MutableClass(savedStickerSaves(instance)).swapSavedStickerStubs(read)
            }
            assertEquals(apk, "Downloads: the readSaved stub isn't static", refused.message)
        }
    }

    /** A method's parameters by p-number: `this` is p0, a long or a double takes two. */
    private class Parameters(method: Method) {
        val types = method.parameterTypes.map { it.toString() }
        private val first = method.implementation!!.registerCount - (1 + types.sumOf { size(it) })
        val last = p(types.size - 1)
        fun p(index: Int) = 1 + types.take(index).sumOf { size(it) }
        fun type(p: Int) = types[types.indices.single { p(it) == p }]
        fun register(p: Int) = first + p
    }

    /**
     * Who calls whom in a fixture, as far as a route through TikTok needs: a call to the method it
     * names, a virtual or interface call to the few classes right under the named one that define
     * it, and a coroutine or lambda made with new-instance to its invokeSuspend or invoke, which
     * TikTok's launch or click runs later.
     */
    private class Calls(classes: List<ClassDef>) {
        private val byType = classes.associateBy { it.type }
        private val below = HashMap<String, MutableList<ClassDef>>()

        init {
            for (classDef in classes) {
                for (above in listOfNotNull(classDef.superclass) + classDef.interfaces) below.getOrPut(above) { mutableListOf() }.add(classDef)
            }
        }

        private fun ClassDef.defining(reference: MethodReference): Method? {
            val parameters = reference.parameterTypes.map { it.toString() }
            return methods.firstOrNull {
                it.name == reference.name && it.returnType == reference.returnType && it.implementation != null &&
                    it.parameterTypes.map { type -> type.toString() } == parameters
            }
        }

        private fun next(method: Method): Set<Method> {
            val out = LinkedHashSet<Method>()
            for (instruction in method.implementation?.instructions ?: return out) {
                val reference = (instruction as? ReferenceInstruction)?.reference
                if (reference is MethodReference) {
                    byType[reference.definingClass]?.defining(reference)?.let(out::add)
                    if (instruction.opcode !in DISPATCHED) continue
                    val under = below[reference.definingClass] ?: continue
                    if (under.size <= MAX_UNDER) under.forEach { classDef -> classDef.defining(reference)?.let(out::add) }
                } else if (instruction.opcode == Opcode.NEW_INSTANCE && reference is TypeReference) {
                    byType[reference.type]?.methods
                        ?.filter { (it.name == "invokeSuspend" || it.name == "invoke") && it.implementation != null }
                        ?.forEach(out::add)
                }
            }
            return out
        }

        /** The shortest run of calls from any of [from] to [to], or null past [MAX_DEPTH] calls. */
        fun path(from: List<Method>, to: Method): List<Method>? {
            val target = to.signature()
            val parent = HashMap<String, Method?>()
            val seen = HashMap<String, Method>()
            var layer = from.filter { seen.putIfAbsent(it.signature(), it) == null }
            layer.forEach { parent[it.signature()] = null }
            repeat(MAX_DEPTH + 1) {
                layer.firstOrNull { it.signature() == target }?.let { hit ->
                    return generateSequence(hit) { parent[it.signature()] }.toList().reversed()
                }
                val nextLayer = ArrayList<Method>()
                for (method in layer) for (callee in next(method)) {
                    if (seen.putIfAbsent(callee.signature(), callee) != null) continue
                    parent[callee.signature()] = method
                    nextLayer.add(callee)
                }
                layer = nextLayer
            }
            return null
        }
    }

    private fun coroutines(classes: List<ClassDef>, kotlinName: String): List<Method> = classes.filter { classDef ->
        classDef.annotations.any { annotation ->
            annotation.elements.any { it.name == "c" && (it.value as? StringEncodedValue)?.value?.contains(kotlinName) == true }
        }
    }.flatMap { it.methods }.filter { it.name == "invokeSuspend" && it.implementation != null }

    private fun Instruction.methodCall() = (this as? ReferenceInstruction)?.reference as? MethodReference
    private fun Instruction.fieldRead() = (this as? ReferenceInstruction)?.reference as? FieldReference
    private fun Instruction.loadedString() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string
    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    private companion object {
        const val HOOK_SIZE = 7
        const val MAX_DEPTH = 10
        const val MAX_UNDER = 8
        const val COMMENT_STICKER = "Lcom/ss/android/ugc/aweme/comment/model/CommentStickerStruct;"
        val DISPATCHED = setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE)
        val MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16, Opcode.MOVE_WIDE, Opcode.MOVE_WIDE_FROM16,
            Opcode.MOVE_WIDE_16, Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)
        val BRANCHES = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_EQ, Opcode.IF_NE, Opcode.IF_LTZ, Opcode.IF_GEZ,
            Opcode.IF_GTZ, Opcode.IF_LEZ, Opcode.IF_LT, Opcode.IF_GE, Opcode.IF_GT, Opcode.IF_LE, Opcode.GOTO,
            Opcode.GOTO_16, Opcode.GOTO_32, Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH)

        fun size(type: String) = if (type == "J" || type == "D") 2 else 1
        fun MethodReference.signature() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"
    }

    private fun savedStickerSaves(methods: List<MutableMethod>) = ImmutableClassDef(
        SAVED_STICKER_SAVES, AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, "Ljava/lang/Object;",
        emptyList(), null, emptySet(), emptyList(), methods,
    )

    private fun read(classes: List<ClassDef>) = savedStickerRead(
        taken(StickerApiGetterFingerprint, classes).single(),
        classes.first { it.type == STICKER_API },
    )

    private fun taken(fingerprint: Fingerprint, classes: List<ClassDef>) =
        classes.flatMap { classDef -> classDef.methods.filter { fingerprint.takes(it, classDef) } }

    /** The classes of one of TikTok's feature modules: a zip in lib/<abi>/libdex_df_<name>.so holding a classes.dex. */
    private fun moduleClasses(apkName: String, name: String): List<ClassDef> {
        val apk = Fixtures.apks().single { it.name == apkName }
        val packed = ZipFile(apk).use { outer ->
            val entry = outer.entries().asSequence().firstOrNull { it.name.matches(Regex("lib/[^/]+/libdex_df_$name\\.so")) }
                ?: throw AssertionError("$apkName holds no $name module")
            outer.getInputStream(entry).use { it.readBytes() }
        }
        val scratch = File.createTempFile("df_$name", ".zip")
        try {
            scratch.writeBytes(packed)
            val dex = ZipFile(scratch).use { inner -> inner.getInputStream(inner.getEntry("classes.dex")).use { it.readBytes() } }
            return DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(dex)).classes.toList()
        } finally {
            scratch.delete()
        }
    }

    private fun fixtures(check: (String, List<ClassDef>) -> Unit) {
        val apks = Fixtures.apks()
        assertTrue("fixtures: ${apks.map { it.name }}", apks.containsAll(Fixtures.declared()))
        apks.forEach { apk ->
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            check(apk.name, container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes })
        }
    }
}
