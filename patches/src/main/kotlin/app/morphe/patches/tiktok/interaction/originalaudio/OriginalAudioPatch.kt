/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.originalaudio

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.misc.optimizer.isBranchTarget
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val PATCH = "Play original audio"
internal const val ORIGINAL_AUDIO = "Lapp/morphe/extension/tiktok/playback/OriginalAudio;"
internal const val AUDIO = "Lcom/ss/android/ugc/aweme/feed/model/Audio;"
internal const val AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
internal const val TRANSLATED_VIDEO = "Lcom/ss/android/ugc/aweme/feed/model/video/TranslatedVideo;"

/**
 * A post's AI dub tracks (TtsInfos, one per language). The feed model keeps its real name on
 * every build, and every reader of the list goes through this getter: the dub decision made
 * before a video plays (it needs a track in the app's language), the player's audio track list,
 * the "AI dubbed" label and the switch to the dubbed track on a playing video. Nothing else reads
 * the field. This is one of a dub's two routes; [TranslatedVideoFingerprint] is the other.
 */
internal object DubTracksFingerprint : Fingerprint(
    definingClass = AUDIO,
    name = "getTtsInfos",
    returnType = "Ljava/util/List;",
    parameters = emptyList(),
)

/**
 * A post's dubbed copy, a whole second video with the dub already in its sound (#463). The dub
 * decision takes this route even for a post with no dub tracks, and while it is chosen
 * `Aweme.getVideo` answers with this copy's video. Every reader goes through this getter except
 * the model converter, so a post whose getter answers null plays its own video.
 */
internal object TranslatedVideoFingerprint : Fingerprint(
    definingClass = AWEME,
    name = "getTranslatedVideo",
    returnType = TRANSLATED_VIDEO,
    parameters = emptyList(),
)

/**
 * The player's switch to the sound of a post in another language (X.057H.LJLLL on 48.1.3, which
 * logs "switchAudioLanguage"), the third way a dub reaches the player (#463). TikTok dubs some
 * mini dramas on its servers: every dub is an extra audio stream in the post's own video, with
 * no dub track and no dubbed copy, and TikTok switches the playing video to the stream in the
 * app's language as the video is prepared and again when its "AI dubbed" label shows. Both go
 * through this method, which looks the language up among the video's streams and keeps the
 * language of the stream that isn't a dub, so it can switch back.
 */
internal object AudioLanguageSwitchFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    strings = listOf("Enter switchAudioLanguage, languageCode="),
)

internal const val PLAY_MODEL = "Lcom/ss/android/ugc/playerkit/simapicommon/model/SimVideoUrlModel;"

/** The log label both of TikTok's converters from a post to its play model load. */
internal const val PLAY_MODEL_LABEL = "awemeToVideoUrlModel"

/**
 * TikTok's converter from a post to the model playing and preloading both start from (X.0663.LJFF
 * on 48.1.3). A post's line in the diagnostics comes from here (#463).
 */
internal object PlayModelFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = PLAY_MODEL,
    parameters = listOf(AWEME),
    strings = listOf(PLAY_MODEL_LABEL),
)

/**
 * The same converter with a scene and a language (X.0663.LJI on 48.1.3), which also sets the
 * language a dub is picked by and hands the player the post's dub tracks.
 */
internal object DubbedPlayModelFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = PLAY_MODEL,
    parameters = listOf(AWEME, "Ljava/lang/String;", "Ljava/lang/String;"),
    strings = listOf(PLAY_MODEL_LABEL),
)

/**
 * Hands the post to the extension first thing, so the diagnostics name which sound it plays and
 * why. A range call, since the post's register is past v15 in the big converter.
 */
internal fun MutableMethod.notePostAtEntry() {
    if (!AccessFlags.STATIC.isSet(accessFlags)) throw PatchException("$PATCH: the play model converter isn't static.")
    if (parameterTypes.firstOrNull()?.toString() != AWEME) throw PatchException("$PATCH: the play model converter doesn't take the post first.")
    if (isBranchTarget(0)) throw PatchException("$PATCH: a branch lands on the play model converter's first instruction.")
    addInstruction(0, "invoke-static/range {p0 .. p0}, $ORIGINAL_AUDIO->notePost(Ljava/lang/Object;)V")
}

/** The switch's own log label for the language of the video's undubbed stream. */
private const val ORIGINAL_LANGUAGE_LABEL = ", mOriginalLanguageCode="

/**
 * Where the switch keeps the original language: [holder], a field of the switch's class read
 * from `this`, and [original], the String field of the holder's class it logs after
 * [ORIGINAL_LANGUAGE_LABEL].
 */
internal data class AudioLanguageFields(val holder: FieldReference, val original: FieldReference)

private fun FieldReference.smali() = "$definingClass->$name:$type"

