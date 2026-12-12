@file:OptIn(kotlin.contracts.ExperimentalContracts::class)
package com.stringpage.app

import alphaTab.StaveProfile
import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.*
import kotlin.math.roundToInt

/** Only affects engraving. No changes to MIDI, timing or the exported GP document. */
internal data class ReaderDisplay(
    val scale: Double, val notation: StaveProfile, val barsPerLine: Int = -1,
    val highlight: Boolean = true
) {
    companion object {
        val rowOptions = listOf(-1, 1, 2, 3, 4, 6, 8)
        fun validatedRows(value: Int) = value.takeIf { it in rowOptions } ?: -1

        // Keep the request when rotating. Delegate crowded rows back to the renderer.
        fun effectiveRows(request: Int, widthDp: Int, scale: Double): Int {
            val rows = validatedRows(request)
            return if (rows <= 1 || widthDp <= 0 || (widthDp - 32) / scale >= rows * 90) rows else -1
        }
    }
}

internal class ReaderDisplayPanel(
    private val context: Context, private val initial: ReaderDisplay, private val full: Boolean,
    private val change: (ReaderDisplay) -> Unit, private val toggleFull: () -> Unit,
    private val navigate: () -> Unit, private val follow: () -> Unit, private val start: () -> Unit,
    private val info: () -> Unit, private val practice: () -> Unit
) {
    private fun dp(n: Int) = AppUi.dp(context, n)
    private fun label(value: String, size: Float = 14f) = TextView(context).apply {
        text = value
        textSize = size
        typeface = AppUi.medium
        setTextColor(AppUi.ink)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun line() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(8))
    }
    private fun height(value: Int) = LinearLayout.LayoutParams(-1, dp(value))
    private var state = initial
    private val refresh = mutableListOf<() -> Unit>()

    private fun choices(names: List<String>, selected: () -> Int, select: (Int) -> Unit): LinearLayout {
        val row = line()
        names.forEachIndexed { index, name ->
            val button = label(name, 13f).apply {
                gravity = Gravity.CENTER
                setOnClickListener { select(index); refresh.forEach { it() } }
            }
            refresh.add {
                val active = selected() == index
                button.isSelected = active
                button.setTextColor(if (active) AppUi.accent else AppUi.muted)
                button.background = AppUi.ripple(context, if (active) AppUi.selected else AppUi.control, 12,
                    if (active) AppUi.accent else null)
            }
            row.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                if (index > 0) marginStart = dp(4)
            })
        }
        content.addView(row)
        return row
    }

    fun show() {
        val profiles = listOf(StaveProfile.ScoreTab, StaveProfile.Tab, StaveProfile.Score)
        val dialog = AlertDialog.Builder(context).setTitle("谱面设置")
            .setView(ScrollView(context).apply { addView(content) })
            .setNegativeButton("取消", null)
            .setNeutralButton("重置", null)
            .setPositiveButton("应用") { _, _ -> change(state) }.create()
        content.addView(label("谱表"), height(38))
        choices(listOf("五线 + 六线", "六线谱", "五线谱"), { profiles.indexOf(state.notation) }) {
            state = state.copy(notation = profiles[it])
        }
        val scaleLabel = label("")
        content.addView(scaleLabel, height(42))
        val slider = SeekBar(context).apply {
            id = R.id.reader_zoom_slider
            min = 55
            max = 160
            contentDescription = "谱面缩放百分比"
            progressTintList = android.content.res.ColorStateList.valueOf(AppUi.accent)
            thumbTintList = progressTintList
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar) {}
                override fun onStopTrackingTouch(seekBar: SeekBar) {}
                override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) state = state.copy(scale = value / 100.0)
                    scaleLabel.text = "谱面大小   $value%"
                }
            })
        }
        refresh.add {
            val value = (state.scale * 100).roundToInt()
            slider.progress = value
            scaleLabel.text = "谱面大小   $value%"
        }
        content.addView(slider, height(44))
        content.addView(label("每行小节数"), height(42))
        val counts = ReaderDisplay.rowOptions
        choices(counts.map { if (it < 0) "自动" else it.toString() }, { counts.indexOf(state.barsPerLine) }) {
            state = state.copy(barsPerLine = counts[it])
        }.id = R.id.reader_bars_per_line
        content.addView(label("空间不足时自动换行，宽度恢复后沿用所选数量。", 12f).apply {
            setTextColor(AppUi.muted)
            setPadding(0, dp(8), 0, 0)
        })
        val highlight = CheckBox(context).apply {
            text = "突出当前小节"
            setTextColor(AppUi.ink)
            buttonTintList = android.content.res.ColorStateList.valueOf(AppUi.accent)
            setOnCheckedChangeListener { _, enabled -> state = state.copy(highlight = enabled) }
        }
        content.addView(highlight, height(52))
        refresh.add { highlight.isChecked = state.highlight }
        fun actions(vararg items: Pair<String, () -> Unit>) {
            val row = line()
            items.forEach { (text, action) ->
                row.addView(label(text, 13f).apply {
                    gravity = Gravity.CENTER
                    setTextColor(AppUi.accent)
                    setSingleLine()
                    ellipsize = TextUtils.TruncateAt.END
                    background = AppUi.ripple(context, AppUi.panel, 10)
                    setOnClickListener { dialog.dismiss(); change(state); action() }
                }, LinearLayout.LayoutParams(0, dp(48), 1f))
            }
            content.addView(row)
        }
        actions("小节导航" to navigate, "回到光标" to follow, (if (full) "退出全屏" else "全屏看谱") to toggleFull)
        actions("回到开头" to start, "练习设置" to practice, "乐谱信息" to info)
        refresh.forEach { it() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            state = ReaderDisplay(.85, StaveProfile.ScoreTab)
            refresh.forEach { it() }
        }
    }
}
