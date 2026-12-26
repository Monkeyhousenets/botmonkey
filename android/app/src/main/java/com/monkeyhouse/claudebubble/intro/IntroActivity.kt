package com.monkeyhouse.claudebubble.intro

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.monkeyhouse.claudebubble.ClaudeBubbleActivity
import com.monkeyhouse.claudebubble.ClaudeBubbleService
import com.monkeyhouse.claudebubble.MainActivity
import com.monkeyhouse.claudebubble.R
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.github.GitHubSend
import com.monkeyhouse.claudebubble.send.GitHubKey
import com.monkeyhouse.claudebubble.send.PairLine
import com.monkeyhouse.claudebubble.send.ServerSend
import com.monkeyhouse.claudebubble.send.SetupCard
import com.monkeyhouse.claudebubble.send.Agent
import com.monkeyhouse.claudebubble.send.Said
import com.monkeyhouse.claudebubble.send.SetupLinks
import com.monkeyhouse.claudebubble.send.Shot
import com.monkeyhouse.claudebubble.send.WhereTo
import kotlin.concurrent.thread

/**
 * The shareable app's intro (only its manifest has this screen). Three ways in:
 *   intro  the first open, until it was finished once. It remembers the screen, so leaving is fine.
 *   setup  from the home screen's "Where your shots go": just the setup screen.
 *   tour   "See the tour again", from the start. It changes nothing that is set up.
 *
 * The clipboard is read only when a paste button is tapped, and a line from Claude is used only after a yes
 * to its question. Keys go straight to the check and are never shown, logged or kept here.
 */
class IntroActivity : AppCompatActivity() {

    companion object {
        private const val WAY_IN = "way_in"
        private const val INTRO = "intro"
        private const val SETUP = "setup"
        private const val TOUR = "tour"
        private fun open(c: Context, how: String) = Intent(c, IntroActivity::class.java).putExtra(WAY_IN, how)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun intro(c: Context) = open(c, INTRO)
        fun setup(c: Context) = open(c, SETUP)
        fun tour(c: Context) = open(c, TOUR)
        private const val TWO_TAPS = "That switches modes. For this test, hold the bubble."
        private const val WORKING = "Checking the connection…"
    }

    private lateinit var store: IntroStore
    private lateinit var root: FrameLayout
    private val pages by lazy { IntroPages(this, ::act) }
    private var step = Step.WELCOME
    private var practice = Practice()
    private var practiceView: PracticeView? = null

    // The setup screen
    private var hand: SetupCard? = null
    private var note: String? = null
    private var busy = false
    private var failed = false

    // The last screens
    private var grayOpen = false
    private var sent = false
    private var nothingYet = false
    /** The gentle line after a tap or a double tap, which this test keeps from being sent. */
    private var hint: String? = null
    private var bubbleSeen = false

    private val wayIn get() = intent?.getStringExtra(WAY_IN) ?: INTRO
    private val fromHome get() = wayIn == SETUP

    private val sentListener: (Shot) -> Unit = { if (step == Step.FIRST_SHOT && !sent) { sent = true; show() } }

