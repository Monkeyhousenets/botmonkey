package com.monkeyhouse.claudebubble.github

import com.monkeyhouse.claudebubble.send.Said
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlin.random.Random

/**
 * The GitHub test app (-PgithubTest, docs/github-test/): a shot goes into a private GitHub repo and a
 * comment on a pull request wakes Claude, with no server server. No Android imports, so GitHubTest drives it
 * against a fake local HTTP server ([base] is only ever changed by tests; the app uses [API]).
 *
 * Each send is a few steps, files first so Claude never wakes to a missing picture:
 *   1. PUT shots/<date>/<id>.jpg   2. PUT <id>.txt (the words)   3. PUT <id>.json (photos, words alone)
 *   4. POST a comment on the pull request (never for a plain tap; never with the words in it)
 * A failed step is retried by itself, so nothing is written twice. A PUT whose answer got lost may still
 * have worked, so the path is looked up before trying again.
 *
 * The token goes only into the Authorization header. It is never in a sentence, a log line or toString().
 */
class GitHub(
    private val token: String,
    private val base: String = API,
    private val http: Http = UrlHttp(),
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    /** Retry waits for a failed step (the step is tried once more after each). */
    private val waits: List<Long> = listOf(1000, 3000, 9000),
    /** How long to wait after a 409 (two commits to the repo at once) before trying again. */
    private val conflictWait: Long = 1000,
    /** Who the comment tells, for the sentences (send/Said.kt). */
    private val who: String = "Claude",
) {
    companion object {
        const val API = "https://api.github.com"
        /** A passed check is good for this long; after that the repo is asked again whether it is private. */
        const val CHECK_FRESH_MS = 5 * 60 * 1000L

        const val PUBLIC = "This repo is public. Choose a private one so nobody else can see your shots."
        const val BAD_TOKEN = "GitHub didn't accept the token. Make a new one, paste it, and check again."
        const val NO_NETWORK = "Couldn't reach GitHub. Check the phone's internet and try again."
        const val NOT_CHECKED = "Check the connection to GitHub on the app screen first."
        const val REDIRECTED = "GitHub sent the request to another address, so it was stopped to keep your token safe."
        const val RATE_LIMITED = "GitHub is limiting requests right now. Try again in a few minutes."
        const val BAD_REPO = "Type the repo as owner/name, for example example/monkey-shots."
        const val BAD_PR = "Type the pull request's number, for example 12."
        const val NO_TOKEN = "Paste a GitHub token first."
        const val NEED_CONTENTS = "GitHub wouldn't let the token save files. It needs Contents: Read and write."
        const val NEED_PULLS = "GitHub wouldn't let the token comment. It needs Pull requests: Read and write."

        /** GitHub answers the same for a repo the token wasn't given and one that isn't there, so this doesn't say which. */
        fun cantOpen(repo: Repo) = "This token can't open ${repo.name}. Make a new one and pick ${repo.name} this time. You can delete the old token on GitHub."
        /** The clipboard still held the token that failed: a new one was made but not copied. */
        fun sameToken(repo: Repo) = "That's the same token as before, and it can't open ${repo.name}. Copy the new one on GitHub's page, then paste it here."
        /** Was a check stopped by the token itself, so a new one has to be made? (Not when the old one was pasted again.) */
        fun needsNewToken(sentence: String, repo: Repo) = sentence in listOf(cantOpen(repo), BAD_TOKEN, NEED_CONTENTS, NEED_PULLS)
        /** GitHub refused a shot because of the token (it expired, was deleted or lost a permission): the sentence, else null. */
        fun refusedToken(outcome: Outcome, repo: Repo): String? = when (outcome) {
            is Outcome.NotSent -> outcome.sentence
            is Outcome.SavedNotTold -> outcome.why
            is Outcome.Sent -> null
        }?.takeIf { needsNewToken(it, repo) }
        fun connected(repo: Repo, pr: Int) = "Connected. Shots will go to ${repo.full}, pull request #$pr."
        fun noPr(repo: Repo, pr: Int) = "Pull request #$pr doesn't exist in ${repo.full}."
        fun closedPr(repo: Repo, pr: Int) = "Pull request #$pr in ${repo.full} is closed. Choose an open one."
        fun gitHubError(code: Int) = "GitHub answered with an error ($code). Try again in a minute."
    }

    // Checking ------------------------------------------------------------------------------------

    class Check(val ok: Boolean, val sentence: String)

    /** Check connection: the repo must open and be private, and the pull request must exist and be open. */
    fun check(repo: Repo, pr: Int): Check {
        privateOrWhy(repo)?.let { return Check(false, it) }
        val r = try { call("GET", "/repos/${repo.full}/pulls/$pr") } catch (e: Stop) { return Check(false, e.sentence) }
        return when {
            r.code == 200 -> {
                val state = (Json.parse(r.body) as? Map<*, *>)?.get("state")
                if (state == "open") Check(true, connected(repo, pr)) else Check(false, closedPr(repo, pr))
            }
            r.code == 404 -> Check(false, noPr(repo, pr))
            // The repo itself just opened, so the token has the right repo and lacks a permission.
            r.code == 403 && !rateLimited(r) && !notTheToken(r) -> Check(false, NEED_PULLS)
            else -> Check(false, refusal(r, repo))
        }
    }

    /** Null when the repo opens and says private: true; else the sentence to show. */
    fun privateOrWhy(repo: Repo): String? {
        val r = try { call("GET", "/repos/${repo.full}") } catch (e: Stop) { return e.sentence }
        if (r.code != 200) return refusal(r, repo)
        val private = (Json.parse(r.body) as? Map<*, *>)?.get("private")
        return if (private == true) null else PUBLIC
    }

    /** 401 / 403 / 404 and the rest, for reads. */
    private fun refusal(r: Response, repo: Repo) = when {
        r.code == 401 -> BAD_TOKEN
        rateLimited(r) -> RATE_LIMITED
        notTheToken(r) -> gitHubError(403)
        r.code == 403 || r.code == 404 -> cantOpen(repo)
        else -> gitHubError(r.code)
    }

    private fun rateLimited(r: Response) = (r.code == 403 || r.code == 429) &&
        (r.header("x-ratelimit-remaining") == "0" || r.body.contains("rate limit", ignoreCase = true) || r.header("retry-after") != null)

    /** A 403 that says something about the repo or the pull request, not the token: a new token wouldn't help. */
    private fun notTheToken(r: Response) = r.code == 403 && listOf("archived", "locked", "abuse").any { r.body.contains(it, ignoreCase = true) }

    // Sending -------------------------------------------------------------------------------------

    enum class Kind { SCREENSHOT, PHOTO, WORDS }

    /**
     * One thing to send. [id] is short ("1929-k7q") and [date] is "2026-12-21" (see [Ids]). [marked] = sent
     * from the editor (marks or not, the brief treats it as marked); a plain tap with no words posts no comment.
     */
    class Item(
        val kind: Kind, val date: String, val id: String,
        val jpeg: ByteArray? = null, val words: String = "", val lens: String? = null, val marked: Boolean = false,
    ) {
        val folder get() = "shots/$date"
        /** The file the comment names: the picture, or the words when there is no picture. */
        val mainPath get() = "$folder/$id." + if (kind == Kind.WORDS) "txt" else "jpg"
        val wakes get() = kind != Kind.SCREENSHOT || marked || words.isNotBlank()
    }

    sealed class Step {
        class Put(val path: String, val bytes: ByteArray) : Step()
        class Comment(val body: String) : Step()
    }

    /** The steps for [item], in order. Pure, so the tests can read paths and bodies straight off it. */
    fun plan(item: Item): List<Step> {
        val steps = mutableListOf<Step>()
        val f = "${item.folder}/${item.id}"
        if (item.kind != Kind.WORDS) steps += Step.Put("$f.jpg", requireNotNull(item.jpeg) { "no picture" })
        val words = item.words.trim()
        if (words.isNotEmpty()) steps += Step.Put("$f.txt", (words + "\n").toByteArray(Charsets.UTF_8))
        when (item.kind) {
            Kind.PHOTO -> steps += Step.Put("$f.json", (buildString {
                append("{\"kind\": \"photo\""); item.lens?.let { append(", \"lens\": ").append(Json.quote(it)) }; append("}\n")
            }).toByteArray())
            Kind.WORDS -> steps += Step.Put("$f.json", "{\"kind\": \"words\"}\n".toByteArray())
            Kind.SCREENSHOT -> Unit
        }
        if (item.wakes) steps += Step.Comment(commentFor(item))
        return steps
    }

    fun commentFor(item: Item) = "BotMonkey: new " + when (item.kind) {
        Kind.SCREENSHOT -> "screenshot"
        Kind.PHOTO -> "photo"
        Kind.WORDS -> "words"
    } + ", " + item.mainPath

    /** The JSON body of a PUT: only the commit message "BotMonkey <id>" and the file. */
    fun putBody(item: Item, bytes: ByteArray) =
        "{\"message\":${Json.quote("BotMonkey " + item.id)},\"content\":\"${Base64.getEncoder().encodeToString(bytes)}\"}"

    sealed class Outcome {
        /** Every step worked. [told] = a comment woke Claude (false for a plain tap). */
        class Sent(val told: Boolean) : Outcome()
        /** The first file is in the repo but a later step failed after its retries. [next] = that step's index. */
        class SavedNotTold(val sentence: String, val why: String, val next: Int) : Outcome()
        /** Nothing was saved (or the send was refused before anything was written). */
        class NotSent(val sentence: String, val refusedPublic: Boolean = false) : Outcome()
    }

    /**
     * Send [item] to [repo] / pull request [pr]. Refuses unless a check passed ([checkedAt] > 0) and asks
     * the repo again whether it is private when that check is older than [CHECK_FRESH_MS]. [from] resumes
     * at a step (a later retry of a SavedNotTold). [onStep] hears each step's name, for tests and logs.
     */
    fun send(
        item: Item, repo: Repo, pr: Int, checkedAt: Long, nowMs: Long,
        from: Int = 0, onStep: (String) -> Unit = {},
    ): Outcome {
        if (checkedAt <= 0) return Outcome.NotSent(NOT_CHECKED)
        if (nowMs - checkedAt > CHECK_FRESH_MS) {
            onStep("check private")
            privateOrWhy(repo)?.let { return Outcome.NotSent(it, refusedPublic = it == PUBLIC) }
        }
        val steps = plan(item)
        val since = Instant.ofEpochMilli(nowMs).minusSeconds(600)
        for (i in from until steps.size) {
            val step = steps[i]
            onStep(when (step) { is Step.Put -> "put ${step.path}"; is Step.Comment -> "comment #$pr" })
            val why = when (step) {
                is Step.Put -> put(item, repo, step)
                is Step.Comment -> comment(repo, pr, step, since)
            } ?: continue
            return if (i == 0) Outcome.NotSent(why) else Outcome.SavedNotTold(Said.savedNotTold(who, item.kind), why, i)
        }
        return Outcome.Sent(told = steps.last() is Step.Comment)
    }

    /** Null when the file is in the repo; else why not. */
    private fun put(item: Item, repo: Repo, step: Step.Put): String? {
        val path = "/repos/${repo.full}/contents/${step.path}"
        val body = putBody(item, step.bytes).toByteArray()
        var maybeLanded = false
        return retrying {
            if (maybeLanded && exists(path)) return@retrying Try.Done
            val r = try { call("PUT", path, body) } catch (e: Lost) { maybeLanded = true; return@retrying Try.Again(NO_NETWORK) }
            when {
                r.code == 200 || r.code == 201 -> Try.Done
                r.code == 409 -> { sleep(conflictWait); Try.Again(gitHubError(409), waited = true) }
                // A 422 after a lost answer is the file already there (it worked the first time).
                r.code == 422 && maybeLanded -> if (exists(path)) Try.Done else Try.Fail(gitHubError(422))
                r.code == 401 -> Try.Fail(BAD_TOKEN)
                rateLimited(r) -> Try.Fail(RATE_LIMITED)
                notTheToken(r) -> Try.Fail(gitHubError(403))
                r.code == 403 -> Try.Fail(NEED_CONTENTS)
                r.code == 404 -> Try.Fail(cantOpen(repo))
                r.code >= 500 -> Try.Again(gitHubError(r.code))
                else -> Try.Fail(gitHubError(r.code))
            }
        }
    }

    private fun comment(repo: Repo, pr: Int, step: Step.Comment, since: Instant): String? {
        val path = "/repos/${repo.full}/issues/$pr/comments"
        val body = "{\"body\":${Json.quote(step.body)}}".toByteArray()
        var maybeLanded = false
        return retrying {
            if (maybeLanded && commented(path, step.body, since)) return@retrying Try.Done
            val r = try { call("POST", path, body) } catch (e: Lost) { maybeLanded = true; return@retrying Try.Again(NO_NETWORK) }
            when {
                r.code == 201 || r.code == 200 -> Try.Done
                r.code == 409 -> { sleep(conflictWait); Try.Again(gitHubError(409), waited = true) }
                r.code == 401 -> Try.Fail(BAD_TOKEN)
                rateLimited(r) -> Try.Fail(RATE_LIMITED)
                notTheToken(r) -> Try.Fail(gitHubError(403))
                r.code == 403 -> Try.Fail(NEED_PULLS)
                r.code == 404 -> Try.Fail(noPr(repo, pr))
                r.code >= 500 -> Try.Again(gitHubError(r.code))
                else -> Try.Fail(gitHubError(r.code))
            }
        }
    }

    /** Is the file there? (A lost answer may have hidden a PUT that worked.) Unsure counts as no. */
    private fun exists(path: String) = runCatching { call("GET", path).code == 200 }.getOrDefault(false)

    /** Is our comment already on the pull request? (The POST's answer may have been lost.) */
    private fun commented(path: String, body: String, since: Instant) = runCatching {
        val r = call("GET", "$path?since=${DateTimeFormatter.ISO_INSTANT.format(since)}&per_page=100")
        r.code == 200 && (Json.parse(r.body) as? List<*>)?.any { (it as? Map<*, *>)?.get("body") == body } == true
    }.getOrDefault(false)

    private sealed class Try {
        data object Done : Try()
        class Again(val why: String, val waited: Boolean = false) : Try()
        class Fail(val why: String) : Try()
    }

    /** Run [attempt] until it is done or fails, waiting [waits] between tries. Null = done. */
    private inline fun retrying(attempt: () -> Try): String? {
        var n = 0
        while (true) {
            val last = n >= waits.size
            // No network is worth another try; a redirect away from GitHub is not.
            val t = try { attempt() } catch (e: Stop) { if (e.sentence == NO_NETWORK) Try.Again(NO_NETWORK) else Try.Fail(e.sentence) }
            when (t) {
                Try.Done -> return null
                is Try.Fail -> return t.why
                is Try.Again -> {
                    if (last) return t.why
                    if (!t.waited) sleep(waits[n])
                    n++
                }
            }
        }
    }

    // HTTP ----------------------------------------------------------------------------------------

    class Response(val code: Int, val body: String, private val headers: Map<String, String> = emptyMap()) {
        fun header(name: String) = headers[name.lowercase()]
    }

    /** One HTTP exchange; no redirects followed. Throws [Lost] when the answer may be lost, IOException otherwise. */
    fun interface Http {
        fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Response
    }

    /** The request went out but no answer came back: it may have worked. */
    class Lost : IOException("no answer")

    /** A request that can't go on (no network, or a redirect away from GitHub): [sentence] says why. */
    private class Stop(val sentence: String) : Exception(sentence)

    /** GitHub's own redirects (a renamed repo) are followed only to the same scheme, host and port. */
    private fun call(method: String, path: String, body: ByteArray? = null): Response {
        var url = base.trimEnd('/') + path
        val home = URI(base)
        repeat(4) {
            val r = try {
                http.send(method, url, headers(), body)
            } catch (e: Lost) {
                throw e
            } catch (e: IOException) {
                throw Stop(NO_NETWORK)
            }
            if (r.code !in listOf(301, 302, 303, 307, 308)) return r
            val to = r.header("location")?.let { runCatching { URI(url).resolve(it) }.getOrNull() } ?: throw Stop(REDIRECTED)
            if (to.scheme != home.scheme || to.host != home.host || to.port != home.port) throw Stop(REDIRECTED)
            url = to.toString()
        }
        throw Stop(REDIRECTED)
    }

    private fun headers() = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
        "User-Agent" to "BotMonkey-GitHub-test",
    )

    override fun toString() = "GitHub($base)"
}

