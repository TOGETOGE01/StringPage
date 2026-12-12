package com.stringpage.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class LibraryHome(
    context: Context,
    private val store: RecentLibrary,
    private val openScore: (RecentLibrary.Entry) -> Unit,
    private val openProject: (ScoreProjects.Revision) -> Unit,
    private val removeScore: (String) -> Unit,
    private val historyChanged: () -> Unit,
    private val pick: () -> Unit,
    private val create: () -> Unit,
    private val manageHistory: () -> Unit,
    private val manageProjects: (String?) -> Unit,
    private val more: (View) -> Unit,
    private val back: () -> Unit
) : LinearLayout(context) {
    private enum class Shelf(val title: String, val icon: String) {
        ALL("全部乐谱", "library"), RECENT("最近打开", "clock"), STARS("我的收藏", "star"),
        PROJECTS("本机工程", "edit"), PLAYLIST("歌单", "track")
    }
    private data class Item(val title: String, val detail: String, val score: RecentLibrary.Entry? = null,
                            val project: ScoreProjects.Revision? = null)

    private var shelf = Shelf.ALL
    private var playlist: String? = null
    private var query = ""
    private var alphabetical = false
    private var wide = false
    private var compact = false
    private var widthDp = 0
    private var hasReader = false
    private var files = emptyList<RecentLibrary.Entry>()
    private var history = emptyList<RecentLibrary.Entry>()
    private var stars = emptySet<String>()
    private var lists = emptyList<RecentLibrary.Playlist>()
    private var projects = emptyList<ScoreProjects.Revision>()
    private var lastDocument: String? = null
    private var lastProject: String? = null
    private var resumeHint = ""
    private var items = emptyList<Item>()
    private val date = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
    private val collator = Collator.getInstance()
    private val rows = Rows()
    private val nav = LinearLayout(context)
    private val body = column()
    private val returnButton = action("返回谱面", "back") { back() }
    private val list = ListView(context).apply {
        id = R.id.library_rows
        divider = null
        isVerticalScrollBarEnabled = false
        adapter = rows
        setSelector(android.R.color.transparent)
        setOnItemClickListener { _, _, position, _ ->
            val item = items.getOrNull(position - 1) ?: return@setOnItemClickListener
            hideInput()
            item.score?.let(openScore)
            item.project?.let(openProject)
        }
    }
    private val search = EditText(context).apply {
        id = R.id.library_search
        hint = "搜索曲名、艺术家或文件名"
        contentDescription = "搜索曲库"
        textSize = 14f
        setSingleLine()
        setTextColor(AppUi.ink)
        setHintTextColor(AppUi.muted)
        setPadding(dp(14), 0, dp(10), 0)
        setCompoundDrawables(AppUi.icon(context, "search", AppUi.muted, 18), null, null, null)
        compoundDrawablePadding = dp(8)
        background = AppUi.surface(context, AppUi.panel, 14, AppUi.line)
        doAfterTextChanged { query = it.toString().trim(); filter(true) }
        setOnEditorActionListener { _, _, _ -> hideInput(); true }
    }

    init {
        id = R.id.library_home
        setBackgroundColor(AppUi.canvas)
        isClickable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        requestFocus()
    }

    private fun dp(value: Int) = AppUi.dp(context, value)
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun label(value: String, size: Float = 14f, color: Int = AppUi.ink) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun action(value: String, glyph: String, primary: Boolean = false, iconOnly: Boolean = false,
                       block: (View) -> Unit) = label(if (iconOnly) "" else value, 14f,
        if (primary) AppUi.onAccent else AppUi.ink).apply {
        typeface = AppUi.medium
        contentDescription = value
        tooltipText = value
        gravity = Gravity.CENTER
        val space = dp(if (iconOnly) 14 else if (widthDp < 420) 8 else 14)
        setPadding(space, 0, space, 0)
        minimumWidth = dp(48)
        setCompoundDrawables(AppUi.icon(context, glyph, currentTextColor, 20), null, null, null)
        compoundDrawablePadding = if (iconOnly) 0 else dp(6)
        background = if (primary) AppUi.primaryAction(context, 14)
            else AppUi.ripple(context, Color.TRANSPARENT, 14)
        setOnClickListener { block(it) }
    }

    fun hideInput() {
        if (search.hasFocus()) {
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            requestFocus()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val width = (w / resources.displayMetrics.density).toInt()
        val short = h < dp(400)
        if (width == 0 || width == widthDp && short == compact) return
        widthDp = width
        wide = width >= 840
        compact = short
        post { if (isAttachedToWindow) layoutHome() }
    }

    private fun layoutHome() {
        val first = list.firstVisiblePosition
        val top = list.getChildAt(0)?.top ?: 0
        removeAllViews()
        body.removeAllViews()
        listOf(search, returnButton, nav, body, list).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        val margin = if (wide) 28 else 14
        val bar = row().apply {
            setPadding(dp(margin), dp(if (compact) 2 else 8), dp(6), dp(if (compact) 2 else 8))
            setBackgroundColor(AppUi.panel)
        }
        val logo = ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }
        bar.addView(logo, LayoutParams(dp(38), dp(38)))
        bar.addView(label("弦页", 21f).apply { typeface = AppUi.medium }, LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        returnButton.visibility = if (hasReader) VISIBLE else GONE
        val tiny = widthDp < 460
        returnButton.text = if (tiny) "" else "返回谱面"
        returnButton.compoundDrawablePadding = if (tiny) 0 else dp(6)
        bar.addView(returnButton, LayoutParams(-2, dp(48)))
        bar.addView(action("新建乐谱", "add", iconOnly = tiny) { create() }, LayoutParams(-2, dp(48)))
        bar.addView(action(if (tiny) "导入" else "导入 GP", "import", true) { pick() }.apply {
            contentDescription = "导入 GP 文件"
        }, LayoutParams(-2, dp(46)))
        bar.addView(action("更多", "more", iconOnly = true, block = more), LayoutParams(dp(48), dp(48)))
        val content = column()
        content.addView(bar, LayoutParams(-1, -2))
        content.addView(View(context).apply { setBackgroundColor(AppUi.line) }, LayoutParams(-1, dp(1)))
        val middle = row()
        content.addView(middle, LayoutParams(-1, 0, 1f))
        addView(content, LayoutParams(-1, -1))
        nav.orientation = if (wide) VERTICAL else HORIZONTAL
        if (wide) {
            nav.setPadding(dp(14), dp(20), dp(14), dp(20))
            middle.addView(ScrollView(context).apply {
                setBackgroundColor(AppUi.panel)
                addView(nav)
            }, LayoutParams(dp(if (widthDp >= 1100) 232 else 198), -1))
        } else {
            nav.setPadding(dp(10), dp(4), dp(10), dp(4))
            body.addView(HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(nav)
            }, LayoutParams(-1, -2))
        }
        middle.addView(body, LayoutParams(0, -1, 1f))
        val tools = row().apply { setPadding(dp(margin), dp(if (wide) 20 else 0), dp(margin), dp(if (wide) 16 else 6)) }
        tools.addView(search, LayoutParams(0, dp(46), 1f))
        tools.addView(action("排序", "sort", iconOnly = true) {
            AlertDialog.Builder(context).setTitle("乐谱排序")
                .setSingleChoiceItems(arrayOf("最近使用", "按名称"), if (alphabetical) 1 else 0) { dialog, which ->
                    alphabetical = which == 1
                    filter(true)
                    dialog.dismiss()
                }.show()
        }, LayoutParams(dp(48), dp(48)))
        body.addView(tools)
        list.setPadding(dp(margin), 0, dp(margin), dp(20))
        body.addView(list, LayoutParams(-1, 0, 1f))
        showNav()
        rows.notifyDataSetChanged()
        list.setSelectionFromTop(first, top)
    }

    fun refresh(active: Boolean, lastUri: String?, projectId: String?, hint: String) {
        hasReader = active
        returnButton.visibility = if (active) VISIBLE else GONE
        lastDocument = lastUri
        lastProject = projectId
        resumeHint = hint
        reload()
    }

    fun setProjects(all: List<ScoreProjects.Revision>) {
        projects = all.sortedByDescending { it.number }.distinctBy { it.id }.sortedByDescending { it.savedAt }
        filter(false)
    }

    private fun reload() {
        files = store.catalog()
        history = store.entries()
        stars = store.favorites()
        lists = store.playlists()
        showNav()
        filter(false)
    }

    private fun select(section: Shelf, name: String? = null) {
        hideInput()
        shelf = section
        playlist = name
        search.hint = if (section == Shelf.PROJECTS) "搜索工程" else "搜索曲名、艺术家或文件名"
        search.text.clear()
        showNav()
        filter(true)
    }

    private fun showNav() {
        nav.removeAllViews()
        fun tab(section: Shelf, name: String? = null) {
            val active = shelf == section && name == playlist
            val title = name ?: section.title
            val color = if (active) AppUi.accent else AppUi.ink
            val button = action(title, section.icon) { select(section, name) }.apply {
                setTextColor(color)
                gravity = Gravity.CENTER_VERTICAL
                setCompoundDrawables(if (wide) AppUi.icon(context, section.icon, color, 19) else null, null, null, null)
                compoundDrawablePadding = dp(10)
                background = AppUi.ripple(context, if (active) AppUi.selected else Color.TRANSPARENT, 14)
                isSelected = active
                maxWidth = dp(180)
            }
            nav.addView(button, LayoutParams(if (wide) -1 else -2, dp(48)))
            if (active && !wide) button.post {
                (nav.parent as? HorizontalScrollView)?.let { scroll ->
                    if (button.right > scroll.scrollX + scroll.width || button.left < scroll.scrollX)
                        scroll.scrollTo((button.left - dp(12)).coerceAtLeast(0), 0)
                }
            }
        }
        Shelf.entries.filter { it != Shelf.PLAYLIST }.forEach { tab(it) }
        if (wide) nav.addView(View(context).apply { setBackgroundColor(AppUi.line) },
            LayoutParams(-1, dp(1)).apply { topMargin = dp(18); bottomMargin = dp(10) })
        nav.addView(action("新建歌单", "add") { editList() }.apply { gravity = Gravity.CENTER_VERTICAL },
            LayoutParams(if (wide) -1 else -2, dp(48)))
        lists.forEach { tab(Shelf.PLAYLIST, it.name) }
    }

    private fun filter(reset: Boolean) {
        val selected = lists.find { it.name == playlist }
        val data = when (shelf) {
            Shelf.PROJECTS -> projects.map { Item(it.title, "版本 ${it.number}   ·   ${date.format(Date(it.savedAt))}", project = it) }
            else -> when (shelf) {
                Shelf.RECENT -> history
                Shelf.STARS -> files.filter { it.uri in stars }
                Shelf.PLAYLIST -> files.filter { selected?.members?.contains(it.uri) == true }
                else -> files
            }.map { entry ->
                val info = buildList {
                    if (entry.artist.isNotEmpty()) add(entry.artist)
                    if (entry.bars > 0) add("${entry.bars} 小节")
                    if (entry.tracks > 0) add("${entry.tracks} 声部")
                    if (entry.bpm > 0) add("${entry.bpm} BPM")
                }
                Item(entry.name, if (info.isEmpty()) entry.fileName.ifBlank { "本地乐谱" } else info.joinToString("  ·  "), entry)
            }
        }
        val matched = if (query.isEmpty()) data else data.filter {
            it.title.contains(query, true) || it.score?.artist?.contains(query, true) == true ||
                it.score?.fileName?.contains(query, true) == true
        }
        items = if (alphabetical) matched.sortedWith { a, b -> collator.compare(a.title, b.title) } else matched
        rows.notifyDataSetChanged()
        if (reset) list.setSelection(0)
    }

    private fun header() = column().apply {
        if (shelf == Shelf.ALL && query.isEmpty() && !compact) {
            val score = history.find { it.uri == lastDocument }
            val project = projects.find { it.id == lastProject } ?: projects.firstOrNull().takeIf { score == null }
            val banner = LibraryBanner(context)
            when {
                project != null -> banner.bind("继续编辑", project.title, "本机工程  ·  版本 ${project.number}", wide) { openProject(project) }
                score != null -> banner.bind("继续练习", score.name,
                    resumeHint.ifBlank { score.artist.ifBlank { score.fileName } }, wide) { openScore(score) }
                files.isEmpty() -> banner.bind("导入 GP 文件", "打开本地乐谱", "GP3、GP4、GP5、GPX、GP、GTP", wide, pick)
            }
            if (banner.hasOnClickListeners()) addView(banner, LayoutParams(-1, -2))
        }
        val heading = row()
        val title = playlist ?: shelf.title
        heading.addView(label("$title  ·  ${items.size}", if (wide) 19f else 16f).apply {
            typeface = AppUi.medium
        }, LayoutParams(0, -2, 1f))
        val extra = when (shelf) {
            Shelf.RECENT -> action("管理记录", "clock") { manageHistory() }
            Shelf.PROJECTS -> action("版本管理", "edit") { manageProjects(null) }
            Shelf.PLAYLIST -> action("管理歌单", "more") { listOptions() }
            else -> null
        }
        if (extra != null) heading.addView(extra, LayoutParams(-2, dp(48)))
        addView(heading, LayoutParams(-1, dp(if (wide && !compact) 62 else 48)))
        if (items.isEmpty()) {
            val message = when {
                query.isNotBlank() -> "没有找到匹配的乐谱"
                shelf == Shelf.STARS -> "点按乐谱右侧的星标即可收藏"
                shelf == Shelf.PLAYLIST -> "在乐谱右侧点按「更多」，即可加入歌单"
                shelf == Shelf.PROJECTS -> "新建或编辑的乐谱会自动保存到这里"
                shelf == Shelf.RECENT -> "还没有打开记录"
                else -> "可一次选择多个 GP 文件"
            }
            val box = column().apply {
                background = AppUi.surface(context, AppUi.panel, 16)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(24), dp(14), dp(24))
                addView(label(message, 14f, AppUi.muted).apply { setSingleLine(false); gravity = Gravity.CENTER })
                val button = when {
                    query.isNotBlank() -> action("清除搜索", "close") { search.text.clear() }
                    shelf == Shelf.ALL || shelf == Shelf.PROJECTS -> action("新建乐谱", "add") { create() }
                    else -> action("浏览全部乐谱", "library") { select(Shelf.ALL) }
                }
                addView(button, LayoutParams(-2, dp(48)).apply { topMargin = dp(8) })
            }
            addView(box, LayoutParams(-1, -2))
        }
    }

    private inner class Rows : BaseAdapter() {
        override fun getCount() = items.size + 1
        override fun getItem(position: Int) = items.getOrNull(position - 1)
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (position == 0) 0 else 1
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = position > 0
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position) ?: return header()
            val holder = convertView?.tag as? Holder ?: Holder()
            holder.bind(item)
            return holder.root
        }
    }

    private inner class Holder {
        val root = column().apply { tag = this@Holder }
        val icon = ImageView(context).apply { setPadding(dp(10), dp(11), dp(10), dp(11)) }
        val title = label("", 16f).apply { typeface = AppUi.medium }
        val summary = label("", 12.5f, AppUi.muted)
        val star = action("收藏", "star", iconOnly = true) {}
        val options = action("更多", "more", iconOnly = true) {}

        init {
            val line = row().apply {
                setPadding(dp(12), dp(10), dp(4), dp(10))
                minimumHeight = dp(70)
                background = AppUi.ripple(context, AppUi.panel, 15)
            }
            line.addView(icon, LayoutParams(dp(42), dp(44)))
            val text = column()
            text.addView(title)
            text.addView(summary, LayoutParams(-1, -2).apply { topMargin = dp(3) })
            line.addView(text, LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
            line.addView(star, LayoutParams(dp(48), dp(48)))
            line.addView(options, LayoutParams(dp(48), dp(48)))
            root.addView(line, LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }

        fun bind(item: Item) {
            val score = item.score
            title.text = item.title
            summary.text = item.detail
            icon.background = AppUi.surface(context, if (score == null) AppUi.control else AppUi.selected, 12)
            icon.setImageDrawable(AppUi.icon(context, if (score == null) "edit" else "score", AppUi.accent, 22))
            icon.scaleType = ImageView.ScaleType.CENTER
            star.visibility = if (score == null) GONE else VISIBLE
            if (score != null) {
                val starred = score.uri in stars
                val glyph = if (starred) "starred" else "star"
                star.setCompoundDrawables(AppUi.icon(context, glyph, if (starred) AppUi.accent else AppUi.muted, 20), null, null, null)
                star.contentDescription = (if (starred) "取消收藏 " else "收藏 ") + item.title
                star.tooltipText = star.contentDescription
                star.setOnClickListener {
                    store.toggleFavorite(score.uri)
                    stars = store.favorites()
                    filter(false)
                }
            }
            options.contentDescription = "更多 " + item.title
            options.setOnClickListener {
                if (score == null) manageProjects(item.project?.id) else scoreOptions(score)
            }
        }
    }

    private fun scoreOptions(score: RecentLibrary.Entry) {
        val choices = mutableListOf("加入或移出歌单", "从曲库移除")
        if (shelf == Shelf.RECENT) choices.add("从最近打开移除")
        AlertDialog.Builder(context).setTitle(score.name)
            .setItems(choices.toTypedArray()) { _, index ->
                when (index) {
                    0 -> chooseLists(score)
                    1 -> AlertDialog.Builder(context).setTitle("从曲库移除《${score.name}》？")
                        .setMessage("收藏、歌单中的记录和练习位置会一起移除。原 GP 文件和本机工程会保留。")
                        .setNegativeButton("取消", null).setPositiveButton("移除") { _, _ ->
                            store.remove(setOf(score.uri), fromCatalog = true)
                            removeScore(score.uri)
                            reload()
                        }.show()
                    2 -> { store.remove(setOf(score.uri)); historyChanged(); reload() }
                }
            }.show()
    }

    private fun chooseLists(score: RecentLibrary.Entry) {
        if (lists.isEmpty()) { editList(include = score.uri); return }
        val names = lists.map { it.name }.toTypedArray()
        val selected = BooleanArray(lists.size) { score.uri in lists[it].members }
        AlertDialog.Builder(context).setTitle("选择歌单")
            .setMultiChoiceItems(names, selected) { _, index, checked -> selected[index] = checked }
            .setPositiveButton("保存") { _, _ ->
                store.setMembership(score.uri, names.filterIndexed { i, _ -> selected[i] }.toSet())
                reload()
            }.setNegativeButton("取消", null)
            .setNeutralButton("新建歌单") { _, _ -> editList(include = score.uri) }.show()
    }

    private fun listOptions() {
        val name = playlist ?: return
        AlertDialog.Builder(context).setTitle(name).setItems(arrayOf("重命名", "删除歌单")) { _, index ->
            if (index == 0) editList(name)
            else AlertDialog.Builder(context).setTitle("删除歌单「$name」？")
                .setMessage("歌单里的乐谱会保留在曲库中。").setNegativeButton("取消", null)
                .setPositiveButton("删除") { _, _ ->
                    store.deletePlaylist(name)
                    reload()
                    select(Shelf.ALL)
                }.show()
        }.show()
    }

    private fun editList(previous: String? = null, include: String? = null) {
        val field = EditText(context).apply {
            hint = "歌单名称"
            filters = arrayOf(InputFilter.LengthFilter(48))
            setSingleLine()
            setText(previous.orEmpty())
            selectAll()
        }
        val dialog = AlertDialog.Builder(context).setTitle(if (previous == null) "新建歌单" else "重命名")
            .setView(column().apply { setPadding(dp(20), dp(8), dp(20), 0); addView(field) })
            .setPositiveButton("保存", null).setNegativeButton("取消", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = field.text.toString().trim()
            if (store.savePlaylist(name, previous, include)) {
                reload()
                select(Shelf.PLAYLIST, name)
                dialog.dismiss()
            } else field.error = if (name.isBlank()) "请输入名称" else "歌单名称已存在"
        }
    }
}
