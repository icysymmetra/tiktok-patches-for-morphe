/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.interaction.backgroundplay

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.launcherOnCreates
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.isTikTokLite
import app.morphe.util.addInstruction
import app.morphe.util.addInstructions
import app.morphe.util.cloneMutable
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.readOnly
import app.morphe.util.releaseResourceTable
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.w3c.dom.Document
import org.w3c.dom.Element

internal const val LITE_EXTENSION = "Lapp/morphe/extension/tiktok/misc/LiteBackgroundPlay;"
internal const val LITE_BACKGROUND_PLAY_SERVICE = "app.morphe.extension.tiktok.misc.LiteBackgroundPlayService"

/**
 * TikTok Lite's two feed fragments (#611): the mini feed and the home feed, which Lite's other
 * feeds extend. Each pauses the feed's player as it pauses or hides, and that
 * pause is all that stops a video when Lite leaves the screen.
 */
internal val LITE_FEED_FRAGMENTS = listOf(
    "Lcom/ss/android/ugc/aweme/minilite/feed/FeedFragment;",
    "Lcom/ss/android/ugc/aweme/main/homepage/fragment/FeedFragment;",
)

private val LITE_BACKGROUND_PLAY_PERMISSIONS = listOf(
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
)

/** One pause of the feed's player in one of [LITE_FEED_FRAGMENTS]. */
internal data class LitePauseSite(
    val owner: String,
    val method: Method,
    val index: Int,
    val register: Int,
    val player: String,
)

/**
 * Whether [type] is Lite's player: a public interface declaring pause, resume and setLoop, which
 * keep their own names in Lite 47.8.2 where the rest of the interface's are made up.
 */
internal fun isLitePlayer(type: String, classDefOf: (String) -> ClassDef?): Boolean {
    val player = classDefOf(type) ?: return false
    if (!AccessFlags.INTERFACE.isSet(player.accessFlags) || !AccessFlags.PUBLIC.isSet(player.accessFlags)) return false
    fun declares(name: String, parameters: List<String>) = player.methods.any { method ->
        method.name == name && method.returnType == "V" &&
            method.parameterTypes.map(CharSequence::toString) == parameters
    }
    return declares("pause", emptyList()) && declares("resume", emptyList()) && declares("setLoop", listOf("Z"))
}

/** Every pause of Lite's player in its feed fragments, in the order they sit. */
internal fun litePauseSites(classDefOf: (String) -> ClassDef?): List<LitePauseSite> {
    val players = mutableMapOf<String, Boolean>()
    return LITE_FEED_FRAGMENTS.flatMap { type ->
        val owner = classDefOf(type) ?: return@flatMap emptyList()
        owner.methods.map(Method::readOnly).flatMap { method ->
            val instructions = method.implementation?.instructions?.toList() ?: emptyList()
            instructions.withIndex().mapNotNull { (index, instruction) ->
                if (instruction.opcode != Opcode.INVOKE_INTERFACE && instruction.opcode != Opcode.INVOKE_INTERFACE_RANGE) {
                    return@mapNotNull null
                }
                val call = instruction.getReference<MethodReference>() ?: return@mapNotNull null
                if (call.name != "pause" || call.returnType != "V" || call.parameterTypes.isNotEmpty()) return@mapNotNull null
                val player = call.definingClass
                if (!players.getOrPut(player) { isLitePlayer(player, classDefOf) }) return@mapNotNull null
                val register = when (instruction) {
                    is FiveRegisterInstruction -> instruction.registerC
                    is RegisterRangeInstruction -> instruction.startRegister
                    else -> return@mapNotNull null
                }
                LitePauseSite(type, method, index, register, player)
            }
        }
    }
}

/**
 * The call that takes a pause's place: the same player handed to the extension, which pauses it
 * at once unless the switch is on and Lite is leaving the screen. A range form, so a register
 * above v15 fits.
 */
internal fun litePauseHook(register: Int) =
    "invoke-static/range { v$register .. v$register }, $LITE_EXTENSION->pause(Ljava/lang/Object;)V"

/** Follows Lite's screens from the main screen's onCreate, before Lite's own code runs. */
internal const val LITE_FOLLOW_HOOK = "invoke-static/range { p0 .. p0 }, $LITE_EXTENSION->follow(Landroid/app/Activity;)V"

/** A bridge body: [stub]'s Object, cast to Lite's [player], and the player's own [call]. */
internal fun litePlayerBridge(stub: Method, player: String, call: String): MutableMethod =
    stub.cloneMutable().apply {
        addInstructions(
            0,
            """
                check-cast p0, $player
                invoke-interface { p0 }, $player->$call()V
                return-void
            """,
        )
    }

