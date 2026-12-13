/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.patches.tiktok.misc.foldable

import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.getReference
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.patches.tiktok.misc.theme.declaredVersions
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION = "Lapp/morphe/extension/tiktok/foldable/FoldableSplitView;"
private const val FEED_ACTIVITY = "Lcom/ss/android/ugc/aweme/main/MainActivity;"
private object LiveCheck : Fingerprint(
    strings = listOf("isOptCommentSplit"), returnType = "Z",
    parameters = listOf("Landroid/app/Activity;", "Landroid/content/res/Configuration;"),
)
private object ContainerCheck : Fingerprint(
    strings = listOf("isOptSplitContainer"), returnType = "Z", parameters = emptyList(),
)

internal const val SPLIT_CONTAINER_MANAGER = "Lcom/ss/android/ugc/aweme/tablet/impl/business/split/split/SplitContainerManager;"

/**
 * The feed fragment's view builder, which registers the feed's split container under a "HOME_"
 * key. Its class is renamed on every build (06ws on 47.1.4, 06wG on 47.4.3).
 */
internal object FeedSplitContainerFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Lcom/bytedance/ies/uikit/base/AbsFragment;", "Landroid/view/LayoutInflater;"),
    strings = listOf("HOME_"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            definingClass = SPLIT_CONTAINER_MANAGER,
        ),
    ),
)

internal fun Method.registersSplitContainer(): Boolean = implementation?.instructions?.any { instruction ->
    instruction.opcode == Opcode.INVOKE_STATIC && instruction.getReference<MethodReference>()?.let {
        it.definingClass == SPLIT_CONTAINER_MANAGER && it.parameterTypes.firstOrNull()?.toString() == "Ljava/lang/String;"
    } == true
} == true

/**
 * The read of the server value the feed compares with -1 before it registers its split
 * container: `sget-wide`, then `const-wide/16 -1`, then a `cmp-long` of the two. Anything other
 * than one such read, ahead of the registration, fails the patch.
 */
internal fun Method.splitContainerInitRead(): Int {
    val instructions = implementation?.instructions?.toList()
        ?: throw PatchException("Split view: $definingClass->$name has no implementation.")
    val reads = instructions.indices.filter { i ->
        val read = instructions[i]
        val minusOne = instructions.getOrNull(i + 1)
        val compare = instructions.getOrNull(i + 2)
        read.opcode == Opcode.SGET_WIDE &&
            minusOne?.opcode == Opcode.CONST_WIDE_16 && (minusOne as WideLiteralInstruction).wideLiteral == -1L &&
            compare?.opcode == Opcode.CMP_LONG && (compare as ThreeRegisterInstruction).let {
                val value = (read as OneRegisterInstruction).registerA
                val literal = (minusOne as OneRegisterInstruction).registerA
                setOf(it.registerB, it.registerC) == setOf(value, literal)
            }
    }
    val read = reads.singleOrNull() ?: throw PatchException(
        "Split view: the feed compares ${reads.size} server values with -1 before its split container, not one.",
    )
    val registration = instructions.indexOfFirst {
        it.opcode == Opcode.INVOKE_STATIC && it.getReference<MethodReference>()?.definingClass == SPLIT_CONTAINER_MANAGER
    }
    if (registration < read) throw PatchException("Split view: the feed registers no split container after it reads the server value.")
    return read
}

/**
 * Passes the server value through the extension right after it is read (#26). TikTok's server
 * sends 1, and the feed then registers its split container only on a tablet, so on a wide phone
 * window the comments opened over the video though both checks answered yes.
 */
internal fun MutableMethod.registerSplitContainerOnWideWindows(read: Int) {
    val value = getInstruction<OneRegisterInstruction>(read).registerA
    addInstructions(read + 1, """
        invoke-static/range { v$value .. v${value + 1} }, $EXTENSION->splitContainerInit(J)J
        move-result-wide v$value
    """)
}

internal const val SPLIT_DRAWER = "Lcom/ss/android/ugc/aweme/tablet/impl/business/split/split/DrawerLayout;"
private const val VIEW = "Landroid/view/View;"

