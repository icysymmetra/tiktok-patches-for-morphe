/*
 * Forked from:
 * https://gitlab.com/ReVanced/revanced-patches/-/blob/main/patches/src/main/kotlin/app/revanced/patches/tiktok/interaction/speed/PlaybackSpeedPatch.kt
 */
package app.morphe.patches.tiktok.interaction.speed

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.theme.declaredVersions
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.shared.OnRenderFirstFrameFingerprint
import app.morphe.patches.tiktok.interaction.blockauthor.PlayerProgressAidFingerprint
import app.morphe.patches.tiktok.interaction.cleardisplay.OnRenderFirstFrameBodyFingerprint
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.cloneMutable
import app.morphe.patcher.util.getReference
import app.morphe.util.implementationOrPatchException
import app.morphe.util.sameBodiedOrPatchException
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION = "Lapp/morphe/extension/tiktok/speed/PlaybackSpeedPatch;"
private const val AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"
private const val VIEW = "Landroid/view/View;"
private const val BASE_SHARE_PACKAGE = "Lcom/ss/android/ugc/aweme/share/base/model/BaseSharePackage;"

/**
 * The no-argument PlayerController getter the first-frame body reads the video from. The class
 * has three public no-argument Aweme getters on every declared build and the body calls one of
 * them, so the body is what names it.
 */
internal fun Method.firstFrameAwemeGetter(): MethodReference =
    implementationOrPatchException("Playback speed").instructions.mapNotNull {
        it.getReference<MethodReference>()
    }.filter {
        it.definingClass == definingClass && it.parameterTypes.isEmpty() && it.returnType == AWEME
    }.distinctBy { it.toString() }
        .singleOrPatchException("Playback speed: first-frame Aweme getter")

/**
 * The static fields the speed selection method writes before its first branch: the selected
 * video and the two current-speed floats. Reading them off the writes is what keeps this
 * working when R8 renames them.
 */
internal fun Method.speedSelectionWrites(): List<FieldReference> =
    implementationOrPatchException("Playback speed").instructions.takeWhile {
        !it.opcode.name.startsWith("if-")
    }.filter { it.opcode == Opcode.SPUT || it.opcode == Opcode.SPUT_OBJECT }
        .mapNotNull { it.getReference<FieldReference>() }
        .filter { it.definingClass == definingClass }

/**
 * The body of the bridge that hands a speed to the player of the video on screen: what the
 * first-frame bridge does once it has picked a speed, with the speed passed in (p1) and the
 * controller (p0) in place of the first frame's own. The two free registers are v0 and v1, since
 * the bridge is cloned with two more than the stub has.
 */
internal fun liveSpeedBridgeBody(
    controller: String,
    awemeGetter: MethodReference,
    currentAwemeField: FieldReference,
    speedFields: List<FieldReference>,
    setSpeed: MethodReference,
): String = """
    check-cast p0, $controller
    invoke-virtual/range {p0 .. p0}, $awemeGetter
    move-result-object v0
    sput-object v0, $currentAwemeField
    ${speedFields.joinToString("\n") { "sput p1, $it" }}
    invoke-virtual/range {p0 .. p1}, $setSpeed
    return-void
"""

/** The live speed change's hook site and the two extension stubs it fills in. */
private class LiveSpeedSites(val progress: MutableMethod, val setter: MutableMethod, val aweme: MutableMethod)

private const val HOLD_HUD = "Lapp/morphe/extension/tiktok/speed/HoldSpeedHud;"

/**
 * Where the hold gesture's press or release gets past its own guard: the method opens by reading
 * the component's "held" flag and returning when it is already in the state the call is for, and
 * then writes the flag. The index after that write is where a hook runs once per real press or
 * release.
 */
internal fun Method.holdGuardEnd(what: String): Int {
    val instructions = implementationOrPatchException("Playback speed").instructions.toList()
    val guard = instructions.firstOrNull()?.takeIf { it.opcode == Opcode.IGET_BOOLEAN }
        ?.getReference<FieldReference>()?.takeIf { it.definingClass == definingClass }
        ?: throw PatchException("Playback speed: $what no longer opens on its held flag.")
    val write = instructions.indexOfFirst {
        it.opcode == Opcode.IPUT_BOOLEAN && it.getReference<FieldReference>() == guard
    }
    if (write < 0) throw PatchException("Playback speed: $what no longer writes its held flag.")
    return write + 1
}

