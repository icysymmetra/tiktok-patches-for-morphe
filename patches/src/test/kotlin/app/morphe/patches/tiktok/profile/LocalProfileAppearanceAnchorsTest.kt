/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.getReference
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Native model reads, display joins and asynchronous captures on the declared original host. */
class LocalProfileAppearanceAnchorsTest {
    private data class Found(val classes: Map<String, ClassDef>, val legacy: Pair<Method, LegacyAppearanceSite>,
        val nickname: Pair<Method, NicknameAppearanceSite>, val repaint: Pair<Method, Int>,
        val warnings: List<Pair<Method, NoticeAppearanceSite>>) {
        val navbar get() = classes.getValue(NAVBAR_NICKNAME_OWNER).methods.mapNotNull { method ->
            method.navbarAppearanceSite()?.let { method to it }
        }.single()
        val navbarRepaint get() = classes.getValue(NAVBAR_NICKNAME_REPAINT).methods.mapNotNull { method ->
            method.navbarRepaintSite()?.let { method to it }
        }.single()
        val navbarAddName get() = classes.getValue(NAVBAR_NICKNAME_OWNER).methods.mapNotNull { method ->
            method.navbarAddNameSite()?.let { method to it }
        }.single()
        val navbarAddRepaint get() = classes.getValue(NAVBAR_ADD_NAME_REPAINT).methods.single { it.navbarAddNameRepaintSite() }
    }

    companion object {
        private val cache = mutableMapOf<String, Found>()
        private const val STRING = "Ljava/lang/String;"
        private const val INTEGER = "Ljava/lang/Integer;"
        private const val BOOLEAN = "Ljava/lang/Boolean;"
    }

