package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.github.GitHub.Kind
import com.monkeyhouse.claudebubble.github.GitHub.Outcome
import com.monkeyhouse.claudebubble.github.Ids
import com.monkeyhouse.claudebubble.github.Json
import com.monkeyhouse.claudebubble.github.Repo
import com.monkeyhouse.claudebubble.github.UrlHttp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDateTime
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The GitHub test app's sending (github/GitHub.kt) against a fake GitHub on 127.0.0.1: paths, ids, request
 * bodies, the public-repo refusal, step order, retries and the token never showing up in any text.
 * The token here is made up; no real GitHub is called.
 */
class GitHubTest {
    private val token = "made-up-test-token-not-real-0000"
    private val repo = Repo.parse("example/monkey-shots")!!
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
    private val now = 1_800_000_000_000L
    private val fake = Fake()
    private val slept = mutableListOf<Long>()
    /** Every sentence and step name the code produced, to check none of them carries the token. */
    private val texts = mutableListOf<String>()

    @After fun close() {
        fake.close()
        for (t in texts) assertFalse("token leaked into: $t", t.contains(token) || t.contains("not-real-0000"))
    }

    private fun gh(http: GitHub.Http = UrlHttp(connectMs = 2000, readMs = 2000), base: String = fake.base) =
        GitHub(token, base, http, sleep = { slept += it }).also { texts += it.toString() }

    private fun item(kind: Kind = Kind.SCREENSHOT, words: String = "", marked: Boolean = true, lens: String? = null) =
        GitHub.Item(kind, "2026-12-21", "1929-k7q", if (kind == Kind.WORDS) null else jpeg, words, lens, marked)

    private fun send(g: GitHub, i: GitHub.Item, checkedAt: Long = now - 1000, from: Int = 0): Outcome =
        g.send(i, repo, 7, checkedAt, now, from) { texts += it }.also { texts += sentence(it) }

    private fun sentence(o: Outcome) = when (o) {
        is Outcome.Sent -> "sent ${o.told}"
        is Outcome.SavedNotTold -> o.sentence + " " + o.why
        is Outcome.NotSent -> o.sentence
    }

    private fun calls() = fake.reqs.map { "${it.method} ${it.path}" }

    // Ids and paths ------------------------------------------------------------------------------

    @Test fun idIsShortTimePlusThreeCharacters() {
        val t = LocalDateTime.of(2026, 12, 21, 19, 29, 5)
        assertEquals("2026-12-21", Ids.date(t))
        val id = Ids.id(t, Random(1))
        assertTrue(id, Regex("1929-[a-z2-9]{3}").matches(id))
        // Never a long run of digits after the time (no 0, 1, l, o, i to misread).
        repeat(200) { assertTrue(Regex("\\d{4}-[abcdefghjkmnpqrstuvwxyz2-9]{3}").matches(Ids.id(t))) }
    }

    @Test fun pathsForEachKind() {
        fun paths(i: GitHub.Item) = gh().plan(i).map { if (it is GitHub.Step.Put) it.path else "comment" }
        val f = "shots/2026-12-21/1929-k7q"
        assertEquals(listOf("$f.jpg", "comment"), paths(item()))
        assertEquals(listOf("$f.jpg", "$f.txt", "comment"), paths(item(words = "the red one")))
        assertEquals(listOf("$f.jpg"), paths(item(marked = false)))
        assertEquals(listOf("$f.jpg", "$f.txt", "comment"), paths(item(marked = false, words = "hi")))
        assertEquals(listOf("$f.jpg", "$f.json", "comment"), paths(item(Kind.PHOTO, lens = "1x")))
        assertEquals(listOf("$f.txt", "$f.json", "comment"), paths(item(Kind.WORDS, words = "just words")))
    }

    @Test fun sideFilesMatchTheInbox() {
        val g = gh()
        val photo = g.plan(item(Kind.PHOTO, lens = "1x"))[1] as GitHub.Step.Put
        assertEquals(mapOf("kind" to "photo", "lens" to "1x"), Json.parse(String(photo.bytes)))
        val words = g.plan(item(Kind.WORDS, words = "hello"))
        assertEquals("hello\n", String((words[0] as GitHub.Step.Put).bytes))
        assertEquals(mapOf("kind" to "words"), Json.parse(String((words[1] as GitHub.Step.Put).bytes)))
    }

