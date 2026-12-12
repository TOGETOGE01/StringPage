package com.stringpage.app

import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Preview changes without repeatedly asking the engraver to reflow during one gesture. */
internal class ScorePinch(
    frame: FrameLayout,
    private val overlay: ReaderScoreOverlay,
    private val scale: () -> Double,
    private val commit: (Double, ReaderScoreOverlay.Anchor?) -> Unit
) {
    private val context = frame.context
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val offset = IntArray(2)
    private val visible = Rect()
    private var anchor: ReaderScoreOverlay.Anchor? = null
    private var firstSpan = 0f
    private var start = 1.0
    private var proposed = 1.0
    private var candidate = false
    private var active = false
    private var cancelled = false
    private val badge = TextView(context).apply {
        setTextColor(AppUi.railInk)
        background = AppUi.surface(context, AppUi.rail, 14)
        textSize = 16f
        gravity = Gravity.CENTER
        typeface = AppUi.medium
        visibility = View.GONE
        frame.addView(this, FrameLayout.LayoutParams(AppUi.dp(context, 96), AppUi.dp(context, 46),
            Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = AppUi.dp(context, 14) })
    }

    private fun span(event: MotionEvent) =
        hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))

    private fun inside(event: MotionEvent, index: Int) = visible.contains(
        (event.getX(index) - offset[0]).toInt(), (event.getY(index) - offset[1]).toInt())

    fun reset() {
        active = false
        candidate = false
        cancelled = false
        badge.visibility = View.GONE
        anchor = null
    }

    fun handle(event: MotionEvent, enabled: Boolean, cancelTap: () -> Unit): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reset()
                if (enabled && overlay.getLocalVisibleRect(visible)) {
                    overlay.getLocationInWindow(offset)
                    candidate = inside(event, 0) && event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (active) {
                    cancelled = true
                    badge.visibility = View.GONE
                } else if (candidate && enabled && event.pointerCount == 2 && inside(event, 0) && inside(event, 1)
                    && event.getToolType(1) == MotionEvent.TOOL_TYPE_FINGER) {
                    active = true
                    cancelTap()
                    firstSpan = span(event).coerceAtLeast(slop * 2f)
                    start = scale()
                    proposed = start
                    anchor = overlay.anchorAt((event.getX(0) + event.getX(1)) / 2 - offset[0],
                        (event.getY(0) + event.getY(1)) / 2 - offset[1])
                }
                candidate = false
            }
            MotionEvent.ACTION_MOVE -> if (active && enabled && !cancelled && event.pointerCount == 2) {
                val distance = span(event)
                val percent = if (abs(distance - firstSpan) < slop) (start * 100).roundToInt()
                    else (start * 100 * distance / firstSpan).roundToInt().coerceIn(55, 160)
                proposed = percent / 100.0
                badge.text = "$percent%"
                badge.visibility = View.VISIBLE
            }
            MotionEvent.ACTION_POINTER_UP -> if (active && !cancelled) {
                // Keep consuming the remaining finger so it cannot seek to a note on release.
                cancelled = true
                badge.visibility = View.GONE
                if (enabled && abs(proposed - start) > .005) commit(proposed, anchor)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val consume = active
                reset()
                return consume
            }
        }
        return active
    }
}
