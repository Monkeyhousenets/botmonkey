package com.monkeyhouse.claudebubble.send

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.monkeyhouse.claudebubble.R

/**
 * A form that connects the app to one place for shots: a few fields, one secret (a password field; once
 * saved it is never shown again), Check connection, and the result as a full sentence in the grey box.
 * [inside] = it sits inside the setup card (SetupCard), so it has no card of its own around it.
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
open class ConnectCard(context: Context, title: String, intro: String, private val inside: Boolean) : LinearLayout(context) {
    companion object {
        const val NOT_CHECKED = "Not checked yet. Nothing is sent until Check connection works."
        const val CHECKING = "Checking…"
        const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI
    }

    private val d = resources.displayMetrics.density
    protected fun dp(v: Float) = (v * d).toInt()
    protected fun font(id: Int) = runCatching { ResourcesCompat.getFont(context, id) }.getOrNull()

    private lateinit var secretBox: TextInputLayout
    private lateinit var secretEdit: TextInputEditText
    private lateinit var secretSaved: String
    /** What is typed in the secret's field (empty = keep the saved one). */
    val typedSecret get() = secretEdit.text.toString()
    /** A check just ended (the setup screen then looks whether it is connected). */
    var onChecked: () -> Unit = {}
    lateinit var button: MaterialButton
        private set
    lateinit var result: TextView
        private set

    init {
        orientation = VERTICAL
        if (!inside) {
            setBackgroundResource(R.drawable.card)
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            addView(TextView(context).apply {
                text = title; typeface = font(R.font.inter_semibold)
                setTextColor(ContextCompat.getColor(context, R.color.cb_ink)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            })
        }
        addView(TextView(context).apply {
            text = intro
            setTextColor(ContextCompat.getColor(context, R.color.cb_dim)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4f), 0, dp(4f))
        })
    }

    protected fun field(label: String, type: Int): Pair<TextInputLayout, TextInputEditText> {
        val box = TextInputLayout(context, null, com.google.android.material.R.attr.textInputOutlinedStyle)
        box.hint = label
        // No hint animation: the label moves up at once when the saved text is filled in.
        box.isHintAnimationEnabled = false
        val edit = TextInputEditText(box.context).apply {
            inputType = type; isSingleLine = true
            typeface = font(R.font.inter_regular)  // a password field would switch to monospace
        }
        box.addView(edit)
        addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })
        return box to edit
    }

    /** The secret's field, the button and the result line: call once, after the other fields. */
    protected fun finishForm(secretLabel: String, savedHelp: String, help: View? = null) {
        if (help != null) addView(help, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
        val (sb, se) = field(secretLabel, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        secretBox = sb; secretEdit = se; secretSaved = savedHelp
        // No eye button: a saved secret is never shown again. Pasting works as in any text field.
        secretBox.endIconMode = TextInputLayout.END_ICON_NONE
        button = MaterialButton(context).apply { text = "Check connection"; setTextColor(ContextCompat.getColor(context, R.color.cb_ink)) }
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
        result = TextView(context).apply {
            setBackgroundResource(R.drawable.home_fill_10)
            minHeight = dp(36f)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setTextColor(ContextCompat.getColor(context, R.color.home_text)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        addView(result, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) })
    }

    /** What is saved: the secret's field stays empty, and its helper line says one is saved. */
    protected fun showSaved(secret: Boolean, sentence: String) {
        secretEdit.setText("")
        secretBox.helperText = if (secret) secretSaved else null
        result.text = sentence
    }

    /** After Check connection: the typed fields stay; a secret that got saved leaves its field. */
    open fun checked(hasSecret: Boolean, sentence: String, secretSaved: Boolean) {
        if (secretSaved) secretEdit.setText("")
        secretBox.helperText = if (hasSecret) this.secretSaved else null
        result.text = sentence
        onChecked()
    }

    /** Put the card under the Bubble card (the third child of the screen's content: header, Update, Bubble). */
    fun addTo(content: ViewGroup) = addUnderBubble(content, this)
}

internal fun addUnderBubble(content: ViewGroup, card: View) {
    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = (12 * content.resources.displayMetrics.density).toInt() }
    content.addView(card, minOf(3, content.childCount), lp)
}
