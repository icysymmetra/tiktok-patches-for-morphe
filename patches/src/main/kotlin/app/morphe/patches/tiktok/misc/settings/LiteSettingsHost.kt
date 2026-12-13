/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.settings

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.launcherOnCreates
import app.morphe.patches.tiktok.privacy.invokeSitesOf
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getFreeRegisterProvider
import app.morphe.util.getReference
import app.morphe.util.releaseResourceTable
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.w3c.dom.Document
import org.w3c.dom.Element

/** Hushfeed's own settings screen, for apps without a TikTok screen to show the page in. */
internal const val OWN_SETTINGS_ACTIVITY = "app.morphe.extension.tiktok.settings.HushfeedSettingsActivity"

private const val LAUNCHER_SHORTCUT_CLASS = "Lapp/morphe/extension/tiktok/settings/LauncherSettingsShortcut;"

private const val TUX_ACTION_SHEET = "Lcom/bytedance/tux/sheet/actionsheet/TuxActionSheet;"
private const val JAVA_ARRAY_LIST = "Ljava/util/ArrayList;"
private const val VIEW_CLICK_LISTENER = "Landroid/view/View\$OnClickListener;"
private const val LITE_PROFILE_MENU = "TikTok Lite's profile menu"

/** The title of TikTok's own Hushfeed row in Settings and privacy, which Lite's row shows too. */
internal const val HUSHFEED_ROW_TITLE = "Metra"

internal object OwnSettingsActivityFingerprint : Fingerprint(
    definingClass = "Lapp/morphe/extension/tiktok/settings/TikTokActivityHook;",
    name = "ownSettingsActivity",
    returnType = "Z",
    parameters = emptyList(),
)

/**
 * Declares [OWN_SETTINGS_ACTIVITY] in the manifest, unexported: only the app's own intents and
 * its launcher shortcut open it. Its theme is the device's own without an action bar, since the
 * page paints its own background and bars.
 */
internal fun declareOwnSettingsActivity(xml: Document) {
    val application = xml.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("Settings: the manifest has no application")
    val activities = xml.getElementsByTagName("activity")
    val declared = (0 until activities.length)
        .map { activities.item(it) as Element }
        .any { it.getAttribute("android:name") == OWN_SETTINGS_ACTIVITY }
    if (declared) return
    val activity = xml.createElement("activity")
    activity.setAttribute("android:name", OWN_SETTINGS_ACTIVITY)
    activity.setAttribute("android:exported", "false")
    activity.setAttribute("android:theme", "@android:style/Theme.DeviceDefault.NoActionBar")
    activity.setAttribute("android:windowSoftInputMode", "adjustResize")
    application.appendChild(activity)
}

/** Whether this APK is TikTok Lite (#48), whose settings page lives in [OWN_SETTINGS_ACTIVITY]. */
internal fun isTikTokLite(packageName: String): Boolean = packageName == AppCompatibilities.TIKTOK_LITE_PACKAGE

/** Declares the settings screen in TikTok Lite's manifest, and leaves TikTok's alone. */
internal val ownSettingsActivityPatch = patch {
    execute {
        if (!isTikTokLite(packageMetadata.packageName)) return@execute
        document("AndroidManifest.xml").use { xml -> declareOwnSettingsActivity(xml) }
        releaseResourceTable()
    }
}

/**
 * TikTok Lite's half of the Settings patch. Lite has none of the TikTok screens the page rides on
 * (the ad personalisation screen, Settings and privacy's Open Debug row, the For You tab), so the
 * page opens in Hushfeed's own screen. The ways in are a Hushfeed row at the top of the profile's
 * menu, over Lite's own Settings and privacy (#604), and "Open Hushfeed settings" on the app
 * icon's long-press menu, published as Lite's main screen opens (whichever of its two activities
 * that is). Settings registers after this returns, as execute's last statement for TikTok and
 * Lite alike, so a run that fails partway doesn't list it as applied.
 */
internal fun hostSettingsInOwnActivity() {
    OwnSettingsActivityFingerprint.method.returnEarly(true)
    // The icon's menu still opens the page in a Lite build whose profile menu can't be found.
    val menu = LiteProfileMenuFingerprint.methodOrNull
    if (menu == null) {
        println("[Settings] Left out the Metra row in $LITE_PROFILE_MENU: the menu wasn't found. The app icon's menu still opens the page.")
    } else {
        menu.addLiteMenuRow(planLiteMenuRow(menu) { type -> classDefByOrNull(type) })
    }
    launcherOnCreates(AppCompatibilities.TIKTOK_LITE_PACKAGE).forEach { onCreate ->
        onCreate.addInstruction(0, "invoke-static/range { p0 .. p0 }, $LAUNCHER_SHORTCUT_CLASS->publish(Landroid/content/Context;)V")
    }
    // Lite's start-up ShortCutTask clears every dynamic shortcut when its own are switched off,
    // which took Open Hushfeed settings off the icon a moment after it went on, and otherwise
    // pushes its own four ahead of it. Each method that clears, replaces or pushes them puts it
    // back on top on its way out.
    invokeSitesOf(SHORTCUT_CLEARS).map { it.owner.type to it.method }.distinct().forEach { (owner, method) ->
        val clearer = mutableClassDefBy(owner).findMutableMethodOf(method)
        clearer.findInstructionIndicesReversedOrThrow { opcode in RETURNS }.forEach { index ->
            clearer.addInstructionsAtControlFlowLabel(index, "invoke-static {}, $LAUNCHER_SHORTCUT_CLASS->republish()V")
        }
    }
}

