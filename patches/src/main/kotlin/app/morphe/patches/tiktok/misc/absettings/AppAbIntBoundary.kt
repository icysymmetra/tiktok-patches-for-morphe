/*
 * Copyright 2026 icysymmetra/tiktok-patches-for-morphe contributors
 * https://github.com/icysymmetra/tiktok-patches-for-morphe
 */
package app.morphe.patches.tiktok.misc.absettings

import app.morphe.patcher.PackageMetadata
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.shared.callThroughLocals
import app.morphe.patches.tiktok.shared.objectIn
import app.morphe.patches.tiktok.shared.valueIn
import app.morphe.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import java.util.WeakHashMap

private const val STRING = "Ljava/lang/String;"

/**
 * A method's return type, parameter list and whether it is static, which is what tells the AB
 * getters apart.
 *
 * <p>The static bit is not decoration. Every boundary hook names the register its key arrives in,
 * and an instance method's `p0` is `this`, so the same parameter list is `p3` on one and `p2` on
 * the other. With the shape as the only anchor left for the app AB class, a static getter of the
 * same signature would be accepted and then read a boolean as the key.
 */
internal data class MethodShape(
    val returnType: String,
    val parameters: List<String>,
    val isStatic: Boolean = false,
)

internal fun Method.shape() = MethodShape(
    returnType,
    parameterTypes.map(CharSequence::toString),
    AccessFlags.STATIC.value and accessFlags != 0,
)

/**
 * The typed getters TikTok's app AB class carries, one per value type, plus the raw one. Each is
 * a different shape, and no other class in the build carries all seven, so together they name
 * the class without its name. On 46.2.3 it was `LX/0BYX;`, which was written into the patches
 * and became `LX/09h1;` on 46.7.3 and `LX/09cY;` on 46.8.3. All seven are instance methods on
 * all three, which is what puts the key one register further along than the parameter list says.
 */
internal val APP_AB_BOOLEAN = MethodShape("Z", listOf("I", STRING, "Z", "Z"))
internal val APP_AB_DOUBLE = MethodShape("D", listOf("D", "I", STRING, "Z"))
internal val APP_AB_FLOAT = MethodShape("F", listOf("I", STRING, "Z", "F"))
internal val APP_AB_INT = MethodShape("I", listOf("I", "I", STRING, "Z"))
internal val APP_AB_LONG = MethodShape("J", listOf("I", "J", STRING, "Z"))
internal val APP_AB_STRING = MethodShape(STRING, listOf("I", STRING, STRING, "Z"))
internal val APP_AB_RAW = MethodShape("Ljava/lang/Object;", listOf(STRING, "Z"))
internal val APP_AB_SHAPES = listOf(
    APP_AB_BOOLEAN, APP_AB_DOUBLE, APP_AB_FLOAT, APP_AB_INT, APP_AB_LONG, APP_AB_STRING, APP_AB_RAW,
)

/** The six typed getters, which the [AppAbRole.TWIN] carries without the raw one. */
internal val APP_AB_TYPED_SHAPES = APP_AB_SHAPES - APP_AB_RAW

/**
 * What a class is to the app AB settings, judged by the getters it carries.
 *
 * <p>Every 47.x build carries two such classes. The [MAIN] one has all seven getters and is the
 * one the patches hooked alone through 46.x. The [TWIN] has the six typed getters with the same
 * parameters (so the same key registers) but no raw one, reads through a store of its own, and is
 * where nearly every gate read lands: on 47.9.1 `Lwq4/m;` took about 6,300 int reads and 7,200 boolean
 * reads to `LX/03JE;`'s four and four. 47.1.4 has `LX/032I;` beside `LX/02yF;`, 47.7.3 `LX/03OH;`
 * beside `LX/07IQ;`. A hook on the main class alone never saw `basic_vv_batch_size`, the Favorites
 * gates or the surface view gate.
 */
internal enum class AppAbRole { MAIN, TWIN }

internal fun appAbRole(classDef: ClassDef): AppAbRole? {
    // The double getter's return type alone rules out nearly every class, so the shape set is
    // only built for the few that have one.
    if (classDef.methods.none { it.returnType == "D" && it.shape() == APP_AB_DOUBLE }) return null
    val shapes = classDef.methods.mapTo(HashSet()) { it.shape() }
    if (!APP_AB_TYPED_SHAPES.all { it in shapes }) return null
    return if (APP_AB_RAW in shapes) AppAbRole.MAIN else AppAbRole.TWIN
}

/**
 * The class's typed object getter: `(String key, boolean, boolean, Class type, int)`, `LJIIJ` on
 * 47.9.3. Every generated accessor for a class-typed gate ends here, with the key in p1 and the
 * class in p4, both only copied out and never written. It isn't one of [APP_AB_SHAPES], which name
 * the class; this one is looked up on it.
 */
internal val APP_AB_TYPED_OBJECT = MethodShape(
    "Ljava/lang/Object;",
    listOf(STRING, "Z", "Z", "Ljava/lang/Class;", "I"),
)

/** The int getter's key sits after `this` and two ints, which [APP_AB_INT] holds it to. */
internal const val APP_AB_INT_KEY_REGISTER = "p3"

