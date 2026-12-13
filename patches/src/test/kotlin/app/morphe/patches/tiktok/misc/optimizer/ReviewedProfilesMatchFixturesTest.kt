package app.morphe.patches.tiktok.misc.optimizer

import app.morphe.Fixtures
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patches.tiktok.misc.diagnostics.BUILD_DETAILS_ASSET
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/**
 * Every reviewed path set has to describe a build that is actually on the desk.
 *
 * <p>A resource strip refuses a build whose files it has not reviewed: the paths it finds must
 * equal one profile's path set and every byte must hash to what that profile recorded. That
 * check used to run for the first time inside the release receipt, thirty minutes in, and
 * twice on 2026-09-17 it was the receipt that found a hash copied from the wrong build (the
 * core asset set on 46.7.3, then the P2P relay set on 46.9.3). This asks the same question of
 * every fixture APK on the machine in a few seconds, and names the entry that is off. Without
 * a fixture it is skipped rather than passed.
 *
 * <p>An .apkm split bundle is read the way Morphe merges one: every split's entries together.
 * That is the shape issue #9's reporter patched, and all four strips refused it.
 */
class ReviewedProfilesMatchFixturesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val groups = mapOf(
        "core assets" to coreAssetProfiles,
        "creation tools" to studioAssetProfiles,
        "LIVE extras" to liveAssetProfiles,
        "P2P relay" to p2pRelayProfiles,
        "voice tools" to voiceToolsProfiles,
    )

    @Test
    fun `core asset removal preserves Java-loaded content credential and runtime libraries`() {
        val protected = Regex("^lib/[^/]+/lib(tt_c2pa_sdk(_d)?|artlog_monitor)\\.so$")
        val removed = coreAssetProfiles.flatMap { it.files }.map { it.path }.filter(protected::matches)
        assertEquals("Java loads these libraries without a native DT_NEEDED edge (#201)", emptyList<String>(), removed)
    }

    @Test
    fun `every fixture matches one reviewed profile of every strip, byte for byte`() {
        val apks = fixtures()
        val wanted = groups.values.flatten().flatMap { it.files }.map { it.path }.toSet()
        val problems = mutableListOf<String>()
        for (apk in apks) {
            val present = digests(apk) { it in wanted }
            val version = Fixtures.versionOf(apk)
            for ((group, reviewed) in groups) {
                val paths = reviewed.flatMap { it.files }.map { it.path }.toSet()
                val found = present.filterKeys { it in paths }
                // The patch only weighs the profiles that describe this build.
                val profiles = reviewed.filter { it.describes(version) }
                // A build that ships none of a group has to be reviewed as that, an empty profile of its own.
                assertTrue(
                    "$group: ${apk.name} carries none of the reviewed paths",
                    found.isNotEmpty() || profiles.any { it.files.isEmpty() },
                )
                val bySet = profiles.filter { profile -> profile.files.map { it.path }.toSet() == found.keys }
                if (bySet.isEmpty()) {
                    problems += "$group on ${apk.name}: the ${found.size} present paths match no profile's path set " +
                        "(${profiles.joinToString { "${it.label}=${it.files.size}" }})"
                    continue
                }
                val exact = bySet.firstOrNull { profile ->
                    profile.files.all { found[it.path].equals(it.sha256, ignoreCase = true) }
                }
                if (exact == null) {
                    val nearest = bySet.first()
                    val wrong = nearest.files.filter { !found[it.path].equals(it.sha256, ignoreCase = true) }
                    problems += "$group on ${apk.name}: ${nearest.label} lists the right paths but these hashes differ: " +
                        wrong.joinToString { "${it.path} reviewed ${it.sha256.take(12)} actual ${found[it.path]?.take(12)}" }
                }
            }
        }
        assertEquals("reviewed sets that do not describe the fixtures on this machine", emptyList<String>(), problems)
    }

    @Test
    fun `creation tools empty the effect plugins and leave the face model and effect editor whole`() {
        // Emptied, the face model left face effects and Beauty unable to find a face, and an empty
        // effect creator library closed TikTok on All effects (#285). The universal APK carries the
        // effect plugins, and the 47.9.2 split bundle has none left to empty.
        val apks = fixtures()
        assertTrue("no 48.1.3 universal APK and split bundle to compare", apks.map { it.extension }.toSet() == setOf("apk", "apkm"))
        for (apk in apks) {
            val root = temporary.newFolder("creation-${apk.extension}")
            val kept = { path: String -> path.startsWith(FACE_MODEL) || path.endsWith(EFFECT_EDITOR) }
            extract(apk, root) { it in studioNativeFiles || kept(it) }
            val whole = digestsUnder(root, "").filterKeys(kept)
            assertTrue("${apk.name} ships no face model", whole.keys.any { it.startsWith(FACE_MODEL) })
            assertTrue("${apk.name} ships no arm64 effect editor", "lib/arm64-v8a/$EFFECT_EDITOR" in whole)

            val result = stripVerifiedResources(
                root, "creation tools", emptyList(), studioNativeFiles, studioAssetProfiles,
                versionName = Fixtures.versionOf(apk),
            )

            if (apk.extension == "apk") assertTrue("${apk.name}: nothing was emptied", result.files > 0 && !result.alreadyStripped)
            assertEquals("${apk.name}: the face model or effect editor changed", whole, digestsUnder(root, "").filterKeys(kept))
            val libraries = studioNativeFiles.map(root::resolve).filter(File::exists)
            assertEquals(apk.name, result.files, libraries.size)
            libraries.forEach { assertEquals("${apk.name}: ${it.name}", 0L, it.length()) }
        }
    }

    @Test
    fun `LIVE extras leave guest calls, invitations and battle screens whole`() {
        // Emptied, the guest call library threw LibrarianUnsatisfiedLinkError inside every LIVE room,
        // so friends' invitations, co-hosting and joining as a guest stopped working (#382, #132).
        // The match templates draw the battle score bar and the guest names (#107).
        val apks = fixtures()
        assertTrue("no 48.1.3 universal APK and split bundle to compare", apks.map { it.extension }.toSet() == setOf("apk", "apkm"))
        for (apk in apks) {
            val root = temporary.newFolder("live-${apk.extension}")
            val guestCalls = { path: String -> path.endsWith(GUEST_CALL_LIBRARY) || path.startsWith(MATCH_SCREENS) }
            extract(apk, root) { path -> guestCalls(path) || liveAssetDirectories.any { path.startsWith(it) } }
            val whole = digestsUnder(root, "").filterKeys(guestCalls)
            assertTrue("${apk.name} ships no guest call library", whole.keys.any { it.endsWith(GUEST_CALL_LIBRARY) })
            assertTrue("${apk.name} ships no match screens", whole.keys.any { it.startsWith(MATCH_SCREENS) })

            val result = stripVerifiedResources(root, "LIVE extras", liveAssetDirectories, emptyList(), liveAssetProfiles)

            assertTrue("${apk.name}: nothing was emptied", result.files > 0 && !result.alreadyStripped)
            assertEquals("${apk.name}: a guest call or battle file changed", whole, digestsUnder(root, "").filterKeys(guestCalls))
        }
    }

    @Test
    fun `no strip empties a feature dex TikTok loads at start-up`() {
        // Emptying Pitaya's, live cast's or the camera's dex left TikTok's own strings in English (#125).
        val dexes = groups.flatMap { (group, reviewed) ->
            reviewed.flatMap { it.files }.map { it.path }.filter(::isStartupDex).map { "$group: $it" }
        }.distinct()
        assertEquals(emptyList<String>(), dexes)
    }

    @Test
    fun `every fixture's language packs match one reviewed inventory`() {
        val apks = fixtures()
        val problems = mutableListOf<String>()
        for (apk in apks) {
            val files = digests(apk) { it.startsWith(LANGUAGE_PREFIX) }
            val directories = files.keys
                .map { it.removePrefix(LANGUAGE_PREFIX).substringBefore('/').lowercase() }
                .toSet()
            val contract = languageInventories.firstOrNull { it.directories == directories }
            if (contract == null) {
                problems += "${apk.name}: ${directories.size} language directories match no reviewed inventory " +
                    "(${languageInventories.joinToString { it.directories.size.toString() }})"
                continue
            }
            // The same two manifests stripVerifiedLanguagePacks builds.
            val paths = files.keys.sorted()
            val pathManifest = sha256(paths.joinToString("") { "$it\n" }.toByteArray())
            val contentManifest = sha256(paths.joinToString("") { "$it\u0000${files[it]}\n" }.toByteArray())
            if (pathManifest != contract.pathManifestSha256) {
                problems += "${apk.name}: language path manifest $pathManifest is not the reviewed one"
            }
            if (contentManifest !in contract.contentManifestSha256) {
                problems += "${apk.name}: language content manifest $contentManifest is not a reviewed one"
            }
            // Keep-all reads the same inventory off the entry names alone, unpacking nothing (#608).
            val unpacked = temporary.newFolder("entry-names-${apk.extension}")
            val kept = verifyKeptLanguagePacks(files.keys, languageInventories) { path, extract ->
                check(!extract) { "keep-all asked to extract $path" }
                unpacked.resolve(path)
            }
            if (kept.retainedLocales != contract.directories) {
                problems += "${apk.name}: keep-all from entry names reported ${kept.retainedLocales?.size} languages, not the reviewed set"
            }
        }
        assertEquals("language inventories that do not describe the fixtures", emptyList<String>(), problems)
    }

    @Test
    fun `each declared host keeps every native language by default and trims only an explicit list`() {
        Fixtures.forEachDeclared { apk ->
            val root = temporary.newFolder("languages-${Fixtures.versionOf(apk)}")
            val original = digests(apk) { it.startsWith(LANGUAGE_PREFIX) }
            assertTrue("native Turkish is missing from ${apk.name}", original.keys.any { it.startsWith("${LANGUAGE_PREFIX}tr/") })
            val directories = original.keys.map { it.removePrefix(LANGUAGE_PREFIX).substringBefore('/') }.toSet()
            val keptUnpacked = verifyKeptLanguagePacks(original.keys, languageInventories) { path, extract ->
                check(!extract) { "keep-all asked to extract $path" }
                root.resolve(path)
            }
            assertEquals("${apk.name}: keep-all from entry names", directories, keptUnpacked.retainedLocales)
            assertTrue("${apk.name}: keep-all unpacked a language", root.walkTopDown().none(File::isFile))
            ZipFile(apk).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(LANGUAGE_PREFIX) }
                    .forEach { entry ->
                        val file = root.resolve(entry.name)
                        file.parentFile.mkdirs()
                        zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                    }
            }

            // Unpacked by an earlier patch, every pack still stays as it was.
            val keptUnpackedEarlier = verifyKeptLanguagePacks(original.keys, languageInventories) { path, _ -> root.resolve(path) }
            assertEquals(0, keptUnpackedEarlier.files)
            assertEquals(directories, keptUnpackedEarlier.retainedLocales)
            val retained = root.walkTopDown().filter(File::isFile).associate { file ->
                file.relativeTo(root).invariantSeparatorsPath to file.inputStream().use(::sha256)
            }
            assertEquals("${apk.name}: keeping every language changed a native language", original, retained)

            assertTrue(stripVerifiedLanguagePacks(root, "en,tr", languageInventories).files > 0)
            for ((path, digest) in original) {
                val file = root.resolve(path)
                val language = path.removePrefix(LANGUAGE_PREFIX).substringBefore('/')
                if (language == "en" || language == "tr") {
                    assertEquals("${apk.name}: $path changed", digest, file.inputStream().use(::sha256))
                } else {
                    assertEquals("${apk.name}: $path wasn't removed", 0L, file.length())
                }
            }
        }
    }

    /**
     * The patch itself, run by the patcher on each declared host with its default `all` (#608):
     * Build details say every reviewed pack was kept, and no language file was unpacked.
     */
    @Test
    fun `the language patch on its default unpacks no language file on any declared host`() {
        val option = languagePackPurgerPatch.options["locales"]
        option.reset()
        assertEquals("all", option.value)
        Fixtures.forEachDeclared { apk ->
            val entries = ZipFile(apk).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(LANGUAGE_PREFIX) }.map { it.name }.toList()
            }
            assertTrue("${apk.name} has no language packs", entries.isNotEmpty())
            var checked = false
            val probe = patch(name = "keep every language probe") {
                dependsOn(languagePackPurgerPatch)
                execute {
                    val facts = resourceFile(BUILD_DETAILS_ASSET).readLines()
                        .associate { it.substringBefore('=') to it.substringAfter('=') }
                    assertEquals("${apk.name}: Build details", "kept_all", facts["language_packs"])
                    val unpacked = entries.filter { resourceFile(it, false).exists() }
                    assertEquals("${apk.name}: language files unpacked", emptyList<String>(), unpacked)
                    checked = true
                }
            }
            val config = PatcherConfig(apk, temporary.newFolder())
            Patcher(config).use { patcher ->
                patcher += setOf(probe)
                decodeOnRequest(config)
                runBlocking { patcher().collect { result -> result.exception?.let { throw it } } }
            }
            assertTrue("${apk.name}: the probe never ran", checked)
        }
    }

    /**
     * Resources the way Morphe Manager decodes them for a patch bundle: only what a patch asks for.
     * A patch handed to the patcher directly has no bundle, so the patcher decodes every resource
     * before any patch runs and every language file is on disk whatever the patch does. Set after
     * the patches are added, which is where the patcher picks its behaviors from their bundles.
     */
    private fun decodeOnRequest(config: PatcherConfig) {
        // The behaviors are internal to the patcher, so they're reached by name.
        val behavior = Class.forName("app.morphe.patcher.PatcherBehavior")
        val onRequest = behavior.getField("ON_REQUEST_RESOURCE_DECODING").get(null)
        config.javaClass.getMethod("setBehaviors\$morphe_patcher", Set::class.java).invoke(config, setOf(onRequest))
        val uses = config.javaClass.getMethod("uses\$morphe_patcher", behavior)
        assertEquals(true, uses.invoke(config, onRequest))
    }

    /** Every TikTok APK and split bundle in the fixture directory. */
    private fun fixtures(): List<File> = Fixtures.files { it.extension == "apk" || it.extension == "apkm" }

    /**
     * Path to lowercase sha256 for every entry [keep] accepts. For an .apkm, the entries of every
     * split inside it, as a merge would lay them out; a path two splits disagree on fails.
     */
    private fun digests(apk: File, keep: (String) -> Boolean): Map<String, String> {
        val result = mutableMapOf<String, String>()
        fun add(name: String, stream: InputStream) {
            val hash = sha256(stream)
            val previous = result.put(name, hash)
            check(previous == null || previous == hash) { "${apk.name}: two splits carry different $name" }
        }
        ZipFile(apk).use { zip ->
            if (apk.extension != "apkm") {
                zip.entries().asSequence().filter { !it.isDirectory && keep(it.name) }
                    .forEach { entry -> zip.getInputStream(entry).use { add(entry.name, it) } }
                return result
            }
            zip.entries().asSequence().filter { it.name.endsWith(".apk") }.forEach { split ->
                ZipInputStream(zip.getInputStream(split)).use { inner ->
                    while (true) {
                        val entry = inner.nextEntry ?: break
                        if (!entry.isDirectory && keep(entry.name)) add(entry.name, inner)
                    }
                }
            }
        }
        return result
    }

    /** Writes every entry [keep] accepts under [root], from every split of an .apkm. */
    private fun extract(apk: File, root: File, keep: (String) -> Boolean) {
        fun write(name: String, stream: InputStream) {
            val file = root.resolve(name)
            file.parentFile.mkdirs()
            file.outputStream().use { stream.copyTo(it) }
        }
        ZipFile(apk).use { zip ->
            if (apk.extension != "apkm") {
                zip.entries().asSequence().filter { !it.isDirectory && keep(it.name) }
                    .forEach { entry -> zip.getInputStream(entry).use { write(entry.name, it) } }
                return
            }
            zip.entries().asSequence().filter { it.name.endsWith(".apk") }.forEach { split ->
                ZipInputStream(zip.getInputStream(split)).use { inner ->
                    while (true) {
                        val entry = inner.nextEntry ?: break
                        if (!entry.isDirectory && keep(entry.name)) write(entry.name, inner)
                    }
                }
            }
        }
    }

    private fun digestsUnder(root: File, prefix: String): Map<String, String> =
        root.walkTopDown().filter(File::isFile)
            .map { it.relativeTo(root).invariantSeparatorsPath to it }
            .filter { (path, _) -> path.startsWith(prefix) }
            .associate { (path, file) -> path to file.inputStream().use(::sha256) }

    private fun sha256(stream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val LANGUAGE_PREFIX = "assets/strings#lang_"
        const val FACE_MODEL = "assets/model/ttfacemodel/"
        const val EFFECT_EDITOR = "libEffectCreatorJni.so"
        const val GUEST_CALL_LIBRARY = "liblink_mic_sdk.so"
        const val MATCH_SCREENS = "assets/offline/tiktok_live_tt_live_lynx_match_component_container/"
    }
}