    @Test fun commentNamesThePictureAndNeverTheWords() {
        val g = gh()
        assertEquals("BotMonkey: new screenshot, shots/2026-12-21/1929-k7q.jpg", g.commentFor(item(words = "secret plan")))
        assertEquals("BotMonkey: new photo, shots/2026-12-21/1929-k7q.jpg", g.commentFor(item(Kind.PHOTO)))
        assertEquals("BotMonkey: new words, shots/2026-12-21/1929-k7q.txt", g.commentFor(item(Kind.WORDS, words = "secret")))
        val c = g.plan(item(words = "secret plan")).last() as GitHub.Step.Comment
        assertFalse(c.body.contains("secret"))
    }

    // Requests on the wire ------------------------------------------------------------------------

    @Test fun sendsFilesThenCommentWithTheRightBodiesAndHeaders() {
        val o = send(gh(), item(words = "My own words"))
        assertTrue(o is Outcome.Sent && o.told)
        val f = "/repos/example/monkey-shots/contents/shots/2026-12-21/1929-k7q"
        assertEquals(listOf("PUT $f.jpg", "PUT $f.txt", "POST /repos/example/monkey-shots/issues/7/comments"), calls())
        val put = Json.parse(fake.reqs[0].body) as Map<*, *>
        assertEquals(setOf("message", "content"), put.keys)
        assertEquals("BotMonkey 1929-k7q", put["message"])
        assertTrue(Base64.getDecoder().decode(put["content"] as String).contentEquals(jpeg))
        val txt = Json.parse(fake.reqs[1].body) as Map<*, *>
        assertEquals("My own words\n", String(Base64.getDecoder().decode(txt["content"] as String)))
        assertEquals(mapOf("body" to "BotMonkey: new screenshot, shots/2026-12-21/1929-k7q.jpg"), Json.parse(fake.reqs[2].body))
        for (r in fake.reqs) {
            assertEquals("Bearer $token", r.headers["authorization"])
            assertEquals("application/vnd.github+json", r.headers["accept"])
            assertEquals("2022-11-28", r.headers["x-github-api-version"])
        }
    }

    @Test fun plainTapIsSavedWithNoComment() {
        val o = send(gh(), item(marked = false))
        assertTrue(o is Outcome.Sent && !o.told)
        assertEquals(listOf("PUT /repos/example/monkey-shots/contents/shots/2026-12-21/1929-k7q.jpg"), calls())
    }

    @Test fun photoAndWordsAlone() {
        send(gh(), item(Kind.PHOTO, lens = "3x"))
        send(gh(), GitHub.Item(Kind.WORDS, "2026-12-21", "1930-abc", words = "only words"))
        val f = "/repos/example/monkey-shots/contents/shots/2026-12-21"
        assertEquals(listOf("PUT $f/1929-k7q.jpg", "PUT $f/1929-k7q.json", "POST /repos/example/monkey-shots/issues/7/comments",
            "PUT $f/1930-abc.txt", "PUT $f/1930-abc.json", "POST /repos/example/monkey-shots/issues/7/comments"), calls())
    }

    // Checking ------------------------------------------------------------------------------------

    @Test fun checkPassesForAPrivateRepoAndOpenPr() {
        val c = gh().check(repo, 7).also { texts += it.sentence }
        assertTrue(c.ok)
        assertEquals("Connected. Shots will go to example/monkey-shots, pull request #7.", c.sentence)
        assertEquals(listOf("GET /repos/example/monkey-shots", "GET /repos/example/monkey-shots/pulls/7"), calls())
    }

    @Test fun publicRepoIsRefused() {
        fake.private = false
        val c = gh().check(repo, 7).also { texts += it.sentence }
        assertFalse(c.ok)
        assertEquals("This repo is public. Choose a private one so nobody else can see your shots.", c.sentence)
        assertEquals(listOf("GET /repos/example/monkey-shots"), calls())
    }

    @Test fun privateMissingCountsAsPublic() {
        fake.rule { r -> if (r.path == "/repos/example/monkey-shots") Fake.Resp(200, "{\"full_name\":\"example/monkey-shots\"}") else null }
        assertEquals(GitHub.PUBLIC, gh().check(repo, 7).sentence)
    }