    @Test fun `the declared build has both nickname generations one original-resource repaint and both warning show sites`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            assertEquals("V", found.legacy.first.returnType)
            assertTrue(found.legacy.first.parameterTypes.isEmpty())
            assertEquals(PROTOCOL_BIND, found.nickname.first.name)
            assertEquals("LIZ", found.repaint.first.name)
            assertEquals(PROTOCOL_BIND, found.navbar.first.name)
            assertEquals("LIZ", found.navbarRepaint.first.name)
            assertEquals("LIZ", found.navbarAddRepaint.name)
            assertNotNull(found.nickname.first.nicknameAddNameSite())
            assertEquals(NAVBAR_ADD_NAME, found.navbarAddName.first.name)
            val (bind, refresh) = found.warnings.map { it.first }.partition { it.name == PROTOCOL_BIND }
            assertEquals("Z", bind.single().returnType)
            assertEquals(listOf("Landroid/view/View;"), refresh.single().parameterTypes.map(CharSequence::toString))
            assertEquals("V", refresh.single().returnType)
            assertEquals("Lkotlin/jvm/internal/Intrinsics;->LJI(Ljava/lang/Object;Ljava/lang/Object;)Z", found.legacy.second.original.toString())
            for ((owner, component) in listOf(NICKNAME_OWNER to "user_info_nickname", NAVBAR_NICKNAME_OWNER to "nav_bar_center_nickname",
                RESTRICTION_OWNER to "user_account_ags_warning")) {
                assertEquals(listOf(component), found.classes.getValue(owner).methods.single { it.name == "getName" }
                    .implementation!!.instructions.mapNotNull { it.getReference<StringReference>()?.string })
            }
        }
    }

    @Test fun `legacy badge geometry and icon come from the native Boolean comparison without model writes`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (original, site) = found.legacy
            val before = original.implementation!!.instructions.toList()
            val patched = MutableMethod(original)
            val mutableBefore = patched.implementation!!.instructions.toList()
            patched.replaceLegacyAppearance(site)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
            assertEquals(before.size, after.size)
            mutableBefore.forEachIndexed { index, instruction -> if (index != site.index) assertSame(instruction, after[index]) }
            assertEquals(Opcode.INVOKE_DIRECT, after[site.index].opcode)
            assertEquals(before[0].namedRegisters().first(), site.receiver)
            assertEquals(listOf(original.implementation!!.registerCount - 1), before[0].namedRegisters().drop(1))
            assertEquals(listOf(site.receiver, site.value, site.expected), after[site.index].namedRegisters())
            assertEquals(before[site.index].namedRegisters(), listOf(site.value, site.expected))
            assertEquals(listOf(BOOLEAN, BOOLEAN), after[site.index].getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
            assertTrue(before.any { (it as? WideLiteralInstruction)?.wideLiteral == NATIVE_BLUE_BADGE.toLong() })
            assertEquals(NATIVE_BLUE_BADGE, extensionBadge())
            assertTrue(before.none { !it.opcode.setsRegister() && it.getReference<FieldReference>()?.definingClass?.endsWith("/UserAccountInfo;") == true })
            val identity = found.classes.getValue(LEGACY_NICKNAME_OWNER).userNameIdentity()!!
            val fields = identity.implementation!!.instructions.mapNotNull { it.getReference<FieldReference>() }
            assertEquals(listOf("LLJJL", "LLJJIJI", "componentName", "LLJJJIL"), fields.map { it.name })
            assertEquals(listOf("user_account_user_name"), identity.implementation!!.instructions.mapNotNull { it.getReference<StringReference>()?.string })
        }
    }

    @Test fun `current badge selection preserves the original nullable resource and capture with the same frame`() {
        Fixtures.forEachDeclared { apk ->
            val (original, site) = find(apk).nickname
            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            assertFalse(RegisterLiveness.of(original).liveInto(site.branch).contains(0))
            val target = before[site.target]
            val capture = before[site.capture]
            patched.replaceNicknameAppearance(site)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(13, patched.implementation!!.registerCount)
            assertEquals(before.size + 2, after.size)
            before.forEachIndexed { index, instruction ->
                if (index != site.branch && index !in site.render..site.render + 2) {
                    assertSame(instruction, after[index + if (index > site.branch) 2 else 0])
                }
            }
            assertEquals(APPEARANCE_SELECT, after[site.branch].getReference<MethodReference>()!!.name)
            assertEquals(listOf(12, 6), after[site.branch].namedRegisters())
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[site.branch + 1].opcode)
            assertEquals(listOf(0), after[site.branch + 1].namedRegisters())
            val branch = after[site.branch + 2] as OffsetInstruction
            val address = after.take(site.branch + 2).sumOf { it.codeUnits } + branch.codeOffset
            assertSame(target, after[addressIndex(after, address)])
            assertEquals(APPEARANCE_RENDER, after[site.render + 2].getReference<MethodReference>()!!.name)
            assertEquals(listOf(12, 6, 11, 5), after[site.render + 2].namedRegisters())
            assertSame(capture, after[site.capture + 2])
            assertEquals(listOf(0, 11, 12, 6, 5), capture.namedRegisters())
            assertEquals(listOf("I", NICKNAME_OWNER, INTEGER, STRING), capture.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
        }
    }

    /**
     * #549: with no name set, the bind hands the measured header (48.1.3 `LJJLL`) TikTok's own badge
     * straight from v6, so neither the local check nor the picked picture reached it. That one call
     * goes through the bridge, which selects the badge and marks the render the way the named header does.
     */
    @Test fun `a profile with no name set hands the measured header the selected badge under the render mark`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (original, site) = found.nickname
            val measured = measured(found)
            val stock = original.implementation!!.instructions.toList()
            val noName = checkNotNull(original.measuredNoNameSite(measured.name)) {
                "no single no-name call to the measured header that passes the badge on"
            }
            // The named header's own measured call, which never carries a badge, isn't this one and stays TikTok's.
            val calls = stock.indices.filter { stock[it].getReference<MethodReference>()?.let { ref ->
                ref.definingClass == NICKNAME_OWNER && ref.name == measured.name } == true }
            assertTrue(calls.size > 1)
            assertTrue(noName in calls)
            assertEquals(listOf(12, 6), stock[noName].namedRegisters().take(2))
            assertEquals(listOf(INTEGER, STRING, "I", "Z"), measured.parameterTypes.map(CharSequence::toString))

            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            patched.replaceMeasuredNoName(noName, measured.name)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(before.size, after.size)
            before.forEachIndexed { index, instruction -> if (index != noName) assertSame(instruction, after[index]) }
            assertEquals(Opcode.INVOKE_DIRECT, after[noName].opcode)
            assertEquals("$NICKNAME_OWNER->$APPEARANCE_MEASURED($INTEGER$STRING" + "IZ)V", after[noName].getReference<MethodReference>().toString())
            assertEquals(stock[noName].namedRegisters(), after[noName].namedRegisters())
            // The badge branch's own edit still finds its site afterwards, the order the patch runs them in.
            assertEquals(site, patched.nicknameAppearanceSite())
            patched.replaceNicknameAppearance(site)

            val bridge = nicknameMeasuredBridge(measured.name).implementation!!.instructions.toList()
            val render = "$NICKNAME_OWNER->${measured.name}($INTEGER$STRING" + "IZ)V"
            assertEquals(listOf("$NICKNAME_OWNER->$APPEARANCE_SELECT($INTEGER)$INTEGER", "$LOCAL_APPEARANCE->$BADGE_RENDER_BEGIN($INTEGER$STRING)V",
                render, "$LOCAL_APPEARANCE->$BADGE_RENDER_END()V", render), bridge.mapNotNull { it.getReference<MethodReference>()?.toString() })
            assertEquals(listOf("user_info_nickname"), bridge.mapNotNull { it.getReference<StringReference>()?.string })

            // Another register in the badge's place, or a badge TikTok overwrote on the way, isn't hooked.
            val args = stock[noName].namedRegisters()
            val moved = MutableMethod(original).apply {
                replaceInstruction(noName, "invoke-virtual { ${args.mapIndexed { at, r -> if (at == 1) 7 else r }.joinToString { "v$it" }} }, $render")
            }
            assertNull(moved.measuredNoNameSite(measured.name))
            assertThrows(PatchException::class.java) { moved.replaceMeasuredNoName(noName, measured.name) }
            val overwritten = MutableMethod(original).apply { addInstructionsWithLabels(noName, "const/4 v6, 0x0") }
            assertNotNull(overwritten.nicknameAppearanceSite())
            assertNull(overwritten.measuredNoNameSite(measured.name))
        }
    }

    /**
     * #549: the older header lays the name out only when its render key changes, and nothing in the key
     * moved with a picked picture. The key passes through the extension between its build and the compare,
     * after the verified decision that marks a render drawing our check.
     */
    @Test fun `the older header's render key goes through the extension before its compare`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (original, decision) = found.legacy
            val site = checkNotNull(original.legacyCacheKeySite()) { "no single render key compare in the older header" }
            assertTrue("the key is read before the verified decision", site.index > decision.index)
            val stock = original.implementation!!.instructions.toList()
            val kept = stock[site.index].getReference<FieldReference>()!!
            assertEquals(LEGACY_NICKNAME_OWNER, kept.definingClass)
            assertEquals(STRING, kept.type)

            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            patched.replaceLegacyCacheKey(site)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
            assertEquals(before.size + 2, after.size)
            before.forEachIndexed { index, instruction -> assertSame(instruction, after[index + if (index >= site.index) 2 else 0]) }
            assertEquals("$LOCAL_APPEARANCE->$LEGACY_CACHE_KEY($STRING)$STRING", after[site.index].getReference<MethodReference>().toString())
            assertTrue("the extension no longer declares the call", extensionSource().contains("public static String $LEGACY_CACHE_KEY(@Nullable String "))
            assertEquals(listOf(site.key), after[site.index].namedRegisters())
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[site.index + 1].opcode)
            assertEquals(listOf(site.key), after[site.index + 1].namedRegisters())
            // The key compared, and the one kept for next time, is the extension's answer.
            assertEquals(site.key, after[site.index + 3].namedRegisters().first())
            assertTrue(after.drop(site.index + 4).any { it.opcode == Opcode.IPUT_OBJECT && it.namedRegisters().first() == site.key &&
                it.getReference<FieldReference>()?.toString() == kept.toString() })
            // The decision's edit still finds its site afterwards, the order the patch runs them in.
            assertEquals(decision, patched.legacyAppearanceSite())
            patched.replaceLegacyAppearance(decision)

            // A key TikTok no longer keeps, or a jump onto the compare that skips the key's line, isn't hooked.
            val store = stock.indices.first { at -> at > site.index && stock[at].opcode == Opcode.IPUT_OBJECT &&
                stock[at].getReference<FieldReference>()?.toString() == kept.toString() }
            val unkept = MutableMethod(original).apply { replaceInstruction(store, "nop") }
            assertNull(unkept.legacyCacheKeySite())
            assertThrows(PatchException::class.java) { unkept.replaceLegacyCacheKey(site) }
            val jumped = MutableMethod(original).apply {
                val compare = implementation!!.instructions.toList()[site.index] as BuilderInstruction
                addInstructionsWithLabels(1, "goto/16 :key_compare", ExternalLabel("key_compare", compare))
            }
            assertNotNull(jumped.legacyAppearanceSite())
            assertNull(jumped.legacyCacheKeySite())
        }
    }

    @Test fun `deferred repaint passes the original nullable Integer instead of unboxing a local capture`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val constructor = found.classes.getValue(NICKNAME_REPAINT).methods.single { it.name == "<init>" }
            assertTrue(constructor.nullableNicknameCapture())
            val nullRejecting = MutableMethod(constructor).apply {
                replaceInstruction(2, "invoke-static { p3 }, Lkotlin/jvm/internal/Intrinsics;->checkNotNull(Ljava/lang/Object;)V")
            }
            assertFalse(nullRejecting.nullableNicknameCapture())
            val (original, index) = found.repaint
            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            patched.replaceNicknameRepaint(index)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(9, patched.implementation!!.registerCount)
            assertEquals(before.size, after.size)
            before.forEachIndexed { at, instruction -> if (at !in setOf(index, index + 1, index + 3)) assertSame(instruction, after[at]) }
            assertEquals(Opcode.MOVE_OBJECT, after[index].opcode)
            assertEquals(listOf(1, 0), after[index].namedRegisters())
            assertEquals(Opcode.NOP, after[index + 1].opcode)
            assertEquals(APPEARANCE_RENDER, after[index + 3].getReference<MethodReference>()!!.name)
            assertEquals(listOf(INTEGER, "I", STRING), after[index + 3].getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
            assertEquals(listOf(2, 1, 0, 3), after[index + 3].namedRegisters())
        }
    }

    @Test fun `both warning edits replace only VISIBLE and keep native GONE appeal listeners flags and text`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            assertEquals(2, found.warnings.size)
            for ((original, site) in found.warnings) {
                val patched = MutableMethod(original)
                val before = patched.implementation!!.instructions.toList()
                val visibilityCalls = before.indices.filter { before[it].getReference<MethodReference>()?.toString() == NOTICE_VISIBILITY }
                assertEquals(2, visibilityCalls.size)
                patched.replaceNoticeAppearance(site)
                val after = patched.implementation!!.instructions.toList()
                assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
                assertEquals(before.size, after.size)
                before.forEachIndexed { index, instruction -> if (index != site.index) assertSame(instruction, after[index]) }
                assertEquals(Opcode.INVOKE_DIRECT, after[site.index].opcode)
                assertEquals(APPEARANCE_NOTICE, after[site.index].getReference<MethodReference>()!!.name)
                assertSame(before[visibilityCalls.single { it != site.index }], after[visibilityCalls.single { it != site.index }])
                val calls = after.mapNotNull { it.getReference<MethodReference>() }
                assertTrue(calls.any { it.parameterTypes.firstOrNull()?.toString() == "Landroid/view/View\$OnClickListener;" })
                assertTrue(calls.any { it.name == "setText" })
                val text = after.indexOfFirst { it.getReference<MethodReference>()?.toString() == "Landroid/view/View;->findViewById(I)Landroid/view/View;" }
                assertEquals("Landroid/widget/TextView;", after[text + 2].getReference<TypeReference>()?.type)
            }
        }
    }

    @Test fun `bridges read explicit profile identities and only select native rendering arguments`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val protocolGetter = found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
            val legacyGetter = found.classes.getValue(BASE_UI_COMPONENT).commonInfoGetter()!!
            val identity = found.classes.getValue(LEGACY_NICKNAME_OWNER).userNameIdentity()!!.name
            val bridges = listOf(legacyAppearanceBridge(legacyGetter, found.legacy.second.original, identity),
                nicknameAppearanceBridge(protocolGetter), nicknameRenderBridge(), noticeAppearanceBridge(protocolGetter))
            for (bridge in bridges) {
                val code = bridge.implementation!!.instructions.toList()
                val calls = code.mapNotNull { it.getReference<MethodReference>() }
                assertTrue(AccessFlags.SYNTHETIC.isSet(bridge.accessFlags))
                assertTrue(code.none { it.opcode.name.startsWith("iput") || it.opcode.name.startsWith("sput") })
                assertTrue(calls.none { it.name.startsWith("set") || it.definingClass.contains("retrofit") ||
                    it.definingClass.endsWith("/User;") || it.definingClass.endsWith("/UserAccountInfo;") })
                if (bridge.name == APPEARANCE_RENDER) {
                    assertTrue(AccessFlags.PUBLIC.isSet(bridge.accessFlags))
                    // The native render runs marked with TikTok's own nullable badge, and the mark ends with it (#549).
                    assertEquals(listOf(APPEARANCE_SELECT, BADGE_RENDER_BEGIN, "intValue", NICKNAME_RENDER, BADGE_RENDER_END, PROTOCOL_BIND),
                        calls.map { it.name })
                    assertEquals(INTEGER, calls.first().parameterTypes.single().toString())
                    val begin = code.single { it.getReference<MethodReference>()?.name == BADGE_RENDER_BEGIN }
                    assertEquals("$LOCAL_APPEARANCE->$BADGE_RENDER_BEGIN($INTEGER$STRING)V", begin.getReference<MethodReference>().toString())
                    assertEquals(bridge.implementation!!.registerCount - bridge.parameterTypes.size, begin.namedRegisters().first())
                    assertEquals(listOf("user_info_nickname"), code.mapNotNull { it.getReference<StringReference>()?.string })
                } else {
                    assertTrue(AccessFlags.PRIVATE.isSet(bridge.accessFlags))
                    assertTrue(calls.any { it.definingClass == PROFILE_COMMON_INFO && it.name == "getUserProfileInfo" })
                    assertTrue(calls.any { it.definingClass == PROFILE_INFO && it.name == "getUid" })
                    assertEquals(1, calls.count { it.definingClass == LOCAL_APPEARANCE && it.name != BADGE_RENDER_END })
                }
            }
            val notice = bridges.last().implementation!!.instructions.toList()
            assertEquals("$PROFILE_PROTOCOL->$PROTOCOL_ROOT:Landroid/view/View;", notice.mapNotNull { it.getReference<FieldReference>() }.single().toString())
            assertEquals(NOTICE_VISIBILITY, notice.mapNotNull { it.getReference<MethodReference>() }.last().toString())
            val legacy = bridges.first().implementation!!.instructions.toList()
            assertEquals(found.legacy.second.original.toString(), legacy.first().getReference<MethodReference>().toString())
            // A decision that ends on TikTok's own answer clears any earlier mark before the older header draws.
            assertEquals("$LOCAL_APPEARANCE->$BADGE_RENDER_END()V", legacy[2].getReference<MethodReference>().toString())
            assertTrue(legacy.any { it.getReference<MethodReference>()?.toString() == "$LEGACY_NICKNAME_OWNER->$identity()Z" })
        }
    }

    @Test fun `each profile name renderer hands only its own badge span to the picture hook`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val renderers = badgeSpanRenderers(found.classes.getValue(NICKNAME_OWNER), found.classes.getValue(NAVBAR_NICKNAME_OWNER),
                found.legacy.first)
            assertEquals(listOf(HEADER_BADGE_SPAN, HEADER_LAYOUT_BADGE_SPAN, NAVBAR_BADGE_SPAN, LEGACY_BADGE_SPAN), renderers.map { it.second })
            assertEquals(listOf(NICKNAME_OWNER to NICKNAME_RENDER, NICKNAME_OWNER to "LJJLL", NAVBAR_NICKNAME_OWNER to NAVBAR_RENDER,
                LEGACY_NICKNAME_OWNER to found.legacy.first.name), renderers.map { it.first.definingClass to it.first.name })
            // The header's plain and arrow layouts, the measured header's same two, the top bar's four
            // arrow and alert layouts, and the older header's one blue badge. On 48.1.3 the measured header's
            // and the top bar's sites sit behind an out-of-line fallback that writes the span's register.
            assertEquals(listOf(2, 2, 4, 1), renderers.map { it.first.badgeSpanSites()?.size })
            for ((renderer, hook) in renderers) {
                val stock = renderer.implementation!!.instructions.toList()
                val sites = renderer.badgeSpanSites()!!
                val spans = sites.map { stock[it].namedRegisters()[1] }.toSet()
                assertEquals("${renderer.name} sets one badge span", 1, spans.size)
                // That span is the only one made from the badge's resource: the parameter, its unboxed Integer, or the native blue badge.
                val factory = stock.indices.single { at -> stock[at].getReference<MethodReference>()?.toString() == "$BADGE_ICON->LIZIZ(I" +
                    "Landroid/content/Context;)$BADGE_SPAN" && stock[at + 1].namedRegisters() == spans.toList() && sites.all { it > at } }
                val icon = stock[factory].namedRegisters().first()
                val resource = stock.indices.last { at -> at < factory && stock[at].getReference<FieldReference>()?.toString() == "$BADGE_ICON->LIZ:I" &&
                    stock[at].namedRegisters()[1] == icon }
                val value = stock[resource].namedRegisters()[0]
                val first = renderer.implementation!!.registerCount - renderer.parameterTypes.size
                when (hook) {
                    HEADER_BADGE_SPAN, NAVBAR_BADGE_SPAN -> assertEquals(first, value)
                    HEADER_LAYOUT_BADGE_SPAN -> assertEquals("$INTEGER->intValue()I", stock[resource - 2].getReference<MethodReference>().toString())
                    else -> assertEquals(extensionBadge().toLong(), (stock[resource - 1] as WideLiteralInstruction).wideLiteral)
                }
                for (site in sites) {
                    assertEquals("Landroid/text/SpannableStringBuilder;->setSpan(Ljava/lang/Object;III)V",
                        stock[site].getReference<MethodReference>().toString())
                }
                val patched = MutableMethod(renderer).apply { replaceBadgeSpans(sites.size, hook) }
                val code = patched.implementation!!.instructions.toList()
                assertEquals(stock.size, code.size)
                for (at in stock.indices) {
                    if (at in sites) {
                        assertEquals(Opcode.INVOKE_STATIC, code[at].opcode)
                        assertEquals("$LOCAL_APPEARANCE->$hook(Landroid/text/SpannableStringBuilder;Ljava/lang/Object;III)V",
                            code[at].getReference<MethodReference>().toString())
                        assertEquals(stock[at].namedRegisters(), code[at].namedRegisters())
                    } else {
                        assertEquals("${renderer.name} @$at", stock[at].opcode, code[at].opcode)
                        assertEquals("${renderer.name} @$at", stock[at].getReference<MethodReference>()?.toString(),
                            code[at].getReference<MethodReference>()?.toString())
                    }
                }
                // The other spans (account arrow, alert, verified-elsewhere marks) keep TikTok's own setSpan.
                assertTrue(code.count { it.getReference<MethodReference>()?.name == "setSpan" } > 0 || hook == LEGACY_BADGE_SPAN)
                assertThrows(PatchException::class.java) { MutableMethod(renderer).replaceBadgeSpans(sites.size + 1, hook) }
            }
        }
    }

    @Test fun `a badge span from another resource or a moved badge parameter is not hooked`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (header, _, _, legacy) = badgeSpanRenderers(found.classes.getValue(NICKNAME_OWNER),
                found.classes.getValue(NAVBAR_NICKNAME_OWNER), found.legacy.first).map { it.first }
            // The older header's literal turned into another icon's resource.
            val code = legacy.implementation!!.instructions.toList()
            val literal = code.indices.single { at -> (code[at] as? WideLiteralInstruction)?.wideLiteral == extensionBadge().toLong() &&
                code[at].opcode == Opcode.CONST }
            val register = code[literal].namedRegisters().single()
            val otherIcon = MutableMethod(legacy).apply { replaceInstruction(literal, "const v$register, ${extensionBadge() + 1}") }
            assertNull(otherIcon.badgeSpanSites())
            // The header's badge configuration reading another parameter than the badge.
            val stock = header.implementation!!.instructions.toList()
            val first = header.implementation!!.registerCount - header.parameterTypes.size
            val resource = stock.indices.single { at -> stock[at].getReference<FieldReference>()?.toString() == "$BADGE_ICON->LIZ:I" &&
                stock[at].namedRegisters()[0] == first }
            val icon = stock[resource].namedRegisters()[1]
            val moved = MutableMethod(header).apply { replaceInstruction(resource, "iput v${first + 1}, v$icon, $BADGE_ICON->LIZ:I") }
            assertNull(moved.badgeSpanSites())
        }
    }

    @Test fun `every bridge reads only fields and calls only methods the declared build has`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val classes = found.classes
            val protocolGetter = classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
            val legacyGetter = classes.getValue(BASE_UI_COMPONENT).commonInfoGetter()!!
            val identity = classes.getValue(LEGACY_NICKNAME_OWNER).userNameIdentity()!!.name
            // The same set the patch adds to the host's classes.
            val bridges: List<Method> = buildList {
                add(legacyAppearanceBridge(legacyGetter, found.legacy.second.original, identity))
                for (owner in listOf(NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER)) {
                    add(nicknameAppearanceBridge(protocolGetter, owner))
                    add(nicknameRenderBridge(owner))
                    add(nicknameBeginBridge(protocolGetter, owner))
                    add(nicknameAppendBridge(protocolGetter, owner))
                }
                add(nicknameAddNameBridge())
                add(nicknameMeasuredBridge(measured(found).name))
                add(nicknameCachedBridge())
                for (callback in listOf(NICKNAME_REPAINT, NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)) {
                    add(nicknameCurrentBridge(protocolGetter, callback))
                }
                add(noticeAppearanceBridge(protocolGetter))
            }
            fun Method.matches(ref: MethodReference) = name == ref.name && returnType == ref.returnType &&
                parameterTypes.map { it.toString() } == ref.parameterTypes.map { it.toString() }
            val missing = bridges.flatMap { bridge ->
                bridge.implementation!!.instructions.mapNotNull { instruction ->
                    val field = instruction.getReference<FieldReference>()
                    val call = instruction.getReference<MethodReference>()
                    when {
                        field != null && field.definingClass in classes && hierarchy(classes, field.definingClass).none { owner ->
                            owner.fields.any { it.name == field.name && it.type == field.type } } ->
                            "${bridge.definingClass}->${bridge.name} reads $field"
                        call != null && call.definingClass in classes && hierarchy(classes, call.definingClass).none { owner ->
                            owner.methods.any { it.matches(call) } } &&
                            bridges.none { it.definingClass == call.definingClass && it.matches(call) } ->
                            "${bridge.definingClass}->${bridge.name} calls $call"
                        else -> null
                    }
                }
            }
            assertEquals("references the build doesn't have", emptyList<String>(), missing)
        }
    }

    @Test fun `native unresolved resource joins do not prove absent verification metadata`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            for (owner in listOf(NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER)) {
                val native = found.classes.getValue(owner).methods.single { it.name == PROTOCOL_BIND }
                    .implementation!!.instructions.toList()
                val verify = native.indexOfFirst { it.getReference<MethodReference>()?.name == "getVerifyIcon" }
                val localIcon = native.indexOfFirst { it.getReference<MethodReference>()?.name == "getLocalIcon" }
                val context = native.indexOfFirst { it.getReference<MethodReference>()?.name == "getContext" }
                // The host's icon resolver (47.4.3 LX/0OP8;, 47.5.3 LX/0MS9;) takes the context and four strings.
                val resolver = native.indexOfFirst { it.opcode == Opcode.INVOKE_STATIC && it.getReference<MethodReference>()?.parameterTypes
                    ?.map(CharSequence::toString) == listOf("Landroid/content/Context;", STRING, STRING, STRING, STRING) }
                val nullTargets = listOf(verify - 1, verify + 2, localIcon + 2, context + 2, resolver + 2)
                    .map { index -> assertEquals(Opcode.IF_EQZ, native[index].opcode); branchIndex(native, index) }
                assertEquals(1, nullTargets.distinct().size)
                assertEquals(Opcode.MOVE_OBJECT, native[nullTargets.first()].opcode)
                val getter = found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
                val selected = nicknameAppearanceBridge(getter, owner).implementation!!.instructions.toList()
                val metadata = selected.indexOfFirst { it.getReference<MethodReference>()?.name == "getVerifyIcon" }
                assertTrue(selected.take(metadata).any { it.opcode == Opcode.INSTANCE_OF && it.getReference<TypeReference>()?.type == NICKNAME_DATA })
                assertEquals(Opcode.IF_NEZ, selected[metadata + 2].opcode)
                assertEquals(listOf(2), selected[metadata + 2].namedRegisters())
                val nativeReturn = branchIndex(selected, metadata + 2)
                assertEquals(Opcode.RETURN_OBJECT, selected[nativeReturn].opcode)
                assertEquals(listOf(0), selected[nativeReturn].namedRegisters())
                val override = selected.single { it.getReference<MethodReference>()?.name == "badgeResource" }
                assertEquals(listOf(INTEGER, "Z", STRING, STRING), override.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString))
            }
        }
    }

    @Test fun `navbar preserves native resource capture names arrows subtitle and branch frame`() {
        Fixtures.forEachDeclared { apk ->
            val (original, site) = find(apk).navbar
            assertFalse(RegisterLiveness.of(original).liveInto(site.branch).contains(6))
            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            val nativePlain = before[site.target]
            patched.replaceNavbarAppearance(site)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(21, patched.implementation!!.registerCount)
            assertEquals(before.size + 4, after.size)
            // Two instructions go in before the cache check and two after the badge branch, whichever comes first.
            fun shift(at: Int) = at + (if (at >= site.cached) 2 else 0) + (if (at > site.branch) 2 else 0)
            assertEquals(APPEARANCE_SELECT, after[shift(site.branch)].getReference<MethodReference>()!!.name)
            assertEquals(listOf(9, 10), after[shift(site.branch)].namedRegisters())
            assertEquals(Opcode.IF_EQZ, after[shift(site.branch) + 2].opcode)
            assertSame(nativePlain, after[branchIndex(after, shift(site.branch) + 2)])
            assertEquals(Opcode.MOVE_OBJECT_FROM16, after[shift(site.render)].opcode)
            assertEquals(listOf(15, 10), after[shift(site.render)].namedRegisters())
            assertEquals(APPEARANCE_RENDER, after[shift(site.render + 7)].getReference<MethodReference>()!!.name)
            assertEquals((14..19).toList(), after[shift(site.render + 7)].namedRegisters())
            for (at in listOf(site.capture, site.addNameCapture)) assertSame(before[at], after[shift(at)])
            before.forEachIndexed { at, instruction ->
                if (at !in listOf(site.branch, site.render, site.render + 1, site.render + 7)) assertSame(instruction, after[shift(at)])
            }
            assertEquals(APPEARANCE_CACHED, after[shift(site.cached) - 2].getReference<MethodReference>()!!.name)
            assertEquals(listOf(9, 3), after[shift(site.cached) - 2].namedRegisters())
        }
    }

    @Test fun `all native repaint constructors retain original arguments and capture generation before posting`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            for (owner in listOf(NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER)) {
                val original = found.classes.getValue(owner).methods.single { it.name == PROTOCOL_BIND }
                val patched = MutableMethod(original)
                val before = patched.implementation!!.instructions.toList()
                val captures = before.filter { it.getReference<MethodReference>()?.let { ref ->
                    ref.name == "<init>" && ref.definingClass in listOf(NICKNAME_REPAINT, NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)
                } == true }
                patched.trackNicknameBinding()
                val after = patched.implementation!!.instructions.toList()
                assertEquals(APPEARANCE_BEGIN, after.first().getReference<MethodReference>()!!.name)
                assertEquals(Opcode.INVOKE_DIRECT_RANGE, after.first().opcode)
                assertEquals(original.implementation!!.registerCount, patched.implementation!!.registerCount)
                captures.forEach { capture ->
                    val at = after.indexOfFirst { it === capture }
                    assertTrue(at >= 0)
                    assertEquals("captureNicknameRepaint", after[at + 1].getReference<MethodReference>()!!.name)
                    assertEquals(if (owner == NICKNAME_OWNER) listOf(0, 12) else listOf(6, 9), after[at + 1].namedRegisters())
                    assertEquals("viewPost", after[at + 2].getReference<MethodReference>()!!.name)
                }
            }
            for (callback in listOf(NAVBAR_NICKNAME_REPAINT, NAVBAR_ADD_NAME_REPAINT)) {
                val constructor = found.classes.getValue(callback).methods.single { it.name == "<init>" }
                assertTrue(constructor.nullableNavbarCapture())
                val altered = MutableMethod(constructor).apply { replaceInstruction(3, "const/4 v4, 0x0") }
                assertFalse(altered.nullableNavbarCapture())
            }
        }
    }

    @Test fun `every delayed nickname route checks captured binding before replaying native name or arrow`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val getter = found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
            for (original in listOf(found.repaint.first, found.navbarRepaint.first, found.navbarAddRepaint)) {
                val patched = MutableMethod(original)
                val before = patched.implementation!!.instructions.toList()
                patched.guardNicknameRepaint()
                val after = patched.implementation!!.instructions.toList()
                assertEquals(before.size + 4, after.size)
                assertEquals(APPEARANCE_CURRENT, after[0].getReference<MethodReference>()!!.name)
                assertEquals(Opcode.RETURN_VOID, after[3].opcode)
                assertEquals(4, branchIndex(after, 2))
                before.forEachIndexed { at, instruction -> assertSame(instruction, after[at + 4]) }
                val guard = nicknameCurrentBridge(getter, original.definingClass).implementation!!.instructions.toList()
                val calls = guard.mapNotNull { it.getReference<MethodReference>() }
                assertEquals(listOf(getter.name, "getUserProfileInfo", "getUid", "currentNicknameRepaint"), calls.map { it.name })
                assertEquals(1, guard.count { it.getReference<FieldReference>() != null })
                assertTrue(guard.none { it.opcode.name.startsWith("iput") || it.getReference<MethodReference>()?.name == PROTOCOL_BIND })
            }
            val (original, index) = found.navbarRepaint
            val patched = MutableMethod(original).apply { replaceNavbarRepaint(index) }
            val code = patched.implementation!!.instructions.toList()
            assertEquals(Opcode.MOVE_OBJECT, code[index].opcode)
            assertEquals(listOf(2, 0), code[index].namedRegisters())
            assertEquals(APPEARANCE_RENDER, code[index + 5].getReference<MethodReference>()!!.name)
            assertEquals((1..6).toList(), code[index + 5].namedRegisters())
        }
    }

    @Test fun `Add name routes retain native spans listeners and fresh cache publication`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val original = found.nickname.first
            val index = original.nicknameAddNameSite()!!
            val patched = MutableMethod(original)
            val before = patched.implementation!!.instructions.toList()
            patched.replaceNicknameAddName(index)
            val after = patched.implementation!!.instructions.toList()
            assertEquals(before.size, after.size)
            before.forEachIndexed { at, instruction -> if (at != index) assertSame(instruction, after[at]) }
            assertEquals(listOf(12, 0, 5), after[index].namedRegisters())
            val header = nicknameAddNameBridge().implementation!!.instructions.toList()
            val calls = header.mapNotNull { it.getReference<MethodReference>() }
            assertEquals("setAddNameText", calls.first().name)
            assertEquals(listOf("setAddNameText", "getText", "<init>", APPEARANCE_APPEND, "setText"), calls.map { it.name })
            assertEquals("$ADD_NAME_VIEW->LL:Lcom/bytedance/tux/input/TuxTextView;", header.mapNotNull { it.getReference<FieldReference>() }.single().toString())
            assertTrue(header.any { it.opcode == Opcode.IF_EQ && it.namedRegisters() == listOf(0, 1) })
            val (navbar, join) = found.navbarAddName
            val mutable = MutableMethod(navbar)
            val native = mutable.implementation!!.instructions.toList()
            mutable.replaceNavbarAddName(join)
            val decorated = mutable.implementation!!.instructions.toList()
            assertEquals(21, mutable.implementation!!.registerCount)
            assertEquals(APPEARANCE_APPEND, decorated[join].getReference<MethodReference>()!!.name)
            assertEquals(listOf(3, 4), decorated[join].namedRegisters())
            native.forEachIndexed { at, instruction -> assertSame(instruction, decorated[at + if (at >= join) 2 else 0]) }
            assertEquals(1, native.take(join).count { it.opcode == Opcode.NEW_INSTANCE && it.getReference<TypeReference>()?.type == "Landroid/text/SpannableStringBuilder;" })
            val cache = nicknameCachedBridge().implementation!!.instructions.toList()
            assertEquals("hasLocalNicknameText", cache.first().getReference<MethodReference>()!!.name)
            assertEquals(Opcode.RETURN, cache.last().opcode)
            assertEquals(listOf(2), cache.last().namedRegisters())
            val widget = found.classes.getValue(ADD_NAME_VIEW).methods.single { it.name == "setAddNameText" }
            // 47.7.2's R8 moved the setSpan call into a static helper (LX/00kA;->t2), so one hop counts; 47.7.3 calls it directly.
            fun MethodReference.setsSpan() = name == "setSpan" || found.classes[definingClass]?.methods
                ?.singleOrNull { it.name == name && it.parameterTypes.map(CharSequence::toString) == parameterTypes.map(CharSequence::toString) && AccessFlags.STATIC.isSet(it.accessFlags) }
                ?.implementation?.instructions?.any { it.getReference<MethodReference>()?.name == "setSpan" } == true
            assertTrue(widget.implementation!!.instructions.any { it.getReference<MethodReference>()?.setsSpan() == true })
            // The bind's nickname modify gate (47.4.3 LX/0OQE;->LIZJ, 47.5.3 LX/0MSo;, 48.0.2 LX/0OyG;) is a static ()Z read
            // of getNickNameModifyTs. 48.0.2 has a second such read elsewhere (LX/0D9F;->LJII), so start from the bind's calls.
            val called = original.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }
                .filter { it.returnType == "Z" && it.parameterTypes.isEmpty() }.map { it.definingClass to it.name }.toSet()
            val gate = found.classes.values.flatMap { it.methods }.filter { (it.definingClass to it.name) in called }.single { method -> method.returnType == "Z" &&
                method.parameterTypes.isEmpty() && AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.implementation?.instructions?.any { it.getReference<MethodReference>()?.name == "getNickNameModifyTs" } == true }
            assertTrue(gate.implementation!!.instructions.any { it.getReference<StringReference>()?.string == "nickname" })
        }
    }

    @Test fun `Add name icon uses the native ReplacementSpan factory and only writes its new icon configuration`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            assertEquals("Landroid/text/style/ReplacementSpan;", found.classes.getValue(BADGE_SPAN).superclass)
            val nativeFactory = found.classes.getValue(BADGE_ICON).methods.single { it.name == "LIZIZ" }
            assertEquals(listOf("I", "Landroid/content/Context;"), nativeFactory.parameterTypes.map(CharSequence::toString))
            assertEquals(BADGE_SPAN, nativeFactory.returnType)
            assertTrue(nativeFactory.implementation!!.instructions.any { it.getReference<MethodReference>()?.toString() == "$BADGE_SPAN-><init>(Landroid/graphics/drawable/Drawable;I)V" })
            val getter = found.classes.getValue(PROFILE_PROTOCOL).commonInfoGetter()!!
            for (owner in listOf(NICKNAME_OWNER, NAVBAR_NICKNAME_OWNER)) {
                val code = nicknameAppendBridge(getter, owner).implementation!!.instructions.toList()
                val writes = code.filter { it.opcode.name.startsWith("iput") || it.opcode.name.startsWith("sput") }
                assertEquals(listOf("LIZ", "LIZIZ", "LIZJ"), writes.map { it.getReference<FieldReference>()!!.name })
                assertTrue(writes.all { it.getReference<FieldReference>()!!.definingClass == BADGE_ICON && it.namedRegisters() == listOf(0, 2) })
                assertTrue(code.takeWhile { it !== writes.first() }.any { it.opcode == Opcode.NEW_INSTANCE && it.getReference<TypeReference>()?.type == BADGE_ICON && it.namedRegisters() == listOf(2) })
                val calls = code.mapNotNull { it.getReference<MethodReference>() }
                assertEquals(2, calls.count { it.name == APPEARANCE_SELECT })
                assertTrue(calls.any { it.toString() == "$BADGE_ICON->LIZIZ(ILandroid/content/Context;)$BADGE_SPAN" })
                assertEquals(listOf("badgeText", "clearLocalNicknameText"), calls.filter { it.definingClass == LOCAL_APPEARANCE }.map { it.name })
                assertTrue(calls.none { it.definingClass.endsWith("/User;") || it.definingClass.endsWith("/UserAccountInfo;") || it.definingClass.contains("retrofit") })
            }
        }
    }

    @Test fun `navbar Add name branch without an account arrow enters the local span hook at the native join`() {
        Fixtures.forEachDeclared { apk ->
            val (original, join) = find(apk).navbarAddName
            val mutable = MutableMethod(original)
            val before = mutable.implementation!!.instructions.toList()
            val incoming = before.indices.filter { at -> before[at] is OffsetInstruction && branchIndex(before, at) == join }
            assertEquals(1, incoming.size)
            assertEquals(Opcode.IF_EQZ, before[incoming.single()].opcode)
            assertEquals(listOf(9), before[incoming.single()].namedRegisters())
            mutable.replaceNavbarAddName(join)
            val after = mutable.implementation!!.instructions.toList()
            for (at in incoming) {
                val target = branchIndex(after, at)
                assertEquals(join, target)
                assertEquals(APPEARANCE_APPEND, after[target].getReference<MethodReference>()!!.name)
            }
            assertEquals(APPEARANCE_APPEND, after[join].getReference<MethodReference>()!!.name)
            // The join is where the navbar's action ability is read: its getter on 48.0.4, its lazy field's cast on 48.0.2.
            assertTrue(after[join + 2].getReference<MethodReference>()?.returnType == NAVBAR_ACTION_ABILITY ||
                after.getOrNull(join + 5)?.getReference<TypeReference>()?.type == NAVBAR_ACTION_ABILITY)
        }
    }

    @Test fun `changed navbar resource captures Add name joins or callback arguments fail closed`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (original, site) = found.navbar
            val wrongCapture = MutableMethod(original).apply { replaceInstruction(site.capture,
                "invoke-direct/range { v5 .. v12 }, $NAVBAR_NICKNAME_REPAINT-><init>(Lcom/bytedance/tux/input/TuxTextView;$OBJECT_REF$NAVBAR_NICKNAME_OWNER${INTEGER}I$STRING" + "Z)V") }
            assertNull(wrongCapture.navbarAppearanceSite())
            assertThrows(PatchException::class.java) { wrongCapture.replaceNavbarAppearance(site) }
            val wrongBox = MutableMethod(original).apply { replaceInstruction(site.render, "invoke-virtual { v11 }, $INTEGER->intValue()I") }
            assertNull(wrongBox.navbarAppearanceSite())
            val (name, join) = found.navbarAddName
            val wrongJoin = MutableMethod(name).apply { replaceInstruction(join - 1, "nop") }
            assertNull(wrongJoin.navbarAddNameSite())
            assertThrows(PatchException::class.java) { wrongJoin.replaceNavbarAddName(join) }
            val wrongAdd = MutableMethod(found.nickname.first).apply { replaceInstruction(found.nickname.first.nicknameAddNameSite()!!,
                "invoke-virtual { v0, v3 }, $ADD_NAME_VIEW->setAddNameText($STRING)V") }
            assertNull(wrongAdd.nicknameAddNameSite())
            val callback = MutableMethod(found.navbarAddRepaint).apply { replaceInstruction(0, "nop") }
            assertThrows(PatchException::class.java) { callback.guardNicknameRepaint() }
        }
    }

    @Test fun `the original nickname renderers and warning refresh remain native`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val owner = found.classes.getValue(NICKNAME_OWNER)
            val render = owner.methods.single { it.name == NICKNAME_RENDER }
            assertEquals(listOf("I", "I", STRING), render.parameterTypes.map(CharSequence::toString))
            assertTrue(AccessFlags.PUBLIC.isSet(render.accessFlags))
            // The renderer hands the nullable resource on first (48.0.4 LJJLL(Integer, String, I, Z), 47.9.3 took (I, Integer, String)).
            val nullable = render.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.single { ref ->
                ref.definingClass == NICKNAME_OWNER && ref.parameterTypes.map(CharSequence::toString) == listOf(INTEGER, STRING, "I", "Z") }
            val nullableRender = owner.methods.single { it.name == nullable.name && it.parameterTypes == nullable.parameterTypes }
            assertTrue(nullableRender.implementation!!.instructions.any { it.opcode == Opcode.IF_EQZ &&
                it.namedRegisters() == listOf(nullableRender.implementation!!.registerCount - 4) })
            // A posted runnable re-runs the warning's (View)V refresh (47.4.3 LX/0PUq;, 47.5.3 LX/0be0;).
            val warningRefresh = found.warnings.map { it.first }.single { it.returnType == "V" }
            val refresh = found.classes.values.filter { clazz -> clazz.methods.any { method -> method.name == "run" && method.returnType == "V" &&
                method.implementation?.instructions?.any { it.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass == RESTRICTION_OWNER && ref.name == warningRefresh.name &&
                        ref.parameterTypes.map(CharSequence::toString) == listOf("Landroid/view/View;") } == true } == true } }
            assertEquals(1, refresh.size)
        }
    }

    @Test fun `unowned owners static methods and changed frames cannot masquerade as presentation sites`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            for ((original, select) in listOf<Pair<Method, (Method) -> Boolean>>(
                found.legacy.first to { it.legacyAppearanceSite() != null },
                found.nickname.first to { it.nicknameAppearanceSite() != null },
                found.repaint.first to { it.nicknameRepaintSite() != null },
                found.warnings.first().first to { it.noticeAppearanceSites().isNotEmpty() })) {
                assertFalse(select(copy(original, owner = "Lfixture/Unowned;")))
                assertFalse(select(copy(original, flags = original.accessFlags or AccessFlags.STATIC.value)))
                assertFalse(select(copy(original, registers = original.implementation!!.registerCount + 1)))
            }
        }
    }

    @Test fun `wrong badge join capture and repaint argument are rejected before mutation`() {
        Fixtures.forEachDeclared { apk ->
            val found = find(apk)
            val (original, site) = found.nickname
            val wrongCapture = MutableMethod(original).apply {
                replaceInstruction(site.capture, "invoke-direct { v0, v11, p0, v7, v5 }, $NICKNAME_REPAINT-><init>(I$NICKNAME_OWNER$INTEGER$STRING)V")
            }
            assertNull(wrongCapture.nicknameAppearanceSite())
            val before = wrongCapture.implementation!!.instructions.toList()
            assertThrows(PatchException::class.java) { wrongCapture.replaceNicknameAppearance(site) }
            assertEquals(before, wrongCapture.implementation!!.instructions.toList())
            val wrongBox = MutableMethod(original).apply { replaceInstruction(site.render, "invoke-virtual { v7 }, $INTEGER->intValue()I") }
            assertNull(wrongBox.nicknameAppearanceSite())
            val (repaint, index) = found.repaint
            val wrongRepaint = MutableMethod(repaint).apply {
                replaceInstruction(index + 3, "invoke-virtual { v2, v0, v1, v3 }, $NICKNAME_OWNER->$NICKNAME_RENDER(II$STRING)V")
            }
            assertNull(wrongRepaint.nicknameRepaintSite())
            assertThrows(PatchException::class.java) { wrongRepaint.replaceNicknameRepaint(index) }
        }
    }

    @Test fun `a native hidden call or a value without VISIBLE provenance cannot be hooked`() {
        Fixtures.forEachDeclared { apk ->
            for ((original, site) in find(apk).warnings) {
                val changed = MutableMethod(original).apply {
                    replaceInstruction(site.index, "invoke-static { v${site.view}, v${site.visibility} }, $NOTICE_VISIBILITY")
                }
                assertTrue(changed.noticeAppearanceSites().isEmpty())
                val before = changed.implementation!!.instructions.toList()
                assertThrows(PatchException::class.java) { changed.replaceNoticeAppearance(site) }
                assertEquals(before, changed.implementation!!.instructions.toList())
            }
        }
    }

    private fun find(apk: File): Found = synchronized(cache) {
        cache.getOrPut(apk.absolutePath) {
            // Every class: R8 renames the gate and refresh helpers each build, so they're found by what they call.
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames
                .flatMap { container.getEntry(it)!!.dexFile.classes }.associateBy { it.type }
            val legacy = classes.getValue(LEGACY_NICKNAME_OWNER).methods.mapNotNull { method -> method.legacyAppearanceSite()?.let { method to it } }.single()
            val nickname = classes.getValue(NICKNAME_OWNER).methods.mapNotNull { method -> method.nicknameAppearanceSite()?.let { method to it } }.single()
            val repaint = classes.getValue(NICKNAME_REPAINT).methods.mapNotNull { method -> method.nicknameRepaintSite()?.let { method to it } }.single()
            val warnings = classes.getValue(RESTRICTION_OWNER).methods.flatMap { method -> method.noticeAppearanceSites().map { method to it } }
            assertEquals(2, warnings.size)
            Found(classes, legacy, nickname, repaint, warnings)
        }
    }

    /** The measured header the named header hands its badge to (48.1.3 `LJJLL`). */
    private fun measured(found: Found): Method = badgeSpanRenderers(found.classes.getValue(NICKNAME_OWNER),
        found.classes.getValue(NAVBAR_NICKNAME_OWNER), found.legacy.first).single { it.second == HEADER_LAYOUT_BADGE_SPAN }.first

    /** The badge the extension hands TikTok for the own profile, a bare resource id that moves with each build. */
    private fun extensionBadge(): Int =
        checkNotNull(Regex("""VERIFIED_BADGE = 0x([0-9a-f]{8});""").find(extensionSource())) {
            "LocalProfileAppearance no longer declares VERIFIED_BADGE"
        }.groupValues[1].toLong(16).toInt()

    private fun extensionSource(): String {
        val repo = if (File("src/main/kotlin").isDirectory) File("..") else File(".")
        return File(repo, "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/profile/LocalProfileAppearance.java").readText()
    }

    /** The class and every superclass and interface the build itself defines. */
    private fun hierarchy(classes: Map<String, ClassDef>, type: String): List<ClassDef> {
        val out = mutableListOf<ClassDef>()
        val todo = ArrayDeque(listOf(type))
        val seen = mutableSetOf<String>()
        while (todo.isNotEmpty()) {
            val current = classes[todo.removeFirst().takeIf(seen::add) ?: continue] ?: continue
            out += current
            current.superclass?.let(todo::add)
            todo += current.interfaces
        }
        return out
    }

    private fun addressIndex(code: List<Instruction>, address: Int): Int =
        code.runningFold(0) { at, instruction -> at + instruction.codeUnits }.indexOf(address)

    private fun branchIndex(code: List<Instruction>, index: Int) = addressIndex(code,
        code.take(index).sumOf { it.codeUnits } + (code[index] as OffsetInstruction).codeOffset)

    private fun copy(method: Method, owner: String = method.definingClass, flags: Int = method.accessFlags,
        registers: Int = method.implementation!!.registerCount): Method = ImmutableMethod(owner, method.name,
        method.parameters, method.returnType, flags, null, null,
        ImmutableMethodImplementation(registers, method.implementation!!.instructions, null, null))
}
