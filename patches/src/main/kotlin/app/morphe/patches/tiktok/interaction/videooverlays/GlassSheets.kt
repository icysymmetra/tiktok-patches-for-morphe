/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.videooverlays

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.navigation.branchTargets
import app.morphe.util.addInstruction
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Every TUX sheet's base: the share sheet, a video's long-press menu and the rest. */
internal const val TUX_BASE_SHEET = "Lcom/bytedance/tux/sheet/BaseSheet;"
/** The comment sheet's base fragment, which the feed's and an opened video's both extend. */
internal const val COMMENT_PAGE_BASE =
    "Lcom/ss/android/ugc/aweme/commentv2/commentpage/commonvideo/BaseCommentPageContainerFragment;"
/** The profile's three-line menu as a side bar. */
internal const val SIDEBAR_MENU_PAGE = "Lcom/ss/android/ugc/aweme/sidebar/profile/ProfileSidebarPageFragment;"
/** The same menu as the server-built page some accounts get. */
internal const val PROFILE_PAGE_MENU = "Lcom/ss/android/ugc/profile/business/profile/menu/ProfilePageMenuFragment;"
internal const val GLASS_SHEETS_EXTENSION = "Lapp/morphe/extension/tiktok/feed/GlassSheets;"

private const val VIEW = "Landroid/view/View;"
private const val BUNDLE = "Landroid/os/Bundle;"
private const val DIALOG = "Landroid/app/Dialog;"

private fun Method.takesExactly(name: String, vararg parameters: String) =
    this.name == name && returnType == "V" && parameterTypes.map { it.toString() } == parameters.toList()

internal fun isSheetStart(method: Method) = method.takesExactly("onStart")
internal fun isViewCreated(method: Method) = method.takesExactly("onViewCreated", VIEW, BUNDLE)
internal fun isNodeShow(method: Method) = method.takesExactly("onNodeShow", BUNDLE)
internal fun isNodeHide(method: Method) = method.takesExactly("onNodeHide", BUNDLE)

/**
 * Where BaseSheet.onStart holds its dialog: the move-result-object after its first getDialog(),
 * with the instruction after it free of branches landing on it, or -1.
 */
internal fun tuxSheetDialogIndex(method: Method): Int {
    val instructions = method.implementation?.instructions?.toList() ?: return -1
    val call = instructions.indexOfFirst { instruction ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.getReference<MethodReference>()?.let {
            it.name == "getDialog" && it.parameterTypes.isEmpty() && it.returnType == DIALOG
        } == true
    }
    if (call < 0 || call + 2 >= instructions.size) return -1
    if (instructions[call + 1].opcode != Opcode.MOVE_RESULT_OBJECT) return -1
    if (call + 2 in method.branchTargets()) return -1
    return call + 1
}

/** Hands the dialog BaseSheet.onStart just read to the extension, null check and all left to it. */
internal fun MutableMethod.hookTuxSheetStart(patch: String) {
    val at = tuxSheetDialogIndex(this)
    if (at < 0) throw PatchException("$patch: $definingClass.onStart no longer reads its dialog the way it did.")
    val dialog = (implementation!!.instructions.elementAt(at) as OneRegisterInstruction).registerA
    addInstruction(
        at + 1,
        "invoke-static/range { v$dialog .. v$dialog }, $GLASS_SHEETS_EXTENSION->tuxSheetShown($DIALOG)V",
    )
}

/** The comment sheet's view, before TikTok's own onViewCreated touches it. */
internal fun MutableMethod.hookCommentSheetCreated() = addInstruction(
    0,
    "invoke-static/range { p1 .. p1 }, $GLASS_SHEETS_EXTENSION->commentSheetCreated($VIEW)V",
)

/** A menu page and its view, before TikTok's own onViewCreated. */
internal fun MutableMethod.hookMenuPageCreated() = addInstruction(
    0,
    "invoke-static/range { p0 .. p1 }, $GLASS_SHEETS_EXTENSION->menuPageCreated(Ljava/lang/Object;$VIEW)V",
)

internal fun MutableMethod.hookMenuPageShown() = addInstruction(
    0,
    "invoke-static/range { p0 .. p0 }, $GLASS_SHEETS_EXTENSION->menuPageShown(Ljava/lang/Object;)V",
)

internal fun MutableMethod.hookMenuPageHidden() = addInstruction(
    0,
    "invoke-static/range { p0 .. p0 }, $GLASS_SHEETS_EXTENSION->menuPageHidden(Ljava/lang/Object;)V",
)

/** One sheet's hooks, found and checked: the extension's marker for it and the edit that puts them in. */
internal class GlassSheetHook(val marker: String, val apply: () -> Unit)

/**
 * Glass sheets and menus (#549). Each sheet's hooks are found on their own, before anything is
 * changed: one this build lacks is left out with a note (or fails the patch on a declared build,
 * where GlassSheetsAnchorsTest holds them all), that sheet stays as TikTok draws it, and the
 * extension reports it missing once the switch is on.
 */
internal fun resolveGlassSheets(
    patch: String,
    declared: Boolean,
    lookup: (String) -> MutableClass?,
): List<GlassSheetHook> {
    val found = mutableListOf<GlassSheetHook>()
    fun place(what: String, marker: String, resolve: () -> () -> Unit) {
        try {
            found += GlassSheetHook(marker, resolve())
        } catch (problem: Exception) {
            if (declared) throw problem
            println("[$patch] Left out glass on the $what: ${problem.message}")
        }
    }
    fun MutableClass.only(what: String, test: (Method) -> Boolean): MutableMethod =
        methods.singleOrNull(test) ?: throw PatchException("$patch: $type has no one $what.")
    fun owner(type: String) = lookup(type) ?: throw PatchException("$patch: $type is missing.")

    place("TUX sheets", "tuxSheetHooked") {
        val start = owner(TUX_BASE_SHEET).only("onStart", ::isSheetStart)
        if (tuxSheetDialogIndex(start) < 0) {
            throw PatchException("$patch: $TUX_BASE_SHEET.onStart no longer reads its dialog the way it did.")
        }
        val hook: () -> Unit = { start.hookTuxSheetStart(patch) }
        hook
    }
    place("comment sheet", "commentSheetHooked") {
        val created = owner(COMMENT_PAGE_BASE).only("onViewCreated", ::isViewCreated)
        val hook: () -> Unit = { created.hookCommentSheetCreated() }
        hook
    }
    for ((type, marker) in listOf(SIDEBAR_MENU_PAGE to "sidebarMenuHooked", PROFILE_PAGE_MENU to "pageMenuHooked")) {
        place("profile menu $type", marker) {
            val page = owner(type)
            // All three or none, so a page is never glassed with no way to know it closed.
            val created = page.only("onViewCreated", ::isViewCreated)
            val shown = page.only("onNodeShow", ::isNodeShow)
            val hidden = page.only("onNodeHide", ::isNodeHide)
            val hook: () -> Unit = {
                created.hookMenuPageCreated()
                shown.hookMenuPageShown()
                hidden.hookMenuPageHidden()
            }
            hook
        }
    }
    return found
}
