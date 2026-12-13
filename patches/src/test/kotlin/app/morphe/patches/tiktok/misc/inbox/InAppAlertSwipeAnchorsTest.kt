/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.Fixtures
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ALERT_INTERCEPT_GUARD = 6
private const val ALERT_TOUCH_HOOK = 12

/**
 * Swipe alerts away sideways (#577), held to each declared build: the in-app alert banner's frame
 * kept its name and both touch methods, and its swipe up dismisses through one listener read off
 * the frame, which the sideways swipe calls the same way.
 */
class InAppAlertSwipeAnchorsTest {
    @Test
    fun `each declared build has the banner frame, both touch methods and one swipe-up dismiss`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val (layout, intercept, touch) = alertMethods(apk)
            assertEquals("$version: the frame is a view", false, AccessFlags.INTERFACE.isSet(layout.accessFlags))
            val dismiss = alertDismissOf(touch)
            assertNotNull("$version: onTouchEvent has no one listener dismiss", dismiss)
            assertEquals("$version: the listener's type is the called interface", dismiss!!.call.definingClass, dismiss.field.type)
            // The read sits just before its null test and the call, the swipe up's own order.
            val code = touch.implementation!!.instructions.toList()
            val read = code.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.getReference<FieldReference>()?.name == dismiss.field.name }
            val call = code.indexOfFirst { it.opcode == Opcode.INVOKE_INTERFACE && it.getReference<MethodReference>()?.name == dismiss.call.name }
            assertTrue("$version: read $read, call $call", read in 0 until call && call - read <= 3)
            val classes = alertClasses(apk, setOf(dismiss.call.definingClass))
            val listener = classes[dismiss.call.definingClass]
            assertNotNull("$version: the listener interface is gone", listener)
            assertTrue("$version: the listener is an interface", AccessFlags.INTERFACE.isSet(listener!!.accessFlags))
            assertTrue("$version: the interface declares the dismiss",
                listener.methods.any { it.name == dismiss.call.name && it.returnType == "V" && it.parameterTypes.isEmpty() })
            // Nothing in the stock bodies branches back onto their first instruction, where the hooks go.
            for (method in listOf(intercept, touch)) {
                var address = 0
                for (instruction in method.implementation!!.instructions) {
                    if (instruction is OffsetInstruction) {
                        assertTrue("$version: ${method.name} branches onto its start", address + instruction.codeOffset != 0)
                    }
                    address += instruction.codeUnits
                }
            }
        }
    }

    @Test
    fun `the intercept asks the extension first and the touch method dismisses through TikTok's listener`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val (_, interceptStock, touchStock) = alertMethods(apk)
            val intercept = MutableMethod(interceptStock)
            val touch = MutableMethod(touchStock)
            val dismiss = alertDismissOf(touchStock)!!
            resolveAlertSwipe("Notification controls", intercept, touch)

            val i = intercept.implementation!!.instructions.toList()
            assertEquals(Opcode.INVOKE_STATIC_RANGE, i[0].opcode)
            assertEquals("$IN_APP_ALERT_SWIPE->intercept(Landroid/view/View;Landroid/view/MotionEvent;)Z", i[0].reference())
            assertEquals("$version: the intercept passes this and the event", this0(interceptStock), (i[0] as RegisterRangeInstruction).startRegister)
            assertEquals(2, (i[0] as RegisterRangeInstruction).registerCount)
            assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN, Opcode.NOP),
                i.subList(1, ALERT_INTERCEPT_GUARD).map { it.opcode })
            assertEquals(ALERT_INTERCEPT_GUARD - 1, (i[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals("$version: a taken drag answers true", 1, (i[3] as NarrowLiteralInstruction).narrowLiteral)
            assertStockKept(interceptStock, i.drop(ALERT_INTERCEPT_GUARD))

            val t = touch.implementation!!.instructions.toList()
            assertEquals(
                listOf(
                    Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.IF_NE,
                    Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.INVOKE_INTERFACE,
                    Opcode.CONST_4, Opcode.RETURN, Opcode.NOP,
                ),
                t.subList(0, ALERT_TOUCH_HOOK).map { it.opcode },
            )
            assertEquals("$IN_APP_ALERT_SWIPE->touch(Landroid/view/View;Landroid/view/MotionEvent;)I", t[0].reference())
            assertEquals(this0(touchStock), (t[0] as RegisterRangeInstruction).startRegister)
            assertEquals(2, (t[0] as RegisterRangeInstruction).registerCount)
            val result = (t[1] as OneRegisterInstruction).registerA
            // 0 runs TikTok's own code, 2 dismisses, anything else is used up.
            assertEquals(result, (t[2] as OneRegisterInstruction).registerA)
            assertEquals("$version: 0 goes through", 11, (t[2] as BuilderOffsetInstruction).target.location.index)
            assertEquals("$version: the dismiss answer", 2, (t[3] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals("$version: not 2 is used up", 9, (t[4] as BuilderOffsetInstruction).target.location.index)
            assertEquals(this0(touchStock), (t[5] as TwoRegisterInstruction).registerB)
            val held = (t[5] as OneRegisterInstruction).registerA
            assertEquals(held, (t[6] as TwoRegisterInstruction).registerB)
            assertEquals(dismiss.field.toString(), t[6].getReference<FieldReference>().toString())
            val listener = (t[6] as OneRegisterInstruction).registerA
            assertEquals(listener, (t[7] as OneRegisterInstruction).registerA)
            assertEquals("$version: no listener is used up", 9, (t[7] as BuilderOffsetInstruction).target.location.index)
            assertEquals("${dismiss.call.definingClass}->${dismiss.call.name}()V", t[8].reference())
            assertEquals("$version: a used-up event answers true", 1, (t[9] as NarrowLiteralInstruction).narrowLiteral)
            assertEquals((t[9] as OneRegisterInstruction).registerA, (t[10] as OneRegisterInstruction).registerA)
            assertStockKept(touchStock, t.drop(ALERT_TOUCH_HOOK))
            // v0 holds the answer, then the listener: every path's types have to agree with ART.
            assertEquals("$version", emptyList<app.morphe.BridgeTypeFlow.Problem>(), app.morphe.BridgeTypeFlow.check(touch))
            assertEquals("$version", emptyList<app.morphe.BridgeTypeFlow.Problem>(), app.morphe.BridgeTypeFlow.check(intercept))
        }
    }

    @Test
    fun `an onTouchEvent with no one listener dismiss stops the patch before either method changes`() {
        val stock = touchWith(listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 0), ImmutableInstruction11x(Opcode.RETURN, 0)))
        val intercept = MutableMethod(touchWith(listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), "onInterceptTouchEvent"))
        val before = intercept.implementation!!.instructions.map { it.opcode }
        assertEquals(null, alertDismissOf(stock))
        assertThrows(PatchException::class.java) {
            resolveAlertSwipe("Notification controls", intercept, MutableMethod(stock))
        }
        assertEquals(before, intercept.implementation!!.instructions.map { it.opcode })
    }

    private fun touchWith(code: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>, name: String = "onTouchEvent") =
        ImmutableMethod(
            IN_APP_ALERT_LAYOUT, name, listOf(ImmutableMethodParameter("Landroid/view/MotionEvent;", null, null)), "Z",
            AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, null, null,
            ImmutableMethodImplementation(4, code, null, null),
        )

    private fun com.android.tools.smali.dexlib2.iface.instruction.Instruction.reference(): String =
        getReference<MethodReference>()!!.let { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }

    /** `this` in an instance method with one MotionEvent parameter. */
    private fun this0(method: Method) = method.implementation!!.registerCount - 2

    private fun assertStockKept(stock: Method, after: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>) {
        fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode
        assertEquals(
            stock.implementation!!.instructions.map { kind(it.opcode) }.filter { it != Opcode.NOP },
            after.map { kind(it.opcode) }.filter { it != Opcode.NOP },
        )
    }

    private data class AlertMethods(val layout: ClassDef, val intercept: Method, val touch: Method)

    /** The banner frame and its two touch methods, each taken by its fingerprint exactly once. */
    private fun alertMethods(apk: File): AlertMethods {
        val version = Fixtures.versionOf(apk)
        val layout = alertClasses(apk, setOf(IN_APP_ALERT_LAYOUT))[IN_APP_ALERT_LAYOUT]
        assertNotNull("$version: $IN_APP_ALERT_LAYOUT is gone", layout)
        val intercept = layout!!.methods.filter { InAppAlertInterceptFingerprint.takes(it, layout) }
        val touch = layout.methods.filter { InAppAlertTouchFingerprint.takes(it, layout) }
        assertEquals("$version: onInterceptTouchEvent", 1, intercept.size)
        assertEquals("$version: onTouchEvent", 1, touch.size)
        return AlertMethods(layout, intercept.single(), touch.single())
    }

    private fun alertClasses(apk: File, types: Set<String>): Map<String, ClassDef> {
        val found = mutableMapOf<String, ClassDef>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                if (classDef.type in types) found[classDef.type] = classDef
            }
        }
        return found
    }
}
