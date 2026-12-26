package com.monkeyhouse.claudebubble.intro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.ViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.monkeyhouse.claudebubble.R
import com.monkeyhouse.claudebubble.home.GestureIconView
import com.monkeyhouse.claudebubble.home.HomeLayout
import com.monkeyhouse.claudebubble.send.PairLine
import com.monkeyhouse.claudebubble.send.SetupCard
import com.monkeyhouse.claudebubble.send.Agent
import com.monkeyhouse.claudebubble.send.Said
import com.monkeyhouse.claudebubble.send.SetupLinks
import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.send.keySteps

/** Everything a tap in the intro can ask for (the practice page has its own gestures). */
enum class Act {
    NEXT, SKIP_PRACTICE, GITHUB, SERVER, COPY, CLAUDE, CODEX, COPIED_BY_HAND, PASTE_LINE, MAKE_KEY, PASTE_KEY, LATER, BY_HAND, WITH_CLAUDE,
    TURN_ON, GRAY_SWITCH, NO_BUBBLE_YET, SET_UP_NOW, NOTHING_YET,
}

/** What the setup screen shows. [agent] = the one opened last. [place] = where the agent's line sends the shots, once it was said yes to. */
data class SetupState(
    val way: WhereTo.Route? = null, val copied: Boolean = false, val agent: Agent? = null, val place: String? = null, val connected: Boolean = false,
    val note: String? = null, val busy: Boolean = false, val failed: Boolean = false, val fromHome: Boolean = false,
    /** GitHub's key page was opened: "Paste it" is the next step, not "Make a key". */
    val keyMade: Boolean = false,
)

