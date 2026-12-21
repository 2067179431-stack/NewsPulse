package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 4.0 通用列表页：
 *  - 「最新 / 突发 / 国内 / 国外」带顶部筛选与 17 类子分类；
 *  - 专栏、年度盘点、年度关键词；
 *  - 收藏、消息、设置、更多工具等复用 HomePages 的 4.0 页面。
 */
class ListActivity : AppCompatActivity(), HomePages.Host {

    private lateinit var bodyHost: FrameLayout
    private var kind = "latest"
    private var pageTitle = "最新"
    private var pendingScrollY = 0
    private var notifyPermCached: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        kind = intent.getStringExtra("kind").orEmpty().ifBlank { "latest" }
        pageTitle = intent.getStringExtra("title").orEmpty().ifBlank { HomePages.titleFor(kind) }
        pendingScrollY = savedInstanceState?.getInt("scroll_y", 0) ?: 0

        // 复用主壳整套页面的直接渲染（自带标题）
        when (kind) {
            "settings", "more", "notifications", "favorite", "message" -> { showStatic(kind); return }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.pageBg)
            fitsSystemWindows = true
        }
        if (kind == "column2027") {
            root.addView(V4.topBar(this, "迈进2027", { Ui.exit(this) }))
            val strip = NewYear2027.strip(this)
            (strip.layoutParams as? LinearLayout.LayoutParams)?.height = 0
            strip.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            root.addView(strip)
            setContentView(root)
            return
        }
        root.addView(V4.topBar(this, pageTitle, { Ui.exit(this) }) {
            val refresh = ImageView(this@ListActivity).apply {
                setImageResource(R.drawable.ic_refresh)
                setColorFilter(Ui.TEXT)
                setPadding(Ui.dp(this@ListActivity, 9), Ui.dp(this@ListActivity, 9),
                    Ui.dp(this@ListActivity, 9), Ui.dp(this@ListActivity, 9))
                background = Ui.shape(this@ListActivity, Ui.SURFACE2, Ui.STROKE, 10, 1)
                isClickable = true; isFocusable = true
                contentDescription = "刷新"
                setOnClickListener { Motion.pop(this); refreshCurrent() }
            }
            addView(refresh, LinearLayout.LayoutParams(Ui.dp(this@ListActivity, 38), Ui.dp(this@ListActivity, 38)))
        })
        bodyHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(bodyHost)
        setContentView(root)

        when {
            kind == "latest" || kind == "breaking" || kind == "domestic" || kind == "world" ||
                kind.startsWith("cat:") -> showNewsList()
            kind == "columns" -> showColumns()
            kind == "review2026" -> showReview()
            kind == "keyword" -> showKeywords()
            kind.startsWith("keyword:") -> showKeywordList(kind.removePrefix("keyword:"))
            kind == "notificationSettings" -> showNotifySettings()
            kind == "video" -> showVideoList()
            kind == "readHistory" -> showReadHistory()
            kind == "hot" -> showHot()
            kind == "tip" -> showSimpleEntries(NewsSources.tip()) { e -> openEntry(e) }
            kind == "live" -> showSimpleEntries(NewsSources.live()) { e -> openEntry(e) }
            kind == "virtual" -> showVirtualList()
            else -> showNewsList()
        }
        val restore = pendingScrollY
        pendingScrollY = 0
        if (restore > 0) Ui.restoreScroll(bodyHost, restore)
    }

    override fun onResume() {
        super.onResume()
        val now = Notify.hasPermission(this)
        val prev = notifyPermCached
        notifyPermCached = now
        if (prev != null && prev != now) {
            if (kind == "notificationSettings" && ::bodyHost.isInitialized) rebuildNotifySettings()
            else if (kind == "settings") showStatic("settings")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("scroll_y", currentScroll())
    }

    private fun findScroll(v: View?): ScrollView? = Ui.findScrollView(v)

    private fun currentScroll(): Int {
        val root = findViewById<View>(android.R.id.content)
        val sv = findScroll(root)
        return if (sv != null && sv.height > 0) sv.scrollY else pendingScrollY
    }

    /** 收藏 / 消息 / 设置 / 更多工具等复用页：原地重建并还原滚动位置。 */
    private fun showStatic(kind: String) {
        val old = currentScroll()
        if (old > 0) pendingScrollY = old
        if (kind == "settings") notifyPermCached = Notify.hasPermission(this)
        when (kind) {
            "settings" -> setContentView(HomePages.settings(this))
            "more" -> setContentView(HomePages.moreTools(this))
            "notifications" -> setContentView(HomePages.notifications(this))
            "favorite" -> setContentView(HomePages.favorite(this))
            "message" -> setContentView(HomePages.message(this))
        }
        val y = pendingScrollY
        pendingScrollY = 0
        if (y > 0) Ui.restoreScroll(findViewById<View>(android.R.id.content), y)
    }

    private var refresher: (() -> Unit)? = null

    private fun refreshCurrent() {
        val r = refresher
        if (r != null) r.invoke() else note("当前页面没有可刷新的内容")
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != Notify.REQ_PERM) return
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        notifyPermCached = granted
        if (kind == "notificationSettings" && ::bodyHost.isInitialized) rebuildNotifySettings()
        else if (kind == "settings") showStatic("settings")
        Notify.onPermissionResult(this, granted)
    }

    // ---------- 新闻列表（最新 / 突发 / 国内 / 国外） ----------

    private fun showNewsList() {
        val filters = listOf("最新" to "latest", "突发" to "breaking", "国内" to "domestic", "国外" to "world")
        val isCat = kind.startsWith("cat:")
        var filterId = when (kind) { "breaking" -> "breaking"; "domestic" -> "domestic"; "world" -> "world"; else -> "latest" }
        var category = if (isCat) kind.removePrefix("cat:") else "全部"
        var limit = 12
        var allData: List<Entry> = NewsSources.cached()
        var noteText = if (allData.isEmpty()) "正在加载…" else "本地缓存 ${allData.size} 条"
        var loading = false

        val collapse = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.pageBg)
        }
        val filterHolder = LinearLayout(this)
        val catHolder = LinearLayout(this)
        // 4.0.8：这里原来没设 orientation，36 条新闻横着排成一行，屏幕上只剩第一条
        val listBox = Ui.vertical(this).apply {
            setPadding(0, Ui.dp(this@ListActivity, 4), 0, 0)
        }
        val moreHolder = LinearLayout(this).apply { setPadding(0, Ui.dp(this@ListActivity, 8), 0, Ui.dp(this@ListActivity, 18)) }
        val statusLine = Ui.text(this, noteText, 11f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(this@ListActivity, 10), 0, 0)
        }
        collapse.addView(filterHolder)
        collapse.addView(catHolder)
        collapse.addView(statusLine)
        collapse.addView(listBox)
        collapse.addView(moreHolder)
        val sv = Ui.scroll(this, collapse)
        bodyHost.removeAllViews()
        bodyHost.addView(sv)

        lateinit var paintFilter: () -> Unit
        lateinit var paintCat: () -> Unit
        lateinit var paintList: () -> Unit

        paintFilter = {
            filterHolder.removeAllViews()
            val row = Ui.horizontal(this).apply {
                setPadding(Ui.dp(this@ListActivity, 12), Ui.dp(this@ListActivity, 4), Ui.dp(this@ListActivity, 12), Ui.dp(this@ListActivity, 2))
            }
            filters.forEachIndexed { i, (label, id) ->
                row.addView(V4.chip(this, label, id == filterId) {
                    filterId = id; category = "全部"; limit = 12; paintFilter(); paintCat(); paintList()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this@ListActivity, 36)
                    ).apply { setMargins(0, 0, if (i < filters.lastIndex) Ui.dp(this@ListActivity, 8) else 0, 0) }
                })
            }
            val sc = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }
            if (!isCat) filterHolder.addView(sc)
        }

        paintCat = {
            catHolder.removeAllViews()
            val cats: List<String>? = when {
                isCat -> null
                filterId == "domestic" || filterId == "world" -> listOf("全部") + NewsSources.CATEGORIES
                filterId == "breaking" || filterId == "latest" -> NewsSources.subCategories(filterId)
                else -> null
            }
            if (cats != null) {
                catHolder.addView(V4.chipRow(this, cats, category) { picked ->
                    category = picked; limit = 12; paintCat(); paintList()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).setMargins(0, Ui.dp(this@ListActivity, 4), 0, Ui.dp(this@ListActivity, 2))
                })
            }
        }

        fun filtered(): List<Entry> {
            val l = allData
            val base = when {
                isCat -> l
                filterId == "breaking" -> l.filter { it.breaking }
                filterId == "domestic" -> l.filter { it.region == "domestic" && it.source != "拾闻演示源" && it.source != "拾闻" }
                filterId == "world" -> l.filter { it.region == "world" && it.source != "拾闻演示源" && it.source != "拾闻" }
                else -> l.filter { !it.breaking }
            }
            return when {
                isCat -> base
                filterId == "latest" || filterId == "breaking" -> NewsSources.bySub(base, filterId, category)
                else -> NewsSources.byCategory(base, category)
            }
        }

        paintList = {
            val list = filtered()
            val oldY = Ui.findScrollView(bodyHost)?.scrollY ?: 0
            listBox.removeAllViews()
            if (list.isEmpty()) {
                val card = V4.card(this, 16)
                card.addView(Ui.text(this, if (loading) "正在抓取最新内容…" else "暂时没有符合条件的条目", 15f, Ui.TEXT, true))
                card.addView(Ui.text(this, "点右上角刷新可重新聚合 ${NewsSources.FEEDS.size} 个公开源；离线时显示上次缓存。", 12.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(this@ListActivity, 6), 0, 0)
                })
                listBox.addView(card)
            } else {
                list.take(limit).forEach { e ->
                    listBox.addView(Ui.newsRow(this, e) { openEntry(it) })
                }
            }
            moreHolder.removeAllViews()
            val shown = minOf(limit, list.size)
            if (list.size > shown) {
                moreHolder.addView(V4.outlineButton(this, "加载更多（剩余 ${list.size - shown} 条）", {
                    limit += 12
                    paintList()
                }).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@ListActivity, 44)
                    ).apply { setMargins(Ui.dp(this@ListActivity, 12), 0, Ui.dp(this@ListActivity, 12), 0) }
                })
            } else if (list.isNotEmpty()) {
                moreHolder.addView(Ui.text(this, "已显示全部 ${list.size} 条", 11.5f, Ui.MUTED, false, Gravity.CENTER))
            }
            statusLine.text = noteText + if (list.isNotEmpty()) " · 当前筛选 ${list.size} 条" else ""
            if (oldY > 0) Ui.restoreScroll(bodyHost, oldY)
        }

        fun fetch(force: Boolean) {
            loading = true
            statusLine.text = "正在聚合 ${NewsSources.FEEDS.size} 个公开源…"
            NewsSources.all(force) { list, note ->
                allData = list
                noteText = note
                loading = false
                paintList()
            }
        }

        refresher = { fetch(true) }
        paintFilter(); paintCat(); paintList()
        if (allData.isEmpty()) fetch(false) else NewsSources.all(false) { list, note ->
            allData = list; noteText = note; paintList()
        }
    }

    // ---------- 专栏 ----------

    private fun showColumns() {
        val c = this
        val col = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 20)) }
        fun columnCard(badge: String, color: Int, title: String, sub: String, body: String, onClick: () -> Unit) {
            val card = V4.card(c, 16).apply {
                setOnClickListener { Motion.pop(this); onClick() }
                isClickable = true; isFocusable = true
            }
            card.addView(V4.badge(c, badge, color, Ui.WHITE, 10f))
            card.addView(Ui.text(c, title, 19f, Ui.TEXT, true).apply { setPadding(0, Ui.dp(c, 10), 0, 0) })
            card.addView(Ui.text(c, sub, 12.5f, Ui.SUB).apply { setPadding(0, Ui.dp(c, 4), 0, 0) })
            card.addView(Ui.text(c, body, 13.5f, Ui.TEXT).apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
            col.addView(card)
        }
        columnCard("NEW", 0xFFFF7A45.toInt(), "迈进2027",
            "跨年倒计时 · 2027 重要日子 · 新年愿望清单", "每天实时更新的跨年倒计时，2027 年放假安排与节假日一览，还能写下自己的新年愿望。") {
            openList("column2027", "迈进2027")
        }
        columnCard("年度盘点", 0xFF7C3AED.toInt(), "回望 2026",
            "年度新闻盘点", "把 2026 年值得重读的头条按时间重新梳理，从当前聚合新闻缓存中选取。") {
            openList("review2026", "2026 年度新闻盘点")
        }
        columnCard("数据", 0xFF0F9D8A.toInt(), "2026 年度关键词",
            "从实时标题里统计", "从当日全部新闻标题中统计高频关键词，看看这一年大家都在关心什么。") {
            openList("keyword", "年度关键词")
        }
        refresher = { note("专栏列表已是最新") }
        bodyHost.addView(Ui.scroll(c, col))
    }

    private fun showReview() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 20)) }
        val intro = V4.card(c, 14)
        intro.addView(Ui.text(c, "2026 年度新闻盘点", 17f, Ui.TEXT, true))
        intro.addView(Ui.text(c, "按时间倒序重读这一年。当前展示来自聚合新闻缓存，联网刷新后会补充更多条目。", 12.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 6), 0, 0)
        })
        root.addView(intro)
        val box = Ui.vertical(c)
        root.addView(box)
        fun paint() {
            val oldY = Ui.findScrollView(bodyHost)?.scrollY ?: 0
            box.removeAllViews()
            val list = NewYear2027.review2026()
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "还没有缓存内容，请先回首页刷新。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(0, Ui.dp(c, 30), 0, 0)
                })
            } else list.forEach { box.addView(Ui.newsRow(c, it) { openEntry(it) }) }
            if (oldY > 0) Ui.restoreScroll(bodyHost, oldY)
        }
        paint()
        refresher = {
            NewsSources.all(true) { _, _ -> paint() }
        }
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun showKeywords() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 20)) }
        val box = Ui.vertical(c)
        root.addView(box)
        fun paint() {
            box.removeAllViews()
            val counts = NewYear2027.keywordCounts()
            if (counts.isEmpty()) {
                val card = V4.card(c, 16)
                card.addView(Ui.text(c, "还没有统计数据", 15f, Ui.TEXT, true))
                card.addView(Ui.text(c, "新闻缓存为空，请先回首页刷新新闻。", 12.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 6), 0, 0)
                })
                box.addView(card)
                return
            }
            val card = V4.card(c, 14)
            card.addView(Ui.text(c, "出现在今日新闻标题里的次数", 12f, Ui.SUB))
            counts.forEachIndexed { i, (w, n) ->
                val row = Ui.horizontal(c).apply {
                    setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 10))
                    isClickable = true; isFocusable = true
                    setOnClickListener { openList("keyword:$w", w) }
                }
                row.addView(Ui.text(c, "${i + 1}", 13f, Ui.MUTED, true).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 28), LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                row.addView(Ui.text(c, w, 15f, Ui.TEXT, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(Ui.text(c, "$n 次  ›", 12.5f, Ui.ACCENT))
                card.addView(row)
                if (i < counts.lastIndex) card.addView(Ui.divider(c))
            }
            box.addView(card)
        }
        paint()
        refresher = { NewsSources.all(true) { _, _ -> paint() } }
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun showKeywordList(word: String) {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 20)) }
        val box = Ui.vertical(c)
        root.addView(box)
        fun paint() {
            box.removeAllViews()
            val list = NewsSources.cached().filter { it.title.contains(word) || it.summary.contains(word) }.take(40)
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "缓存里暂时没有包含「$word」的条目。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(0, Ui.dp(c, 30), 0, 0)
                })
            } else list.forEach { box.addView(Ui.newsRow(c, it) { openEntry(it) }) }
        }
        paint()
        refresher = { NewsSources.all(true) { _, _ -> paint() } }
        bodyHost.addView(Ui.scroll(c, root))
    }

    // ---------- 通知设置 ----------

    private fun showNotifySettings() {
        val c = this
        refresher = { rebuildNotifySettings(); note("通知设置已刷新") }
        val granted = Notify.hasPermission(c)
        notifyPermCached = granted
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 20)) }
        root.addView(Ui.section(c, "通知"))
        val card = V4.card(c, 4)
        card.addView(V4.row(c, "通知权限", if (granted) "已开启 · 点此查看系统通知设置" else "未开启 · 点此申请", onClick = {
            if (Notify.hasPermission(this)) {
                note("通知权限已开启")
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Exception) { }
            } else {
                Notify.ensurePermission(this)
                note("已发起通知权限申请，请在系统弹窗里允许")
            }
        }))
        card.addView(Ui.divider(c))
        card.addView(V4.row(c, "新闻推送", if (Prefs.newsNotify()) "已开启（退到后台后推送）" else "关闭", onClick = {
            Prefs.setNewsNotify(!Prefs.newsNotify())
            if (Prefs.newsNotify()) Notify.ensurePermission(this)
            note(if (Prefs.newsNotify()) "新闻推送已开启" else "新闻推送已关闭")
            rebuildNotifySettings()
        }))
        card.addView(Ui.divider(c))
        card.addView(V4.row(c, "音频不中断", if (Prefs.audioKeepAlive()) "已开启" else "关闭", onClick = {
            Prefs.setAudioKeepAlive(!Prefs.audioKeepAlive())
            note(if (Prefs.audioKeepAlive()) "音频不中断已开启" else "音频不中断已关闭")
            rebuildNotifySettings()
        }))
        root.addView(card)
        root.addView(Ui.text(c, "提示：通知权限首次使用需要系统弹窗确认；未授权时仅站内通知生效。", 11.5f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), 0)
        })
        bodyHost.addView(Ui.scroll(c, root))
    }

    /** 4.0.13：通知设置页内重建时保留滚动位置，不再一出结果就跳回顶部。 */
    private fun rebuildNotifySettings() {
        val y = Ui.findScrollView(bodyHost)?.scrollY ?: 0
        bodyHost.removeAllViews()
        showNotifySettings()
        if (y > 0) Ui.restoreScroll(bodyHost, y)
    }

    private fun showNotifySettingsFrame() {
        // 重新构建通知设置主体（顶栏保留）
        rebuildNotifySettings()
    }

    // ---------- 简易条目页 ----------

    private fun showSimpleEntries(list: List<Entry>, onClick: (Entry) -> Unit) {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 18)) }
        if (list.isEmpty()) {
            root.addView(Ui.text(c, "暂无条目", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(0, Ui.dp(c, 30), 0, 0)
            })
        } else list.forEach { e -> root.addView(Ui.newsRow(c, e) { onClick(it) }) }
        refresher = {
            val oldY = Ui.findScrollView(bodyHost)?.scrollY ?: 0
            bodyHost.removeAllViews()
            showSimpleEntries(list, onClick)
            if (oldY > 0) Ui.restoreScroll(bodyHost, oldY)
            note("列表已刷新")
        }
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun showVirtualList() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 18)) }
        val box = Ui.vertical(c)
        box.addView(Ui.loadingRow(c, "正在加载…"))
        root.addView(box)
        bodyHost.addView(Ui.scroll(c, root))
        refresher = {
            NoteBar.show(this, "正在刷新专栏内容…")
            NewsSources.virtual(c) { list, _ ->
                val oldY = Ui.findScrollView(bodyHost)?.scrollY ?: 0
                box.removeAllViews()
                list.forEach { box.addView(Ui.newsRow(c, it) { openEntry(it) }) }
                if (oldY > 0) Ui.restoreScroll(bodyHost, oldY)
                NoteBar.show(this, if (list.isEmpty()) "没有获取到新内容" else "已刷新 ${list.size} 条")
            }
        }
        refresher?.invoke()
    }

    private fun showVideoList() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        val noteView = Ui.text(c, "正在获取公开视频源…", 11.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 6))
        }
        val box = Ui.vertical(c)
        root.addView(noteView)
        root.addView(box)
        fun paint(list: List<Entry>, msg: String) {
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "暂时没有获取到公开视频源，请检查网络后刷新。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 16), Ui.dp(c, 28), Ui.dp(c, 16), Ui.dp(c, 28))
                })
            }
            list.take(24).forEach { e ->
                box.addView(Ui.newsRow(c, e) {
                    if (!it.link.startsWith("http")) { note("该条目没有可用的视频源"); return@newsRow }
                    note("正在获取视频源…")
                    val handle = ProgressCard.show(this, "正在获取视频源…", listOf("正在解析：${it.title}"))
                    VideoSources.resolve(it.link) { media ->
                        handle.dismiss()
                        if (media.isNullOrBlank()) {
                            note("当前视频没有站内视频源，需要前往第三方应用打开")
                            ThirdPartyVideo.confirmOpen(this, it.link)
                            return@resolve
                        }
                        val i = Intent(this, PlayerActivity::class.java)
                        i.putExtra("url", media)
                        i.putExtra("name", it.title)
                        i.putExtra("link", it.link)
                        i.putExtra("stream", "video")
                        try { startActivity(i) } catch (t: Throwable) { note("播放器打不开：" + (t.message ?: "未知错误")) }
                    }
                })
            }
            noteView.text = msg + if (list.isNotEmpty()) " · 共 ${list.size} 条" else ""
        }
        fun load(force: Boolean) {
            val old = VideoSources.entries()
            if (old.isNotEmpty()) paint(old, "本地缓存 · " + VideoSources.cacheAgeText())
            VideoSources.pull(force) { list, msg -> paint(list, msg) }
        }
        refresher = { load(true) }
        load(false)
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun showReadHistory() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        val box = Ui.vertical(c)
        val clearHolder = Ui.vertical(c)
        root.addView(box)
        root.addView(clearHolder)
        fun paint() {
            val list = ReadHistory.list()
            box.removeAllViews(); clearHolder.removeAllViews()
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "还没有阅读记录。\n点开任意文章详情后，会在这里留痕。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 20), Ui.dp(c, 40), Ui.dp(c, 20), Ui.dp(c, 40))
                })
            } else {
                list.forEach { item ->
                    box.addView(Ui.newsRow(c, item.toEntry()) { openEntry(it) })
                }
                clearHolder.addView(V4.outlineButton(c, "清空全部阅读记录", {
                    ChoiceCard.show(this, SelfCheck.LEVEL_YELLOW, "清空阅读历史",
                        listOf("将删除本机全部 ${list.size} 条阅读记录，收藏不受影响。"),
                        listOf("清空" to {
                            ReadHistory.clear()
                            paint()
                            note("阅读历史已清空")
                        }, "取消" to { }))
                }).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
                    ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), 0) }
                })
            }
        }
        refresher = {
            NoteBar.show(this, "正在刷新阅读历史…")
            paint()
        }
        paint()
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun showHot() {
        val c = this
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        val noteView = Ui.text(c, "正在聚合今日热榜…", 11.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
        }
        val box = Ui.vertical(c)
        root.addView(noteView)
        root.addView(box)
        fun paint() {
            val list = NewsSources.hot(20)
            box.removeAllViews()
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "暂时排不出热榜。\n连网抓取新闻后，多家媒体共同报道的新闻会自动上榜。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 20), Ui.dp(c, 36), Ui.dp(c, 20), Ui.dp(c, 36))
                })
                noteView.text = "暂无数据"
            } else {
                list.forEach { e -> box.addView(Ui.newsRow(c, e) { openEntry(it) }) }
                noteView.text = "热度 = 报道同一事件的不同媒体数量 · 共 ${list.size} 条"
            }
        }
        fun fetch(force: Boolean) {
            NewsSources.all(force) { _, _ -> paint() }
        }
        refresher = { fetch(true) }
        paint()
        if (NewsSources.cached().isEmpty()) fetch(false)
        bodyHost.addView(Ui.scroll(c, root))
    }

    private fun openEntry(e: Entry) {
        val i = Intent(this, DetailActivity::class.java)
        Entry.putInto(i, e)
        startActivity(i)
    }

    // ---------- Host ----------

    override fun ctx(): Context = this
    override fun openList(kind: String, title: String) {
        val i = Intent(this, ListActivity::class.java)
        i.putExtra("kind", kind); i.putExtra("title", title)
        startActivity(i)
    }
    override fun openDetail(e: Entry) { openEntry(e) }
    override fun note(msg: String) { if (msg.isNotBlank()) Dialogs.toast(this, msg) }
    override fun openLogin() { startActivity(Intent(this, AccountActivity::class.java)) }
    override fun openAccount() { startActivity(Intent(this, AccountActivity::class.java)) }
    override fun switchTab(id: String) {
        val item = HomeTabs.item(id) ?: return
        val cat = item.cat ?: return
        openList("cat:" + cat, item.label)
    }

    override fun openTest() {
        Dialogs.password(this) { startActivity(Intent(this, TestModeActivity::class.java)) }
    }
    override fun toggleNight() { Theme.toggle(this) }
    override fun openNotifications() { openList("notifications", "通知") }
    override fun refreshPage() {
        if (kind in listOf("settings", "more", "notifications", "favorite", "message")) showStatic(kind)
    }
}