/**
 * The hold gesture's own apply call, the one its press plays the hold speed with: the press's
 * only (F)V call on its own class.
 */
internal fun Method.holdApplyCall(): MethodReference =
    implementationOrPatchException("Playback speed").instructions.filter {
        it.opcode == Opcode.INVOKE_VIRTUAL
    }.mapNotNull { it.getReference<MethodReference>() }.filter {
        it.definingClass == definingClass && it.parameterTypes == listOf("F") && it.returnType == "V"
    }.distinctBy { it.toString() }.singleOrPatchException("Playback speed: the hold gesture's apply call")

/** Slide to change the hold speed: the touch listener, the apply call and the extension stub. */
private class HoldHudSites(
    val touch: MutableMethod,
    val apply: MethodReference,
    val stub: MutableMethod,
    val pullDown: MutableMethod,
)

/** Letting go on a new speed while locked: the extension stub and what it writes. */
private class HoldLockSites(val stub: MutableMethod, val kept: FieldReference, val state: HoldLockState)

/** Up and down for the speed: TikTok's pull-down lock state and the extension stub that drives it. */
private class HoldAxisSites(val state: MutableMethod, val stub: MutableMethod)

/** The body of the bridge that makes the release lock [kept]'s new value, as if a pull had armed it. */
internal fun holdLockArmBody(gesture: String, kept: FieldReference, state: HoldLockState): String = """
    check-cast p0, $gesture
    iput p1, p0, $kept
    invoke-virtual/range {p0 .. p0}, ${state.getter}
    move-result-object v0
    if-eqz v0, :no_lock_state
    const/4 v1, 0x1
    iput-boolean v1, v0, ${state.first}
    iput-boolean v1, v0, ${state.second}
    :no_lock_state
    return-void
"""

/** The body of the bridge that answers which video a PlayerController has, for the same getter. */
internal fun liveAwemeBridgeBody(controller: String, awemeGetter: MethodReference): String = """
    check-cast p0, $controller
    invoke-virtual/range {p0 .. p0}, $awemeGetter
    move-result-object v0
    return-object v0
"""

