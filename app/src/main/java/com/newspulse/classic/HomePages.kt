package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate

/**
 * 所有主壳页面的 View 构建器（4.0 版式）。
 * 全部程序化搭 View，不新增布局 XML、不新增依赖；统一使用 Ui 色板与 V4 组件。
 */
object HomePages {

    const val KIND_DOMESTIC = "domestic"
    const val KIND_WORLD = "world"
    const val KIND_VIRTUAL = "virtual"
    const val KIND_VIDEO = "video"
    const val KIND_LIVE = "live"
    const val KIND_TIP = "tip"

    interface Host {
        fun ctx(): Context
        fun openList(kind: String, title: String)
        fun openDetail(e: Entry)
        fun note(msg: String)
        fun openLogin()
        fun openAccount()
        fun openTest()
        fun toggleNight()
        fun openNotifications()
        /** 首页栏之间直接跳转；列表页里没用，默认空实现。 */
        fun switchTab(id: String) { }
        /** 原地重建当前页并保留滚动位置；默认不处理。 */
        fun refreshPage() { }
    }

    fun interface Refresher {
        fun reload(onDone: () -> Unit)
    }

    fun attach(view: View, r: Refresher): View {
        view.tag = r
        return view
    }

    fun refresher(view: View): Refresher? = view.tag as? Refresher

    fun static(view: View): View = attach(view, Refresher { onDone -> onDone() })

    private val main = Handler(Looper.getMainLooper())

    fun titleFor(kind: String): String = when {
        kind.startsWith("cat:") -> kind.removePrefix("cat:")
        else -> when (kind) {
        KIND_DOMESTIC -> "国内新闻"
        KIND_WORLD -> "国外新闻"
        KIND_VIRTUAL -> "虚拟"
        KIND_VIDEO -> "历史节目"
        KIND_LIVE -> "正在直播"
        KIND_TIP -> "爆料"
        "latest" -> "最新"
        "breaking" -> "突发"
        else -> "完整列表"
        }
    }

    // ---------- 通用积木 ----------

    private fun loading(c: Context): TextView = Ui.loadingRow(c, "正在加载…")

