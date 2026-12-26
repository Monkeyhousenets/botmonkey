package com.monkeyhouse.claudebubble.send

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.monkeyhouse.claudebubble.BuildConfig
import com.monkeyhouse.claudebubble.MainActivity
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.github.GitHubSend
import com.monkeyhouse.claudebubble.intro.IntroActivity
import com.monkeyhouse.claudebubble.intro.IntroStore

/**
 * One thing to send. [jpeg] makes the picture (null = just words) and runs on the send thread.
 * [marked] = sent from the editor. [noPicture] is the sentence for a picture that couldn't be made.
 */
class Shot(
    val kind: GitHub.Kind, val words: String = "", val marked: Boolean = false,
    val lens: String? = null, val lensUsed: String? = null,
    val noPicture: String = "Couldn't make the picture", val jpeg: (() -> ByteArray)? = null,
)

/**
 * Where the shots go. The four senders (tap, photo tap, editor, Talk) hand over a [Shot] and never need to
 * know: the live app has one inbox built in, the GitHub test app has GitHub, and the shareable build
 * (-PpublicBuild) asks its user to pick GitHub or their own server on the setup card.
 */
object WhereTo {
    enum class Route { BUILT_IN, GITHUB, SERVER }

    const val SET_UP_FIRST = "Set up where your shots go first."
    private const val PREF = "where_to"
    private val main = Handler(Looper.getMainLooper())

    /** The picked route, or null when nothing is picked yet (shareable build only). */
    fun route(c: Context): Route? = when {
        BuildConfig.GITHUB_TEST -> Route.GITHUB
        !BuildConfig.PUBLIC_BUILD -> Route.BUILT_IN
        else -> c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString(PREF, null)
            ?.let { r -> Route.entries.firstOrNull { it.name == r } }
    }

    fun pick(c: Context, r: Route) =
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString(PREF, r.name).apply()

    /** Where shots go today, as [PairLine.place] writes it, or null when nothing works yet. */
    fun place(c: Context): String? = if (!ready(c)) null else when (route(c)) {
        Route.GITHUB -> "github.com/${GitHubSend.repoText(c)}"
        Route.SERVER -> ServerSend.address(c).removePrefix("https://")
        else -> null
    }

    /** This build can send at all: the live app needs its inbox address and key built in. */
    val built get() = BuildConfig.GITHUB_TEST || BuildConfig.PUBLIC_BUILD ||
        BuildConfig.CLAUDE_SCREENS_URL.isNotBlank() && BuildConfig.CLAUDE_SCREENS_TOKEN.isNotBlank()

    /** Told on the main thread each time a shot got there (the intro's "Send your first shot" waits for it). */
    var onSent: ((Shot) -> Unit)? = null

    /** The route that works today, or null. */
    fun connected(c: Context): Route? = route(c)?.takeIf { ready(c) }

    /** Shots went to GitHub until it refused the key. */
    fun stopped(c: Context) = route(c) == Route.GITHUB && GitHubSend.stopped(c) != null

    private fun ready(c: Context) = when (route(c)) {
        Route.GITHUB -> GitHubSend.checked(c)
        Route.SERVER -> ServerSend.checked(c)
        else -> false
    }

    /**
     * True when a shot can go somewhere. If not, says so, and in the shareable build ([open]) opens the app at
     * its setup screen. The GitHub test app always passes: it refuses at the send, as its brief says.
     */
    fun gate(c: Context, open: Boolean = false): Boolean {
        if (!built) {
            Toast.makeText(c, "This build has no inbox address for Claude.", Toast.LENGTH_LONG).show()
            return false
        }
        if (!BuildConfig.PUBLIC_BUILD || ready(c)) return true
        Toast.makeText(c, if (stopped(c)) Said.NEW_KEY else SET_UP_FIRST, Toast.LENGTH_LONG).show()
        if (open) c.startActivity((if (IntroStore.due(c)) Intent(c, MainActivity::class.java) else IntroActivity.setup(c))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return false
    }

    /**
     * Send [shot] (blocking: call from a background thread), then on the main thread run [after] and show the
     * result. Words that didn't get there go on the clipboard, so nothing he said is lost.
     */
    fun send(c: Context, shot: Shot, after: () -> Unit = {}) {
        val app = c.applicationContext
        val route = route(app)
        val jpeg = shot.jpeg?.let { make -> runCatching { make() }.getOrNull() }
        val lost = shot.jpeg != null && jpeg == null
        if (route == null) return report(app, shot, SET_UP_FIRST, after)
        if (lost && route != Route.BUILT_IN) return report(app, shot, shot.noPicture, after)
        if (route == Route.GITHUB) {
            val item = when (shot.kind) {
                GitHub.Kind.WORDS -> GitHubSend.words(shot.words)
                GitHub.Kind.PHOTO -> GitHubSend.photo(jpeg!!, shot.words, shot.lens)
                GitHub.Kind.SCREENSHOT -> GitHubSend.screenshot(jpeg!!, shot.words, shot.marked)
            }
            return GitHubSend.sendAndReport(app, item, after) { onSent?.invoke(shot) }
        }
        val server = if (route == Route.SERVER) ServerSend.server(app)
            else Server(BuildConfig.CLAUDE_SCREENS_URL, BuildConfig.CLAUDE_SCREENS_TOKEN)
        val code = when {
            lost -> 0
            jpeg == null -> server.words(shot.words)
            shot.kind == GitHub.Kind.PHOTO -> server.picture(jpeg, shot.words, Server.KIND_PHOTO, shot.lens, shot.lensUsed)
            else -> server.picture(jpeg, shot.words)
        }
        val failure = when {
            code == 200 -> null
            route == Route.SERVER -> Server.failure(code)
            else -> "Couldn't reach ${BuildConfig.SERVER_NAME}"
        }
        report(app, shot, failure, after)
    }

    /** Who the shots are said to go to: "Claude", "Codex" or "your agent" (Said has the rule). */
    fun who(c: Context) = Said.who(if (BuildConfig.PUBLIC_BUILD) IntroStore(c).agent else null, BuildConfig.PUBLIC_BUILD)

    private fun sent(c: Context, shot: Shot) =
        if (!BuildConfig.PUBLIC_BUILD && shot.kind == GitHub.Kind.PHOTO && !shot.marked && shot.words.isEmpty()) "Photo sent"
        else Said.sent(who(c), shot.kind, shot.words.isNotEmpty())

    private fun report(app: Context, shot: Shot, failure: String?, after: () -> Unit) {
        main.post {
            after()
            if (failure == null) onSent?.invoke(shot)
            when {
                failure == null -> Toast.makeText(app, sent(app, shot), Toast.LENGTH_SHORT).show()
                shot.words.isEmpty() -> Toast.makeText(app, failure, Toast.LENGTH_SHORT).show()
                else -> {
                    // Don't lose what he said: the words go on the clipboard to paste into a chat.
                    (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("Your words", shot.words))
                    Toast.makeText(app, "${failure.trimEnd('.')}. Your words are copied, so you can paste them.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
