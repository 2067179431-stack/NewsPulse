package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 所有页面的 View 构建器。全部程序化搭 View，不新增布局 XML、不新增依赖。
 * 数据加载统一异步：先渲染骨架，回来后填容器；失败回退本地内容并给状态说明。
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
    }

    /**
     * 页面刷新器：挂在页面根 View 的 tag 上。
     * 下拉刷新时只调它重新拉数据，**不重建 View 树**，旧数据一直保留到新数据回来；
     * onDone 在数据回调里才触发，刷新环因此不会提前收起。
     */
    fun interface Refresher {
        fun reload(onDone: () -> Unit)
    }

    fun attach(view: View, r: Refresher): View {
        view.tag = r
        return view
    }

    fun refresher(view: View): Refresher? = view.tag as? Refresher

    /** 静态页：下拉只重判状态并更新时间，不动内容，避免闪空白。 */
    fun static(view: View): View = attach(view, Refresher { onDone -> onDone() })

    private val main = Handler(Looper.getMainLooper())

    fun titleFor(kind: String): String = when (kind) {
        KIND_DOMESTIC -> "国内新闻"
        KIND_WORLD -> "国外新闻"
        KIND_VIRTUAL -> "新闻"
        KIND_VIDEO -> "历史节目"
        KIND_LIVE -> "正在直播"
        KIND_TIP -> "最新爆料"
        else -> "完整列表"
    }

    // ---------- 首页 · 精选 ----------

    fun featured(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply {
            setPadding(0, 0, 0, Ui.dp(c, 12))
        }

        // 最新字幕条：左边固定「最新」，突发才切「突发」；右边文字向上滚出、下方进入
        val ticker = TickerWidget(c) { h.openDetail(it) }
        root.addView(ticker.view)

        val carouselBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(Ui.loadingRow(c, "正在加载轮播…"))
        }
        root.addView(carouselBox)

        val domesticBox = sectionBox(c, "国内新闻", KIND_DOMESTIC, h)
        val worldBox = sectionBox(c, "国外新闻", KIND_WORLD, h)
        root.addView(domesticBox.view)
        root.addView(worldBox.view)

        // v3.4.3：刷新只更新「变了的那部分」。轮播保留当前张、字幕条保留
        // 当前滚动进度，两个栏目各自差量；不再每次把整页推倒重画。
        var lastCarouselIds: String? = null
        var lastTickerIds: String? = null
        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.domestic { domestic, _ ->
                NewsSources.world { world, _ ->
                    val all = (domestic + world).distinctBy { it.id }
                    // v22：正文预取，修「首页点进去没有正文」
                    BodyCache.prefetch(all)
                    val topIds = all.take(3).joinToString(",") { it.id }
                    if (lastCarouselIds == null || topIds != lastCarouselIds) {
                        lastCarouselIds = topIds
                        carouselBox.removeAllViews()
                        carouselBox.addView(
                            Ui.carousel(c, all.take(3)) { h.openDetail(it) }
                        )
                    }
                    domesticBox.fill(domestic.take(5))
                    worldBox.fill(world.take(5))
                    val tickIds = all.take(5).joinToString(",") { it.id }
                    if (lastTickerIds == null || tickIds != lastTickerIds) {
                        lastTickerIds = tickIds
                        ticker.submit(all.take(5))
                    }
                    onDone()
                }
            }
        }
        domesticBox.onRefresh = { reload {} }
        worldBox.onRefresh = { reload {} }
        reload {}

        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(onDone) })
    }

    private class SectionBox(
        val view: LinearLayout,
        val fill: (List<Entry>) -> Unit,
        var onRefresh: (() -> Unit)? = null
    )

    private fun sectionBox(c: Context, title: String, kind: String, h: Host): SectionBox {
        val wrap = Ui.vertical(c)
        wrap.addView(Ui.section(c, title))
        val rows = Ui.vertical(c)
        rows.addView(Ui.loadingRow(c))
        wrap.addView(rows)

        // v3.4.3：差量刷新。数据 ID 没变就不重画任何一行 ——
        // 之前每次刷新都 removeAllViews + 重放 stagger 动画，整块列表闪一下，
        // 滚动位置和已读状态全丢，看起来就是「刷新整个页面」。
        var lastIds: List<String>? = null
        val fill: (List<Entry>) -> Unit = { list ->
            val ids = list.map { it.id }
            if (lastIds == null || ids != lastIds) {
                lastIds = ids
                rows.removeAllViews()
                val shown = if (list.isEmpty()) listOf(NewsSources.placeholder()) else list
                shown.forEach { e ->
                    rows.addView(Ui.newsRow(c, e) { h.openDetail(it) })
                }
                Ui.stagger(rows, 55L)
                // 不足 5 条不编造，留占位说明
                if (list.size < 5) {
                    rows.addView(
                        Ui.text(c, "·  暂无更多内容", 11f, Ui.SUB).apply {
                            gravity = Gravity.CENTER
                            val lp = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            )
                            lp.setMargins(0, Ui.dp(c, 6), 0, Ui.dp(c, 2))
                            layoutParams = lp
                        }
                    )
                }
            }
        }

        val box = SectionBox(wrap, fill)
        val actions = Ui.actionRow(c, {
            box.onRefresh?.invoke()
            h.note("已刷新：数据没变化时只更新条目，不重画整页")
        }, { h.openList(kind, title) })
        wrap.addView(actions)
        return box
    }

    // ---------- 首页 · 虚拟（富士开发平台 / 静听年华个人主页） ----------

    fun virtual(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 12)) }
        val carouselBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(Ui.loadingRow(c, "正在加载轮播…"))
        }
        root.addView(carouselBox)
        root.addView(Ui.section(c, "新闻"))
        val rows = Ui.vertical(c)
        rows.addView(Ui.loadingRow(c))
        root.addView(rows)

        var lastIds: String? = null
        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.virtual(c) { list, _ ->
                BodyCache.prefetch(list)
                val ids = list.joinToString(",") { it.id }
                if (lastIds == null || ids != lastIds) {
                    lastIds = ids
                    carouselBox.removeAllViews()
                    carouselBox.addView(Ui.carousel(c, list.take(3)) { h.openDetail(it) })
                    rows.removeAllViews()
                    val shown = if (list.isEmpty()) listOf(NewsSources.placeholder()) else list
                    shown.forEach { e -> rows.addView(Ui.newsRow(c, e) { h.openDetail(it) }) }
                    Ui.stagger(rows, 55L)
                    if (list.size < 5) {
                        rows.addView(Ui.text(c, "·  暂无更多内容", 11f, Ui.SUB).apply {
                            gravity = Gravity.CENTER
                        })
                    }
                }
                onDone()
            }
        }
        root.addView(Ui.actionRow(c, { reload {} }, { h.openList(KIND_VIRTUAL, "新闻") }))
        reload {}
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(onDone) })
    }

    // ---------- 首页 · 视频（历史节目三排） ----------

    fun video(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 12)) }
        root.addView(Ui.section(c, "历史节目"))
        val grid = Ui.vertical(c)
        root.addView(grid)

        var lastIds: String? = null
        val reload = {
            val items = VideoSources.entries()
            val ids = items.joinToString(",") { it.id }
            if (lastIds == null || ids != lastIds) {
                lastIds = ids
                grid.removeAllViews()
                var idx = 0
                for (r in 0 until 3) {
                    val line = Ui.horizontal(c).apply {
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.setMargins(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4))
                        layoutParams = lp
                    }
                    for (col in 0 until 3) {
                        val e = items.getOrNull(idx++) ?: continue
                        val cell = Ui.vertical(c).apply {
                            val lp = LinearLayout.LayoutParams(0, Ui.dp(c, 96), 1f)
                            lp.setMargins(Ui.dp(c, 4), 0, Ui.dp(c, 4), 0)
                            layoutParams = lp
                            background = Ui.rounded(Ui.surface, 0, 6)
                            setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6))
                        }
                        val pic = View(c).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 52)
                            )
                            background = Ui.thumbPlaceholder(e.id)
                        }
                        cell.addView(pic)
                        cell.addView(Ui.text(c, "▶  ${e.title}", 11f, Ui.TEXT, true))
                        cell.setOnClickListener { h.openDetail(e) }
                        line.addView(cell)
                    }
                    grid.addView(line)
                }
                Ui.stagger(grid, 60L)
                h.note("历史节目：已加载 ${items.size} 个占位（视频源 ${VideoSources.all().size} 个）")
            }
        }
        root.addView(Ui.actionRow(c, { reload() }, { h.openList(KIND_VIDEO, "历史节目") }))
        reload()
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(); onDone() })
    }

    // ---------- 直播 / 爆料 ----------

    fun simpleList(h: Host, kind: String): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, 0, 0, Ui.dp(c, 12)) }
        root.addView(Ui.section(c, titleFor(kind)))
        val rows = Ui.vertical(c)
        root.addView(rows)
        var lastIds: String? = null
        val reload = {
            val list = if (kind == KIND_LIVE) NewsSources.live() else NewsSources.tip()
            val ids = list.joinToString(",") { it.id }
            if (lastIds == null || ids != lastIds) {
                lastIds = ids
                rows.removeAllViews()
                list.forEach { e -> rows.addView(Ui.newsRow(c, e) { h.openDetail(it) }) }
                Ui.stagger(rows, 50L)
            }
        }
        root.addView(Ui.actionRow(c, { reload(); h.note("已刷新") },
            { h.openList(kind, titleFor(kind)) }))
        reload()
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(); onDone() })
    }

    // ---------- 我的 / 消息 / 收藏 / 设置 / 通知 ----------

    /**
     * 直播页（v22）：广播流 / 视频流两套卡片，点卡片直接进详情页。
     * 先判 NetEnv：只有 WiFi 内网、WAPI 内网、VPN 内网才允许播放内网 M3U8；
     * 其余网络（WiFi 外网 / 移动数据 / 无网）一律不探测、不显示假「直播中」。
     */
    fun liveChannels(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24)) }
        val audioBox = Ui.vertical(c)
        val videoBox = Ui.vertical(c)
        val status = Ui.text(c, "", 11f, Ui.SUB)
        val states = java.util.concurrent.ConcurrentHashMap<String, LiveProbe.Result>()

        fun channelCard(ch: LiveSources.Channel): View {
            val env = NetEnv.current
            val st = states[ch.id] ?: LiveProbe.Result(
                if (!ch.enabled) LiveProbe.State.OFFLINE else LiveProbe.State.CHECKING,
                if (!ch.enabled) "暂未接入" else if (!env.canPlay) "网络不允许" else "正在检测直播流…"
            )
            val card = Ui.card(c, 10)
            card.addView(Ui.text(c, ch.name, 15f,
                if (ch.enabled) Ui.TEXT else Ui.SUB, true))
            card.addView(Ui.text(c, ch.typeLabel() + " · M3U8", 11f, Ui.SUB))
            val label = when {
                !ch.enabled -> "暂未接入"
                !env.canPlay -> "网络不允许 · ${env.label}"
                else -> st.label() + " · " + env.connectLabel
            }
            card.addView(Ui.text(c, label, 12f, when {
                !ch.enabled -> Ui.SUB
                !env.canPlay -> Ui.ORANGE
                st.state == LiveProbe.State.LIVE -> Ui.GREEN
                st.state == LiveProbe.State.OFFLINE -> Ui.ORANGE
                st.state == LiveProbe.State.UNREACHABLE -> 0xFFEF5350.toInt()
                else -> Ui.SUB
            }))
            if (ch.enabled) {
                card.addView(Ui.text(c, "点击查看详情、网络与延迟  ›", 11f, Ui.BRAND_TEXT).apply {
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, Ui.dp(c, 6), 0, 0)
                    layoutParams = lp
                })
                card.setOnClickListener {
                    val i = android.content.Intent(c, LiveDetailActivity::class.java)
                    i.putExtra("channel_id", ch.id)
                    c.startActivity(i)
                }
            } else {
                card.alpha = 0.5f
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            card.layoutParams = lp
            return card
        }

        fun paint() {
            audioBox.removeAllViews()
            videoBox.removeAllViews()
            LiveSources.audio().forEach { audioBox.addView(channelCard(it)) }
            LiveSources.video().forEach { videoBox.addView(channelCard(it)) }
            val env = NetEnv.current
            status.text = if (env.canPlay)
                "网络情况：${env.label} · 连接方式 ${env.connectLabel} · 可播放内网直播源"
            else
                "网络情况：${env.label} · ${env.blockReason}"
        }

        fun probe(onDone: (() -> Unit)? = null) {
            states.clear()
            paint()
            val targets = if (!NetEnv.current.canPlay) emptyList<LiveSources.Channel>()
            else LiveSources.all().filter { ch -> ch.enabled && ch.lanUrl.isNotBlank() }
            if (targets.isEmpty()) {
                onDone?.invoke()
                return
            }
            val left = java.util.concurrent.atomic.AtomicInteger(targets.size)
            targets.forEach { ch ->
                // 内网流只用内网地址，不走 DDNS 外网兜底
                LiveProbe.check(ch.lanUrl) { r ->
                    states[ch.id] = r
                    paint()
                    if (left.decrementAndGet() == 0) onDone?.invoke()
                }
            }
        }

        root.addView(Ui.section(c, "广播流 · ${LiveSources.audio().size}"))
        root.addView(audioBox)
        root.addView(Ui.section(c, "视频流 · ${LiveSources.video().size}"))
        root.addView(videoBox)
        root.addView(status)
        root.addView(Ui.button(c, "刷新直播状态（重判网络与是否开播）") {
            NetEnv.detect(c) { probe() }
        }.apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 42)
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 6))
            layoutParams = lp
            gravity = Gravity.CENTER
        })
        NetEnv.detect(c) { probe() }
        return attach(Ui.scroll(c, root), Refresher { onDone ->
            NetEnv.detect(c) { probe(onDone) }
        })
    }

    /**
     * 「我的」= 账户信息页（v17）：照搬设置页那套分组圆角卡片 + 细行，
     * 不再用一排整块大按钮。头像墙纸、资料、内容、TOTP、系统都收在这一页。
     */
    /**
     * 「我的」页（v19 旧版融合）：图 89 的横幅墙纸 + 方头像资料卡，
     * 下面接图 90 那种「左细线性图标 + 主标题 + 灰副标题 + 右细箭头」的大卡片列表。
     * 双重认证已移到账户信息页，底部调试按钮排已删除。
     */
    fun mine(h: Host): View {
        val c = h.ctx()
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.WINDOW) }

        // 横幅墙纸 + 左下浮起的方头像
        val hero = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 116)
            )
            setOnClickListener { h.openAccount() }
            setOnLongClickListener {
                MediaPreview.show(c, "wallpaper")
                true
            }
        }
        hero.addView(Ui.wallpaperView(c, 116, Prefs.wallpaperPreset()))
        hero.addView(Ui.avatarView(c, 58, Prefs.avatarPreset()).apply {
            val lp = FrameLayout.LayoutParams(Ui.dp(c, 58), Ui.dp(c, 58),
                Gravity.BOTTOM or Gravity.START)
            lp.setMargins(Ui.dp(c, 16), 0, 0, Ui.dp(c, 10))
            layoutParams = lp
        })
        hero.addView(Ui.text(c, "更换头像与墙纸  ›", 12f, Ui.WHITE, true).apply {
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
            lp.setMargins(0, 0, Ui.dp(c, 12), Ui.dp(c, 12))
            layoutParams = lp
        })
        // v3.8.33：跨年专栏入口，标题右侧英文 NEW 闪烁（视障模式仍走朗读词）。
        val ny = OnlineContent.newYear(c)
        if (ny.enabled && ny.title.isNotEmpty()) {
            val bar = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Ui.surface)
                setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
                setOnClickListener { OnlineContent.openColumn(c, ny.title) }
            }
            bar.addView(Ui.text(c, ny.title, 14f, Ui.TEXT, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val badge = Ui.text(c, ny.badge, 11f, Ui.WHITE, true)
            badge.setBackgroundColor(Ui.ORANGE)
            badge.setPadding(Ui.dp(c, 8), Ui.dp(c, 2), Ui.dp(c, 8), Ui.dp(c, 2))
            badge.contentDescription = ny.title + " 最新专栏"
            OnlineContent.blink(badge, ny.blink, ny.blinkMs)
            bar.addView(badge)
            page.addView(bar)
        }
        page.addView(hero)

        // 资料卡（沿用真机截图那五行的信息）
        val info = LeanUi.group(c)
        info.addView(Ui.text(c, Account.displayName(), 18f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, Prefs.signature(), 12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 3), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, "账号编号  " + (if (Account.isLoggedIn()) Prefs.accAccount() else "***"), 12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), 0)
        })
        val uuid = Prefs.accUuid()
        info.addView(Ui.text(c, "UUID  " + (if (!Account.isLoggedIn() || uuid.isBlank()) "***" else uuid),
            12f, Ui.BRAND_TEXT).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 3), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, Account.statusText(),
            11f, LeanUi.actionGreen).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 12))
        })
        page.addView(info)

        // 大卡片列表：账户信息只留一行，个性签名归在账户信息页里
        val card = LeanUi.fusionCard(c)
        val rows = listOf(
            Triple(R.drawable.ic_user_line, "账户信息", "头像、墙纸与个性签名"),
            Triple(R.drawable.ic_star_line, "我的收藏", "${RssHub.favorites().size} 条"),
            Triple(R.drawable.ic_message_line, "消息", "未读通知"),
            Triple(R.drawable.ic_settings_line, "设置", "页面与开关"),
            Triple(R.drawable.ic_moon_line, "夜间模式", if (Prefs.isNight()) "已开启" else "关闭"),
            Triple(R.drawable.ic_lock, "测试模式", "独立页面 · np@2019"),
            Triple(R.drawable.ic_grid1, "更多功能", "在线服务与跨年专栏")
        )
        val actions: List<() -> Unit> = listOf(
            { h.openAccount() },
            { h.openList("favorite", "我的收藏") },
            { h.openList("message", "消息") },
            { h.openList("settings", "设置") },
            { h.toggleNight() },
            { h.openTest() },
            { OnlineContent.openMore(c) }
        )
        rows.forEachIndexed { idx, (icon, title, sub) ->
            card.addView(LeanUi.fusionRow(c, icon, title, sub, actions[idx]))
            if (idx != rows.lastIndex) card.addView(LeanUi.fusionDivider(c))
        }
        page.addView(card)
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }


    fun favorite(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c)
        val rows = Ui.vertical(c)
        root.addView(Ui.section(c, "收藏"))
        root.addView(rows)
        fun renderFavs() {
            rows.removeAllViews()
            val favs = RssHub.favorites()
            if (favs.isEmpty()) {
                rows.addView(Ui.text(c, "暂无收藏，可在详情页点「加入收藏」", 13f, Ui.SUB).apply {
                    gravity = Gravity.CENTER
                })
            } else {
                favs.forEach { n ->
                    rows.addView(Ui.newsRow(c, Entry(
                        n.id, n.title, n.summary, n.source, "", n.link
                    )) { h.openDetail(it) })
                    rows.addView(Ui.button(c, "取消收藏") {
                        RssHub.saveFavorites(RssHub.favorites().filterNot { it.id == n.id })
                        renderFavs()
                        h.note("已取消收藏")
                    }.apply {
                        val lp = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        lp.setMargins(Ui.dp(c, 12), 0, Ui.dp(c, 12), Ui.dp(c, 8))
                        layoutParams = lp
                    })
                }
            }
        }
        renderFavs()
        return static(Ui.scroll(c, root))
    }

    fun message(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c)
        root.addView(Ui.section(c, "消息 · 公告与账号通知"))
        val box = Ui.vertical(c)
        root.addView(box)

        fun fill() {
            box.removeAllViews()
            val notices = OnlineContent.notices(c)
            if (notices.isEmpty()) {
                val card = Ui.card(c)
                card.addView(Ui.text(c, "暂无消息", 14f, Ui.TEXT, true))
                card.addView(Ui.text(c, "在线服务还没有发布公告。", 12f, Ui.SUB))
                box.addView(card)
            } else {
                for (n in notices) {
                    val card = Ui.card(c)
                    val line = Ui.horizontal(c)
                    line.addView(Ui.text(c, n.title, 14f, Ui.TEXT, true))
                    if (n.isNew) {
                        val badge = Ui.text(c, "NEW", 11f, Ui.WHITE, true)
                        badge.setBackgroundColor(Ui.ORANGE)
                        badge.setPadding(Ui.dp(c, 8), Ui.dp(c, 2), Ui.dp(c, 8), Ui.dp(c, 2))
                        OnlineContent.blink(badge, false, 900L)
                        line.addView(badge)
                    }
                    card.addView(line)
                    card.addView(Ui.text(c, n.body, 12f, Ui.SUB))
                    if (n.time.isNotEmpty()) {
                        card.addView(Ui.text(c, n.time, 11f, Ui.SUB))
                    }
                    box.addView(card)
                }
            }
            val sys = Ui.card(c)
            sys.addView(Ui.text(c, "系统通知", 13f, Ui.TEXT, true))
            sys.addView(Ui.text(c, "启动自检与降级状态会在这里留痕", 12f, Ui.SUB))
            box.addView(sys)
        }
        fill()
        // 联网回来立刻重填，不等下次进页面。
        OnlineContent.fetch(c) { fill() }
        Reconnect.onRecovered { fill() }
        return static(Ui.scroll(c, root))
    }

    fun settings(h: Host): View {
        val c = h.ctx()
        val page = LeanUi.page(c)

        page.addView(LeanUi.groupTitle(c, "账号"))
        val g0 = LeanUi.group(c)
        g0.addView(LeanUi.row(c, "账号与安全",
            if (Account.isLoggedIn()) "已登录" else "未登录") { h.openAccount() })
        page.addView(g0)

        // 10.1 模式选择：v3.8.2 按真机要求只留一个入口按钮，命名「模式切换」。
        // 以前这里并排放两行（当前界面模式 / 四套独立界面…），两行都跳同一个页，
        // 老人和读屏用户会以为是两个不同功能 —— 删掉第 2 个。
        page.addView(LeanUi.groupTitle(c, "模式选择"))
        val gm = LeanUi.group(c)
        gm.addView(LeanUi.row(c, "模式切换",
            "${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}") {
            ModeSwitchActivity.open(c)
        })
        page.addView(gm)

        // 10.2 无障碍分组：标准版只显示全局开关与长辈 TTS 总开关，
        // 长辈朗读参数 / 盲文终端设置分别只在对应模式可见（规范 10.2）。
        page.addView(LeanUi.groupTitle(c, "无障碍"))
        val ga = LeanUi.group(c)
        ga.addView(LeanUi.switchRow(c, "检测到 TalkBack 自动切换至视障模式",
            { if (Prefs.autoSwitchBlindMode()) "已开启" else "关闭" }) {
            Prefs.setAutoSwitchBlindMode(!Prefs.autoSwitchBlindMode())
        })
        ga.addView(LeanUi.switchRow(c, "TTS 朗读",
            { if (Prefs.ttsGlobalEnable()) "开启（全部模式可用）" else "关闭" }) {
            Prefs.setTtsGlobalEnable(!Prefs.ttsGlobalEnable())
            // 7.2：关闭时立刻停掉正在朗读的长辈 TTS
            if (!Prefs.ttsGlobalEnable()) ElderTts.stop()
        })
        ga.addView(LeanUi.row(c, "什么是朗读", "查看说明") {
            val act = c as? android.app.Activity
            if (act != null) ChoiceCard.show(act, SelfCheck.LEVEL_BLUE, "什么是朗读",
                listOf(
                    "TTS 朗读是应用内置的语音朗读，在普通模式、长辈适老模式、视障读屏模式下均可使用。",
                    "开启后：长辈版每条新闻卡片都有播放、暂停、上一条、下一条按钮；关闭后按钮不发声。",
                    "系统读屏（TalkBack）自身的朗读不受此开关控制；盲聋兜底模式不启用任何语音。"
                ), listOf("知道了" to { }))
        })
        page.addView(ga)

        // 10.3 通知设置
        page.addView(LeanUi.groupTitle(c, "通知设置"))
        val gn = LeanUi.group(c)
        gn.addView(LeanUi.row(c, "通知权限",
            if (Notify.hasPermission(c)) "已开启" else "未开启 · 点此申请") {
            val act = c as? android.app.Activity
            if (act != null) Notify.ensurePermission(act)
            else h.note("请到播放页开启通知权限")
        })
        gn.addView(LeanUi.switchRow(c, "新闻推送",
            { if (Prefs.newsNotify()) "已开启（退到后台后推送）" else "关闭" }) {
            Prefs.setNewsNotify(!Prefs.newsNotify())
            val act = c as? android.app.Activity
            if (Prefs.newsNotify() && act != null) Notify.ensurePermission(act)
        })
        page.addView(gn)

        page.addView(LeanUi.groupTitle(c, "页面与显示"))
        val g1 = LeanUi.group(c)
        g1.addView(LeanUi.switchRow(c, "深色模式",
            { if (Prefs.isNight()) "已开启" else "关闭" }) { h.toggleNight() })
        g1.addView(LeanUi.switchRow(c, "动画效果",
            { if (Ui.Anim.enabled) "开" else "关（降级）" }) {
            Ui.Anim.enabled = !Ui.Anim.enabled
            Prefs.setAnim(Ui.Anim.enabled)
        })
        // 启动页与自检 / 双重认证 / 演示数据 / 视频源 / 在线服务器预留位
        // 仍是空壳占位，继续不摆进用户设置；调试统一去测试模式。
        g1.addView(LeanUi.row(c, "关于本应用") {
            c.startActivity(android.content.Intent(c, AboutActivity::class.java))
        })
        page.addView(g1)

        // 基础逻辑：未登录时退出登录 / 注销本地账号整块不渲染
        if (Account.isLoggedIn()) {
            val g2 = LeanUi.group(c)
            g2.addView(LeanUi.action(c, "退出登录") {
                confirmDanger(c, "退出登录") {
                    Account.logout()
                    h.note("已退出登录，账号资料保留，可用原密码再登")
                }
            })
            if (!Account.isOnline()) {
                g2.addView(LeanUi.hairline(c))
                g2.addView(LeanUi.action(c, "注销本地账号") {
                    confirmDanger(c, "注销本地账号") {
                        Account.erase()
                        h.note("本地账号已清除，请重新注册")
                    }
                })
            }
            page.addView(g2)
        }
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }

    /** 工具与状态页：抽屉「更多」的真实落点（之前错跳「消息」）。 */
    fun moreTools(h: Host): View {
        val c = h.ctx()
        val page = LeanUi.page(c)

        page.addView(LeanUi.groupTitle(c, "连接状态"))
        val g1 = LeanUi.group(c)
        g1.addView(LeanUi.row(c, "当前端点",
            if (Intranet.lanReachable) "内网直连" else "DDNS / 外网") { })
        g1.addView(LeanUi.row(c, "内网端点探测",
            "${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} · " +
                (if (Intranet.lastProbeMs >= 0) "${Intranet.lastProbeMs} ms" else "未测")) { })
        g1.addView(LeanUi.row(c, "8084 未能连接至内网",
            if (Intranet.lanReachable) "未触发" else "待判定") { })
        g1.addView(LeanUi.row(c, "在线服务器预留位",
            if (Prefs.serverConfigured()) "已配置" else "未配置") { })
        page.addView(g1)

        page.addView(LeanUi.groupTitle(c, "工具"))
        val g2 = LeanUi.group(c)
        g2.addView(LeanUi.row(c, "端口映射编辑", "28090 → 25564") { h.openTest() })
        g2.addView(LeanUi.row(c, "重跑自检", "满 10 秒") { h.note("自检会在下次启动时重跑") })
        g2.addView(LeanUi.row(c, "清空缓存", "本地条目与图片") { h.note("缓存为内存态，重启即清空") })
        page.addView(g2)

        page.addView(LeanUi.groupTitle(c, "关于"))
        val g3 = LeanUi.group(c)
        g3.addView(LeanUi.row(c, "拾闻 Classic", "${AppVer.DISPLAY} · 内网优先") {
            c.startActivity(android.content.Intent(c, AboutActivity::class.java))
        })
        g3.addView(LeanUi.row(c, "数据源列表", "4 个") { h.openList("virtual", "虚拟") })
        page.addView(g3)
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }


    fun notifications(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c)
        root.addView(Ui.section(c, "通知"))
        listOf(
            "启动自检完成" to "网络、设备能力与在线服务已检测",
            "离线模式" to "当前无法使用部分在线功能",
            "本地内容可用" to "国内/国外/虚拟栏目仍可浏览"
        ).forEach { (t, s) ->
            val card = Ui.card(c)
            card.addView(Ui.text(c, t, 14f, Ui.TEXT, true))
            card.addView(Ui.text(c, s, 12f, Ui.SUB))
            root.addView(card)
        }
        return static(Ui.scroll(c, root))
    }

    /** v1.0 2.3：危险操作二次确认，按钮文字与朗读都写全。 */
    fun confirmDanger(c: android.content.Context, action: String, onOk: () -> Unit) {
        val a = c as? android.app.Activity
        if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_ORANGE, "二次确认",
            listOf(Talk.dangerConfirm(action)),
            listOf("确认" to { onOk() }, "取消" to { }))
        A11y.announce(null, Talk.dangerConfirm(action))
    }

}
