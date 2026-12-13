/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.profile

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructions
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.numberOfParameterRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val LOCAL_OTHER_PROFILES = "Lapp/morphe/extension/tiktok/profile/LocalOtherProfiles;"
private const val OTHER_PROFILES = "Local edits on other profiles"
internal const val PROFILE_AVATAR_ASSEM = "Lcom/ss/android/ugc/profile/business/avatar/ProfileAvatarAssem;"
internal const val AVATAR_COMPONENT_VIEW = "Lcom/ss/android/ugc/aweme/avatar/AvatarComponentView;"
internal const val PROFILE_USER = "Lcom/ss/android/ugc/aweme/profile/model/User;"
internal const val PROFILE_BACKGROUND_COMPONENT =
    "Lcom/ss/android/ugc/profile/platform/business/background/ProfileBackgroundComponent;"
internal const val PROFILE_BG_INFO = "Lcom/ss/android/ugc/profile/platform/base/data/ProfileBgInfo;"
internal const val SMART_IMAGE_VIEW = "Lcom/bytedance/lighten/loader/SmartImageView;"
private const val IMAGE_VIEW = "Landroid/widget/ImageView;"
private const val VIEW = "Landroid/view/View;"
private const val OBJECT = "Ljava/lang/Object;"

/**
 * The bind of the avatar at the top of a profile (`Fs` on 48.0.2): ProfileAvatarAssem's one
 * instance method handed the profile's User and returning nothing. MyProfileAvatarAssem extends
 * it for your own profile, which the extension leaves alone.
 */
internal fun ClassDef.headerAvatarBind(): Method? = methods.singleOrNull {
    !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(PROFILE_USER)
}

/** The AvatarComponentView the avatar bind loads into: the one such field of its own class it reads. */
internal fun Method.avatarComponentField(): FieldReference? = implementation?.instructions
    ?.filter { it.opcode == Opcode.IGET_OBJECT }
    ?.mapNotNull { it.getReference<FieldReference>() }
    ?.filter { it.definingClass == definingClass && it.type == AVATAR_COMPONENT_VIEW }
    ?.distinctBy { it.name }
    ?.singleOrNull()

/**
 * The bind of a picture background (`Os` on 48.0.2): ProfileBackgroundComponent's one instance
 * method handed a ProfileBgInfo that reads its image list. The video background's bind takes the
 * same argument and never reads that list.
 */
internal fun ClassDef.backgroundImageBind(): Method? = methods.singleOrNull { method ->
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(PROFILE_BG_INFO) &&
        method.implementation?.instructions?.any { instruction ->
            instruction.getReference<MethodReference>()?.let {
                it.definingClass == PROFILE_BG_INFO && it.name == "getImageUrlList"
            } == true
        } == true
}

/**
 * The image view the picture background loads into: the SmartImageView field of its own class
 * read just before the bind sets that view's scale type.
 */
internal fun Method.backgroundImageField(): FieldReference? {
    val instructions = implementation?.instructions?.toList() ?: return null
    return instructions.indices.filter { index ->
        instructions[index].getReference<MethodReference>()?.let {
            it.definingClass == IMAGE_VIEW && it.name == "setScaleType"
        } == true
    }.mapNotNull { call ->
        (call - 1 downTo maxOf(0, call - 4)).map { instructions[it] }
            .firstOrNull { it.opcode == Opcode.IGET_OBJECT }?.getReference<FieldReference>()
    }.filter { it.definingClass == definingClass && it.type == SMART_IMAGE_VIEW }
        .distinctBy { it.name }
        .singleOrNull()
}

/**
 * Local edits on other profiles (#549): hands the profile avatar's view and the picture
 * background's image view to the extension at the top of each bind, with the account they're
 * bound to. The extension draws a kept picture over them and leaves TikTok's own loading alone.
 * The counts go through the count bridge [hookLocalProfileCounts] already adds.
 */
