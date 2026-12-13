package app.morphe.patches.tiktok.interaction.speed

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import app.morphe.util.literalReads
import app.morphe.util.readsAfter
import app.morphe.util.readsRegisterAsFloat
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every place the hold speed reaches on each declared TikTok build, held to what the patch assumes.
 *
 * The gesture's 2x is a literal: once in the press method, twice in the release method and
 * once in the lock banner's "already at that speed" check. Each is followed through the
 * method's branches and handlers to every instruction that reads it, and each of those must
 * read it as a float, which is what lets the patch hand it a float from the hold speed
 * without the verifier refusing the class. The press literal reaches the call that applies the
 * speed; one release literal reaches the selection boundary the pull-down lock persists
 * through, the other the speed-up telemetry.
 *
 * TikTok's own words for the hold come from three places, all found the way the patch finds
 * them: the lock banner's getString calls, the plain banner the receiver shows and hides, and
 * the lock toast the release method sets by string id, whose id register must be free after
 * each call because the reworded text goes back in it.
 */
class HoldSpeedAnchorsTest {
    private val component = "Lcom/ss/android/ugc/aweme/feed/longvideo/edgespeedup/EdgeSpeedupAssem;"
    private val aweme = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;"

    @Test
    fun `each declared build carries every hold speed site the patch rewrites`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (press, release) = gestureMethods(app, apk)

            // Press: one literal, read only as a float, reaching the component's (F)V apply call.
            val pressLiterals = floatLiterals(press)
            assertEquals("2x literals on press", 1, pressLiterals.size)
            val pressReads = press.literalReads(pressLiterals.single().first).map { press.at(it) }
            assertTrue(
                "the press literal reaches the component's apply call: ${pressReads.map { it.describe() }}",
                pressReads.any { call ->
                    call.opcode == Opcode.INVOKE_VIRTUAL && call.getReference<MethodReference>()?.let {
                        it.definingClass == component && it.parameterTypes == listOf("F") && it.returnType == "V"
                    } == true
                },
            )

            // Release: two literals, one reaching the selection boundary, one the telemetry.
            val releaseLiterals = floatLiterals(release)
            assertEquals("2x literals on release", 2, releaseLiterals.size)
            val reached = releaseLiterals.map { (index, _) ->
                release.literalReads(index).mapNotNull { release.at(it).getReference<MethodReference>() }
            }
            assertTrue(
                "one release literal reaches the selection boundary (F, Aweme, String, String)V",
                reached.any { calls -> calls.any { it.parameterTypes == listOf("F", aweme, "Ljava/lang/String;", "Ljava/lang/String;") } },
            )
            assertTrue(
                "one release literal reaches the speed-up telemetry (F, Aweme, Float, String, String, HashMap)V",
                reached.any { calls ->
                    calls.any {
                        it.parameterTypes.firstOrNull() == "F" && it.parameterTypes.getOrNull(2) == "Ljava/lang/Float;"
                    }
                },
            )

            // The lock toast: the builder's text-by-id setter, three calls, each id register free after.
            val toastCalls = release.implementation!!.instructions.withIndex().filter { (_, instruction) ->
                instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.getReference<MethodReference>()?.let { reference ->
                    reference.parameterTypes == listOf("I") && reference.returnType == "V" &&
                        app[reference.definingClass]?.methods?.any { method ->
                            method.name == reference.name && method.parameterTypes == listOf("I") &&
                                method.implementation?.instructions?.any(::isGetString) == true
                        } == true &&
                        app.getValue(reference.definingClass).methods.count {
                            it.parameterTypes == listOf("Ljava/lang/CharSequence;") && it.returnType == "V"
                        } == 1
                } == true
            }
            assertEquals("the lock's toasts set by id", 3, toastCalls.size)
            toastCalls.forEach { (index, instruction) ->
                val call = instruction as FiveRegisterInstruction
                assertTrue("short registers at $index", call.registerC < 16 && call.registerD < 16)
                assertEquals("the id register at $index is read again", emptyList<Int>(), release.readsAfter(index, call.registerD))
            }