/** The intro's pages except the practice, built from plain values so IntroShots can render each one. */
@SuppressLint("SetTextI18n")
class IntroPages(private val c: Context, private val act: (Act) -> Unit) {
    private fun d(v: Number) = c.dp(v)
    private fun bold(s: SpannableStringBuilder, part: String) = s.apply {
        val at = indexOf(part)
        if (at >= 0) setSpan(TypefaceSpan(c.semibold()), at, at + part.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    private fun rich(text: String, vararg parts: String) = SpannableStringBuilder(text).also { s -> parts.forEach { bold(s, it) } }

    fun welcome(): View = Page(c, Step.WELCOME).apply {
        // Sideways the words sit beside the picture, so the name is seen without scrolling.
        val beside = if (c.sideways) add(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }) else null
        val picture = Drawing(c, 368, 330) {
            at(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                background = box(WHITE, d(26).toFloat(), INK, d(7))
                setPadding(d(21), d(25), d(21), d(12))
                addView(drawn("Saturday picnic", 17f, true))
                for (t in Picnic.LIST.take(4)) {
                    addView(LinearLayout(c).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(9), 0, d(9))
                        addView(View(c).apply { background = box(0, d(4).toFloat(), 0xFF7B858D.toInt(), d(2)) }, LinearLayout.LayoutParams(d(16), d(16)))
                        addView(drawn(t, 14f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = d(8) })
                    })
                    addView(View(c).apply { setBackgroundColor(0xFFE4E7EA.toInt()) }, lp(h = d(1)))
                }
            }, 38, 0, 250, 322)
            at(BlueLoop(c), 0, 0, 368, 330)
            at(sayBubble(c, "Make this pink lemonade."), 92, 226, 172)
            at(ImageView(c).apply { setImageResource(R.drawable.ic_claude_bubble_screen) }, 253, 113, 111, 111)
        }
        if (beside == null) add(picture) else {
            beside.addView(picture, LinearLayout.LayoutParams(d(280), -2))
            into = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            beside.addView(into, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = d(24) })
        }
        title("BotMonkey").apply { (layoutParams as LinearLayout.LayoutParams).topMargin = d(if (beside == null) 20 else 0) }
        add(label(c, "A monkey for your bots.", 20f, bold = true), 8)
        text("It's a bubble that floats over your apps. Show Claude your screen, draw on it and say what you want, without leaving the app.")
        button("Get started", Btn.Kind.MAIN) { act(Act.NEXT) }
        button("I know how it works. Go to setup.", Btn.Kind.LINK) { act(Act.SKIP_PRACTICE) }
    }

    /** Text inside a drawing: in dp, so it stays inside its frame. */
    private fun drawn(t: String, size: Float, b: Boolean = false) =
        label(c, t, size, bold = b).apply { setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size) }

    // Setup --------------------------------------------------------------------------------------

    fun setup(s: SetupState): View = Page(c, if (s.fromHome) null else Step.SETUP).apply {
        title("Let your agent set it up")
        if (s.way == null) {
            text("First, where should your shots go?")
            add(card(c, big("GitHub", "A private repo of your own. You don't need a computer that stays on.", Act.GITHUB),
                big("My own server", "A folder on your computer that stays on.", Act.SERVER)), 14)
        } else {
            val gh = s.way == WhereTo.Route.GITHUB
            // Up here because the bottom of the page slides under Continue on a normal phone.
            val notYet = gh && s.note == null && !s.connected
            if (notYet) text("Nothing is sent until this is connected.")
            add(LinearLayout(c).apply {
                addView(switch("GitHub", gh, Act.GITHUB), lp(0, weight = 1f))
                addView(switch("My own server", !gh, Act.SERVER), lp(0, weight = 1f).apply { marginStart = d(8) })
            }, 14)
            add(steps(s, gh), 14)
            val text = when {
                s.note != null -> inIntroWords(s.note)
                s.connected -> "$CONNECTED ${Said.connected(s.agent.takeIf { gh }, gh)}"
                else -> "Your agent uses the way you already reach your server. If you don't have one yet, it helps you pick."
            }
            // What went wrong stands out from what to do about it.
            val first = if (s.note != null && ". " in text) text.substringBefore(". ") + "." else CONNECTED
            if (!notYet) add(note(c, rich(text, first), live = true), 14)
            button(if (s.fromHome) "Done" else "Continue", Btn.Kind.MAIN, s.connected || s.fromHome) { act(Act.NEXT) }
        }
        when {
            s.fromHome -> button(BY_HAND, Btn.Kind.LINK) { act(Act.BY_HAND) }
            !s.connected -> pair("Finish this later" to { act(Act.LATER) }, BY_HAND to { act(Act.BY_HAND) })
        }
    }

    private fun big(title: String, line: String, a: Act) = row(c, mark(c, false, null), title, line).apply {
        isClickable = true; isFocusable = true
        contentDescription = "$title. $line"
        setOnClickListener { act(a) }
    }

    /** The picked one has a check mark and a solid outline, the other a dashed one. */
    private fun switch(name: String, on: Boolean, a: Act) = Btn(c, if (on) "✓ $name" else name, Btn.Kind.OUTLINE) { act(a) }.apply {
        background = if (on) box(WHITE, d(14).toFloat(), INK, d(2.5f)) else box(WHITE, d(14).toFloat(), EDGE, d(1.5f), d(4).toFloat())
        setPadding(d(6), d(8), d(6), d(8))
        contentDescription = name
        isSelected = on
        ViewCompat.setStateDescription(this, if (on) "Picked" else "Not picked")
    }

    private fun steps(s: SetupState, gh: Boolean) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.card)
        setPadding(d(16), d(6), d(16), d(10))
        val lineDone = s.connected || s.place != null
        fun button(t: String, kind: Btn.Kind, a: Act) = Btn(c, t, kind) { act(a) }.apply { isEnabled = !s.busy }

        val said = if (gh) SetupLinks.ASK else SetupLinks.ASK_SERVER
        addView(row(c, mark(c, s.copied || lineDone, 1), if (gh) "Paste this to Claude or Codex" else "Paste this to Claude Code or Codex on your server",
            if (gh && !lineDone) "Either button copies it first." else null, true,
            LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                addView(CopyText(c, said) { act(Act.COPIED_BY_HAND) }, lp())
                if (gh && !lineDone) addView(label(c, CLOUD, 14.5f, DIM), lp(top = d(8)))
            }))
        val kind = if (s.copied) Btn.Kind.OUTLINE else Btn.Kind.ORANGE
        if (lineDone && !s.failed) Unit
        else if (gh) addView(LinearLayout(c).apply {
            isBaselineAligned = false
            // Both stay tappable. The one that was opened has the check mark.
            for ((agent, a) in listOf(Agent.CLAUDE to Act.CLAUDE, Agent.CODEX to Act.CODEX)) {
                val open = "Open ${agent.shown}"
                val used = s.copied && s.agent == agent
                addView(button(if (used) "✓ Copied.\n$open" else open, kind, a).apply {
                    contentDescription = if (used) "Copied. $open" else "Copy and open ${agent.shown}"
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (agent != Agent.CLAUDE) marginStart = d(8) })
            }
        }, lp(top = d(2)))
        else addView(button(if (s.copied) "✓ Copied" else "Copy it", kind, Act.COPY), lp(top = d(2)))

        val place = s.place
        addView(row(c, mark(c, lineDone, 2), "Paste your agent's line", when {
            place != null -> rich("Your shots will go to ${if (gh) "your private GitHub repo" else "your own server"}:\n${place.removePrefix("github.com/")}", place.removePrefix("github.com/"))
            gh -> "Your agent gives you one line to copy when it is ready."
            else -> "It works once, for 10 minutes. You don't need to copy a key."
        }, true))
        if (!lineDone || s.failed || s.fromHome) addView(button(if (lineDone) "Paste a new line" else "Paste your agent's line",
            if (s.copied && !lineDone) Btn.Kind.ORANGE else Btn.Kind.OUTLINE, Act.PASTE_LINE), lp(top = d(2)))

        if (gh) {
            addView(row(c, mark(c, s.connected, 3), "Add your GitHub key",
                when {
                    s.connected -> "Saved on this phone only."
                    lineDone -> "The key lets this app save your shots. It goes here in the app, never to ${s.agent?.shown ?: Said.YOUR_AGENT} or in a chat."
                    else -> "It works for that one repo. Paste it here, never in a chat."
                }, true,
                if (lineDone && !s.connected) keySteps(c, place?.substringAfterLast('/'), "key", "Come back here and tap Paste\u00A0it.", "Paste\u00A0it") else null))
            if (lineDone && !s.connected) addView(LinearLayout(c).apply {
                // Lined up by their edges, not their words: with big text the taller one was cut off at the bottom.
                isBaselineAligned = false
                addView(button("Make a key\u00A0↗", if (s.keyMade) Btn.Kind.OUTLINE else Btn.Kind.ORANGE, Act.MAKE_KEY), lp(0, -1, weight = 1f))
                addView(button("Paste it", if (s.keyMade) Btn.Kind.ORANGE else Btn.Kind.OUTLINE, Act.PASTE_KEY), lp(0, -1, weight = 1f).apply { marginStart = d(8) })
            }, lp(top = d(2)))
        }
    }

    /** "Set it up by hand": the same card the app always had. */
    fun byHand(card: SetupCard, connected: Boolean, fromHome: Boolean): View = Page(c, if (fromHome) null else Step.SETUP).apply {
        add(card, 4)
        button(if (fromHome) "Done" else "Continue", Btn.Kind.MAIN, connected || fromHome) { act(Act.NEXT) }
        button("Let your agent do it instead", Btn.Kind.LINK) { act(Act.WITH_CLAUDE) }
    }

    // Turn on, first shot, ready -----------------------------------------------------------------

    /** [yes] = what Android has said yes to: float over apps, notifications, see the screen. */
    fun turnOn(yes: List<Boolean>, grayOpen: Boolean): View = Page(c, Step.TURN_ON).apply {
        title("Turn on the bubble")
        text("Android asks you three things.")
        val rows = listOf(
            "Float over other apps" to "So the bubble stays on top of the app you're in.",
            "Show a notification" to "It has the Stop button. You can say no.",
            "See your screen" to "Tap Start. Android asks this each time you turn the bubble on.",
        ).mapIndexed { i, (t, l) -> row(c, mark(c, yes[i], i + 1), t, l) }
        add(card(c, *rows.toTypedArray()), 14)
        add(note(c, rich("BotMonkey takes a picture only when you use the bubble. Android asks about the camera and microphone the first time you use them.",
            "BotMonkey takes a picture only when you use the bubble.")), 14)
        val left = yes.indexOf(false)
        if (left == 0) {
            add(Btn(c, "Is the first switch gray?", Btn.Kind.LINK) { act(Act.GRAY_SWITCH) }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 0)
                paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                ViewCompat.setStateDescription(this, if (grayOpen) "Open" else "Closed")
            }, 4)
            if (grayOpen) add(note(c, rich("Android can lock it for apps that don't come from the Play Store. Open BotMonkey's App info, tap ⋮ at the top, then tap Allow restricted settings.",
                "Allow restricted settings"), live = true), 2)
        }
        when (left) {
            -1 -> button("Continue", Btn.Kind.MAIN) { act(Act.NEXT) }
            else -> {
                button(if (left == 0) "Turn it on" else "Next", Btn.Kind.MAIN) { act(Act.TURN_ON) }
                button("Do it later in the app", Btn.Kind.LINK) { act(Act.NO_BUBBLE_YET) }
            }
        }
    }

    /** The test page: the real bubble floats over it. [say] replaces the line under the title. */
    fun firstShot(bubbleOn: Boolean, say: String?): View = Page(c, Step.FIRST_SHOT).apply {
        title("Send your first shot")
        text(if (!bubbleOn) "The bubble is off. Turn it on to send your first shot."
            else say ?: "Hold the bubble, circle the monkey and say hi. Then tap Send.")
            .accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        add(Drawing(c, 368, 260) { at(MonkeyDisc(c), 30, 20, 230, 230) }, 14)
        if (!bubbleOn) button("Turn on the bubble", Btn.Kind.MAIN) { act(Act.TURN_ON) }
        button("Skip the test", Btn.Kind.LINK) { act(Act.NEXT) }
    }

    fun sent(nothingYet: Boolean, agent: Agent?): View = Page(c, Step.FIRST_SHOT).apply {
        title("Your shot is in your inbox")
        text(Said.lookAt(agent))
        add(Drawing(c, 368, 220) {
            at(MonkeyDisc(c), 20, 40, 150, 150)
            at(sayBubble(c, (if (agent == Agent.CLAUDE) "Got your shot. " else "") + "You circled the monkey.", 17f), 182, 66, 178)
        })
        if (nothingYet) add(note(c, rich(Said.nothingYet(agent), "Nothing yet?"), live = true), 14)
        button(Said.answered(agent), Btn.Kind.MAIN) { act(Act.NEXT) }
        if (!nothingYet) button("Nothing yet", Btn.Kind.LINK) { act(Act.NOTHING_YET) }
    }

    /** Instead of the test, when the setup was put off. */
    fun bubbleIsOn(): View = Page(c, Step.FIRST_SHOT).apply {
        title("The bubble is on")
        text("To send your first shot, let your agent set up your inbox.")
        add(Drawing(c, 368, 230) { at(ImageView(c).apply { setImageResource(R.drawable.ic_claude_bubble_screen) }, 93, 18, 181, 181) })
        button("Set it up now", Btn.Kind.MAIN) { act(Act.SET_UP_NOW) }
        button("Do it later in the app", Btn.Kind.LINK) { act(Act.NEXT) }
    }

    fun ready(connected: Boolean, bubbleOn: Boolean): View = Page(c, Step.READY).apply {
        title(if (connected && bubbleOn) "You're ready" else "Almost ready")
        text(when {
            !connected && bubbleOn -> "Let your agent set up your inbox when you have a minute. Everything else is on."
            !connected -> "Turn on the bubble and let your agent set up your inbox when you have a minute."
            !bubbleOn -> "Turn on the bubble in the app when you want to use it."
            else -> "Open any app. The bubble comes with you."
        })
        add(card(c, move(HomeLayout.Icon.TAP, "Tap", "Sends your screen as it is."),
            move(HomeLayout.Icon.HOLD, "Hold", "Draw on the screen and talk, then send."),
            move(HomeLayout.Icon.DOUBLE_TAP, "Double tap", "Switches between screenshot, photo and talk."),
            move(HomeLayout.Icon.DRAG, "Drag to the ✕", "Puts the bubble away.")), 14)
        add(note(c, "You can see this tour again from the app's home screen."), 14)
        button("Done", Btn.Kind.MAIN) { act(Act.NEXT) }
    }

    private fun move(i: HomeLayout.Icon, title: String, line: String) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(13), 0, d(13))
        addView(GestureIconView(c).apply { icon = i; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(d(32), d(32)))
        addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(c, title, 17f, bold = true)); addView(label(c, line, 15f, SOFT))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = d(14) })
    }

    companion object {
        private const val CONNECTED = "✓ Connected."
        private const val CLOUD = "When it asks where to run, pick the cloud, not your own computer."
        private const val BY_HAND = "Set it up by hand"
    }
}

