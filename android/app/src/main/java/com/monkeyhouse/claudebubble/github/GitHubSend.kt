package com.monkeyhouse.claudebubble.github

import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.send.Said
import com.monkeyhouse.claudebubble.BuildConfig
import com.monkeyhouse.claudebubble.intro.IntroStore
import com.monkeyhouse.claudebubble.send.PairLine
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.time.LocalDateTime
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The GitHub test app's Android side (only used when BuildConfig.GITHUB_TEST): the saved repo, pull
 * request and token, and sending one item at a time with a toast for the result. GitHub.kt does the work.
 *
 * Settings live in the app-private file shared_prefs/github.xml, which the test app's backup rules leave
 * out. The token is written there and read back only to send; it is never shown, logged or put in a toast.
 */
object GitHubSend {
    private const val FILE = "github"
    private const val REPO = "repo"
    private const val PR = "pr"
    private const val TOKEN = "token"
    /** When Check connection last passed for the saved repo, pull request and token (0 = never). */
    private const val CHECKED_AT = "checked_at"
    /** Why the token stopped working after it had been connected (a sentence, never the token). */
    private const val STOPPED = "stopped"

    /** One send at a time, in the order they came (the bubble and the editor send from different threads). */
    private val lock = ReentrantLock(true)
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun repoText(c: Context) = prefs(c).getString(REPO, "") ?: ""
    fun prText(c: Context) = prefs(c).getInt(PR, 0).takeIf { it > 0 }?.toString() ?: ""
    fun hasToken(c: Context) = !prefs(c).getString(TOKEN, null).isNullOrEmpty()
    fun checked(c: Context) = prefs(c).getLong(CHECKED_AT, 0) > 0
    /** It was connected, but GitHub refuses the token now: why. Null when it works or never did. */
    fun stopped(c: Context): String? = if (checked(c)) null else prefs(c).getString(STOPPED, null)

    /**
     * GitHub refuses the token that worked before, so the app says it isn't connected and shows how to make a
     * new one. The setup screen opens at its key step, since the repo is still right.
     */
    private fun stop(c: Context, repo: Repo, pr: Int, why: String) {
        prefs(c).edit().putLong(CHECKED_AT, 0).putString(STOPPED, why).apply()
        if (!BuildConfig.PUBLIC_BUILD) return
        IntroStore(c).apply { if (line == null) { line = PairLine.ToGitHub(repo, pr); copied = true; keyMade = false } }
    }

    /**
     * Check connection with what is typed ([token] empty = keep the saved one). Saves the repo, number and
     * token first; any change clears the old pass, so nothing sends until this check passes. Off the main thread.
     */
    @SuppressLint("ApplySharedPref")  // on a background thread, and the pass must be on disk before a send reads it
    fun check(c: Context, repoText: String, prText: String, token: String): GitHub.Check {
        val repo = Repo.parse(repoText) ?: return GitHub.Check(false, GitHub.BAD_REPO)
        val pr = prText.trim().toIntOrNull()?.takeIf { it > 0 } ?: return GitHub.Check(false, GitHub.BAD_PR)
        val p = prefs(c)
        val useToken = token.trim().ifEmpty { p.getString(TOKEN, "") ?: "" }
        if (useToken.isEmpty()) return GitHub.Check(false, GitHub.NO_TOKEN)
        val before = p.getString(TOKEN, "")
        val changed = p.getString(REPO, "") != repo.full || p.getInt(PR, 0) != pr || p.getString(TOKEN, "") != useToken
        val worked = p.getLong(CHECKED_AT, 0) > 0
        p.edit().putString(REPO, repo.full).putInt(PR, pr).putString(TOKEN, useToken)
            .apply { if (changed) { putLong(CHECKED_AT, 0); remove(STOPPED) } }.commit()
        val again = token.isNotBlank() && useToken == before
        val result = GitHub(useToken).check(repo, pr)
            .let { if (again && (it.sentence == GitHub.cantOpen(repo) || it.sentence == GitHub.BAD_TOKEN)) GitHub.Check(false, GitHub.sameToken(repo)) else it }
        p.edit().putLong(CHECKED_AT, if (result.ok) System.currentTimeMillis() else 0).apply { if (result.ok) remove(STOPPED) }.commit()
        if (worked && !changed && GitHub.needsNewToken(result.sentence, repo)) stop(c, repo, pr, result.sentence)
        return result
    }

