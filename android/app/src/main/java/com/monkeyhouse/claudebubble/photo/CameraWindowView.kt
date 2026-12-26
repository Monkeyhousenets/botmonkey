package com.monkeyhouse.claudebubble.photo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.camera.view.PreviewView
import androidx.core.content.res.ResourcesCompat
import com.monkeyhouse.claudebubble.R

/**
 * Photo mode's camera window (the demo's `.pv`): the live camera, 3:4, white 2 dp edge, corners rounded
 * 14 dp, a soft shadow (0 6 18 #0006). Inside: the lens chip on the bottom corner away from the bubble
 * with the flash chip beside it (toward the middle),
 * a note across it when the camera is paused or busy, and a white flash when a photo is taken.
 *
 * The view is a little bigger than the window by [MARGIN_DP] on every side, so the shadow has room
 * inside the overlay window; [card] is the window itself.
 */
@SuppressLint("ViewConstructor")
class CameraWindowView(context: Context, standIn: Bitmap? = null) : FrameLayout(context) {

    companion object {
        const val MARGIN_DP = 12
        const val RADIUS_DP = 14f
        const val EDGE_DP = 2f
        const val PAUSED = "Paused to save battery. Tap to wake."
        const val IN_USE = "Another app is using the camera."
        const val FAILED = "The camera didn't start. Tap to try again."
    }

    private val d = resources.displayMetrics.density
    private val semibold: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.inter_semibold) }.getOrNull() ?: Typeface.DEFAULT_BOLD

    /** The live camera. COMPATIBLE (a TextureView) so the rounded corners and the drag fade apply to it. */
    val preview: PreviewView = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
        setBackgroundColor(0xFF333333.toInt())
    }

    val card: FrameLayout = object : FrameLayout(context) {
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeWidth = EDGE_DP * d
        }
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            // The CSS border sits inside the box: inset by half its width.
            val h = edge.strokeWidth / 2
            canvas.drawRoundRect(RectF(h, h, width - h, height - h), RADIUS_DP * d - h, RADIUS_DP * d - h, edge)
        }
    }

    private val note = TextView(context).apply {
        setBackgroundColor(0xD016191C.toInt())
        setTextColor(0xFFFFFFFF.toInt())
        typeface = semibold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setLineSpacing(0f, 1.3f)
        gravity = Gravity.CENTER
        val p = (10 * d).toInt()
        setPadding(p, p, p, p)
        visibility = View.GONE
    }

    private val flash = View(context).apply { setBackgroundColor(0xFFFFFFFF.toInt()); alpha = 0f }

    /** The lens chip: dark pill #16191ccc, 26 dp tall, white 12 sp text. Tap cycles 0.6x, 1x, 3x, 10x. */
    val lens = TextView(context).apply {
        setTextColor(0xFFFFFFFF.toInt())
        typeface = semibold
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER
        minWidth = (34 * d).toInt()
        val p = (6 * d).toInt()
        setPadding(p, 0, p, 0)
        background = GradientDrawable().apply { cornerRadius = 13 * d; setColor(0xCC16191C.toInt()) }
        includeFontPadding = false
    }

    /**
     * The flash chip: a 26 dp circle beside the lens chip.
     * Off = the dark chip with an outlined bolt; on = a white chip with a filled dark bolt, so on and off
     * differ by brightness and fill, not by color.
     */
    val flashChip = FlashChip(context)

    /** The lens and flash chips, side by side on the bottom corner away from the bubble. */
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private var chipsLeft = true

    init {
        clipChildren = false
        clipToPadding = false
        val m = (MARGIN_DP * d).toInt()
        setPadding(m, m, m, m)
        card.apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, RADIUS_DP * d)
            }
            // The demo's shadow, 0 6 18 #0006: elevation draws its own, close enough at this size.
            elevation = 9 * d
            outlineAmbientShadowColor = 0x66000000
            outlineSpotShadowColor = 0x66000000
        }
        if (standIn != null) {
            // Screenshots on the server (Paparazzi) have no camera: a still photo stands in.
            card.addView(ImageView(context).apply { setImageBitmap(standIn); scaleType = ImageView.ScaleType.CENTER_CROP }, LayoutParams(-1, -1))
        } else {
            card.addView(preview, LayoutParams(-1, -1))
        }
        card.addView(note, LayoutParams(-1, -1))
        card.addView(flash, LayoutParams(-1, -1))
        val lm = (6 * d).toInt()
        val chip = (26 * d).toInt()
        chips.addView(lens, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, chip))
        chips.addView(flashChip, LinearLayout.LayoutParams(chip, chip).apply { marginStart = (4 * d).toInt() })
        card.addView(chips, LayoutParams(LayoutParams.WRAP_CONTENT, chip, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(lm, lm, lm, lm)
        })
        addView(card, LayoutParams(-1, -1))
        setLens(PhotoLayout.LENS_DEFAULT)
    }

    fun setLens(i: Int) {
        lens.text = PhotoLayout.LENS_LABELS[i]
        lens.contentDescription = "Lens: ${PhotoLayout.LENS_PLAIN[i]}, tap to change"
    }

    /** The chip goes on the bottom corner away from the bubble. */
    fun setLensOnLeft(left: Boolean) {
        if (left == chipsLeft) return
        chipsLeft = left
        val lp = chips.layoutParams as LayoutParams
        lp.gravity = Gravity.BOTTOM or if (left) Gravity.START else Gravity.END
        chips.layoutParams = lp
        // The lens chip stays in the corner; the flash chip sits on its inner side.
        chips.removeAllViews()
        val chip = (26 * d).toInt()
        val gap = (4 * d).toInt()
        val lensLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, chip)
        val flashLp = LinearLayout.LayoutParams(chip, chip)
        if (left) {
            flashLp.marginStart = gap
            chips.addView(lens, lensLp); chips.addView(flashChip, flashLp)
        } else {
            flashLp.marginEnd = gap
            chips.addView(flashChip, flashLp); chips.addView(lens, lensLp)
        }
    }

    fun setFlash(on: Boolean) = flashChip.setOn(on)

    /** A note across the window (paused, another app, failed), or null for the live camera. */
    fun setNote(text: String?) {
        note.text = text ?: ""
        note.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    val noteText: String? get() = if (note.visibility == View.VISIBLE) note.text.toString() else null

    /** The quick white flash when a photo is taken (0.95 to 0 over 0.35 s, ease-out). */
    fun flash() {
        ValueAnimator.ofFloat(0.95f, 0f).apply {
            duration = 350
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { flash.alpha = it.animatedValue as Float }
            start()
        }
    }
}

