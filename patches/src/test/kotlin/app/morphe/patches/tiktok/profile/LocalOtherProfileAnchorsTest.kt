/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Local edits on other profiles (#549), held to each declared build: the profile avatar's bind
 * and the picture background's bind resolve to one method each, the views they hand on are the
 * View types the extension takes, and the hooks go in at the top where nothing jumps.
 */
class LocalOtherProfileAnchorsTest {
    companion object {
        private val cache = mutableMapOf<String, Map<String, ClassDef>>()
        private const val EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;"
    }

    @Test fun `the avatar bind is one User method that reads one avatar view`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val bind = classes.getValue(PROFILE_AVATAR_ASSEM).headerAvatarBind()
            assertNotNull("$version: no single (User)V bind in ProfileAvatarAssem", bind)
            val field = bind!!.avatarComponentField()
            assertNotNull("$version: the bind reads no single AvatarComponentView", field)
            assertEquals(PROFILE_AVATAR_ASSEM, field!!.definingClass)
            assertTrue("$version: AvatarComponentView is no View", extendsFramework(classes, AVATAR_COMPONENT_VIEW,
                setOf("Landroid/widget/RelativeLayout;", "Landroid/widget/FrameLayout;", "Landroid/widget/LinearLayout;",
                    "Landroid/view/ViewGroup;", "Landroid/view/View;")))
            // The User the hook reads is the bind's own argument: TikTok's real model class.
            assertTrue(classes.containsKey(PROFILE_USER))
            // The avatar's view really is what the bind loads: it calls into that view, or (48.1.3) hands
            // it to a static helper that takes one of the view's interfaces first.
            val avatarTypes = setOf(AVATAR_COMPONENT_VIEW) +
                classes.getValue(AVATAR_COMPONENT_VIEW).interfaces.map(CharSequence::toString)
            assertTrue("$version: the bind never uses the avatar view", bind.implementation!!.instructions.any {
                it.getReference<MethodReference>()?.let { call ->
                    call.definingClass == AVATAR_COMPONENT_VIEW ||
                        (it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                        call.parameterTypes.firstOrNull()?.toString() in avatarTypes
                } == true
            })
            assertEntryIsFree(version, bind)

            val patched = MutableMethod(bind).apply { addAvatarHook(field) }
            val head = patched.implementation!!.instructions.take(4)
            assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC),
                head.map { it.opcode })
            assertEquals(field.name, head[1].getReference<FieldReference>()!!.name)
            assertEquals("$EXTENSION->onHeaderAvatar(Landroid/view/View;Ljava/lang/Object;)V",
                head[3].getReference<MethodReference>().toString())
            val parameters = bind.implementation!!.registerCount - bind.numberOfParameterRegisters
            assertEquals("p0", parameters, (head[0] as TwoRegisterInstruction).registerB)
            assertEquals("p1", parameters + 1, (head[2] as TwoRegisterInstruction).registerB)
            assertStockKept(bind, patched, 4)
        }
    }

    @Test fun `the avatar view still names both avatars the picture looks for`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val view = classes.getValue(AVATAR_COMPONENT_VIEW)
            // The picture finds the avatar showing in the view by these two names (LocalOtherProfiles.shownAvatar).
            val real = view.methods.singleOrNull { it.name == "getRealAvatarView" && it.parameterTypes.isEmpty() }
            assertNotNull("$version: AvatarComponentView has no getRealAvatarView()", real)
            assertEquals("Landroid/view/View;", real!!.returnType)
            val avatar = view.methods.singleOrNull { it.name == "getAvatar" && it.parameterTypes.isEmpty() }
            assertNotNull("$version: AvatarComponentView has no getAvatar()", avatar)
            assertTrue("$version: getAvatar() is no ImageView",
                extendsFramework(classes, avatar!!.returnType, setOf("Landroid/widget/ImageView;")))
        }
    }

    @Test fun `the picture background bind is the one that reads the image list and sets one image view`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val component = classes.getValue(PROFILE_BACKGROUND_COMPONENT)
            val bind = component.backgroundImageBind()
            assertNotNull("$version: no single picture background bind", bind)
            val field = bind!!.backgroundImageField()
            assertNotNull("$version: the bind sets no single SmartImageView", field)
            assertTrue("$version: SmartImageView is no ImageView",
                extendsFramework(classes, SMART_IMAGE_VIEW, setOf("Landroid/widget/ImageView;")))
            // The common info getter the hook calls is BaseUIComponent's, which the component extends.
            assertTrue("$version: ProfileBackgroundComponent left BaseUIComponent",
                chain(classes, PROFILE_BACKGROUND_COMPONENT).contains(BASE_UI_COMPONENT))
            val getter = classes.getValue(BASE_UI_COMPONENT).commonInfoGetter()
            assertNotNull("$version: no single common info getter", getter)
            // The video background's bind takes the same argument and is left alone.
            val others = component.methods.filter { method ->
                method != bind && method.parameterTypes.map(CharSequence::toString) == listOf(PROFILE_BG_INFO)
            }
            assertTrue("$version: no second ProfileBgInfo bind, so the shape rule proves less", others.isNotEmpty())
            assertEntryIsFree(version, bind)

            val patched = MutableMethod(bind).apply { addCoverHook(field!!, getter!!) }
            val head = patched.implementation!!.instructions.take(5)
            assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_VIRTUAL,
                Opcode.MOVE_RESULT_OBJECT, Opcode.INVOKE_STATIC), head.map { it.opcode })
            assertEquals(field!!.name, head[1].getReference<FieldReference>()!!.name)
            assertEquals(getter!!.name, head[2].getReference<MethodReference>()!!.name)
            assertEquals(0, (head[3] as OneRegisterInstruction).registerA)
            assertEquals("$EXTENSION->onCover(Landroid/view/View;Ljava/lang/Object;)V",
                head[4].getReference<MethodReference>().toString())
            assertStockKept(bind, patched, 5)
        }
    }

    /**
     * A kept cover shows as a banner on a profile that never set one (#549): User's two background
     * getters are plain field reads, TikTok's profile adapter asks both before it builds the
     * profile_background component, and the hook between read and return hands the extension
     * this User and the value read, then returns the extension's answer in the same register.
     */
    @Test fun `the background getters the profile adapter asks are plain reads the cover answers for`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val user = classes.getValue(PROFILE_USER)
            val adapter = classes.values.flatMap { it.methods }.filter { method ->
                val instructions = method.implementation?.instructions?.toList().orEmpty()
                instructions.any { it.getReference<StringReference>()?.string == "profile_background" } &&
                    instructions.any { it.getReference<StringReference>()?.string == "convert_data_old_2_new" }
            }
            assertEquals("$version: not one adapter building profile_background", 1, adapter.size)
            val asked = adapter.single().implementation!!.instructions.mapNotNull {
                it.getReference<MethodReference>()?.takeIf { ref -> ref.definingClass == PROFILE_USER }?.name
            }.toSet()

            fun check(name: String, type: String, call: String, moveResult: Opcode, back: Opcode) {
                assertTrue("$version: the adapter never asks $name", name in asked)
                val getter = user.backgroundGetter(name, type)
                assertNotNull("$version: $name is no plain read of its own field", getter)
                val stock = getter!!.implementation!!.instructions.toList()
                val value = (stock[1] as OneRegisterInstruction).registerA
                val self = getter.implementation!!.registerCount - 1

                val patched = MutableMethod(getter).apply { addCoverGetterHook(call, objectResult = moveResult == Opcode.MOVE_RESULT_OBJECT) }
                val body = patched.implementation!!.instructions.toList()
                assertEquals(listOf(stock[0].opcode, Opcode.INVOKE_STATIC, moveResult, back), body.map { it.opcode })
                assertEquals("$EXTENSION->$call", body[1].getReference<MethodReference>().toString())
                val invoke = body[1] as FiveRegisterInstruction
                assertEquals("$version: $name hands on something other than this User", self, invoke.registerC)
                assertEquals("$version: $name hands on something other than what it read", value, invoke.registerD)
                assertEquals(value, (body[2] as OneRegisterInstruction).registerA)
                assertEquals(value, (body[3] as OneRegisterInstruction).registerA)
            }
            check(BACKGROUND_MEDIA_TYPE_GETTER, "I", "coverMediaType(Ljava/lang/Object;I)I", Opcode.MOVE_RESULT, Opcode.RETURN)
            check(BACKGROUND_IMAGES_GETTER, "Ljava/util/List;",
                "coverImages(Ljava/lang/Object;Ljava/util/List;)Ljava/util/List;", Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT)
        }
    }

    /**
     * #599 on 48.0.4: someone else's profile comes with no profile_background, so TikTok's profile
     * root never built a background and the bind above never ran. The root's slot reader is where
     * every build of that slot asks for its components (the first build and each update), and the
     * hook before its background return hands the extension the ProfileUser, TikTok's answer,
     * the ProfileComponents class and the JSON reader ProfileBackgroundComponent reads a
     * background's data with, then returns the extension's answer as ProfileComponents.
     */
    @Test fun `the profile root's background slot answers what the extension hands back`() {
        Fixtures.forEachDeclared { apk ->
            val classes = classes(apk)
            val version = Fixtures.versionOf(apk)
            val root = classes.getValue(PROFILE_ROOT_COMPONENT)
            val reader = root.profileSlotReader()
            assertNotNull("$version: no single slot reader", reader)
            val code = reader!!.implementation!!.instructions.toList()
            assertTrue("$version: the reader doesn't answer profile_background",
                code.any { it.getReference<StringReference>()?.string == "profile_background" })
            // The root builds its slots from the reader's answer (qr), so a background it answers is built.
            val builders = root.methods.filter { method ->
                method != reader && method.implementation?.instructions?.any {
                    it.getReference<MethodReference>()?.let { call -> call.definingClass == root.type && call.name == reader.name } == true
                } == true
            }
            assertTrue("$version: nothing in the root builds from the reader", builders.isNotEmpty())
            val site = reader.coverSlotSite()
            assertNotNull("$version: the background isn't returned as it's read", site)
            assertEquals(Opcode.RETURN_OBJECT, code[site!!.index].opcode)
            assertEquals(PLATFORM_PROFILE_USER, code[site.index - 1].getReference<FieldReference>()!!.definingClass)
            // The ProfileUser read is the root's own field, which the root fills from the profile reply.
            val user = code.subList(0, site.index - 1).last {
                it.opcode == Opcode.IGET_OBJECT && (it as TwoRegisterInstruction).registerA == site.profile
            }
            assertEquals(PLATFORM_PROFILE_USER, user.getReference<FieldReference>()!!.type)
            val live = app.morphe.util.RegisterLiveness.of(reader).liveInto(site.index)
            assertTrue(site.scratch.none { it in live || it == site.profile || it == site.components })

            // The JSON reader: one static (String, Class) -> Object call in the background's static parser.
            val json = classes.getValue(PROFILE_BACKGROUND_COMPONENT).backgroundJsonReader()
            assertNotNull("$version: the background's parser has no one JSON reader", json)
            val reads = classes.getValue(json!!).methods.filter {
                com.android.tools.smali.dexlib2.AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Ljava/lang/Object;" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;", "Ljava/lang/Class;")
            }
            assertEquals("$version: the extension finds the reader's read by its shape", 1, reads.size)
            // ProfileComponents keeps the JSON names the extension writes, and holds its data as a JSON object.
            val components = classes.getValue(PROFILE_COMPONENTS)
            assertEquals(setOf("componentId", "componentName", "bizData"),
                components.fields.map { it.name }.filter { it in setOf("componentId", "componentName", "bizData") }.toSet())
            // The background's data names the extension writes.
            val strings = classes.getValue(PROFILE_BG_BIZ_DATA).fields.flatMap { it.annotations }.flatMap { it.elements }
                .mapNotNull { (it.value as? com.android.tools.smali.dexlib2.iface.value.StringEncodedValue)?.value }
            assertTrue("$version: ProfileBgBizData lost profile_bg_info", "profile_bg_info" in strings)
            val info = classes.getValue(PROFILE_BG_INFO).fields.flatMap { it.annotations }.flatMap { it.elements }
                .mapNotNull { (it.value as? com.android.tools.smali.dexlib2.iface.value.StringEncodedValue)?.value }
            assertTrue("$version: ProfileBgInfo lost media_type or image_url_list", info.containsAll(listOf("media_type", "image_url_list")))

            val patched = MutableMethod(reader).apply { addCoverSlotHook(site, json) }
            val hook = patched.implementation!!.instructions.toList().subList(site.index, site.index + 6)
            assertEquals(listOf(Opcode.CONST_CLASS, Opcode.CONST_CLASS, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT,
                Opcode.CHECK_CAST, Opcode.RETURN_OBJECT), hook.map { it.opcode })
            assertEquals(PROFILE_COMPONENTS, hook[0].getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()!!.type)
            assertEquals(json, hook[1].getReference<com.android.tools.smali.dexlib2.iface.reference.TypeReference>()!!.type)
            assertEquals("$EXTENSION->coverComponents(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Class;Ljava/lang/Class;)Ljava/lang/Object;",
                hook[2].getReference<MethodReference>().toString())
            val call = hook[2] as FiveRegisterInstruction
            assertEquals(listOf(site.profile, site.components, (hook[0] as OneRegisterInstruction).registerA,
                (hook[1] as OneRegisterInstruction).registerA), listOf(call.registerC, call.registerD, call.registerE, call.registerF))
            assertEquals(site.components, (hook[3] as OneRegisterInstruction).registerA)
            assertEquals(site.components, (hook[4] as OneRegisterInstruction).registerA)
            assertEquals(site.components, (hook[5] as OneRegisterInstruction).registerA)
            ProfileFixtures.assertStockKept(reader, patched, 5, at = site.index)
            assertEquals(emptyList<app.morphe.BridgeTypeFlow.Problem>(),
                app.morphe.BridgeTypeFlow.check(patched).filter { it.index in site.index until site.index + 6 })
        }
    }

    /** Two locals below v16 free at entry, nothing branching onto the first instruction, and no try block starting there. */
    private fun assertEntryIsFree(version: String, method: Method) {
        val implementation = method.implementation!!
        assertTrue("$version: ${method.name} has no two free registers",
            implementation.registerCount - method.numberOfParameterRegisters >= 2)
        var offset = 0
        for (instruction in implementation.instructions) {
            if (instruction is OffsetInstruction) {
                assertNotEquals("$version: something in ${method.name} jumps to its first instruction",
                    0, offset + instruction.codeOffset)
            }
            offset += instruction.codeUnits
        }
        assertTrue("$version: a try block starts at ${method.name}'s first instruction",
            implementation.tryBlocks.none { it.startCodeAddress == 0 })
    }

    /** The stock body follows the hook unchanged, NOP padding aside. */
    private fun assertStockKept(stock: Method, patched: MutableMethod, added: Int) {
        val before = stock.implementation!!.instructions.filter { it.opcode != Opcode.NOP }.map { it.opcode }
        val after = patched.implementation!!.instructions.drop(added).filter { it.opcode != Opcode.NOP }.map { it.opcode }
        assertEquals(before, after)
    }

    private fun chain(classes: Map<String, ClassDef>, type: String): List<String> {
        val types = mutableListOf(type)
        var current = classes[type]
        while (current != null && types.size < 16) {
            val parent = current.superclass ?: break
            types += parent
            current = classes[parent]
        }
        return types
    }

    /** The first framework class above [type] is one of [framework]. */
    private fun extendsFramework(classes: Map<String, ClassDef>, type: String, framework: Set<String>): Boolean =
        chain(classes, type).firstOrNull { it.startsWith("Landroid/") } in framework

    private fun classes(apk: File): Map<String, ClassDef> = synchronized(cache) {
        cache.getOrPut(apk.absolutePath) {
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            val classes = HashMap<String, ClassDef>()
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) classes.putIfAbsent(classDef.type, classDef)
            }
            classes
        }
    }
}