internal fun audioLanguageFields(switch: Method): AudioLanguageFields {
    val code = switch.implementation?.instructions?.toList() ?: emptyList()
    val label = code.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == ORIGINAL_LANGUAGE_LABEL
    }
    if (label < 0) throw PatchException("$PATCH: the audio language switch doesn't log its original language.")
    val original = code.drop(label + 1).firstNotNullOfOrNull { instruction ->
        if (instruction.opcode != Opcode.IGET_OBJECT) return@firstNotNullOfOrNull null
        ((instruction as ReferenceInstruction).reference as FieldReference).takeIf { it.type == "Ljava/lang/String;" }
    } ?: throw PatchException("$PATCH: the audio language switch's original language wasn't found.")
    val holders = code.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        ((instruction as ReferenceInstruction).reference as FieldReference).takeIf {
            it.definingClass == switch.definingClass && it.type == original.definingClass
        }
    }.distinctBy { it.smali() }
    val holder = holders.singleOrNull()
        ?: throw PatchException("$PATCH: expected one holder of the original language in the audio language switch, found ${holders.size}")
    return AudioLanguageFields(holder, original)
}

/**
 * Hands the language TikTok asks for, and the video's original one, to the extension first thing,
 * and goes on with the language it answers. v0 is free there, before the method's own code. Its
 * reads and the call are 4-bit forms, so the method's registers have to stay below v16.
 */
internal fun MutableMethod.passAudioLanguageThroughExtension(fields: AudioLanguageFields) {
    val registers = implementation!!.registerCount
    if (AccessFlags.STATIC.isSet(accessFlags)) throw PatchException("$PATCH: the audio language switch is static.")
    if (registers > 16) throw PatchException("$PATCH: the audio language switch uses v$registers registers, past its hook's reach.")
    if (registers - 2 < 1) throw PatchException("$PATCH: the audio language switch has no free register.")
    if (isBranchTarget(0)) throw PatchException("$PATCH: a branch lands on the audio language switch's first instruction.")
    addInstructions(
        0,
        """
            iget-object v0, p0, ${fields.holder.smali()}
            iget-object v0, v0, ${fields.original.smali()}
            invoke-static {p1, v0}, $ORIGINAL_AUDIO->audioLanguage(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
            move-result-object p1
        """,
    )
}

/** The key TikTok keeps the viewer's auto dubbing preference under on the phone. */
internal const val AUTO_DUBBING_KEY = "key_is_auto_dubbing_consumption_toggle_on_v2"
internal const val CAPTION_KEVA_SERVICE = "Lcom/ss/android/ugc/aweme/service/ICaptionKevaService;"
internal const val CAPTION_KEVA_SERVICE_IMPL = "Lcom/ss/android/ugc/aweme/service/CaptionKevaServiceImpl;"
internal const val CLA_COMBINE_SETTINGS = "Lcom/ss/android/ugc/aweme/setting/serverpush/model/ClaCombineSettings;"

private val isStatic: (Method, ClassDef) -> Boolean = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) }

/**
 * Where TikTok stores the viewer's auto dubbing preference on the phone (X.05GN.LJIILIIL on
 * 48.1.3), with the state's number (#463).
 */
internal object AutoDubbingStoreFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("I"),
    strings = listOf(AUTO_DUBBING_KEY),
    custom = isStatic,
)

/** TikTok's read of that preference, as its state (X.05GN.LIZIZ, an enum, on 48.1.3). */
internal object AutoDubbingStateFingerprint : Fingerprint(
    parameters = listOf(),
    strings = listOf(AUTO_DUBBING_KEY),
    custom = { method, _ -> AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType.startsWith("L") },
)

/** The caption service TikTok's auto dubbing toggle calls (X.05IK.LIZ on 48.1.3). */
internal object CaptionKevaServiceFingerprint : Fingerprint(
    returnType = CAPTION_KEVA_SERVICE,
    parameters = listOf(),
    // The getter casts what it loads to the service, so the type index finds it.
    filters = listOf(checkCast(CAPTION_KEVA_SERVICE)),
    custom = isStatic,
)

/**
 * The caption service's setter for the auto dubbing preference, the one TikTok's own toggle calls:
 * the only `(Z)V` method of [impl] that stores the state through [store] and sends it in a
 * [CLA_COMBINE_SETTINGS] (as show_auto_dubbing) with the account's settings. Answers its name,
 * which the [CAPTION_KEVA_SERVICE] interface declares too.
 */
internal fun autoDubbingSetter(impl: ClassDef, service: ClassDef, store: Method): String {
    val setters = impl.methods.filter { method ->
        method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf("Z") &&
            method.calls(store.definingClass, store.name, "V") &&
            method.implementation?.instructions?.any {
                it.opcode == Opcode.NEW_INSTANCE &&
                    ((it as ReferenceInstruction).reference as? TypeReference)?.type == CLA_COMBINE_SETTINGS
            } == true
    }
    val setter = setters.singleOrNull()
        ?: throw PatchException("$PATCH: expected one auto dubbing setter in $CAPTION_KEVA_SERVICE_IMPL, found ${setters.map { it.name }}")
    if (service.methods.none { it.name == setter.name && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("Z") }) {
        throw PatchException("$PATCH: $CAPTION_KEVA_SERVICE doesn't declare the auto dubbing setter ${setter.name}.")
    }
    return setter.name
}

