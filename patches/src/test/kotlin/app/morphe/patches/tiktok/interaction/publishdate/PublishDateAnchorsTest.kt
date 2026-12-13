package app.morphe.patches.tiktok.interaction.publishdate

import app.morphe.Fixtures
import app.morphe.takes
import app.morphe.patcher.util.getReference
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where Show the time to the second rewrites the creator's row, held to every declared build.
 *
 * <p>VideoAuthorInfoVM.paramSync2StateAccept turns the item's createTime into milliseconds and
 * hands it to one of nine date formatters, and they meet at one empty check. The hook goes past
 * that check's `if-nez` with the text in v0 and the check's false in v1, which holds the video the
 * hook asks the VideoItemParams parameter (v21 on 47.9.3, of 22 registers) for. 47.9.3 reads the
 * time a second time into v0 and v1, over the item in v1. The text is read right after the hook,
 * by the row text's append.
 */
class PublishDateAnchorsTest {
    @Test
    fun `the author row post time site resolves on every declared build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val taken = container.dexEntryNames.asSequence()
                .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
                .filter { it.type == "Lcom/ss/android/ugc/aweme/feed/assem/videoauthorinfo/VideoAuthorInfoVM;" }
                .flatMap { cls -> cls.methods.asSequence().filter { VideoAuthorInfoStateFingerprint.takes(it, cls) } }
                .toList()
            assertEquals("$version: paramSync2StateAccept", 1, taken.size)
            val method = taken.single()

            val site = runCatching { method.postTimeSite() }.getOrElse { throw AssertionError("$version: ${it.message}", it) }
            assertEquals("$version: date formatters, text, scratch and VideoItemParams registers",
                listOf(9, 0, 1, 21), listOf(site.formatters, site.textRegister, site.scratchRegister, site.paramsRegister))

            val instructions = method.implementation!!.instructions.toList()
            assertEquals("$version: the hook follows the empty check", Opcode.IF_NEZ, instructions[site.insertAt - 1].opcode)
            val read = instructions.indexOfLast { instruction ->
                instruction.opcode == Opcode.INVOKE_VIRTUAL &&
                    instruction.getReference<MethodReference>()?.name == "getCreateTime"
            }
            assertTrue("$version: the item's createTime isn't read before the hook", read in 0 until site.insertAt)
            val next = (site.insertAt until minOf(site.insertAt + 5, instructions.size)).firstOrNull { index ->
                instructions[index].opcode.name.startsWith("invoke") &&
                    site.textRegister in instructions[index].namedRegisters()
            }
            assertNotNull("$version: nothing puts the post time text on the row after the hook", next)
        }
    }

    @Test
    fun `the row's own date writer resolves to TikTok's relative date text on every declared build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = container.dexEntryNames.asSequence()
                .flatMap { container.getEntry(it)!!.dexFile.classes.asSequence() }
                .associateBy { it.type }
            val row = classes.getValue("Lcom/ss/android/ugc/aweme/feed/assem/videoauthorinfo/VideoAuthorInfoVM;")
            val method = row.methods.single { VideoAuthorInfoStateFingerprint.takes(it, row) }

            val writer = runCatching { method.tikTokDateWriter() }.getOrElse { throw AssertionError("$version: ${it.message}", it) }
            val body = classes.getValue(writer.definingClass).methods.single {
                it.name == writer.name && it.parameterTypes.map(CharSequence::toString) == listOf("J", "Landroid/content/Context;")
            }
            assertTrue("$version: ${writer.definingClass}->${writer.name} is static", AccessFlags.STATIC.isSet(body.accessFlags))
            val instructions = body.implementation!!.instructions.toList()
            // It counts minutes and days, and writes its words through the app's strings.
            val literals = instructions.mapNotNull { (it as? WideLiteralInstruction)?.wideLiteral }.toSet()
            assertTrue("$version: a minute in milliseconds", 60_000L in literals)
            assertTrue("$version: a day in milliseconds", 86_400_000L in literals)
            assertTrue("$version: reads the app's strings", instructions.any { instruction ->
                instruction.getReference<MethodReference>()?.let { it.definingClass == "Landroid/content/Context;" && it.name == "getString" } == true
            })
        }
    }
}
