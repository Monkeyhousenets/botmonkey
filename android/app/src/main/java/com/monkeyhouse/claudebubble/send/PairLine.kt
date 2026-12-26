package com.monkeyhouse.claudebubble.send

import com.monkeyhouse.claudebubble.BuildConfig
import com.monkeyhouse.claudebubble.github.Repo
import java.net.URLEncoder

/**
 * The one line Claude gives at the end of its setup, to paste into the app (no Android imports, PairLineTest):
 *   botmonkey://github/<owner>/<repo>/<pull request number>
 *   botmonkey://server/<host[:port]>/<one-time code>
 *
 * A line says where every shot will go, so a wrong one could send them to a stranger. The app therefore reads
 * it only when its paste button is tapped, never opens it as a link, and shows [question] first: nothing is
 * saved, and no server hears from the app, before the answer is yes.
 */
sealed class PairLine {
    /** The key is still missing: it is made on GitHub and pasted into the app, never into a chat. */
    data class ToGitHub(val repo: Repo, val pr: Int) : PairLine()

    /** [code] works once, for 10 minutes; the server swaps it for the key ([Server.pair]). */
    class ToServer(val host: String, val code: String) : PairLine() {
        val address get() = "https://$host"
        override fun toString() = "ToServer($host)"
    }

    /** The place as it is shown: the whole name, so a look-alike can be spotted. */
    val place get() = when (this) {
        is ToGitHub -> "github.com/${repo.full}"
        is ToServer -> host
    }

    /** What to ask before anything is saved. [now] = the place that works today, or null. */
    fun question(now: String?): String = when (now) {
        null -> "Your shots will go to $place. Is that yours?"
        place -> "Your shots already go to $place. Connect it again?"
        else -> "Your shots go to $now now. Send them to $place instead?"
    }

    companion object {
        const val NONE = "There's no BotMonkey line on the clipboard. Copy the line your agent gave you, then tap Paste again."
        const val SEVERAL = "There's more than one BotMonkey line on the clipboard. Copy just the newest one."

        private val ANY = Regex("botmonkey://[^\\s`\"'<>()]+", RegexOption.IGNORE_CASE)
        private val GITHUB = Regex("botmonkey://github/([^/]+)/([^/]+)/([1-9][0-9]{0,8})/?", RegexOption.IGNORE_CASE)
        // Plain letters only, so a look-alike letter from another alphabet is refused.
        private val SERVER = Regex("botmonkey://server/([a-z0-9](?:[a-z0-9.-]*[a-z0-9])?(?::[0-9]{1,5})?)/([a-z0-9_-]{8,90})/?", RegexOption.IGNORE_CASE)

        /** The lines in what was copied (Claude's sentence around it doesn't matter). */
        private fun found(text: String) = ANY.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '*') }.distinct().toList()

        /** The one line in what was copied, or null. */
        fun parse(text: String): PairLine? {
            val line = found(text).singleOrNull() ?: return null
            GITHUB.matchEntire(line)?.destructured?.let { (owner, name, pr) ->
                return Repo.parse("$owner/$name")?.let { ToGitHub(it, pr.toInt()) }
            }
            return SERVER.matchEntire(line)?.destructured?.let { (host, code) -> ToServer(host.lowercase(), code) }
        }

        /** Why [parse] gave nothing. Never repeats what was on the clipboard: it can hold anything. */
        fun problem(text: String) = if (found(text).size > 1) SEVERAL else NONE
    }
}

/** GitHub's key on the clipboard. */
object GitHubKey {
    const val NONE = "There's no GitHub key on the clipboard. Copy it from GitHub's page, then tap Paste it again."
    private val KEY = Regex("(?:github_pat_|gh[pousr]_)[A-Za-z0-9_]{16,}")

    /** The one key in what was copied, or null. Anything else on the clipboard never leaves the phone. */
    fun find(text: String): String? = KEY.findAll(text).map { it.value }.distinct().singleOrNull()
}

/** The two pages the setup opens in the browser, and the two sentences to give the agent. */
object SetupLinks {
    /** GitHub's page for a new key, filled in: this app's name, 90 days, and only what sending a shot needs. */
    private const val GITHUB_KEY = "https://github.com/settings/personal-access-tokens/new?name=BotMonkey" +
        "&description=Lets+the+BotMonkey+app+send+shots&expires_in=90&contents=write&pull_requests=write"

    /** The same page with the repo's [owner] picked. GitHub has no way to pick the repo itself from a link. */
    fun gitHubKey(owner: String?) = GITHUB_KEY + if (owner == null) "" else "&target_name=" + URLEncoder.encode(owner, "UTF-8")

    /** What to ask the agent. The README of the public repo says the same sentence. */
    const val ASK = "Set up BotMonkey for me. Follow https://github.com/${BuildConfig.PUBLIC_REPO}/blob/main/SETUP.md"

    /** The same for "My own server", said to the agent that runs there. */
    const val ASK_SERVER = "Set up BotMonkey on this server. Follow https://github.com/${BuildConfig.PUBLIC_REPO}/blob/main/SETUP.md"

    /** Claude Code with [ASK] already typed. */
    val CLAUDE get() = "https://claude.ai/code?prompt=" + URLEncoder.encode(ASK, "UTF-8").replace("+", "%20")

    /** Codex on the web (or in the ChatGPT app, if the phone hands it over). It takes no typed-in text: people paste. */
    const val CODEX = "https://chatgpt.com/codex"
}

/** The agents the setup screen can open. */
enum class Agent(val shown: String) {
    CLAUDE("Claude"), CODEX("Codex");
    val link get() = if (this == CLAUDE) SetupLinks.CLAUDE else SetupLinks.CODEX
}