/** The boolean getter's key sits after `this` and one int, which [APP_AB_BOOLEAN] holds it to. */
internal const val APP_AB_BOOLEAN_KEY_REGISTER = "p2"

private class AppAbClasses(val main: String, val twins: List<String>)

private val resolved = WeakHashMap<PackageMetadata, AppAbClasses>()

/**
 * The app AB classes in the build being patched, found by the getters they carry.
 *
 * <p>Walked once per patch run and remembered, because several patches ask and the walk visits
 * every class. Each run has its own package metadata, which is what tells the runs apart.
 */
private fun appAbClasses(): AppAbClasses = synchronized(resolved) {
    resolved.getOrPut(packageMetadata) {
        val main = mutableListOf<String>()
        val twins = mutableListOf<String>()
        classDefForEach { classDef ->
            when (appAbRole(classDef)) {
                AppAbRole.MAIN -> main += classDef.type
                AppAbRole.TWIN -> twins += classDef.type
                null -> Unit
            }
        }
        if (main.size != 1) {
            throw PatchException(
                "App AB boundary: expected one class carrying all seven AB getter shapes, " +
                    "found ${main.size}.",
            )
        }
        AppAbClasses(main.single(), twins)
    }
}

/** The type of the class carrying all seven getters, the raw one included. */
internal fun appAbClassType(): String = appAbClasses().main

internal fun appAbClass(): MutableClass = mutableClassDefBy(appAbClassType())

/**
 * Every class carrying the six typed getters: the main class first, then its twins (none before
 * 47.x). A typed getter hook goes on all of them, since TikTok reads most gates through the twin.
 */
internal fun appAbTypedClasses(): List<MutableClass> =
    appAbClasses().let { listOf(it.main) + it.twins }.map { mutableClassDefBy(it) }

/**
 * The one method of the class with this shape. Two of them would mean the shape has stopped
 * identifying the getter, and that is a failure to say rather than a coin toss between them.
 */
internal fun MutableClass.methodOfShape(shape: MethodShape, what: String): MutableMethod {
    val matches = methods.filter { it.shape() == shape }
    if (matches.size != 1) {
        throw PatchException("$what: expected one ${shape.returnType}${shape.parameters} on $type, found ${matches.size}.")
    }
    return matches.single()
}

/**
 * Every method of the class with this shape, for a shape that names a door rather than a getter.
 *
 * <p>The typed getters each have to be the only one of their kind, because the patches read a
 * key out of a register the shape does not mention and two of them would be a coin toss. The raw
 * getter is not like that: its key is p1 and its flag is p2 whichever one the app calls, so a
 * build that carries two carries two doors into the same thing and both are worth holding open.
 * 46.9.3 carries `LJIIJJI` and `LJIILIIL`, which differ only in the boolean they hand on; the
 * three fixtures before it carry `LJIIJJI` alone.
 *
 * @throws PatchException when the shape names nothing at all.
 */
internal fun MutableClass.methodsOfShape(shape: MethodShape, what: String): List<MutableMethod> {
    val matches = methods.filter { it.shape() == shape }
    if (matches.isEmpty()) {
        throw PatchException("$what: expected a ${shape.returnType}${shape.parameters} on $type, found none.")
    }
    return matches
}

internal fun hookAppAbIntBoundary(
    extensionDescriptor: String,
    extensionMethod: String,
) = hookAppAbBoundary(APP_AB_INT, APP_AB_INT_KEY_REGISTER, "I", "App AB int boundary", extensionDescriptor, extensionMethod)

/** As [hookAppAbIntBoundary], for the boolean getter: `(String key, boolean value)` returning boolean. */
internal fun hookAppAbBooleanBoundary(
    extensionDescriptor: String,
    extensionMethod: String,
) = hookAppAbBoundary(APP_AB_BOOLEAN, APP_AB_BOOLEAN_KEY_REGISTER, "Z", "App AB boolean boundary", extensionDescriptor, extensionMethod)

private fun hookAppAbBoundary(
    shape: MethodShape,
    keyRegister: String,
    valueType: String,
    what: String,
    extensionDescriptor: String,
    extensionMethod: String,
) = appAbTypedClasses().forEach { holder ->
    holder.methodOfShape(shape, what).apply {
        val returns = implementation!!.instructions.withIndex()
            .filter { it.value.opcode == Opcode.RETURN }
            .map { it.index }
        check(returns.isNotEmpty()) {
            "$what: $definingClass->$name has no $valueType return to hook for $extensionMethod."
        }
        returns.asReversed()
            .forEach { returnIndex ->
                val register = getInstruction<OneRegisterInstruction>(returnIndex).registerA
                // The key register is a parameter, which a plain invoke cannot name on a host
                // method with enough locals. Behind a constant, so no search for the literal
                // finds it.
                val call = callThroughLocals(
                    what,
                    "invoke-static",
                    "$extensionDescriptor->$extensionMethod(Ljava/lang/String;$valueType)$valueType",
                    objectIn(keyRegister),
                    valueIn("v$register"),
                )
                addInstructionsAtControlFlowLabel(returnIndex, "$call\nmove-result v$register")
            }
    }
}
