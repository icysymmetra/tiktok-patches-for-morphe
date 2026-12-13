/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.inbox

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.tiktok.shared.requireLocals
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.addInstructionsWithLabels
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val STORY_COLOR_CONFIG = "Lcom/ss/android/ugc/aweme/story/setting/ui/color/ColorConfig;"
private const val STORY_RING_COLOR = "Lapp/morphe/extension/tiktok/inbox/StoryRingColor;"

/** Where [method] builds the story colors it returns: the one constructor call whose first color is the ring's. */
internal fun storyColorsBuild(method: Method): Int? {
    val instructions = method.implementation?.instructions?.toList() ?: return null
    val builds = instructions.indices.filter { index ->
        val instruction = instructions[index]
        instruction.opcode == Opcode.INVOKE_DIRECT && instruction.getReference<MethodReference>()?.let {
            it.name == "<init>" && it.definingClass == method.returnType &&
                it.parameterTypes.firstOrNull()?.toString() == STORY_COLOR_CONFIG
        } == true
    }
    return builds.singleOrNull()
}

/**
 * TikTok builds its story colors once per run from its server's color settings and keeps them
 * (#449). The first color the holder takes is the ring around a story the viewer hasn't seen; a
 * seen story's gray ring is drawn elsewhere. The method logs "color json: " as it starts.
 */
internal object StoryRingColorsFingerprint : Fingerprint(
    strings = listOf("color json: "),
    custom = { method, _ ->
        method.parameterTypes.isEmpty() && storyColorsBuild(method) != null
    },
)

/**
 * TikTok's story color resolver. Every color a story color holds is a theme attribute, and this
 * reads one into a color. It sits in the class whose other method turns a story color into the
 * ring's gradient.
 */
internal object StoryColorResolveFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf("Landroid/content/Context;", "Ljava/lang/Integer;"),
    custom = { method, classDef ->
        AccessFlags.STATIC.isSet(method.accessFlags) && classDef.methods.any { other ->
            other.parameterTypes.map { it.toString() } == listOf(STORY_COLOR_CONFIG, "Landroid/content/Context;")
        }
    },
)

/**
 * Hands the unseen ring's color to the extension right before the holder is built, and builds it
 * with the answer. Every path TikTok takes to the build (its server's color, its blue themes and
 * its own default) jumps straight onto it, so the call takes the build's place as their landing.
 */
internal fun MutableMethod.recolorStoryRing(patch: String) {
    val index = storyColorsBuild(this) ?: throw PatchException("$patch: $definingClass->$name no longer builds its story colors once")
    val build = implementation!!.instructions.elementAt(index) as? FiveRegisterInstruction
        ?: throw PatchException("$patch: the story colors build in $definingClass->$name is a range call")
    val ring = build.registerD
    addInstructionsAtControlFlowLabel(
        index,
        """
            invoke-static {v$ring}, $STORY_RING_COLOR->ringColor(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v$ring
            check-cast v$ring, $STORY_COLOR_CONFIG
        """,
    )
}

/**
 * A picked ring holds opaque colors where TikTok's holds theme attributes, and the resolver would
 * read those as attributes it can't find. The extension knows its own colors (no resource id
 * starts with 0xFF), so the resolver returns them as they are and reads everything else as before.
 */
internal fun MutableMethod.passOwnRingColors(patch: String) {
    requireLocals(patch, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static {p1}, $STORY_RING_COLOR->ownColor(Ljava/lang/Integer;)Z
            move-result v0
            if-eqz v0, :resolve
            invoke-virtual {p1}, Ljava/lang/Integer;->intValue()I
            move-result v0
            return v0
        """.trimIndent(),
        ExternalLabel("resolve", getInstruction(0)),
    )
}
