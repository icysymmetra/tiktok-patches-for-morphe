/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spoof.sim

import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstruction
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val IMAGE_ROUTES_DESCRIPTOR = "Lapp/morphe/extension/tiktok/spoof/sim/ImageRoutes;"

private const val IMAGE_REQUEST = "Lcom/ss/mediakit/image/MIOImageRequest;"
private const val IMAGE_CALLBACK = "Lcom/ss/mediakit/image/MIOImageCallback;"
private const val IMAGE_RESPONSE = "Lcom/ss/mediakit/image/MIOImageResponse;"
private const val IMAGE_ERROR = "Lcom/ss/mediakit/image/MIOImageError;"
private const val LOADER_DNS_CACHE = "Lcom/ss/mediakit/net/IPCache;"
private const val LOADER_DNS_ENTRY = "Lcom/ss/mediakit/net/AVMDLDNSInfo;"
private const val LOADER_URL_DISPATCH = "Lcom/ss/mediakit/tnc/MIOUrlDispatchResult;"
private const val ROUTE_TEXT = "Ljava/lang/String;"
private const val TWO_OBJECTS = "(Ljava/lang/Object;Ljava/lang/Object;)V"

/**
 * One of the image loader's methods the IMAGE LOADS report listens to: the class and method by the
 * names TikTok keeps, the extension method it calls, and which of its parameters it hands over
 * ([from] counts `this` as 0, every parameter here takes one register).
 */
internal class ImageRouteSpec(
    val owner: String,
    val name: String,
    val parameters: List<String>,
    val bridge: String,
    val from: Int,
    val count: Int,
) {
    fun matches(method: Method) = method.definingClass == owner && method.name == name && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == parameters
}

/**
 * #415: what the image loader saw below the Java fetcher. Its request starts, answers and early
 * stops, every entry its DNS cache and backup list take, and every route its URL dispatch hands
 * back. The starts let the report say which loader carried the pictures: Fresco hands a fetch to
 * this media loader only when a server setting turns it on and the video player has it running,
 * and to TikTok's regular network stack otherwise.
 */
internal val IMAGE_ROUTE_SPECS = listOf(
    ImageRouteSpec(IMAGE_REQUEST, "start", listOf(IMAGE_CALLBACK), "started(Ljava/lang/Object;)V", 0, 1),
    ImageRouteSpec(IMAGE_REQUEST, "onResponse", listOf(IMAGE_RESPONSE), "answered$TWO_OBJECTS", 0, 2),
    ImageRouteSpec(IMAGE_REQUEST, "onComplete", listOf(IMAGE_RESPONSE), "answered$TWO_OBJECTS", 0, 2),
    ImageRouteSpec(IMAGE_REQUEST, "onFailure", listOf(IMAGE_ERROR), "stopped$TWO_OBJECTS", 0, 2),
    ImageRouteSpec(LOADER_DNS_CACHE, "put", listOf(ROUTE_TEXT, LOADER_DNS_ENTRY), "resolved$TWO_OBJECTS", 1, 2),
    ImageRouteSpec(LOADER_DNS_CACHE, "putBackUpIp", listOf(ROUTE_TEXT, LOADER_DNS_ENTRY), "backedUp$TWO_OBJECTS", 1, 2),
    ImageRouteSpec(
        LOADER_URL_DISPATCH, "<init>", listOf("I", ROUTE_TEXT, ROUTE_TEXT, ROUTE_TEXT, ROUTE_TEXT),
        "dispatched(ILjava/lang/Object;Ljava/lang/Object;)V", 1, 3,
    ),
)

internal class ImageRouteHook(val spec: ImageRouteSpec, val method: Method)

/**
 * Where each of the report's image loader hooks goes. These only add report lines behind Log
 * diagnostics, so one whose class or method is gone, is static, has no code, or has something
 * jumping to its first instruction is left out instead of failing SIM spoof. TikTok Lite has the
 * DNS cache but neither the image request nor the URL dispatch.
 */
internal fun planImageRouteHooks(classOf: (String) -> ClassDef?): List<ImageRouteHook> = IMAGE_ROUTE_SPECS.mapNotNull { spec ->
    val method = classOf(spec.owner)?.methods?.singleOrNull { spec.matches(it) } ?: return@mapNotNull null
    if (AccessFlags.STATIC.isSet(method.accessFlags)) return@mapNotNull null
    val implementation = method.implementation ?: return@mapNotNull null
    val first = MutableMethodImplementation(implementation).instructions.firstOrNull() ?: return@mapNotNull null
    if (first.location.labels.isNotEmpty()) null else ImageRouteHook(spec, method)
}

/** Hands the parameters to the extension first thing, before the method reads or changes them. */
internal fun MutableMethod.writeImageRouteHook(spec: ImageRouteSpec) {
    // p0 (this) sits right under the parameters, each of which takes one register here.
    val first = implementation!!.registerCount - spec.parameters.size - 1 + spec.from
    addInstruction(
        0,
        "invoke-static/range { v$first .. v${first + spec.count - 1} }, $IMAGE_ROUTES_DESCRIPTOR->${spec.bridge}",
    )
}