internal fun hookLocalOtherProfiles(commonInfo: Method) {
    val avatarOwner = classDefBy(PROFILE_AVATAR_ASSEM)
    val avatarBind = avatarOwner.headerAvatarBind()
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_AVATAR_ASSEM has no single (User) bind.")
    val avatarField = avatarBind.avatarComponentField()
        ?: throw PatchException("$OTHER_PROFILES: the avatar bind reads no single AvatarComponentView.")
    mutableClassDefBy(PROFILE_AVATAR_ASSEM).findMutableMethodOf(avatarBind).addAvatarHook(avatarField)

    val backgroundOwner = classDefBy(PROFILE_BACKGROUND_COMPONENT)
    val backgroundBind = backgroundOwner.backgroundImageBind()
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_BACKGROUND_COMPONENT has no single picture background bind.")
    val imageField = backgroundBind.backgroundImageField()
        ?: throw PatchException("$OTHER_PROFILES: the picture background bind sets no single SmartImageView.")
    mutableClassDefBy(PROFILE_BACKGROUND_COMPONENT).findMutableMethodOf(backgroundBind).addCoverHook(imageField, commonInfo)

    // On 48.1.3 someone else's profile comes from the server with no profile_background at all,
    // so TikTok never builds a background there and the bind above never runs. The profile root's
    // slot reader answers one made of the kept cover instead (#599).
    val slotReader = classDefBy(PROFILE_ROOT_COMPONENT).profileSlotReader()
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_ROOT_COMPONENT has no single slot reader.")
    val slot = slotReader.coverSlotSite()
        ?: throw PatchException("$OTHER_PROFILES: the slot reader no longer returns the profile's background as it reads it.")
    val jsonReader = backgroundOwner.backgroundJsonReader()
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_BACKGROUND_COMPONENT no longer reads its data with one JSON reader.")
    mutableClassDefBy(PROFILE_ROOT_COMPONENT).findMutableMethodOf(slotReader).addCoverSlotHook(slot, jsonReader)

    // A kept cover reads as the profile's own picture background, so it shows as a banner on
    // accounts that never set one (#549).
    val user = classDefBy(PROFILE_USER)
    val mediaType = user.backgroundGetter(BACKGROUND_MEDIA_TYPE_GETTER, "I")
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_USER has no plain $BACKGROUND_MEDIA_TYPE_GETTER.")
    val images = user.backgroundGetter(BACKGROUND_IMAGES_GETTER, LIST)
        ?: throw PatchException("$OTHER_PROFILES: $PROFILE_USER has no plain $BACKGROUND_IMAGES_GETTER.")
    val mutableUser = mutableClassDefBy(PROFILE_USER)
    mutableUser.findMutableMethodOf(mediaType).addCoverGetterHook("coverMediaType(${OBJECT}I)I", objectResult = false)
    mutableUser.findMutableMethodOf(images).addCoverGetterHook("coverImages($OBJECT$LIST)$LIST", objectResult = true)

    // The kept picture full size, and in messages; the kept name and @username wherever they show (#599).
    hookEnlargedAvatars()
    hookMessageAvatars()
    hookLocalOtherProfileNames()
}

internal const val PROFILE_ROOT_COMPONENT = "Lcom/ss/android/ugc/profile/platform/base/assemble/ProfileRootBaseComponent;"
internal const val PLATFORM_PROFILE_USER = "Lcom/ss/android/ugc/profile/platform/base/data/ProfileUser;"
internal const val PROFILE_COMPONENTS = "Lcom/ss/android/ugc/profile/platform/base/data/ProfileComponents;"
internal const val PROFILE_BG_BIZ_DATA = "Lcom/ss/android/ugc/profile/platform/base/data/ProfileBgBizData;"
/** ProfileUser's background components, by the readable name its model keeps (`profile_background` in JSON). */
internal const val BACKGROUND_COMPONENTS_FIELD = "profileBackground"
private const val CLASS = "Ljava/lang/Class;"
private const val STRING = "Ljava/lang/String;"

/**
 * The profile root's slot reader (`Br` on 48.1.3): handed a slot's name (header, nav_bar,
 * profile_tab, profile_background) and answering the components the profile has for it. TikTok
 * builds the slot's component only when this answers something.
 */
internal fun ClassDef.profileSlotReader(): Method? = methods.singleOrNull {
    !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == PROFILE_COMPONENTS && it.implementation != null &&
        it.parameterTypes.map(CharSequence::toString) == listOf(STRING)
}

/**
 * The background answer: [index] is the return right after the read of ProfileUser's background
 * components, [profile] and [components] the read's registers, [scratch] two registers nothing
 * reads after it.
 */
internal class CoverSlotSite(val index: Int, val profile: Int, val components: Int, val scratch: List<Int>)

internal fun Method.coverSlotSite(): CoverSlotSite? {
    val code = implementation?.instructions?.toList() ?: return null
    val read = code.indices.singleOrNull { at ->
        code[at].opcode == Opcode.IGET_OBJECT && code[at].getReference<FieldReference>()?.let {
            it.definingClass == PLATFORM_PROFILE_USER && it.name == BACKGROUND_COMPONENTS_FIELD
        } == true
    } ?: return null
    val answer = code.getOrNull(read + 1)?.takeIf { it.opcode == Opcode.RETURN_OBJECT } as? OneRegisterInstruction
        ?: return null
    val field = code[read] as TwoRegisterInstruction
    if (answer.registerA != field.registerA || jumpedTo(read + 1)) return null
    val profile = field.registerB
    val components = field.registerA
    if (profile > 15 || components > 15) return null
    // Only the return reads anything past the read, so p0 and the slot's name are free here too.
    val live = RegisterLiveness.of(this).liveInto(read + 1)
    val scratch = (0 until minOf(16, implementation!!.registerCount))
        .filter { it !in live && it != profile && it != components }
        .take(2)
    if (scratch.size < 2) return null
    return CoverSlotSite(read + 1, profile, components, scratch)
}

/**
 * TikTok's JSON reader for profile data (`X.0QYp` on 48.1.3): the class of the one static
 * `(String, Class) -> Object` call ProfileBackgroundComponent's static parser of a background's
 * data makes. The extension reads the cover's background with it, the way the server's is read.
 */
