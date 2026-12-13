/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructions
import app.morphe.util.findMutableMethodOf
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method

private const val ENLARGED_EXTENSION = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;"
private const val ENLARGED_FEATURE = "Local edits on other profiles"

/** The two screens TikTok opens a profile picture full size in (#599), both hooked. */
internal val ENLARGED_AVATAR_SCREENS = listOf(
    "Lcom/ss/android/ugc/profile/business/ur/enlarge/EnlargeAvatarOptActivity;",
    "Lcom/ss/android/ugc/profile/business/ur/enlarge/EnlargeAvatarActivity;",
)

/** The screen's one instance field of [type]: the picture's AvatarComponentView, or the User it shows. */
internal fun ClassDef.enlargedAvatarField(type: String): Field? = fields.singleOrNull {
    !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == type
}

/** The screen's own onResume, which runs once onCreate has set the picture's view and its User. */
internal fun ClassDef.enlargedAvatarResume(): Method? = methods.singleOrNull {
    it.name == "onResume" && it.parameterTypes.isEmpty() && it.returnType == "V" && it.implementation != null
}

/**
 * Local edits on other profiles, the full-size picture (#599): when the screen showing a
 * profile picture full size comes up, hands its AvatarComponentView and the User it shows to the
 * extension, which draws the kept picture over it the way it does on the profile.
 */
internal fun hookEnlargedAvatars() {
    var hooked = 0
    for (screen in ENLARGED_AVATAR_SCREENS) {
        val stock = classDefByOrNull(screen) ?: continue
        val avatar = stock.enlargedAvatarField(AVATAR_COMPONENT_VIEW)
            ?: throw PatchException("$ENLARGED_FEATURE: $screen has no single AvatarComponentView.")
        val user = stock.enlargedAvatarField(PROFILE_USER)
            ?: throw PatchException("$ENLARGED_FEATURE: $screen has no single User.")
        val resume = stock.enlargedAvatarResume()
            ?: throw PatchException("$ENLARGED_FEATURE: $screen has no onResume of its own.")
        mutableClassDefBy(screen).findMutableMethodOf(resume).addEnlargedAvatarHook(avatar, user)
        hooked++
    }
    if (hooked == 0) throw PatchException("$ENLARGED_FEATURE: no screen shows a profile picture full size.")
}

/** At the top of the screen's onResume, where nothing jumps: its picture's view and the User, read from p0. */
internal fun MutableMethod.addEnlargedAvatarHook(avatar: Field, user: Field) {
    if (implementation!!.registerCount - numberOfParameterRegisters < 2) {
        throw PatchException("$ENLARGED_FEATURE: $definingClass's onResume has no two free registers.")
    }
    addInstructions(
        0,
        """
            move-object/from16 v1, p0
            iget-object v0, v1, ${avatar.definingClass}->${avatar.name}:$AVATAR_COMPONENT_VIEW
            iget-object v1, v1, ${user.definingClass}->${user.name}:$PROFILE_USER
            invoke-static { v0, v1 }, $ENLARGED_EXTENSION->onEnlargedAvatar(Landroid/view/View;Ljava/lang/Object;)V
        """,
    )
}
