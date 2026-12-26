package com.monkeyhouse.claudebubble.send

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.TypefaceSpan
import android.view.View
import android.widget.LinearLayout
import com.monkeyhouse.claudebubble.intro.DIM
import com.monkeyhouse.claudebubble.intro.INK
import com.monkeyhouse.claudebubble.intro.dp
import com.monkeyhouse.claudebubble.intro.label
import com.monkeyhouse.claudebubble.intro.lp
import com.monkeyhouse.claudebubble.intro.semibold

/**
 * What to do on GitHub's page for a new key, one short step a line, on the setup screen and beside the token
 * field of the setup by hand. [repo] = the repo's name to pick there (GitHub's page can't be sent it).
 * [word] = what the screen calls it, "key" or "token" (its button is "Make a ..."); [last] = how the key gets back into the app, [lastBold] in bold.
 */
internal fun keySteps(c: Context, repo: String?, word: String, last: String, lastBold: String): View = LinearLayout(c).apply {
    orientation = LinearLayout.VERTICAL
    val make = "Make a $word"
    fun strong(text: String, part: String, name: Boolean = false) = SpannableStringBuilder(text).apply {
        val at = text.lastIndexOf(part)
        if (at < 0 || part.isEmpty()) return@apply
        fun put(span: Any) = setSpan(span, at, at + part.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        put(TypefaceSpan(if (name) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else c.semibold()))
        put(ForegroundColorSpan(INK))
        if (name) put(BackgroundColorSpan(0xFFF0ECE5.toInt()))
    }
    addView(label(c, strong("Tap $make. On GitHub's page:", make), 14.5f, DIM), lp())
    val name = repo?.let { "\u00A0$it\u00A0" }
    listOf(
        strong("Choose Only select repositories.", "Only select repositories"),
        if (name == null) strong("Pick the repo for your shots.", "") else strong("Pick $name", name, name = true),
        strong("Tap Generate token, then copy the $word it shows.", "Generate token"),
        strong(last, lastBold),
    ).forEachIndexed { i, step ->
        addView(LinearLayout(c).apply {
            addView(label(c, "${i + 1}", 14.5f, INK, bold = true).apply { minWidth = c.dp(12) }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = c.dp(8) })
            addView(label(c, step, 14.5f, DIM), LinearLayout.LayoutParams(0, -2, 1f))
        }, lp(top = c.dp(6)))
    }
}
