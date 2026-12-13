/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.addInstructionsWithLabels
import app.morphe.patcher.util.getReference
import app.morphe.util.literalReads
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

internal const val LOCAL_APPEARANCE = "Lapp/morphe/extension/tiktok/profile/LocalProfileAppearance;"
internal const val LEGACY_NICKNAME_OWNER = "Lcom/ss/android/ugc/profile/platform/business/header/business/info/business/userinfo/base/AccountNameInfoComponent;"
internal const val NICKNAME_OWNER = "Lcom/ss/android/ugc/profile/business/ur/nickname/ProfileInfoNicknameProtocol;"
internal const val NICKNAME_REPAINT = "LX/0Rf2;"
internal const val NAVBAR_NICKNAME_OWNER = "Lcom/ss/android/ugc/profile/business/ur/ProfileNavbarNickNameProtocol;"
internal const val NAVBAR_NICKNAME_REPAINT = "LX/0X2m;"
internal const val NAVBAR_ADD_NAME_REPAINT = "LX/0X2p;"
/**
 * The protocol's bind override, one name in every owner here (47.9.3 `LJJLI`), and the members R8 renames
 * with it: the nickname renderers (47.9.3 `LJZ`, 48.0.4 `LLIIII` and `LLIIIZ`, the navbar's without 48.0.2's
 * trailing Add name flag), the navbar's Add name builder and its cache flag (47.9.3 `LJLLLLLL`, `LLLLLLZZ`,
 * 48.0.4 `LLIIIJ`, `LLLLLZ`), and the protocol's data and root view fields (`LLJLLIL`, `LLJJL` on 47.9.3
 * and 48.0.4, `LLJL`, `LLJJJIL` on 48.0.2 and 48.1.3).
 */
internal const val PROTOCOL_BIND = "LJJLIL"
internal const val NICKNAME_RENDER = "LLFZ"
internal const val NAVBAR_RENDER = "LLFZ"
internal const val NAVBAR_ADD_NAME = "LLFFF"
internal const val NAVBAR_ADD_NAME_CACHED = "LLLLJI"
internal const val PROTOCOL_DATA = "LLJL"
internal const val PROTOCOL_ROOT = "LLJJJIL"
/** Where both navbar repaint callbacks keep their navbar, shared by the bridge and the site checks so a retarget moves both. */
internal const val NAVBAR_REPAINT_OWNER = "LLJJIJIIJIL:$NAVBAR_NICKNAME_OWNER"
internal const val NAVBAR_ACTION_ABILITY = "Lcom/ss/android/ugc/profile/platform/business/navbar/base/INavBarActionAbility;"
internal const val NICKNAME_DATA = "Lcom/ss/android/ugc/profile/business/ur/platform/NickNameData;"
internal const val ADD_NAME_VIEW = "LX/10CX;"
internal const val BADGE_ICON = "LX/04XK;"
internal const val BADGE_SPAN = "LX/0EP5;"
/** Kotlin's Ref.ObjectRef, which R8 renames (47.4.3 `LX/02xT;`). */
internal const val OBJECT_REF = "LX/0C9m;"
/** The host's dp-to-pixel and pixel rounding helpers the native badge icon sizes itself with. */
internal const val DIMENSION_DP = "LX/08Xu;"
internal const val PIXEL_ROUND = "LX/04tg;"
internal const val RESTRICTION_OWNER = "Lcom/ss/android/ugc/profile/business/pns/account/AccountAGSWarningProtocol;"
internal const val NATIVE_BLUE_BADGE = 0x7f01026f
internal const val APPEARANCE_SELECT = "hushfeedLocalNicknameBadge"
internal const val APPEARANCE_RENDER = "hushfeedRenderNicknameBadge"
internal const val APPEARANCE_LEGACY = "hushfeedLocalVerifiedNickname"
internal const val APPEARANCE_NOTICE = "hushfeedOwnNoticeVisibility"
internal const val APPEARANCE_BEGIN = "hushfeedBeginNicknameBind"
internal const val APPEARANCE_CURRENT = "hushfeedCurrentNicknameRepaint"
internal const val APPEARANCE_APPEND = "hushfeedAppendLocalNickname"
internal const val APPEARANCE_ADD_NAME = "hushfeedAddNameText"
internal const val APPEARANCE_CACHED = "hushfeedNativeNicknameCached"
/** The bind's measured header call for a profile with no name set, which TikTok makes with its own badge only (#549). */
internal const val APPEARANCE_MEASURED = "hushfeedMeasuredNickname"
/** The extension call that ties the older header's render key to the kept badge picture (#549). */
internal const val LEGACY_CACHE_KEY = "legacyCacheKey"
/** Extension calls that mark a render drawing the local check and set each renderer's badge span (#549). */
internal const val BADGE_RENDER_BEGIN = "beginBadgeRender"
internal const val BADGE_RENDER_END = "endBadgeRender"
internal const val HEADER_BADGE_SPAN = "headerBadgeSpan"
internal const val HEADER_LAYOUT_BADGE_SPAN = "headerLayoutBadgeSpan"
internal const val NAVBAR_BADGE_SPAN = "navbarBadgeSpan"
internal const val LEGACY_BADGE_SPAN = "legacyBadgeSpan"
private const val STRING = "Ljava/lang/String;"
private const val INTEGER = "Ljava/lang/Integer;"
private const val BOOLEAN = "Ljava/lang/Boolean;"
private const val VIEW = "Landroid/view/View;"
private const val OBJECT = "Ljava/lang/Object;"
private const val SPANNABLE = "Landroid/text/SpannableStringBuilder;"
private const val NATIVE_ICON = "Lcom/ss/android/ugc/profile/platform/base/data/Icon;"
private const val CONTEXT = "Landroid/content/Context;"
private const val TEXT_VIEW = "Lcom/bytedance/tux/input/TuxTextView;"
private const val NAVBAR_CAPTURE_PARAMETERS = "$TEXT_VIEW" + OBJECT_REF + NAVBAR_NICKNAME_OWNER + INTEGER + "I" + STRING
/** The nickname repaint also keeps the render's Add name flag (new in 48.0.2), the Add name repaint doesn't. */
private const val NAVBAR_REPAINT_PARAMETERS = NAVBAR_CAPTURE_PARAMETERS + "Z"
private const val NAVBAR_RENDER_PARAMETERS = "II$STRING$STRING" + "Z"
private const val BIZ_DATA = "Lcom/ss/android/ugc/profile/platform/base/data/BizBaseData;"
private const val APPEARANCE = "Local profile appearance"
internal const val NOTICE_VISIBILITY = "LX/00ig;->LJLLL(ILandroid/view/View;)V"

private fun MethodReference.descriptor() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"
private fun Instruction.calls(descriptor: String) = getReference<MethodReference>()?.descriptor() == descriptor
private fun Instruction.registers(): List<Int>? = when (this) {
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
    else -> null
}
private fun Method.isInstance(name: String, result: String, parameters: List<String>, registers: Int) =
    this.name == name && returnType == result && parameterTypes.map(CharSequence::toString) == parameters &&
        !AccessFlags.STATIC.isSet(accessFlags) && implementation?.registerCount == registers

internal data class LegacyAppearanceSite(val index: Int, val original: MethodReference, val receiver: Int,
    val value: Int, val expected: Int)
internal data class NicknameAppearanceSite(val branch: Int, val target: Int, val render: Int, val capture: Int)
internal data class NoticeAppearanceSite(val index: Int, val visibility: Int, val view: Int)
internal data class NavbarAppearanceSite(val branch: Int, val target: Int, val render: Int,
    val capture: Int, val addNameCapture: Int, val cached: Int)
internal data class LegacyCacheKeySite(val index: Int, val key: Int)

/** Whether some path leads from the instruction at [from] on to the one at [to]. */
private fun ControlFlow.reaches(from: Int, to: Int): Boolean {
    val seen = BooleanArray(instructions.size)
    val pending = ArrayDeque(normal[from] + exceptional[from])
    while (pending.isNotEmpty()) {
        val at = pending.removeFirst()
        if (at == to) return true
        if (seen[at]) continue
        seen[at] = true
        pending += normal[at] + exceptional[at]
    }
    return false
}

/**
 * The writes of [register] whose value can still be in it when the instruction at [site] runs. A later
 * write ends a value's reach, except on its exception edges, since a throw comes before the write.
 */
private fun ControlFlow.reachingWrites(register: Int, site: Int): Set<Int> {
    fun writes(at: Int): Boolean {
        val written = (instructions[at] as? OneRegisterInstruction)?.registerA ?: return false
        val opcode = instructions[at].opcode
        return opcode.setsRegister() && (written == register || (opcode.setsWideRegister() && written + 1 == register))
    }
    return instructions.indices.filter { from ->
        if (!writes(from)) return@filter false
        val seen = BooleanArray(instructions.size)
        val pending = ArrayDeque(normal[from])
        while (pending.isNotEmpty()) {
            val at = pending.removeFirst()
            if (at == site) return@filter true
            if (seen[at]) continue
            seen[at] = true
            if (!writes(at)) pending += normal[at]
            pending += exceptional[at]
        }
        false
    }.toSet()
}

/** Whether [register] still holds the copy the method's first instruction made whenever [site] runs. */
private fun Method.keepsEntryCopy(register: Int, site: Int): Boolean {
    val flow = ControlFlow.of(this)
    return flow.instructions.indices.none { at ->
        val instruction = flow.instructions[at]
        val written = (instruction as? OneRegisterInstruction)?.registerA
        at != 0 && instruction.opcode.setsRegister() && written != null &&
            (written == register || (instruction.opcode.setsWideRegister() && written + 1 == register)) && flow.reaches(at, site)
    }
}