    @Test fun plainSentencesFor401_403_404() {
        for ((code, want) in listOf(401 to GitHub.BAD_TOKEN, 403 to GitHub.cantOpen(repo), 404 to GitHub.cantOpen(repo))) {
            fake.rules.clear(); fake.reqs.clear()
            fake.rule { Fake.Resp(code, "{\"message\":\"nope\"}") }
            val c = gh().check(repo, 7).also { texts += it.sentence }
            assertFalse(c.ok); assertEquals(want, c.sentence)
        }
        assertEquals("GitHub didn't accept the token. Make a new one, paste it, and check again.", GitHub.BAD_TOKEN)
        assertEquals("This token can't open monkey-shots. Make a new one and pick monkey-shots this time. You can delete the old token on GitHub.",
            GitHub.cantOpen(repo))
    }

    /** The repo opened, so a no on the pull request is about a permission, not the wrong repo. */
    @Test fun rightRepoButMayNotComment() {
        fake.rule { r -> if (r.path.endsWith("/pulls/7")) Fake.Resp(403, "{\"message\":\"Resource not accessible\"}") else null }
        assertEquals(GitHub.NEED_PULLS, gh().check(repo, 7).sentence)
    }

    @Test fun whenANewTokenIsNeeded() {
        for (s in listOf(GitHub.cantOpen(repo), GitHub.BAD_TOKEN, GitHub.NEED_CONTENTS, GitHub.NEED_PULLS)) assertTrue(s, GitHub.needsNewToken(s, repo))
        for (s in listOf(GitHub.sameToken(repo), GitHub.NO_NETWORK, GitHub.RATE_LIMITED, GitHub.connected(repo, 7))) assertFalse(s, GitHub.needsNewToken(s, repo))
    }

    /** A token that worked and then expired or lost a permission: the app must stop saying it is connected. */
    @Test fun aRefusedTokenIsNoticed() {
        fun refused(o: GitHub.Outcome) = GitHub.refusedToken(o, repo)
        assertEquals(GitHub.BAD_TOKEN, refused(GitHub.Outcome.NotSent(GitHub.BAD_TOKEN)))
        assertEquals(GitHub.cantOpen(repo), refused(GitHub.Outcome.NotSent(GitHub.cantOpen(repo))))
        assertEquals(GitHub.NEED_PULLS, refused(GitHub.Outcome.SavedNotTold("Saved.", GitHub.NEED_PULLS, 1)))
        assertNull(refused(GitHub.Outcome.NotSent(GitHub.NO_NETWORK)))
        assertNull(refused(GitHub.Outcome.NotSent(GitHub.RATE_LIMITED)))
        assertNull(refused(GitHub.Outcome.Sent(true)))
        fake.rule { Fake.Resp(401, "{}") }
        assertEquals(GitHub.BAD_TOKEN, refused(send(gh(), item())))
    }

    /** Too many requests, GitHub's own trouble, a locked pull request: a good token must not be thrown away. */
    @Test fun otherTroubleIsNotTheToken() {
        for (answer in listOf(
            Fake.Resp(403, "{\"message\":\"You have exceeded a secondary rate limit.\"}"),
            Fake.Resp(429, "{\"message\":\"API rate limit exceeded\"}"),
            Fake.Resp(403, "{\"message\":\"Repository was archived so is read-only.\"}"),
            Fake.Resp(500, "{}"), Fake.Resp(503, "{}"),
        )) for (method in listOf("GET", "PUT", "POST")) {
            fake.rules.clear()
            fake.rule { r -> if (r.method == method) answer else null }
            val old = now - GitHub.CHECK_FRESH_MS - 1  // so the repo is asked again first
            assertNull("$method ${answer.code}", GitHub.refusedToken(send(gh(), item(), checkedAt = old), repo))
            if (method == "GET") assertFalse(GitHub.needsNewToken(gh().check(repo, 7).sentence, repo))
        }
    }

    @Test fun missingOrClosedPullRequest() {
        fake.rule { r -> if (r.path.endsWith("/pulls/7")) Fake.Resp(404, "{}") else null }
        assertEquals("Pull request #7 doesn't exist in example/monkey-shots.", gh().check(repo, 7).sentence)
        fake.rules.clear()
        fake.rule { r -> if (r.path.endsWith("/pulls/7")) Fake.Resp(200, "{\"state\":\"closed\",\"merged\":true}") else null }
        assertEquals("Pull request #7 in example/monkey-shots is closed. Choose an open one.", gh().check(repo, 7).sentence)
    }