    private fun fillEntries(
        c: Context, box: LinearLayout, list: List<Entry>, h: Host, emptyText: String
    ) {
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(Ui.text(c, emptyText, 12.5f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 14))
            })
        } else {
            list.forEach { e -> box.addView(Ui.newsRow(c, e) { h.openDetail(it) }) }
        }
    }

    private fun cardRow(
        c: Context, symbol: String, color: Int, title: String, sub: String,
        rightText: String = "", rightColor: Int = Ui.SUB, onClick: (() -> Unit)? = null
    ): LinearLayout = Ui.horizontal(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 5), Ui.dp(c, 12), Ui.dp(c, 5)) }
        background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
        setPadding(Ui.dp(c, 14), Ui.dp(c, 13), Ui.dp(c, 14), Ui.dp(c, 13))
        minimumHeight = Ui.dp(c, 64)
        addView(V4.iconBox(c, symbol, color, 42).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 42), Ui.dp(c, 42)).apply {
                setMargins(0, 0, Ui.dp(c, 12), 0)
            }
        })
        val col = Ui.vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(Ui.text(c, title, 16f, if (onClick != null) Ui.TEXT else Ui.MUTED, true))
        if (sub.isNotBlank()) {
            col.addView(Ui.text(c, sub, 11.5f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 3), 0, 0)
            })
        }
        addView(col)
        if (rightText.isNotBlank()) {
            addView(Ui.text(c, rightText, 12f, rightColor, true).apply {
                setPadding(Ui.dp(c, 8), 0, 0, 0)
            })
        }
        if (onClick != null) {
            setOnClickListener { Motion.pop(this); onClick() }
            isClickable = true; isFocusable = true
            A11y.tag(this, title + if (sub.isNotBlank()) "，$sub" else "" + "，双击进入")
        }
    }

    private fun openPlayer(h: Host, ch: LiveSources.Channel) {
        val c = h.ctx()
        val canLive = NetEnv.current.canPlay && ch.enabled && ch.lanUrl.isNotBlank()
        val audio = ch.kind == LiveSources.Kind.AUDIO
        if (!canLive) {
            // 4.0.16：不再自动回退 demo:// 本地演示，连不上内网就明确提示
            val act = c as? Activity
            if (act != null) ChoiceCard.show(act, SelfCheck.LEVEL_YELLOW, "当前无法播放内网直播",
                listOf("内网直播需要连接内网或在线服务。", "当前网络：${NetEnv.current.label} · ${NetEnv.current.blockReason}", "本地浏览、收藏与设置不受影响。"),
                listOf("知道了" to { }))
            else h.note("当前无法播放内网直播，请先连接内网")
            return
        }
        val i = Intent(c, PlayerActivity::class.java)
        i.putExtra("url", ch.lanUrl)
        i.putExtra("audio", audio)
        i.putExtra("name", ch.name)
        i.putExtra("channel_id", ch.id)
        i.putExtra("ui_mode", "normal")
        c.startActivity(i)
    }

    /** 解析视频页里的 mp4 后进播放器；解析不到就明确说，不假装能播。 */
    private fun playVideoEntry(h: Host, e: Entry) {
        val c = h.ctx()
        if (!e.link.startsWith("http")) {
            h.note("该条目没有可用的视频源")
            return
        }
        val act = c as? Activity
        val handle = if (act != null && !act.isFinishing)
            ProgressCard.show(act, "正在获取视频源…", listOf("正在解析：${e.title}"))
        else null
        h.note("正在获取视频源…")
        VideoSources.resolve(e.link) { media ->
            handle?.dismiss()
            if (media.isNullOrBlank()) {
                h.note("当前视频没有站内视频源，需要前往第三方应用打开")
                if (act != null && !act.isFinishing) ThirdPartyVideo.confirmOpen(act, e.link)
                return@resolve
            }
            val i = Intent(c, PlayerActivity::class.java)
            i.putExtra("url", media)
            i.putExtra("name", e.title)
            i.putExtra("link", e.link)
            i.putExtra("stream", "video")
            try { c.startActivity(i) } catch (t: Throwable) {
                h.note("播放器打不开：" + (t.message ?: "未知错误"))
            }
        }
    }

    private fun playDemo(h: Host, audio: Boolean, name: String) {
        val i = Intent(h.ctx(), PlayerActivity::class.java)
        i.putExtra("url", if (audio) "demo://audio" else "demo://video")
        i.putExtra("audio", audio)
        i.putExtra("name", name)
        i.putExtra("channel_id", "")
        i.putExtra("ui_mode", "normal")
        h.ctx().startActivity(i)
    }

    // ---------- 首页 · 精选 ----------

    fun featured(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }

        val carouselBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(loading(c))
        }
        root.addView(carouselBox)

        val ticker = TickerWidget(c) { h.openDetail(it) }
        ticker.view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 2)) }
        root.addView(ticker.view)

        val brkBox = Ui.vertical(c)
        val latestBox = Ui.vertical(c)
        val domBox = Ui.vertical(c)
        val worldBox = Ui.vertical(c)

        root.addView(Ui.sectionMore(c, "突发", "全部") { h.openList("breaking", "突发") })
        brkBox.addView(loading(c)); root.addView(brkBox)
        root.addView(Ui.sectionMore(c, "最新", "查看更多") { h.openList("latest", "最新") })
        latestBox.addView(loading(c)); root.addView(latestBox)
        root.addView(Ui.sectionMore(c, "国内新闻", "查看更多") { h.openList(KIND_DOMESTIC, "国内新闻") })
        domBox.addView(loading(c)); root.addView(domBox)
        root.addView(Ui.sectionMore(c, "国外新闻", "查看更多") { h.openList(KIND_WORLD, "国外新闻") })
        worldBox.addView(loading(c)); root.addView(worldBox)

        // 专栏入口：迈向2027 + 2026 年度盘点
        root.addView(Ui.sectionMore(c, "专栏", "全部") { h.openList("columns", "专栏") })
        val cols = Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 2), Ui.dp(c, 12), Ui.dp(c, 4))
        }
        fun colCard(title: String, sub: String, badgeText: String, badgeColor: Int, onClick: () -> Unit): LinearLayout =
            Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 206), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, Ui.dp(c, 10), 0)
                }
                background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
                setPadding(Ui.dp(c, 14), Ui.dp(c, 13), Ui.dp(c, 14), Ui.dp(c, 13))
                addView(V4.badge(c, badgeText, badgeColor, Ui.WHITE, 9.5f))
                addView(Ui.text(c, title, 17f, Ui.TEXT, true).apply {
                    setPadding(0, Ui.dp(c, 10), 0, 0)
                })
                addView(Ui.text(c, sub, 11.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 5), 0, 0)
                })
                isClickable = true; isFocusable = true
                setOnClickListener { Motion.pop(this); onClick() }
            }
        cols.addView(colCard("迈进2027", "倒计时 · 节假日 · 新年愿望清单", "NEW", 0xFFFF7A45.toInt()) {
            h.openList("column2027", "迈进2027")
        })
        cols.addView(colCard("回望2026", "年度新闻盘点 · 重读这一年", "专栏", 0xFF7C3AED.toInt()) {
            h.openList("review2026", "2026 年度新闻盘点")
        })
        cols.addView(colCard("年度关键词", "数据里的 2026 年", "数据", 0xFF0F9D8A.toInt()) {
            h.openList("keyword", "年度关键词")
        })
        val colScroll = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(cols)
        }
        root.addView(colScroll)

        val foot = Ui.text(c, AppVer.LINE + " · 公开 RSS 多源聚合", 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 14), 0, 0)
        }
        root.addView(foot)

        var lastCarousel = ""
        var lastTicker = ""
        var first = true

        fun apply(list: List<Entry>, note: String) {
            val dom = list.filter { it.region == "domestic" && it.source != "拾闻演示源" && it.source != "拾闻" }
            val world = list.filter { it.region == "world" && it.source != "拾闻演示源" && it.source != "拾闻" }
            val latest = list.filter { !it.breaking }
            val brk = list.filter { it.breaking }

            val hero = list.filter { it.imageUrl.isNotBlank() }.take(3).ifEmpty { list.take(3) }
            val heroIds = hero.joinToString(",") { it.id }
            if (heroIds != lastCarousel) {
                lastCarousel = heroIds
                carouselBox.removeAllViews()
                carouselBox.addView(Ui.carousel(c, hero) { h.openDetail(it) })
            }
            val tickItems = (brk + latest).distinctBy { it.id }.take(5)
            val tickIds = tickItems.joinToString(",") { it.id }
            if (tickIds != lastTicker) {
                lastTicker = tickIds
                ticker.submit(tickItems)
            }
            fillEntries(c, brkBox, brk.take(3), h, "当前没有突发，下面先看最新新闻。")
            fillEntries(c, latestBox, NewsSources.diverseLatest(list, 8), h, "暂时没有最新新闻，下拉刷新试试。")
            fillEntries(c, domBox, dom.take(4), h, "暂无国内条目，下拉刷新试试。")
            fillEntries(c, worldBox, world.take(4), h, "暂无国外条目，下拉刷新试试。")
            if (first) {
                first = false
                Ui.stagger(brkBox, 55L); Ui.stagger(latestBox, 45L)
            }
            foot.text = AppVer.LINE + " · " + (note.ifBlank { "公开 RSS 多源聚合" })
        }

        val cached = NewsSources.cached()
        if (cached.isNotEmpty()) apply(cached, "本地缓存")

        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.all(force = true) { list, note ->
                apply(list, note)
                BodyCache.prefetch(list, 6)
                onDone()
            }
        }
        reload {}
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(onDone) })
    }

    // ---------- 首页 · 新闻分类栏目 ----------

    /**
     * 通用分类栏目页：科技 / 财经 / 体育 / 国际……按 Entry.category 过滤，
     * 只展示真实抓取到的条目，不编造；分类没内容时明确说明。
     */
    fun category(h: Host, tab: HomeTabs.Item): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }

        val head = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 6))
        }
        val titleRow = Ui.horizontal(c)
        titleRow.addView(Ui.text(c, tab.label, 24f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(Ui.text(c, "查看全部 ›", 12.5f, Ui.BRAND_TEXT, true).apply {
            setPadding(Ui.dp(c, 10), Ui.dp(c, 6), 0, Ui.dp(c, 6))
            isClickable = true; isFocusable = true
            contentDescription = "查看全部 " + tab.label
            setOnClickListener {
                h.openList("cat:" + (tab.cat ?: tab.label), tab.label)
            }
        })
        head.addView(titleRow)
        val count = Ui.text(c, tab.desc, 11.5f, Ui.SUB)
        head.addView(count)
        root.addView(head)

        val listBox = Ui.vertical(c)
        listBox.addView(loading(c))
        root.addView(listBox)

        val more = V4.outlineButton(c, "查看全部「${tab.label}」", {
            h.openList("cat:" + (tab.cat ?: tab.label), tab.label)
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 2)) }
        }
        root.addView(more)

        val cat = tab.cat
        fun apply(list: List<Entry>, note: String) {
            val sel = if (cat == null) list else list.filter { it.category == cat }
            fillEntries(c, listBox, sel.take(20), h,
                "「${tab.label}」暂时没有新内容，下拉刷新试试。")
            count.text = "${tab.desc} · ${sel.size} 条" + if (note.isNotBlank()) " · $note" else ""
        }

        val cached = NewsSources.cached()
        if (cached.isNotEmpty()) apply(cached, "本地缓存")

        // 打开栏目先用缓存/内存结果，别每次切栏都重抓 27 个源；下拉时才强制刷新
        val load: ((Boolean, () -> Unit) -> Unit) = { force, onDone ->
            NewsSources.all(force = force) { list, note ->
                apply(list, note)
                onDone()
            }
        }
        load(false) {}
        return attach(Ui.scroll(c, root), Refresher { onDone -> load(true, onDone) })
    }

    // ---------- 首页 · 虚拟 ----------

    fun virtual(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        val srcBox = Ui.vertical(c)
        root.addView(Ui.section(c, "富士开发平台 / 静听年华"))
        root.addView(srcBox)
        root.addView(Ui.sectionMore(c, "全部条目", "查看更多") { h.openList(KIND_VIRTUAL, "虚拟") })
        val rows = Ui.vertical(c)
        rows.addView(loading(c))
        root.addView(rows)

        fun paintSources() {
            srcBox.removeAllViews()
            HubSources.sources(c).forEach { s ->
                srcBox.addView(cardRow(c, "↗", Ui.ACCENT, s.name, s.note,
                    if (s.url.isBlank()) "未连接" else "打开", if (s.url.isBlank()) Ui.WARN else Ui.ACCENT
                ) {
                    if (s.url.isBlank()) h.note(s.note.ifBlank { "该源当前不可达" })
                    else try {
                        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url)))
                    } catch (_: Exception) { h.note("没有可打开网页的应用") }
                })
            }
        }
        paintSources()

        var lastIds = ""
        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.virtual(c) { list, _ ->
                val ids = list.joinToString(",") { it.id }
                if (ids != lastIds) {
                    lastIds = ids
                    fillEntries(c, rows, list, h, "虚拟栏暂时没有内容")
                    Ui.stagger(rows, 50L)
                }
                paintSources()
                onDone()
            }
        }
        reload {}
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(onDone) })
    }

    // ---------- 首页 · 视频 ----------

    fun video(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }

        root.addView(Ui.section(c, "视频直播"))
        val liveBox = Ui.vertical(c)
        root.addView(liveBox)

        root.addView(Ui.section(c, "往期节目"))
        val chipBox = Ui.vertical(c)
        root.addView(chipBox)
        val pastNote = Ui.text(c, "正在获取公开视频源…", 11f, Ui.MUTED)
        pastNote.setPadding(Ui.dp(c, 16), Ui.dp(c, 2), Ui.dp(c, 16), Ui.dp(c, 4))
        root.addView(pastNote)
        val pastBox = Ui.vertical(c)
        root.addView(pastBox)

        var picked = "全部"

        fun catOf(e: Entry): String {
            val g = try { NewsSources.classify(e.title, "综合") } catch (_: Throwable) { "综合" }
            return if (g.isBlank() || g == "综合" || g == "视频") "其他" else g
        }

        fun paintPast(list: List<Entry>) {
            pastBox.removeAllViews()
            val sel = if (picked == "全部") list else list.filter { catOf(it) == picked }
            if (sel.isEmpty()) {
                pastBox.addView(Ui.text(c,
                    if (list.isEmpty()) "往期节目暂时没有抓到，下拉或点「刷新」再试。"
                    else "「$picked」暂时没有视频，换个分类看看。",
                    12.5f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18))
                })
            }
            sel.take(20).forEach { e ->
                val tag = catOf(e)
                pastBox.addView(cardRow(c, "▶", Ui.PURPLE, e.title,
                    "视频回顾 · " + e.source + " · " + tag +
                        (if (e.date.isNotBlank() && e.date != "—") " · ${e.date}" else ""),
                    "播放", Ui.ACCENT
                ) { playVideoEntry(h, e) })
            }
        }

        fun paintChips(list: List<Entry>) {
            chipBox.removeAllViews()
            val order = listOf("全部", "时政", "社会", "经济", "科技", "文化", "体育", "国际", "军事", "健康", "教育", "汽车", "其他")
            val has = list.map { catOf(it) }.toSet()
            val shown = order.filter { it == "全部" || it == "其他" || it in has }
            val row = Ui.horizontal(c).apply {
                setPadding(Ui.dp(c, 12), Ui.dp(c, 2), Ui.dp(c, 12), Ui.dp(c, 4))
            }
            shown.forEach { cat ->
                row.addView(V4.chip(c, cat, cat == picked) {
                    picked = cat
                    paintChips(list)
                    paintPast(list)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, Ui.dp(c, 8), 0) }
                })
            }
            chipBox.addView(android.widget.HorizontalScrollView(c).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }

        fun paint() {
            try {
                liveBox.removeAllViews()
                // 视频页只放视频流，广播频道归「广播」页，别混在一起
                val channels = LiveSources.all().filter {
                    it.enabled && it.name != "暂未接入" && it.kind != LiveSources.Kind.AUDIO
                }
                if (channels.isEmpty()) {
                    liveBox.addView(Ui.text(c, "暂时没有视频直播源，可在测试模式 · 直播源配置里添加。",
                        12.5f, Ui.SUB, false, Gravity.CENTER).apply {
                        setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16))
                    })
                }
                channels.forEach { ch ->
                    val canLive = NetEnv.current.canPlay && ch.lanUrl.isNotBlank()
                    val sub = when {
                        ch.lanUrl.contains("auto") -> "视频直播 · HLS 高清测试"
                        ch.lanUrl.contains("daobo") -> "视频直播 · 多路高清"
                        else -> "视频直播 · 自定义源"
                    }
                    liveBox.addView(cardRow(c, "▣", 0xFF22D3EE.toInt(), ch.name, sub,
                        rightText = when { !canLive -> "需连接内网"; else -> "ON AIR" },
                        rightColor = if (canLive) Ui.DANGER else Ui.SUB
                    ) { openPlayer(h, ch) })
                }
                val real = VideoSources.entries()
                paintChips(real)
                paintPast(real)
                pastNote.text = "来源：中新网公开视频 RSS · " + VideoSources.cacheAgeText() + " · 点分类可筛选"
            } catch (t: Throwable) {
                DebugLog.e("VIDEO", "视频页构建失败", t)
                pastBox.removeAllViews()
                pastBox.addView(Ui.text(c, "视频页加载出错：" + (t.message ?: t.javaClass.simpleName),
                    12.5f, Ui.DANGER, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18))
                })
            }
        }
        NetEnv.detect(c) { paint() }
        paint()
        VideoSources.pull(false) { _, _ -> paint() }
        return attach(Ui.scroll(c, root), Refresher { onDone ->
            VideoSources.pull(true) { _, _ ->
                NetEnv.detect(c) { paint(); onDone() }
            }
        })
    }

    // ---------- 首页 · 广播（仅音频流） ----------

    fun audio(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        root.addView(Ui.section(c, "广播频道"))
        val box = Ui.vertical(c)
        root.addView(box)
        val note = Ui.text(c, "", 11.5f, Ui.SUB, false, Gravity.CENTER)
        fun paint() {
            box.removeAllViews()
            val list = LiveSources.all().filter { it.enabled && it.name != "暂未接入" && it.kind == LiveSources.Kind.AUDIO }
            if (list.isEmpty()) {
                box.addView(Ui.text(c, "暂时没有可用的广播频道，可在测试模式 · 直播源配置中添加。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(Ui.dp(c, 16), Ui.dp(c, 20), Ui.dp(c, 16), Ui.dp(c, 20))
                })
            }
            list.forEach { ch ->
                val canLive = NetEnv.current.canPlay && ch.lanUrl.isNotBlank()
                box.addView(cardRow(c, "♫", Ui.ACCENT, ch.name, "广播流 · 内网优先",
                    rightText = if (canLive) "直播中" else "需连接内网",
                    rightColor = if (canLive) Ui.DANGER else Ui.SUB
                ) { openPlayer(h, ch) })
            }
            note.text = if (NetEnv.current.canPlay) "广播流可用 · 点击频道进入音频播放器"
            else "当前无法连接内网广播，请连接内网后再试"
        }
        root.addView(note.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 4)) }
        })
        root.addView(V4.primaryButton(c, "刷新广播状态", { NetEnv.detect(c) { paint() } }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 4)) }
        })
        NetEnv.detect(c) { paint() }
        paint()
        return attach(Ui.scroll(c, root), Refresher { onDone -> NetEnv.detect(c) { paint(); onDone() } })
    }

    // ---------- 直播 ----------

    fun liveChannels(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 22)) }
        val audioBox = Ui.vertical(c)
        val videoBox = Ui.vertical(c)
        val note = Ui.text(c, "", 11.5f, Ui.SUB, false, Gravity.CENTER)

        fun paint() {
            audioBox.removeAllViews(); videoBox.removeAllViews()
            val env = NetEnv.current
            val all = LiveSources.all().filter { it.enabled && it.name != "暂未接入" }
            all.forEach { ch ->
                val audio = ch.kind == LiveSources.Kind.AUDIO
                val sub = if (audio) "广播流 · 内网优先" else when {
                    ch.lanUrl.contains("auto") -> "视频直播 · HLS 高清测试"
                    ch.lanUrl.contains("daobo") -> "视频直播 · 多路高清"
                    else -> "视频直播 · 自定义源"
                }
                val row = cardRow(c, if (audio) "♫" else "▣",
                    if (audio) Ui.ACCENT else 0xFF22D3EE.toInt(),
                    ch.name, sub,
                    rightText = if (env.canPlay) (if (audio) "直播中" else "测试") else "需连接内网",
                    rightColor = if (env.canPlay) Ui.DANGER else Ui.SUB
                ) { openPlayer(h, ch) }
                row.setOnLongClickListener {
                    val i = Intent(c, LiveDetailActivity::class.java)
                    i.putExtra("channel_id", ch.id)
                    c.startActivity(i)
                    true
                }
                if (audio) audioBox.addView(row) else videoBox.addView(row)
            }
            note.text = if (env.canPlay)
                "网络情况：${env.label} · 连接方式 ${env.connectLabel} · 可播放内网直播源"
            else
                "网络情况：${env.label} · ${env.blockReason} · 连接内网后可播放直播"
        }

        val audioN = LiveSources.all().count { it.enabled && it.name != "暂未接入" && it.kind == LiveSources.Kind.AUDIO }
        val videoN = LiveSources.all().count { it.enabled && it.name != "暂未接入" && it.kind == LiveSources.Kind.VIDEO }
        root.addView(Ui.section(c, "广播流 · $audioN"))
        root.addView(audioBox)
        root.addView(Ui.section(c, "视频流 · $videoN"))
        root.addView(videoBox)
        root.addView(note.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 4)) }
        })
        root.addView(V4.primaryButton(c, "刷新直播状态（重判网络与是否开播）", {
            NetEnv.detect(c) { paint() }
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 4)) }
        })
        NetEnv.detect(c) { paint() }
        paint()
        return attach(Ui.scroll(c, root), Refresher { onDone -> NetEnv.detect(c) { paint(); onDone() } })
    }

    // ---------- 爆料 ----------

    private fun tipDrafts(): MutableList<String> {
        val raw = Prefs.raw("v4_tip_drafts")
        return if (raw.isBlank()) mutableListOf() else raw.split("\n").filter { it.isNotBlank() }.toMutableList()
    }

    private fun saveTipDrafts(list: List<String>) = Prefs.putRaw("v4_tip_drafts", list.joinToString("\n"))

    fun simpleList(h: Host, kind: String): View {
        val c = h.ctx()
        if (kind == KIND_TIP) return tipPage(h)
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        root.addView(Ui.section(c, titleFor(kind)))
        val rows = Ui.vertical(c)
        rows.addView(loading(c))
        root.addView(rows)
        val list = if (kind == KIND_LIVE) NewsSources.live() else NewsSources.tip()
        fillEntries(c, rows, list, h, "暂无内容")
        return static(Ui.scroll(c, root))
    }

    private fun tipPage(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 18)) }
        var tab = "latest"
        val tabs = Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 8))
        }
        val content = Ui.vertical(c)
        fun repaint() {
            tabs.removeAllViews()
            listOf("latest" to "最新爆料", "mine" to "我的爆料").forEachIndexed { i, (id, label) ->
                tabs.addView(V4.chip(c, label, tab == id) {
                    tab = id
                    repaint()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 36)
                    ).apply { setMargins(0, 0, if (i == 0) Ui.dp(c, 8) else 0, 0) }
                })
            }
            content.removeAllViews()
            if (tab == "latest") {
                val card = V4.card(c, 14)
                card.addView(Ui.text(c, "最新爆料 1", 16f, Ui.TEXT, true))
                card.addView(Ui.text(c, "拾闻爆料  ·  12-18 09:20", 11.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 5), 0, 0)
                })
                card.addView(Ui.text(c, "拾闻爆料箱上线：欢迎写下你身边的新鲜事，支持匿名提交与本地草稿。提交内容仅保存在本机，不收集手机号、位置与通讯录。", 13.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 9), 0, 0)
                })
                content.addView(card)
                val card2 = V4.card(c, 14)
                card2.addView(Ui.text(c, "最新爆料 2", 16f, Ui.TEXT, true))
                card2.addView(Ui.text(c, "拾闻爆料  ·  12-17 20:15", 11.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 5), 0, 0)
                })
                card2.addView(Ui.text(c, "寒潮天气持续，提醒大家注意保暖；欢迎分享你所在城市的雪景与暖心事。", 13.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 9), 0, 0)
                })
                content.addView(card2)
            } else {
                val drafts = tipDrafts()
                if (drafts.isEmpty()) {
                    val card = V4.card(c, 14)
                    card.addView(Ui.text(c, "还没有爆料", 16f, Ui.TEXT, true))
                    card.addView(Ui.text(c, "点下面的「我要爆料」写下第一条，草稿只保存在本机。", 12.5f, Ui.SUB).apply {
                        setPadding(0, Ui.dp(c, 6), 0, 0)
                    })
                    content.addView(card)
                } else {
                    drafts.reversed().forEachIndexed { idx, line ->
                        val p = line.split("|", limit = 2)
                        val card = V4.card(c, 14)
                        card.addView(Ui.text(c, "我的爆料 ${drafts.size - idx}", 15.5f, Ui.TEXT, true))
                        card.addView(Ui.text(c, "本地草稿  ·  ${p.getOrNull(0).orEmpty()}", 11.5f, Ui.SUB).apply {
                            setPadding(0, Ui.dp(c, 4), 0, 0)
                        })
                        card.addView(Ui.text(c, p.getOrNull(1).orEmpty(), 13.5f, Ui.TEXT).apply {
                            setPadding(0, Ui.dp(c, 8), 0, 0)
                        })
                        card.addView(Ui.text(c, "删除这条草稿", 12f, Ui.DANGER).apply {
                            setPadding(0, Ui.dp(c, 10), 0, 0)
                            isClickable = true; isFocusable = true
                            setOnClickListener {
                                val l = tipDrafts().toMutableList()
                                l.remove(line)
                                saveTipDrafts(l)
                                repaint()
                            }
                        })
                        content.addView(card)
                    }
                }
            }
        }
        root.addView(tabs)
        root.addView(content)
        root.addView(V4.primaryButton(c, "✎ 我要爆料", {
            Dialogs.input(c, "我要爆料", "写下你身边的新鲜事（仅保存为本机草稿）", "") { v ->
                if (v.isNotBlank()) {
                    val l = tipDrafts().toMutableList()
                    val t = android.text.format.DateFormat.format("MM-dd HH:mm", System.currentTimeMillis()).toString()
                    l.add(t + "|" + v.trim().take(300))
                    saveTipDrafts(l)
                    tab = "mine"
                    repaint()
                    h.note("已保存到本地草稿箱")
                }
            }
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 48)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), 0) }
        })
        repaint()
        return Ui.scroll(c, root)
    }

    // ---------- 我的 ----------

    private fun mineGroup(c: Context, vararg rows: LinearLayout): LinearLayout {
        val card = V4.card(c, 4)
        rows.forEachIndexed { i, r ->
            card.addView(r)
            if (i < rows.size - 1) card.addView(Ui.divider(c))
        }
        return card
    }

    fun mine(h: Host): View {
        val c = h.ctx()
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 22))
        }
        page.addView(Ui.text(c, "我的", 24f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6))
        })

        // 我的账户卡：头像与账户页、抽屉共用同一套（自定义优先，否则默认 4 款动漫头像）
        val acc = V4.card(c, 14)
        acc.addView(Ui.horizontal(c).apply {
            addView(Ui.avatarView(c, 48, Prefs.avatarPreset()).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)).apply {
                    setMargins(0, 0, Ui.dp(c, 12), 0)
                }
                contentDescription = "头像"
            })
            val col = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.text(c, if (Account.isLoggedIn()) Account.displayName() else "本地用户", 17f, Ui.TEXT, true))
                addView(Ui.text(c, if (Account.isLoggedIn()) Prefs.signature() else "未登录 · 点击右侧登录或注册", 11.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 3), 0, 0)
                })
            }
            addView(col)
            addView(Ui.text(c, if (Account.isLoggedIn()) "账户" else "登录 / 注册", 12.5f, Ui.ACCENT, true).apply {
                background = Ui.shape(c, 0x00000000, Ui.STROKE, 10, 1)
                setPadding(Ui.dp(c, 10), Ui.dp(c, 7), Ui.dp(c, 10), Ui.dp(c, 7))
                isClickable = true; isFocusable = true
                setOnClickListener { h.openAccount() }
            })
        })
        acc.setOnClickListener { h.openAccount() }
        page.addView(acc)

        page.addView(Ui.section(c, "账户信息"))
        page.addView(mineGroup(c,
            V4.row(c, "账户信息", "头像与个性签名", onClick = { h.openAccount() }),
            V4.row(c, "我的收藏", "${RssHub.favorites().size} 条收藏", rightText = "${RssHub.favorites().size} 条", onClick = { h.openList("favorite", "我的收藏") }),
            V4.row(c, "阅读历史", "${ReadHistory.list().size} 条记录", rightText = "查看", onClick = { h.openList("readHistory", "阅读历史") }),
            V4.row(c, "今日热榜", "多家媒体都在报的新闻", rightText = "热榜", onClick = { h.openList("hot", "今日热榜") }),
            V4.row(c, "消息", "未读通知与公告", rightText = "查看", onClick = { h.openList("message", "消息") }),
            V4.row(c, "更多工具", "连接状态、缓存与测试", rightText = "更多", onClick = { h.openList("more", "更多工具") })
        ))

        page.addView(Ui.section(c, "设置"))
        page.addView(mineGroup(c,
            V4.row(c, "显示与朗读", if (Prefs.isNight()) "深色模式" else "浅色模式", rightText = "${Prefs.fontPercent()}%", onClick = { h.openList("settings", "显示与朗读设置") }),
            V4.row(c, "通知设置", if (Prefs.newsNotify()) "新闻推送已开启" else "权限与推送", onClick = { h.openList("notificationSettings", "通知设置") }),
            V4.row(c, "模式切换", Prefs.modeDetailLabel(), rightText = Prefs.modeAxisLabel(), onClick = { ModeSwitchActivity.open(c) }),
            V4.row(c, "测试模式", "独立页面 · 密码保护", onClick = { h.openTest() })
        ))

        page.addView(Ui.section(c, "更多"))
        page.addView(mineGroup(c,
            V4.row(c, "公告", "版本公告与停用说明", rightText = "查看", onClick = {
                val act = c as? Activity
                if (act != null) ChoiceCard.show(act, SelfCheck.LEVEL_BLUE, "公告", listOf(
                    "当前版本 ${AppVer.DISPLAY}（拾闻 4.0 正式版）。",
                    "全新 4.0 界面、多源新闻聚合、最新/突发分类、重做的视频与广播播放器。",
                    "新增首页第四栏「迈进2027」：倒计时、专栏、2027 重要日子与新年愿望清单。"
                ), listOf("知道了" to { }))
            }),
            V4.row(c, "关于拾闻", AppVer.DISPLAY + " · 富士精文发展有限公司", rightText = "关于", onClick = {
                c.startActivity(Intent(c, AboutActivity::class.java))
            })
        ))
        if (Account.isLoggedIn()) {
            page.addView(V4.cardRow(c, "退出登录", "账号资料保留，可用原密码再登录", danger = true) {
                confirmDanger(c, "退出登录") {
                    Account.logout()
                    h.refreshPage()
                    h.note("已退出登录")
                }
            })
        }
        page.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 18), 0, 0)
        })
        return Ui.scroll(c, page)
    }

    // ---------- 收藏 / 消息 / 通知 ----------

    fun favorite(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        val asList = c as? ListActivity
        if (asList != null) {
            root.addView(V4.topBar(c, "我的收藏", { Ui.exit(asList) }))
        } else {
            root.addView(Ui.text(c, "我的收藏", 24f, Ui.TEXT, true).apply {
                setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 6))
            })
        }
        val rows = Ui.vertical(c)
        root.addView(rows)
        fun renderFavs() {
            val rootView = rows.rootView
            val sv = Ui.findScrollView(rootView)
            val oldY = sv?.scrollY ?: 0
            rows.removeAllViews()
            val favs = RssHub.favorites()
            if (favs.isEmpty()) {
                rows.addView(Ui.text(c, "暂无收藏，可在详情页点「收藏」加入。", 13f, Ui.SUB, false, Gravity.CENTER).apply {
                    setPadding(0, Ui.dp(c, 30), 0, Ui.dp(c, 30))
                })
            } else {
                favs.forEach { n ->
                    val e = Entry(n.id, n.title, n.summary, n.source, "", n.link)
                    rows.addView(Ui.newsRow(c, e) { h.openDetail(it) })
                    rows.addView(Ui.text(c, "取消收藏", 12.5f, Ui.DANGER, true).apply {
                        // 4.0.13：加大点按区域，避免原来 12sp 小字很难点中
                        setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 10))
                        minimumHeight = Ui.dp(c, 36)
                        gravity = Gravity.CENTER_VERTICAL
                        isClickable = true; isFocusable = true
                        contentDescription = "取消收藏，${n.title}"
                        setOnClickListener {
                            RssHub.saveFavorites(RssHub.favorites().filterNot { it.id == n.id })
                            renderFavs()
                            h.note("已取消收藏")
                        }
                    })
                }
            }
            if (oldY > 0) Ui.restoreScroll(rootView, oldY)
        }
        renderFavs()
        return static(Ui.scroll(c, root))
    }

    fun message(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 16)) }
        root.addView(V4.topBar(c, "消息", { (c as? Activity)?.let { Ui.exit(it) } }))
        val box = Ui.vertical(c)
        root.addView(box)
        fun fill() {
            val rootView = box.rootView
            val sv = Ui.findScrollView(rootView)
            val oldY = sv?.scrollY ?: 0
            box.removeAllViews()
            val notices = OnlineContent.notices(c)
            if (notices.isEmpty()) {
                val card = V4.card(c, 14)
                card.addView(Ui.text(c, "暂无消息", 15f, Ui.TEXT, true))
                card.addView(Ui.text(c, "在线服务还没有发布公告。", 12f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 5), 0, 0)
                })
                box.addView(card)
            } else {
                for (n in notices) {
                    val card = V4.card(c, 14)
                    val line = Ui.horizontal(c)
                    line.addView(Ui.text(c, n.title, 15f, Ui.TEXT, true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (n.isNew) line.addView(V4.blinkTag(c, "NEW"))
                    card.addView(line)
                    card.addView(Ui.text(c, n.body, 13f, Ui.SUB).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
                    if (n.time.isNotEmpty()) card.addView(Ui.text(c, n.time, 11f, Ui.MUTED).apply {
                        setPadding(0, Ui.dp(c, 5), 0, 0)
                    })
                    val actMsg = c as? Activity
                    if (actMsg != null) {
                        card.isClickable = true; card.isFocusable = true
                        card.contentDescription = n.title + "，" + n.body + "，双击查看"
                        card.setOnClickListener {
                            ChoiceCard.show(actMsg, SelfCheck.LEVEL_BLUE, n.title,
                                listOf(n.body, if (n.time.isNotEmpty()) n.time else "刚刚"),
                                listOf("知道了" to { }))
                        }
                    }
                    box.addView(card)
                }
            }
            val sys = V4.card(c, 14)
            sys.addView(Ui.text(c, "系统通知", 14f, Ui.TEXT, true))
            sys.addView(Ui.text(c, "启动自检与降级状态会在这里留痕", 12f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 5), 0, 0)
            })
            val actSys = c as? Activity
            if (actSys != null) {
                sys.isClickable = true; sys.isFocusable = true
                sys.contentDescription = "系统通知，启动自检与降级状态会在这里留痕，双击查看"
                sys.setOnClickListener {
                    val snapNow = ServiceStatus.current
                    ChoiceCard.show(actSys, SelfCheck.LEVEL_BLUE, "系统通知",
                        listOf(
                            "启动自检与降级状态会在这里留痕。",
                            "在线服务：" + if (snapNow.checked && snapNow.service) "已连接" else "未连接（本地功能照常可用）",
                            "可在「更多工具 → 通知与公告」查看逐条通知记录。"
                        ),
                        listOf("知道了" to { }))
                }
            }
            box.addView(sys)
            if (oldY > 0) Ui.restoreScroll(rootView, oldY)
        }
        fill()
        OnlineContent.fetch(c) { fill() }
        Reconnect.onRecovered { fill() }
        return static(Ui.scroll(c, root))
    }

    fun notifications(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 18)) }
        root.addView(V4.topBar(c, "通知", { (c as? Activity)?.let { Ui.exit(it) } }))
        root.addView(Ui.text(c, "系统通知与公告", 12f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 8))
        })
        val snap = ServiceStatus.current
        val items = listOf(
            Triple("启动自检完成", "网络、设备能力与在线服务已检测", "刚刚"),
            if (snap.checked && snap.service)
                Triple("在线服务已连接", "在线登录、同步与消息拉取可用", "刚刚")
            else
                Triple("在线服务未连接", "当前使用本地登录，本地浏览、收藏与设置照常可用", "刚刚"),
            Triple("本地内容可用", "国内 / 国外 / 虚拟栏目仍可浏览", "刚刚")
        )
        items.forEach { (t, s, tm) ->
            val card = V4.card(c, 14)
            val line = Ui.horizontal(c)
            line.addView(V4.dot(c, Ui.ACCENT, 8).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)).apply {
                    setMargins(0, Ui.dp(c, 6), Ui.dp(c, 10), 0)
                }
                (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.TOP
            })
            line.addView(Ui.text(c, t, 15.5f, Ui.TEXT, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            line.addView(Ui.text(c, tm, 11f, Ui.MUTED))
            card.addView(line)
            card.addView(Ui.text(c, s, 12.5f, Ui.SUB).apply {
                setPadding(Ui.dp(c, 18), Ui.dp(c, 5), 0, 0)
            })
            val actN = c as? Activity
            if (actN != null) {
                card.isClickable = true; card.isFocusable = true
                card.contentDescription = "$t，$s，$tm，双击查看"
                card.setOnClickListener {
                    ChoiceCard.show(actN, SelfCheck.LEVEL_BLUE, t,
                        listOf(s, tm, "本地通知留痕，不会上传个人数据。"),
                        listOf("知道了" to { }))
                }
            }
            root.addView(card)
        }
        return static(Ui.scroll(c, root))
    }

    // ---------- 显示与朗读设置 ----------

    private fun sliderRow(
        c: Context, title: String, valueLabel: String, value: Int, min: Int, max: Int, step: Int,
        onMove: (Int, TextView) -> Unit = { _, _ -> }, onCommit: (Int) -> Unit
    ): LinearLayout {
        val valueView = Ui.text(c, valueLabel, 12.5f, Ui.ACCENT, true)
        fun snap(raw: Int): Int {
            val s = ((raw + step / 2) / step) * step
            return s.coerceIn(min, max)
        }
        val bar = SeekBar(c).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.accentFill)
            thumbTintList = android.content.res.ColorStateList.valueOf(Ui.accentFill)
            contentDescription = "$title，当前 $valueLabel，可拖动调整"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = snap(min + p)
                    valueView.text = "$v%"
                    onMove(v, valueView)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val v = snap(min + (seekBar?.progress ?: 0))
                    valueView.text = "$v%"
                    onMove(v, valueView)
                    onCommit(v)
                }
            })
        }
        return Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            addView(Ui.horizontal(c).apply {
                addView(Ui.text(c, title, 15f, Ui.TEXT, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(valueView)
            })
            addView(bar)
        }
    }

    fun settings(h: Host): View {
        val c = h.ctx()
        val act = c as? Activity
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            setPadding(0, 0, 0, Ui.dp(c, 24))
        }
        page.addView(V4.topBar(c, "显示与朗读设置", { act?.let { Ui.exit(it) } }))

        // 在线服务
        page.addView(Ui.section(c, "在线服务"))
        val serverCard = V4.card(c, 14)
        serverCard.addView(Ui.text(c, "服务器地址", 13f, Ui.SUB))
        val input = EditText(c).apply {
            hint = "http://10.8.0.1:8080"
            setText(Prefs.serverUrl())
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            textSize = 14.5f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 6)) }
        }
        serverCard.addView(input)
        val btnRow = Ui.horizontal(c)
        btnRow.addView(V4.outlineButton(c, "测试连接", {
            val u = input.text.toString().trim()
            if (u.isBlank()) { h.note("请先填写服务器地址"); return@outlineButton }
            h.note("正在检测在线服务…")
            Thread {
                val r = ServiceStatus.probeUrl(u)
                main.post {
                    h.note(if (r.first) "在线服务可连接 · 往返 ${r.second} 毫秒" else r.third)
                }
            }.start()
        }).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 44), 1f).apply {
                setMargins(0, 0, Ui.dp(c, 8), 0)
            }
        })
        btnRow.addView(V4.primaryButton(c, "保存", {
            Prefs.setServerUrl(input.text.toString())
            input.setText(Prefs.serverUrl())
            h.note("正在保存并检测在线服务…")
            ServiceStatus.refresh(c.applicationContext, force = true) { snap ->
                main.post {
                    h.note(if (snap.service) "服务器地址已保存，在线服务已连接"
                           else "服务器地址已保存，当前连不上在线服务")
                }
            }
        }).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 44), 1f)
        })
        serverCard.addView(btnRow)
        page.addView(serverCard)

        // 外观
        page.addView(Ui.section(c, "外观"))
        val themeCard = V4.card(c, 14)
        themeCard.addView(Ui.text(c, "主题", 13f, Ui.SUB))
        val themeRow = Ui.horizontal(c).apply { setPadding(0, Ui.dp(c, 8), 0, 0) }
        val mode = Prefs.themeMode()
        listOf("auto" to "跟随系统", "light" to "浅色", "dark" to "深色").forEachIndexed { i, (id, label) ->
            themeRow.addView(V4.chip(c, label, id == mode) {
                val before = Prefs.isNight()
                Prefs.setThemeMode(id)
                val after = Prefs.isNight()
                Ui.applyNight(c)
                when (id) {
                    "light" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                    "dark" -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                    else -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
                }
                h.note("主题已切换为「$label」")
                // 4.0.13：如果切换前后实际深浅没变，AppCompat 不会重建，选中胶囊会像点了没反应；
                // 手动重建一次刷新三枚胶囊，滚动位置由 ListActivity 的可靠恢复接住。
                if (before == after && act != null) act.recreate()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 36), 1f).apply {
                    setMargins(0, 0, if (i < 2) Ui.dp(c, 8) else 0, 0)
                }
            })
        }
        themeCard.addView(themeRow)
        themeCard.addView(Ui.text(c, "字号", 13f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 14), 0, 0)
        })
        val fontRow = Ui.horizontal(c).apply { setPadding(0, Ui.dp(c, 8), 0, 0) }
        val curFont = Prefs.fontPercent()
        val fontChips = mutableListOf<Pair<Int, TextView>>()
        fun paintFontChips(selected: Int) {
            fontChips.forEach { (v, tv) ->
                val on = v == selected
                tv.setTextColor(if (on) Ui.WHITE else Ui.SUB)
                tv.background = if (on) Ui.shape(c, Ui.accentFill, 0, 18)
                else Ui.shape(c, 0x00000000, Ui.STROKE, 18, 1)
                tv.contentDescription = if (on) "${tv.text}，已选中" else "${tv.text}"
            }
        }
        listOf("标准" to 100, "大字" to 115, "特大" to 130).forEachIndexed { i, (label, v) ->
            val chip = V4.chip(c, label, curFont == v) {
                Prefs.setFontPercent(v)
                paintFontChips(v)
                // 4.0.13：立即整页刷新字号，同时滚动位置由页面刷新逻辑保留
                h.refreshPage()
                h.note("字号已切换为${label}（$v%）")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 36), 1f).apply {
                    setMargins(0, 0, if (i < 2) Ui.dp(c, 8) else 0, 0)
                }
            }
            fontChips.add(v to chip)
            fontRow.addView(chip)
        }
        themeCard.addView(fontRow)
        page.addView(themeCard)

        // 朗读
        page.addView(Ui.section(c, "朗读"))
        val readCard = V4.card(c, 0)
        var curFontP = Prefs.fontPercent()
        var curBtnP = Prefs.btnFontPercent()
        var previewTitleRef: TextView? = null
        var previewBodyRef: TextView? = null
        val previewBtnRefs = mutableListOf<TextView>()
        fun applyPreview() {
            previewTitleRef?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f * curFontP / 100f)
            previewBodyRef?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * curFontP / 100f)
            previewBtnRefs.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * curBtnP / 100f) }
        }
        // 4.0.13：滑块的值标签原来是两个从未加入布局的隐藏 TextView，拖动时页面看不到任何变化。
        // 现在直接更新滑杆行里的可见标签 + 下方预览，并只在松手时落盘提示。
        readCard.addView(sliderRow(c, "文字大小", "${Prefs.fontPercent()}%", curFontP, 85, 130, 5,
            onMove = { v, _ ->
                curFontP = v
                paintFontChips(v)
                applyPreview()
            },
            onCommit = { v ->
                curFontP = v
                Prefs.setFontPercent(v)
                applyPreview()
                h.refreshPage()
                h.note("文字大小已设为 ${v}%")
            }))
        readCard.addView(Ui.divider(c))
        readCard.addView(sliderRow(c, "按钮文字", "${Prefs.btnFontPercent()}%", curBtnP, 90, 115, 5,
            onMove = { v, _ ->
                curBtnP = v
                applyPreview()
            },
            onCommit = { v ->
                curBtnP = v
                Prefs.setBtnFontPercent(v)
                applyPreview()
                h.refreshPage()
                h.note("按钮文字已设为 ${v}%")
            }))
        page.addView(readCard)

        // 预览卡
        val prev = V4.card(c, 16)
        prev.addView(Ui.text(c, "预览", 12f, Ui.SUB))
        val previewTitle = Ui.text(c, "今天的新闻", 22f, Ui.TEXT, true).apply {
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4))
        }
        previewTitleRef = previewTitle
        prev.addView(previewTitle)
        val previewBody = Ui.text(c,
            "这是正文字号的显示效果。拖动上面的滑块可以调整文字和按钮大小，点击按钮立即朗读。",
            14f, Ui.SUB)
        previewBodyRef = previewBody
        prev.addView(previewBody)
        var ttsToggleBtn: TextView? = null
        val previewActions = Ui.horizontal(c).apply {
            setPadding(0, Ui.dp(c, 12), 0, 0)
            val speakBtn = V4.primaryButton(c, "🔊 朗读这条", {
                if (!Prefs.ttsEnabled()) {
                    Prefs.setTtsEnabled(true)
                    ttsToggleBtn?.text = "朗读：开"
                    ttsToggleBtn?.contentDescription = "朗读已开启，点击关闭"
                }
                ElderTts.speak("今天的新闻。这是正文字号的显示效果。")
                h.note("正在朗读预览")
            }).apply {
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 44), 1f).apply {
                    setMargins(0, 0, Ui.dp(c, 8), 0)
                }
            }
            previewBtnRefs.add(speakBtn)
            addView(speakBtn)
            val toggleBtn = V4.outlineButton(c, if (Prefs.ttsEnabled()) "朗读：开" else "朗读：关", {
                val on = !Prefs.ttsEnabled()
                Prefs.setTtsEnabled(on)
                if (!on) ElderTts.stop()
                ttsToggleBtn?.text = if (on) "朗读：开" else "朗读：关"
                ttsToggleBtn?.contentDescription = if (on) "朗读已开启，点击关闭" else "朗读已关闭，点击开启"
                h.note(if (on) "朗读已开启" else "朗读已关闭")
            }).apply {
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 44), 1f)
            }
            ttsToggleBtn = toggleBtn
            previewBtnRefs.add(toggleBtn)
            addView(toggleBtn)
        }
        prev.addView(previewActions)
        applyPreview()
        page.addView(prev)

        // 其它显示与系统入口
        page.addView(Ui.section(c, "更多设置"))
        val other = V4.card(c, 4)
        other.addView(V4.row(c, "通知权限", if (Notify.hasPermission(c)) "已开启 · 点此查看系统通知设置" else "未开启 · 点此申请", rightText = "", onClick = {
            if (act == null) {
                h.note("请到播放页开启通知权限")
            } else if (Notify.hasPermission(c)) {
                h.note("通知权限已开启")
                try {
                    act.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, act.packageName))
                } catch (_: Exception) { }
            } else {
                Notify.ensurePermission(act)
                h.note("已发起通知权限申请，请在系统弹窗里允许")
            }
        }))
        other.addView(Ui.divider(c))
        other.addView(V4.row(c, "新闻推送", if (Prefs.newsNotify()) "已开启（退到后台后推送）" else "关闭", onClick = {
            Prefs.setNewsNotify(!Prefs.newsNotify())
            if (Prefs.newsNotify() && act != null) Notify.ensurePermission(act)
            val on = Prefs.newsNotify()
            h.refreshPage()
            h.note(if (on) "新闻推送已开启" else "新闻推送已关闭")
        }))
        other.addView(Ui.divider(c))
        other.addView(V4.row(c, "动画效果", if (Ui.Anim.enabled) "开" else "关（降级）", onClick = {
            Ui.Anim.enabled = !Ui.Anim.enabled
            Prefs.setAnim(Ui.Anim.enabled)
            val on = Ui.Anim.enabled
            h.refreshPage()
            h.note(if (on) "动画已开启" else "动画已关闭")
        }))
        other.addView(Ui.divider(c))
        other.addView(V4.row(c, "模式切换", "${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}", onClick = {
            ModeSwitchActivity.open(c)
        }))
        other.addView(Ui.divider(c))
        other.addView(V4.row(c, "关于本应用", AppVer.DISPLAY + " · 拾闻 4.0", onClick = {
            c.startActivity(Intent(c, AboutActivity::class.java))
        }))
        page.addView(other)

        if (Account.isLoggedIn()) {
            page.addView(V4.cardRow(c, "退出登录", "账号资料保留，可用原密码再登", danger = true) {
                confirmDanger(c, "退出登录") {
                    Account.logout()
                    h.refreshPage()
                    h.note("已退出登录")
                }
            })
        }
        page.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 18), 0, 0)
        })
        return Ui.scroll(c, page)
    }

    // ---------- 更多工具 ----------

    fun moreTools(h: Host): View {
        val c = h.ctx()
        val act = c as? Activity
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            setPadding(0, 0, 0, Ui.dp(c, 22))
        }
        page.addView(V4.topBar(c, "更多工具", { act?.let { Ui.exit(it) } }))

        fun redetectLan() {
            h.note("正在探测内网端点…")
            Intranet.detect(c) { ok ->
                h.refreshPage()
                h.note(if (ok) "内网端点可达 · ${Intranet.lastProbeMs} ms" else "内网端点不可达")
            }
        }
        fun redetectOnline() {
            h.note("正在检测在线服务器…")
            ServiceStatus.refresh(c, force = true) { snap ->
                h.refreshPage()
                h.note(if (snap.service) "在线服务器已连接 · 信号 ${snap.bars} 格（${snap.tierLabel}）"
                       else "在线服务器未连接")
            }
        }
        fun showInfo(title: String, lines: List<String>, retry: (() -> Unit)?) {
            val a = act
            if (a == null) {
                h.note(lines.joinToString(" "))
            } else {
                val actions: List<Pair<String, () -> Unit>> =
                    if (retry != null) listOf("重新检测" to retry, "知道了" to { })
                    else listOf("知道了" to { })
                ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, title, lines, actions)
            }
        }

        page.addView(Ui.section(c, "连接状态"))
        val svc = ServiceStatus.current
        val g1 = V4.card(c, 4)
        g1.addView(V4.row(c, "当前端点", if (Intranet.lanReachable) "内网直连" else "DDNS / 外网",
            rightText = if (Intranet.lanReachable) "内网" else "外网", onClick = {
                showInfo("当前端点", listOf(
                    "当前选路：${if (Intranet.lanReachable) "内网直连" else "DDNS / 外网"}"
                    + "（内网端点${if (Intranet.lanReachable) "可达" else "不可达"}）",
                    "内网端点：${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} · " +
                        (if (Intranet.lastProbeMs >= 0) "${Intranet.lastProbeMs} ms" else "未测"),
                    "在线服务器：${Prefs.serverUrl()} · " +
                        if (svc.service) "已连接" else svc.serviceNote,
                    "选路规则：内网端点可达时直连，否则由 DDNS 外网端口兜底。"
                ), retry = { redetectLan() })
            }))
        g1.addView(Ui.divider(c))
        g1.addView(V4.row(c, "内网端点探测",
            "${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} · " +
                (if (Intranet.lastProbeMs >= 0) "${Intranet.lastProbeMs} ms" else "未测"),
            rightText = if (Intranet.lastProbeMs >= 0) "${Intranet.lastProbeMs} ms" else "探测",
            onClick = { redetectLan() }))
        g1.addView(Ui.divider(c))
        g1.addView(V4.row(c, "8084 未能连接至内网",
            if (Intranet.lanReachable) "内网可达，不触发" else "内网不可达，启动时提示",
            rightText = if (Intranet.lanReachable) "正常" else "未连接", onClick = {
                showInfo("8084 · 内网连通提示", listOf(
                    "8084 是启动自检里的提示编号：未能连接至内网端点。",
                    "当前状态：" + if (Intranet.lanReachable) "内网端点可达，不会触发 8084。"
                    else "内网端点不可达，会按降级策略走 DDNS / 外网。",
                    "本地浏览、收藏和设置不受影响；回到内网后重新探测即可恢复。"
                ), retry = { redetectLan() })
            }))
        g1.addView(Ui.divider(c))
        val svcDetail = if (svc.service)
            ((if (svc.pingMs > 0) "往返 ${svc.pingMs} ms · " else "") +
                "信号 ${svc.bars} 格（${svc.tierLabel}）")
        else svc.serviceNote
        g1.addView(V4.row(c, "在线服务器",
            Prefs.serverUrl() + " · " + svcDetail,
            rightText = if (svc.service) "${svc.bars} 格" else "未连接", onClick = {
                showInfo("在线服务器", listOf(
                    "服务器地址：${Prefs.serverUrl()}",
                    "连接状态：" + if (svc.service) "已连接（信号 ${svc.bars} 格 · ${svc.tierLabel}）" else "未连接",
                    "检测结果：" + svcDetail,
                    svc.moduleSummary,
                    "延迟档：${svc.latencyTier}/3 · 可用性档：${svc.availabilityTier}/3",
                    svc.signalNote,
                    "可在「显示与朗读设置」里修改服务器地址。"
                ), retry = { redetectOnline() })
            }))
        page.addView(g1)

        page.addView(Ui.section(c, "常用工具"))
        val g2 = V4.card(c, 4)
        g2.addView(V4.row(c, "清空缓存", "本地条目缓存与图片内存", onClick = {
            BodyCache.clear()
            Prefs.setFeedCache("")
            Prefs.setFeedCacheAt("")
            h.note("缓存已清空，下次刷新会重新抓取")
        }))
        g2.addView(Ui.divider(c))
        g2.addView(V4.row(c, "内网链路测试", "端口映射 28090 → 25564", onClick = { h.openTest() }))
        g2.addView(Ui.divider(c))
        g2.addView(V4.row(c, "新闻源测试", "27 个公开源连通性", onClick = { h.openTest() }))
        g2.addView(Ui.divider(c))
        g2.addView(V4.row(c, "视频源测试", "直播 / 视频源配置", onClick = { h.openTest() }))
        page.addView(g2)

        page.addView(Ui.section(c, "关于与更新"))
        val g3 = V4.card(c, 4)
        g3.addView(V4.row(c, "版本信息", AppVer.DISPLAY + " · 内网优先", rightText = AppVer.NAME, onClick = {
            c.startActivity(Intent(c, AboutActivity::class.java))
        }))
        g3.addView(Ui.divider(c))
        g3.addView(V4.row(c, "检查更新", "资源包与安装包更新流程", onClick = { h.openTest() }))
        g3.addView(Ui.divider(c))
        g3.addView(V4.row(c, "新闻源列表", "${NewsSources.FEEDS.size} 个公开 RSS 源", rightText = "${NewsSources.FEEDS.size} 个", onClick = {
            h.openTest()
        }))
        page.addView(g3)
        page.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 18), 0, 0)
        })
        return Ui.scroll(c, page)
    }

    /** 危险操作二次确认。 */
    fun confirmDanger(c: Context, action: String, onOk: () -> Unit) {
        val a = c as? Activity
        if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_ORANGE, "二次确认",
            listOf(Talk.dangerConfirm(action)),
            listOf("确认" to { onOk() }, "取消" to { }))
        A11y.announce(null, Talk.dangerConfirm(action))
    }
}