/** owner/name, checked against GitHub's own rules for both parts. */
class Repo private constructor(val owner: String, val name: String) {
    val full get() = "$owner/$name"
    override fun toString() = full
    override fun equals(other: Any?) = other is Repo && other.full.equals(full, ignoreCase = true)
    override fun hashCode() = full.lowercase().hashCode()

    companion object {
        private val OWNER = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})")
        private val NAME = Regex("[A-Za-z0-9._-]{1,100}")
        fun parse(text: String): Repo? {
            val t = text.trim().removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
            val parts = t.split('/')
            if (parts.size != 2) return null
            val (o, n) = parts
            if (!OWNER.matches(o) || !NAME.matches(n) || n == "." || n == "..") return null
            return Repo(o, n)
        }
    }
}

/** The short id ("1929-k7q": local hour and minute, then three letters or digits) and the day's folder. */
object Ids {
    /** No 0/o, 1/l/i: easy to read back. */
    private const val CHARS = "abcdefghjkmnpqrstuvwxyz23456789"
    fun id(now: LocalDateTime, random: Random = Random.Default) =
        now.format(DateTimeFormatter.ofPattern("HHmm")) + "-" + (1..3).map { CHARS[random.nextInt(CHARS.length)] }.joinToString("")
    fun date(now: LocalDateTime): String = now.format(DateTimeFormatter.ISO_LOCAL_DATE)
}