    @Test fun nothingSendsUntilChecked() {
        val o = send(gh(), item(), checkedAt = 0)
        assertEquals(GitHub.NOT_CHECKED, (o as Outcome.NotSent).sentence)
        assertTrue(fake.reqs.isEmpty())
    }

    @Test fun staleCheckAsksPrivateAgainAndRefusesARepoMadePublic() {
        fake.private = false
        val o = send(gh(), item(), checkedAt = now - GitHub.CHECK_FRESH_MS - 1)
        assertTrue(o is Outcome.NotSent && o.refusedPublic)
        assertEquals(listOf("GET /repos/example/monkey-shots"), calls())
        fake.reqs.clear(); fake.private = true
        assertTrue(send(gh(), item(), checkedAt = now - GitHub.CHECK_FRESH_MS - 1) is Outcome.Sent)
        assertEquals("GET /repos/example/monkey-shots", calls().first())
        // A fresh check doesn't ask again.
        fake.reqs.clear()
        send(gh(), item())
        assertFalse(calls().contains("GET /repos/example/monkey-shots"))
    }

    // Failures and retries ------------------------------------------------------------------------

    @Test fun failedStepIsRetriedAloneWithNoDuplicates() {
        var failed = false
        fake.rule { r -> if (r.method == "PUT" && r.path.endsWith(".txt") && !failed) { failed = true; Fake.Resp(502, "{}") } else null }
        assertTrue(send(gh(), item(words = "w")) is Outcome.Sent)
        val f = "/repos/example/monkey-shots/contents/shots/2026-12-21/1929-k7q"
        assertEquals(listOf("PUT $f.jpg", "PUT $f.txt", "PUT $f.txt", "POST /repos/example/monkey-shots/issues/7/comments"), calls())
        assertEquals(listOf(1000L), slept)
    }

    @Test fun commentThatKeepsFailingSaysSavedButNotToldThenResumes() {
        fake.rule { r -> if (r.method == "POST") Fake.Resp(500, "{}") else null }
        val o = send(gh(), item(words = "w"))
        assertTrue(o is Outcome.SavedNotTold)
        o as Outcome.SavedNotTold
        assertEquals("Your shot was saved, but Claude wasn't told.", o.sentence)
        assertEquals(2, o.next)
        assertEquals(4, calls().count { it.startsWith("POST") })  // once, then after each of the 3 waits
        assertEquals(1, calls().count { it.endsWith(".jpg") })
        // Later, from the failed step only.
        fake.rules.clear(); fake.reqs.clear()
        assertTrue(send(gh(), item(words = "w"), from = o.next) is Outcome.Sent)
        assertEquals(listOf("POST /repos/example/monkey-shots/issues/7/comments"), calls())
    }

    @Test fun firstFileFailingIsNotSent() {
        fake.rule { r -> if (r.method == "PUT") Fake.Resp(500, "{}") else null }
        val o = send(gh(), item())
        assertTrue(o is Outcome.NotSent)
        assertTrue(calls().none { it.startsWith("POST") })
    }

    @Test fun conflict409IsRetriedAfterAShortWait() {
        var n = 0
        fake.rule { r -> if (r.method == "PUT" && n++ == 0) Fake.Resp(409, "{\"message\":\"conflict\"}") else null }
        assertTrue(send(gh(), item()) is Outcome.Sent)
        assertEquals(2, calls().count { it.startsWith("PUT") })
        assertEquals(listOf(1000L), slept)
    }

    @Test fun forbiddenWritesNameTheMissingPermission() {
        fake.rule { r -> if (r.method == "PUT") Fake.Resp(403, "{\"message\":\"Resource not accessible\"}") else null }
        assertEquals("GitHub wouldn't let the token save files. It needs Contents: Read and write.",
            (send(gh(), item()) as Outcome.NotSent).sentence)
        fake.rules.clear(); fake.reqs.clear()
        fake.rule { r -> if (r.method == "POST") Fake.Resp(403, "{\"message\":\"Resource not accessible\"}") else null }
        val o = send(gh(), item()) as Outcome.SavedNotTold
        assertEquals("GitHub wouldn't let the token comment. It needs Pull requests: Read and write.", o.why)
        assertEquals(1, calls().count { it.startsWith("POST") })  // a 403 is not retried
    }

