package com.monkeyhouse.claudebubble.send

import com.monkeyhouse.claudebubble.github.GitHub

/**
 * What the app says about a shot (no Android imports, SaidTest). [who] = "Claude" in the user's app and the GitHub
 * test app; in the shareable build the agent whose button was tapped, or "your agent" when nobody can know:
 * the sentence was copied by hand, it went to their own server, or it was set up by hand or by an older version.
 */
object Said {
    const val YOUR_AGENT = "your agent"

    fun who(agent: Agent?, public: Boolean) = if (public) agent?.shown ?: YOUR_AGENT else Agent.CLAUDE.shown

    fun sent(who: String, kind: GitHub.Kind, withWords: Boolean) = when {
        kind == GitHub.Kind.WORDS -> "Your words went to $who."
        withWords -> "Sent to $who with your words"
        else -> "Sent to $who"
    }

    /** Saved, but the comment that wakes Claude failed. Nobody else is known to wake up, so they get what to do. */
    fun savedNotTold(who: String, kind: GitHub.Kind): String {
        val what = when (kind) {
            GitHub.Kind.SCREENSHOT -> "Your shot"
            GitHub.Kind.PHOTO -> "Your photo"
            GitHub.Kind.WORDS -> "Your words"
        }
        if (who == Agent.CLAUDE.shown) return "$what ${if (kind == GitHub.Kind.WORDS) "were" else "was"} saved, but $who wasn't told."
        return "$what ${if (kind == GitHub.Kind.WORDS) "are" else "is"} in your inbox. Say \"Look at my BotMonkey inbox\" to $who."
    }

    const val NEW_KEY = "BotMonkey needs a new GitHub key."

    /** GitHub refused the key. Short, because Android cuts a pop-up after two lines; the next tap on the bubble opens the key step. */
    fun needsKey(saved: Boolean) = (if (saved) "Saved, but" else "Not sent.") + " $NEW_KEY Tap the bubble."

    /** Only Claude is known to wake up by itself for a shot, so only Claude is said to be watching. */
    fun connected(agent: Agent?, gitHub: Boolean) = when {
        !gitHub -> if (agent == Agent.CLAUDE) "Claude is watching your server." else "Your shots go to your server."
        agent == Agent.CLAUDE -> "Claude is watching your inbox."
        else -> "Your shots go to your inbox."
    }

    /** After the first shot got there. */
    fun lookAt(agent: Agent?) =
        if (agent == Agent.CLAUDE) "Now look at Claude. It should say \"Got your shot\" and tell you what you circled."
        else "Say \"Look at my BotMonkey inbox\" to ${who(agent, true)}. It should tell you what you circled."

    fun nothingYet(agent: Agent?) = "Nothing yet? " +
        if (agent == Agent.CLAUDE) "Say \"Look at my BotMonkey inbox\" to Claude. If it finds the shot, ask it to watch the inbox again."
        else "Ask ${who(agent, true)} to check that it can open the inbox it set up."

    fun answered(agent: Agent?) = if (agent == null) "My agent answered" else "${agent.shown} answered"

    fun justATap(agent: Agent?) =
        if (agent == Agent.CLAUDE) "That was a tap. Claude only wakes up for shots with words or marks, so hold the bubble instead."
        else "That was a tap. For this test, hold the bubble."
}