    private val onlyHold: (Boolean) -> Boolean = { double ->
        (step == Step.FIRST_SHOT && !sent && WhereTo.connected(this) != null).also {
            if (it) { hint = if (double) TWO_TAPS else Said.justATap(store.agent); show() }
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        store.askedNotifications = true  // either answer is fine
        show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = IntroStore(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(this)
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, i -> fit(i); i }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        WhereTo.onSent = sentListener
        begin(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val before = wayIn
        setIntent(intent)
        if (wayIn != before) begin(null) else { if (step == Step.SETUP && !busy) enterSetup(); show() }
    }

    private fun begin(saved: Bundle?) {
        practice = Practice()
        hand = null; note = null; failed = false; sent = false; hint = null; nothingYet = false
        step = when (wayIn) {
            SETUP -> Step.SETUP
            TOUR -> Step.of(saved?.getString("step"))
            else -> store.step
        }
        sent = saved?.getBoolean("sent") ?: false
        if (step == Step.SETUP) enterSetup()
        show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("step", step.name)
        outState.putBoolean("sent", sent)
    }

    override fun onDestroy() {
        if (WhereTo.onSent === sentListener) WhereTo.onSent = null
        super.onDestroy()
    }

    // Android's yes to each step can change while this screen is away.
    private val watch = object : Runnable {
        override fun run() {
            if (ClaudeBubbleService.running != bubbleSeen && step >= Step.TURN_ON) show()
            root.postDelayed(this, 400)
        }
    }

    override fun onResume() {
        super.onResume()
        if (step != Step.PRACTICE && hand == null) show()
        // The real bubble would sit beside the practice one.
        if (step == Step.PRACTICE) ClaudeBubbleService.editorOpen(true)
        ClaudeBubbleService.onlyHold = onlyHold
        root.postDelayed(watch, 400)
    }

    override fun onPause() {
        super.onPause()
        if (ClaudeBubbleService.onlyHold === onlyHold) ClaudeBubbleService.onlyHold = null
        root.removeCallbacks(watch)
        practiceView?.pause()
        if (step == Step.PRACTICE) ClaudeBubbleService.editorOpen(false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        practice.interrupt()
        bars(true)
        show()
    }

    // Showing a page -----------------------------------------------------------------------------

    private fun go(to: Step) {
        val from = step
        step = to
        note = null; failed = false; hand = null; hint = null; grayOpen = false
        if (wayIn == INTRO) store.step = to
        if (to == Step.PRACTICE) practice = Practice()
        if (to == Step.SETUP) enterSetup()
        if (from == Step.PRACTICE || to == Step.PRACTICE) ClaudeBubbleService.editorOpen(to == Step.PRACTICE)
        show(top = true)
    }

    private fun enterSetup() {
        if (store.way == null) store.way = WhereTo.connected(this)
        // The key stopped working since: say why, above the button that makes a new one.
        if (store.way != WhereTo.Route.GITHUB || store.line?.repo?.full != GitHubSend.repoText(this)) return
        GitHubSend.stopped(this)?.let { note = it; failed = true }
    }

    /** [end] = down to the last line, where the answer to a paste shows up. */
    private fun show(top: Boolean = false, end: Boolean = false) {
        if (isFinishing) return
        val y = if (top) 0 else (root.getChildAt(0) as? Page)?.scroll?.scrollY ?: 0
        practiceView = null
        bubbleSeen = ClaudeBubbleService.running
        val v: View = when (step) {
            Step.WELCOME -> pages.welcome()
            Step.PRACTICE -> PracticeView(this, practice, { go(Step.SETUP) }, { go(Step.SETUP) }).also {
                it.onEditor = { open -> bars(!open) }
                it.screen = windowManager.currentWindowMetrics.bounds
                practiceView = it
            }
            Step.SETUP -> hand?.let { card ->
                (card.parent as? ViewGroup)?.removeView(card)
                pages.byHand(card, WhereTo.connected(this) != null, fromHome)
            } ?: pages.setup(setupState())
            Step.TURN_ON -> pages.turnOn(allowed(), grayOpen)
            Step.FIRST_SHOT -> when {
                sent -> pages.sent(nothingYet, store.agent)
                bubbleSeen && WhereTo.connected(this) == null -> pages.bubbleIsOn()
                else -> pages.firstShot(bubbleSeen, hint)
            }
            Step.READY -> pages.ready(WhereTo.connected(this) != null, bubbleSeen)
        }
        root.removeAllViews()
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.getRootWindowInsets(root)?.let(::fit)
        // After a step is done, the next one's button comes into view.
        (v as? Page)?.let { p -> p.scroll.post { p.scroll.scrollTo(0, if (end) p.body.height else if (top) 0 else maxOf(y, p.toNextButton())) } }
    }

    /** Keep clear of Android's bars, the camera cutout and the keyboard. The practice draws behind them. */
    private fun fit(i: WindowInsetsCompat) {
        val s = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val ime = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val p = practiceView
        if (p != null) {
            root.setPadding(0, 0, 0, 0)
            // With the bars hidden for the editor, the page behind it stays where it was.
            if (!p.editing) p.insets = Rect(s.left, s.top, s.right, s.bottom)
        } else root.setPadding(s.left, s.top, s.right, maxOf(s.bottom, ime))
    }

    private fun bars(show: Boolean) {
        val c = WindowCompat.getInsetsController(window, root)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun back() {
        if (practiceView?.back() == true) return
        if (step == Step.SETUP && hand != null) { hand = null; note = null; show(top = true); return }
        val to = if (fromHome) null else step.back(store.skipped)
        if (to == null) finish() else go(to)
    }

    // What the buttons do ------------------------------------------------------------------------

    private fun act(a: Act) {
        when (a) {
            Act.NEXT -> next()
            Act.SKIP_PRACTICE -> { store.skipped = true; go(Step.SETUP) }
            Act.GITHUB -> pickWay(WhereTo.Route.GITHUB)
            Act.SERVER -> pickWay(WhereTo.Route.SERVER)
            Act.COPY -> copy(null)
            Act.CLAUDE -> copy(Agent.CLAUDE)
            Act.CODEX -> copy(Agent.CODEX)
            Act.COPIED_BY_HAND -> { store.copied = true; store.agent = null; show() }
            Act.PASTE_LINE -> pasteLine()
            Act.MAKE_KEY -> { store.keyMade = true; show(); browse(SetupLinks.gitHubKey(store.line?.repo?.owner)) }
            Act.PASTE_KEY -> pasteKey()
            Act.LATER -> go(Step.TURN_ON)
            Act.BY_HAND -> {
                hand = SetupCard(this).also { card -> card.start(this) { if (hand === card) show() } }
                show(top = true)
            }
            Act.WITH_CLAUDE -> { hand = null; note = null; show(top = true) }
            Act.TURN_ON -> turnOn()
            Act.GRAY_SWITCH -> { grayOpen = !grayOpen; show() }
            Act.NO_BUBBLE_YET -> go(Step.READY)
            Act.SET_UP_NOW -> go(Step.SETUP)
            Act.NOTHING_YET -> { nothingYet = true; show() }
        }
    }

    private fun next() {
        if (fromHome) { finish(); return }
        when (step) {
            Step.WELCOME -> { store.skipped = false; go(Step.PRACTICE) }
            // Set up after the bubble was already on: straight to the first shot.
            Step.SETUP -> go(if (allowed().all { it }) Step.FIRST_SHOT else Step.TURN_ON)
            Step.READY -> {
                if (wayIn == INTRO) {
                    store.done = true
                    startActivity(Intent(this, MainActivity::class.java))
                }
                finish()
            }
            else -> go(step.next)
        }
    }

    // Setup --------------------------------------------------------------------------------------

    private fun setupState(): SetupState {
        val way = store.way
        val line = store.line.takeIf { way == WhereTo.Route.GITHUB }
        val connected = way != null && WhereTo.connected(this) == way && line == null
        return SetupState(way, store.copied, store.agent, line?.place ?: if (connected) WhereTo.place(this) else null, connected, note, busy, failed, fromHome, store.keyMade)
    }

    private fun pickWay(r: WhereTo.Route) {
        if (busy) return
        if (store.way != r) { store.way = r; store.copied = false; note = null; failed = false }
        show()
    }

    private fun clipboard() = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager

    private fun clip() = runCatching { clipboard().primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull() ?: ""

    private fun browse(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "This phone has no browser to open the page.", Toast.LENGTH_LONG).show() }
    }

    /** Copy the sentence, then open [agent] (null = nothing to open: it runs on their own server). */
    private fun copy(agent: Agent?) {
        val gitHub = store.way == WhereTo.Route.GITHUB
        clipboard().setPrimaryClip(ClipData.newPlainText("For your agent", if (gitHub) SetupLinks.ASK else SetupLinks.ASK_SERVER))
        store.copied = true
        store.agent = agent
        show()
        agent?.let { browse(it.link) }
    }

    private fun pasteLine() {
        val text = clip()
        val line = PairLine.parse(text)
        if (line == null) { say(PairLine.problem(text)); return }
        // Nothing is saved, and no server hears from the app, before the yes.
        askFirst(this, line, WhereTo.place(this)) { use(line) }.show()
    }

    private fun use(line: PairLine) {
        failed = false; note = null
        when (line) {
            is PairLine.ToGitHub -> {
                store.way = WhereTo.Route.GITHUB
                store.line = line
                store.keyMade = false
                // The same repo again: its key is already on the phone.
                if (GitHubSend.hasToken(this) && GitHubSend.repoText(this) == line.repo.full) checkGitHub(line, "") else show()
            }
            is PairLine.ToServer -> {
                store.way = WhereTo.Route.SERVER
                check(WhereTo.Route.SERVER) { ServerSend.pair(applicationContext, line).let { it.ok to it.sentence } }
            }
        }
    }

    private fun pasteKey() {
        val line = store.line ?: return
        val key = GitHubKey.find(clip())
        if (key == null) say(GitHubKey.NONE) else checkGitHub(line, key)
    }

    private fun checkGitHub(line: PairLine.ToGitHub, key: String) = check(WhereTo.Route.GITHUB) {
        GitHubSend.check(applicationContext, line.repo.full, line.pr.toString(), key).let {
            if (GitHub.needsNewToken(it.sentence, line.repo)) store.keyMade = false
            it.ok to it.sentence
        }
    }

    /** Off the main thread. The picked place changes only when the check has passed. */
    private fun check(way: WhereTo.Route, work: () -> Pair<Boolean, String>) {
        if (busy) return
        busy = true
        say(WORKING)
        thread {
            val (ok, sentence) = work()
            if (ok) {
                WhereTo.pick(applicationContext, way)
                if (way == WhereTo.Route.GITHUB) store.line = null else store.agent = null
            }
            runOnUiThread {
                busy = false
                failed = !ok
                note = if (ok) null else sentence
                if (!isDestroyed && step == Step.SETUP && hand == null) show(end = true)
            }
        }
    }

    private fun say(sentence: String) { note = sentence; show(end = true) }

    // Turning the bubble on ----------------------------------------------------------------------

    private fun allowed(): List<Boolean> = listOf(
        Settings.canDrawOverlays(this),
        store.askedNotifications || Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        ClaudeBubbleService.running,
    )

    private fun turnOn() {
        val (overlay, notes, running) = allowed()
        when {
            !overlay -> runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            !notes && Build.VERSION.SDK_INT >= 33 -> notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            !running -> startActivity(Intent(this, ClaudeBubbleActivity::class.java).putExtra(ClaudeBubbleActivity.EXTRA_ONLY_START, true))
            else -> show()
        }
    }
}