@Suppress("unused")
val playbackSpeedPatch = bytecodePatch(
    name = "Playback speed",
    description = "Remembers the speed you picked for the next video, and lets you set a " +
        "default speed, add speeds up to 3x to the menu and choose the speed for press and hold. " +
        "On by default. Turn it off in Metra settings > App behavior.",
    default = true,
) {
    category("Playback")
    dependsOn(settingsPatch, sharedExtensionPatch)

    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        // The live speed gesture's hook and bridges are resolved before the first write below, so
        // a build that lost one of them leaves nothing half patched. They're an add-on: on a build
        // nobody has checked, a miss leaves the live change out with a note and the rest of the
        // patch goes on. On a declared one LiveSpeedAnchorsTest holds them, so a miss fails it.
        val liveExtension = mutableClassDefBy(EXTENSION)
        val live = try {
            val progress = PlayerProgressAidFingerprint.method
            check(!AccessFlags.STATIC.isSet(progress.accessFlags)) {
                "Playback speed: ${progress.name} became static, so p0 is not the player."
            }
            check(progress.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;") {
                "Playback speed: ${progress.name} no longer takes the video id first, so p1 is not it."
            }
            // The live bridge casts the reporting player to the first frame's controller class.
            check(progress.definingClass == OnRenderFirstFrameBodyFingerprint.method.definingClass) {
                "Playback speed: the progress report sits on ${progress.definingClass}, not on the first " +
                    "frame's ${OnRenderFirstFrameBodyFingerprint.method.definingClass}."
            }
            val liveSetter = liveExtension.methods.filter { it.name == "setNativeSpeed" }
                .singleOrPatchException("Playback speed: extension setNativeSpeed bridge")
            val liveAweme = liveExtension.methods.filter { it.name == "nativeAweme" }
                .singleOrPatchException("Playback speed: extension nativeAweme bridge")
            check(
                AccessFlags.STATIC.isSet(liveSetter.accessFlags) && liveSetter.returnType == "V" &&
                    liveSetter.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "F"),
            ) { "Playback speed: the extension's setNativeSpeed stub is not static (Object, float)V." }
            check(
                AccessFlags.STATIC.isSet(liveAweme.accessFlags) && liveAweme.returnType == AWEME &&
                    liveAweme.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;"),
            ) { "Playback speed: the extension's nativeAweme stub is not static (Object)Aweme." }
            LiveSpeedSites(progress, liveSetter, liveAweme)
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out the live speed change on ${packageMetadata.versionName}: ${problem.message}")
            null
        }

        // Slide to change the hold speed (#248) is the same kind of add-on, and it needs the live
        // change's progress hook, which tells it when the video on screen changes.
        val holdHud = try {
            checkNotNull(live) { "Playback speed: the live speed change it builds on was left out." }
            val press = EdgeSpeedupPressFingerprint.method
            press.holdGuardEnd("the hold gesture's press")
            EdgeSpeedupReleaseFingerprint.method.holdGuardEnd("the hold gesture's release")
            val apply = press.holdApplyCall()
            val component = mutableClassDefBy(press.definingClass)
            check(
                AccessFlags.PUBLIC.isSet(component.accessFlags) && component.methods.any {
                    it.name == apply.name && it.parameterTypes == apply.parameterTypes && AccessFlags.PUBLIC.isSet(it.accessFlags)
                },
            ) { "Playback speed: the hold gesture's apply call is not public, so the extension cannot make it." }
            val touch = EdgeSpeedupTouchFingerprint.method
            check(!AccessFlags.STATIC.isSet(touch.accessFlags)) {
                "Playback speed: the hold gesture's onTouch became static, so p2 is not the event."
            }
            val pullDown = EdgeSpeedupPullDownFingerprint.method
            check(!AccessFlags.STATIC.isSet(pullDown.accessFlags)) {
                "Playback speed: the hold's pull-down signal became static, so p1 is not the flag."
            }
            val stub = mutableClassDefBy(HOLD_HUD).methods.filter { it.name == "applyNative" }
                .singleOrPatchException("Playback speed: extension applyNative bridge")
            check(
                AccessFlags.STATIC.isSet(stub.accessFlags) && stub.returnType == "V" &&
                    stub.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "F"),
            ) { "Playback speed: the extension's applyNative stub is not static (Object, float)V." }
            HoldHudSites(touch, apply, stub, pullDown)
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out sliding the hold speed on ${packageMetadata.versionName}: ${problem.message}")
            null
        }

        // Letting go on a new speed while the video is locked locks that speed (#248). It builds on
        // the slide, and on a build nobody has checked a miss only leaves this part out.
        val holdLock = try {
            checkNotNull(holdHud) { "Playback speed: the slide it builds on was left out." }
            val kept = EdgeSpeedupPressFingerprint.method.holdSpeedKept()
            val state = EdgeSpeedupReleaseFingerprint.method.holdLockState()
            openHoldLockMembers(kept.field, state)
            val stub = mutableClassDefBy(HOLD_HUD).methods.filter { it.name == "armLockNative" }
                .singleOrPatchException("Playback speed: extension armLockNative bridge")
            check(
                AccessFlags.STATIC.isSet(stub.accessFlags) && stub.returnType == "V" &&
                    stub.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "F"),
            ) { "Playback speed: the extension's armLockNative stub is not static (Object, float)V." }
            HoldLockSites(stub, kept.field, state)
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out locking a slid speed on ${packageMetadata.versionName}: ${problem.message}")
            null
        }

        // Up and down for the hold speed, with a sideways slide for the lock (#248). It builds on
        // the slide too: a stub makes TikTok's pull-down lock state take the sideways slide, and a
        // hook at the state's top answers in place of the finger's depth while that's chosen.
        val holdAxis = try {
            val hud = checkNotNull(holdHud) { "Playback speed: the slide it builds on was left out." }
            val state = mutableClassDefBy(hud.pullDown.definingClass).holdPullState(hud.pullDown)
            val stub = mutableClassDefBy(HOLD_HUD).methods.filter { it.name == "pullNative" }
                .singleOrPatchException("Playback speed: extension pullNative bridge")
            check(
                AccessFlags.STATIC.isSet(stub.accessFlags) && stub.returnType == "V" &&
                    stub.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "Z"),
            ) { "Playback speed: the extension's pullNative stub is not static (Object, boolean)V." }
            HoldAxisSites(state as MutableMethod, stub)
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out sliding the hold speed up and down on ${packageMetadata.versionName}: ${problem.message}")
            null
        }

        val selection = PlaybackSpeedSelectionBoundaryFingerprint.method
        check(AccessFlags.STATIC.isSet(selection.accessFlags)) {
            "Playback speed: ${selection.name} is no longer static, so p0 is not the speed."
        }
        selection.addInstruction(
            0,
            "invoke-static/range {p0 .. p3}, $EXTENSION->onSelection(F${AWEME}Ljava/lang/String;Ljava/lang/String;)V",
        )

        val controllerSetSpeed = PlayerControllerSetSpeedFingerprint.method
        val playerManagerSetSpeed = controllerSetSpeed.playerManagerSpeedBoundary() ?: throw PatchException(
            "Playback speed: player-manager speed boundary was not resolved.",
        )

        val playerControllerClass = mutableClassDefBy(controllerSetSpeed.definingClass)
        val transitionResetCandidates = playerControllerClass.methods.filter { method ->
            method.parameterTypes == listOf(
                "Lcom/ss/android/ugc/aweme/feed/model/Aweme;",
                "Z",
            ) && method.returnType == "V" && method.implementation?.instructions?.count { instruction ->
                instruction.getReference<MethodReference>() == playerManagerSetSpeed
            } == 3
        }
        val transitionReset = transitionResetCandidates.singleOrPatchException(
            "Playback speed: three-branch feed transition reset",
        )

        val transitionCallers = playerControllerClass.methods.filter { method ->
            val instructions = method.implementation?.instructions ?: return@filter false
            val callsTransitionReset = instructions.any { instruction ->
                instruction.getReference<MethodReference>()?.let { reference ->
                    reference.definingClass == transitionReset.definingClass &&
                        reference.name == transitionReset.name &&
                        reference.parameterTypes == transitionReset.parameterTypes &&
                        reference.returnType == transitionReset.returnType
                } == true
            }
            callsTransitionReset && instructions.any { instruction ->
                instruction.getReference<MethodReference>() == playerManagerSetSpeed
            }
        }
        if (transitionCallers.isEmpty()) {
            throw PatchException(
                "Playback speed: no feed transition caller with a direct speed write was found.",
            )
        }

        (listOf(transitionReset) + transitionCallers).forEach { method ->
            val directCalls = method.implementationOrPatchException("Playback speed").instructions
                .withIndex().mapNotNull { (index, instruction) ->
                if (instruction.getReference<MethodReference>() != playerManagerSetSpeed) {
                    return@mapNotNull null
                }
                val speedRegister = when (instruction) {
                    is FiveRegisterInstruction -> instruction.registerD
                    is RegisterRangeInstruction -> instruction.startRegister + 1
                    else -> throw PatchException(
                        "Playback speed: unsupported feed transition speed invocation shape.",
                    )
                }
                index to speedRegister
            }
            directCalls.asReversed().forEach { (index, speedRegister) ->
                method.addInstructions(
                    index,
                    """
                        invoke-static/range {v$speedRegister .. v$speedRegister}, $EXTENSION->preserveTransitionSpeed(F)F
                        move-result v$speedRegister
                    """,
                )
            }
        }

        check(!AccessFlags.STATIC.isSet(transitionReset.accessFlags)) {
            "Playback speed: ${transitionReset.name} became static, so p1 is not the video."
        }
        transitionReset.addInstruction(0, "invoke-static/range {p1 .. p1}, $EXTENSION->beginVideo($AWEME)V")

        val frame = OnRenderFirstFrameBodyFingerprint.method
        // Keep native menu highlighting and its same-speed guard aligned with the player.
        val stateWrites = selection.speedSelectionWrites()
        val currentAwemeField = stateWrites.filter { it.type == AWEME }
            .singleOrPatchException("Playback speed: selected-video state field")
        val speedFields = stateWrites.filter { it.type == "F" }.distinctBy { it.toString() }
        check(speedFields.size == 2) {
            "Playback speed: expected two float fields written before the first branch of " +
                "${selection.name}, found ${speedFields.size}."
        }
        check(mutableClassDefBy(selection.definingClass).fields.filter { field ->
            stateWrites.any { it.name == field.name }
        }.all { AccessFlags.PUBLIC.isSet(it.accessFlags) }) {
            "Playback speed: the state fields on ${selection.definingClass} are not all public, " +
                "so the extension cannot read them."
        }
        val awemeGetter = frame.firstFrameAwemeGetter()
        val extension = mutableClassDefBy(EXTENSION)
        val original = extension.methods.filter { it.name == "onFirstFrame" }
            .singleOrPatchException("Playback speed: extension onFirstFrame bridge")
        val bridge = original.cloneMutable(additionalRegisters = 2)
        extension.methods.remove(original)
        extension.methods.add(bridge)
        bridge.addInstructions(0, """
            check-cast p0, ${frame.definingClass}
            invoke-virtual/range {p0 .. p0}, $awemeGetter
            move-result-object v0
            invoke-static/range {v0 .. v0}, $EXTENSION->getPlaybackSpeedForVideo($AWEME)F
            move-result v1
            sput-object v0, $currentAwemeField
            ${speedFields.joinToString("\n") { "sput v1, $it" }}
            move-object/from16 v0, p0
            invoke-virtual/range {v0 .. v1}, $controllerSetSpeed
            return-void
        """)

        OnRenderFirstFrameFingerprint.method.addInstruction(
            0,
            "invoke-static/range {p0 .. p0}, $EXTENSION->onFirstFrame(Ljava/lang/Object;)V",
        )

        // A live speed change, for the edge swipe set to Speed, reaches TikTok's player only
        // through bytecode as well, in the same shape as the first-frame bridge: a controller and
        // a speed in, the native selection state brought along, the controller's setSpeed called.
        // Which controller is on screen is the progress report's to say (a preloaded neighbour
        // can draw its first frame early), so that report hands the extension its controller.
        if (live != null) {
            val liveSetterBridge = live.setter.cloneMutable(additionalRegisters = 2)
            liveExtension.methods.remove(live.setter)
            liveExtension.methods.add(liveSetterBridge)
            liveSetterBridge.addInstructions(
                0,
                liveSpeedBridgeBody(frame.definingClass, awemeGetter, currentAwemeField, speedFields, controllerSetSpeed),
            )
            val liveAwemeBridge = live.aweme.cloneMutable(additionalRegisters = 2)
            liveExtension.methods.remove(live.aweme)
            liveExtension.methods.add(liveAwemeBridge)
            liveAwemeBridge.addInstructions(0, liveAwemeBridgeBody(frame.definingClass, awemeGetter))
            live.progress.addInstruction(
                0,
                "invoke-static/range {p0 .. p1}, $EXTENSION->onPlayerProgress(Ljava/lang/Object;Ljava/lang/String;)V",
            )
            SettingsStatusLoadFingerprint.method.addInstruction(
                0,
                "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLiveSpeed()V",
            )
        }

        // Resolve the menu's lazy Float-list factory from its own constructor references.
        val menuClass = mutableClassDefBy(PlaybackSpeedMenuFingerprint.method.definingClass)
        val factoryOwners = menuClass.methods.filter { it.name == "<init>" }.flatMap { method ->
            method.implementationOrPatchException("Playback speed").instructions
                .mapNotNull { it.getReference<MethodReference>() }
        }.filter {
            it.parameterTypes == listOf("I") && it.returnType == it.definingClass &&
                it.definingClass.startsWith("Lkotlin/jvm/internal/")
        }.map { it.definingClass }.distinct()
        val expected = listOf(0.5f, 1f, 1.5f, 2f, 3f).map { it.toRawBits() }
        val factories = factoryOwners.flatMap { mutableClassDefBy(it).methods }.filter { method ->
            method.returnType == "Ljava/lang/Object;" && AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.implementation?.instructions?.filterIsInstance<NarrowLiteralInstruction>()
                    ?.map { it.narrowLiteral }?.containsAll(expected) == true
        }
        // 46.9.3 carries this body twice on one lambda class, invoke$328 and invoke$851, with
        // identical instructions: R8 outlined the same lambda once per call site. Both hand back
        // the same speed list and the menu reaches one of them, so refusing on the count would
        // have taken the patch down over a duplicate of itself. Two bodies that are not the same
        // body are a different matter and still refuse, because then this would be guessing
        // which one the menu means.
        factories.sameBodiedOrPatchException("Playback speed: menu list factory").forEach { factory ->
            val returns = factory.implementationOrPatchException("Playback speed").instructions
                .withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
            check(returns.isNotEmpty()) {
                "Playback speed: the menu list factory returns no object to replace."
            }
            returns.asReversed().forEach { (index, instruction) ->
                val register = (instruction as OneRegisterInstruction).registerA
                factory.addInstructionsAtControlFlowLabel(index, """
                    invoke-static/range {v$register .. v$register}, $EXTENSION->menuSpeeds(Ljava/lang/Object;)Ljava/lang/Object;
                    move-result-object v$register
                """)
            }
        }
        // TikTok's speed menu toast names the nearest built-in speed for a custom one: the click
        // handler picks the label by exact value (only 0.5, 1.5, 2 and 3 have their own) and
        // formats "Playing at %s speed", so 2.5x reads "Playing at 2x speed". Where the label goes
        // into the format's one argument the chosen speed field is also still in hand, so the label
        // is reworded to the speed there. Of the class's three (View, BaseSharePackage) methods the
        // other two are trivial delegators; the handler is the one that reads the speed and builds
        // the toast's single format argument.
        val speedField = menuClass.fields.filter { it.type == "F" }
            .singleOrPatchException("Playback speed: the speed menu class's float speed field")
        fun readsSpeed(instruction: com.android.tools.smali.dexlib2.iface.instruction.Instruction) =
            instruction.opcode == Opcode.IGET && instruction.getReference<FieldReference>()?.let {
                it.definingClass == speedField.definingClass && it.name == speedField.name && it.type == "F"
            } == true
        val toastHandler = menuClass.methods.filter { method ->
            method.parameterTypes == listOf(VIEW, BASE_SHARE_PACKAGE) && method.returnType == "V" &&
                method.implementation?.instructions?.count { it.opcode == Opcode.APUT_OBJECT } == 1 &&
                method.implementation!!.instructions.any(::readsSpeed)
        }.singleOrPatchException("Playback speed: the speed menu toast handler")
        val toastInstructions = toastHandler.implementationOrPatchException("Playback speed").instructions.toList()
        val speedRegister = toastInstructions.filter(::readsSpeed)
            .singleOrPatchException("Playback speed: the menu toast's speed field read")
            .let { (it as OneRegisterInstruction).registerA }
        val labelPut = toastInstructions.withIndex().filter { it.value.opcode == Opcode.APUT_OBJECT }
            .singleOrPatchException("Playback speed: the menu toast's format argument")
        val labelRegister = (labelPut.value as ThreeRegisterInstruction).registerA
        if (labelRegister > 15 || speedRegister > 15) {
            throw PatchException("Playback speed: the menu toast's registers no longer fit a short call.")
        }
        toastHandler.addInstructions(
            labelPut.index,
            """
                invoke-static {v$labelRegister, v$speedRegister}, $EXTENSION->menuSpeedText(Ljava/lang/String;F)Ljava/lang/String;
                move-result-object v$labelRegister
            """,
        )

        // The hold gesture plays at a literal 2x (upstream #52): one 2.0f in the press method,
        // feeding the apply call and the "already at 2x" lock state, and two in the release
        // method, one for the speed-up telemetry and one the pull-down lock applies and
        // persists through the selection boundary. Every one of them goes through the hold
        // speed row, so press, lock and telemetry agree on the number, and so do TikTok's own
        // words for the hold: the two banners and the lock toast (HoldSpeed.kt).
        val press = EdgeSpeedupPressFingerprint.method
        val release = EdgeSpeedupReleaseFingerprint.method
        press.routeThroughHoldSpeed(press.holdSpeedLiterals("the hold gesture's press method"))
        release.routeThroughHoldSpeed(release.holdSpeedLiterals("the hold gesture's release method"))
        rewordHoldSpeedToasts(release)
        val lockShow = rewordHoldSpeedBanners(HoldBannerReceiverFingerprint.method)

        // The press keeps the video's speed from TikTok's own lookup, which says 1x on a video this
        // patch carried a speed to, so a pull on a carried lock locked it again instead of letting
        // go (#485). The extension hands it the speed the video plays at. Before the hold HUD's
        // hook below, which reads the same register right after the write.
        try {
            press.routeKeptSpeedThroughPlayingSpeed()
        } catch (problem: PatchException) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out the playing speed for the hold on ${packageMetadata.versionName}: ${problem.message}")
        }

        // Undoing the lock plays a literal 1x, "Back to normal speed"; with a default speed on,
        // normal is the default (#248). An add-on like the live change, so only a declared build
        // has to have it.
        try {
            release.routeThroughUnlockSpeed(release.unlockSpeedLiteral())
        } catch (problem: PatchException) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out the default speed on unlock on ${packageMetadata.versionName}: ${problem.message}")
        }

        // The menu's message and the hold's three show through the extension, so a switch can leave
        // them out (#248). The same kind of add-on.
        try {
            routeSpeedToastShows(release, toastHandler)
            SettingsStatusLoadFingerprint.method.addInstruction(
                0,
                "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableHideSpeedToasts()V",
            )
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out hiding the speed messages on ${packageMetadata.versionName}: ${problem.message}")
        }

        // Slide to change the hold speed: the press and release tell the extension a hold began
        // and ended (past their guards, so once each), the touch listener hands it the finger's
        // moves, the pull-down signal says when a lock is armed, its stub plays a slid speed
        // through the gesture's own apply call, and the lock banner gives way to the bubble.
        if (holdHud != null) {
            holdHud.stub.addInstructions(0, """
                check-cast p0, ${press.definingClass}
                invoke-virtual {p0, p1}, ${holdHud.apply}
                return-void
            """)
            press.addInstruction(
                press.holdGuardEnd("the hold gesture's press"),
                "invoke-static/range {p0 .. p0}, $HOLD_HUD->onHoldPress(Ljava/lang/Object;)V",
            )
            // The speed before the hold says whether this video counts as locked: the press hands
            // it over right where it keeps it, and the stub rewrites it and arms the lock for a
            // release on a new speed.
            if (holdLock != null) {
                val kept = press.holdSpeedKept()
                press.addInstruction(
                    kept.index + 1,
                    "invoke-static/range {v${kept.register} .. v${kept.register}}, $HOLD_HUD->onHoldFrom(F)V",
                )
                val holdClass = mutableClassDefBy(HOLD_HUD)
                val armBridge = holdLock.stub.cloneMutable(additionalRegisters = 2)
                holdClass.methods.remove(holdLock.stub)
                holdClass.methods.add(armBridge)
                armBridge.addInstructionsWithLabels(0, holdLockArmBody(press.definingClass, holdLock.kept, holdLock.state))
            }
            release.addInstruction(
                release.holdGuardEnd("the hold gesture's release"),
                "invoke-static {}, $HOLD_HUD->onHoldRelease()V",
            )
            holdHud.touch.addInstruction(
                0,
                "invoke-static/range {p2 .. p2}, $HOLD_HUD->onHoldTouch(Landroid/view/MotionEvent;)V",
            )
            // The flag goes over as an int: a boolean register passes for one, and a Z parameter
            // on an extension hook is refused.
            holdHud.pullDown.addInstruction(
                0,
                "invoke-static/range {p1 .. p1}, $HOLD_HUD->onPullDown(I)V",
            )
            // The state's flag goes over as an int and comes back a boolean, which its one branch
            // reads; the stub hands it the sideways slide the way the touch listener hands it depth.
            if (holdAxis != null) {
                val state = holdAxis.state
                holdAxis.stub.addInstructions(0, """
                    check-cast p0, ${state.definingClass}
                    invoke-virtual {p0, p1}, ${state.definingClass}->${state.name}(Z)V
                    return-void
                """)
                state.addInstructions(0, """
                    invoke-static/range {p1 .. p1}, $HOLD_HUD->pullState(I)Z
                    move-result p1
                """)
                SettingsStatusLoadFingerprint.method.addInstruction(
                    0,
                    "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableHoldSpeedAxis()V",
                )
            }
            SettingsStatusLoadFingerprint.method.addInstruction(
                0,
                "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableHoldSpeedSlide()V",
            )
        }

        // The lock prompt's show ends in the extension, which hides it for the slide's bubble or
        // gives See-through lock prompt the floating bar's edge, and its fill pickers' colors go
        // through the extension too (#587). Each part is checked before it goes in, so a build
        // that leaves the show out keeps TikTok's prompt (beside the bubble, with the slide on),
        // and one that leaves the pickers out keeps the switch off the page.
        val lockPromptPickers = try {
            lockPromptFillPickers(lockShow, mutableClassDefBy(lockShow.definingClass).methods)
        } catch (problem: PatchException) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out the see-through lock prompt on ${packageMetadata.versionName}: ${problem.message}")
            null
        }
        try {
            lockShow.endHoldLockBannerShowInExtension()
            lockPromptPickers?.forEach { it.routeLockPromptFill() }
            if (lockPromptPickers != null) {
                SettingsStatusLoadFingerprint.method.addInstruction(
                    0,
                    "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableSeeThroughLockPrompt()V",
                )
            }
        } catch (problem: PatchException) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Playback speed] Left out the hold lock banner's hook on ${packageMetadata.versionName}: ${problem.message}")
        }

        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enablePlaybackSpeed()V")
    }
}
