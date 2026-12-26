package com.monkeyhouse.claudebubble.home

import android.content.Context
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.slider.Slider
import com.monkeyhouse.claudebubble.R
import com.monkeyhouse.claudebubble.send.WhereTo
import kotlin.math.roundToInt

/**
 * Fills the Bubble card's gesture rows and the Speech card of activity_main (option B of the design demo).
 * MainActivity and HomeShots both use it, so the screenshots show the real thing.
 */
object HomeScreen {

    /** A gesture row's top and bottom padding: 5 dp makes the row 36 dp. */
    private const val ROW_PAD_DP = 5

    /** Builds the five rows; tapping one underlines its result and shows its longer line in the grey box, tapping it again puts the box away. */
    fun gestures(root: View, picked: Int? = null) {
        val list = root.findViewById<LinearLayout>(R.id.gestureList)
        val more = root.findViewById<TextView>(R.id.gestureMore)
        val c = root.context
        val d = c.resources.displayMetrics.density
        val semibold = ResourcesCompat.getFont(c, R.font.inter_semibold)
        list.removeAllViews()
        val results = mutableListOf<TextView>()
        var shown: Int? = null
        fun pick(i: Int?) {
            results.forEachIndexed { j, t ->
                t.paintFlags = if (j == i) t.paintFlags or Paint.UNDERLINE_TEXT_FLAG else t.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
                (t.parent as View).isSelected = j == i
            }
            shown = i
            more.text = i?.let { HomeLayout.gestures[it].more.replace("Claude", WhereTo.who(c)) }
            more.visibility = if (i == null) View.GONE else View.VISIBLE
        }
        HomeLayout.gestures.forEachIndexed { i, g ->
            if (i > 0) list.addView(View(c).apply { setBackgroundColor(ContextCompat.getColor(c, R.color.home_line)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, d.toInt())))
            val row = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((2 * d).toInt(), (ROW_PAD_DP * d).toInt(), (2 * d).toInt(), (ROW_PAD_DP * d).toInt())
                isClickable = true
                contentDescription = "${g.verb}: ${g.result}"
                setOnClickListener { pick(i.takeIf { it != shown }) }
            }
            row.addView(GestureIconView(c).apply { icon = g.icon; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                LinearLayout.LayoutParams((26 * d).toInt(), (26 * d).toInt()))
            row.addView(TextView(c).apply {
                text = g.verb; typeface = semibold; textSize = 14f
                setTextColor(ContextCompat.getColor(c, R.color.cb_ink))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams((84 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = (12 * d).toInt() })
            val result = TextView(c).apply {
                text = g.result; textSize = 14f
                setTextColor(ContextCompat.getColor(c, R.color.home_text))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            results += result
            row.addView(result, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (12 * d).toInt() })
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        pick(picked)
    }

    /** The Words size card (0.6.12): the sample line shows the words at the slider's size, like the box he talks into. */
    fun wordsSize(root: View, dp: Int, onChange: (Int) -> Unit = {}) {
        val value = root.findViewById<TextView>(R.id.wordsValue)
        val sample = root.findViewById<TextView>(R.id.wordsSample)
        fun show(v: Int) {
            value.text = v.toString()
            sample.setTextSize(TypedValue.COMPLEX_UNIT_DIP, v.toFloat())
        }
        val slider = root.findViewById<Slider>(R.id.wordsSlider)
        slider.value = dp.toFloat()
        show(dp)
        slider.addOnChangeListener { _, v, _ -> show(v.roundToInt()); onChange(v.roundToInt()) }
    }

    /**
     * The Speech engine picker (0.6.0): one row per engine, the picked one with a check mark and a light
     * fill. [onPick] gets the engine id when a row is tapped.
     */
    fun engines(root: View, rows: List<HomeLayout.EngineRow>, onPick: (String) -> Unit) {
        val list = root.findViewById<LinearLayout>(R.id.engineList)
        val c = root.context
        val gap = (8 * c.resources.displayMetrics.density).toInt()
        list.removeAllViews()
        rows.forEachIndexed { i, r ->
            list.addView(choiceRow(c, r.name, r.size, listOf(r.note, r.status), r.selected, r.description) { onPick(r.id) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = gap
                })
        }
    }

    /**
     * One row of a pick-one list: a check mark when picked (a shape, not only the light fill), the name, a
     * short text at its right, and the lines under it (the last of two is the quieter one).
     */
    fun choiceRow(c: Context, name: String, right: String, lines: List<String>, picked: Boolean, description: String, onTap: () -> Unit): View {
        val d = c.resources.displayMetrics.density
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((10 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 10 * d
                if (picked) {
                    setColor(ContextCompat.getColor(c, R.color.home_fill))
                    setStroke((1.5f * d).toInt(), ContextCompat.getColor(c, R.color.cb_ink))
                } else setStroke(Math.max(1, d.toInt()), ContextCompat.getColor(c, R.color.home_line))
            }
            isClickable = true
            isSelected = picked
            contentDescription = description
            setOnClickListener { onTap() }
        }
        row.addView(EngineCheckView(c).apply { checked = picked; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val top = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(c).apply {
            text = name; typeface = ResourcesCompat.getFont(c, R.font.inter_semibold); textSize = 15f
            setTextColor(ContextCompat.getColor(c, R.color.cb_ink))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right.isNotEmpty()) top.addView(TextView(c).apply {
            text = right; textSize = 13f
            setTextColor(ContextCompat.getColor(c, R.color.home_mut))
        })
        col.addView(top)
        lines.forEachIndexed { i, line ->
            col.addView(TextView(c).apply {
                text = line; textSize = 13f
                setTextColor(ContextCompat.getColor(c, if (i == 0) R.color.home_text else R.color.home_mut))
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (12 * d).toInt() })
        return row
    }

    /**
     * The Speech card's numbers for the picked engine ([engineName]): tiles, the wait line and the bar when
     * [s] is there; otherwise [plain] (the short help line, plus the download line while it downloads).
     * [note] is a problem the phone wrote down, if any. [streaming] picks the wait line for the streaming
     * engine, whose words show up while the user talks (0.6.2).
     */
    fun speech(root: View, s: HomeLayout.Speech?, plain: String, note: String?, engineName: String = "Parakeet",
               streaming: Boolean = false) {
        root.findViewById<TextView>(R.id.speechFor).text = HomeLayout.speedFor(engineName)
        val info = root.findViewById<TextView>(R.id.speechInfo)
        val stats = root.findViewById<View>(R.id.speechStats)
        if (s == null) {
            info.text = listOfNotNull(plain, note).joinToString(" ")
            info.visibility = View.VISIBLE
            stats.visibility = View.GONE
            return
        }
        info.visibility = View.GONE
        stats.visibility = View.VISIBLE
        val c = root.context
        val d = c.resources.displayMetrics.density
        listOf(R.id.tile0, R.id.tile1, R.id.tile2).zip(HomeLayout.tiles(s)).forEachIndexed { i, (id, t) ->
            val tile = root.findViewById<View>(id)
            if (i > 0) (tile.layoutParams as LinearLayout.LayoutParams).marginStart = (8 * d).toInt()
            tile.findViewById<TextView>(R.id.tileValue).text = t.value
            tile.findViewById<TextView>(R.id.tileLabel).text = t.label
        }
        val bar = HomeLayout.bar(s)
        // "Your words show up **1.4 s** after you stop talking": the number semibold at 16 sp.
        val line = c.getString(if (streaming) R.string.home_wait_streaming else R.string.home_wait, bar.waitLabel)
        val at = line.indexOf(bar.waitLabel)
        root.findViewById<TextView>(R.id.speechWait).text = SpannableString(line).apply {
            ResourcesCompat.getFont(c, R.font.inter_semibold)?.let { setSpan(TypefaceSpan(it), at, at + bar.waitLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            setSpan(AbsoluteSizeSpan(16, true), at, at + bar.waitLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        root.findViewById<SpeechBarView>(R.id.speechBar).bar = bar
        root.findViewById<KeySwatchView>(R.id.keyPause).kind = KeySwatchView.Kind.PAUSE
        root.findViewById<KeySwatchView>(R.id.keyWrite).kind = KeySwatchView.Kind.WRITE
        root.findViewById<KeySwatchView>(R.id.keySlowest).kind = KeySwatchView.Kind.SLOWEST
        root.findViewById<TextView>(R.id.speechNote).apply {
            text = note
            visibility = if (note.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }
}