            // The banners, from the receiver of the press method's event.
            val (receiver, lockBanner, lockShow) = banners(app)
            val receiverCalls = receiver.implementation!!.instructions.mapNotNull { instruction ->
                instruction.getReference<MethodReference>()?.let { instruction.opcode to it }
            }
            val lockBanners = listOf(lockBanner)
            assertEquals("2x literals in the lock banner", 1, floatLiterals(lockShow).size)
            // The four hold texts ("Pull down to lock 2x speed", "Release to lock 2x speed", "Pull down
            // for normal speed", "Release for normal speed"): read once each by the constructor to
            // size the banner for the widest, then again when shown. All of them are reworded, so
            // no other text may come through these calls.
            val textIds = lockBanners.single().methods.flatMap { method ->
                val instructions = method.implementation?.instructions?.toList().orEmpty()
                instructions.indices.filter {
                    isGetString(instructions[it]) && instructions.getOrNull(it + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
                }.map { at ->
                    val idRegister = (instructions[at] as FiveRegisterInstruction).registerD
                    (at - 1 downTo 0).map { instructions[it] }.first {
                        it is OneRegisterInstruction && it.registerA == idRegister && it.opcode.setsRegister()
                    }.let { (it as? NarrowLiteralInstruction)?.narrowLiteral }
                }
            }
            assertEquals("texts the lock banner reads with getString: $textIds", 12, textIds.size)
            assertEquals("distinct string ids among them: $textIds", 4, textIds.filterNotNull().distinct().size)
            assertTrue("every id is a constant: $textIds", textIds.none { it == null })
            val plain = receiverCalls.filter { (opcode, reference) ->
                opcode == Opcode.INVOKE_VIRTUAL && reference.parameterTypes.isEmpty() && reference.returnType == "V" &&
                    reference.definingClass != receiver.definingClass &&
                    app[reference.definingClass]?.superclass == "Landroid/widget/LinearLayout;"
            }.map { it.second.toString() }.distinct()
            assertEquals("the plain banner's show and hide: $plain", 2, plain.size)
            assertEquals("one plain banner", 1, plain.map { it.substringBefore("->") }.distinct().size)
        }
    }

    @Test
    fun `each declared build's speed menu toast handler is the one the reword targets`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val basePackage = "Lcom/ss/android/ugc/aweme/share/base/model/BaseSharePackage;"
            // The speed menu class: the one whose panel method takes a BaseSharePackage and carries
            // the menu's own gate string, the same anchor PlaybackSpeedMenuFingerprint resolves.
            val menu = app.values.filter { classDef ->
                classDef.methods.any {
                    it.parameterTypes == listOf(basePackage) && "is_highlight_fast_speed" in strings(it)
                }
            }
            assertEquals("speed menu classes: ${menu.map { it.type }}", 1, menu.size)
            val menuClass = menu.single()
            val floatFields = menuClass.fields.filter { it.type == "F" }
            assertEquals("one float speed field: ${floatFields.map { it.name }}", 1, floatFields.size)
            val speedField = floatFields.single()
            fun Method.readsSpeed() = implementation?.instructions?.any { instruction ->
                instruction.opcode == Opcode.IGET &&
                    instruction.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.let {
                        it.definingClass == speedField.definingClass && it.name == speedField.name && it.type == "F"
                    } == true
            } == true
            // Of the three (View, BaseSharePackage)V methods the toast handler is the one with the
            // single format argument (one aput-object) that reads the speed field; the other two are
            // trivial delegators.
            val handlers = menuClass.methods.filter { method ->
                method.parameterTypes == listOf("Landroid/view/View;", basePackage) && method.returnType == "V" &&
                    method.implementation?.instructions?.count { it.opcode == Opcode.APUT_OBJECT } == 1 &&
                    method.readsSpeed()
            }
            assertEquals("speed menu toast handlers: ${handlers.map { it.name }}", 1, handlers.size)
            val handler = handlers.single()
            val instructions = handler.implementation!!.instructions.toList()
            val speedReads = instructions.filter { instruction ->
                instruction.opcode == Opcode.IGET &&
                    instruction.getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()?.name == speedField.name
            }
            assertEquals("one speed-field read in the handler", 1, speedReads.size)
            val speedRegister = (speedReads.single() as OneRegisterInstruction).registerA
            val aputs = instructions.filter { it.opcode == Opcode.APUT_OBJECT }
            assertEquals("one format argument in the handler", 1, aputs.size)
            val labelRegister = (aputs.single() as com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction).registerA
            assertTrue(
                "the label and speed registers fit a short call: v$labelRegister, v$speedRegister",
                labelRegister < 16 && speedRegister < 16,
            )
        }
    }

    @Test
    fun `each declared build carries the sites sliding the hold speed hooks`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (press, release) = gestureMethods(app, apk)
            // Press and release each open on the held flag and write it, so their hooks run once.
            val pressAt = press.holdGuardEnd("press")
            val releaseAt = release.holdGuardEnd("release")
            assertTrue("${apk.name}: the press guard ends early, at $pressAt", pressAt in 1..12)
            assertTrue("${apk.name}: the release guard ends early, at $releaseAt", releaseAt in 1..12)
            // The press plays the hold speed through one public (F)V call on a public component.
            val apply = press.holdApplyCall()
            assertTrue("${apk.name}: the component is public", app.getValue(component).accessFlags and 0x1 != 0)
            assertTrue(
                "${apk.name}: ${apply.name} is public",
                app.getValue(component).methods.single {
                    it.name == apply.name && it.parameterTypes == listOf("F")
                }.accessFlags and 0x1 != 0,
            )
            // One instance onTouch hands the finger to the edge speed-up ability.
            val touches = app.values.asSequence().flatMap { it.methods.asSequence() }.filter { method ->
                method.name == "onTouch" && method.returnType == "Z" &&
                    method.parameterTypes == listOf("Landroid/view/View;", "Landroid/view/MotionEvent;") &&
                    method.callsEdgeSpeedupAbility()
            }.toList()
            assertEquals("${apk.name}: touch listeners ${touches.map { it.definingClass }}", 1, touches.size)
            assertTrue("${apk.name}: the touch listener is an instance method", touches.single().accessFlags and 0x8 == 0)
        }
    }

    @Test
    fun `each declared build has what locking a slid speed reads and writes (#248)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (press, release) = gestureMethods(app, apk)
            // The press keeps the speed past its guard, so the extension has heard of the hold by
            // then, and that field is what the release goes back to.
            val kept = press.holdSpeedKept()
            assertTrue("${apk.name}: kept at ${kept.index}", kept.index >= press.holdGuardEnd("press"))
            assertEquals("${apk.name}: the kept speed's class", component, kept.field.definingClass)
            assertTrue(
                "${apk.name}: the release reads ${kept.field.name}",
                release.implementation!!.instructions.any {
                    it.opcode == Opcode.IGET && it.getReference<FieldReference>()?.name == kept.field.name
                },
            )
            // The flags the release compares are the ones the press sets, on a public class, behind
            // a public getter on the component, or the extension could not reach them.
            val state = release.holdLockState()
            val stateClass = app.getValue(state.first.definingClass)
            assertTrue("${apk.name}: ${stateClass.type} is public", stateClass.accessFlags and 0x1 != 0)
            assertTrue(
                "${apk.name}: ${state.getter.name} is public",
                app.getValue(component).methods.single {
                    it.name == state.getter.name && it.parameterTypes.isEmpty() && it.returnType == stateClass.type
                }.accessFlags and 0x1 != 0,
            )
            listOf(state.first, state.second).forEach { flag ->
                assertTrue(
                    "${apk.name}: the press writes ${flag.name}",
                    press.implementation!!.instructions.any {
                        it.opcode == Opcode.IPUT_BOOLEAN && it.getReference<FieldReference>() == flag
                    },
                )
            }
        }
    }

    @Test
    fun `each declared build's press keeps the speed the extension says the video plays at (#485)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (press, _) = gestureMethods(app, apk)
            val stock = press.holdSpeedKept()
            val patched = MutableMethod(press)
            patched.routeKeptSpeedThroughPlayingSpeed()

            val code = patched.implementation!!.instructions.toList()
            val kept = patched.holdSpeedKept()
            assertEquals("${apk.name}: the same field is kept", stock.field.toString(), kept.field.toString())
            val call = code[kept.index - 2]
            val move = code[kept.index - 1]
            assertEquals("${apk.name}: ${call.opcode} before the kept write", Opcode.INVOKE_STATIC_RANGE, call.opcode)
            assertEquals(
                "Lapp/morphe/extension/tiktok/speed/PlaybackSpeedPatch;->holdKeptSpeed(F)F",
                (call as ReferenceInstruction).reference.toString(),
            )
            assertEquals("${apk.name}: the call reads the kept register", kept.register, (call as RegisterRangeInstruction).startRegister)
            assertEquals(1, call.registerCount)
            assertEquals("${apk.name}: ${move.opcode} into the kept register", Opcode.MOVE_RESULT, move.opcode)
            assertEquals(kept.register, (move as OneRegisterInstruction).registerA)
            // Nothing branches onto the write past the call, so every way into it keeps the answer.
            assertTrue(
                "${apk.name}: a label sits on the kept write",
                (code[kept.index] as BuilderInstruction).location.labels.isEmpty(),
            )
            assertEquals("${apk.name}: only the call and its result went in", press.implementation!!.instructions.count() + 2, code.size)
        }
    }

    @Test
    fun `each declared build shows its speed messages through one call (#248)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (_, release) = gestureMethods(app, apk)
            val holdShows = release.holdToastShows { reference ->
                reference.parameterTypes == listOf("I") && reference.returnType == "V" &&
                    app[reference.definingClass]?.methods?.any { method ->
                        method.name == reference.name && method.parameterTypes == listOf("I") &&
                            method.implementation?.instructions?.any(::isGetString) == true
                    } == true
            }.map { release.at(it).getReference<MethodReference>()!! }
            assertEquals("${apk.name}: the hold's messages", 3, holdShows.size)

            val basePackage = "Lcom/ss/android/ugc/aweme/share/base/model/BaseSharePackage;"
            val menuClass = app.values.single { classDef ->
                classDef.methods.any { it.parameterTypes == listOf(basePackage) && "is_highlight_fast_speed" in strings(it) }
            }
            val handler = menuClass.methods.single { method ->
                method.parameterTypes == listOf("Landroid/view/View;", basePackage) && method.returnType == "V" &&
                    method.implementation?.instructions?.count { it.opcode == Opcode.APUT_OBJECT } == 1
            }
            val shows = holdShows + handler.at(handler.menuToastShow()).getReference<MethodReference>()!!
            val show = shows.distinctBy { it.toString() }.single()
            assertTrue("${apk.name}: ${show.definingClass} is public", app.getValue(show.definingClass).accessFlags and 0x1 != 0)
            assertTrue(
                "${apk.name}: ${show.name} is public",
                app.getValue(show.definingClass).methods.single {
                    it.name == show.name && it.parameterTypes.isEmpty()
                }.accessFlags and 0x1 != 0,
            )
        }
    }

    @Test
    fun `each declared build carries the pull-down lock's sites (#248)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (_, release) = gestureMethods(app, apk)
            // One instance (Z)V on the component names the pull: the slide freezes while it's armed.
            val pulls = app.getValue(component).methods.filter { method ->
                method.returnType == "V" && method.parameterTypes == listOf("Z") && "pull_down" in strings(method)
            }
            assertEquals("${apk.name}: pull-down signals ${pulls.map { it.name }}", 1, pulls.size)
            assertTrue("${apk.name}: the pull-down signal is an instance method", pulls.single().accessFlags and 0x8 == 0)
            // Undoing the lock: one 1x literal reaching the selection boundary, read only as a float.
            val (index, register) = release.unlockSpeedLiteral()
            assertTrue(
                "${apk.name}: the unlock literal at $index reaches the selection boundary",
                release.literalReads(index).any { read ->
                    release.at(read).getReference<MethodReference>()?.parameterTypes ==
                        listOf("F", aweme, "Ljava/lang/String;", "Ljava/lang/String;")
                },
            )
            release.literalReads(index).forEach { read ->
                assertTrue("${apk.name}: the unlock literal is read as a float at $read", release.readsRegisterAsFloat(read, register))
            }
            // The lock banner's show method keeps `this` in p0 to every return, where it gets hidden.
            val (_, _, lockShow) = banners(app)
            val code = lockShow.implementation!!
            val self = code.registerCount - lockShow.parameterTypes.size - 1
            assertTrue("${apk.name}: the show method takes no wide parameter", lockShow.parameterTypes.none { it == "J" || it == "D" })
            val writes = code.instructions.withIndex().filter { (_, instruction) ->
                instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == self
            }.map { it.index }
            assertEquals("${apk.name}: writes to p0 in the lock banner's show method", emptyList<Int>(), writes)
            assertTrue("${apk.name}: the show method returns", code.instructions.any { it.opcode == Opcode.RETURN_VOID })
        }
    }

    @Test
    fun `each declared build's pull-down lock state can follow a sideways slide (#248)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val owner = app.getValue(component)
            val signal = owner.methods.single { method ->
                method.returnType == "V" && method.parameterTypes == listOf("Z") && "pull_down" in strings(method)
            }
            // The state the patch hooks and the extension calls is public, posts the signal, and
            // names its flag once, in the branch that picks arm or let go.
            val state = owner.holdPullState(signal)
            val instructions = state.implementation!!.instructions.toList()
            val flag = state.implementation!!.registerCount - 1
            val uses = instructions.filter { it.namesRegister(flag) }
            assertEquals("${apk.name}: uses of the flag", listOf(Opcode.IF_EQZ), uses.map { it.opcode })
            // A hook goes in at its top, so nothing may branch there.
            var address = 0
            val targets = mutableSetOf<Int>()
            instructions.forEach { instruction ->
                if (instruction is OffsetInstruction) targets += address + instruction.codeOffset
                address += instruction.codeUnits
            }
            assertTrue("${apk.name}: a branch lands on the state's first instruction", 0 !in targets)
            // TikTok's own trigger, the finger's depth, reaches it through the ability from the
            // touch listener, once to arm and once to let go, so the hook overrules both.
            val touch = app.values.asSequence().flatMap { it.methods.asSequence() }.single { method ->
                method.name == "onTouch" && method.returnType == "Z" &&
                    method.parameterTypes == listOf("Landroid/view/View;", "Landroid/view/MotionEvent;") &&
                    method.callsEdgeSpeedupAbility()
            }
            val calls = touch.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }.filter {
                it.definingClass.endsWith(EDGE_SPEEDUP_ABILITY) && it.name == state.name && it.parameterTypes == listOf("Z")
            }
            assertEquals("${apk.name}: the touch listener's calls to ${state.name}", 2, calls.size)
            // What it writes is what the release reads to lock or unlock.
            val (_, release) = gestureMethods(app, apk)
            val lock = release.holdLockState()
            val written = instructions.filter { it.opcode == Opcode.IPUT_BOOLEAN }
                .mapNotNull { it.getReference<FieldReference>() }.filter { it.definingClass == lock.first.definingClass }
                .map { it.name }.toSet()
            assertTrue(
                "${apk.name}: the state writes ${written}, the release reads ${lock.first.name} and ${lock.second.name}",
                lock.first.name in written || lock.second.name in written,
            )
        }
    }

    /**
     * #587: the lock prompt's pill takes its color from two `(Z)I` pickers sharing one theme
     * lookup, the one the show method colors it from and its twin for the state after it, which
     * TikTok fades between. Every color either gives goes through the extension, and the show
     * ends in the extension at every return.
     */
    @Test
    fun `each declared build's lock prompt colors its pill from pickers the extension answers (#587)`() {
        Fixtures.forEachDeclared { apk ->
            val app = load(apk)
            val (_, lockBanner, lockShow) = banners(app)
            val pickers = lockPromptFillPickers(lockShow, lockBanner.methods)
            assertEquals("${apk.name}: lock prompt fill pickers ${pickers.map { it.name }}", 2, pickers.size)
            val showCalls = lockShow.implementation!!.instructions.mapNotNull { it.getReference<MethodReference>()?.name }
            assertTrue("${apk.name}: the show method colors the pill from a picker", pickers.any { it.name in showCalls })

            pickers.forEach { picker ->
                val stock = picker.implementation!!.instructions.count { it.opcode == Opcode.RETURN }
                val patched = MutableMethod(picker)
                patched.routeLockPromptFill()
                val code = patched.implementation!!.instructions.toList()
                val returns = code.withIndex().filter { it.value.opcode == Opcode.RETURN }
                assertEquals("${apk.name}: ${picker.name}'s returns", stock, returns.size)
                returns.forEach { (index, ret) ->
                    val register = (ret as OneRegisterInstruction).registerA
                    val call = code[index - 2]
                    val move = code[index - 1]
                    assertEquals("${apk.name}: ${picker.name} at $index", Opcode.INVOKE_STATIC_RANGE, call.opcode)
                    assertEquals(
                        "Lapp/morphe/extension/tiktok/speed/PlaybackSpeedPatch;->holdLockPromptColor(I)I",
                        (call as ReferenceInstruction).reference.toString(),
                    )
                    assertEquals("${apk.name}: the call reads the returned color", register, (call as RegisterRangeInstruction).startRegister)
                    assertEquals(1, call.registerCount)
                    assertEquals(Opcode.MOVE_RESULT, move.opcode)
                    assertEquals(register, (move as OneRegisterInstruction).registerA)
                    assertTrue(
                        "${apk.name}: a branch lands on ${picker.name}'s return past the call",
                        (code[index] as BuilderInstruction).location.labels.isEmpty(),
                    )
                }
            }

            val show = MutableMethod(lockShow)
            show.endHoldLockBannerShowInExtension()
            val code = show.implementation!!.instructions.toList()
            val self = show.implementation!!.registerCount - lockShow.parameterTypes.size - 1
            val ends = code.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }
            assertTrue("${apk.name}: the show method returns", ends.isNotEmpty())
            ends.forEach { (index, _) ->
                val call = code[index - 1]
                assertEquals(
                    "Lapp/morphe/extension/tiktok/speed/PlaybackSpeedPatch;->holdLockBanner(Landroid/view/View;)V",
                    (call as ReferenceInstruction).reference.toString(),
                )
                assertEquals("${apk.name}: the banner is the show method's this", self, (call as RegisterRangeInstruction).startRegister)
            }
        }
    }

    /** The receiver of the press method's event, the lock banner class and its show method. */
    private fun banners(app: Map<String, ClassDef>): Triple<Method, ClassDef, Method> {
        // Lazily: every method of every class in one list does not fit the test's heap.
        val receivers = app.values.asSequence().flatMap { it.methods.asSequence() }.filter { method ->
            method.returnType == "V" && strings(method).containsAll(HOLD_BANNER_RECEIVER_STRINGS)
        }.toList()
        assertEquals("banner receivers: ${receivers.map { it.definingClass + "->" + it.name }}", 1, receivers.size)
        val lockCalls = receivers.single().implementation!!.instructions.mapNotNull { instruction ->
            instruction.getReference<MethodReference>()?.takeIf {
                instruction.opcode == Opcode.INVOKE_INTERFACE && it.parameterTypes == listOf("F", "Z") && it.returnType == "V"
            }
        }.distinctBy(MethodReference::toString)
        assertEquals("lock banner calls: $lockCalls", 1, lockCalls.size)
        val lockInterface = lockCalls.single()
        val lockBanners = app.values.filter { lockInterface.definingClass in it.interfaces }
        assertEquals("lock banner implementations", 1, lockBanners.size)
        val lockShow = lockBanners.single().methods.single {
            it.name == lockInterface.name && it.parameterTypes == listOf("F", "Z")
        }
        return Triple(receivers.single(), lockBanners.single(), lockShow)
    }

    @Test
    fun `every retained fixture has the gesture's literals read only as floats`() {
        val apks = Fixtures.apks()
        assertTrue("fixtures: ${apks.map { it.name }}", apks.containsAll(Fixtures.declared()))
        apks.forEach { apk ->
            val (press, release) = gestureMethods(load(apk), apk)
            assertTrue("${apk.name}: press has a 2x literal", floatLiterals(press).isNotEmpty())
            assertTrue("${apk.name}: release has a 2x literal", floatLiterals(release).isNotEmpty())
        }
    }

    private fun load(apk: File): Map<String, ClassDef> {
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        val classes = HashMap<String, ClassDef>()
        container.dexEntryNames.forEach { entry ->
            container.getEntry(entry)!!.dexFile.classes.forEach { classes.putIfAbsent(it.type, it) }
        }
        return classes
    }

    private fun gestureMethods(app: Map<String, ClassDef>, apk: File): Pair<Method, Method> {
        val classDef = app[component] ?: error("${apk.name}: no $component")
        val presses = classDef.methods.filter { method ->
            method.returnType == "V" && method.parameterTypes == listOf("F", "F") &&
                strings(method).containsAll(EDGE_SPEEDUP_PRESS_STRINGS)
        }
        val releases = classDef.methods.filter { method ->
            method.returnType == "V" && method.parameterTypes == listOf("Z") &&
                strings(method).containsAll(EDGE_SPEEDUP_RELEASE_STRINGS)
        }
        assertEquals("${apk.name}: press methods ${presses.map { it.name }}", 1, presses.size)
        assertEquals("${apk.name}: release methods ${releases.map { it.name }}", 1, releases.size)
        return presses.single() to releases.single()
    }

    private fun strings(method: Method): Set<String> =
        method.implementation?.instructions?.mapNotNull { instruction ->
            ((instruction as? ReferenceInstruction)?.reference as? StringReference)?.string
        }?.toSet().orEmpty()

    /** The 2.0f literals, each only ever read as a float: what the patch requires of each. */
    private fun floatLiterals(method: Method): List<Pair<Int, Int>> {
        val literals = method.implementation!!.instructions.withIndex().filter { (_, instruction) ->
            instruction.opcode == Opcode.CONST_HIGH16 &&
                (instruction as NarrowLiteralInstruction).narrowLiteral == 2.0f.toRawBits()
        }.map { (index, instruction) -> index to (instruction as OneRegisterInstruction).registerA }
        literals.forEach { (index, register) ->
            val reads = method.literalReads(index)
            assertTrue("${method.name}: the literal at $index is never read", reads.isNotEmpty())
            reads.forEach { read ->
                assertTrue(
                    "${method.name}: the literal at $index is read as something else at $read: ${method.at(read).describe()}",
                    method.readsRegisterAsFloat(read, register),
                )
            }
        }
        return literals
    }

    private fun Method.at(index: Int): Instruction = implementation!!.instructions.elementAt(index)

    private fun Instruction.describe(): String =
        opcode.name + ((this as? ReferenceInstruction)?.reference?.let { " $it" } ?: "")
}