/** The window sizes, in dp, TikTok's comments panel width steps at: 800 to 1199, 1200 to 1599, 1600 up. */
private val SPLIT_PANEL_BREAKPOINTS = setOf(800L, 1199L, 1200L, 1599L, 1600L)

/**
 * TikTok's comments panel width for its split and its landscape comment page, in pixels (#589):
 * a static `()I` that takes the window's longer side from `Math.max` and steps at the
 * [SPLIT_PANEL_BREAKPOINTS], 0x7fffffff being the open top of the last step. X/06qp.LIZJ on 48.0.4.
 */
internal fun Method.isSplitPanelWidth(): Boolean {
    if (!AccessFlags.STATIC.isSet(accessFlags) || returnType != "I" || parameterTypes.isNotEmpty()) return false
    val instructions = implementation?.instructions?.toList() ?: return false
    val literals = instructions.mapNotNullTo(HashSet()) { (it as? WideLiteralInstruction)?.wideLiteral }
    return literals.containsAll(SPLIT_PANEL_BREAKPOINTS) && Int.MAX_VALUE.toLong() in literals &&
        instructions.any { instruction ->
            instruction.opcode == Opcode.INVOKE_STATIC &&
                instruction.getReference<MethodReference>()?.toString() == "Ljava/lang/Math;->max(II)I"
        }
}

internal object SplitPanelWidthFingerprint : Fingerprint(
    returnType = "I",
    parameters = emptyList(),
    custom = { method, _ -> method.isSplitPanelWidth() },
)

