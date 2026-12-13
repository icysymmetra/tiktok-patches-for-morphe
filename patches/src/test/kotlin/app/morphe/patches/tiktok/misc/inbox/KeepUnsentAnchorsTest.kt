/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.Fixtures
import app.morphe.classesOf
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val RECALL_PARAMETERS = listOf(
    "Ljava/lang/String;",
    "Ljava/lang/String;",
    "Lcom/bytedance/im/core/proto/MessageBody;",
    "I",
)

/**
 * Keep unsent messages puts its question in front of the one method on TikTok's recall updater
 * that applies a recall, and has it hand back the updater's own "applied" result when the answer
 * is yes. It also takes hold of the updater when TikTok makes it, so a later clear has one to
 * hand the recalls back to, and rewrites the content getter of TikTok's message so a kept
 * message can say it was unsent. The method, the constructor and the result types are obfuscated,
 * so each is found by what it does. All of them are held to each declared build here, where a
 * rename would otherwise only show on a phone as an unsent message that disappears anyway.
 */
class KeepUnsentAnchorsTest {
    @Test
    fun `one method applies a recall and the result it hands back is found on each build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val matches = ArrayList<Pair<ClassDef, Method>>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        // The parameters are checked first, so the strings are only read on a few.
                        if (method.parameterTypes == RECALL_PARAMETERS && RecallApplyFingerprint.takes(method, classDef)) {
                            matches.add(classDef to method)
                        }
                    }
                }
            }
            assertEquals("$version: recall methods matched", 1, matches.size)

            val (owner, method) = matches.single()
            val applied = appliedResultTypeIn(method)
            val result = container.dexEntryNames.firstNotNullOfOrNull { entry ->
                container.getEntry(entry)!!.dexFile.classes.firstOrNull { it.type == applied }
            } ?: error("$version: the applied result $applied is not in the APK")
            assertTrue("$version: ${result.type} has no constructor taking an Integer", result.methods.any {
                it.name == "<init>" && it.parameterTypes == listOf("Ljava/lang/Integer;")
            })
            assertTrue("$version: the recall method is no longer on a class of its own: ${owner.type}", owner.type != applied)

            // A clear hands the recalls back to the updater TikTok made, so it must be made by one constructor
            // that begins with its super call, where the patch takes hold of it.
            val constructors = owner.methods.filter { it.name == "<init>" && it.implementation != null }
            assertEquals("$version: constructors on the updater", 1, constructors.size)
            val first = constructors.single().implementation!!.instructions.first()
            assertEquals("$version: the updater's constructor starts with its super call",
                Opcode.INVOKE_DIRECT, first.opcode)
            assertEquals("<init>", first.getReference<MethodReference>()?.name)
        }
    }

    @Test
    fun `the ext update and the refresh save an unsend can come through are each found once`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val extUpdates = ArrayList<Pair<ClassDef, Method>>()
            val refreshSaves = ArrayList<Pair<ClassDef, Method>>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        val parameters = method.parameterTypes.map { it.toString() }
                        if (parameters.size == 4 && parameters[3] == "Lcom/bytedance/im/core/proto/MessageBody;" &&
                            MessageExtUpdateFingerprint.takes(method, classDef)
                        ) extUpdates.add(classDef to method)
                        if (method.name == "onSuccess" && RefreshedMessageSaveFingerprint.takes(method, classDef)) {
                            refreshSaves.add(classDef to method)
                        }
                    }
                }
            }
            assertEquals("$version: ext update methods matched", 1, extUpdates.size)
            assertEquals("$version: refresh saves matched", 1, refreshSaves.size)

            // The ext update is handed the stored message second: the type the keep step reads its ext and sender from.
            val (_, extUpdate) = extUpdates.single()

            // An instance method taking (Map, message, long, MessageBody): this is p0, the long fills p3 and p4,
            // so the body is p5. Handing the long's upper half over as the body made ART reject the whole class.
            assertTrue("$version: the ext update became static", !AccessFlags.STATIC.isSet(extUpdate.accessFlags))
            assertEquals("$version: ext update parameters", "J", extUpdate.parameterTypes[2].toString())
            assertEquals("$version: ext update argument registers", Triple("p1", "p2", "p5"), extUpdateArguments(extUpdate))
            val message = extUpdate.parameterTypes[1].toString()
            val messageClass = container.dexEntryNames.firstNotNullOfOrNull { entry ->
                container.getEntry(entry)!!.dexFile.classes.firstOrNull { it.type == message }
            } ?: error("$version: the stored message type $message is not in the APK")
            for (getter in listOf("getExt", "getSender", "getMsgId", "getMsgType", "isRecalled")) {
                assertTrue("$version: $message has no $getter", messageClass.methods.any { it.name == getter && it.parameterTypes.isEmpty() })
            }

            // The refresh save holds the stored message in a field of that same type, which the keep step hands back.
            val (callback, _) = refreshSaves.single()
            assertTrue("$version: ${callback.type} holds no $message", callback.fields.any { it.type == message })
        }
    }

    @Test
    fun `the converter a message that arrives unsent is built in is found once on each build`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val converters = ArrayList<Method>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        val parameters = method.parameterTypes.map { it.toString() }
                        if (parameters.size == 6 && parameters[3] == "Lcom/bytedance/im/core/proto/MessageBody;" &&
                            ServerMessageConvertFingerprint.takes(method, classDef)
                        ) converters.add(method)
                    }
                }
            }
            assertEquals("$version: message converters matched", 1, converters.size)

            // The patch calls in with the third and fourth parameters as a range, and out with the returned local.
            val converter = converters.single()
            val returns = converter.implementation!!.instructions.filter { it.opcode == Opcode.RETURN_OBJECT }
            assertEquals("$version: returns in the converter", 1, returns.size)
            val register = (returns.single() as OneRegisterInstruction).registerA
            val locals = converter.implementation!!.registerCount - converter.parameterTypes.size
            assertTrue("$version: the converter returns from v$register, not a low local", register <= 15 && register < locals)

            // The keep step reads the message it returns, and writes its extensions back through setExt.
            val message = converter.parameterTypes[2].toString()
            val messageClass = container.dexEntryNames.firstNotNullOfOrNull { entry ->
                container.getEntry(entry)!!.dexFile.classes.firstOrNull { it.type == message }
            } ?: error("$version: the message type $message is not in the APK")
            for (getter in listOf("getExt", "getContent", "getSender", "getMsgId", "getMsgType", "isRecalled")) {
                assertTrue("$version: $message has no $getter", messageClass.methods.any { it.name == getter && it.parameterTypes.isEmpty() })
            }
            assertTrue("$version: $message has no setExt(Map)", messageClass.methods.any {
                it.name == "setExt" && it.parameterTypes.map { type -> type.toString() } == listOf("Ljava/util/Map;")
            })
        }
    }

    @Test
    fun `the message content getter is found once and returns from a local`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val getters = ArrayList<Method>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    // Only the message class has a protobuf copy of its content next to the getter.
                    if (classDef.methods.none { it.name == "getContentPB" }) continue
                    for (method in classDef.methods) {
                        if (MessageContentFingerprint.takes(method, classDef)) getters.add(method)
                    }
                }
            }
            assertEquals("$version: content getters matched", 1, getters.size)

            val body = getters.single().implementation!!
            val returns = body.instructions.filter { it.opcode == Opcode.RETURN_OBJECT }
            assertEquals("$version: returns in the content getter", 1, returns.size)
            val register = (returns.single() as OneRegisterInstruction).registerA
            val locals = body.registerCount - getters.single().parameterTypes.size - 1
            assertTrue("$version: the getter returns from v$register, not one of its $locals locals", register < locals)
        }
    }

    /**
     * A TikTok closed and started again in the background for a DM syncs its chats before the
     * account service says anyone is signed in, so Keep unsent asks the chat service the updater
     * works through, the one the patch takes hold of as it's made, for its uid by name (#596).
     */
    @Test
    fun `the chat service the patch takes hold of says whose chats it syncs`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val classes = classesOf(apk)
            val byType = classes.associateBy { it.type }
            val owner = classes.single { classDef ->
                classDef.methods.any { method ->
                    method.parameterTypes.map { it.toString() } == RECALL_PARAMETERS && RecallApplyFingerprint.takes(method, classDef)
                }
            }
            val core = owner.methods.single { it.name == "<init>" && it.implementation != null }
                .parameterTypes.getOrNull(3)?.toString() ?: error("$version: the updater's constructor has no fourth parameter")

            fun declaresUid(type: String): Boolean {
                val classDef = byType[type] ?: return false
                return classDef.methods.any {
                    it.name == "getUid" && it.returnType == "J" && it.parameterTypes.isEmpty() &&
                        (it.accessFlags and AccessFlags.PUBLIC.value) != 0
                } || classDef.interfaces.any { declaresUid(it) } || classDef.superclass?.let { declaresUid(it) } == true
            }
            assertTrue("$version: the chat service $core has no public getUid()J", declaresUid(core))
        }
    }
}
