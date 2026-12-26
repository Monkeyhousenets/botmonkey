package com.monkeyhouse.claudebubble.intro

import android.content.Context
import com.monkeyhouse.claudebubble.BuildConfig
import com.monkeyhouse.claudebubble.github.Repo
import com.monkeyhouse.claudebubble.send.Agent
import com.monkeyhouse.claudebubble.send.PairLine
import com.monkeyhouse.claudebubble.send.WhereTo

/**
 * Where someone is in the intro, so leaving halfway comes back to the same screen. No key or one-time code is
 * ever kept here.
 */
class IntroStore(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("intro", Context.MODE_PRIVATE)

    /** The intro was finished once: opening the app goes straight to its home screen. */
    var done: Boolean
        get() = p.getBoolean("done", false)
        set(v) = p.edit().putBoolean("done", v).apply()
    var step: Step
        get() = Step.of(p.getString("step", null))
        set(v) = p.edit().putString("step", v.name).apply()
    var skipped: Boolean
        get() = p.getBoolean("skipped", false)
        set(v) = p.edit().putBoolean("skipped", v).apply()
    /** Android was asked about notifications (either answer is fine). */
    var askedNotifications: Boolean
        get() = p.getBoolean("notifications", false)
        set(v) = p.edit().putBoolean("notifications", v).apply()

    /** The way picked on the setup screen. It becomes the real one only when its check has passed. */
    var way: WhereTo.Route?
        get() = p.getString("way", null)?.let { n -> WhereTo.Route.entries.firstOrNull { it.name == n } }
        set(v) = p.edit().putString("way", v?.name).apply()
    var copied: Boolean
        get() = p.getBoolean("copied", false)
        set(v) = p.edit().putBoolean("copied", v).apply()

    /** The agent whose button was tapped last, or null: copied by hand, their own server, or set up by hand or before 1.0.1. */
    var agent: Agent?
        get() = Agent.entries.firstOrNull { it.name == p.getString("agent", null) }
        set(v) = p.edit().putString("agent", v?.name).apply()

    /** GitHub's key page was opened, so pasting is next (not after a key that turned out to be wrong). */
    var keyMade: Boolean
        get() = p.getBoolean("key_made", false)
        set(v) = p.edit().putBoolean("key_made", v).apply()

    /** GitHub's line, after the yes to its question: it waits here while the key is made in the browser. */
    var line: PairLine.ToGitHub?
        get() = Repo.parse(p.getString("repo", "") ?: "")?.let { r -> p.getInt("pr", 0).takeIf { it > 0 }?.let { PairLine.ToGitHub(r, it) } }
        set(v) = p.edit().putString("repo", v?.repo?.full).putInt("pr", v?.pr ?: 0).apply()

    companion object {
        /** The shareable build shows the intro until it was finished once. No other build has it. */
        fun due(c: Context) = BuildConfig.PUBLIC_BUILD && !IntroStore(c).done
    }
}