/**
 * The Boolean comparison controls only native nickname geometry and its native image span. R8 renames
 * the bind (47.4.3 `Cr`, 47.5.3 `zr`) and moves its registers, so it's the owner's one ()V method that
 * copies `this` first, uses the native blue badge and compares isVerified() with Boolean.TRUE.
 */
internal fun Method.legacyAppearanceSite(): LegacyAppearanceSite? {
    if (definingClass != LEGACY_NICKNAME_OWNER || returnType != "V" || parameterTypes.isNotEmpty() ||
        AccessFlags.STATIC.isSet(accessFlags)) return null
    val body = implementation ?: return null
    val code = body.instructions.toList()
    val entry = code.firstOrNull() as? TwoRegisterInstruction ?: return null
    if (code[0].opcode != Opcode.MOVE_OBJECT_FROM16 || entry.registerB != body.registerCount - 1) return null
    val receiver = entry.registerA
    if (code.none { (it as? WideLiteralInstruction)?.wideLiteral == NATIVE_BLUE_BADGE.toLong() }) return null
    return code.indices.mapNotNull { index ->
        // Kotlin's Intrinsics.areEqual, which R8 renames too (47.9.3 and 48.1.3 `LJI`, 48.0.4 `LJFF`).
        if (index < 4 || index + 2 >= code.size || code[index].opcode != Opcode.INVOKE_STATIC ||
            !code[index].calls("Lkotlin/jvm/internal/Intrinsics;->LJI($OBJECT$OBJECT)Z")) return@mapNotNull null
        val arguments = code[index].registers()?.takeIf { it.size == 2 } ?: return@mapNotNull null
        val (value, expected) = arguments
        if (!code[index - 3].calls("Lcom/ss/android/ugc/profile/platform/base/data/UserAccountInfo;->isVerified()$BOOLEAN") ||
            code[index - 2].opcode != Opcode.MOVE_RESULT_OBJECT || code[index - 2].namedRegisters() != listOf(value) ||
            code[index - 1].opcode != Opcode.SGET_OBJECT || code[index - 1].namedRegisters() != listOf(expected) ||
            code[index - 1].getReference<FieldReference>()?.toString() != "$BOOLEAN->TRUE:$BOOLEAN" ||
            code[index + 1].opcode != Opcode.MOVE_RESULT) return@mapNotNull null
        val result = (code[index + 1] as OneRegisterInstruction).registerA
        // 47.5.3 reads another flag between the comparison and its branch.
        val branch = (index + 2..minOf(index + 4, code.size - 1)).firstOrNull { at ->
            code[at].opcode == Opcode.IF_EQZ && code[at].namedRegisters() == listOf(result)
        } ?: return@mapNotNull null
        if ((index + 2 until branch).any { at -> code[at] is OffsetInstruction ||
                ((code[at] as? OneRegisterInstruction)?.registerA == result && code[at].opcode.setsRegister()) } ||
            listOf(receiver, value, expected).any { it !in 0..15 } || !keepsEntryCopy(receiver, index)) return@mapNotNull null
        LegacyAppearanceSite(index, code[index].getReference<MethodReference>()!!, receiver, value, expected)
    }.singleOrNull()
}

private fun target(code: List<Instruction>, index: Int): Int? {
    val branch = code[index] as? OffsetInstruction ?: return null
    val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
    return addresses.indexOf(addresses[index] + branch.codeOffset).takeIf { it in code.indices }
}

/** Keep the nullable native resource in v6, including the value captured by the native repaint. */
internal fun Method.nicknameAppearanceSite(): NicknameAppearanceSite? {
    if (definingClass != NICKNAME_OWNER || !isInstance(PROTOCOL_BIND, "Z", emptyList(), 13)) return null
    val code = implementation!!.instructions.toList()
    val render = code.indices.singleOrNull { index -> index + 2 < code.size &&
        code[index].calls("$INTEGER->intValue()I") && code[index].registers() == listOf(6) &&
        code[index + 1].opcode == Opcode.MOVE_RESULT && code[index + 1].namedRegisters() == listOf(0) &&
        code[index + 2].calls("$NICKNAME_OWNER->$NICKNAME_RENDER(II$STRING)V") &&
        code[index + 2].registers() == listOf(12, 0, 11, 5)
    } ?: return null
    val branch = code.indices.singleOrNull { index -> code[index].opcode == Opcode.IF_NEZ &&
        code[index].namedRegisters() == listOf(6) && target(code, index)?.let { at ->
            at < render && code[at].opcode == Opcode.IGET_OBJECT && code[at].namedRegisters() == listOf(0, 12) &&
                code[at].getReference<FieldReference>()?.toString() == "$PROFILE_PROTOCOL->$PROTOCOL_DATA:$BIZ_DATA"
        } == true
    } ?: return null
    if (0 in RegisterLiveness.of(this).liveInto(branch)) return null
    val capture = code.indices.singleOrNull { code[it].calls("$NICKNAME_REPAINT-><init>(I$NICKNAME_OWNER$INTEGER$STRING)V") &&
        code[it].registers() == listOf(0, 11, 12, 6, 5)
    } ?: return null
    if (capture <= render || code.getOrNull(capture + 1)?.getReference<MethodReference>()?.name != "viewPost") return null
    val boxed = code.indices.singleOrNull { index -> code[index].calls("$INTEGER->valueOf(I)$INTEGER") &&
        code.getOrNull(index + 1)?.namedRegisters() == listOf(6)
    } ?: return null
    val join = boxed + 2
    if (code[join].opcode != Opcode.CONST_4 || (code[join] as? WideLiteralInstruction)?.wideLiteral != 1L) return null
    val nullValue = code.indices.singleOrNull { index -> code[index].opcode == Opcode.MOVE_OBJECT &&
        code[index].namedRegisters() == listOf(6, 7) && index + 1 < code.size && target(code, index + 1) == join
    } ?: return null
    if (boxed < 1 || code[boxed - 1].getReference<FieldReference>()?.toString() != "LX/03rq;->LIZ:I" || nullValue <= capture) return null
    return NicknameAppearanceSite(branch, target(code, branch)!!, render, capture)
}

/**
 * The bind's call to the measured header [measured] when the profile has no name set (48.1.3 `LJJLL`
 * at 0x02aa, with the Add name text). It hands on v6 as TikTok left it, the same native badge or null
 * the badge branch reads, so the local check never reached that header (#549).
 */
internal fun Method.measuredNoNameSite(measured: String): Int? {
    val branch = nicknameAppearanceSite()?.branch ?: return null
    val code = implementation!!.instructions.toList()
    val site = code.indices.singleOrNull { at -> code[at].opcode == Opcode.INVOKE_VIRTUAL &&
        code[at].calls("$NICKNAME_OWNER->$measured($INTEGER$STRING" + "IZ)V") && code[at].registers()?.take(2) == listOf(12, 6)
    } ?: return null
    val flow = ControlFlow.of(this)
    val badge = flow.reachingWrites(6, branch)
    return site.takeIf { badge.isNotEmpty() && flow.reachingWrites(6, site) == badge }
}

/**
 * Where the older header has built its render key and is about to compare it with the one it kept
 * (48.1.3 `Js` 0x010a). The key is a StringBuilder turned String, read against a String field of the
 * component with Kotlin's equals, and stored in that field when they differ. TikTok skips laying the
 * name out while they match, and the key has nothing of the badge picture in it.
 */
