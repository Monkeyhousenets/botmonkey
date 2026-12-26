package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.send.PairLine
import com.monkeyhouse.claudebubble.send.Server
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.Base64

/** "My own server" against the real inbox program on 127.0.0.1, with a made-up key and an empty folder. */
class ServerTest {
    companion object {
        // The inbox refuses a token shorter than 32 characters.
        private const val KEY = "made-up-key-for-tests-0123456789abcdef"
        private var inbox: Process? = null
        private var port = 0
        private var program: File? = null
        private val dir: File = Files.createTempDirectory("inbox").toFile()
        private val shots = File(dir, "shots").apply { mkdirs() }

        private fun freePort() = ServerSocket(0).use { it.localPort }

        @BeforeClass @JvmStatic fun start() {
            val found = generateSequence(File("").absoluteFile) { it.parentFile }
                .flatMap { sequenceOf(File(it, "x1/inbox/inbox.py"), File(it, "server/inbox.py")) }
                .firstOrNull { it.isFile } ?: return
            program = found
            port = freePort()
            val token = File(dir, "token").apply { writeText("$KEY\n") }
            inbox = ProcessBuilder("python3", found.path).directory(dir).redirectErrorStream(true)
                .redirectOutput(File(dir, "log")).apply {
                    environment() += mapOf("SCREENS_PORT" to "$port", "SCREENS_DIR" to shots.path,
                        "SCREENS_TOKEN_FILE" to token.path, "SCREENS_NOTIFY_QUEUE" to File(dir, "queue").path)
                }.start()
            repeat(100) { if (Server("http://127.0.0.1:$port", KEY).check().ok) return; Thread.sleep(100) }
            error("the inbox didn't start: " + File(dir, "log").readText())
        }

        @AfterClass @JvmStatic fun stop() {
            inbox?.destroy(); inbox?.waitFor()
            dir.deleteRecursively()
        }
    }

    private val address get() = "http://127.0.0.1:$port"
    private fun server(key: String = KEY): Server { assumeTrue("no inbox program here", inbox != null); return Server(address, key) }
    /** An orange square, 16 px. */
    private fun jpeg() = Base64.getDecoder().decode(
        "/9j/4AAQSkZJRgABAgAAAQABAAD//gAQTGF2YzYwLjMxLjEwMgD/2wBDAAg+Pkk+SVVVVVVVVWRdZGhoaGRkZGRoaGhwcHCDg4Nw" +
        "cHBoaHBwfHyDg4+Tj4eHg4eTk5ubm7q6srLZ2eD/////xABMAAEBAAAAAAAAAAAAAAAAAAAABgEBAQAAAAAAAAAAAAAAAAAABgcQ" +
        "AQAAAAAAAAAAAAAAAAAAAAARAQAAAAAAAAAAAAAAAAAAAAD/wAARCAAQABADASIAAhEAAxEA/9oADAMBAAIRAxEAPwCtAR06f//Z"
    )

    /** Run [act] and return the names of the files it added to the inbox's folder. */
    private fun added(act: () -> Unit): List<File> {
        val before = shots.list()!!.toSet()
        act()
        return shots.listFiles()!!.filter { it.name !in before && it.isFile && !it.name.startsWith(".") && !it.name.startsWith("latest") }
    }

    @Test fun rightKeyConnectsAndSavesNothing() {
        val s = server()
        val new = added {
            val r = s.check()
            assertTrue(r.sentence, r.ok)
            assertEquals("Connected. Shots will go to 127.0.0.1.", r.sentence)
        }
        assertEquals(emptyList<File>(), new)
    }

    @Test fun wrongKeyIsSaidPlainlyAndSendsNothing() {
        val s = server("wrong-key")
        val r = s.check()
        assertFalse(r.ok)
        assertEquals(Server.WRONG_KEY, r.sentence)
        assertFalse(r.sentence.contains("wrong-key"))
        assertEquals(emptyList<File>(), added { assertEquals(403, s.picture(jpeg())) })
        assertEquals("Your server didn't accept the key.", Server.failure(403))
    }

    @Test fun pictureArrivesWithItsWords() {
        val new = added { assertEquals(200, server().picture(jpeg(), "Make this blue, please: 20% ✓")) }
        assertTrue(new.any { it.extension == "jpg" })
        assertEquals("Make this blue, please: 20% ✓", new.first { it.extension == "txt" }.readText().trim())
    }

    @Test fun photoArrivesWithItsLens() {
        val new = added { assertEquals(200, server().picture(jpeg(), kind = Server.KIND_PHOTO, lens = "3x", lensUsed = "lens 5, 3.0x glass, zoom 3.0")) }
        val json = new.first { it.extension == "json" }.readText()
        assertTrue(json, json.contains("photo") && json.contains("3x") && json.contains("lens 5"))
    }

    @Test fun wordsArriveAlone() {
        val new = added { assertEquals(200, server().words("  Just words, naïve ones.  ")) }
        assertEquals("Just words, naïve ones.", new.first { it.extension == "txt" }.readText().trim())
        assertTrue(new.none { it.extension == "jpg" })
    }