/** The sentence for the agent. Hold it to select and copy it, for people who use another agent: [onCopy]. */
@SuppressLint("ViewConstructor")
private class CopyText(c: Context, said: String, private val onCopy: () -> Unit) : AppCompatTextView(c) {
    init {
        text = said
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f); setTextColor(INK)
        typeface = Typeface.MONOSPACE
        background = box(0xFFF0ECE5.toInt(), c.dp(8).toFloat()); setPadding(c.dp(10), c.dp(8), c.dp(10), c.dp(8))
        setTextIsSelectable(true)
        highlightColor = 0x66D97757
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        val done = super.onTextContextMenuItem(id)
        if (done && id == android.R.id.copy) post(onCopy)  // after Android has put its copy menu away
        return done
    }
}

/** The agent's line was pasted: where the shots would go, and a yes or no before anything is saved. */
internal fun askFirst(c: Context, line: PairLine, now: String?, yes: () -> Unit) =
    MaterialAlertDialogBuilder(c, R.style.ThemeOverlay_ClaudeBubble_Dialog)
        .setTitle(SetupCard.TITLE)
        .setMessage(line.question(now))
        .setPositiveButton("Yes") { _, _ -> yes() }
        .setNegativeButton("No", null)

/** The home screen's "Where your shots go": what works today. A tap opens the setup screen. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class WhereCard(c: Context) : LinearLayout(c) {
    private val state = note(c, "")

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.card)
        setPadding(c.dp(16), c.dp(16), c.dp(16), c.dp(16))
        isFocusable = true
        addView(LinearLayout(c).apply {
            addView(label(c, SetupCard.TITLE, 19f, bold = true), lp(0, weight = 1f))
            addView(label(c, "›", 19f).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO })
        }, lp())
        addView(state, lp(top = c.dp(10)))
        show(null)
    }

    /** [stopped] = GitHub refuses the key that worked before. */
    fun show(connected: WhereTo.Route?, stopped: Boolean = false) {
        val (first, rest) = if (stopped) "GitHub needs a new key." to " Nothing is sent until then." else when (connected) {
            WhereTo.Route.GITHUB -> "✓ GitHub." to " Connected."
            WhereTo.Route.SERVER -> "✓ My own server." to " Connected."
            else -> "Not set up yet." to " Let your agent set it up."
        }
        state.text = SpannableStringBuilder(first + rest).apply { setSpan(TypefaceSpan(context.semibold()), 0, first.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}

/** The home screen's way back into the intro. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class TourCard(c: Context) : LinearLayout(c) {
    init {
        setBackgroundResource(R.drawable.card)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = c.dp(58)
        setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8))
        isFocusable = true
        contentDescription = "See the tour again"
        addView(label(c, "See the tour again", 15.5f, bold = true), lp(0, weight = 1f))
        addView(label(c, "›", 19f))
    }
}
