package app.morphe

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the README's Privacy section says about the extension, held to its source: which web
 * addresses the code names, and the four places that open a connection by themselves.
 *
 * <p>Comments don't count. Licence headers and design notes name hosts the code never contacts,
 * so string literals and code are read apart first, which also stops the `//` inside a URL from
 * being taken for a comment.
 */
class ExtensionHostsTest {
    @Test
    fun `the extension names only the hosts the README lists`() {
        val found = sortedMapOf<String, MutableSet<String>>()
        for ((path, source) in sources()) {
            for (literal in split(source).first) {
                URL.findAll(literal).forEach { found.getOrPut(it.groupValues[1].lowercase()) { sortedSetOf() } += path }
            }
        }
        assertTrue("found no web address at all, so this compares nothing: $found", "github.com" in found)
        val others = found.filterKeys { it !in ALLOWED_HOSTS }
        assertTrue(
            "The extension names hosts the README's Privacy section doesn't list. Take them out, or " +
                "add them here and to that section:\n" +
                others.entries.joinToString("\n") { "${it.key}: ${it.value.joinToString()}" },
            others.isEmpty(),
        )
    }

    @Test
    fun `only the media transport, the proxy check, the proxy relay and the update check open connections themselves`() {
        val openers = sources().filter { (_, source) -> NETWORK.containsMatchIn(split(source).second) }
            .map { it.first }.toSortedSet()
        assertEquals(
            "The README says the extension goes online by itself only through the media transport, " +
                "Network proxy's check that the proxy answers, the loopback relay that signs in to a " +
                "proxy with a password and the opt-in check for a newer Metra release. These files " +
                "open connections",
            OPENERS.toSortedSet(),
            openers,
        )
    }

    @Test
    fun `strings and code are read apart`() {
        val (literals, code) = split(
            "String a = \"https://example.org/x\"; // HttpURLConnection\n" +
                "/* Socket */ char c = '\"'; String d = \"new Socket(\";"
        )
        assertEquals(listOf("https://example.org/x", "new Socket("), literals)
        assertFalse("a comment or a string was read as code: $code", NETWORK.containsMatchIn(code))
    }

    /** Every Java source file under an extension's `src/main`, by path from the repository root. */
    private fun sources(): List<Pair<String, String>> {
        val repo = if (File("src/main/kotlin").isDirectory) File("..") else File(".")
        val extensions = File(repo, "extensions")
        assertTrue("could not find the extension sources from ${File(".").absolutePath}", extensions.isDirectory)
        return extensions.walkTopDown()
            .filter { it.isFile && it.extension == "java" && "/src/main/" in it.invariantSeparatorsPath }
            .map { it.relativeTo(repo).invariantSeparatorsPath to it.readText() }
            .sortedBy { it.first }
            .toList()
    }

    /** The string literals of [source], and its code with comments and literals taken out. */
    private fun split(source: String): Pair<List<String>, String> {
        val literals = mutableListOf<String>()
        val code = StringBuilder()
        var i = 0
        while (i < source.length) {
            when {
                source.startsWith("//", i) -> i = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                source.startsWith("/*", i) -> i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                source.startsWith("\"\"\"", i) -> {
                    val end = source.indexOf("\"\"\"", i + 3).let { if (it < 0) source.length else it }
                    literals += source.substring(i + 3, end)
                    i = end + 3
                }
                source[i] == '"' || source[i] == '\'' -> {
                    val quote = source[i]
                    var j = i + 1
                    while (j < source.length && source[j] != quote) j += if (source[j] == '\\') 2 else 1
                    if (quote == '"') literals += source.substring(i + 1, minOf(j, source.length))
                    code.append(' ')
                    i = j + 1
                }
                else -> code.append(source[i++])
            }
        }
        return literals to code.toString()
    }

    private companion object {
        /** The hosts the README's Privacy section names. */
        val ALLOWED_HOSTS = setOf(
            "github.com", "api.github.com", "ko-fi.com", "gitlab.com", "www.gnu.org", "www.tiktok.com",
            "music.youtube.com", "git.iem.at", "central.sonatype.com", "www.apache.org",
            "accounts.spotify.com", "amp.shazam.com", "localhost", "openfontlicense.org",
            // TikTok's help page for banned accounts, which the settings' suspended account row opens on a tap.
            "support.tiktok.com",
            // Links to other apps in bios: public pages a tap opens in that app or the browser (#549).
            "www.instagram.com", "www.snapchat.com", "www.youtube.com", "x.com", "www.twitch.tv",
            "www.threads.com", "www.facebook.com",
            // TikTok's short link hosts. Copy the full link for short links and Open shared links
            // privately (#613) open them through the media transport for their redirect alone.
            "vm.tiktok.com", "vt.tiktok.com",
        )
        /**
         * The media transport (the client, and the connection it pins to a checked address), and
         * Network proxy's check, which asks the proxy the user set for a greeting or a tunnel and
         * hangs up on the answer, and the relay on the phone's own loopback address that signs
         * TikTok in to a proxy with a password, and Check for Hushfeed updates, which asks
         * api.github.com for the latest release at most once a day after the user turns it on, and
         * Identify the song, which sends a sound's fingerprint to amp.shazam.com only on the
         * gesture (the README's Privacy section names all of them). Open shared links privately
         * (#613) opens nothing itself: its one request for a short link's redirect goes through
         * the media transport's location(), with no cookie for a host that isn't TikTok's API.
         */
        val OPENERS = setOf(
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/download/MediaTransport.java",
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/download/PinnedMediaConnection.java",
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/network/NetworkProxy.java",
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/network/ProxyRelay.java",
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/settings/UpdateNotice.java",
            "extensions/tiktok/src/main/java/app/morphe/extension/tiktok/download/SongRecognition.java",
        )
        val URL = Regex("""(?:https?|wss?)://([A-Za-z0-9.-]+)""")
        val NETWORK = Regex(
            """\b(?:HttpURLConnection|HttpsURLConnection|URLConnection|openConnection|Socket|SSLSocket|""" +
                """OkHttpClient|WebSocket|DatagramSocket)\b"""
        )
    }
}
