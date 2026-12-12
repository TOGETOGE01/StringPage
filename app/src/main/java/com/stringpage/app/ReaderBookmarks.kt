@file:OptIn(kotlin.contracts.ExperimentalContracts::class)
package com.stringpage.app

import alphaTab.model.Score
import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject

/** Per-document annotations are kept separate from the score and the source GP file. */
internal class ReaderBookmarks(context: Context) {
    private val prefs = context.getSharedPreferences("reader-bookmarks", Context.MODE_PRIVATE)

    fun read(key: String?, count: Int): Map<Int, String> {
        if (key == null) return emptyMap()
        val data = runCatching { JSONObject(prefs.getString(key, "{}") ?: "{}") }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (item in data.keys()) {
                val number = item.toIntOrNull() ?: continue
                if (number in 1..count) put(number, data.optString(item).take(100))
            }
        }
    }

    fun save(key: String?, marks: Map<Int, String>) {
        if (key == null) return
        if (marks.isEmpty()) remove(key)
        else {
            val data = JSONObject()
            marks.forEach { (number, text) -> data.put(number.toString(), text) }
            prefs.edit().putString(key, data.toString()).apply()
        }
    }

    fun remove(key: String) = prefs.edit().remove(key).apply()

    fun remap(marks: Map<Int, String>, edit: ScoreStructure.BarEdit) = buildMap {
        marks.forEach { (number, text) -> edit.map(number - 1)?.let { put(it + 1, text) } }
    }
}

internal class ReaderNavigation(
    private val context: Context,
    score: Score,
    private val current: Int,
    private var notes: Map<Int, String>,
    private val goto: (Int) -> Boolean,
    private val save: (Map<Int, String>) -> Unit
) {
    private val count = score.masterBars.length.toInt()
    private val sections = buildMap {
        for (bar in score.masterBars) {
            val section = bar.section ?: continue
            val title = listOf(section.marker, section.text).filter { it.isNotBlank() }.distinct().joinToString("  ")
            if (title.isNotEmpty()) put(bar.index.toInt() + 1, title)
        }
    }

    private fun dp(n: Int) = AppUi.dp(context, n)
    private fun label(value: String, color: Int = AppUi.ink) = TextView(context).apply {
        text = value
        textSize = 14f
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    fun show() {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(8))
        }
        val dialog = AlertDialog.Builder(context).setTitle("小节导航")
            .setView(body).setNegativeButton("关闭", null).create()
        val field = EditText(context).apply {
            id = R.id.reader_jump
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setText(current.toString())
            setSelectAllOnFocus(true)
            contentDescription = "输入小节号"
            gravity = Gravity.CENTER
        }
        fun target(): Int? {
            val value = field.text.toString().toIntOrNull()
            if (value != null && value in 1..count) return value
            field.error = "请输入 1 到 $count 之间的数字"
            return null
        }
        fun seek(number: Int) {
            if (goto(number)) dialog.dismiss()
            else Toast.makeText(context, "暂时无法跳到这个小节", Toast.LENGTH_SHORT).show()
        }
        fun add(number: Int) { dialog.dismiss(); edit(number) }
        val line = row()
        line.addView(field, LinearLayout.LayoutParams(0, dp(52), 1f))
        line.addView(label("/ $count", AppUi.muted))
        line.addView(label("跳转", AppUi.onAccent).apply {
            background = AppUi.primaryAction(context, 14)
            gravity = Gravity.CENTER
            setOnClickListener { target()?.let(::seek) }
        }, LinearLayout.LayoutParams(dp(68), dp(48)))
        field.setOnEditorActionListener { _, _, _ -> target()?.let(::seek); true }
        body.addView(line)
        body.addView(label("给所选小节添加或修改书签", AppUi.accent).apply {
            gravity = Gravity.CENTER
            setOnClickListener { target()?.let(::add) }
        }, LinearLayout.LayoutParams(-1, dp(48)))
        val numbers = (sections.keys + notes.keys).sorted()
        if (numbers.isEmpty()) {
            body.addView(label("书签和谱中的段落会在这里显示", AppUi.muted).apply { gravity = Gravity.CENTER })
        } else {
            body.addView(ListView(context).apply {
                dividerHeight = dp(1)
                adapter = object : BaseAdapter() {
                    override fun getCount() = numbers.size
                    override fun getItem(position: Int) = numbers[position]
                    override fun getItemId(position: Int) = getItem(position).toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val n = getItem(position)
                        val caption = listOfNotNull(sections[n], notes[n]).joinToString("  ·  ")
                        return row().apply {
                            minimumHeight = dp(54)
                            addView(label("$n", AppUi.accent).apply { typeface = AppUi.medium },
                                LinearLayout.LayoutParams(dp(60), -2))
                            addView(label(caption).apply { maxLines = 3 }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(ImageButton(context).apply {
                                background = AppUi.ripple(context, AppUi.control, 14)
                                setImageDrawable(AppUi.icon(context, if (n in notes) "edit" else "add", AppUi.accent, 20))
                                setPadding(dp(14), dp(14), dp(14), dp(14))
                                isFocusable = false
                                contentDescription = "编辑第 $n 小节书签"
                                setOnClickListener { add(n) }
                            }, LinearLayout.LayoutParams(dp(48), dp(48)))
                        }
                    }
                }
                setOnItemClickListener { _, _, position, _ -> seek(numbers[position]) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        dialog.show()
    }

    private fun edit(number: Int) {
        val field = EditText(context).apply {
            hint = "例如，副歌第二遍的推弦"
            filters = arrayOf(InputFilter.LengthFilter(100))
            maxLines = 3
            setText(notes[number].orEmpty())
            selectAll()
        }
        val dialog = AlertDialog.Builder(context).setTitle("第 $number 小节 · 本机书签")
            .setView(row().apply {
                setPadding(dp(22), dp(8), dp(22), dp(8))
                addView(field, LinearLayout.LayoutParams(-1, -2))
            }).setNegativeButton("取消", null).setPositiveButton("保存") { _, _ ->
                val text = field.text.toString().trim().ifEmpty { "书签" }
                save(notes + (number to text))
            }
        if (number in notes) dialog.setNeutralButton("删除") { _, _ -> save(notes - number) }
        dialog.show()
    }
}
