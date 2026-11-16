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

        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.domestic { domestic, _ ->
                NewsSources.world { world, _ ->
                    val all = (domestic + world).distinctBy { it.id }
                    carouselBox.removeAllViews()
                    carouselBox.addView(
                        Ui.carousel(c, all.take(3)) { h.openDetail(it) }
                    )
                    domesticBox.fill(domestic.take(5))
                    worldBox.fill(world.take(5))
                    ticker.submit(all.take(5))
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

        val fill: (List<Entry>) -> Unit = { list ->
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

        val box = SectionBox(wrap, fill)
        val actions = Ui.actionRow(c, { box.onRefresh?.invoke() }, { h.openList(kind, title) })
        wrap.addView(actions)
        return box
    }

    // ---------- 首页 · 虚拟（IMG团队网站） ----------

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

        val reload: ((() -> Unit) -> Unit) = { onDone ->
            NewsSources.virtual(c) { list, _ ->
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

        val reload = {
            val items = VideoSources.entries()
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
        val reload = {
            val list = if (kind == KIND_LIVE) NewsSources.live() else NewsSources.tip()
            rows.removeAllViews()
            list.forEach { e -> rows.addView(Ui.newsRow(c, e) { h.openDetail(it) }) }
            Ui.stagger(rows, 50L)
        }
        root.addView(Ui.actionRow(c, { reload(); h.note("已刷新") },
            { h.openList(kind, titleFor(kind)) }))
        reload()
        return attach(Ui.scroll(c, root), Refresher { onDone -> reload(); onDone() })
    }

    // ---------- 我的 / 消息 / 收藏 / 设置 / 通知 ----------

    /**
     * 直播页（v18）：音频 3 卡 + 视频 3 卡，点卡片直接进详情页。
     * 状态来自 LiveProbe 真拉 m3u8 + 分片：直播中 / 未开播 / 不可达 / 检测中，
     * 不再「端口通就显示在播」。
     */
    fun liveChannels(h: Host): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24)) }
        val audioBox = Ui.vertical(c)
        val videoBox = Ui.vertical(c)
        val status = Ui.text(c, "", 11f, Ui.SUB)
        val states = java.util.concurrent.ConcurrentHashMap<String, LiveProbe.Result>()

        fun channelCard(ch: LiveSources.Channel): View {
            val r = LiveSources.resolve(c, ch)
            val st = states[ch.id] ?: LiveProbe.Result(
                if (!ch.enabled) LiveProbe.State.OFFLINE else LiveProbe.State.CHECKING,
                if (!ch.enabled) "暂未接入" else "正在检测直播流…"
            )
            val card = Ui.card(c, 10)
            card.addView(Ui.text(c, ch.name, 15f,
                if (ch.enabled) Ui.TEXT else Ui.SUB, true))
            card.addView(Ui.text(c, ch.typeLabel() + " · M3U8", 11f, Ui.SUB))
            val label = if (!ch.enabled) "暂未接入"
                else if (!r.ok) "暂无外网入口"
                else st.label() + if (r.viaLan) " · 内网直连" else " · DDNS"
            card.addView(Ui.text(c, label, 12f, when {
                !ch.enabled -> Ui.SUB
                !r.ok -> Ui.ORANGE
                st.state == LiveProbe.State.LIVE -> Ui.GREEN
                st.state == LiveProbe.State.OFFLINE -> Ui.ORANGE
                st.state == LiveProbe.State.UNREACHABLE -> 0xFFEF5350.toInt()
                else -> Ui.SUB
            }))
            if (ch.enabled) {
                card.addView(Ui.text(c, "点击查看详情与实时延迟  ›", 11f, Ui.BRAND).apply {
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
            status.text = if (Intranet.lanReachable)
                "当前端点：内网直连 · 富士专网可达"
            else
                "当前端点：DDNS / 外网 · 未检测到内网"
        }

        fun probe(onDone: (() -> Unit)? = null) {
            states.clear()
            paint()
            val targets = LiveSources.all().filter { ch ->
                ch.enabled && LiveSources.resolve(c, ch).ok
            }
            if (targets.isEmpty()) {
                onDone?.invoke()
                return
            }
            val left = java.util.concurrent.atomic.AtomicInteger(targets.size)
            targets.forEach { ch ->
                val url = LiveSources.resolve(c, ch).url
                LiveProbe.check(url) { r ->
                    states[ch.id] = r
                    paint()
                    if (left.decrementAndGet() == 0) onDone?.invoke()
                }
            }
        }

        root.addView(Ui.section(c, "音频直播 · 3"))
        root.addView(audioBox)
        root.addView(Ui.section(c, "视频直播 · 3"))
        root.addView(videoBox)
        root.addView(status)
        root.addView(Ui.button(c, "刷新直播状态（重新检测是否开播）") {
            Intranet.detect(c) { probe() }
        }.apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 42)
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 6))
            layoutParams = lp
            gravity = Gravity.CENTER
        })
        probe()
        return attach(Ui.scroll(c, root), Refresher { onDone ->
            Intranet.detect(c) { probe(onDone) }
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
        page.addView(hero)

        // 资料卡（沿用真机截图那五行的信息）
        val info = LeanUi.group(c)
        info.addView(Ui.text(c, Account.displayName(), 18f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, Prefs.signature(), 12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 3), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, "账号编号  " + Prefs.accAccount(), 12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), 0)
        })
        val uuid = Prefs.accUuid()
        info.addView(Ui.text(c, "UUID  " + (if (uuid.isBlank()) "发行中…" else uuid),
            12f, Ui.BRAND).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 3), Ui.dp(c, 16), 0)
        })
        info.addView(Ui.text(c, if (Account.isLoggedIn()) "已登录 · 本地测试账号" else "未登录",
            11f, LeanUi.actionGreen).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 12))
        })
        page.addView(info)

        // 大卡片列表：7 行，2FA 不在这一页
        val card = LeanUi.fusionCard(c)
        val rows = listOf(
            Triple(R.drawable.ic_user_line, "账户信息 · 头像与墙纸", "更换默认款或上传自定义"),
            Triple(R.drawable.ic_message_line, "编辑个性签名", "写点什么吧"),
            Triple(R.drawable.ic_star_line, "我的收藏", "${RssHub.favorites().size} 条"),
            Triple(R.drawable.ic_message_line, "消息", "未读通知"),
            Triple(R.drawable.ic_settings_line, "设置", "页面与开关"),
            Triple(R.drawable.ic_moon_line, "夜间模式", if (Prefs.isNight()) "已开启" else "关闭"),
            Triple(R.drawable.ic_lock, "测试模式", "独立页面 · np@2019")
        )
        val actions: List<() -> Unit> = listOf(
            { h.openAccount() },
            { h.note("在账户信息页可编辑个性签名") },
            { h.openList("favorite", "我的收藏") },
            { h.openList("message", "消息") },
            { h.openList("settings", "设置") },
            { h.toggleNight() },
            { h.openTest() }
        )
        rows.forEachIndexed { idx, (icon, title, sub) ->
            card.addView(LeanUi.fusionRow(c, icon, title, sub, actions[idx]))
            if (idx != rows.lastIndex) card.addView(LeanUi.fusionDivider(c))
        }
        page.addView(card)
        page.addView(LeanUi.footer(c, "拾闻 Classic v2.4 · 离线优先"))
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
        root.addView(Ui.section(c, "消息"))
        listOf(
            "系统通知" to "启动自检与降级状态会在这里留痕",
            "账号消息" to "在线服务预留位，暂无消息",
            "订阅更新" to "联网刷新后显示更新条数"
        ).forEach { (t, s) ->
            val card = Ui.card(c)
            card.addView(Ui.text(c, t, 14f, Ui.TEXT, true))
            card.addView(Ui.text(c, s, 12f, Ui.SUB))
            root.addView(card)
        }
        return static(Ui.scroll(c, root))
    }

    /**
     * 设置页（v19）：借鉴网易云设置页的减法语言 ——
     * 半透明分组块、偏大偏粗白字、右侧一个细箭头，无左图标、无成片副标题、无行分隔线。
     */
    fun settings(h: Host): View {
        val c = h.ctx()
        val page = LeanUi.page(c)

        page.addView(LeanUi.groupTitle(c, "账号"))
        val g0 = LeanUi.group(c)
        g0.addView(LeanUi.row(c, "账号与安全",
            if (Account.isLoggedIn()) "已登录" else "未登录") { h.openAccount() })
        page.addView(g0)

        page.addView(LeanUi.groupTitle(c, "页面与开关"))
        val g1 = LeanUi.group(c)
        g1.addView(LeanUi.row(c, "纯深色模式",
            if (Prefs.isNight()) "已开启" else "关闭") { h.toggleNight() })
        g1.addView(LeanUi.row(c, "动画效果",
            if (Ui.Anim.enabled) "开" else "关（降级）") {
            Ui.Anim.enabled = !Ui.Anim.enabled
            Prefs.setAnim(Ui.Anim.enabled)
            h.note("已切换，返回本页可看到新状态")
        })
        g1.addView(LeanUi.row(c, "启动页与自检",
            if (Prefs.splashEnabled()) "开" else "关") {
            Prefs.setSplash(!Prefs.splashEnabled())
            h.note("已切换，下次启动生效")
        })
        g1.addView(LeanUi.row(c, "双重认证（TOTP）",
            if (AppState.twoFactorAvailable())
                (if (Prefs.totpEnabled()) "已启用" else "未开启") else "离线不可用") {
            if (AppState.twoFactorAvailable()) {
                c.startActivity(android.content.Intent(c, TwoFactorActivity::class.java))
            } else {
                h.note("仅在线模式可用；可从测试模式旁路预览")
            }
        })
        g1.addView(LeanUi.row(c, "演示数据",
            if (Prefs.demoMode()) "开" else "关") {
            Prefs.setDemo(!Prefs.demoMode())
            h.note("已切换，下拉刷新后生效")
        })
        g1.addView(LeanUi.row(c, "视频源（测试项目）",
            "${VideoSources.all().size} 个") { h.openTest() })
        g1.addView(LeanUi.row(c, "在线服务器预留位",
            if (Prefs.serverConfigured()) "已配置" else "未配置") {
                h.note("在线服务器预留位为空，接入本地服务后在此显示状态")
            })
        g1.addView(LeanUi.row(c, "关于本应用") {
            c.startActivity(android.content.Intent(c, AboutActivity::class.java))
        })
        page.addView(g1)

        
        val g2 = LeanUi.group(c)
        g2.addView(LeanUi.action(c, "退出登录") {
            Account.logout()
            h.note("已退出登录，账号资料保留，可用原密码再登")
        })
        g2.addView(LeanUi.hairline(c))
        g2.addView(LeanUi.action(c, "注销本地账号") {
            Account.erase()
            h.note("本地账号已清除，请重新注册")
        })
        page.addView(g2)
        page.addView(LeanUi.footer(c, "拾闻 Classic v2.4 · 纯深色 · 离线优先"))
        return Ui.scroll(c, page)
    }

    /** 工具与状态页：抽屉「更多」的真实落点（之前错跳「消息」）。 */
    fun moreTools(h: Host): View {
        val c = h.ctx()
        val page = LeanUi.page(c)

        page.addView(LeanUi.groupTitle(c, "连接状态"))
        val g1 = LeanUi.group(c)
        g1.addView(LeanUi.row(c, "当前端点",
            if (Intranet.lanReachable) "内网直连 · 富士专网" else "DDNS / 外网") { })
        g1.addView(LeanUi.row(c, "专网敲门",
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
        g3.addView(LeanUi.row(c, "拾闻 Classic", "v2.4 · 内网优先") {
            c.startActivity(android.content.Intent(c, AboutActivity::class.java))
        })
        g3.addView(LeanUi.row(c, "数据源列表", "4 个") { h.openList("virtual", "虚拟") })
        page.addView(g3)
        page.addView(LeanUi.footer(c, "拾闻 Classic v2.4 · 离线优先"))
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
}
