package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.github.Repo
import com.monkeyhouse.claudebubble.send.GitHubKey
import com.monkeyhouse.claudebubble.send.Agent
import com.monkeyhouse.claudebubble.send.PairLine
import com.monkeyhouse.claudebubble.send.SetupLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The line Claude gives to paste, and the question asked before it counts. */
class PairLineTest {
    private val gitHub = "botmonkey://github/example/botmonkey-inbox/1"
    private val code = "Ab3_dE-fGh1jKlMnOpQr_w"
    private val server = "botmonkey://server/shots.example.com/$code"

    @Test fun gitHubLine() {
        assertEquals(PairLine.ToGitHub(Repo.parse("example/botmonkey-inbox")!!, 1), PairLine.parse(gitHub))
        assertEquals("github.com/example/botmonkey-inbox", PairLine.parse(gitHub)!!.place)
    }

    @Test fun serverLine() {
        val l = PairLine.parse(server) as PairLine.ToServer
        assertEquals("https://shots.example.com", l.address); assertEquals(code, l.code)
        assertEquals("shots.example.com:8443", PairLine.parse("botmonkey://server/Shots.Example.com:8443/$code")!!.place)
    }

    @Test fun theSentenceAroundItDoesNotMatter() {
        for (t in listOf("  $gitHub \n", "`$gitHub`", "Paste this into BotMonkey: $gitHub.", "```\n$gitHub\n```", "**$gitHub**", "$gitHub\n$gitHub"))
            assertTrue(t, PairLine.parse(t) is PairLine.ToGitHub)
        // A code may end in - or _, so those stay.
        assertEquals("abcdefgh-_", (PairLine.parse("botmonkey://server/a.example/abcdefgh-_") as PairLine.ToServer).code)
    }

    @Test fun anythingElseIsNotALine() {
        for (t in listOf("", "hello", "https://github.com/example/botmonkey-inbox/pull/1", "botmonkey://", "botmonkey://github/example/x",
            "botmonkey://github/example/x/0", "botmonkey://github/example/x/-1", "botmonkey://github/example/../1", "botmonkey://github/example/x/1/2",
            "botmonkey://github/example/x/99999999999", "botmonkey://other/shots.example.com/$code", "botmonkey://server/shots.example.com",
            "botmonkey://server/shots.example.com/short", "botmonkey://server/me:pw@shots.example.com/$code",
            "botmonkey://server/github.com@shots.example.com/$code", "botmonkey://server/shots.example.com/a/$code",
            "botmonkey://server/shots.ex\u0430mple.com/$code", "botmonkey://server/shots.example.com?x=/$code")) {
            assertNull(t, PairLine.parse(t))
            assertEquals(PairLine.NONE, PairLine.problem(t))
        }
    }

    @Test fun twoDifferentLinesAreNotGuessedBetween() {
        assertNull(PairLine.parse("$gitHub\n$server"))
        assertEquals(PairLine.SEVERAL, PairLine.problem("$gitHub\n$server"))
    }

    @Test fun alwaysAsksAndNamesBothPlaces() {
        val l = PairLine.parse(server)!!
        assertEquals("Your shots will go to shots.example.com. Is that yours?", l.question(null))
        assertEquals("Your shots go to github.com/example/botmonkey-inbox now. Send them to shots.example.com instead?",
            l.question("github.com/example/botmonkey-inbox"))
        assertEquals("Your shots already go to shots.example.com. Connect it again?", l.question("shots.example.com"))
    }

    @Test fun theCodeIsNeverWrittenOut() {
        val l = PairLine.parse(server)!!
        for (s in listOf(l.toString(), l.place, l.question(null), PairLine.problem(server))) assertFalse(s, code in s)
    }

    @Test fun claudeOpensWithTheSentenceTyped() {
        assertTrue(SetupLinks.CLAUDE, SetupLinks.CLAUDE.startsWith("https://claude.ai/code?prompt=Set%20up%20BotMonkey%20for%20me.%20Follow%20https%3A%2F%2Fgithub.com%2F"))
        assertTrue(SetupLinks.CLAUDE.endsWith("%2Fblob%2Fmain%2FSETUP.md"))
        assertFalse('+' in SetupLinks.CLAUDE)
        assertTrue(Agent.CLAUDE.link == SetupLinks.CLAUDE)
        assertTrue(Agent.CODEX.link == "https://chatgpt.com/codex")
    }

    @Test fun theKeyPageOpensOnTheReposOwner() {
        assertTrue(SetupLinks.gitHubKey("sam-example").endsWith("&contents=write&pull_requests=write&target_name=sam-example"))
        assertTrue(SetupLinks.gitHubKey(null).endsWith("&pull_requests=write"))
    }

    /** Only something shaped like GitHub's key is ever taken from the clipboard. */
    @Test fun gitHubKeyOnTheClipboard() {
        val key = "github_pat_" + "A1b2_".repeat(8)
        assertEquals(key, GitHubKey.find(key))
        assertEquals(key, GitHubKey.find("  my key: $key\n"))
        assertEquals("ghp_" + "x".repeat(36), GitHubKey.find("ghp_" + "x".repeat(36)))
        assertNull(GitHubKey.find("a bank password"))
        assertNull(GitHubKey.find("github_pat_short"))
        assertNull(GitHubKey.find("$key and ghp_" + "x".repeat(36)))
        assertNull(GitHubKey.find(""))
    }
}