/**
 * The ShortcutManager calls that take every dynamic shortcut away, Hushfeed's included, or push
 * one of the app's own ahead of it. The icon's menu shows the first four, and Lite has four.
 */
internal val SHORTCUT_CLEARS = setOf(
    "Landroid/content/pm/ShortcutManager;->removeAllDynamicShortcuts()V",
    "Landroid/content/pm/ShortcutManager;->setDynamicShortcuts(Ljava/util/List;)Z",
    "Landroid/content/pm/ShortcutManager;->pushDynamicShortcut(Landroid/content/pm/ShortcutInfo;)V",
)

private val RETURNS = setOf(Opcode.RETURN_VOID, Opcode.RETURN, Opcode.RETURN_WIDE, Opcode.RETURN_OBJECT)

/**
 * TikTok Lite's profile menu (#604), which the profile's menu button, the signed-out profile,
 * Lite's own //setting link and its profile service all open. It lists Lite's rows in a
 * TuxActionSheet tagged "MoreActionDialog", Settings and privacy last, and with nothing ahead of
 * that row it skips the sheet and opens Settings and privacy straight away. That page is a Lynx
 * page whose rows Lynx draws, so a row of Hushfeed's can't go in there.
 */
internal object LiteProfileMenuFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
    strings = listOf("MoreActionDialog"),
    filters = listOf(
        methodCall(definingClass = JAVA_ARRAY_LIST, name = "<init>"),
        methodCall(definingClass = TUX_ACTION_SHEET, name = "<init>"),
    ),
)

/**
 * Where the Hushfeed row goes in Lite's profile menu: at [addAt], right after the empty row list
 * in [listRegister] is made. The rest is read off Settings and privacy's own row: its class and
 * constructor, the setter and literal of its icon, its title field, and the click listener field
 * the sheet runs before it closes.
 */
internal class LiteMenuRowSite(
    val addAt: Int,
    val listRegister: Int,
    val rowType: String,
    val rowConstructor: MethodReference,
    val iconSetter: MethodReference,
    val icon: Int,
    val titleField: FieldReference,
    val tapField: FieldReference,
)

/** java.util.ArrayList's own add, a real API name rather than one a build made up. */
private const val LIST_ADD = "add"

private fun MethodReference.isListAdd() = definingClass == JAVA_ARRAY_LIST && name == LIST_ADD &&
    parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

private val ICON_LITERALS = setOf(Opcode.CONST, Opcode.CONST_HIGH16, Opcode.CONST_16, Opcode.CONST_4)

/**
 * Reads the menu's row list and Settings and privacy's row, the last row the list gets before the
 * sheet is made. Throws before anything is written when the list, the sheet or that row is gone
 * or changed shape, when something jumps to where the row goes in, or when the row's class has
 * no single click listener field. [classDefOf] finds a class by type, for the row's superclasses.
 */
