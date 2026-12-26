package com.monkeyhouse.claudebubble.photo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.monkeyhouse.claudebubble.R

/**
 * The camera permission was refused: photo mode stays off and this line says how to turn it on, with a
 * Settings pill. Styled like 0.2.0's microphone line (voice/VoiceViews.kt WordsBox): dark box, 16 dp
 * corners, a small header with the pill, the sentence under it.
 */
@SuppressLint("ViewConstructor")
class CameraOffCard(context: Context, onSettings: () -> Unit) : LinearLayout(context) {
    companion object {
        val TEXT = "The camera is off for ${com.monkeyhouse.claudebubble.ClaudeBubble.NAME}. Turn it on in Settings."
    }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d
    private fun TextView.sizeDp(v: Float) = setTextSize(TypedValue.COMPLEX_UNIT_DIP, v)

    init {
        val semibold = runCatching { ResourcesCompat.getFont(context, R.font.inter_semibold) }.getOrNull()
        val regular = runCatching { ResourcesCompat.getFont(context, R.font.inter_regular) }.getOrNull()
        orientation = VERTICAL
        setPadding(dp(10f).toInt(), dp(7f).toInt(), dp(10f).toInt(), dp(8f).toInt())
        background = GradientDrawable().apply { setColor(0xF016191C.toInt()); cornerRadius = dp(16f) }
        elevation = dp(6f)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(16f))
        }
        isClickable = true
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(22f).toInt() }
        head.addView(TextView(context).apply {
            text = "Camera"; typeface = semibold; sizeDp(11f); setTextColor(0xC0FFFFFF.toInt()); maxLines = 1
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(TextView(context).apply {
            text = "Settings"; typeface = semibold; sizeDp(11f); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(8f).toInt(), 0, dp(8f).toInt(), 0)
            background = GradientDrawable().apply { setColor(0x24FFFFFF); cornerRadius = dp(11f) }
            contentDescription = "Open Android settings to turn on the camera"
            setOnClickListener { onSettings() }
        }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(22f).toInt()))
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(TextView(context).apply {
            text = TEXT; typeface = regular; sizeDp(12.5f); setTextColor(Color.WHITE); setLineSpacing(0f, 1.35f)
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
}
