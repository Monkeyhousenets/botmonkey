package com.monkeyhouse.claudebubble

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.monkeyhouse.claudebubble.github.GitHubCard
import com.monkeyhouse.claudebubble.home.HomeScreen
import com.monkeyhouse.claudebubble.intro.IntroActivity
import com.monkeyhouse.claudebubble.intro.IntroStore
import com.monkeyhouse.claudebubble.intro.TourCard
import com.monkeyhouse.claudebubble.intro.WhereCard
import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.send.addUnderBubble
import com.monkeyhouse.claudebubble.send.connectGitHub
import com.monkeyhouse.claudebubble.voice.Speech
import com.monkeyhouse.claudebubble.voice.Stats
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * What opens when the user taps the Claude Bubble icon: turn the bubble on or off, the gestures (tap a row for
 * more), set the one Hold time (0.15 to 1 s, default 0.3 s), the speech numbers, and an Update button when
 * the server has a newer version. Layout: option B of the design demo (0.5.3). Since 0.5.4 the mode chips
 * switch the bubble (or turn it on in that mode) and show the current mode with an outline and a check mark.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var bubbleSwitch: MaterialSwitch
    private lateinit var update: MaterialButton
    private var settingSwitch = false
    private var where: WhereCard? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (IntroStore.due(this)) {
            // The shareable app's first open: the intro, which comes back here when it is done.
            startActivity(IntroActivity.intro(this))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        bubbleSwitch = findViewById(R.id.bubbleSwitch)
        update = findViewById(R.id.update)
        findViewById<TextView>(R.id.version).text = getString(R.string.main_version, BuildConfig.VERSION_NAME)
        findViewById<View>(R.id.noX1).visibility = if (WhereTo.built) View.GONE else View.VISIBLE
        showWhere()

        bubbleSwitch.setOnCheckedChangeListener { _, on ->
            if (settingSwitch) return@setOnCheckedChangeListener
            if (on && !ClaudeBubbleService.running) {
                // The turn-on steps (overlay permission, notifications, Android's capture consent).
                startActivity(Intent(this, ClaudeBubbleActivity::class.java))
            } else if (!on && ClaudeBubbleService.running) {
                stopService(Intent(this, ClaudeBubbleService::class.java))
                Toast.makeText(this, "${ClaudeBubble.NAME} off", Toast.LENGTH_SHORT).show()
            }
        }

        HomeScreen.gestures(findViewById(R.id.content))

        val holdValue = findViewById<TextView>(R.id.holdValue)
        val slider = findViewById<Slider>(R.id.holdSlider)
        val ms = ClaudeBubble.holdMs(this)
        slider.value = ((ms / 50f).roundToInt() * 50f).coerceIn(slider.valueFrom, slider.valueTo)
        holdValue.text = ClaudeBubble.holdLabel(ms)
        slider.addOnChangeListener { _, v, _ ->
            ClaudeBubble.setHoldMs(this, v.roundToInt())
            holdValue.text = ClaudeBubble.holdLabel(v.roundToInt())
        }
        HomeScreen.wordsSize(findViewById(R.id.content), ClaudeBubble.wordsDp(this)) { ClaudeBubble.setWordsDp(this, it) }
    }

    override fun onResume() {
        super.onResume()
        // The bubble may have been turned on or off from the tile or the notification meanwhile.
        settingSwitch = true
        bubbleSwitch.isChecked = ClaudeBubbleService.running
        settingSwitch = false
        where?.show(WhereTo.connected(this), WhereTo.stopped(this))
        ClaudeBubbleService.modeListener = { if (!isFinishing) showSwitch() }
        if (!BuildConfig.GITHUB_TEST) checkForUpdate()  // the GitHub test app has no Update button
        Speech.addListener(speechChanged)
        showSpeech()
    }

    override fun onPause() {
        super.onPause()
        Speech.removeListener(speechChanged)
        ClaudeBubbleService.modeListener = null
    }

    private fun showSwitch() {
        settingSwitch = true
        bubbleSwitch.isChecked = ClaudeBubbleService.running
        settingSwitch = false
    }

    /** A download's percent, or a model finishing loading: redraw the Speech card. */
    private val speechChanged: () -> Unit = { if (!isFinishing) showSpeech() }

    /**
     * The Speech card: the engine picker (0.6.0), then the picked engine's tiles and bar once its model is
     * on the phone and a phrase was written; before that one short line plus the
     * phone's note if there is one. The download shows on the engine's own row only (0.6.2).
     */
    private fun showSpeech() {
        val root = findViewById<View>(R.id.content)
        Speech.refresh(this)
        HomeScreen.engines(root, Speech.rows()) { id -> Speech.select(this, id); showSpeech() }
        val e = Speech.current
        val numbers = Stats.numbers(this, e.id)
        if (numbers != null) return HomeScreen.speech(root, numbers, "", Stats.lastNote(this), e.name, e.streaming)
        HomeScreen.speech(root, null, getString(R.string.main_speech_help), Stats.lastNote(this), e.name, e.streaming)
    }

    /** Where shots go, under the Bubble card: the shareable build's state (tap = the setup screen) and its tour, or the GitHub test app's one. */
    private fun showWhere() {
        val content = findViewById<android.view.ViewGroup>(R.id.content)
        if (BuildConfig.PUBLIC_BUILD) {
            val tour = TourCard(this).apply { setOnClickListener { startActivity(IntroActivity.tour(context)) } }
            where = WhereCard(this).apply { setOnClickListener { startActivity(IntroActivity.setup(context)) } }
            addUnderBubble(content, tour); addUnderBubble(content, where!!)
        }
        else if (BuildConfig.GITHUB_TEST) GitHubCard(this).let { connectGitHub(this, it); it.addTo(content) }
    }

    private fun checkForUpdate() {
        thread {
            val r = Updater.check() ?: return@thread
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                update.text = getString(R.string.update_to, r.name)
                update.visibility = View.VISIBLE
                update.setOnClickListener { askUpdate(r) }
            }
        }
    }

    private fun askUpdate(r: Updater.Release) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_ClaudeBubble_Dialog)
            .setTitle(R.string.update_title)
            .setMessage(r.notes.ifBlank { getString(R.string.update_to, r.name) })
            .setPositiveButton(R.string.update_now) { _, _ ->
                update.isEnabled = false
                update.text = getString(R.string.update_downloading)
                thread {
                    val apk = runCatching { Updater.download(this, r) { } }
                    runOnUiThread {
                        update.isEnabled = true
                        update.text = getString(R.string.update_to, r.name)
                        apk.onSuccess { Updater.install(this, it) }
                            .onFailure { Toast.makeText(this, "Update failed: ${it.message}", Toast.LENGTH_LONG).show() }
                    }
                }
            }
            .setNegativeButton(R.string.claude_bubble_not_now, null)
            .show()
    }
}