private fun Method.calls(definingClass: String, name: String, returnType: String): Boolean =
    implementation?.instructions?.any { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.let {
            it.definingClass == definingClass && it.name == name && it.returnType == returnType
        } == true
    } == true

/**
 * Fills OriginalAudio's three stubs with TikTok's own calls, so no obfuscated name is written into
 * the extension: the state's enum name from [state], the service [getter] answers, and [setter]
 * called on that service with the switch's answer. The setter's stub is written with its two
 * parameters only: d8 gives a stub no register past them, so one used for scratch is the answer
 * itself (#463).
 */
internal fun MutableClass.fillAutoDubbingStubs(state: Method, getter: Method, setter: String) {
    fun stub(name: String) = methods.singleOrNull { it.name == name }
        ?: throw PatchException("$PATCH: the extension has no $name.")
    stub("tiktokDubbingState").addInstructions(
        0,
        """
            invoke-static { }, ${state.definingClass}->${state.name}()${state.returnType}
            move-result-object v0
            invoke-virtual { v0 }, Ljava/lang/Enum;->name()Ljava/lang/String;
            move-result-object v0
            return-object v0
        """,
    )
    stub("tiktokCaptionService").addInstructions(
        0,
        """
            invoke-static { }, ${getter.definingClass}->${getter.name}()$CAPTION_KEVA_SERVICE
            move-result-object v0
            return-object v0
        """,
    )
    stub("setTikTokDubbing").addInstructions(
        0,
        """
            check-cast p0, $CAPTION_KEVA_SERVICE
            invoke-interface { p0, p1 }, $CAPTION_KEVA_SERVICE->$setter(Z)V
            return-void
        """,
    )
}

/**
 * Runs [smali] for the returned register right before each return of a getter. Calls made from
 * it use a range because the returned register isn't guaranteed to be below v16.
 */
private fun MutableMethod.beforeEachReturn(getter: String, smali: (Int) -> String) {
    val returns = implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
    if (returns.isEmpty()) throw PatchException("$PATCH: the $getter getter has no return.")
    for ((index, instruction) in returns.sortedByDescending { it.index }) {
        addInstructions(index, smali((instruction as OneRegisterInstruction).registerA))
    }
}

/** Hands the dub track list to the extension right before it's returned. */
internal fun MutableMethod.passDubTracksThroughExtension() = beforeEachReturn("dub track") { register ->
    """
        invoke-static/range {v$register .. v$register}, $ORIGINAL_AUDIO->dubTracks(Ljava/util/List;)Ljava/util/List;
        move-result-object v$register
    """
}

/** Hands the dubbed copy to the extension, which takes it as a plain object, before it's returned. */
internal fun MutableMethod.passTranslatedVideoThroughExtension() = beforeEachReturn("translated video") { register ->
    """
        invoke-static/range {v$register .. v$register}, $ORIGINAL_AUDIO->translatedVideo(Ljava/lang/Object;)Ljava/lang/Object;
        move-result-object v$register
        check-cast v$register, $TRANSLATED_VIDEO
    """
}

@Suppress("unused")
val originalAudioPatch = bytecodePatch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Play original audio",
    description = "Plays videos and mini dramas with their original audio instead of TikTok's " +
        "AI dub in your app language. Captions and translations stay as they are. Starts off. " +
        "Turn it on in Metra settings > Playback.",
) {
    category("Playback")
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        val dubTracks = DubTracksFingerprint.method
        val translatedVideo = TranslatedVideoFingerprint.method
        val languageFields = audioLanguageFields(AudioLanguageSwitchFingerprint.originalMethod)
        val languageSwitch = AudioLanguageSwitchFingerprint.method
        val playModel = PlayModelFingerprint.method
        val dubbedPlayModel = DubbedPlayModelFingerprint.method
        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableOriginalAudio()V",
        )
        dubTracks.passDubTracksThroughExtension()
        translatedVideo.passTranslatedVideoThroughExtension()
        languageSwitch.passAudioLanguageThroughExtension(languageFields)
        playModel.notePostAtEntry()
        dubbedPlayModel.notePostAtEntry()

        val setter = autoDubbingSetter(
            classDefBy(CAPTION_KEVA_SERVICE_IMPL),
            classDefBy(CAPTION_KEVA_SERVICE),
            AutoDubbingStoreFingerprint.originalMethod,
        )
        mutableClassDefBy(ORIGINAL_AUDIO).fillAutoDubbingStubs(
            AutoDubbingStateFingerprint.originalMethod,
            CaptionKevaServiceFingerprint.originalMethod,
            setter,
        )
    }
}