internal fun ClassDef.backgroundJsonReader(): String? = methods
    .filter {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == PROFILE_BG_BIZ_DATA &&
            it.parameterTypes.map(CharSequence::toString) == listOf(STRING)
    }
    .flatMap { it.implementation?.instructions?.toList() ?: emptyList() }
    .filter { it.opcode == Opcode.INVOKE_STATIC }
    .mapNotNull { it.getReference<MethodReference>() }
    .filter { it.returnType == OBJECT && it.parameterTypes.map(CharSequence::toString) == listOf(STRING, CLASS) }
    .map { it.definingClass }
    .distinct()
    .singleOrNull()

/** Before the background's return: hands back the extension's answer, TikTok's own when it has one. */
internal fun MutableMethod.addCoverSlotHook(site: CoverSlotSite, jsonReader: String) {
    val (type, reader) = site.scratch
    addInstructions(
        site.index,
        """
            const-class v$type, $PROFILE_COMPONENTS
            const-class v$reader, $jsonReader
            invoke-static { v${site.profile}, v${site.components}, v$type, v$reader }, $LOCAL_OTHER_PROFILES->coverComponents($OBJECT$OBJECT$CLASS$CLASS)$OBJECT
            move-result-object v${site.components}
            check-cast v${site.components}, $PROFILE_COMPONENTS
        """,
    )
}

/** User's getters for the background a profile set, by the readable names its model keeps. */
internal const val BACKGROUND_MEDIA_TYPE_GETTER = "getProfileBackgroundMediaType"
internal const val BACKGROUND_IMAGES_GETTER = "getProfileBackgroundImageUrlList"
private const val LIST = "Ljava/util/List;"

/**
 * One of User's plain background getters: an instance method taking nothing that reads a field
 * of its own class and returns it, two instructions with nothing that branches. TikTok's profile
 * adapter (OldUserAndProfileUserAdapter) asks these to decide whether a profile gets a
 * background and which picture it loads.
 */
internal fun ClassDef.backgroundGetter(name: String, returnType: String): Method? = methods.singleOrNull {
    it.name == name && it.returnType == returnType && it.parameterTypes.isEmpty() &&
        !AccessFlags.STATIC.isSet(it.accessFlags)
}?.takeIf { it.isPlainFieldGetter() }

internal fun Method.isPlainFieldGetter(): Boolean {
    val instructions = implementation?.instructions?.toList() ?: return false
    if (instructions.size != 2) return false
    val (read, back) = instructions
    val field = read.getReference<FieldReference>() ?: return false
    return field.definingClass == definingClass && field.type == returnType &&
        read.opcode in setOf(Opcode.IGET, Opcode.IGET_OBJECT) &&
        back.opcode in setOf(Opcode.RETURN, Opcode.RETURN_OBJECT) &&
        (read as TwoRegisterInstruction).registerA == (back as OneRegisterInstruction).registerA
}

/**
 * Between a plain getter's read and its return: hands the extension the User and the value it
 * read, and returns the extension's answer. Nothing branches onto the return, so the call can sit
 * right before it.
 */
internal fun MutableMethod.addCoverGetterHook(call: String, objectResult: Boolean) {
    val value = (implementation!!.instructions.elementAt(1) as OneRegisterInstruction).registerA
    // A method taking nothing has `this` in its last register.
    val self = implementation!!.registerCount - 1
    if (value > 15 || self > 15) {
        throw PatchException("$OTHER_PROFILES: $name keeps its value above v15.")
    }
    addInstructions(
        1,
        """
            invoke-static { v$self, v$value }, $LOCAL_OTHER_PROFILES->$call
            move-result${if (objectResult) "-object" else ""} v$value
        """,
    )
}

/** Two locals free at entry, below v16, so the hook's 4-bit instructions can use v0 and v1. */
private fun MutableMethod.requireTwoLocals(what: String) {
    if (implementation!!.registerCount - numberOfParameterRegisters < 2) {
        throw PatchException("$OTHER_PROFILES: the $what has no two free registers.")
    }
}

/** At the top of the avatar bind: the avatar's view and the User it's bound to, read from p0 and p1 before anything reuses them. */
internal fun MutableMethod.addAvatarHook(avatarField: FieldReference) {
    requireTwoLocals("avatar bind")
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget-object v0, v0, $PROFILE_AVATAR_ASSEM->${avatarField.name}:$AVATAR_COMPONENT_VIEW
            move-object/from16 v1, p1
            invoke-static { v0, v1 }, $LOCAL_OTHER_PROFILES->onHeaderAvatar($VIEW$OBJECT)V
        """,
    )
}

/** At the top of the picture background bind: its image view and the profile's common info. */
internal fun MutableMethod.addCoverHook(imageField: FieldReference, commonInfo: Method) {
    requireTwoLocals("picture background bind")
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget-object v1, v0, $PROFILE_BACKGROUND_COMPONENT->${imageField.name}:$SMART_IMAGE_VIEW
            invoke-virtual { v0 }, $BASE_UI_COMPONENT->${commonInfo.name}()$PROFILE_COMMON_INFO
            move-result-object v0
            invoke-static { v1, v0 }, $LOCAL_OTHER_PROFILES->onCover($VIEW$OBJECT)V
        """,
    )
}
