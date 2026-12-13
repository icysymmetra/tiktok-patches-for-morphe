/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.originalaudio

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22x
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SWITCH = "LX/Switch;"
private const val HOLDER = "LX/Holder;"

/**
 * Play original audio's anchors on each declared build: the feed model's getters for a post's dub
 * tracks and for its dubbed copy, and the player's switch between a video's own audio streams,
 * the three ways a dub reaches the player. Each hook is applied to the real method, and neither
 * field may have another reader in the app that plays or saves video, or a dub could still get
 * around it.
 */
class OriginalAudioAnchorsTest {
    @Test
    fun `the dub track getter is on every build and its answer passes through the extension`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classDef = classOf(apk) ?: error("$version: no $AUDIO")
            val taken = classDef.methods.filter { DubTracksFingerprint.takes(it, classDef) }
            assertEquals("$version: dub track getters matched", 1, taken.size)

            val getter = MutableMethod(taken.single())
            val before = getter.implementation!!.instructions.toList()
            val read = before.first().getReference<FieldReference>()
            assertEquals("$version: the getter reads the dub tracks first", "TtsInfos", read?.name)

            getter.passDubTracksThroughExtension()
            val after = getter.implementation!!.instructions.toList()
            assertEquals("$version: a call and its result added", before.size + 2, after.size)
            val back = after.indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
            val returned = (after[back] as OneRegisterInstruction).registerA
            val call = after[back - 2]
            assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals("$version: the call reads the returned register", returned, (call as RegisterRangeInstruction).startRegister)
            val target = call.getReference<MethodReference>()!!
            assertEquals(ORIGINAL_AUDIO, target.definingClass)
            assertEquals("dubTracks", target.name)
            assertEquals(listOf("Ljava/util/List;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("Ljava/util/List;", target.returnType)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[back - 1].opcode)
            assertEquals(returned, (after[back - 1] as OneRegisterInstruction).registerA)
        }
    }