/**
 * Keep playing in the background on TikTok Lite (#611). Lite has none of TikTok's background
 * play: no `background_play_enable` gate for the patch to turn on, no background session for a
 * feed video and no background play row in its long-press menu. What stops the video is its feed
 * pausing the player, so each of those pauses goes through the extension, which lets the player
 * play on when Lite leaves the screen and shows a notification of its own to pause or close it.
 */
internal fun keepLitePlaying() {
    val player = hookLiteFeedPauses()

    val extension = mutableClassDefBy(LITE_EXTENSION)
    val pauseStub = extension.methods.filter { it.name == "pausePlayer" }
        .singleOrPatchException("Keep playing in the background: extension bridge pausePlayer")
    val resumeStub = extension.methods.filter { it.name == "resumePlayer" }
        .singleOrPatchException("Keep playing in the background: extension bridge resumePlayer")
    listOf(pauseStub to "pause", resumeStub to "resume").forEach { (stub, call) ->
        val bridge = litePlayerBridge(stub, player, call)
        extension.methods.remove(stub)
        extension.methods.add(bridge)
    }

    followLiteScreens()
    SettingsStatusLoadFingerprint.method.addInstruction(
        0,
        "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableLiteBackgroundPlay()V",
    )
}

/** Hands each pause of the feed's player in Lite's feed fragments to the extension. Lite's player interface. */
internal fun hookLiteFeedPauses(): String {
    val sites = litePauseSites { classDefByOrNull(it) }
    if (sites.isEmpty()) {
        throw PatchException("Keep playing in the background: no pause of the feed's player was found in TikTok Lite's feed.")
    }
    val player = sites.map { it.player }.distinct().singleOrNull()
        ?: throw PatchException("Keep playing in the background: TikTok Lite's feed pauses more than one kind of player.")
    // One instruction for one of the same size, so no other site's index moves.
    sites.forEach { site ->
        mutableClassDefBy(site.owner).findMutableMethodOf(site.method).replaceInstruction(site.index, litePauseHook(site.register))
    }
    println("[Background play] TikTok Lite: hooked ${sites.size} pauses of the feed's player in ${sites.map { it.owner }.distinct().size} feed fragments.")
    return player
}

/** Follows Lite's screens from whichever main screen Lite opens first. */
internal fun followLiteScreens() {
    launcherOnCreates(AppCompatibilities.TIKTOK_LITE_PACKAGE).forEach { onCreate ->
        onCreate.addInstruction(0, LITE_FOLLOW_HOOK)
    }
}

/**
 * Declares the media notification's service (#611): a foreground service of type mediaPlayback,
 * which Android requires to keep an app playing with none of its screens showing, and the two
 * permissions it needs on Android 14 and later (Lite already holds both; they are added only when
 * a build lacks them).
 */
internal fun declareLiteBackgroundPlay(xml: Document) {
    val manifest = xml.documentElement
    val declared = (0 until xml.getElementsByTagName("uses-permission").length)
        .map { (xml.getElementsByTagName("uses-permission").item(it) as Element).getAttribute("android:name") }
        .toSet()
    LITE_BACKGROUND_PLAY_PERMISSIONS.filter { it !in declared }.forEach { permission ->
        val element = xml.createElement("uses-permission")
        element.setAttribute("android:name", permission)
        manifest.insertBefore(element, manifest.firstChild)
    }
    val application = xml.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("Keep playing in the background: the manifest has no application")
    val named = (0 until application.childNodes.length)
        .mapNotNull { application.childNodes.item(it) as? Element }
        .any { it.getAttribute("android:name") == LITE_BACKGROUND_PLAY_SERVICE }
    if (named) return
    val service = xml.createElement("service")
    service.setAttribute("android:name", LITE_BACKGROUND_PLAY_SERVICE)
    service.setAttribute("android:exported", "false")
    service.setAttribute("android:foregroundServiceType", "mediaPlayback")
    application.appendChild(service)
}

/** Declares the notification's service in TikTok Lite's manifest, and leaves TikTok's alone. */
internal val liteBackgroundPlayManifestPatch = patch {
    execute {
        if (!isTikTokLite(packageMetadata.packageName)) return@execute
        document("AndroidManifest.xml").use { xml -> declareLiteBackgroundPlay(xml) }
        releaseResourceTable()
    }
}