/** Hands each width TikTok worked out to the extension, which may give Comment panel width's instead (#589). */
internal fun MutableMethod.routeSplitPanelWidth() {
    val returns = implementation!!.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN }
        .map { it.index to (it.value as OneRegisterInstruction).registerA }
    if (returns.isEmpty()) throw PatchException("Split view: $definingClass->$name never returns a width.")
    returns.asReversed().forEach { (index, register) ->
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range {v$register .. v$register}, $EXTENSION->panelWidth(I)I
                move-result v$register
            """,
        )
    }
}

/** The register number of the method's one View parameter, or null. */
internal fun Method.viewParameterRegister(): Int? {
    val types = parameterTypes.map(CharSequence::toString)
    if (types.count { it == VIEW } != 1) return null
    val registers = implementation?.registerCount ?: return null
    var register = registers - numberOfParameterRegisters + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    for (type in types) {
        if (type == VIEW) return register
        register += if (type == "J" || type == "D") 2 else 1
    }
    return null
}

/** The field of its own class an `iput-object` of [type] writes, when exactly one does, from [source] if given. */
private fun Method.ownFieldWritten(type: String, source: Int? = null): FieldReference? =
    implementation?.instructions?.filter { it.opcode == Opcode.IPUT_OBJECT }
        ?.filter { source == null || (it as TwoRegisterInstruction).registerA == source }
        ?.mapNotNull { it.getReference<FieldReference>() }
        ?.filter { it.type == type && it.definingClass == definingClass }
        ?.distinctBy { it.name }?.singleOrNull()

/** The split controller's field holding its DrawerLayout, the drawer the comments panel opens from. */
internal fun Method.splitDrawerField(): FieldReference? = ownFieldWritten(SPLIT_DRAWER)

/** The split controller's field holding the feed's view, written from its one View parameter. */
internal fun Method.splitFeedField(): FieldReference? = viewParameterRegister()?.let { ownFieldWritten(VIEW, it) }

/**
 * TikTok's split controller's constructor (X/1UUP on 48.1.3): it inflates the split, keeps its
 * DrawerLayout and the feed's view, its one View parameter, in fields of its own, and adds the
 * feed's view to the video's frame.
 */
internal fun Method.isSplitController(): Boolean =
    name == "<init>" && splitDrawerField() != null && splitFeedField() != null &&
        implementation!!.instructions.any { instruction ->
            instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.getReference<MethodReference>()?.let {
                it.name == "addView" && it.parameterTypes.map(CharSequence::toString) == listOf(VIEW)
            } == true
        }

internal object SplitControllerFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    custom = { method, _ -> method.isSplitController() },
)

/**
 * Hands the split, once built, to Comment panel side (#589): the drawer and the feed's view, read
 * back from the fields the constructor filled, since Redex may hand a parameter's register to
 * something else by the end. `this` must survive to the end, so a body that writes it is refused.
 */
internal fun MutableMethod.placeSplitPanel() {
    val drawer = splitDrawerField() ?: throw PatchException("Split view: $definingClass->$name keeps no one DrawerLayout.")
    val feed = splitFeedField() ?: throw PatchException("Split view: $definingClass->$name keeps no one feed view.")
    requireLocals("Split view", 2)
    val body = implementation!!
    val self = body.registerCount - numberOfParameterRegisters
    if (body.instructions.any {
            val written = (it as? OneRegisterInstruction)?.registerA
            it.opcode.setsRegister() && (written == self || (it.opcode.setsWideRegister() && written == self - 1))
        }) {
        throw PatchException("Split view: $definingClass->$name writes over this before it returns.")
    }
    val returns = body.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
    if (returns.isEmpty()) throw PatchException("Split view: $definingClass->$name never returns.")
    returns.asReversed().forEach { index ->
        addInstructionsAtControlFlowLabel(
            index,
            """
                move-object/from16 v0, p0
                iget-object v1, v0, $feed
                iget-object v0, v0, $drawer
                invoke-static {v0, v1}, $EXTENSION->placePanel(Landroid/view/View;Landroid/view/View;)V
            """,
        )
    }
}

private const val MARGINS = "Landroid/view/ViewGroup\$MarginLayoutParams;"
internal const val MAIN_PAGE_SEEK = "Lcom/bytedance/tiktok/homepage/mainpagefragment/assem/MainPageSeekAssem;"
private const val OBSERVER_CHANGE = "onChanged"

/** Where a method calls [name] on MarginLayoutParams. */
internal fun Method.marginCalls(name: String): List<Int> =
    implementation?.instructions?.withIndex()?.filter { (_, instruction) ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.getReference<MethodReference>()?.let {
            it.definingClass == MARGINS && it.name == name
        } == true
    }?.map { it.index } ?: emptyList()

private fun Method.isObserverChange(): Boolean =
    name == OBSERVER_CHANGE && returnType == "V" &&
        parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/**
 * TikTok's tab bar watching the comments panel's width (X/0UsG on 48.0.4, #589): an observer that
 * reads the bar's end margin once, compares it with the panel's new width and sets it once.
 */
internal fun Method.isTabBarPanelRoom(): Boolean =
    isObserverChange() && marginCalls("getMarginEnd").size == 1 && marginCalls("setMarginEnd").size == 1

internal object TabBarPanelRoomFingerprint : Fingerprint(
    name = OBSERVER_CHANGE,
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    custom = { method, _ -> method.isTabBarPanelRoom() },
)

/**
 * Hands the tab bar's room for the comments panel to the extension (#589), which keeps it on the
 * panel's side: TikTok's read and write of the bar's end margin become calls with the same
 * registers, and TikTok's own setLayoutParams after them still applies the result.
 */
internal fun MutableMethod.givePanelRoomOnItsSide() {
    val read = marginCalls("getMarginEnd").single()
    val write = marginCalls("setMarginEnd").single()
    val params = getInstruction<FiveRegisterInstruction>(read).registerC
    val written = getInstruction<FiveRegisterInstruction>(write)
    replaceInstruction(read, "invoke-static {v$params}, $EXTENSION->panelRoom($MARGINS)I")
    replaceInstruction(
        write,
        "invoke-static {v${written.registerC}, v${written.registerD}}, $EXTENSION->givePanelRoom(${MARGINS}I)V",
    )
}

/**
 * The seek bar's sizing of its layers beside the comments panel (MainPageSeekAssem.kr on 48.1.3,
 * #589): a static of the seek bar's assem taking the window's width, the panel's and the layers.
 */
internal fun Method.isSeekLayersBesidePanel(): Boolean =
    definingClass == MAIN_PAGE_SEEK && AccessFlags.STATIC.isSet(accessFlags) && returnType == "V" &&
        parameterTypes.map(CharSequence::toString) == listOf("I", "I", "Ljava/util/List;")

internal object SeekLayersBesidePanelFingerprint : Fingerprint(
    definingClass = MAIN_PAGE_SEEK,
    returnType = "V",
    parameters = listOf("I", "I", "Ljava/util/List;"),
    custom = { method, _ -> method.isSeekLayersBesidePanel() },
)

/** Hands the panel's width and the layers to the extension before TikTok sizes them (#589). */
internal fun MutableMethod.moveSeekLayersBesidePanel() = addInstruction(
    0,
    "invoke-static/range {p1 .. p2}, $EXTENSION->besidePanel(ILjava/util/List;)V",
)

/** TikTok's margin helper: a static (View, start, top, end, bottom, relative, defaults mask). */
private val MARGIN_HELPER = listOf(
    "Landroid/view/View;", "Ljava/lang/Integer;", "Ljava/lang/Integer;", "Ljava/lang/Integer;",
    "Ljava/lang/Integer;", "Z", "I",
)

/** Where a method calls TikTok's margin helper. */
internal fun Method.marginHelperCalls(): List<Int> =
    implementation?.instructions?.withIndex()?.filter { (_, instruction) ->
        (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
            instruction.getReference<MethodReference>()?.let {
                it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == MARGIN_HELPER
            } == true
    }?.map { it.index } ?: emptyList()

/**
 * The seek bar watching the comments panel's width (X/065h on 48.0.4, #589): an observer that
 * gives one view room for the panel at its end through TikTok's margin helper, once, and sizes
 * the seek layers ([isSeekLayersBesidePanel]).
 */
internal fun Method.isSeekPanelRoom(): Boolean =
    isObserverChange() && marginHelperCalls().size == 1 &&
        implementation!!.instructions.any { instruction ->
            (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                instruction.getReference<MethodReference>()?.let {
                it.definingClass == MAIN_PAGE_SEEK && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", "Ljava/util/List;")
            } == true
        }

internal object SeekPanelRoomFingerprint : Fingerprint(
    name = OBSERVER_CHANGE,
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    custom = { method, _ -> method.isSeekPanelRoom() },
)

/**
 * Hands the view TikTok just gave room at its end to the extension (#589), which moves the room
 * to the panel's side. Inserted after the helper, so TikTok's jump past the helper for a missing
 * view goes past this too.
 */
internal fun MutableMethod.moveSeekBarRoom() {
    val call = marginHelperCalls().single()
    val view = when (val instruction = getInstruction<Instruction>(call)) {
        is RegisterRangeInstruction -> instruction.startRegister
        is FiveRegisterInstruction -> instruction.registerC
        else -> throw PatchException("Split view: $definingClass->$name calls the margin helper in an unknown form.")
    }
    addInstruction(call + 1, "invoke-static/range {v$view .. v$view}, $EXTENSION->movePanelRoom(Landroid/view/View;)V")
}

/** An instance method that takes a configuration change itself, rather than a declaration. */
internal fun Method.isConfigurationChange(): Boolean =
    name == "onConfigurationChanged" &&
        returnType == "V" &&
        parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/res/Configuration;") &&
        !AccessFlags.STATIC.isSet(accessFlags) &&
        implementation != null

/**
 * The first class from [start] up that takes configuration changes itself, and its method, or
 * null when the walk leaves the app before finding one.
 */
internal fun configurationChangeOf(start: String, classDefByOrNull: (String) -> ClassDef?): Method? {
    val seen = mutableSetOf<String>()
    var type: String? = start
    while (type != null && seen.add(type)) {
        val classDef = classDefByOrNull(type) ?: return null
        classDef.methods.firstOrNull { it.isConfigurationChange() }?.let { return it }
        type = classDef.superclass
    }
    return null
}

/**
 * Hands the feed activity's configuration change to the extension first (issue #26). TikTok's
 * feed activity takes size changes itself, so an unfold reaches it as one of these rather than
 * as a new activity, and the comment containers it built for the folded width would stay.
 */
internal fun MutableMethod.handConfigurationChangesToSplitView() = addInstruction(
    0,
    "invoke-static/range { p0 .. p1 }, $EXTENSION->onConfigurationChanged(Landroid/app/Activity;Landroid/content/res/Configuration;)V",
)

@Suppress("unused")
val foldableSplitViewPatch = bytecodePatch(
    name = "Foldable split comment view",
    description = "On a folding phone or tablet, shows comments beside the video instead of " +
        "over it when the screen is wide enough. Starts off. Turn it on in Metra settings > " +
        "App.",
) {
    category("Comments")
    compatibleWith(*AppCompatibilities.tiktok())
    dependsOn(sharedExtensionPatch, settingsPatch)
    execute {
        // Found before anything is written.
        val configurationChange = configurationChangeOf(FEED_ACTIVITY) { classDefByOrNull(it) }
            ?: throw PatchException("Split view: nothing between the feed activity and Activity takes configuration changes.")
        val feedContainer = FeedSplitContainerFingerprint.method
        val serverRead = feedContainer.splitContainerInitRead()
        // Comment panel width and side (#589), each found before anything is written. A build
        // without one keeps TikTok's width or side, and the row stays off the page.
        val panelWidth = try {
            SplitPanelWidthFingerprint.method
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Foldable split comment view] Left out Comment panel width on ${packageMetadata.versionName}: ${problem.message}")
            null
        }
        // Comment panel side also moves the room TikTok keeps for the panel under its tab bar and
        // seek bar, so it needs all four or none: with the panel moved alone, the tab bar covered
        // the comment box.
        val panelSide = try {
            listOf(SplitControllerFingerprint.method, TabBarPanelRoomFingerprint.method,
                SeekLayersBesidePanelFingerprint.method, SeekPanelRoomFingerprint.method)
        } catch (problem: Exception) {
            if (packageMetadata.versionName in declaredVersions()) throw problem
            println("[Foldable split comment view] Left out Comment panel side on ${packageMetadata.versionName}: ${problem.message}")
            null
        }
        listOf(LiveCheck.method to true, ContainerCheck.method to false).forEach { (method, live) ->
            check(AccessFlags.STATIC.isSet(method.accessFlags)) {
                "Split view: ${method.name} is not static, so p0 is not its first argument."
            }
            method.requireLocals("Split view", 1)
            val call = if (live) "invoke-static/range { p0 .. p1 }, $EXTENSION->shouldForce(Landroid/app/Activity;Landroid/content/res/Configuration;)Z"
                else "invoke-static {}, $EXTENSION->shouldForceContainer()Z"
            method.addInstructions(0, """
                $call
                move-result v0
                if-eqz v0, :stock_split_check
                return v0
                :stock_split_check
                nop
            """)
        }
        feedContainer.registerSplitContainerOnWideWindows(serverRead)
        mutableClassDefBy(configurationChange.definingClass).methods
            .single { it.isConfigurationChange() }
            .handConfigurationChangesToSplitView()
        SettingsStatusLoadFingerprint.method.addInstruction(0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableFoldableSplitView()V")
        fun hookPart(part: String, enable: String, hook: () -> Unit) {
            try {
                hook()
                SettingsStatusLoadFingerprint.method.addInstruction(0,
                    "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->$enable()V")
            } catch (problem: PatchException) {
                if (packageMetadata.versionName in declaredVersions()) throw problem
                println("[Foldable split comment view] Left out $part on ${packageMetadata.versionName}: ${problem.message}")
            }
        }
        panelWidth?.let { hookPart("Comment panel width", "enableSplitPanelWidth") { it.routeSplitPanelWidth() } }
        panelSide?.let { (controller, tabBar, seekLayers, seekRoom) ->
            hookPart("Comment panel side", "enableSplitPanelSide") {
                controller.placeSplitPanel()
                tabBar.givePanelRoomOnItsSide()
                seekLayers.moveSeekLayersBesidePanel()
                seekRoom.moveSeekBarRoom()
            }
        }
    }
}