    @Test
    fun `nothing but the getter and the model's own methods reads the dub tracks`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val readers = readersOf(apk, AUDIO, "TtsInfos")
            // toString only prints it; ConvertHelper copies the model into its proto twin.
            val others = readers.filterNot {
                it == "$AUDIO->getTtsInfos" || it == "$AUDIO->toString" ||
                    it.startsWith("Lcom/ss/android/ugc/tiktok/ConvertHelper;->")
            }
            assertTrue("$version: other readers of the dub tracks: $others", others.isEmpty())
            assertTrue("$version: the getter reads them", "$AUDIO->getTtsInfos" in readers)
        }
    }

    @Test
    fun `the dubbed copy's getter is on every build and its answer passes through the extension`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classDef = classOf(apk, AWEME) ?: error("$version: no $AWEME")
            val taken = classDef.methods.filter { TranslatedVideoFingerprint.takes(it, classDef) }
            assertEquals("$version: dubbed copy getters matched", 1, taken.size)

            val getter = MutableMethod(taken.single())
            val before = getter.implementation!!.instructions.toList()
            val read = before.first().getReference<FieldReference>()
            assertEquals("$version: the getter reads the dubbed copy first", "translatedVideo", read?.name)

            getter.passTranslatedVideoThroughExtension()
            val after = getter.implementation!!.instructions.toList()
            assertEquals("$version: a call, its result and a cast added", before.size + 3, after.size)
            val back = after.indexOfLast { it.opcode == Opcode.RETURN_OBJECT }
            val returned = (after[back] as OneRegisterInstruction).registerA
            val call = after[back - 3]
            assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals("$version: the call reads the returned register", returned, (call as RegisterRangeInstruction).startRegister)
            val target = call.getReference<MethodReference>()!!
            assertEquals(ORIGINAL_AUDIO, target.definingClass)
            assertEquals("translatedVideo", target.name)
            assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("Ljava/lang/Object;", target.returnType)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[back - 2].opcode)
            assertEquals(returned, (after[back - 2] as OneRegisterInstruction).registerA)
            assertEquals(Opcode.CHECK_CAST, after[back - 1].opcode)
            assertEquals(returned, (after[back - 1] as OneRegisterInstruction).registerA)
            assertEquals(TRANSLATED_VIDEO, after[back - 1].getReference<TypeReference>()?.type)
        }
    }

    /** What the player and a save both read, so a null dubbed copy gives them the post's own video. */
    @Test
    fun `a post's video reaches its dubbed copy only through the getter`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classDef = classOf(apk, AWEME) ?: error("$version: no $AWEME")
            val getVideo = classDef.methods.single { it.name == "getVideo" && it.parameterTypes.isEmpty() }
            val code = getVideo.implementation!!.instructions.toList()
            assertTrue(
                "$version: getVideo doesn't ask the getter",
                code.any { it.getReference<MethodReference>()?.name == "getTranslatedVideo" },
            )
            assertTrue(
                "$version: getVideo has no way to the post's own video",
                code.any { it.getReference<FieldReference>()?.name == "_video" },
            )
            val readers = readersOf(apk, AWEME, "translatedVideo")
            val others = readers.filterNot {
                it == "$AWEME->getTranslatedVideo" || it.startsWith("Lcom/ss/android/ugc/tiktok/ConvertHelper;->")
            }
            assertTrue("$version: other readers of the dubbed copy: $others", others.isEmpty())
        }
    }

    /**
     * A dub made on TikTok's servers is a stream of the post's own video, so neither getter sees
     * it; the player's language switch does, and it looks up the language it's handed (#463).
     */
    @Test
    fun `the audio language switch is on every build and looks up the language the extension answers`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val taken = methodsLoading(apk, "Enter switchAudioLanguage, languageCode=")
                .filter { (classDef, method) -> AudioLanguageSwitchFingerprint.takes(method, classDef) }
            assertEquals("$version: audio language switches matched", 1, taken.size)
            val stockMethod = taken.single().second
            val fields = audioLanguageFields(stockMethod)
            assertEquals(stockMethod.definingClass, fields.holder.definingClass)
            assertEquals("$version: the holder is the original language's class", fields.original.definingClass, fields.holder.type)
            assertEquals("Ljava/lang/String;", fields.original.type)

            val switch = MutableMethod(stockMethod)
            val registers = switch.implementation!!.registerCount
            val self = registers - 2
            val language = registers - 1
            val before = switch.implementation!!.instructions.toList()
            val first = before.first()
            assertEquals("$version: the switch reads the holder first", Opcode.IGET_OBJECT, first.opcode)
            assertEquals(self, (first as TwoRegisterInstruction).registerB)
            assertEquals(fields.holder.name, first.getReference<FieldReference>()?.name)
            val lookups = before.filter { instruction ->
                instruction.getReference<MethodReference>()?.let { it.name == "containsKey" || it.name == "get" } == true &&
                    (instruction as? FiveRegisterInstruction)?.registerD == language
            }
            assertTrue("$version: the switch never looks up the language it's handed", lookups.isNotEmpty())

            switch.passAudioLanguageThroughExtension(fields)
            val after = switch.implementation!!.instructions.toList()
            assertEquals("$version: two reads, a call and its result added", before.size + 4, after.size)
            val holderRead = after[0] as TwoRegisterInstruction
            assertEquals(Opcode.IGET_OBJECT, after[0].opcode)
            assertEquals(0, holderRead.registerA)
            assertEquals(self, holderRead.registerB)
            assertEquals(fields.holder.name, after[0].getReference<FieldReference>()?.name)
            val originalRead = after[1] as TwoRegisterInstruction
            assertEquals(Opcode.IGET_OBJECT, after[1].opcode)
            assertEquals(0, originalRead.registerA)
            assertEquals(0, originalRead.registerB)
            assertEquals(fields.original.name, after[1].getReference<FieldReference>()?.name)
            val call = after[2] as FiveRegisterInstruction
            assertEquals(Opcode.INVOKE_STATIC, after[2].opcode)
            assertEquals(2, call.registerCount)
            assertEquals("$version: TikTok's language goes first", language, call.registerC)
            assertEquals(0, call.registerD)
            val target = after[2].getReference<MethodReference>()!!
            assertEquals(ORIGINAL_AUDIO, target.definingClass)
            assertEquals("audioLanguage", target.name)
            assertEquals(listOf("Ljava/lang/String;", "Ljava/lang/String;"), target.parameterTypes.map(CharSequence::toString))
            assertEquals("Ljava/lang/String;", target.returnType)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[3].opcode)
            assertEquals("$version: the answer replaces TikTok's language", language, (after[3] as OneRegisterInstruction).registerA)
            assertEquals(
                before.map { it.opcode }.filter { it != Opcode.NOP },
                after.drop(4).map { it.opcode }.filter { it != Opcode.NOP },
            )
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(switch))
        }
    }

    @Test
    fun `a switch that doesn't log its original language stops the patch`() {
        val failure = assertThrows(PatchException::class.java) {
            audioLanguageFields(switch(holderRead(), ImmutableInstruction10x(Opcode.RETURN_VOID)))
        }
        assertTrue(failure.message!!.contains("doesn't log its original language"))
    }

    @Test
    fun `a switch with two holders of the original language stops the patch`() {
        val failure = assertThrows(PatchException::class.java) {
            audioLanguageFields(
                switch(
                    holderRead(), holderRead(name = "other"), label(), originalRead(),
                    ImmutableInstruction10x(Opcode.RETURN_VOID),
                ),
            )
        }
        assertTrue(failure.message!!.contains("found 2"))
    }

    @Test
    fun `a switch past v15 stops the patch before its hook goes in`() {
        val wide = switch(holderRead(), label(), originalRead(), ImmutableInstruction10x(Opcode.RETURN_VOID), registers = 17)
        val fields = audioLanguageFields(wide)
        assertEquals("o", fields.original.name)
        assertEquals("h", fields.holder.name)
        val failure = assertThrows(PatchException::class.java) { MutableMethod(wide).passAudioLanguageThroughExtension(fields) }
        assertTrue(failure.message!!.contains("past its hook's reach"))
    }

    private fun holderRead(name: String = "h") = ImmutableInstruction22c(
        Opcode.IGET_OBJECT, 5, 7, ImmutableFieldReference(SWITCH, name, HOLDER),
    )

    private fun label() = ImmutableInstruction21c(
        Opcode.CONST_STRING, 0, ImmutableStringReference(", mOriginalLanguageCode="),
    )

    private fun originalRead() = ImmutableInstruction22c(
        Opcode.IGET_OBJECT, 0, 5, ImmutableFieldReference(HOLDER, "o", "Ljava/lang/String;"),
    )

    private fun switch(vararg body: Instruction, registers: Int = 9) = ImmutableMethod(
        SWITCH, "s", listOf(ImmutableMethodParameter("Ljava/lang/String;", null, null)), "V",
        AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, null, null,
        ImmutableMethodImplementation(registers, body.toList(), null, null),
    )

    /** Every method of the build that loads [string], with its class. */
    private fun methodsLoading(apk: java.io.File, string: String): List<Pair<ClassDef, Method>> {
        val found = ArrayList<Pair<ClassDef, Method>>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                for (method in classDef.methods) {
                    val loads = method.implementation?.instructions?.any {
                        it.getReference<StringReference>()?.string == string
                    } == true
                    if (loads) found += classDef to method
                }
            }
        }
        return found
    }

    @Test
    fun `a getter with no return stops the patch`() {
        val getter = getter(listOf(read(0), ImmutableInstruction10x(Opcode.RETURN_VOID)), registers = 2)
        val failure = assertThrows(PatchException::class.java) { getter.passDubTracksThroughExtension() }
        assertTrue(failure.message!!.contains("no return"))
    }

    @Test
    fun `an answer in a high register is handed over with a range call`() {
        // iget-object only reaches v0 to v15, so the list moves up to v20 before it is returned.
        val getter = getter(
            listOf(read(0), ImmutableInstruction22x(Opcode.MOVE_OBJECT_FROM16, 20, 0), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 20)),
            registers = 24,
        )
        getter.passDubTracksThroughExtension()
        val code = getter.implementation!!.instructions.toList()
        assertEquals(Opcode.INVOKE_STATIC_RANGE, code[2].opcode)
        assertEquals(20, (code[2] as RegisterRangeInstruction).startRegister)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, code[3].opcode)
        assertEquals(20, (code[3] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.RETURN_OBJECT, code[4].opcode)
    }

    private fun read(register: Int) = ImmutableInstruction22c(
        Opcode.IGET_OBJECT, register, register + 1,
        ImmutableFieldReference(AUDIO, "TtsInfos", "Ljava/util/List;"),
    )

    private fun getter(code: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>, registers: Int) =
        MutableMethod(
            ImmutableMethod(
                AUDIO, "getTtsInfos", emptyList(), "Ljava/util/List;",
                AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, null, null,
                ImmutableMethodImplementation(registers, code, null, null),
            ),
        )

    /**
     * Both converters from a post to the model playing and preloading start from hand the post to
     * the extension before any of TikTok's code, so the diagnostics name its sound (#463).
     */
    @Test
    fun `both converters from a post to its play model hand the post over first, on every build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val loading = methodsLoading(apk, PLAY_MODEL_LABEL)
            val converters = listOf(PlayModelFingerprint, DubbedPlayModelFingerprint).map { fingerprint ->
                val taken = loading.filter { (classDef, method) -> fingerprint.takes(method, classDef) }
                assertEquals("$version: ${fingerprint.javaClass.simpleName} matches", 1, taken.size)
                taken.single().second
            }
            val signatures = converters.map { "${it.definingClass}->${it.name}${it.parameterTypes.map(CharSequence::toString)}" }
            assertEquals("$version: two different converters", 2, signatures.toSet().size)

            for (stock in converters) {
                assertEquals("$version: the post comes first", AWEME, stock.parameterTypes.first().toString())
                val converter = MutableMethod(stock)
                // Static, and every parameter is an object, one register each.
                val post = converter.implementation!!.registerCount - stock.parameterTypes.size
                val before = converter.implementation!!.instructions.toList()

                converter.notePostAtEntry()
                val after = converter.implementation!!.instructions.toList()
                assertEquals("$version: one call added", before.size + 1, after.size)
                val call = after[0]
                assertEquals(Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals("$version: the call hands over the post", post, (call as RegisterRangeInstruction).startRegister)
                assertEquals(1, call.registerCount)
                val target = call.getReference<MethodReference>()!!
                assertEquals(ORIGINAL_AUDIO, target.definingClass)
                assertEquals("notePost", target.name)
                assertEquals(listOf("Ljava/lang/Object;"), target.parameterTypes.map(CharSequence::toString))
                assertEquals("V", target.returnType)
                assertEquals(
                    before.map { it.opcode }.filter { it != Opcode.NOP },
                    after.drop(1).map { it.opcode }.filter { it != Opcode.NOP },
                )
                assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(converter))
            }
        }
    }

    /**
     * The fields OriginalAudio.soundLine reads by name, with the types it expects, and the key the
     * player reads a stream's dubs by, so the diagnostics line can't quietly go blank.
     */
    @Test
    fun `the post fields the diagnostics line reads keep their names on every build`() {
        val model = "Lcom/ss/android/ugc/aweme/feed/model/"
        val string = "Ljava/lang/String;"
        val read = mapOf(
            AWEME to mapOf("aid" to string, "audio" to AUDIO, "translatedVideo" to TRANSLATED_VIDEO, "_video" to "${model}Video;"),
            AUDIO to mapOf("TtsInfos" to "Ljava/util/List;"),
            "${model}TtsInfos;" to mapOf("languageCode" to string),
            TRANSLATED_VIDEO to mapOf("languageCode" to string, "lang" to string),
            "${model}Video;" to mapOf("dVideoModel" to string, "captionModel" to "${model}CaptionModel;"),
            "${model}CaptionModel;" to mapOf("originalCaptionLanguage" to "${model}CaptionLanguage;", "captionList" to "Ljava/util/List;"),
            "${model}CaptionLanguage;" to mapOf("languageCode" to string, "languageId" to "J"),
            "${model}CaptionItemModel;" to mapOf("languageCode" to string, "languageId" to "J"),
        )
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = HashMap<String, ClassDef>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    if (classDef.type in read) classes[classDef.type] = classDef
                }
            }
            for ((type, fields) in read) {
                val declared = (classes[type] ?: error("$version: no $type")).fields.associate { it.name to it.type }
                for ((name, fieldType) in fields) assertEquals("$version: $type->$name", fieldType, declared[name])
            }
            assertTrue(
                "$version: nothing reads a stream's dubs by the key the line looks for",
                methodsLoading(apk, "dynamic_dubbed_audios").isNotEmpty(),
            )
        }
    }

    /**
     * TikTok's own auto dubbing preference (#463): one store and one read of it on every build,
     * the caption service getter its toggle calls, and one setter on that service that stores the
     * state and sends it with the account's settings as show_auto_dubbing. The extension's two
     * stubs call the read and the setter.
     */
    @Test
    fun `TikTok's auto dubbing preference has one store, one read and one setter on every build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val loading = methodsLoading(apk, AUTO_DUBBING_KEY)
            val stores = loading.filter { (classDef, method) -> AutoDubbingStoreFingerprint.takes(method, classDef) }
            val reads = loading.filter { (classDef, method) -> AutoDubbingStateFingerprint.takes(method, classDef) }
            assertEquals("$version: stores of the preference", 1, stores.size)
            assertEquals("$version: reads of the preference", 1, reads.size)
            val store = stores.single().second
            val read = reads.single().second

            val stateType = read.returnType
            val state = classOf(apk, stateType) ?: error("$version: no $stateType")
            assertEquals("$version: the state is an enum", "Ljava/lang/Enum;", state.superclass)
            val names = state.fields.filter { AccessFlags.ENUM.isSet(it.accessFlags) }.map { it.name }.toSet()
            assertTrue("$version: $names", names.containsAll(listOf("MANUALLY_ON", "MANUALLY_OFF", "DEFAULT_ON", "DEFAULT_OFF")))

            val getters = staticMethodsReturning(apk, CAPTION_KEVA_SERVICE)
                .filter { (classDef, method) -> CaptionKevaServiceFingerprint.takes(method, classDef) }
            assertEquals("$version: caption service getters", 1, getters.size)
            val getter = getters.single().second

            val impl = classOf(apk, CAPTION_KEVA_SERVICE_IMPL) ?: error("$version: no $CAPTION_KEVA_SERVICE_IMPL")
            val service = classOf(apk, CAPTION_KEVA_SERVICE) ?: error("$version: no $CAPTION_KEVA_SERVICE")
            assertTrue("$version: the service's class implements it", CAPTION_KEVA_SERVICE in impl.interfaces)
            val setter = autoDubbingSetter(impl, service, store)

            val settings = classOf(apk, CLA_COMBINE_SETTINGS) ?: error("$version: no $CLA_COMBINE_SETTINGS")
            val serialized = settings.fields.flatMap { field ->
                field.annotations.flatMap { it.elements }.mapNotNull { (it.value as? StringEncodedValue)?.value }
            }
            assertTrue("$version: $serialized", "show_auto_dubbing" in serialized)

            // Stubs shaped the way d8 builds them, with no register past the parameters: a stand-in
            // with a spare one hid the setter's hook writing the service over the switch's answer
            // (#463). OriginalAudioStubsTest holds the built extension to this shape.
            val extension = MutableClass(stubs())
            extension.fillAutoDubbingStubs(read, getter, setter)

            val stateStub = extension.methods.single { it.name == "tiktokDubbingState" }
            val stateCode = stateStub.implementation!!.instructions.toList()
            assertEquals(
                listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                stateCode.take(5).map { it.opcode },
            )
            assertEquals("${read.definingClass}->${read.name}()$stateType", signature(stateCode[0]))
            assertEquals("Ljava/lang/Enum;->name()Ljava/lang/String;", signature(stateCode[2]))
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(stateStub))

            val serviceStub = extension.methods.single { it.name == "tiktokCaptionService" }
            val serviceCode = serviceStub.implementation!!.instructions.toList()
            assertEquals(
                listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT),
                serviceCode.take(3).map { it.opcode },
            )
            assertEquals("${getter.definingClass}->${getter.name}()$CAPTION_KEVA_SERVICE", signature(serviceCode[0]))
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(serviceStub))

            val setStub = extension.methods.single { it.name == "setTikTokDubbing" }
            assertEquals(listOf("Ljava/lang/Object;", "Z"), setStub.parameterTypes.map(Any::toString))
            val setCode = setStub.implementation!!.instructions.toList()
            assertEquals(
                listOf(Opcode.CHECK_CAST, Opcode.INVOKE_INTERFACE, Opcode.RETURN_VOID),
                setCode.take(3).map { it.opcode },
            )
            assertEquals("$CAPTION_KEVA_SERVICE->$setter(Z)V", signature(setCode[1]))
            val call = setCode[1] as FiveRegisterInstruction
            val serviceParameter = setStub.implementation!!.registerCount - 2
            val answer = setStub.implementation!!.registerCount - 1
            assertEquals("$version: the service, then the switch's answer", listOf(serviceParameter, answer), listOf(call.registerC, call.registerD))
            assertEquals(serviceParameter, (setCode[0] as OneRegisterInstruction).registerA)
            assertTrue(
                "$version: nothing before the call writes the switch's answer",
                setCode.take(1).none { it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == answer },
            )
            assertEquals(emptyList<BridgeTypeFlow.Problem>(), BridgeTypeFlow.check(setStub))
        }
    }

    @Test
    fun `a caption service without the auto dubbing setter stops the patch`() {
        val store = ImmutableMethod("LX/Store;", "store", listOf(ImmutableMethodParameter("I", null, null)), "V", AccessFlags.STATIC.value, null, null, null)
        val impl = ImmutableClassDef(
            CAPTION_KEVA_SERVICE_IMPL, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", listOf(CAPTION_KEVA_SERVICE), null, null, emptyList(),
            listOf(
                ImmutableMethod(
                    CAPTION_KEVA_SERVICE_IMPL, "toggle", listOf(ImmutableMethodParameter("Z", null, null)), "V", AccessFlags.PUBLIC.value, null, null,
                    ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
                ),
            ),
        )
        val service = ImmutableClassDef(
            CAPTION_KEVA_SERVICE, AccessFlags.PUBLIC.value or AccessFlags.INTERFACE.value or AccessFlags.ABSTRACT.value,
            "Ljava/lang/Object;", null, null, null, emptyList(), emptyList(),
        )
        assertThrows(PatchException::class.java) { autoDubbingSetter(impl, service, store) }
    }

    /** The extension's three stubs as d8 compiles them: an empty answer each, no spare register. */
    private fun stubs() = ImmutableClassDef(
        ORIGINAL_AUDIO, AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, "Ljava/lang/Object;", null, null, null, emptyList(),
        listOf(
            ImmutableMethod(
                ORIGINAL_AUDIO, "tiktokDubbingState", emptyList(), "Ljava/lang/String;", AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(
                    1, listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)), null, null,
                ),
            ),
            ImmutableMethod(
                ORIGINAL_AUDIO, "tiktokCaptionService", emptyList(), "Ljava/lang/Object;", AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(
                    1, listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)), null, null,
                ),
            ),
            ImmutableMethod(
                ORIGINAL_AUDIO, "setTikTokDubbing",
                listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null), ImmutableMethodParameter("Z", null, null)),
                "V", AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(2, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null),
            ),
        ),
    )

    private fun signature(instruction: Instruction): String {
        val reference = instruction.getReference<MethodReference>()!!
        return "${reference.definingClass}->${reference.name}(${reference.parameterTypes.joinToString("")})${reference.returnType}"
    }

    /** Every static method of the build that takes nothing and answers [type], with its class. */
    private fun staticMethodsReturning(apk: java.io.File, type: String): List<Pair<ClassDef, Method>> {
        val found = ArrayList<Pair<ClassDef, Method>>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                for (method in classDef.methods) {
                    if (method.returnType == type && method.parameterTypes.isEmpty() && AccessFlags.STATIC.isSet(method.accessFlags)) {
                        found += classDef to method
                    }
                }
            }
        }
        return found
    }

    @Test
    fun `a play model converter that isn't static stops the patch`() {
        val converter = MutableMethod(
            ImmutableMethod(
                "LX/Converter;", "convert", listOf(ImmutableMethodParameter(AWEME, null, null)), PLAY_MODEL,
                AccessFlags.PUBLIC.value, null, null,
                ImmutableMethodImplementation(2, listOf(ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)), null, null),
            ),
        )
        assertThrows(PatchException::class.java) { converter.notePostAtEntry() }
    }

    private fun classOf(apk: java.io.File, type: String = AUDIO): ClassDef? {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            container.getEntry(entry)!!.dexFile.classes.firstOrNull { it.type == type }?.let { return it }
        }
        return null
    }

    /** Every method of the build that reads the object field, as `class->method`. */
    private fun readersOf(apk: java.io.File, owner: String, field: String): Set<String> {
        val readers = HashSet<String>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                for (method in classDef.methods) {
                    val reads = method.implementation?.instructions?.any { instruction ->
                        (instruction.opcode == Opcode.IGET_OBJECT) &&
                            ((instruction as ReferenceInstruction).reference as? FieldReference)?.let {
                                it.definingClass == owner && it.name == field
                            } == true
                    } == true
                    if (reads) readers += "${classDef.type}->${method.name}"
                }
            }
        }
        return readers
    }
}
