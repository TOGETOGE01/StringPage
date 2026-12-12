package com.stringpage.app

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** An independent, single-row layout controlling the same player as the regular transport. */
internal class FocusTransport(
    context: Context, exit: () -> Unit, play: () -> Unit, jump: () -> Unit,
    page: (Int) -> Unit, resume: () -> Unit, display: () -> Unit,
    chooseTrack: () -> Unit, changeSpeed: () -> Unit, loop: () -> Unit
) : LinearLayout(context) {
    private fun dp(n: Int) = AppUi.dp(context, n)
    private fun control(name: String, glyph: String, click: () -> Unit, primary: Boolean = false) =
        TextView(context).apply {
            contentDescription = name
            tooltipText = name
            textSize = 14f
            typeface = AppUi.medium
            gravity = Gravity.CENTER
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(if (primary) AppUi.onAccent else AppUi.ink)
            background = if (primary) AppUi.primaryAction(context, 16)
                else AppUi.ripple(context, Color.TRANSPARENT, 12)
            if (glyph.isNotEmpty()) {
                setPadding(dp(14), 0, dp(14), 0)
                setCompoundDrawables(AppUi.icon(context, glyph, currentTextColor, 20), null, null, null)
            }
            setOnClickListener { click() }
        }

    private val leave = control("退出全屏", "close", exit).apply { id = R.id.focus_exit }
    private val voice = control("选择声部", "", chooseTrack)
    private val previous = control("向上翻谱", "up", { page(-1) }).apply { id = R.id.focus_previous }
    private val toggle = control("播放", "play", play, true).apply { id = R.id.focus_play }
    private val next = control("向下翻谱", "down", { page(1) }).apply { id = R.id.focus_next }
    private val measure = control("小节导航", "", jump).apply {
        id = R.id.focus_measure
        setTextColor(AppUi.accent)
        fontFeatureSettings = "'tnum'"
    }
    private val speed = control("播放速度", "", changeSpeed)
    private val repeat = control("循环练习", "loop", loop)
    private val follow = control("回到播放位置", "location", resume).apply {
        id = R.id.focus_follow
        setTextColor(AppUi.accent)
        background = AppUi.ripple(context, AppUi.selected, 14)
        visibility = GONE
    }
    private val settings = control("谱面设置", "score", display)
    private var bar = 1
    private var total = 1

    init {
        id = R.id.focus_transport
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(AppUi.panel)
        addView(leave, LayoutParams(dp(48), dp(48)))
        addView(voice, LayoutParams(0, dp(48), 1.2f))
        addView(previous, LayoutParams(dp(48), dp(48)))
        addView(toggle, LayoutParams(dp(48), dp(48)))
        addView(next, LayoutParams(dp(48), dp(48)))
        addView(measure, LayoutParams(0, dp(48), 1f))
        addView(follow, LayoutParams(dp(48), dp(48)))
        addView(speed, LayoutParams(dp(74), dp(48)))
        addView(repeat, LayoutParams(dp(48), dp(48)))
        addView(settings, LayoutParams(dp(48), dp(48)))
    }

    fun updateBar(number: Int, count: Int) {
        bar = number
        total = count
        measure.text = if (width < dp(405)) "$bar" else "第 $bar / $total 小节"
        measure.contentDescription = "第 $bar 小节，共 $total 小节，打开小节导航"
    }

    fun updatePlay(playing: Boolean) {
        toggle.contentDescription = if (playing) "暂停" else "播放"
        toggle.tooltipText = toggle.contentDescription
        toggle.setCompoundDrawables(AppUi.icon(context, if (playing) "pause" else "play", AppUi.onAccent, 20), null, null, null)
    }

    fun updateInfo(name: CharSequence, percentage: Int, enabled: Boolean) {
        voice.text = name
        voice.contentDescription = "声部 $name"
        speed.text = "$percentage%"
        speed.contentDescription = "播放速度 $percentage%"
        for (button in listOf(toggle, measure, speed, repeat, voice)) {
            button.isEnabled = enabled
            button.alpha = if (enabled) 1f else .5f
        }
    }

    fun showResume(show: Boolean) {
        follow.visibility = if (show) VISIBLE else GONE
        resize(width)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resize(w)
    }

    private fun resize(w: Int) {
        val pad = if (w >= dp(800)) dp(18) else 0
        setPadding(pad, 0, pad, 0)
        voice.visibility = if (w >= dp(748)) VISIBLE else GONE
        speed.visibility = if (w >= dp(564)) VISIBLE else GONE
        repeat.visibility = speed.visibility
        val pages = w >= dp(if (follow.visibility == VISIBLE) 344 else 296)
        previous.visibility = if (pages) VISIBLE else GONE
        next.visibility = previous.visibility
        updateBar(bar, total)
    }
}