internal fun planLiteMenuRow(method: MutableMethod, classDefOf: (String) -> ClassDef?): LiteMenuRowSite {
    val implementation = method.implementation
        ?: throw PatchException("$LITE_PROFILE_MENU: the menu has no code.")
    val code = implementation.instructions.toList()
    fun called(index: Int) = code[index].getReference<MethodReference>()

    val made = code.indices.filter { index ->
        code[index].opcode == Opcode.INVOKE_DIRECT && called(index)?.let {
            it.definingClass == JAVA_ARRAY_LIST && it.name == "<init>" && it.parameterTypes.isEmpty()
        } == true
    }
    val listMade = made.singleOrNull()
        ?: throw PatchException("$LITE_PROFILE_MENU: expected one new row list, found ${made.size}.")
    val list = (code[listMade] as FiveRegisterInstruction).registerC
    val sheets = code.indices.filter {
        code[it].opcode == Opcode.NEW_INSTANCE && code[it].getReference<TypeReference>()?.type == TUX_ACTION_SHEET
    }
    val sheet = sheets.singleOrNull()?.takeIf { it > listMade }
        ?: throw PatchException("$LITE_PROFILE_MENU: expected one sheet after the row list, found ${sheets.size}.")

    val settingsAdd = (sheet - 1 downTo listMade).firstOrNull { index ->
        code[index].opcode == Opcode.INVOKE_VIRTUAL && called(index)?.isListAdd() == true &&
            (code[index] as FiveRegisterInstruction).registerC == list
    } ?: throw PatchException("$LITE_PROFILE_MENU: no row goes on the list before the sheet.")
    val row = (code[settingsAdd] as FiveRegisterInstruction).registerD
    val rowMade = (settingsAdd - 1 downTo listMade).firstOrNull {
        code[it].opcode == Opcode.NEW_INSTANCE && (code[it] as OneRegisterInstruction).registerA == row
    } ?: throw PatchException("$LITE_PROFILE_MENU: Settings and privacy's row isn't made in the menu.")
    val rowType = code[rowMade].getReference<TypeReference>()!!.type
    val constructor = called(rowMade + 1)
    if (code[rowMade + 1].opcode != Opcode.INVOKE_DIRECT || constructor?.definingClass != rowType ||
        constructor.name != "<init>" || constructor.parameterTypes.isNotEmpty()
    ) {
        throw PatchException("$LITE_PROFILE_MENU: Settings and privacy's row isn't made with an empty constructor.")
    }

    val iconSets = (rowMade until settingsAdd).filter { index ->
        code[index].opcode == Opcode.INVOKE_VIRTUAL && (code[index] as FiveRegisterInstruction).registerC == row &&
            called(index)?.let {
                it.definingClass == rowType && it.returnType == "V" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("I")
            } == true
    }
    val iconSet = iconSets.singleOrNull()
        ?: throw PatchException("$LITE_PROFILE_MENU: expected one icon set on Settings and privacy's row, found ${iconSets.size}.")
    val iconRegister = (code[iconSet] as FiveRegisterInstruction).registerD
    val iconLoad = code[iconSet - 1]
    if (iconLoad.opcode !in ICON_LITERALS || (iconLoad as OneRegisterInstruction).registerA != iconRegister) {
        throw PatchException("$LITE_PROFILE_MENU: Settings and privacy's icon isn't a literal.")
    }
    val icon = (iconLoad as NarrowLiteralInstruction).narrowLiteral

    val titles = (rowMade until settingsAdd).filter { index ->
        code[index].opcode == Opcode.IPUT_OBJECT && (code[index] as TwoRegisterInstruction).registerB == row &&
            code[index].getReference<FieldReference>()?.type == "Ljava/lang/String;"
    }
    val titleField = titles.singleOrNull()?.let { code[it].getReference<FieldReference>() }
        ?: throw PatchException("$LITE_PROFILE_MENU: expected one title on Settings and privacy's row, found ${titles.size}.")

    val listeners = mutableListOf<FieldReference>()
    var type: String? = rowType
    while (type != null && type != "Ljava/lang/Object;") {
        val classDef = classDefOf(type)
            ?: throw PatchException("$LITE_PROFILE_MENU: the row class $type wasn't found.")
        listeners += classDef.instanceFields.filter { it.type == VIEW_CLICK_LISTENER }
        type = classDef.superclass
    }
    val tapField = listeners.singleOrNull()
        ?: throw PatchException("$LITE_PROFILE_MENU: expected one click listener on the row class, found ${listeners.size}.")

    val addAt = listMade + 1
    if (implementation.instructions[addAt].location.labels.isNotEmpty()) {
        throw PatchException("$LITE_PROFILE_MENU: something jumps to where the row goes in.")
    }
    if (list > 15) throw PatchException("$LITE_PROFILE_MENU: the row list is out of a plain invoke's reach.")
    return LiteMenuRowSite(
        addAt, list, rowType, constructor, called(iconSet)!!, icon, titleField, tapField,
    )
}

/**
 * Builds the Hushfeed row like Settings and privacy's, with its icon, the title of TikTok's own
 * Hushfeed row and the extension's tap, and hands it to the extension, which puts it first on the
 * list unless Hide the Hushfeed row says no. The smali stays straight-line: the choice is the
 * extension's, as for TikTok's row (#264, where a branch in the row builder crashed ART's JIT). A
 * row on the list means the menu always opens as a sheet, with Lite's own rows under Hushfeed's.
 */
internal fun MutableMethod.addLiteMenuRow(site: LiteMenuRowSite) {
    val registers = getFreeRegisterProvider(site.addAt, 2, site.listRegister)
    val row = registers.getFreeRegister4Bit()
    val value = registers.getFreeRegister4Bit()
    addInstructions(
        site.addAt,
        """
            new-instance v$row, ${site.rowType}
            invoke-direct {v$row}, ${site.rowConstructor}
            const v$value, ${site.icon}
            invoke-virtual {v$row, v$value}, ${site.iconSetter}
            const-string v$value, "$HUSHFEED_ROW_TITLE"
            iput-object v$value, v$row, ${site.titleField}
            invoke-static {}, $LAUNCHER_SHORTCUT_CLASS->menuRowTap()$VIEW_CLICK_LISTENER
            move-result-object v$value
            iput-object v$value, v$row, ${site.tapField}
            invoke-static {v${site.listRegister}, v$row}, $LAUNCHER_SHORTCUT_CLASS->addMenuRowFirst(Ljava/util/List;Ljava/lang/Object;)V
        """,
    )
}