internal fun Method.legacyCacheKeySite(): LegacyCacheKeySite? {
    if (legacyAppearanceSite() == null) return null
    val code = implementation!!.instructions.toList()
    val site = code.indices.mapNotNull { at ->
        if (at < 2 || at + 1 >= code.size || code[at].opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = code[at].getReference<FieldReference>() ?: return@mapNotNull null
        val built = code[at - 2].getReference<MethodReference>() ?: return@mapNotNull null
        if (field.definingClass != LEGACY_NICKNAME_OWNER || field.type != STRING || code[at - 2].opcode != Opcode.INVOKE_STATIC ||
            built.returnType != STRING || built.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/StringBuilder;") ||
            code[at - 1].opcode != Opcode.MOVE_RESULT_OBJECT) return@mapNotNull null
        val key = code[at - 1].namedRegisters().single()
        if (!code[at + 1].calls("Lkotlin/jvm/internal/Intrinsics;->LJI($OBJECT$OBJECT)Z") ||
            code[at + 1].registers() != listOf(key, code[at].namedRegisters().first())) return@mapNotNull null
        val kept = code.indices.any { it > at && code[it].opcode == Opcode.IPUT_OBJECT &&
            code[it].namedRegisters().first() == key && code[it].getReference<FieldReference>()?.toString() == field.toString() }
        LegacyCacheKeySite(at, key).takeIf { kept && key in 0..15 }
    }.singleOrNull() ?: return null
    // Only the key's own line runs into the field read, so no path skips the key's local part.
    val flow = ControlFlow.of(this)
    return site.takeIf { flow.instructions.indices.none { at -> at != site.index - 1 &&
        (site.index in flow.normal[at] || site.index in flow.exceptional[at]) } }
}

internal fun Method.nicknameRepaintSite(): Int? {
    if (definingClass != NICKNAME_REPAINT || !isInstance("LIZ", "V", emptyList(), 9)) return null
    val code = implementation!!.instructions.toList()
    return code.indices.singleOrNull { index -> index >= 2 && index + 3 < code.size &&
        code[index - 2].getReference<FieldReference>()?.toString() == "$NICKNAME_REPAINT->LL:$NICKNAME_OWNER" &&
        code[index - 2].namedRegisters() == listOf(2, 8) &&
        code[index - 1].getReference<FieldReference>()?.toString() == "$NICKNAME_REPAINT->LLJJIJIIJIL:$INTEGER" &&
        code[index - 1].namedRegisters() == listOf(0, 8) &&
        code[index].calls("$INTEGER->intValue()I") && code[index].registers() == listOf(0) &&
        code[index + 1].opcode == Opcode.MOVE_RESULT && code[index + 1].namedRegisters() == listOf(1) &&
        code[index + 2].getReference<FieldReference>()?.toString() == "$NICKNAME_REPAINT->LLJJIJIL:I" &&
        code[index + 2].namedRegisters() == listOf(0, 8) &&
        code[index + 3].calls("$NICKNAME_OWNER->$NICKNAME_RENDER(II$STRING)V") && code[index + 3].registers() == listOf(2, 1, 0, 3)
    }
}

/** The original constructor only stores its arguments and accepts a null native badge. */
internal fun Method.nullableNicknameCapture(): Boolean {
    if (definingClass != NICKNAME_REPAINT || !isInstance("<init>", "V", listOf("I", NICKNAME_OWNER, INTEGER, STRING), 5)) return false
    val code = implementation!!.instructions.toList()
    if (code.map { it.opcode } != listOf(Opcode.IPUT_OBJECT, Opcode.IPUT_OBJECT, Opcode.IPUT_OBJECT,
            Opcode.IPUT, Opcode.INVOKE_DIRECT, Opcode.RETURN_VOID)) return false
    val fields = listOf("LL:$NICKNAME_OWNER", "LLJJIJI:$STRING", "LLJJIJIIJIL:$INTEGER", "LLJJIJIL:I")
    val args = listOf(listOf(2, 0), listOf(4, 0), listOf(3, 0), listOf(1, 0))
    return (0..3).all { code[it].getReference<FieldReference>()?.toString() == "$NICKNAME_REPAINT->${fields[it]}" &&
        code[it].namedRegisters() == args[it] } && code[4].calls("Ljava/lang/Object;-><init>()V") &&
        code[4].registers() == listOf(0)
}

/**
 * The native Add name widget owns its plus span, text and account-arrow listeners. Its getter is
 * 48.1.3's `LJLJJLL` (48.0.2 and 48.0.4 `LJLJJL`, 47.9.3 `LJLIIIL`, a name 48.0.2 gives another getter).
 */
internal fun Method.nicknameAddNameSite(): Int? {
    if (definingClass != NICKNAME_OWNER || !isInstance(PROTOCOL_BIND, "Z", emptyList(), 13)) return null
    val code = implementation!!.instructions.toList()
    return code.indices.singleOrNull { at -> at >= 3 &&
        code[at].calls("$ADD_NAME_VIEW->setAddNameText($STRING)V") && code[at].registers() == listOf(0, 5) &&
        code[at - 3].calls("$NICKNAME_OWNER->LJLJJLL()$ADD_NAME_VIEW") &&
        code[at - 3].registers() == listOf(12) && code[at - 2].opcode == Opcode.MOVE_RESULT_OBJECT &&
        code[at - 2].namedRegisters() == listOf(0) && code[at - 1].opcode == Opcode.IF_EQZ &&
        code[at - 1].namedRegisters() == listOf(0) && target(code, at - 1) == at + 1
    }
}

/**
 * 48.0.2 takes the Add name branch first and stages the render's arguments in v14 to v19 for a range
 * call, the Add name flag in v13 last. The native resource is v10 throughout, null in the plain branch.
 */
internal fun Method.navbarAppearanceSite(): NavbarAppearanceSite? {
    if (definingClass != NAVBAR_NICKNAME_OWNER || !isInstance(PROTOCOL_BIND, "Z", emptyList(), 21)) return null
    val code = implementation!!.instructions.toList()
    if (code.firstOrNull()?.opcode != Opcode.MOVE_OBJECT_FROM16 || code[0].namedRegisters() != listOf(9, 20)) return null
    val staging = listOf(Opcode.MOVE_OBJECT to listOf(14, 9), Opcode.MOVE_FROM16 to listOf(16, 11),
        Opcode.MOVE_OBJECT_FROM16 to listOf(17, 3), Opcode.MOVE_OBJECT_FROM16 to listOf(18, 12), Opcode.MOVE_FROM16 to listOf(19, 13))
    val render = code.indices.singleOrNull { at -> at + 7 < code.size &&
        code[at].calls("$INTEGER->intValue()I") && code[at].registers() == listOf(10) &&
        code[at + 1].opcode == Opcode.MOVE_RESULT && code[at + 1].namedRegisters() == listOf(15) &&
        staging.indices.all { step -> code[at + 2 + step].let { it.opcode == staging[step].first && it.namedRegisters() == staging[step].second } } &&
        code[at + 7].calls("$NAVBAR_NICKNAME_OWNER->$NAVBAR_RENDER($NAVBAR_RENDER_PARAMETERS)V") &&
        code[at + 7].registers() == (14..19).toList()
    } ?: return null
    val branch = code.indices.singleOrNull { at -> at < render && code[at].opcode == Opcode.IF_EQZ &&
        code[at].namedRegisters() == listOf(10) && target(code, at)?.let { to -> to > render &&
            code[to].calls("LX/0887;->LIZJ()Lcom/ss/android/ugc/aweme/ILoginService;") } == true
    } ?: return null
    if (6 in RegisterLiveness.of(this).liveInto(branch)) return null
    fun capture(owner: String, parameters: String, registers: IntRange) = code.indices.singleOrNull { at ->
        code[at].calls("$owner-><init>($parameters)V") &&
            code[at].registers() == registers.toList() && code.getOrNull(at + 1)?.getReference<MethodReference>()?.name == "viewPost"
    }
    val capture = capture(NAVBAR_NICKNAME_REPAINT, NAVBAR_REPAINT_PARAMETERS, 6..13) ?: return null
    val addCapture = capture(NAVBAR_ADD_NAME_REPAINT, NAVBAR_CAPTURE_PARAMETERS, 6..12) ?: return null
    val cached = code.indices.singleOrNull { at -> at >= 1 && at + 4 < code.size &&
        code[at].opcode == Opcode.IF_NEZ && code[at].namedRegisters() == listOf(3) &&
        code[at - 1].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_OWNER->$NAVBAR_ADD_NAME_CACHED:Z" &&
        code[at - 1].namedRegisters() == listOf(3, 9) &&
        code[at + 1].getReference<FieldReference>()?.toString() == "$OBJECT_REF->element:$OBJECT" &&
        code[at + 1].namedRegisters() == listOf(3, 8) && code[at + 2].opcode == Opcode.CHECK_CAST &&
        code[at + 2].namedRegisters() == listOf(3) &&
        code[at + 3].calls("$NAVBAR_NICKNAME_OWNER->$NAVBAR_ADD_NAME(I$STRING$STRING)V") &&
        code[at + 3].registers() == listOf(9, 11, 3, 12) && target(code, at) == at + 4
    } ?: return null
    val boxed = code.indices.singleOrNull { at -> code[at].calls("$INTEGER->valueOf(I)$INTEGER") &&
        code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT && code[at + 1].namedRegisters() == listOf(10)
    } ?: return null
    if (code[boxed - 1].getReference<FieldReference>()?.toString() != "LX/03rq;->LIZ:I" ||
        code.indices.count { at -> code[at].opcode == Opcode.MOVE_OBJECT && code[at].namedRegisters() == listOf(10, 1) &&
            at + 1 < code.size && target(code, at + 1) == boxed + 2 } != 1 ||
        capture <= render || addCapture <= cached) return null
    return NavbarAppearanceSite(branch, target(code, branch)!!, render, capture, addCapture, cached)
}

internal fun Method.navbarRepaintSite(): Int? {
    if (definingClass != NAVBAR_NICKNAME_REPAINT || !isInstance("LIZ", "V", emptyList(), 9)) return null
    val code = implementation!!.instructions.toList()
    return code.indices.singleOrNull { at -> at >= 2 && at + 5 < code.size &&
        code[at - 2].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_REPAINT->$NAVBAR_REPAINT_OWNER" &&
        code[at - 2].namedRegisters() == listOf(1, 8) &&
        code[at - 1].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_REPAINT->LLJJIJIL:$INTEGER" &&
        code[at - 1].namedRegisters() == listOf(0, 8) &&
        code[at].calls("$INTEGER->intValue()I") && code[at].registers() == listOf(0) &&
        code[at + 1].opcode == Opcode.MOVE_RESULT && code[at + 1].namedRegisters() == listOf(2) &&
        code[at + 2].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_REPAINT->LLJJJ:I" &&
        code[at + 2].namedRegisters() == listOf(3, 8) &&
        code[at + 3].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_REPAINT->LLJJJIL:$STRING" &&
        code[at + 3].namedRegisters() == listOf(5, 8) &&
        code[at + 4].getReference<FieldReference>()?.toString() == "$NAVBAR_NICKNAME_REPAINT->LLJJJJ:Z" &&
        code[at + 4].namedRegisters() == listOf(6, 8) &&
        code[at + 5].calls("$NAVBAR_NICKNAME_OWNER->$NAVBAR_RENDER($NAVBAR_RENDER_PARAMETERS)V") &&
        code[at + 5].registers() == (1..6).toList()
    }
}

internal fun Method.nullableNavbarCapture(): Boolean {
    val repaint = definingClass == NAVBAR_NICKNAME_REPAINT
    val parameters = listOf(TEXT_VIEW, OBJECT_REF, NAVBAR_NICKNAME_OWNER, INTEGER, "I", STRING) + if (repaint) listOf("Z") else emptyList()
    if (definingClass !in listOf(NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT) ||
        !isInstance("<init>", "V", parameters, parameters.size + 1)) return false
    val code = implementation!!.instructions.toList()
    if (code.map { it.opcode } != listOf(Opcode.IPUT_OBJECT, Opcode.IPUT_OBJECT, Opcode.IPUT_OBJECT, Opcode.IPUT_OBJECT,
            Opcode.IPUT, Opcode.IPUT_OBJECT) + (if (repaint) listOf(Opcode.IPUT_BOOLEAN) else emptyList()) +
            listOf(Opcode.INVOKE_DIRECT, Opcode.RETURN_VOID)) return false
    val fields = listOf("LL:$TEXT_VIEW", "LLJJIJI:$OBJECT_REF", NAVBAR_REPAINT_OWNER,
        "LLJJIJIL:$INTEGER", "LLJJJ:I", "LLJJJIL:$STRING") + if (repaint) listOf("LLJJJJ:Z") else emptyList()
    return fields.indices.all { at -> code[at].getReference<FieldReference>()?.toString() == "$definingClass->${fields[at]}" &&
        code[at].namedRegisters() == listOf(at + 1, 0) } && code[fields.size].calls("$OBJECT-><init>()V") &&
        code[fields.size].registers() == listOf(0)
}

internal fun Method.navbarAddNameRepaintSite(): Boolean {
    if (definingClass != NAVBAR_ADD_NAME_REPAINT || !isInstance("LIZ", "V", emptyList(), 9)) return false
    val code = implementation!!.instructions.toList()
    return code.indices.count { at -> at >= 3 && code[at].calls("$NAVBAR_NICKNAME_OWNER->$NAVBAR_ADD_NAME(I$STRING$STRING)V") &&
        code[at].registers() == listOf(2, 1, 5, 0) &&
        code[at - 3].getReference<FieldReference>()?.toString() == "$NAVBAR_ADD_NAME_REPAINT->$NAVBAR_REPAINT_OWNER" &&
        code[at - 3].namedRegisters() == listOf(2, 8) &&
        code[at - 2].getReference<FieldReference>()?.toString() == "$NAVBAR_ADD_NAME_REPAINT->LLJJJ:I" &&
        code[at - 2].namedRegisters() == listOf(1, 8) &&
        code[at - 1].getReference<FieldReference>()?.toString() == "$NAVBAR_ADD_NAME_REPAINT->LLJJJIL:$STRING" &&
        code[at - 1].namedRegisters() == listOf(0, 8)
    } == 1
}

/** All native plus/tag/dropdown spans are complete at this join, before publication or caching. */
internal fun Method.navbarAddNameSite(): Int? {
    if (definingClass != NAVBAR_NICKNAME_OWNER || !isInstance(NAVBAR_ADD_NAME, "V", listOf("I", STRING, STRING), 21)) return null
    val code = implementation!!.instructions.toList()
    if (code.none { it.opcode == Opcode.MOVE_OBJECT_FROM16 && it.namedRegisters() == listOf(3, 17) }) return null
    // The navbar's action ability: its getter on 47.x and 48.0.4 (47.4.3 `LJLJLLL`, 47.5.3 `LJLJL`, 48.0.4 `LJLZ`),
    // its lazy field's getValue and a cast on 48.0.2.
    fun readsActionAbility(index: Int): Boolean {
        val read = code[index]
        if (read.opcode == Opcode.INVOKE_VIRTUAL) {
            val getter = read.getReference<MethodReference>() ?: return false
            return read.registers() == listOf(3) && getter.definingClass == NAVBAR_NICKNAME_OWNER &&
                getter.parameterTypes.isEmpty() && getter.returnType == NAVBAR_ACTION_ABILITY &&
                code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
        }
        return index + 3 < code.size && read.opcode == Opcode.IGET_OBJECT && read.namedRegisters().getOrNull(1) == 3 &&
            read.getReference<FieldReference>()?.definingClass == NAVBAR_NICKNAME_OWNER &&
            code[index + 1].getReference<MethodReference>()?.let { it.name == "getValue" && it.returnType == OBJECT } == true &&
            code[index + 2].opcode == Opcode.MOVE_RESULT_OBJECT && code[index + 3].opcode == Opcode.CHECK_CAST &&
            code[index + 3].getReference<TypeReference>()?.type == NAVBAR_ACTION_ABILITY
    }
    val at = code.indices.singleOrNull { index -> index >= 3 && readsActionAbility(index) &&
        (index - 3 until index).all { before -> code[before].setsSpan() && code[before].registers()?.first() == 4 }
    } ?: return null
    val publication = code.indices.filter { code[it].getReference<FieldReference>()?.toString() in listOf(
        "LX/0QdY;->LIZJ:$SPANNABLE", "$NAVBAR_NICKNAME_OWNER->LLLILZJ:$SPANNABLE", "LX/0F9X;->LIZJ:Ljava/lang/CharSequence;") }
    if (publication.isEmpty() || publication.any { it <= at } ||
        code.indices.count { before -> before < at && code[before].opcode == Opcode.NEW_INSTANCE &&
            code[before].getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()?.type == SPANNABLE &&
            code[before].namedRegisters() == listOf(4) } != 1) return null
    return at
}

/**
 * A span applied to the builder: the direct setSpan call, or the static try/catch wrapper R8 outlines
 * it into on 47.7.2 but not 47.7.3 (`LX/00kA;->t2(SpannableStringBuilder, Object, III)V`), builder
 * first either way.
 */
private fun Instruction.setsSpan(): Boolean {
    if (calls("$SPANNABLE->setSpan($OBJECT" + "III)V")) return true
    val wrapper = getReference<MethodReference>() ?: return false
    return opcode == Opcode.INVOKE_STATIC && wrapper.returnType == "V" &&
        wrapper.parameterTypes.map(CharSequence::toString) == listOf(SPANNABLE, OBJECT, "I", "I", "I")
}

/**
 * Where a renderer sets its badge's own span (#549): the one host icon factory call whose configuration's
 * resource (`LIZ`) is the renderer's badge, then each setSpan the span reaches before its register is
 * written again. The badge is the first parameter, as an int or an unboxed Integer, or the older header's native
 * blue badge literal; the account arrow and alert icons come from other resources and stay native.
 */
internal fun Method.badgeSpanSites(): List<Int>? {
    val body = implementation ?: return null
    if (AccessFlags.STATIC.isSet(accessFlags)) return null
    val code = body.instructions.toList()
    val parameters = parameterTypes.map(CharSequence::toString)
    val firstParameter = body.registerCount - parameters.map { if (it == "J" || it == "D") 2 else 1 }.sum()
    fun writes(at: Int, register: Int) =
        code[at].opcode.setsRegister() && (code[at] as? OneRegisterInstruction)?.registerA == register
    fun writer(register: Int, before: Int) = (before - 1 downTo 0).firstOrNull { at -> writes(at, register) }
    fun badgeValue(register: Int, at: Int): Boolean {
        val write = writer(register, at)
            ?: return register == firstParameter && parameters.firstOrNull() == "I"
        val value = code[write]
        if (value is WideLiteralInstruction && value.opcode in setOf(Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16)) {
            return value.wideLiteral == NATIVE_BLUE_BADGE.toLong()
        }
        return value.opcode == Opcode.MOVE_RESULT && write >= 1 && parameters.firstOrNull() == INTEGER &&
            code[write - 1].calls("$INTEGER->intValue()I") && code[write - 1].registers() == listOf(firstParameter) &&
            writer(firstParameter, write - 1) == null
    }
    val factories = code.indices.filter { at -> at + 1 < code.size &&
        code[at].calls("$BADGE_ICON->LIZIZ(I$CONTEXT)$BADGE_SPAN") && code[at + 1].opcode == Opcode.MOVE_RESULT_OBJECT
    }.filter { at ->
        val icon = code[at].registers()!!.first()
        val created = (at - 1 downTo 0).firstOrNull { before -> code[before].opcode == Opcode.NEW_INSTANCE &&
            code[before].namedRegisters() == listOf(icon) &&
            code[before].getReference<TypeReference>()?.type == BADGE_ICON } ?: return@filter false
        val configured = (at - 1 downTo created + 1).filter { before -> code[before].opcode == Opcode.IPUT &&
            code[before].getReference<FieldReference>()?.toString() == "$BADGE_ICON->LIZ:I" &&
            (code[before] as TwoRegisterInstruction).registerB == icon }
        configured.size == 1 && badgeValue((code[configured.single()] as TwoRegisterInstruction).registerA, configured.single())
    }
    val factory = factories.singleOrNull() ?: return null
    val span = (code[factory + 1] as OneRegisterInstruction).registerA
    // Followed by branch, not by listing: 48.1.3 lays the no-context fallback out of line after the
    // factory (a null moved into the span's register, then a goto back above the setSpan calls).
    val successors = runCatching { ControlFlow.of(this).normal }.getOrNull() ?: return null
    val reached = sortedSetOf<Int>()
    val pending = ArrayDeque(successors[factory + 1])
    while (pending.isNotEmpty()) {
        val at = pending.removeFirst()
        if (reached.add(at) && !writes(at, span)) pending.addAll(successors[at])
    }
    val sites = reached.filter { at -> code[at].setsSpan() && code[at].registers()?.getOrNull(1) == span }
    return sites.takeIf { it.isNotEmpty() && it.all { at -> code[at].registers()!!.let { args -> args.size == 5 && args.all { it in 0..15 } } } }
}

/** The four renderers that draw a profile name's badge, each with the extension call that sets its span. */
internal fun badgeSpanRenderers(nickname: ClassDef, navbar: ClassDef, legacy: Method): List<Pair<Method, String>> {
    fun ClassDef.renderer(name: String, parameters: List<String>) = methods.singleOrNull { it.name == name &&
        it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == parameters && !AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: throw PatchException("$APPEARANCE: missing badge renderer $type->$name")
    val header = nickname.renderer(NICKNAME_RENDER, listOf("I", "I", STRING))
    // The header renderer hands its badge, boxed, to the measured layout (48.0.2 `LJJLJLI`, 48.0.4 `LJJLL`) when TikTok's flag says so.
    val layoutParameters = listOf(INTEGER, STRING, "I", "Z")
    val layout = header.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.singleOrNull {
        it.definingClass == NICKNAME_OWNER && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == layoutParameters
    }?.let { nickname.renderer(it.name, layoutParameters) } ?: throw PatchException("$APPEARANCE: missing measured header renderer")
    return listOf(header to HEADER_BADGE_SPAN, layout to HEADER_LAYOUT_BADGE_SPAN,
        navbar.renderer(NAVBAR_RENDER, listOf("I", "I", STRING, STRING, "Z")) to NAVBAR_BADGE_SPAN, legacy to LEGACY_BADGE_SPAN)
}

/**
 * Each site keeps its registers; only the setSpan becomes the extension's, which sets the same span or
 * the picture. Sites are read again here, after any earlier edit to the same method moved them.
 */
internal fun MutableMethod.replaceBadgeSpans(expected: Int, hook: String) {
    val sites = badgeSpanSites()
    if (sites?.size != expected) throw PatchException("$APPEARANCE: badge span in $name changed")
    val code = implementation!!.instructions.toList()
    for (at in sites) {
        replaceInstruction(at, "invoke-static { ${code[at].registers()!!.joinToString { "v$it" }} }, " +
            "$LOCAL_APPEARANCE->$hook($SPANNABLE$OBJECT" + "III)V")
    }
}

/** The warning reads its text view by id (47.4.3 0x7f0a66a5, 47.5.3 0x7f0a66d0) and casts it straight to TextView. */
private fun List<Instruction>.readsWarningText() = indices.any { at -> at + 2 < size &&
    this[at].calls("$VIEW->findViewById(I)$VIEW") && this[at + 2].opcode == Opcode.CHECK_CAST &&
    this[at + 2].getReference<TypeReference>()?.type == "Landroid/widget/TextView;"
}

/**
 * Constant provenance distinguishes VISIBLE attempts from the two native GONE calls. The bind and the
 * (View)V refresh (47.4.3 `LJJLIIIJLLLLLLLZ`, 47.5.3 `LJJLIIJ`, 48.0.2 `LJJLJLI`) both read the warning text view.
 */
internal fun Method.noticeAppearanceSites(): List<NoticeAppearanceSite> {
    if (definingClass != RESTRICTION_OWNER || !(isInstance(PROTOCOL_BIND, "Z", emptyList(), 7) ||
            (returnType == "V" && parameterTypes.map(CharSequence::toString) == listOf(VIEW) &&
                !AccessFlags.STATIC.isSet(accessFlags) && implementation?.registerCount == 6))) return emptyList()
    val code = implementation!!.instructions.toList()
    val calls = code.indices.filter { code[it].calls(NOTICE_VISIBILITY) && code[it].opcode == Opcode.INVOKE_STATIC }
    if (calls.size != 2 || !code.readsWarningText()) return emptyList()
    fun reads(value: Long) = code.indices.flatMap { index ->
        val constant = code[index] as? WideLiteralInstruction ?: return@flatMap emptyList<Int>()
        if (constant.wideLiteral != value || !code[index].opcode.name.startsWith("const")) return@flatMap emptyList<Int>()
        val register = (constant as? OneRegisterInstruction)?.registerA ?: return@flatMap emptyList<Int>()
        literalReads(index).filter { it in calls && code[it].registers()?.firstOrNull() == register }
    }.distinct()
    val visible = reads(0)
    val gone = reads(8)
    if (visible.size != 1 || gone.size != 1 || (visible + gone).toSet() != calls.toSet()) return emptyList()
    return visible.map { index ->
        val args = code[index].registers()!!
        if (args.size != 2) return emptyList()
        NoticeAppearanceSite(index, args[0], args[1])
    }
}

private fun bridge(owner: String, name: String, parameters: List<String>, result: String, locals: Int,
    visible: Boolean = false, instructions: String): MutableMethod = MutableMethod(ImmutableMethod(owner, name,
    parameters.map { ImmutableMethodParameter(it, null, null) }, result,
    (if (visible) AccessFlags.PUBLIC.value else AccessFlags.PRIVATE.value) or AccessFlags.SYNTHETIC.value,
    null, null, ImmutableMethodImplementation(locals + parameters.size + 1, emptyList(), null, null))).apply {
        addInstructionsWithLabels(0, instructions)
    }

/**
 * Leaves v[register] null or the profile's uid and walks the holders in v[scratch], which nothing
 * reads after the label. ART's verifier does not narrow a reference on if-eqz, so a holder left in
 * the uid register merges with the String path to Object at the label, and a String use after it
 * fails verification for the whole class (#165: the profile tab crashed on 0.72.0 to 0.74.0).
 */
private fun uidRead(getter: Method, register: Int, scratch: Int, fallback: String, receiver: String = "p0") = """
    const/4 v$register, 0x0
    invoke-virtual { $receiver }, ${getter.descriptor()}
    move-result-object v$scratch
    if-eqz v$scratch, :$fallback
    invoke-virtual { v$scratch }, $PROFILE_COMMON_INFO->getUserProfileInfo()$PROFILE_INFO
    move-result-object v$scratch
    if-eqz v$scratch, :$fallback
    invoke-virtual { v$scratch }, $PROFILE_INFO->getUid()$STRING
    move-result-object v$register
"""

/** [identity] is the component's own "user_account_user_name" check (47.4.3 `zr`, 47.5.3 `yr`). */
internal fun legacyAppearanceBridge(getter: Method, original: MethodReference, identity: String) = bridge(
    LEGACY_NICKNAME_OWNER, APPEARANCE_LEGACY, listOf(BOOLEAN, BOOLEAN), "Z", 5, instructions = """
        invoke-static { p1, p2 }, ${original.descriptor()}
        move-result v0
        invoke-static {}, $LOCAL_APPEARANCE->$BADGE_RENDER_END()V
        if-nez v0, :native_badge
        if-eqz p1, :native_badge
        invoke-virtual { p0 }, $LEGACY_NICKNAME_OWNER->$identity()Z
        move-result v1
        if-eqz v1, :native_badge
        ${uidRead(getter, 2, 4, "native_badge")}
        const-string v3, "user_account_user_name"
        invoke-static { p1, v2, v3 }, $LOCAL_APPEARANCE->legacyBadge($BOOLEAN$STRING$STRING)$BOOLEAN
        move-result-object v1
        if-eqz v1, :native_badge
        invoke-virtual { v1 }, $BOOLEAN->booleanValue()Z
        move-result v0
        :native_badge
        return v0
    """)

private fun component(owner: String) = when (owner) {
    NICKNAME_OWNER -> "user_info_nickname"
    NAVBAR_NICKNAME_OWNER -> "nav_bar_center_nickname"
    else -> throw PatchException("$APPEARANCE: unknown nickname owner")
}

internal fun nicknameAppearanceBridge(getter: Method, owner: String = NICKNAME_OWNER) = bridge(owner, APPEARANCE_SELECT,
    listOf(INTEGER), INTEGER, 5, instructions = """
        move-object v0, p1
        if-nez v0, :native_badge
        iget-object v2, p0, $PROFILE_PROTOCOL->$PROTOCOL_DATA:$BIZ_DATA
        instance-of v3, v2, $NICKNAME_DATA
        if-eqz v3, :native_badge
        check-cast v2, $NICKNAME_DATA
        invoke-virtual { v2 }, $NICKNAME_DATA->getVerifyIcon()$NATIVE_ICON
        move-result-object v2
        if-nez v2, :native_badge
        ${uidRead(getter, 1, 4, "native_badge")}
        const/4 v2, 0x1
        const-string v3, "${component(owner)}"
        invoke-static { p1, v2, v1, v3 }, $LOCAL_APPEARANCE->badgeResource(${INTEGER}Z$STRING$STRING)$INTEGER
        move-result-object v0
        :native_badge
        return-object v0
    """)

/**
 * Native callbacks capture the original nullable resource, never a local replacement. The navbar's
 * renderer takes six registers, so the selected int replaces the resource in p1 for one range call.
 * The native render is marked while it runs with whether TikTok had a badge of its own, so the badge
 * span it sets can carry the picked picture only when the check is ours (#549).
 */
internal fun nicknameRenderBridge(owner: String = NICKNAME_OWNER) = bridge(owner, APPEARANCE_RENDER,
    listOf(INTEGER, "I", STRING) + if (owner == NAVBAR_NICKNAME_OWNER) listOf(STRING, "Z") else emptyList(),
    "V", 2, visible = true, instructions = """
        invoke-direct { p0, p1 }, $owner->$APPEARANCE_SELECT($INTEGER)$INTEGER
        move-result-object v0
        if-eqz v0, :native_rebind
        const-string v1, "${component(owner)}"
        invoke-static { p1, v1 }, $LOCAL_APPEARANCE->$BADGE_RENDER_BEGIN($INTEGER$STRING)V
        invoke-virtual { v0 }, $INTEGER->intValue()I
        ${if (owner == NAVBAR_NICKNAME_OWNER) "move-result p1\n        invoke-virtual/range { p0 .. p5 }, $owner->$NAVBAR_RENDER($NAVBAR_RENDER_PARAMETERS)V"
          else "move-result v0\n        invoke-virtual { p0, v0, p2, p3 }, $owner->$NICKNAME_RENDER(II$STRING)V"}
        invoke-static {}, $LOCAL_APPEARANCE->$BADGE_RENDER_END()V
        return-void
        :native_rebind
        invoke-virtual { p0 }, $owner->$PROTOCOL_BIND()Z
        return-void
    """)

/**
 * The bind's measured header call for a profile with no name set (#549), [measured] being that header
 * (48.1.3 `LJJLL`). The badge is chosen the way the named header's is, and the render is marked while
 * it runs, so the badge span it sets carries the picked picture only when the check is ours.
 */
internal fun nicknameMeasuredBridge(measured: String) = bridge(NICKNAME_OWNER, APPEARANCE_MEASURED,
    listOf(INTEGER, STRING, "I", "Z"), "V", 2, instructions = """
        invoke-direct { p0, p1 }, $NICKNAME_OWNER->$APPEARANCE_SELECT($INTEGER)$INTEGER
        move-result-object v0
        if-eqz v0, :native_measured
        const-string v1, "${component(NICKNAME_OWNER)}"
        invoke-static { p1, v1 }, $LOCAL_APPEARANCE->$BADGE_RENDER_BEGIN($INTEGER$STRING)V
        invoke-virtual { p0, v0, p2, p3, p4 }, $NICKNAME_OWNER->$measured($INTEGER${STRING}IZ)V
        invoke-static {}, $LOCAL_APPEARANCE->$BADGE_RENDER_END()V
        return-void
        :native_measured
        invoke-virtual { p0, p1, p2, p3, p4 }, $NICKNAME_OWNER->$measured($INTEGER${STRING}IZ)V
        return-void
    """)

internal fun nicknameBeginBridge(getter: Method, owner: String) = bridge(owner, APPEARANCE_BEGIN,
    emptyList(), "V", 3, instructions = """
        ${uidRead(getter, 0, 2, "identity_ready")}
        :identity_ready
        const-string v1, "${component(owner)}"
        invoke-static { p0, v0, v1 }, $LOCAL_APPEARANCE->beginNicknameBind($OBJECT$STRING$STRING)V
        return-void
    """)

internal fun nicknameCurrentBridge(getter: Method, repaint: String) = bridge(repaint, APPEARANCE_CURRENT,
    emptyList(), "Z", 4, instructions = """
        iget-object v0, p0, $repaint->${if (repaint == NICKNAME_REPAINT) "LL:$NICKNAME_OWNER" else NAVBAR_REPAINT_OWNER}
        if-eqz v0, :stale
        ${uidRead(getter, 1, 3, "identity_ready", "v0")}
        :identity_ready
        const-string v2, "${component(if (repaint == NICKNAME_REPAINT) NICKNAME_OWNER else NAVBAR_NICKNAME_OWNER)}"
        invoke-static { p0, v0, v1, v2 }, $LOCAL_APPEARANCE->currentNicknameRepaint($OBJECT$OBJECT$STRING$STRING)Z
        move-result v0
        return v0
        :stale
        const/4 v0, 0x0
        return v0
    """)

/** Construct only the host's existing icon configuration and native image span. */
internal fun nicknameAppendBridge(getter: Method, owner: String) = bridge(owner, APPEARANCE_APPEND,
    listOf(SPANNABLE), SPANNABLE, 6, instructions = """
        const/4 v0, 0x0
        invoke-direct { p0, v0 }, $owner->$APPEARANCE_SELECT($INTEGER)$INTEGER
        move-result-object v0
        if-eqz v0, :native_text
        invoke-virtual { p0 }, $PROFILE_PROTOCOL->getContext()$CONTEXT
        move-result-object v3
        if-eqz v3, :native_text
        new-instance v2, $BADGE_ICON
        invoke-direct { v2 }, $BADGE_ICON-><init>()V
        const v0, $NATIVE_BLUE_BADGE
        iput v0, v2, $BADGE_ICON->LIZ:I
        const/16 v0, 0x10
        invoke-static { v0 }, $INTEGER->valueOf(I)$INTEGER
        move-result-object v0
        invoke-static { v0 }, $DIMENSION_DP->LIZIZ(Ljava/lang/Number;)F
        move-result v0
        invoke-static { v0 }, $PIXEL_ROUND->LIZJ(F)I
        move-result v0
        iput v0, v2, $BADGE_ICON->LIZIZ:I
        iput v0, v2, $BADGE_ICON->LIZJ:I
        const/4 v0, 0x2
        invoke-virtual { v2, v0, v3 }, $BADGE_ICON->LIZIZ(I$CONTEXT)$BADGE_SPAN
        move-result-object v2
        const/4 v0, 0x0
        invoke-direct { p0, v0 }, $owner->$APPEARANCE_SELECT($INTEGER)$INTEGER
        move-result-object v0
        if-eqz v0, :native_text
        ${uidRead(getter, 1, 5, "native_text")}
        const-string v4, "${component(owner)}"
        invoke-static { p0, p1, v2, v1, v4 }, $LOCAL_APPEARANCE->badgeText($OBJECT$SPANNABLE$OBJECT$STRING$STRING)$SPANNABLE
        move-result-object v0
        return-object v0
        :native_text
        invoke-static { p0 }, $LOCAL_APPEARANCE->clearLocalNicknameText($OBJECT)V
        return-object p1
    """)

internal fun nicknameAddNameBridge() = bridge(NICKNAME_OWNER, APPEARANCE_ADD_NAME, listOf(ADD_NAME_VIEW, STRING),
    "V", 3, instructions = """
        invoke-virtual { p1, p2 }, $ADD_NAME_VIEW->setAddNameText($STRING)V
        iget-object v2, p1, $ADD_NAME_VIEW->LL:$TEXT_VIEW
        if-eqz v2, :done
        invoke-virtual { v2 }, Landroid/widget/TextView;->getText()Ljava/lang/CharSequence;
        move-result-object v0
        if-eqz v0, :done
        new-instance v1, $SPANNABLE
        invoke-direct { v1, v0 }, $SPANNABLE-><init>(Ljava/lang/CharSequence;)V
        invoke-direct { p0, v1 }, $NICKNAME_OWNER->$APPEARANCE_APPEND($SPANNABLE)$SPANNABLE
        move-result-object v0
        if-eq v0, v1, :done
        invoke-virtual { v2, v0 }, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V
        :done
        return-void
    """)

/** A prior local Add name must be rebuilt from native inputs, including when Pause is now on. */
internal fun nicknameCachedBridge() = bridge(NAVBAR_NICKNAME_OWNER, APPEARANCE_CACHED, listOf("Z"), "Z", 1,
    instructions = """
        invoke-static { p0 }, $LOCAL_APPEARANCE->hasLocalNicknameText($OBJECT)Z
        move-result v0
        if-eqz v0, :native_cache
        const/4 v0, 0x0
        return v0
        :native_cache
        return p1
    """)

internal fun noticeAppearanceBridge(getter: Method) = bridge(RESTRICTION_OWNER, APPEARANCE_NOTICE,
    listOf("I", VIEW), "V", 5, instructions = """
        move v0, p1
        ${uidRead(getter, 1, 4, "native_visibility")}
        iget-object v2, p0, $PROFILE_PROTOCOL->$PROTOCOL_ROOT:$VIEW
        const-string v3, "user_account_ags_warning"
        invoke-static { v0, p2, v2, v1, v3 }, $LOCAL_APPEARANCE->noticeVisibility(I$VIEW$VIEW$STRING$STRING)I
        move-result v0
        :native_visibility
        invoke-static { v0, p2 }, $NOTICE_VISIBILITY
        return-void
    """)

internal fun MutableMethod.replaceLegacyAppearance(site: LegacyAppearanceSite) {
    if (legacyAppearanceSite() != site) throw PatchException("$APPEARANCE: older nickname bind changed")
    replaceInstruction(site.index, "invoke-direct { v${site.receiver}, v${site.value}, v${site.expected} }, " +
        "$LEGACY_NICKNAME_OWNER->$APPEARANCE_LEGACY($BOOLEAN$BOOLEAN)Z")
}

internal fun MutableMethod.replaceNicknameAppearance(site: NicknameAppearanceSite) {
    if (nicknameAppearanceSite() != site) throw PatchException("$APPEARANCE: current nickname bind changed")
    val target = implementation!!.instructions.toList()[site.target] as BuilderInstruction
    replaceInstruction(site.render, "invoke-virtual { p0, v6, v11, v5 }, $NICKNAME_OWNER->$APPEARANCE_RENDER(${INTEGER}I$STRING)V")
    replaceInstruction(site.render + 1, "nop")
    replaceInstruction(site.render + 2, "nop")
    replaceInstruction(site.branch, "invoke-direct { p0, v6 }, $NICKNAME_OWNER->$APPEARANCE_SELECT($INTEGER)$INTEGER")
    addInstructionsWithLabels(site.branch + 1, "move-result-object v0\nif-nez v0, :native_badge_layout",
        ExternalLabel("native_badge_layout", target))
}

/** The no-name measured call keeps its registers and goes through the bridge, before the bind's other edits move it. */
internal fun MutableMethod.replaceMeasuredNoName(site: Int, measured: String) {
    if (measuredNoNameSite(measured) != site) throw PatchException("$APPEARANCE: no-name measured header changed")
    val args = implementation!!.instructions.toList()[site].registers()!!
    replaceInstruction(site, "invoke-direct { ${args.joinToString { "v$it" }} }, " +
        "$NICKNAME_OWNER->$APPEARANCE_MEASURED($INTEGER$STRING" + "IZ)V")
}

/**
 * The key passes through the extension between its build and the compare, so the key the component
 * keeps for next time carries the badge picture too. Nothing jumps onto the compare's field read.
 */
internal fun MutableMethod.replaceLegacyCacheKey(site: LegacyCacheKeySite) {
    if (legacyCacheKeySite() != site) throw PatchException("$APPEARANCE: older header render key changed")
    addInstructionsWithLabels(site.index, """
        invoke-static { v${site.key} }, $LOCAL_APPEARANCE->$LEGACY_CACHE_KEY($STRING)$STRING
        move-result-object v${site.key}
    """)
}

internal fun MutableMethod.replaceNicknameRepaint(index: Int) {
    if (nicknameRepaintSite() != index) throw PatchException("$APPEARANCE: deferred nickname bind changed")
    replaceInstruction(index, "move-object v1, v0")
    replaceInstruction(index + 1, "nop")
    replaceInstruction(index + 3, "invoke-virtual { v2, v1, v0, v3 }, $NICKNAME_OWNER->$APPEARANCE_RENDER(${INTEGER}I$STRING)V")
}

internal fun MutableMethod.replaceNicknameAddName(index: Int) {
    if (nicknameAddNameSite() != index) throw PatchException("$APPEARANCE: Add name widget changed")
    replaceInstruction(index, "invoke-direct { p0, v0, v5 }, $NICKNAME_OWNER->$APPEARANCE_ADD_NAME($ADD_NAME_VIEW$STRING)V")
}

internal fun MutableMethod.replaceNavbarAppearance(site: NavbarAppearanceSite) {
    if (navbarAppearanceSite() != site) throw PatchException("$APPEARANCE: navbar nickname bind changed")
    val nativePlain = implementation!!.instructions.toList()[site.target] as BuilderInstruction
    // The resource itself goes where the native int was staged, so the range call keeps its other arguments.
    replaceInstruction(site.render, "move-object/from16 v15, v10")
    replaceInstruction(site.render + 1, "nop")
    replaceInstruction(site.render + 7, "invoke-virtual/range { v14 .. v19 }, $NAVBAR_NICKNAME_OWNER->$APPEARANCE_RENDER(${INTEGER}I$STRING$STRING" + "Z)V")
    // Insert at the later site first so the earlier index still holds (48.0.2 checks the cache before the badge).
    for (at in listOf(site.branch, site.cached).sortedDescending()) {
        if (at == site.cached) {
            addInstructionsWithLabels(at, """
                invoke-direct { v9, v3 }, $NAVBAR_NICKNAME_OWNER->$APPEARANCE_CACHED(Z)Z
                move-result v3
            """)
        } else {
            replaceInstruction(at, "invoke-direct { v9, v10 }, $NAVBAR_NICKNAME_OWNER->$APPEARANCE_SELECT($INTEGER)$INTEGER")
            addInstructionsWithLabels(at + 1, "move-result-object v6\nif-eqz v6, :native_plain",
                ExternalLabel("native_plain", nativePlain))
        }
    }
}

internal fun MutableMethod.replaceNavbarRepaint(index: Int) {
    if (navbarRepaintSite() != index) throw PatchException("$APPEARANCE: navbar deferred nickname changed")
    replaceInstruction(index, "move-object v2, v0")
    replaceInstruction(index + 1, "nop")
    replaceInstruction(index + 5, "invoke-virtual/range { v1 .. v6 }, $NAVBAR_NICKNAME_OWNER->$APPEARANCE_RENDER(${INTEGER}I$STRING$STRING" + "Z)V")
}

internal fun MutableMethod.replaceNavbarAddName(index: Int) {
    if (navbarAddNameSite() != index) throw PatchException("$APPEARANCE: navbar Add name span join changed")
    addInstructionsAtControlFlowLabel(index, """
        invoke-direct { v3, v4 }, $NAVBAR_NICKNAME_OWNER->$APPEARANCE_APPEND($SPANNABLE)$SPANNABLE
        move-result-object v4
    """)
}

internal fun MutableMethod.trackNicknameBinding() {
    val callbacks = when (definingClass) {
        NICKNAME_OWNER -> listOf(NICKNAME_REPAINT)
        NAVBAR_NICKNAME_OWNER -> listOf(NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)
        else -> throw PatchException("$APPEARANCE: unknown binding owner")
    }
    val code = implementation!!.instructions.toList()
    val captures = callbacks.map { callback -> code.indices.singleOrNull { at ->
        code[at].getReference<MethodReference>()?.let { it.definingClass == callback && it.name == "<init>" } == true
    } ?: throw PatchException("$APPEARANCE: expected one original callback capture") }
    for (at in captures.sortedDescending()) {
        val args = code[at].registers()!!
        val owner = if (definingClass == NICKNAME_OWNER) args[2] else args[3]
        addInstructionsWithLabels(at + 1,
            "invoke-static { v${args[0]}, v$owner }, $LOCAL_APPEARANCE->captureNicknameRepaint($OBJECT$OBJECT)V")
    }
    addInstructionsWithLabels(0, "invoke-direct/range { p0 .. p0 }, $definingClass->$APPEARANCE_BEGIN()V")
}

internal fun MutableMethod.guardNicknameRepaint() {
    if (definingClass !in listOf(NICKNAME_REPAINT, NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT) ||
        !isInstance("LIZ", "V", emptyList(), 9)) throw PatchException("$APPEARANCE: unexpected deferred repaint")
    val first = implementation!!.instructions.first() as BuilderInstruction
    if (first.opcode != Opcode.IGET_OBJECT || first.namedRegisters() != listOf(0, 8)) {
        throw PatchException("$APPEARANCE: native repaint entry changed")
    }
    addInstructionsWithLabels(0, """
        invoke-direct { p0 }, $definingClass->$APPEARANCE_CURRENT()Z
        move-result v0
        if-nez v0, :native_repaint
        return-void
    """, ExternalLabel("native_repaint", first))
}

internal fun MutableMethod.replaceNoticeAppearance(site: NoticeAppearanceSite) {
    if (noticeAppearanceSites().singleOrNull() != site) throw PatchException("$APPEARANCE: warning visibility changed")
    val receiver = implementation!!.registerCount - parameterTypes.size - 1
    if (receiver > 15 || listOf(site.visibility, site.view).any { it !in 0..15 }) {
        throw PatchException("$APPEARANCE: warning arguments cannot be encoded")
    }
    replaceInstruction(site.index, "invoke-direct { p0, v${site.visibility}, v${site.view} }, $RESTRICTION_OWNER->$APPEARANCE_NOTICE(I$VIEW)V")
}

private fun ClassDef.requireComponent(name: String) {
    val getter = methods.singleOrNull { it.name == "getName" && it.parameterTypes.isEmpty() && it.returnType == STRING }
    if (getter?.implementation?.instructions?.mapNotNull { it.getReference<StringReference>()?.string } != listOf(name)) {
        throw PatchException("$APPEARANCE: unexpected component $type")
    }
}

/** The older nickname component's own "user_account_user_name" check (47.4.3 `zr`, 47.5.3 `yr`). */
internal fun ClassDef.userNameIdentity(): Method? = methods.singleOrNull { method ->
    method.returnType == "Z" && method.parameterTypes.isEmpty() && !AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.implementation?.instructions?.mapNotNull { it.getReference<StringReference>()?.string } == listOf("user_account_user_name")
}

internal fun hookLocalProfileAppearance() {
    val legacyOwner = classDefBy(LEGACY_NICKNAME_OWNER)
    val nicknameOwner = classDefBy(NICKNAME_OWNER)
    val navbarOwner = classDefBy(NAVBAR_NICKNAME_OWNER)
    val warningOwner = classDefBy(RESTRICTION_OWNER)
    nicknameOwner.requireComponent("user_info_nickname")
    navbarOwner.requireComponent("nav_bar_center_nickname")
    warningOwner.requireComponent("user_account_ags_warning")
    val legacy = legacyOwner.methods.mapNotNull { method -> method.legacyAppearanceSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing older native badge decision")
    val nickname = nicknameOwner.methods.mapNotNull { method -> method.nicknameAppearanceSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing current native badge join")
    val repaint = classDefBy(NICKNAME_REPAINT).methods.mapNotNull { method -> method.nicknameRepaintSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing original-resource deferred repaint")
    val addName = nickname.first.nicknameAddNameSite()
        ?: throw PatchException("$APPEARANCE: missing native Add name widget")
    val navbar = navbarOwner.methods.mapNotNull { method -> method.navbarAppearanceSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing navbar native badge join")
    val navbarRepaint = classDefBy(NAVBAR_NICKNAME_REPAINT).methods.mapNotNull { method -> method.navbarRepaintSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing navbar original-resource repaint")
    val navbarAddRepaint = classDefBy(NAVBAR_ADD_NAME_REPAINT).methods.singleOrNull { it.navbarAddNameRepaintSite() }
        ?: throw PatchException("$APPEARANCE: missing navbar Add name repaint")
    val navbarAddName = navbarOwner.methods.mapNotNull { method -> method.navbarAddNameSite()?.let { method to it } }.singleOrNull()
        ?: throw PatchException("$APPEARANCE: missing navbar native Add name span join")
    if (classDefBy(NICKNAME_REPAINT).methods.count { it.nullableNicknameCapture() } != 1) {
        throw PatchException("$APPEARANCE: native repaint no longer accepts a nullable original badge")
    }
    for (callback in listOf(NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)) {
        if (classDefBy(callback).methods.count { it.nullableNavbarCapture() } != 1) {
            throw PatchException("$APPEARANCE: navbar repaint no longer accepts the original badge")
        }
    }
    for (original in listOf(repaint.first, navbarRepaint.first, navbarAddRepaint)) {
        if (original.implementation!!.instructions.first().let { it.opcode != Opcode.IGET_OBJECT || it.namedRegisters() != listOf(0, 8) }) {
            throw PatchException("$APPEARANCE: native repaint entry changed")
        }
    }
    val warnings = warningOwner.methods.flatMap { method -> method.noticeAppearanceSites().map { method to it } }
    if (warnings.size != 2) throw PatchException("$APPEARANCE: expected both native warning VISIBLE sites")
    val legacyGetter = classDefBy(BASE_UI_COMPONENT).commonInfoGetter()
        ?: throw PatchException("$APPEARANCE: missing component profile identity")
    val protocolGetter = classDefBy(PROFILE_PROTOCOL).commonInfoGetter()
        ?: throw PatchException("$APPEARANCE: missing protocol profile identity")
    for ((owner, name, result) in listOf(Triple(PROFILE_COMMON_INFO, "getUserProfileInfo", PROFILE_INFO),
        Triple(PROFILE_INFO, "getUid", STRING), Triple(NICKNAME_DATA, "getVerifyIcon", NATIVE_ICON),
        Triple(PROFILE_PROTOCOL, "getContext", CONTEXT))) {
        if (classDefBy(owner).methods.none { it.name == name && it.returnType == result && it.parameterTypes.isEmpty() && AccessFlags.PUBLIC.isSet(it.accessFlags) }) {
            throw PatchException("$APPEARANCE: missing explicit profile identity $name")
        }
    }
    val legacyIdentity = legacyOwner.userNameIdentity() ?: throw PatchException("$APPEARANCE: missing native older nickname identity")
    if (nicknameOwner.methods.none { it.name == NICKNAME_RENDER && it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", STRING) && it.returnType == "V" && AccessFlags.PUBLIC.isSet(it.accessFlags) } ||
        navbarOwner.methods.none { it.name == NAVBAR_RENDER && it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", STRING, STRING, "Z") && it.returnType == "V" && AccessFlags.PUBLIC.isSet(it.accessFlags) } ||
        classDefBy(PROFILE_PROTOCOL).fields.none { it.name == PROTOCOL_ROOT && it.type == VIEW && !AccessFlags.STATIC.isSet(it.accessFlags) }) {
        throw PatchException("$APPEARANCE: missing native renderer or warning root")
    }
    fun requireMethod(owner: String, name: String, parameters: List<String>, result: String, static: Boolean = false) {
        if (classDefBy(owner).methods.none { it.name == name && it.returnType == result &&
            it.parameterTypes.map(CharSequence::toString) == parameters && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
            AccessFlags.STATIC.isSet(it.accessFlags) == static }) throw PatchException("$APPEARANCE: missing native presentation factory $owner->$name")
    }
    requireMethod(BADGE_ICON, "<init>", emptyList(), "V")
    requireMethod(BADGE_ICON, "LIZIZ", listOf("I", CONTEXT), BADGE_SPAN)
    requireMethod(DIMENSION_DP, "LIZIZ", listOf("Ljava/lang/Number;"), "F", true)
    requireMethod(PIXEL_ROUND, "LIZJ", listOf("F"), "I", true)
    requireMethod(ADD_NAME_VIEW, "setAddNameText", listOf(STRING), "V")
    if (classDefBy(BADGE_SPAN).superclass != "Landroid/text/style/ReplacementSpan;" ||
        listOf("LIZ", "LIZIZ", "LIZJ").any { name -> classDefBy(BADGE_ICON).fields.none {
            it.name == name && it.type == "I" && AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) } } ||
        classDefBy(ADD_NAME_VIEW).fields.none { it.name == "LL" && it.type == TEXT_VIEW && AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) } ||
        classDefBy(PROFILE_PROTOCOL).fields.none { it.name == PROTOCOL_DATA && it.type == BIZ_DATA && !AccessFlags.STATIC.isSet(it.accessFlags) }) {
        throw PatchException("$APPEARANCE: missing native icon configuration or nickname text view")
    }
    val badgeSpans = badgeSpanRenderers(nicknameOwner, navbarOwner, legacy.first).map { (renderer, hook) ->
        Triple(renderer, hook, renderer.badgeSpanSites()?.size ?: throw PatchException("$APPEARANCE: missing badge span in ${renderer.name}"))
    }
    val measured = badgeSpans.single { it.second == HEADER_LAYOUT_BADGE_SPAN }.first.name
    val noName = nickname.first.measuredNoNameSite(measured)
        ?: throw PatchException("$APPEARANCE: missing no-name measured header")
    val legacyKey = legacy.first.legacyCacheKeySite()
        ?: throw PatchException("$APPEARANCE: missing older header render key")
    val added = mapOf(LEGACY_NICKNAME_OWNER to listOf(APPEARANCE_LEGACY),
        NICKNAME_OWNER to listOf(APPEARANCE_SELECT, APPEARANCE_RENDER, APPEARANCE_BEGIN, APPEARANCE_APPEND, APPEARANCE_ADD_NAME,
            APPEARANCE_MEASURED),
        NAVBAR_NICKNAME_OWNER to listOf(APPEARANCE_SELECT, APPEARANCE_RENDER, APPEARANCE_BEGIN, APPEARANCE_APPEND, APPEARANCE_CACHED),
        NICKNAME_REPAINT to listOf(APPEARANCE_CURRENT), NAVBAR_NICKNAME_REPAINT to listOf(APPEARANCE_CURRENT),
        NAVBAR_ADD_NAME_REPAINT to listOf(APPEARANCE_CURRENT), RESTRICTION_OWNER to listOf(APPEARANCE_NOTICE))
    if (added.any { (owner, names) -> classDefBy(owner).methods.any { it.name in names } }) {
        throw PatchException("$APPEARANCE: an owned bridge name already exists")
    }
    fun mutable(original: Method) = mutableClassDefBy(original.definingClass).methods.single {
        it.name == original.name && it.parameterTypes == original.parameterTypes && it.returnType == original.returnType
    }
    // Validate every original before edits. Writes below configure only a newly allocated native icon.
    mutableClassDefBy(LEGACY_NICKNAME_OWNER).methods.add(legacyAppearanceBridge(legacyGetter, legacy.second.original, legacyIdentity.name))
    for (owner in listOf(NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER)) {
        mutableClassDefBy(owner).methods.add(nicknameAppearanceBridge(protocolGetter, owner))
        mutableClassDefBy(owner).methods.add(nicknameRenderBridge(owner))
        mutableClassDefBy(owner).methods.add(nicknameBeginBridge(protocolGetter, owner))
        mutableClassDefBy(owner).methods.add(nicknameAppendBridge(protocolGetter, owner))
    }
    mutableClassDefBy(NICKNAME_OWNER).methods.add(nicknameAddNameBridge())
    mutableClassDefBy(NICKNAME_OWNER).methods.add(nicknameMeasuredBridge(measured))
    mutableClassDefBy(NAVBAR_NICKNAME_OWNER).methods.add(nicknameCachedBridge())
    for (callback in listOf(NICKNAME_REPAINT, NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)) {
        mutableClassDefBy(callback).methods.add(nicknameCurrentBridge(protocolGetter, callback))
    }
    mutableClassDefBy(RESTRICTION_OWNER).methods.add(noticeAppearanceBridge(protocolGetter))
    // The key's site is found through the native decision, so it goes in while that decision is still TikTok's.
    mutable(legacy.first).replaceLegacyCacheKey(legacyKey)
    mutable(legacy.first).replaceLegacyAppearance(legacy.second)
    for ((renderer, hook, sites) in badgeSpans) mutable(renderer).replaceBadgeSpans(sites, hook)
    mutable(nickname.first).replaceNicknameAddName(addName)
    // Before the badge branch becomes the selection, which the no-name site is checked against.
    mutable(nickname.first).replaceMeasuredNoName(noName, measured)
    mutable(nickname.first).replaceNicknameAppearance(nickname.second)
    mutable(nickname.first).trackNicknameBinding()
    mutable(repaint.first).replaceNicknameRepaint(repaint.second)
    mutable(repaint.first).guardNicknameRepaint()
    mutable(navbar.first).replaceNavbarAppearance(navbar.second)
    mutable(navbar.first).trackNicknameBinding()
    mutable(navbarRepaint.first).replaceNavbarRepaint(navbarRepaint.second)
    mutable(navbarRepaint.first).guardNicknameRepaint()
    mutable(navbarAddName.first).replaceNavbarAddName(navbarAddName.second)
    mutable(navbarAddRepaint).guardNicknameRepaint()
    for ((original, site) in warnings) mutable(original).replaceNoticeAppearance(site)
    println("[Show follow status] Added owned nickname badges and both warning presentation hooks.")
}
