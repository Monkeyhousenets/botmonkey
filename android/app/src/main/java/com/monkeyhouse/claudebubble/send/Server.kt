package com.monkeyhouse.claudebubble.send

import com.monkeyhouse.claudebubble.ClaudeBubble
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.net.ssl.SSLException

/**
 * An inbox on a server (server/inbox.py): GET /health answers "ok", POST /upload takes a picture or
 * words with the key in X-Screens-Token. No Android imports, so ServerTest drives it against the real
 * inbox on 127.0.0.1. The key goes only into that header: never into a sentence, a log line or toString().
 */
class Server(private val address: String, private val key: String) {

    class Check(val ok: Boolean, val sentence: String)

    /** The key a one-time code was swapped for, or null and why in [sentence]. */
    class Paired(val key: String?, val sentence: String)

    companion object {
        const val KIND_PHOTO = "photo"
        const val KIND_WORDS = "words"

        const val BAD_ADDRESS = "Type your server's address. It starts with https://, for example https://shots.example.com."
        const val NO_KEY = "Paste your server's key first."
        const val KEY_AGAIN = "The address changed, so paste the key again."
        const val BAD_KEY = "That isn't the whole key. Copy it again and paste it here."
        const val UNREACHABLE = "Couldn't reach your server. Check the address, and that this phone can open it."
        const val BAD_CERTIFICATE = "Your server answered, but its https certificate isn't one this phone trusts."
        const val NOT_AN_INBOX = "Something answered at that address, but it isn't a BotMonkey inbox."
        const val WRONG_KEY = "Your server is there, but it didn't accept the key. Copy the key again and paste it here."
        const val OLD_LINE = "That line was already used or is older than 10 minutes. Ask your agent for a new one."
        fun connected(address: String) = "Connected. Shots will go to ${URI(address).host}."

        /** What to say when a send failed with this answer (0 = no answer at all). */
        fun failure(code: Int) = when (code) {
            0 -> "Couldn't reach your server."
            401, 403 -> "Your server didn't accept the key."
            else -> "Your server answered with an error ($code)."
        }

        /**
         * The address as it is used: https only (plain http just for this phone itself, which the tests use),
         * with no name or password in it. A pasted /health or /upload is taken off. Null = not an address.
         */
        fun parse(text: String): String? = runCatching {
            val t = text.trim().trimEnd('/').removeSuffix("/health").removeSuffix("/upload").trimEnd('/')
            val u = URI(t)
            val scheme = u.scheme?.lowercase()
            val fine = !u.host.isNullOrEmpty() && u.userInfo == null && u.query == null && u.fragment == null &&
                (scheme == "https" || scheme == "http" && u.host == "127.0.0.1")
            t.takeIf { fine }
        }.getOrNull()

        private fun open(address: String, path: String) = (URL(address.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 15000
            useCaches = false
            // A redirect would carry the key to another address.
            instanceFollowRedirects = false
        }

        /**
         * Swap the one-time code of Claude's line for the key: POST /pair with the code as the body answers 200
         * with the key. The code is spent by asking, so ask the user first. Call off the main thread.
         */
        fun pair(address: String, code: String): Paired = try {
            val c = open(address, "/pair")
            try {
                val body = code.toByteArray()
                c.requestMethod = "POST"
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.size)
                c.setRequestProperty("Content-Type", "text/plain")
                c.outputStream.use { it.write(body) }
                when (c.responseCode) {
                    200 -> {
                        val key = c.inputStream.use { firstBytes(it, 512) }.trim()
                        if (looksLikeKey(key)) Paired(key, "") else Paired(null, NOT_AN_INBOX)
                    }
                    403 -> Paired(null, OLD_LINE)
                    else -> Paired(null, NOT_AN_INBOX)
                }
            } finally { c.disconnect() }
        } catch (e: SSLException) {
            Paired(null, BAD_CERTIFICATE)
        } catch (e: Exception) {
            Paired(null, UNREACHABLE)
        }

        /** At most [max] bytes of an answer: another website's page can be endless. */
        private fun firstBytes(input: java.io.InputStream, max: Int): String {
            val b = ByteArray(max)
            var n = 0
            while (n < max) { val r = input.read(b, n, max - n); if (r < 0) break; n += r }
            return String(b, 0, n)
        }

        /** A key is one word of plain letters, digits and signs, so it can go in a header. */
        fun looksLikeKey(key: String) = key.isNotEmpty() && key.all { it in '!'..'~' }
    }

    /** Is an inbox there, and does it take the key? Saves nothing on the server. */
    fun check(): Check {
        val health = try {
            val c = open(address, "/health")
            try {
                c.responseCode to (if (c.responseCode == 200) c.inputStream.use { firstBytes(it, 64) }.trim() else "")
            } finally { c.disconnect() }
        } catch (e: SSLException) {
            return Check(false, BAD_CERTIFICATE)
        } catch (e: Exception) {
            return Check(false, UNREACHABLE)
        }
        if (health != 200 to "ok") return Check(false, NOT_AN_INBOX)
        // Nothing in it: the inbox looks at the key first, then turns down the empty upload.
        return when (post(ByteArray(0), "text/plain", emptyMap())) {
            0 -> Check(false, UNREACHABLE)
            401, 403 -> Check(false, WRONG_KEY)
            400, 411, 413, 415 -> Check(true, connected(address))
            else -> Check(false, NOT_AN_INBOX)
        }
    }

    /**
     * POST a JPEG with its note. The answer's code: 200 = saved, 0 = no answer. Call off the main thread.
     * [kind] = KIND_PHOTO (with the lens, "1x") for photo mode; screenshots send neither header.
     * [lensUsed] = what the phone says it really used (LensUsed), kept beside the photo.
     */
    fun picture(jpeg: ByteArray, note: String = "", kind: String? = null, lens: String? = null, lensUsed: String? = null): Int =
        post(jpeg, "image/jpeg", buildMap {
            if (note.isNotBlank()) put("X-Screens-Note", ClaudeBubble.encodeNote(note))
            if (kind != null) put("X-Screens-Kind", kind)
            if (lens != null) put("X-Screens-Lens", lens)
            if (lensUsed != null) put("X-Screens-Lens-Used", lensUsed)
        })

    /** Talk mode: POST just the words (UTF-8 text, at most NOTE_MAX characters). The answer's code, as [picture]. */
    fun words(words: String): Int {
        val body = words.trim().take(ClaudeBubble.NOTE_MAX).toByteArray(Charsets.UTF_8)
        if (body.isEmpty()) return 0
        return post(body, "text/plain; charset=utf-8", mapOf("X-Screens-Kind" to KIND_WORDS))
    }

    private fun post(body: ByteArray, type: String, headers: Map<String, String>): Int = try {
        val conn = open(address, "/upload")
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.setRequestProperty("Content-Type", type)
            conn.setRequestProperty("X-Screens-Token", key)
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body) }
            conn.responseCode
        } finally { conn.disconnect() }
    } catch (e: Exception) {
        0
    }
}