/** The flash chip: a lightning bolt in a 26 dp circle. See [CameraWindowView.flashChip]. */
@SuppressLint("ViewConstructor")
class FlashChip(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    var on = false
        private set
    private val dark = 0xCC16191C.toInt()
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bolt = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeWidth = 1.6f }
    private val path = Path().apply {
        // A 24-unit bolt.
        moveTo(13.5f, 3f); lineTo(6f, 13.5f); lineTo(11.5f, 13.5f); lineTo(10.5f, 21f); lineTo(18f, 10.5f)
        lineTo(12.5f, 10.5f); close()
    }

    init {
        setOn(false)
    }

    fun setOn(v: Boolean) {
        on = v
        contentDescription = if (v) "Flash is on, tap to turn it off" else "Flash is off, tap to turn it on"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val r = width / 2f
        bg.color = if (on) 0xFFFFFFFF.toInt() else dark
        canvas.drawCircle(r, height / 2f, r, bg)
        val s = width * 0.62f
        canvas.save()
        canvas.translate((width - s) / 2, (height - s) / 2)
        canvas.scale(s / 24f, s / 24f)
        if (on) {
            bolt.style = Paint.Style.FILL_AND_STROKE; bolt.color = 0xFF16191C.toInt()
        } else {
            bolt.style = Paint.Style.STROKE; bolt.color = 0xFFFFFFFF.toInt()
        }
        canvas.drawPath(path, bolt)
        canvas.restore()
    }
}

/**
 * The tucked tab (the demo's `.tab`): 5.6% of the screen wide, 8% tall, #16191cee, the inner corners
 * rounded 10 dp, flat against the edge, with the camera glyph (62% of its width). Tap = window back.
 */
@SuppressLint("ViewConstructor")
class TabView(context: Context, var onRight: Boolean) : View(context) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEE16191C.toInt() }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeWidth = 2f; strokeJoin = Paint.Join.ROUND
    }

    init {
        contentDescription = "Show the camera window"
        elevation = 3 * d  // 0 2 8 #0005
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = 10 * d
                // Round only the inner side: draw a rect that extends past the flat edge.
                if (onRight) outline.setRoundRect(0, 0, view.width + r.toInt(), view.height, r)
                else outline.setRoundRect(-r.toInt(), 0, view.width, view.height, r)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = 10 * d
        val box = if (onRight) RectF(0f, 0f, width + r, height.toFloat()) else RectF(-r, 0f, width.toFloat(), height.toFloat())
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.drawRoundRect(box, r, r, fill)
        canvas.restore()
        val s = width * 0.62f
        canvas.save()
        canvas.translate((width - s) / 2, (height - s) / 2)
        canvas.scale(s / 24f, s / 24f)
        drawCamera(canvas, icon)
        canvas.restore()
    }
}
