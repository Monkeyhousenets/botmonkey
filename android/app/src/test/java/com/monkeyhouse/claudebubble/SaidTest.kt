package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.github.GitHub.Kind
import com.monkeyhouse.claudebubble.send.Agent
import com.monkeyhouse.claudebubble.send.Said
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SaidTest {
    @Test fun followsThePick() {
        assertEquals("Sent to Claude", Said.sent(Said.who(Agent.CLAUDE, true), Kind.SCREENSHOT, false))
        assertEquals("Sent to Codex", Said.sent(Said.who(Agent.CODEX, true), Kind.PHOTO, false))
        assertEquals("Sent to Codex with your words", Said.sent(Said.who(Agent.CODEX, true), Kind.SCREENSHOT, true))
        assertEquals("Sent to your agent", Said.sent(Said.who(null, true), Kind.SCREENSHOT, false))
        assertEquals("Your words went to your agent.", Said.sent(Said.who(null, true), Kind.WORDS, true))
    }

    @Test fun timsAppAlwaysSaysClaude() {
        for (a in listOf(null, Agent.CLAUDE, Agent.CODEX)) assertEquals("Claude", Said.who(a, false))
        assertEquals("Your words went to Claude.", Said.sent(Said.who(null, false), Kind.WORDS, true))
    }

    @Test fun onlyClaudeIsSaidToWatch() {
        for (a in listOf(null, Agent.CODEX)) for (gh in listOf(true, false)) {
            val all = Said.connected(a, gh) + Said.lookAt(a) + Said.nothingYet(a) + Said.answered(a) + Said.justATap(a)
            assertFalse(all, "watch" in all || "wakes" in all || "Claude" in all)
        }
    }

    @Test fun savedButTheCommentFailed() {
        assertEquals("Your words were saved, but Claude wasn't told.", Said.savedNotTold("Claude", Kind.WORDS))
        assertEquals("Your shot is in your inbox. Say \"Look at my BotMonkey inbox\" to Codex.", Said.savedNotTold("Codex", Kind.SCREENSHOT))
        assertEquals("Your words are in your inbox. Say \"Look at my BotMonkey inbox\" to your agent.", Said.savedNotTold("your agent", Kind.WORDS))
    }

    @Test fun gitHubRefusedTheKey() {
        assertEquals("Not sent. BotMonkey needs a new GitHub key. Tap the bubble.", Said.needsKey(saved = false))
        assertEquals("Saved, but BotMonkey needs a new GitHub key. Tap the bubble.", Said.needsKey(saved = true))
    }
}