    @Test fun lostAnswerThatWorkedIsNotSentAgain() {
        // The fake saves the file, then answers too late: the phone can't know it worked, so it looks.
        var slow = true
        fake.rule { r -> if (r.method == "PUT" && slow) { slow = false; fake.save(r); Thread.sleep(900); Fake.Resp(201, "{}") } else null }
        val o = send(gh(UrlHttp(connectMs = 2000, readMs = 300)), item(words = "w"))
        assertTrue(sentence(o), o is Outcome.Sent)
        val f = "/repos/example/monkey-shots/contents/shots/2026-12-21/1929-k7q"
        assertEquals(listOf("PUT $f.jpg", "GET $f.jpg", "PUT $f.txt", "POST /repos/example/monkey-shots/issues/7/comments"), calls())
    }

    @Test fun lostAnswerThatDidNotWorkIsTriedAgain() {
        var slow = true
        fake.rule { r -> if (r.method == "PUT" && slow) { slow = false; Thread.sleep(900); Fake.Resp(500, "{}") } else null }
        assertTrue(send(gh(UrlHttp(connectMs = 2000, readMs = 300)), item()) is Outcome.Sent)
        val f = "/repos/example/monkey-shots/contents/shots/2026-12-21/1929-k7q"
        assertEquals(listOf("PUT $f.jpg", "GET $f.jpg", "PUT $f.jpg", "POST /repos/example/monkey-shots/issues/7/comments"), calls())
    }

    @Test fun lostCommentAnswerIsCheckedBeforePostingAgain() {
        var slow = true
        fake.rule { r -> if (r.method == "POST" && slow) { slow = false; fake.save(r); Thread.sleep(900); Fake.Resp(201, "{}") } else null }
        assertTrue(send(gh(UrlHttp(connectMs = 2000, readMs = 300)), item()) is Outcome.Sent)
        assertEquals(1, calls().count { it.startsWith("POST") })
        assertEquals(1, fake.comments.size)
        assertTrue(calls().last().startsWith("GET /repos/example/monkey-shots/issues/7/comments?since="))
    }

    @Test fun noNetworkSaysSo() {
        val dead = GitHub(token, "http://127.0.0.1:1", UrlHttp(500, 500), sleep = { slept += it })
        val c = dead.check(repo, 7).also { texts += it.sentence }
        assertEquals(GitHub.NO_NETWORK, c.sentence)
        assertEquals(GitHub.NO_NETWORK, (send(dead, item()) as Outcome.NotSent).sentence)
    }

    // Redirects -----------------------------------------------------------------------------------

    @Test fun redirectToAnotherHostIsNotFollowedWithTheToken() {
        Fake().use { other ->
            fake.rule { Fake.Resp(302, "", mapOf("Location" to other.base.replace("127.0.0.1", "localhost") + "/steal")) }
            val c = gh().check(repo, 7).also { texts += it.sentence }
            assertEquals(GitHub.REDIRECTED, c.sentence)
            assertTrue(other.reqs.isEmpty())
            fake.rules.clear()
            fake.rule { Fake.Resp(307, "", mapOf("Location" to other.base + "/steal")) }  // same host, other port
            assertEquals(GitHub.REDIRECTED, (send(gh(), item()) as Outcome.NotSent).sentence)
            assertTrue(other.reqs.isEmpty())
        }
    }

    @Test fun redirectOnGitHubItselfIsFollowed() {
        // A renamed repo: GitHub answers 301 with its new address on the same host.
        fake.rule { r -> if (r.path == "/repos/example/monkey-shots") Fake.Resp(301, "", mapOf("Location" to "${fake.base}/repositories/42")) else null }
        fake.rule { r -> if (r.path == "/repositories/42") Fake.Resp(200, "{\"private\":true}") else null }
        assertTrue(gh().check(repo, 7).ok)
    }

    // Small parts ---------------------------------------------------------------------------------

    @Test fun repoNames() {
        assertEquals("example/monkey-shots", Repo.parse(" example/monkey-shots ")?.full)
        assertEquals("example/monkey-shots", Repo.parse("https://github.com/example/monkey-shots.git")?.full)
        for (bad in listOf("", "example", "a/b/c", "-x/y", "x/..", "x/sp ace", "x/y?z", "../y")) assertNull(bad, Repo.parse(bad))
    }

