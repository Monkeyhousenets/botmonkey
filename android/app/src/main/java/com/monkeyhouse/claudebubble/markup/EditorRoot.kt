package com.monkeyhouse.claudebubble.markup

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import com.monkeyhouse.claudebubble.voice.VoiceLayer
import kotlin.math.hypot
import kotlin.math.max

/**
 * Holds the shot and, over it, the mic and the words box, and decides whose a pinch is (0.6.16): around the
 * words box it makes the box bigger or smaller, anywhere else it zooms the shot. Both fingers count as one
 * touch, so a pinch of the shot stays the shot's even when a finger lands on the box or the mic.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class EditorRoot(context: Context, private val shot: MarkupView, private val layer: VoiceLayer,
                 private val onResized: (Float) -> Unit) : FrameLayout(context) {
    private var resizing = false
    /** The distance between the two fingers at the last event; 0 = one finger left. */
    private var span = 0f

    init {
        isMotionEventSplittingEnabled = false
        addView(shot)
        addView(layer)
        layer.drawing = shot
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) resizing = false
        if (e.actionMasked != MotionEvent.ACTION_POINTER_DOWN || e.pointerCount != 2) return false
        // A hand resting on the screen while the S Pen draws is no pinch.
        if ((0..1).any { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }) return false
        val soon = e.eventTime - e.downTime <= MarkupView.PINCH_GRACE_MS
        if (!layer.pinchIsMine((e.getX(0) + e.getX(1)) / 2, (e.getY(0) + e.getY(1)) / 2, soon) || !shot.givePinchAway(e)) return false
        resizing = true
        span = spanOf(e)
        layer.pinchStart()
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!resizing) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (span > 0f && e.pointerCount > 1) {
                val now = spanOf(e)
                layer.pinch(now / span)
                span = now
            }
            // One finger lifted: the size is set. It can come back and go on.
            MotionEvent.ACTION_POINTER_UP -> { span = 0f; onResized(layer.pinchEnd()) }
            MotionEvent.ACTION_POINTER_DOWN -> { span = spanOf(e); layer.pinchStart() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (span > 0f) onResized(layer.pinchEnd())
                span = 0f; resizing = false
            }
        }
        return true
    }

    private fun spanOf(e: MotionEvent) =
        max(20 * resources.displayMetrics.density, hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)))
}
