/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.navigation

import app.morphe.patcher.Fingerprint
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val BADGE_KINDS_CLASS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/navigation/TabBadges;"
internal const val NOTICE_GROUP_ATTRS = "Lcom/ss/android/ugc/aweme/notice/api/bean/NoticeGroupAttrs;"
private const val CONCURRENT_HASH_MAP = "Ljava/util/concurrent/ConcurrentHashMap;"

/** TikTok's notice group of LIVE, whose unread count the tab badge show reads on its own. */
internal const val LIVE_NOTICE_GROUP = 260
/** The notice group of new followers, the first group the bubble's slot loop tests for. */
internal const val FOLLOWER_NOTICE_GROUP = 7
/** The key TikTok keeps the red count's total under, in its map of counts by notice group. */
internal const val NUM_TOTAL_KEY = 29999

/**
 * #558: the notice count presenter's tab badge show (`LJJIIJZLJL(LX/06hJ;)V` on 48.0.2). It works
 * out the red count, the dot and the LIVE unread count, logs them as "showTabBadge ... num: ,
 * dot: ", schedules the LIVE dot's clear ("delayClearLiveUnread, liveAlive=") and hands the three
 * to the badge.
 */
internal object InboxTabBadgeShowFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    strings = listOf(", canBadgeUpdate: ", "delayClearLiveUnread, liveAlive="),
)

/**
 * Where the tab badge show has its three numbers: just after it reads the LIVE unread count
 * (`const/16 260; invoke LJIIIZ(IZ)I; move-result`), which is also where it last wrote any of
 * them, and before it reads any of them. [scratch] and the register above it are free there: the
 * next instruction is a wide constant that writes both. [num], [dot] and [live] are read from the
 * first (III)V call on the presenter after it, which takes the three in that order.
 */
internal class TabBadgeSite(
    val insertAt: Int,
    val num: Int,
    val dot: Int,
    val live: Int,
    val scratch: Int,
    /** The notice count manager, whose statics hold the counts by group and their attributes. */
    val manager: String,
)

private val CONST_WIDE = setOf(Opcode.CONST_WIDE_16, Opcode.CONST_WIDE_32, Opcode.CONST_WIDE, Opcode.CONST_WIDE_HIGH16)

internal fun Method.tabBadgeSite(): TabBadgeSite? {
    val instructions = implementation?.instructions?.toList() ?: return null
    val read = instructions.indices.filter { index ->
        (instructions[index] as? NarrowLiteralInstruction)?.narrowLiteral == LIVE_NOTICE_GROUP &&
            instructions.getOrNull(index + 1)?.let { call ->
                call.opcode == Opcode.INVOKE_VIRTUAL && call.getReference<MethodReference>()?.let {
                    it.returnType == "I" && it.parameterTypes.map(CharSequence::toString) == listOf("I", "Z")
                } == true
            } == true &&
            instructions.getOrNull(index + 2)?.opcode == Opcode.MOVE_RESULT
    }.singleOrNull() ?: return null
    val manager = instructions[read + 1].getReference<MethodReference>()!!.definingClass
    val live = (instructions[read + 2] as OneRegisterInstruction).registerA
    val insertAt = read + 3
    val wide = instructions.getOrNull(insertAt)?.takeIf { it.opcode in CONST_WIDE } ?: return null
    val scratch = (wide as OneRegisterInstruction).registerA
    if (insertAt in branchTargets()) return null
    val apply = instructions.drop(insertAt).firstOrNull { instruction ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.getReference<MethodReference>()?.let {
            it.definingClass == definingClass && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("I", "I", "I")
        } == true
    } as? FiveRegisterInstruction ?: return null
    if (apply.registerCount != 4 || apply.registerF != live) return null
    val num = apply.registerD
    val dot = apply.registerE
    val numbers = setOf(num, dot, live)
    if (numbers.size != 3 || scratch in numbers || scratch + 1 in numbers) return null
    // The hook names every register in 4-bit forms.
    if ((numbers + (scratch + 1)).any { it > 15 }) return null
    return TabBadgeSite(insertAt, num, dot, live, scratch, manager)
}

internal fun TabBadgeSite.smali(maps: NoticeCountMaps): String {
    val counts = "v$scratch"
    val attrs = "v${scratch + 1}"
    return """
        invoke-static {}, $manager->${maps.counts}()$CONCURRENT_HASH_MAP
        move-result-object $counts
        invoke-static {}, $manager->${maps.attrs}()$CONCURRENT_HASH_MAP
        move-result-object $attrs
        invoke-static {$counts, $attrs, v$num}, $BADGE_KINDS_CLASS_DESCRIPTOR->badgeNum(Ljava/lang/Object;Ljava/lang/Object;I)I
        move-result v$num
        invoke-static {$counts, $attrs, v$dot}, $BADGE_KINDS_CLASS_DESCRIPTOR->badgeDot(Ljava/lang/Object;Ljava/lang/Object;I)I
        move-result v$dot
    """
}

/** The names of the notice count manager's static getters for its two maps. */
internal class NoticeCountMaps(val counts: String, val attrs: String)

/**
 * The manager keeps a map of counts by notice group (where it also files its totals, the red
 * count's under 29999) and a map of each group's attributes, each behind a static ()
 * ConcurrentHashMap getter, next to three more such maps. The counts getter is the one a read of
 * the 29999 total starts with; the attributes getter is the one whose `get` of a group's boxed
 * number is cast to NoticeGroupAttrs. A second map of NoticeGroupAttrs (`LJJIJIIJIL` on 48.0.2)
 * is keyed by an object, never by `Integer.valueOf`, so it isn't taken.
 */
