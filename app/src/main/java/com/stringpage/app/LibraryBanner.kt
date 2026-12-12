package com.stringpage.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** The six strings and fret markers scale with the available space, independent of font size. */
internal class LibraryBanner(context: Context) : LinearLayout(context) {
    private fun dp(value: Int) = AppUi.dp(context, value)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AppUi.onAccent }
    private val curve = Path()
    private fun line(size: Float) = TextView(context).apply {
        textSize = size
        typeface = AppUi.medium
        setTextColor(AppUi.onAccent)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }.also { addView(it, LayoutParams(-1, -2)) }
    private val caption = line(13f)
    private val title = line(24f)
    private val detail = line(13f)

    init {
        setWillNotDraw(false)
        background = AppUi.primaryAction(context, 20)
        clipToOutline = true
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        caption.setCompoundDrawables(null, null, AppUi.icon(context, "chevron", AppUi.onAccent, 16), null)
        caption.layoutParams.width = -2
        caption.compoundDrawablePadding = dp(4)
        title.setPadding(0, dp(6), 0, dp(4))
        detail.alpha = 0.88f
    }

    fun bind(label: String, name: String, summary: String, wide: Boolean, action: () -> Unit) {
        setPadding(dp(if (wide) 28 else 18), dp(19), dp(if (wide) 160 else 56), dp(19))
        title.textSize = if (wide) 27f else 21f
        caption.text = label
        title.text = name
        detail.text = summary
        setOnClickListener { action() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        val span = minOf(w * .56f, h * 3.5f)
        val start = w - span
        for (i in 0..5) {
            val y = h * (.91f + i * .084f)
            val end = h * (-.20f + i * .128f)
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = resources.displayMetrics.density * (1f + i * .14f)
            ink.alpha = 58
            curve.reset()
            curve.moveTo(start, y)
            curve.cubicTo(start + span * .42f, y, w - span * .40f, end + h * .25f, w + 2f, end)
            canvas.drawPath(curve, ink)
            if (i == 1 || i == 3 || i == 4) {
                val t = when (i) { 1 -> .69f; 3 -> .55f; else -> .83f }
                val s = 1f - t
                val x = start + span * (3 * s * s * t * .42f + 3 * s * t * t * .60f + t * t * t)
                val cy = y * (s * s * s + 3 * s * s * t) + 3 * s * t * t * (end + h * .25f) + end * t * t * t
                ink.alpha = 172
                ink.style = Paint.Style.FILL
                canvas.drawCircle(x, cy, h * .04f, ink)
            }
        }
    }
}
