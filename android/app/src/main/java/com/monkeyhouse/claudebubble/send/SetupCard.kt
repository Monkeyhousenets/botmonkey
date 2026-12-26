package com.monkeyhouse.claudebubble.send

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.textfield.TextInputEditText
import com.monkeyhouse.claudebubble.R
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.github.GitHubCard
import com.monkeyhouse.claudebubble.github.GitHubSend
import com.monkeyhouse.claudebubble.github.Repo
import com.monkeyhouse.claudebubble.home.HomeScreen
import com.monkeyhouse.claudebubble.intro.IntroStore
import kotlin.concurrent.thread

/** "My own server": the address and the key (ConnectCard has the rest). */
@SuppressLint("ViewConstructor")
class ServerCard(context: Context) : ConnectCard(context, "", INTRO, inside = true) {
    companion object {
        const val INTRO = "The BotMonkey inbox on your computer answers at this address and checks this key."
        const val KEY_SAVED = "Saved. Paste a new key to replace it."
    }

    val address: TextInputEditText = field("Address (https://)", TEXT).second

    init { finishForm("Key", KEY_SAVED) }

    fun show(addressText: String, keySaved: Boolean, sentence: String) {
        address.setText(addressText)
        showSaved(keySaved, sentence)
    }
}

/**
 * The shareable build's "Where your shots go" card: two rows, one of them picked (a check mark, never only a
 * color), and the picked one's form under them. Nothing is picked at first. The picked row is where shots go,
 * once its Check connection has passed. It is "Set it up by hand" on the setup screen (intro/). Built in code, like GitHubCard; SetupShots renders it.
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class SetupCard(context: Context) : LinearLayout(context) {
    companion object {
        const val TITLE = "Where your shots go"
        const val PICK = "Pick one to start. You can change it later."
    }

    private class Choice(val route: WhereTo.Route, val name: String, val note: String)
    private val choices = listOf(
        Choice(WhereTo.Route.GITHUB, "GitHub", "You don't need a computer that stays on."),
        Choice(WhereTo.Route.SERVER, "My own server", "Shots go to a computer of yours that stays on."),
    )
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }
    private val pick = TextView(context).apply {
        text = PICK
        setTextColor(ContextCompat.getColor(context, R.color.cb_dim)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
    }
    val gitHub = GitHubCard(context, inside = true)
    val server = ServerCard(context)
    var onPick: (WhereTo.Route) -> Unit = {}

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.card)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        addView(TextView(context).apply {
            text = TITLE; typeface = runCatching { ResourcesCompat.getFont(context, R.font.inter_semibold) }.getOrNull()
            setTextColor(ContextCompat.getColor(context, R.color.cb_ink)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        })
        fun under(v: android.view.View, top: Int) =
            addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
        under(pick, 4); under(rows, 10); under(gitHub, 10); under(server, 10)
    }

    fun picked(route: WhereTo.Route?) {
        rows.removeAllViews()
        choices.forEachIndexed { i, ch ->
            rows.addView(HomeScreen.choiceRow(context, ch.name, "", listOf(ch.note), ch.route == route,
                ch.name + ". " + ch.note + if (ch.route == route) " Picked." else "") { onPick(ch.route) },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { if (i > 0) topMargin = dp(8) })
        }
        pick.visibility = if (route == null) VISIBLE else GONE
        gitHub.visibility = if (route == WhereTo.Route.GITHUB) VISIBLE else GONE
        server.visibility = if (route == WhereTo.Route.SERVER) VISIBLE else GONE
    }

    /** Wire the card to what is saved on the phone. [onChange] runs after a pick or a check. */
    fun start(activity: Activity, onChange: () -> Unit) {
        gitHub.onChecked = onChange; server.onChecked = onChange
        connectGitHub(activity, gitHub)
        server.show(ServerSend.address(activity), ServerSend.hasKey(activity),
            if (ServerSend.checked(activity)) Server.connected(ServerSend.address(activity)) else ConnectCard.NOT_CHECKED)
        server.button.setOnClickListener {
            val address = server.address.text.toString(); val key = server.typedSecret
            runCheck(activity, server) {
                val r = ServerSend.check(activity, address, key).also { if (it.ok) IntroStore(activity).agent = null }
                // The key was saved unless the address or the key itself was turned down before any check.
                val kept = r.sentence !in listOf(Server.BAD_ADDRESS, Server.NO_KEY, Server.KEY_AGAIN, Server.BAD_KEY)
                CheckResult(ServerSend.hasKey(activity), r.sentence, kept)
            }
        }
        onPick = { r -> WhereTo.pick(activity, r); picked(r); onChange() }
        picked(WhereTo.route(activity))
    }
}

internal class CheckResult(val hasSecret: Boolean, val sentence: String, val saved: Boolean)

/** Run a check off the main thread with the button resting, then show its sentence. */
internal fun runCheck(activity: Activity, card: ConnectCard, work: () -> CheckResult) {
    card.button.isEnabled = false
    card.result.text = ConnectCard.CHECKING
    thread {
        val r = work()
        activity.runOnUiThread {
            if (activity.isFinishing) return@runOnUiThread
            card.button.isEnabled = true
            card.checked(r.hasSecret, r.sentence, secretSaved = r.saved)
        }
    }
}

/** Fill the GitHub form from what is saved and wire its Check connection (the test app and the setup card). */
fun connectGitHub(activity: Activity, card: GitHubCard) {
    card.show(GitHubSend.repoText(activity), GitHubSend.prText(activity), GitHubSend.hasToken(activity),
        if (GitHubSend.checked(activity)) GitHub.connected(Repo.parse(GitHubSend.repoText(activity))!!, GitHubSend.prText(activity).toInt())
        else GitHubSend.stopped(activity) ?: ConnectCard.NOT_CHECKED)
    card.button.setOnClickListener {
        val repo = card.repo.text.toString(); val pr = card.pr.text.toString(); val token = card.typedSecret
        runCheck(activity, card) {
            val r = GitHubSend.check(activity, repo, pr, token).also { if (it.ok) IntroStore(activity).agent = null }
            // Here the repo was typed, so its name may be what's wrong.
            val typo = Repo.parse(repo)?.let { r.sentence == GitHub.cantOpen(it) } == true
            CheckResult(GitHubSend.hasToken(activity), if (typo) r.sentence + " Check the repo's name too." else r.sentence, r.sentence != GitHub.BAD_REPO && r.sentence != GitHub.BAD_PR)
        }
    }
}