    /** A screenshot: [marked] = sent from the editor; a plain tap with no words wakes nobody. */
    fun screenshot(jpeg: ByteArray, words: String, marked: Boolean) = item(GitHub.Kind.SCREENSHOT, jpeg, words, null, marked)
    fun photo(jpeg: ByteArray, words: String, lens: String?) = item(GitHub.Kind.PHOTO, jpeg, words, lens, true)
    fun words(words: String) = item(GitHub.Kind.WORDS, null, words, null, true)

    private fun item(kind: GitHub.Kind, jpeg: ByteArray?, words: String, lens: String?, marked: Boolean): GitHub.Item {
        val now = LocalDateTime.now()
        return GitHub.Item(kind, Ids.date(now), Ids.id(now), jpeg, words.trim(), lens, marked)
    }

    /**
     * Send [item] (blocking: call from a background thread), then on the main thread show the toast, put
     * the words on the clipboard if they didn't all get there, and run [after].
     */
    fun sendAndReport(c: Context, item: GitHub.Item, after: () -> Unit = {}, onSent: () -> Unit = {}) {
        val app = c.applicationContext
        val outcome = lock.withLock { send(app, item) }
        main.post {
            val words = item.words
            // Also for a shot that was waiting behind the one GitHub refused.
            val needsKey = BuildConfig.PUBLIC_BUILD && outcome !is GitHub.Outcome.Sent && stopped(app) != null
            val sentence = if (needsKey) Said.needsKey(saved = outcome is GitHub.Outcome.SavedNotTold) else when (outcome) {
                is GitHub.Outcome.Sent -> when {
                    BuildConfig.PUBLIC_BUILD && outcome.told -> Said.sent(WhereTo.who(app), item.kind, words.isNotEmpty())
                    item.kind == GitHub.Kind.WORDS -> "Your words went to Claude through GitHub."
                    !outcome.told -> "Saved to GitHub."
                    words.isNotEmpty() -> "Sent to Claude through GitHub, with your words."
                    else -> "Sent to Claude through GitHub."
                }
                is GitHub.Outcome.SavedNotTold -> outcome.sentence + " " + outcome.why
                is GitHub.Outcome.NotSent -> outcome.sentence
            }
            val copy = outcome !is GitHub.Outcome.Sent && words.isNotEmpty()
            if (copy) {
                // Don't lose what he said: the words go on the clipboard, as the server app does.
                (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Your words", words))
            }
            Toast.makeText(app, if (copy) "$sentence Your words are copied." else sentence,
                if (outcome is GitHub.Outcome.Sent) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            after()
            if (outcome is GitHub.Outcome.Sent) onSent()
        }
    }

    private fun send(c: Context, item: GitHub.Item): GitHub.Outcome {
        val p = prefs(c)
        val repo = Repo.parse(p.getString(REPO, "") ?: "")
        val pr = p.getInt(PR, 0)
        val token = p.getString(TOKEN, "") ?: ""
        val checkedAt = p.getLong(CHECKED_AT, 0)
        if (repo == null || pr <= 0 || token.isEmpty() || checkedAt <= 0) return GitHub.Outcome.NotSent(GitHub.NOT_CHECKED)
        val now = System.currentTimeMillis()
        val outcome = GitHub(token, who = WhereTo.who(c)).send(item, repo, pr, checkedAt, now)
        val refused = GitHub.refusedToken(outcome, repo)
        when {
            // Not when a new token was saved while this shot was on its way.
            refused != null -> if (p.getString(TOKEN, "") == token) stop(c, repo, pr, refused)
            // Turned public since the check: nothing sends until a new check passes.
            outcome is GitHub.Outcome.NotSent && outcome.refusedPublic -> p.edit().putLong(CHECKED_AT, 0).apply()
            now - checkedAt > GitHub.CHECK_FRESH_MS && outcome !is GitHub.Outcome.NotSent -> p.edit().putLong(CHECKED_AT, now).apply()
        }
        return outcome
    }
}