    @Test fun nothingThere() {
        val s = Server("http://127.0.0.1:${freePort()}", KEY)
        assertEquals(Server.UNREACHABLE, s.check().sentence)
        assertEquals(0, s.words("hello"))
        assertEquals("Couldn't reach your server.", Server.failure(0))
    }

    /** A made-up web server (GitHubTest's Fake) that answers /health and /upload like this. */
    private fun other(health: Fake.Resp, upload: Fake.Resp = Fake.Resp(200, ""), use: (Server, Fake) -> Unit) = Fake().use { fake ->
        fake.rule { r -> if (r.path == "/health") health else upload }
        use(Server(fake.base, KEY), fake)
    }

    private fun Fake.sawTheKey() = reqs.any { r -> r.headers.values.any { KEY in it } || KEY in r.path || KEY in r.body }

    @Test fun anotherWebsiteNeverSeesTheKey() {
        for (answer in listOf(Fake.Resp(200, "<html>Welcome</html>"), Fake.Resp(404, ""), Fake.Resp(302, "", mapOf("Location" to "/login"))))
            other(answer) { s, fake ->
                assertEquals(Server.NOT_AN_INBOX, s.check().sentence)
                assertFalse(fake.sawTheKey())
            }
        // Says ok to everything, even to an empty upload: not an inbox.
        other(Fake.Resp(200, "ok")) { s, _ -> assertEquals(Server.NOT_AN_INBOX, s.check().sentence) }
    }

    @Test fun aRedirectNeverCarriesTheKeyAway() = Fake().use { elsewhere ->
        elsewhere.rule { Fake.Resp(200, "ok") }
        other(Fake.Resp(200, "ok"), upload = Fake.Resp(307, "", mapOf("Location" to "${elsewhere.base}/upload"))) { s, _ ->
            assertEquals(307, s.words("hello"))
            assertFalse(s.check().ok)
        }
        assertTrue(elsewhere.reqs.isEmpty())
    }

    // Claude's line: the one-time code ----------------------------------------------------------------

    @Test fun codeIsSwappedForTheKey() = Fake().use { fake ->
        fake.rule { r -> if (r.method == "POST" && r.path == "/pair" && r.body == "one-time-code") Fake.Resp(200, KEY) else Fake.Resp(403, "no") }
        assertEquals(KEY, Server.pair(fake.base, "one-time-code").key)
        val old = Server.pair(fake.base, "another-code")
        assertNull(old.key)
        assertEquals(Server.OLD_LINE, old.sentence)
    }

    @Test fun onlyAKeyIsTakenForAKey() {
        for (answer in listOf(Fake.Resp(200, "<html>Welcome to my page</html>"), Fake.Resp(200, ""), Fake.Resp(404, ""), Fake.Resp(302, "", mapOf("Location" to "/login"))))
            Fake().use { fake ->
                fake.rule { answer }
                val p = Server.pair(fake.base, "one-time-code")
                assertNull(p.key)
                assertEquals(Server.NOT_AN_INBOX, p.sentence)
            }
        assertEquals(Server.UNREACHABLE, Server.pair("http://127.0.0.1:${freePort()}", "one-time-code").sentence)
    }

    /** The public copy's inbox makes and swaps lines itself: once each. */
    @Test fun theInboxsOwnLineWorksOnce() {
        val s = server()
        val p = program!!
        assumeTrue("this inbox has no --pair", "--pair" in p.readText())
        val made = ProcessBuilder("python3", p.path, "--pair", "https://shots.example.com").directory(dir)
            .apply { environment()["SCREENS_TOKEN_FILE"] = File(dir, "token").path }.start()
        val line = PairLine.parse(made.inputStream.bufferedReader().readText()) as PairLine.ToServer
        assertEquals("https://shots.example.com", line.address)
        assertEquals(KEY, Server.pair(address, line.code).key)
        assertEquals(Server.OLD_LINE, Server.pair(address, line.code).sentence)
        assertTrue(s.check().ok)
    }

    @Test fun addresses() {
        assertEquals("https://shots.example.com", Server.parse("  https://shots.example.com/ "))
        assertEquals("https://shots.example.com:9520/inbox", Server.parse("https://shots.example.com:9520/inbox/"))
        assertEquals("https://shots.example.com", Server.parse("https://shots.example.com/health"))
        assertEquals("https://shots.example.com", Server.parse("https://shots.example.com/upload"))
        assertEquals("http://127.0.0.1:8930", Server.parse("http://127.0.0.1:8930"))
        for (bad in listOf("", "shots.example.com", "http://shots.example.com", "http://127.0.0.1.example.com", "https://",
            "https://me:secret@example.com", "https://example.com/?key=1", "https://example.com/#a", "ftp://example.com", "https://a b.com"))
            assertNull(bad, Server.parse(bad))
    }

    @Test fun keysAreOnePlainWord() {
        assertTrue(Server.looksLikeKey("aZ09-_=/+"))
        for (bad in listOf("", "two words", "line\nbreak", "naïve")) assertFalse(bad, Server.looksLikeKey(bad))
    }
}