/** The app's HTTP: HttpURLConnection with redirects off, so a redirect never carries the token away. */
class UrlHttp(private val connectMs: Int = 10_000, private val readMs: Int = 30_000) : GitHub.Http {
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): GitHub.Response {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        var sent = false
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.requestMethod = method
            conn.useCaches = false
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            } else conn.connect()
            sent = true
            val code = conn.responseCode
            val text = (if (code >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            val h = conn.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" }
            return GitHub.Response(code, text, h)
        } catch (e: SocketTimeoutException) {
            // A timeout after the request went out: it may have worked. Before that: plainly not sent.
            if (sent && method != "GET") throw GitHub.Lost() else throw IOException("timeout")
        } catch (e: IOException) {
            if (sent && method != "GET") throw GitHub.Lost() else throw IOException("not sent")
        } finally {
            conn.disconnect()
        }
    }
}

/** Just enough JSON for GitHub's answers (no org.json: that is Android's, and stubbed in unit tests). */
object Json {
    fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }

    /** Map, List, String, Double, Boolean or null; null too for text that isn't JSON. */
    fun parse(text: String): Any? = runCatching { P(text).run { val v = value(); ws(); if (i != s.length) null else v } }.getOrNull()

    private class P(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws()
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }
        fun lit(w: String, v: Any?): Any? { check(s.startsWith(w, i)); i += w.length; return v }
        fun num(): Double {
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++
            return s.substring(st, i).toDouble()
        }
        fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); check(s[i] == ':'); i++
                m[k] = value(); ws()
                if (s[i] == ',') { i++; continue }
                check(s[i] == '}'); i++; return m
            }
        }
        fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                if (s[i] == ',') { i++; continue }
                check(s[i] == ']'); i++; return l
            }
        }
        fun str(): String {
            check(s[i] == '"'); i++
            val b = StringBuilder()
            while (s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r')
                        'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> b.append(s[i])
                    }
                } else b.append(s[i])
                i++
            }
            i++
            return b.toString()
        }
    }
}
