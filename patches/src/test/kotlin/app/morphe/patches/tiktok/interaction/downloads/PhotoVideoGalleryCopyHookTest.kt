/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.downloads

import app.morphe.BridgeTypeFlow
import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #605: TikTok's photo post video (Share, Download, Download as video) copies its render to the
 * gallery, which the download path redirect sends to the video folder, then looks for the copy
 * in DCIM/Camera. It found nothing there and said the download failed with the video saved. The
 * folder it looks in goes through the extension, which names the video folder.
 */
class PhotoVideoGalleryCopyHookTest {
    private fun code(method: Method): List<Instruction> = method.implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    @Test
    fun `the gallery copy looks for its copy in the folder the extension names`() {
        Fixtures.forEachDeclared { apk ->
            val container = Fixtures.dexContainer(apk)
            val classes: Map<String, ClassDef> = container.dexEntryNames
                .flatMap { checkNotNull(container.getEntry(it)).dexFile.classes }.associateBy { it.type }
            val found = classes.values.flatMap { owner ->
                owner.methods.filter { PhotoVideoGalleryCopyFingerprint.takes(it, owner) }.map { owner to it }
            }
            val (owner, method) = found.single()
            val stock = code(method)
            val hooked = MutableClass(owner).methods.single {
                it.name == method.name && it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
            }
            val kept = planGalleryFolderLook(hooked)
            val asked = method.implementation!!.instructions.toList()[kept - 1].getReference<MethodReference>()!!
            val folderMethod = classes.getValue(asked.definingClass).methods.single {
                it.name == asked.name && it.parameterTypes.isEmpty() && it.returnType == asked.returnType
            }
            assertTrue(
                "${apk.name}: the folder asked for is TikTok's DCIM/Camera ($asked)",
                code(folderMethod).any { it.getReference<StringReference>()?.string == "/DCIM/Camera/" },
            )
            val folder = (method.implementation!!.instructions.toList()[kept] as OneRegisterInstruction).registerA

            hooked.lookInVideoFolderAt(kept)

            val after = code(hooked)
            assertEquals("${apk.name}: one call and its result added", stock.size + 2, after.size)
            val at = after.indexOfFirst {
                it.opcode == Opcode.INVOKE_STATIC_RANGE && it.getReference<MethodReference>()?.toString() == GALLERY_VIDEO_FOLDER
            }
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[at - 1].opcode)
            val call = after[at] as RegisterRangeInstruction
            assertEquals("TikTok's folder handed over", folder, call.startRegister)
            assertEquals(1, call.registerCount)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, after[at + 1].opcode)
            assertEquals("the answer kept where TikTok kept it", folder, (after[at + 1] as OneRegisterInstruction).registerA)
            val next = after[at + 2]
            assertEquals("${apk.name}: the folder goes straight into the file it looks for", Opcode.INVOKE_DIRECT, next.opcode)
            assertEquals("<init>", next.getReference<MethodReference>()?.name)
            assertEquals(folder, (next as FiveRegisterInstruction).registerD)
            assertEquals(
                "${apk.name}: TikTok's own code",
                stock.map { it.opcode },
                after.filterIndexed { index, _ -> index != at && index != at + 1 }.map { it.opcode },
            )
            val known = BridgeTypeFlow.check(method).map { it.message }.toSet()
            assertEquals("register types", emptyList<String>(), BridgeTypeFlow.check(hooked).map { it.message }.filter { it !in known })
        }
    }
}