internal fun noticeCountMaps(manager: ClassDef): NoticeCountMaps? {
    val getters = manager.methods.filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.isEmpty() && it.returnType == CONCURRENT_HASH_MAP
    }.map { it.name }.toSet()
    val counts = HashSet<String>()
    val attrs = HashSet<String>()
    manager.methods.forEach { method ->
        val instructions = method.implementation?.instructions?.toList() ?: return@forEach
        instructions.forEachIndexed { index, instruction ->
            if (instruction.opcode != Opcode.INVOKE_STATIC) return@forEachIndexed
            val call = instruction.getReference<MethodReference>() ?: return@forEachIndexed
            if (call.definingClass != manager.type || call.name !in getters || call.parameterTypes.isNotEmpty()) return@forEachIndexed
            val map = (instructions.getOrNull(index + 1) as? OneRegisterInstruction)
                ?.takeIf { instructions[index + 1].opcode == Opcode.MOVE_RESULT_OBJECT }?.registerA ?: return@forEachIndexed
            val after = instructions.subList(index + 2, minOf(instructions.size, index + 8))
            if (after.take(2).any { (it as? NarrowLiteralInstruction)?.narrowLiteral == NUM_TOTAL_KEY }) counts += call.name
            if (castOfGet(after, map) == NOTICE_GROUP_ATTRS) attrs += call.name
        }
    }
    val countsGetter = counts.singleOrNull() ?: return null
    val attrsGetter = attrs.singleOrNull() ?: return null
    return if (countsGetter == attrsGetter) null else NoticeCountMaps(countsGetter, attrsGetter)
}

/**
 * The type the first `get` on [map] in [after] is cast to, when its key is the boxed number
 * `Integer.valueOf` returned just before it, or null.
 */
private fun castOfGet(after: List<Instruction>, map: Int): String? {
    val get = after.indexOfFirst { instruction ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL && (instruction as? FiveRegisterInstruction)?.registerC == map &&
            instruction.getReference<MethodReference>()?.let { it.definingClass == CONCURRENT_HASH_MAP && it.name == "get" } == true
    }
    if (get < 2 || after.getOrNull(get + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) return null
    val key = (after[get] as FiveRegisterInstruction).registerD
    val boxed = after[get - 1].takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT && (it as OneRegisterInstruction).registerA == key }
    val valueOf = after[get - 2].takeIf { it.opcode == Opcode.INVOKE_STATIC }?.getReference<MethodReference>()
    if (boxed == null || valueOf?.definingClass != "Ljava/lang/Integer;" || valueOf.name != "valueOf") return null
    val cast = after.getOrNull(get + 2)?.takeIf { it.opcode == Opcode.CHECK_CAST } ?: return null
    return cast.getReference<TypeReference>()?.type
}

/**
 * One slot of the bubble over Inbox, in its show (`LJJIIJ` on 48.0.2, `LJJIJ` on 48.0.4): the loop
 * takes each notice group of the bubble's list into [group] (`Number.intValue`, then tests it
 * against 7 for followers first), works out the slot's count on one of four paths and stores it at
 * [index] (`aput count, slots, i`), where the paths meet. A slot whose count is 0 isn't shown.
 */
internal class BubbleSlotSite(val index: Int, val group: Int, val count: Int)

/**
 * The literal [register] holds at [at]: the value of the last write to it from [from] on, when
 * that write is a narrow const, else null. 48.0.2 loads each group number right before its test,
 * 48.1.3 loads all three ahead of the tests.
 */
internal fun List<Instruction>.literalAt(at: Int, register: Int, from: Int): Int? {
    for (index in at - 1 downTo maxOf(from, 0)) {
        val write = this[index]
        if (write.opcode.setsRegister() && (write as? OneRegisterInstruction)?.registerA == register) {
            return (write as? NarrowLiteralInstruction)?.narrowLiteral
        }
    }
    return null
}

internal fun Method.bubbleSlotSite(): BubbleSlotSite? {
    val instructions = implementation?.instructions?.toList() ?: return null
    val sites = instructions.indices.mapNotNull { read ->
        if (instructions[read].opcode != Opcode.MOVE_RESULT) return@mapNotNull null
        val call = instructions.getOrNull(read - 1)?.getReference<MethodReference>() ?: return@mapNotNull null
        if (call.name != "intValue" || call.definingClass != "Ljava/lang/Number;") return@mapNotNull null
        val group = (instructions[read] as OneRegisterInstruction).registerA
        val test = (read + 1..minOf(read + 8, instructions.lastIndex)).firstOrNull { index ->
            val branch = instructions[index]
            branch.opcode == Opcode.IF_EQ && (branch as TwoRegisterInstruction).registerA == group &&
                instructions.literalAt(index, branch.registerB, read + 1) == FOLLOWER_NOTICE_GROUP
        } ?: return@mapNotNull null
        val store = (test + 1..instructions.lastIndex).firstOrNull { index ->
            instructions[index].opcode == Opcode.APUT && (instructions[index] as OneRegisterInstruction).registerA != group
        } ?: return@mapNotNull null
        // Nothing on the way from the group's read to the store writes the group's register.
        val rewritten = (read + 1 until store).any { index ->
            instructions[index].opcode.setsRegister() && (instructions[index] as? OneRegisterInstruction)?.registerA == group
        }
        if (rewritten) return@mapNotNull null
        val count = (instructions[store] as OneRegisterInstruction).registerA
        if (group > 15 || count > 15) return@mapNotNull null
        BubbleSlotSite(store, group, count)
    }
    return sites.singleOrNull()
}

internal fun BubbleSlotSite.smali() = """
    invoke-static {v$group, v$count}, $BADGE_KINDS_CLASS_DESCRIPTOR->bubbleCount(II)I
    move-result v$count
"""
