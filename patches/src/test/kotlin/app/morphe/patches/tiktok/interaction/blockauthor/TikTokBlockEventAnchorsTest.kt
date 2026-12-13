/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.blockauthor

import app.morphe.Fixtures
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.AnnotationVisibility
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private const val COMPONENT = "Lcom/ss/android/ugc/aweme/feed/component/BlockAuthorComponent;"
private const val USER = "Lcom/ss/android/ugc/aweme/profile/model/User;"
private val HANDLERS = listOf("onBlockUserEvent", "onUnBlockUserEvent")

/**
 * After a block TikTok confirmed, the extension's TikTokBlockEvent posts TikTok's own block event,
 * and its unblock event after an Undo, so the feed clears the account's other videos the way
 * TikTok's own block does (#449). The event classes are obfuscated, so the extension reads each
 * off the feed block component's handler by reflection. This holds every declared build to what
 * that reflection needs.
 */
class TikTokBlockEventAnchorsTest {
    @Test
    fun `each handler names one event the extension can build and post`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val component = classes(apk, setOf(COMPONENT))[COMPONENT] ?: error("$version: no BlockAuthorComponent")
            val events = HANDLERS.associateWith { handler ->
                val takes = component.methods.filter { it.name == handler && it.parameterTypes.size == 1 }
                assertEquals("$version: $handler(event) methods", 1, takes.size)
                assertTrue(
                    "$version: $handler is no longer a bus subscriber (no runtime annotation with a threadMode)",
                    takes.single().annotations.any { annotation ->
                        annotation.visibility == AnnotationVisibility.RUNTIME &&
                            annotation.elements.any { it.name == "threadMode" }
                    },
                )
                takes.single().parameterTypes.single().toString()
            }
            val found = classes(apk, events.values.toSet())
            for ((handler, type) in events) {
                val event = found[type] ?: error("$version: $handler takes $type, which isn't in the APK")
                assertEquals("$version: $type inherits fields from ${event.superclass}", "Ljava/lang/Object;", event.superclass)
                assertTrue("$version: $type has no public no-argument constructor", event.methods.any { it.isPublicNoArgs("<init>") })
                val accounts = event.fields.filter {
                    it.type == USER && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                        !AccessFlags.STATIC.isSet(it.accessFlags) && !AccessFlags.FINAL.isSet(it.accessFlags)
                }
                assertEquals("$version: $type's writable public account fields", 1, accounts.size)
                assertTrue(
                    "$version: $type has no public post()",
                    event.methods.any { it.isPublicNoArgs("post") && !AccessFlags.STATIC.isSet(it.accessFlags) },
                )
            }
        }
    }

    @Test
    fun `the account model takes the ids, the name and the blocked flag`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val user = classes(apk, setOf(USER))[USER] ?: error("$version: no User")
            assertTrue("$version: User has no public no-argument constructor", user.methods.any { it.isPublicNoArgs("<init>") })
            val setters = mapOf(
                "setUid" to "Ljava/lang/String;",
                "setSecUid" to "Ljava/lang/String;",
                "setNickname" to "Ljava/lang/String;",
                "setBlock" to "Z",
            )
            for ((name, parameter) in setters) {
                val matches = user.methods.filter {
                    it.name == name && it.returnType == "V" && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                        !AccessFlags.STATIC.isSet(it.accessFlags) &&
                        it.parameterTypes.map(CharSequence::toString) == listOf(parameter)
                }
                assertEquals("$version: User.$name($parameter)V", 1, matches.size)
            }
        }
    }

    private fun Method.isPublicNoArgs(wanted: String) =
        name == wanted && parameterTypes.isEmpty() && AccessFlags.PUBLIC.isSet(accessFlags)

    private fun classes(apk: File, wanted: Set<String>): Map<String, ClassDef> {
        val found = HashMap<String, ClassDef>()
        val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
        for (entry in container.dexEntryNames) {
            for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                if (classDef.type in wanted) found.putIfAbsent(classDef.type, classDef)
            }
            if (found.size == wanted.size) break
        }
        return found
    }
}
