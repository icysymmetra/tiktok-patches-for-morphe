/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.util.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Exact native display owners. Model getters and the counts used by analytics stay native. */
class LocalProfileCountAnchorsTest {
    private data class Found(val classes: Map<String, ClassDef>, val legacy: Pair<Method, ProfileCountTextSite>,
        val sites: Map<ProfileCountMetric, List<Pair<Method, ProfileCountFormatSite>>>, val formatter: MethodReference)

    companion object {
        private val cache = mutableMapOf<String, Found>()
        private const val TEXT = "Ljava/lang/CharSequence;"
        private const val NUMBER = "Ljava/lang/Number;"
        private const val STRING = "Ljava/lang/String;"
        private const val TEXT_VIEW = "Landroid/widget/TextView;"
    }

    @Test fun `the declared build has one older count bind and four formatter results delivered to profile TextViews`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            assertEquals("V", found.legacy.first.returnType)
            assertTrue(found.legacy.first.parameterTypes.isEmpty())
            assertEquals(mapOf(
                ProfileCountMetric.FOLLOWERS to listOf("(I)V", "(Z)V"),
                ProfileCountMetric.FOLLOWING to listOf("$PROTOCOL_BIND()Z"),
                ProfileCountMetric.LIKES to listOf("$PROTOCOL_BIND()Z"),
            ), found.sites.mapValues { (_, sites) -> sites.map { (method, _) ->
                // R8 renames the follower setters (47.4.3 LJJLIL and LJLJJL); the bind keeps its name.
                if (method.name == PROTOCOL_BIND) signature(method) else signature(method).removePrefix(method.name) }.sorted() })
            assertEquals("(I${NUMBER}${STRING})$TEXT", found.formatter.toString().substringAfter("->${found.formatter.name}"))
            val formatter = found.classes.getValue(found.formatter.definingClass).methods.single {
                it.name == found.formatter.name && it.parameterTypes.map(CharSequence::toString) == listOf("I", NUMBER, STRING) && it.returnType == TEXT
            }
            assertTrue(AccessFlags.PUBLIC.isSet(formatter.accessFlags))
            assertTrue(AccessFlags.STATIC.isSet(formatter.accessFlags))
        }
    }

    @Test fun `the native component keys and explicit profile UID getters exist independently of User models`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            for (metric in ProfileCountMetric.entries) {
                val getName = found.classes.getValue(metric.protocol).methods.single { it.name == "getName" && it.parameterTypes.isEmpty() }
                assertEquals(STRING, getName.returnType)
                assertEquals(listOf(metric.component), getName.implementation!!.instructions.mapNotNull { it.getReference<StringReference>()?.string })
            }
            assertNotNull(found.classes.getValue(BASE_UI_COMPONENT).commonInfoGetter())
            assertNotNull(found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter())
            for ((owner, name, type) in listOf(Triple(PROFILE_COMMON_INFO, "getUserProfileInfo", PROFILE_INFO), Triple(PROFILE_INFO, "getUid", STRING))) {
                val method = found.classes.getValue(owner).methods.single { it.name == name && it.parameterTypes.isEmpty() }
                assertEquals(type, method.returnType)
                assertTrue(AccessFlags.PUBLIC.isSet(method.accessFlags))
            }
            val identity = found.legacy.first.legacyCountIdentity()
            assertEquals("LLJJL", identity.attached.name)
            assertEquals(identity.holder.definingClass, identity.attached.type)
            assertEquals("LLJJIJI", identity.holder.name)
            assertEquals("componentId", identity.key.name)
            assertEquals("LLJJJIL", identity.fallback.name)
        }
    }

    @Test fun `the shared native formatter only formats numbers with fresh format options`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val method = found.classes.getValue(found.formatter.definingClass).methods.single {
                it.name == found.formatter.name && it.parameterTypes.map(CharSequence::toString) == listOf("I", NUMBER, STRING) && it.returnType == TEXT
            }
            val code = method.implementation!!.instructions.toList()
            assertTrue(code.none { it.getReference<FieldReference>() != null && !it.opcode.setsRegister() })
            // R8 renames the options type and the formatting helper (47.4.3 LX/01Qa; and LX/01OU;).
            val options = code.filter { it.opcode == Opcode.NEW_INSTANCE }.map { it.getReference<TypeReference>()!!.type }.distinct().single()
            val owners = code.mapNotNull { it.getReference<MethodReference>()?.definingClass }.toSet()
            assertEquals(3, owners.size)
            assertTrue(NUMBER in owners && options in owners)
        }
    }

    @Test fun `the four protocol edits preserve frames and every instruction except the formatter invocation`() {
        Fixtures.forEachDeclared { apk ->
            for ((_, sites) in find(apk).sites) for ((original, site) in sites) {
                val patched = MutableMethod(original)
                val before = patched.implementation!!.instructions.toList()
                patched.replaceProfileCount(site.index, site.registers)
                val after = patched.implementation!!.instructions.toList()
                assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
                assertEquals(before.size, after.size)
                before.forEachIndexed { index, instruction -> if (index != site.index) assertSame(instruction, after[index]) }
                assertEquals(Opcode.INVOKE_DIRECT, after[site.index].opcode)
                val call = after[site.index] as FiveRegisterInstruction
                assertEquals(5, call.registerCount)
                assertEquals(patched.implementation!!.registerCount - patched.numberOfParameterRegisters, call.registerC)
                assertEquals(site.registers, listOf(call.registerD, call.registerE, call.registerF, call.registerG))
                // TikTok's own three arguments go first, as its formatter took them.
                val stock = original.implementation!!.instructions.toList()[site.index] as FiveRegisterInstruction
                assertEquals(listOf(stock.registerC, stock.registerD, stock.registerE), listOf(call.registerD, call.registerE, call.registerF))
                val bridge = after[site.index].getReference<MethodReference>()!!
                assertEquals(original.definingClass, bridge.definingClass)
                assertEquals(listOf("I", NUMBER, STRING, TEXT_VIEW), bridge.parameterTypes.map(CharSequence::toString))
                assertEquals(TEXT, bridge.returnType)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, after[site.index + 1].opcode)
                assertEquals("setText", after[site.index + 2].getReference<MethodReference>()!!.name)
                // The view handed over is the one TikTok sets the count on, so Save can bind it again (#600).
                val setter = after[site.index + 2] as FiveRegisterInstruction
                assertEquals(setter.registerC, call.registerG)
                assertNotEquals((after[site.index + 1] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA, call.registerG)
            }
        }
    }

    @Test fun `the older edit changes only the number setter and preserves its unset fallback branch`() {
        Fixtures.forEachDeclared { apk ->
            val (original, site) = find(apk).legacy
            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            patched.replaceProfileCount(site.index, listOf(site.view, site.text), true)
            val after = patched.implementation!!.instructions.toList()
            before.forEachIndexed { index, instruction -> if (index != site.index) assertSame(instruction, after[index]) }
            assertEquals(before.size, after.size)
            assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
            val call = after[site.index] as FiveRegisterInstruction
            assertEquals(3, call.registerCount)
            assertEquals(patched.implementation!!.registerCount - patched.numberOfParameterRegisters, call.registerC)
            assertEquals(site.view, call.registerD)
            assertEquals(site.text, call.registerE)
            assertEquals(listOf("Landroid/widget/TextView;", TEXT), after[site.index].getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
            assertEquals(Opcode.IF_EQZ, after[site.index - 1].opcode)
            assertTrue(after.any { it.getReference<StringReference>()?.string == "-" })
        }
    }

    @Test fun `the bridges preserve original formatting and guard identity before returning a local display argument`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val protocolGetter = found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
            val legacyGetter = found.classes.getValue(BASE_UI_COMPONENT).commonInfoGetter()!!
            val bridges = ProfileCountMetric.entries.map { metric ->
                profileCountBridge(metric.protocol, protocolGetter, found.formatter, metric)
            } + profileCountBridge(RELATION_COMPONENT, legacyGetter, found.formatter, identity = found.legacy.first.legacyCountIdentity())
            for (bridge in bridges) {
                val legacy = bridge.definingClass == RELATION_COMPONENT
                val code = bridge.implementation!!.instructions.toList()
                val enabled = code.indexOfFirst { it.getReference<MethodReference>()?.name == "enabled" }
                assertEquals(if (legacy) 1 else 2, enabled)
                assertEquals(LOCAL_COUNTS, code[enabled].getReference<MethodReference>()!!.definingClass)
                if (!legacy) assertEquals(found.formatter.toString(), code[0].getReference<MethodReference>().toString())
                // Off for both switches, the newer layout goes straight to the native text too.
                val branchIndex = enabled + if (legacy) 2 else 5
                fun target(at: Int): com.android.tools.smali.dexlib2.iface.instruction.Instruction {
                    assertEquals(Opcode.IF_EQZ, code[at].opcode)
                    val branch = code[at] as OffsetInstruction
                    return code.single { it.location.codeAddress == code[at].location.codeAddress + branch.codeOffset }
                }
                // The native text and the local one both reach the private list tint, which hands
                // back the text in v0 for the return or the setText (#549).
                val fallBack = target(branchIndex)
                val tintAt = code.indexOfFirst { it === fallBack }
                assertEquals(Opcode.INVOKE_STATIC, fallBack.opcode)
                val tint = fallBack.getReference<MethodReference>()!!
                assertEquals("$PRIVATE_LISTS->tint(Ljava/lang/Object;$TEXT)$TEXT", tint.toString())
                val sentToTint = fallBack as FiveRegisterInstruction
                assertEquals(2, sentToTint.registerCount)
                assertEquals(bridge.implementation!!.registerCount - bridge.numberOfParameterRegisters, sentToTint.registerC)
                assertEquals(0, sentToTint.registerD)
                assertEquals(Opcode.MOVE_RESULT_OBJECT, code[tintAt + 1].opcode)
                assertEquals(0, (code[tintAt + 1] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA)
                // Every bind, native or local, is kept with the owner and what it was bound from, so
                // Save in the profile editor can run the count through here again (#600).
                val firstParameter = bridge.implementation!!.registerCount - bridge.numberOfParameterRegisters
                val record = code[tintAt + if (legacy) 3 else 2]
                assertEquals(Opcode.INVOKE_STATIC, record.opcode)
                assertEquals(if (legacy) "$LOCAL_COUNTS->boundOlderCount(Ljava/lang/Object;$TEXT_VIEW$TEXT)V"
                    else "$LOCAL_COUNTS->boundCount(Ljava/lang/Object;I$NUMBER$STRING$TEXT_VIEW)V",
                    record.getReference<MethodReference>().toString())
                val sentToRecord = record as FiveRegisterInstruction
                assertEquals((0 until if (legacy) 3 else 5).map { firstParameter + it },
                    listOf(sentToRecord.registerC, sentToRecord.registerD, sentToRecord.registerE,
                        sentToRecord.registerF, sentToRecord.registerG).take(sentToRecord.registerCount))
                if (legacy) {
                    val shown = code[tintAt + 2]
                    assertEquals(Opcode.INVOKE_VIRTUAL, shown.opcode)
                    assertEquals("setText", shown.getReference<MethodReference>()!!.name)
                    assertEquals(0, (shown as FiveRegisterInstruction).registerD)
                    assertEquals(Opcode.RETURN_VOID, code[tintAt + 4].opcode)
                } else {
                    val shown = code[tintAt + 3]
                    assertEquals(Opcode.RETURN_OBJECT, shown.opcode)
                    assertEquals(0, (shown as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA)
                }
                assertEquals(1, code.count { it.getReference<MethodReference>()?.name?.startsWith("bound") == true })
                // The local text, when chosen, runs straight on into the same tint.
                val chosen = code.indexOfFirst { it.getReference<MethodReference>()?.name == "choose" }
                assertEquals(tintAt, chosen + 2)
                assertEquals(1, code.count { it.getReference<MethodReference>()?.definingClass == PRIVATE_LISTS })
                assertEquals(emptyList<app.morphe.BridgeTypeFlow.Problem>(), app.morphe.BridgeTypeFlow.check(bridge))
                val calls = code.mapNotNull { it.getReference<MethodReference>() }
                val records = code.withIndex().filter { (_, it) -> it.getReference<MethodReference>()?.definingClass == PROFILE_CHANGES &&
                    it.getReference<MethodReference>()?.name == "count" }
                if (legacy) {
                    // The older layout only has the formatted text, which can't be compared.
                    assertTrue(calls.none { it.definingClass == PROFILE_CHANGES })
                } else {
                    assertEquals(PROFILE_CHANGES, code[enabled + 2].getReference<MethodReference>()!!.definingClass)
                    val (at, record) = records.single()
                    assertEquals(listOf(STRING, STRING, NUMBER), record.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
                    // The number recorded is TikTok's own, the bridge's second argument.
                    val sent = record as FiveRegisterInstruction
                    assertEquals(bridge.implementation!!.registerCount - bridge.numberOfParameterRegisters + 2, sent.registerE)
                    // Local profile counts still decides alone whether the text is swapped.
                    assertSame(fallBack, target(at + 1))
                    assertEquals((code[enabled + 1] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA,
                        (code[at + 1] as com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction).registerA)
                    assertTrue(at < code.indexOfFirst { it.getReference<MethodReference>()?.name == "override" })
                }
                assertTrue(calls.any { it.definingClass == PROFILE_COMMON_INFO && it.name == "getUserProfileInfo" })
                assertTrue(calls.any { it.definingClass == PROFILE_INFO && it.name == "getUid" })
                assertEquals(1, calls.count { it.definingClass == LOCAL_COUNTS && it.name == "override" })
                val choose = calls.single { it.definingClass == LOCAL_COUNTS && it.name == "choose" }
                assertEquals(listOf(TEXT, TEXT, NUMBER, STRING, STRING), choose.parameterTypes.map(CharSequence::toString))
                assertEquals(TEXT, choose.returnType)
                assertEquals(if (legacy) 1 else 2, calls.count { it.toString() == found.formatter.toString() })
                assertTrue(code.none { it.getReference<FieldReference>() != null && !it.opcode.setsRegister() })
                assertTrue(calls.none { it.name.startsWith("set") && it.name != "setText" })
                assertTrue(calls.none { it.definingClass == RELATION_DATA || it.definingClass.endsWith("/User;") ||
                    it.definingClass.contains("retrofit") || it.definingClass.contains("Network") })
                assertTrue(AccessFlags.PRIVATE.isSet(bridge.accessFlags))
                assertTrue(AccessFlags.SYNTHETIC.isSet(bridge.accessFlags))
            }
        }
    }

    @Test fun `unowned classes static methods and formatter values not sent directly to text do not match`() {
        Fixtures.forEachDeclared { apk ->
            val (method, site) = find(apk).sites.getValue(ProfileCountMetric.FOLLOWERS).first()
            assertTrue(copy(method, owner = "Lfixture/Unowned;").profileCountFormats().isEmpty())
            assertTrue(copy(method, flags = method.accessFlags or AccessFlags.STATIC.value).profileCountFormats().isEmpty())
            val interrupted = MutableMethod(method)
            interrupted.addInstructions(site.index + 2, "nop")
            assertTrue(interrupted.profileCountFormats().isEmpty())
            val legacy = find(apk).legacy.first
            assertTrue(copy(legacy, owner = "Lfixture/Unowned;").profileCountTexts().isEmpty())
            assertTrue(copy(legacy, flags = legacy.accessFlags or AccessFlags.STATIC.value).profileCountTexts().isEmpty())
        }
    }

    @Test fun `a frame that cannot encode its receiver is refused before any instruction changes`() {
        Fixtures.forEachDeclared { apk ->
            val (original, site) = find(apk).sites.getValue(ProfileCountMetric.FOLLOWERS).first()
            val tooLarge = MutableMethod(copy(original, registers = original.implementation!!.registerCount + 20))
            val before = tooLarge.implementation!!.instructions.toList()
            assertThrows(PatchException::class.java) { tooLarge.replaceProfileCount(site.index, site.registers) }
            assertEquals(before, tooLarge.implementation!!.instructions.toList())
        }
    }

    private fun find(apk: File): Found = synchronized(cache) {
        cache.getOrPut(apk.absolutePath) {
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }.associateBy { it.type }
            val legacy = classes.getValue(RELATION_COMPONENT).methods.flatMap { method -> method.profileCountTexts().map { method to it } }
            assertEquals("older count sites", 1, legacy.size)
            val sites = ProfileCountMetric.entries.associateWith { metric ->
                classes.getValue(metric.protocol).methods.flatMap { method -> method.profileCountFormats().map { method to it } }
                    .also { assertEquals(metric.name, metric.sites, it.size) }
            }
            val formatter = sites.values.flatten().map { it.second.formatter }.distinctBy { it.toString() }.single()
            Found(classes, legacy.single(), sites, formatter)
        }
    }

    private fun signature(method: Method) = "${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

    private fun copy(method: Method, owner: String = method.definingClass, flags: Int = method.accessFlags,
        registers: Int = method.implementation!!.registerCount): Method = ImmutableMethod(owner, method.name,
        method.parameters, method.returnType, flags, null, null,
        ImmutableMethodImplementation(registers, method.implementation!!.instructions, null, null))
}
