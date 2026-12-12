package com.stringpage.app

import android.app.AlertDialog
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The project list contains local editable copies. Removing one never touches the imported URI. */
internal class ProjectLibrary(
    private val context: Context,
    private val activeId: String?,
    private val open: (ScoreProjects.Revision, Boolean) -> Unit,
    private val remove: (ScoreProjects.Revision) -> Unit
) {
    private fun dp(value: Int) = AppUi.dp(context, value)
    private fun label(value: String, size: Float, tone: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(tone)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
    private fun timestamp(revision: ScoreProjects.Revision) = dateFormat.format(Date(revision.savedAt))

    fun show(revisions: List<ScoreProjects.Revision>) {
        val groups = revisions.groupBy { it.id }.values.sortedByDescending { it.first().savedAt }
        if (groups.isEmpty()) {
            AlertDialog.Builder(context).setTitle("我的工程")
                .setMessage("新建乐谱或修改导入的乐谱后，会自动保存在这里。")
                .setPositiveButton("知道了", null).show()
            return
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val dialog = AlertDialog.Builder(context).setTitle("我的工程")
            .setView(ScrollView(context).apply { addView(column) }).setNegativeButton("关闭", null).create()
        for (history in groups) {
            val latest = history.first()
            val current = latest.id == activeId
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = AppUi.surface(context, if (current) AppUi.selected else AppUi.control, 14)
            }
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                background = AppUi.ripple(context, android.graphics.Color.TRANSPARENT, 14)
                setPadding(dp(14), dp(12), dp(4), dp(12))
                val title = label(latest.title, 16f, AppUi.ink).apply { typeface = AppUi.medium }
                addView(title)
                val state = if (current) "当前工程" else "${history.size} 个版本"
                addView(label("$state · ${timestamp(latest)}", 12f, AppUi.muted).apply {
                    setPadding(0, dp(5), 0, 0)
                })
                contentDescription = "打开工程 ${latest.title}"
                setOnClickListener {
                    dialog.dismiss()
                    if (!current) open(latest, false)
                }
            }
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(context).apply {
                contentDescription = "管理工程 ${latest.title}"
                background = AppUi.ripple(context, android.graphics.Color.TRANSPARENT)
                setPadding(dp(14), 0, 0, 0)
                AppUi.iconButton(this, "more", AppUi.accent, 20)
                setOnClickListener { options(dialog, history, current) }
            }, LinearLayout.LayoutParams(dp(50), dp(50)))
            column.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        dialog.show()
    }

    fun showOptions(history: List<ScoreProjects.Revision>) {
        if (history.isNotEmpty()) options(null, history, history.first().id == activeId)
    }

    private fun options(library: AlertDialog?, history: List<ScoreProjects.Revision>, current: Boolean) {
        val latest = history.first()
        val actions = mutableListOf("历史版本", "另存为新工程")
        if (!current) actions.add("删除工程")
        AlertDialog.Builder(context).setTitle(latest.title).setItems(actions.toTypedArray()) { _, choice ->
            when (choice) {
                0 -> {
                    val labels = history.mapIndexed { index, revision ->
                        val kind = if (revision.checkpoint) "手动保存" else "自动保存"
                        val prefix = if (index == 0) "当前 · " else ""
                        "$prefix$kind · 第 ${revision.number} 版\n${timestamp(revision)}"
                    }
                    AlertDialog.Builder(context).setTitle("历史版本")
                        .setItems(labels.toTypedArray()) { _, index ->
                            AlertDialog.Builder(context).setTitle("将这个版本另存为新工程？")
                                .setMessage(history[index].title + "\n" + timestamp(history[index]))
                                .setPositiveButton("另存并打开") { _, _ -> library?.dismiss(); open(history[index], true) }
                                .setNegativeButton("取消", null).show()
                        }.setNegativeButton("返回", null).show()
                }
                1 -> { library?.dismiss(); open(latest, true) }
                2 -> AlertDialog.Builder(context).setTitle("删除「${latest.title}」？")
                    .setMessage("本机工程及其 ${history.size} 个版本将被删除。原始乐谱和已导出的文件会保留。")
                    .setPositiveButton("删除") { _, _ -> library?.dismiss(); remove(latest) }
                    .setNegativeButton("取消", null).show()
            }
        }.show()
    }
}