    @Test fun jsonParsesGitHubShapes() {
        val j = Json.parse("{\"private\": true, \"owner\": {\"login\": \"ex\"}, \"n\": 3, \"l\": [1, \"a\\n\\u00e9\"], \"x\": null}") as Map<*, *>
        assertEquals(true, j["private"]); assertEquals(mapOf("login" to "ex"), j["owner"]); assertEquals(3.0, j["n"])
        assertEquals(listOf(1.0, "a\né"), j["l"]); assertTrue(j.containsKey("x"))
        assertNull(Json.parse("not json")); assertNull(Json.parse("{\"a\":1} trailing"))
        assertEquals("\"q\\\"\\\\\\n\"", Json.quote("q\"\\\n"))
    }

    @Test fun tokenNeverInToString() {
        assertFalse(gh().toString().contains(token))
        assertFalse(GitHub.Lost().message!!.contains(token))
    }
}

/** A small stand-in for api.github.com: private repo, open PR 7, files and comments kept in memory. */
class Fake : AutoCloseable {
    class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    class Resp(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())

    val reqs = CopyOnWriteArrayList<Req>()
    val rules = CopyOnWriteArrayList<(Req) -> Resp?>()
    val files = ConcurrentHashMap<String, String>()
    val comments = CopyOnWriteArrayList<String>()
    @Volatile var private = true
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val pool = Executors.newCachedThreadPool()
    val base get() = "http://127.0.0.1:${server.localPort}"

    fun rule(r: (Req) -> Resp?) { rules += r }

    fun save(r: Req) {
        if (r.method == "PUT") files[r.path] = r.body
        else comments += (Json.parse(r.body) as Map<*, *>)["body"] as String
    }

    init {
        // HTTP/1.1, one request per connection (Connection: close): just enough for HttpURLConnection.
        pool.execute {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                pool.execute { runCatching { serve(sock) }; runCatching { sock.close() } }
            }
        }
    }

    private fun serve(sock: Socket) {
        val input = java.io.BufferedInputStream(sock.getInputStream())
        fun line(): String {
            val b = java.io.ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) b.write(c)
            }
            return b.toString("UTF-8")
        }
        val (method, target) = line().split(' ').let { it[0] to it[1] }
        val headers = HashMap<String, String>()
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
        }
        val len = headers["content-length"]?.toInt() ?: 0
        val body = ByteArray(len).also { var n = 0; while (n < len) { val r = input.read(it, n, len - n); if (r < 0) break; n += r } }
        val req = Req(method, target, headers, body.toString(Charsets.UTF_8))
        reqs += req
        val resp = try { rules.firstNotNullOfOrNull { it(req) } ?: github(req) } catch (e: Exception) { Resp(500, "{}") }
        val bytes = resp.body.toByteArray()
        val head = StringBuilder("HTTP/1.1 ${resp.code} X\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\nContent-Type: application/json\r\n")
        resp.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
        head.append("\r\n")
        // The phone may have stopped waiting already (a lost answer test).
        runCatching { sock.getOutputStream().apply { write(head.toString().toByteArray()); write(bytes); flush() } }
    }

    private fun github(r: Req): Resp {
        val path = r.path.substringBefore('?')
        return when {
            r.method == "GET" && path == "/repos/example/monkey-shots" ->
                Resp(200, "{\"full_name\":\"example/monkey-shots\",\"private\":$private,\"owner\":{\"login\":\"example\"}}")
            r.method == "GET" && path == "/repos/example/monkey-shots/pulls/7" -> Resp(200, "{\"number\":7,\"state\":\"open\"}")
            r.method == "PUT" && path.startsWith("/repos/example/monkey-shots/contents/") ->
                if (files.containsKey(path)) Resp(422, "{\"message\":\"sha wasn't supplied\"}") else { save(r); Resp(201, "{}") }
            r.method == "GET" && path.startsWith("/repos/example/monkey-shots/contents/") ->
                if (files.containsKey(path)) Resp(200, "{\"type\":\"file\"}") else Resp(404, "{\"message\":\"Not Found\"}")
            r.method == "POST" && path == "/repos/example/monkey-shots/issues/7/comments" -> { save(r); Resp(201, "{}") }
            r.method == "GET" && path == "/repos/example/monkey-shots/issues/7/comments" ->
                Resp(200, comments.joinToString(",", "[", "]") { "{\"body\":${Json.quote(it)}}" })
            else -> Resp(404, "{\"message\":\"Not Found\"}")
        }
    }

    override fun close() { server.close(); pool.shutdownNow() }
}
