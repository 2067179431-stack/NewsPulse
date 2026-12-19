package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 拾闻 4.0 主壳。
 *
 * 结构（严格对齐 4.0 设计稿）：
 *  - 顶部状态行：版本更新公告 + 三格信号 + 内网 / 服务；
 *  - 主标题栏：☰ · 拾闻 4.0 + 时间/模式 · 搜 / 铃 / 刷新；
 *  - 四栏首页：精选 / 虚拟 / 视频 / 迈进2027（左侧带闪烁 NEW）；
 *  - 底部四键：首页 / 直播 / 爆料 / 我的；
 *  - 抽屉：账户卡 + 10 个菜单项。
 */
class MainActivity : AppCompatActivity(), HomePages.Host {

    private lateinit var drawer: DrawerLayout
    private lateinit var content: FrameLayout
    private lateinit var warnBar: TextView
    private lateinit var stripHolder: LinearLayout
    private lateinit var navHolder: LinearLayout
    private var stripChips = LinkedHashMap<String, View>()
    private var drawerName: TextView? = null
    private var drawerSub: TextView? = null
    private var drawerLogin: TextView? = null
    private var drawerAvatar: ImageView? = null
    private var headerTime: TextView? = null

    private var refreshCard: LinearLayout? = null
    private var refreshRing: RingView? = null
    private var refreshTime: TextView? = null
    private var warnShowing = false

    private var page = "home"
    private var strip = "featured"
    private val pageViews = HashMap<String, View>()
    private val scrollMem = HashMap<String, Int>()
    private var restoreScrollY = 0
    private var shownKey: String? = null
    private var mineSigCache = ""
    private var lastBackAt = 0L
    private val main = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            main.postDelayed(this, 30_000L)
        }
    }
    /** 信号按延迟 + 内容可用性刷新后，同步更新顶部受限提示条。 */
    private val statusListener: (ServiceStatus.Snapshot) -> Unit = { _ ->
        main.post { syncWarnBar() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        page = intent.getStringExtra("page")?.takeIf {
            it == "home" || it == "live" || it == "tip" || it == "mine"
        } ?: "home"
        val savedStrip = savedInstanceState?.getString("strip")
        strip = if (savedStrip != null && HomeTabs.enabled().contains(savedStrip)) savedStrip else "featured"
        restoreScrollY = savedInstanceState?.getInt("scroll_y", 0) ?: 0

        drawer = DrawerLayout(this).apply {
            setBackgroundColor(Ui.pageBg)
            setScrimColor(0xB3000000.toInt())
            fitsSystemWindows = true
        }
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.pageBg)
            layoutParams = DrawerLayout.LayoutParams(
                DrawerLayout.LayoutParams.MATCH_PARENT, DrawerLayout.LayoutParams.MATCH_PARENT
            )
        }
        // 状态行（只在主壳里出现）
        mainCol.addView(StatusStripView(this).apply { start() })
        // 离线提醒条
        warnBar = TextView(this).apply {
            setTextColor(Ui.BLACK)
            textSize = 12.5f
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainCol.addView(warnBar)
        mainCol.addView(buildHeader())
        stripHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainCol.addView(stripHolder)
        content = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        mainCol.addView(content)
        navHolder = LinearLayout(this)
        mainCol.addView(navHolder)
        drawer.addView(mainCol)
        drawer.addView(buildDrawer(), DrawerLayout.LayoutParams(
            minOf((resources.displayMetrics.widthPixels * 0.82f).toInt(), Ui.dp(this, 320)),
            DrawerLayout.LayoutParams.MATCH_PARENT, GravityCompat.START
        ))
        setContentView(drawer)

        A11y.showSwitchNoticeIfAny(this)
        ServiceStatus.addListener(statusListener)
        applySelfCheckResult()
        updateClock()
        refreshHeader()

        NetworkWatcher.start(this) { online ->
            AppState.online = online
            if (!online) AppState.serviceOnline = false
            ServiceStatus.refresh(this, force = true)
            syncWarnBar()
            if (online) triggerRefresh()
        }
        drawer.addDrawerListener(object : DrawerLayout.DrawerListener {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) { }
            override fun onDrawerOpened(drawerView: View) { refreshHeader() }
            override fun onDrawerClosed(drawerView: View) { }
            override fun onDrawerStateChanged(newState: Int) { }
        })
        openPage(page)
        if (restoreScrollY > 0) {
            val y = restoreScrollY
            restoreScrollY = 0
            Ui.restoreScroll(content, y)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", page)
        outState.putString("strip", strip)
        outState.putInt("scroll_y", currentScrollY())
    }

    override fun onResume() {
        super.onResume()
        refreshHeader()
        main.removeCallbacks(clockTick)
        main.post(clockTick)
        AppState.online = NetworkWatcher.isOnline(this)
        syncWarnBar()
        ServiceStatus.refresh(this, force = true)
        // 4.0.13：只有账号/收藏等页面数据真的变了才重建「我的」；否则原样保留滚动和控件状态，
        // 避免从账户页/设置返回时整页重建导致跳回最上面。
        if (page == "mine") {
            val sig = mineSig()
            if (sig != mineSigCache) openPage("mine") else mineSigCache = sig
        }
    }

    private fun avatarSig(): String {
        val p = Prefs.avatarPath()
        if (p.isBlank()) return ""
        val f = java.io.File(p)
        return "$p:${f.lastModified()}:${f.length()}"
    }

    private fun mineSig(): String = listOf(
        Account.isLoggedIn(), Account.displayName(), Prefs.signature(), Prefs.avatarPreset(),
        avatarSig(), RssHub.favorites().size, Prefs.newsNotify(),
        Prefs.modeDetailLabel(), Prefs.modeAxisLabel(), Prefs.fontPercent(), Prefs.isNight(),
        Intranet.lanReachable
    ).joinToString("|")

    override fun onDestroy() {
        main.removeCallbacks(clockTick)
        ServiceStatus.removeListener(statusListener)
        NetworkWatcher.stop(this)
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawer(GravityCompat.START); return
        }
        if (page != "home") { openPage("home"); return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBackAt < 2000L) { Ui.exit(this); return }
        lastBackAt = now
    }

    // ---------- 顶栏 / 时间 / 抽屉 ----------

    private fun headerIcon(res: Int, desc: String, tint: Int = Ui.TEXT, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageResource(res)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 38), Ui.dp(this@MainActivity, 38)).apply {
                setMargins(Ui.dp(this@MainActivity, 1), 0, Ui.dp(this@MainActivity, 1), 0)
            }
            setPadding(Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8))
            background = Ui.shape(this@MainActivity, 0x00000000, 0, 19)
            isClickable = true; isFocusable = true
            contentDescription = desc
            setOnClickListener { Motion.pop(this); onClick() }
        }

    private fun buildHeader(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 6), Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 4))
        addView(headerIcon(R.drawable.ic_menu, "打开抽屉菜单") {
            drawer.openDrawer(GravityCompat.START)
        })
        val titleCol = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(Ui.dp(this@MainActivity, 8), 0, 0, 0)
            }
        }
        val titleRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(Ui.text(this@MainActivity, "拾闻", 22f, Ui.TEXT, true))
        titleRow.addView(Ui.text(this@MainActivity, "4.0", 13f, Ui.ACCENT, true).apply {
            setPadding(Ui.dp(this@MainActivity, 5), Ui.dp(this@MainActivity, 3), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.BOTTOM }
        })
        titleCol.addView(titleRow)
        headerTime = Ui.text(this@MainActivity, "", 10.5f, Ui.SUB).apply { maxLines = 1 }
        titleCol.addView(headerTime)
        addView(titleCol)
        addView(headerIcon(R.drawable.ic_search, "搜索") { openSearch() })
        addView(headerIcon(R.drawable.ic_bell, "通知") { openList("notifications", "通知") })
        addView(headerIcon(R.drawable.ic_refresh, "刷新当前栏目") { triggerRefresh() })
    }

    private fun updateClock() {
        val t = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())
        val mode = when {
            A11y.elderLayout() -> "长辈模式"
            ModeUi.blind() -> "视障读屏"
            else -> "标准模式"
        }
        headerTime?.text = "$t · $mode"
    }

    private fun buildDrawer(): ScrollView {
        val c = this
        val col = Ui.vertical(c).apply {
            setBackgroundColor(Ui.surface)
            setPadding(0, Ui.dp(c, 14), 0, Ui.dp(c, 20))
        }
        // 账户卡：头像与账户页、「我的」统一
        val card = V4.card(c, 14, 12, 6)
        val row = Ui.horizontal(c)
        drawerAvatar = Ui.avatarView(c, 44, Prefs.avatarPreset()).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)).apply {
                setMargins(0, 0, Ui.dp(c, 12), 0)
            }
            contentDescription = "头像"
        }
        row.addView(drawerAvatar)
        val info = Ui.vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        drawerName = Ui.text(c, "本地用户", 16f, Ui.TEXT, true)
        drawerSub = Ui.text(c, "未登录 · 账户信息", 11f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 3), 0, 0)
        }
        info.addView(drawerName); info.addView(drawerSub)
        row.addView(info)
        drawerLogin = V4.btnText(c, "登录", 12.5f, Ui.ACCENT, true).apply {
            background = Ui.shape(c, 0x00000000, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6))
            isClickable = true; isFocusable = true
            setOnClickListener { closeDrawer(); openAccount() }
        }
        row.addView(drawerLogin)
        card.addView(row)
        card.setOnClickListener { closeDrawer(); openAccount() }
        col.addView(card)

        col.addView(Ui.text(c, "菜单", 11.5f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 12), Ui.dp(c, 18), Ui.dp(c, 4))
        })

        fun item(title: String, sub: String, right: String = "", onClick: () -> Unit): LinearLayout {
            val r = V4.row(c, title, sub, rightText = right, onClick = onClick)
            r.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            return r
        }
        val list = Ui.vertical(c)
        list.addView(item("我的账户", "账户信息与安全") { closeDrawer(); openAccount() })
        list.addView(item("收藏", "已收藏的新闻") { closeDrawer(); openList("favorite", "我的收藏") })
        list.addView(item("消息", "未读通知与公告") { closeDrawer(); openList("message", "消息") })
        list.addView(item("更多工具", "连接状态与缓存") { closeDrawer(); openList("more", "更多工具") })
        list.addView(item("系统设置", "显示与朗读设置") { closeDrawer(); openList("settings", "显示与朗读设置") })
        list.addView(item("测试模式", "新闻源与直播源调试") { closeDrawer(); openTest() })
        list.addView(item("公告", "版本公告与停用说明", "查看") { closeDrawer(); showNotice() })
        list.addView(item("关于拾闻", "拾闻 4.0", AppVer.DISPLAY) { closeDrawer(); startActivity(Intent(c, AboutActivity::class.java)) })
        list.addView(item("夜间模式", "切换深色 / 浅色", if (Prefs.isNight()) "开" else "关") { closeDrawer(); switchNight() })
        list.addView(item("刷新当前页", "重新拉取当前栏目", "↻") { closeDrawer(); triggerRefresh() })
        col.addView(list)
        col.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), 0)
        })
        return ScrollView(c).apply {
            setBackgroundColor(Ui.surface)
            isFillViewport = true
            addView(col)
        }
    }

    private fun closeDrawer() {
        try { drawer.closeDrawer(GravityCompat.START) } catch (_: Exception) { }
    }

    private fun refreshHeader() {
        drawerAvatar?.let { Ui.bindAvatar(it, Prefs.avatarPreset()) }
        drawerName?.text = if (Account.isLoggedIn()) Account.displayName() else "本地用户"
        drawerSub?.text = if (Account.isLoggedIn()) Prefs.signature() else "未登录 · 账户信息"
        drawerLogin?.text = if (Account.isLoggedIn()) "账户" else "登录"
    }

    private fun showNotice() {
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "公告", listOf(
            "当前版本 ${AppVer.DISPLAY}（拾闻 4.0 正式版）。",
            "本版本停用时间将由在线服务下发；停用后部分在线功能可能无法使用，本地浏览与收藏仍可照常使用。"
        ), listOf("知道了" to { }))
    }

    // ---------- 自检 / 离线提醒 ----------

    private fun applySelfCheckResult() {
        AppState.online = !intent.getBooleanExtra("sc_offline", false)
        AppState.serverConfigured = !intent.getBooleanExtra("sc_no_server", true)
        AppState.degrade = intent.getBooleanExtra("sc_degrade", false)
        AppState.serviceOnline = intent.getBooleanExtra("sc_service", false)
        syncWarnBar()
    }

    private fun syncWarnBar() {
        val snap = ServiceStatus.current
        val bars = AppState.signalBars()
        val text: String
        var severe = false
        when {
            !AppState.online -> { text = "当前无法连接至在线服务 · 已进入离线模式"; severe = true }
            AppState.degrade -> text = "部分功能暂不可用 · 已进入降级模式"
            snap.checked && snap.service && bars == 2 -> text = "在线服务部分功能受限 · 内网直播不受影响"
            snap.checked && snap.service && bars == 1 -> {
                text = "当前无法连接至在线服务 · 仅基础功能可用，内网直播不受影响"; severe = true
            }
            else -> text = ""
        }
        if (text.isEmpty()) {
            if (warnShowing) {
                warnShowing = false
                Ui.collapseOut(warnBar)
            }
            return
        }
        warnBar.text = text
        warnBar.setTextColor(if (severe) Ui.WHITE else 0xFF3B2A00.toInt())
        warnBar.background = Ui.shape(this, if (severe) 0xFFD64545.toInt() else 0xFFF3BE3F.toInt(), 0, 0)
        warnBar.contentDescription = text
        if (!warnShowing) {
            warnShowing = true
            Ui.slideDownIn(warnBar)
        }
        warnBar.visibility = View.VISIBLE
    }

    private fun attachRefreshCard() {
        val (card, ring, time) = RefreshHeader.build(this)
        refreshCard = card
        refreshRing = ring
        refreshTime = time
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        lp.topMargin = Ui.dp(this, 8)
        card.layoutParams = lp
        card.visibility = View.GONE
        card.alpha = 0f
        content.addView(card)
    }

    private var refreshHide: Runnable? = null

    private fun showRefreshCard() {
        val card = refreshCard ?: return
        refreshHide?.let { card.removeCallbacks(it) }
        val alreadyVisible = card.visibility == View.VISIBLE && card.alpha >= 0.99f
        card.animate().cancel()
        card.scaleX = 1f; card.scaleY = 1f
        card.visibility = View.VISIBLE
        refreshRing?.start()
        if (alreadyVisible) { card.alpha = 1f; return }
        Ui.fadeIn(card, 220L)
    }

    private fun finishRefreshCard() {
        val card = refreshCard ?: return
        Prefs.setLastRefresh(System.currentTimeMillis())
        refreshTime?.text = RefreshHeader.timeText(Prefs.lastRefresh())
        val hide = Runnable {
            Ui.fadeOut(card, 420L) {
                card.visibility = View.GONE
                refreshRing?.stop()
            }
        }
        refreshHide = hide
        card.postDelayed(hide, 900L)
    }

    private fun triggerRefresh() {
        val first = if (content.childCount > 0) content.getChildAt(0) else null
        val swipe = first as? SwipeRefreshLayout
        if (swipe == null) {
            // 设置 / 我的等静态页：原地重建，滚动位置由 openPage 记忆还原
            openPage(page)
            Dialogs.toast(this, "已刷新当前页面")
            return
        }
        val r = swipe.tag as? HomePages.Refresher
        showRefreshCard()
        var done = false
        val finish = {
            if (!done) {
                done = true
                swipe.isRefreshing = false
                AppState.online = NetworkWatcher.isOnline(this)
                if (!AppState.online) AppState.serviceOnline = false
                syncWarnBar()
                finishRefreshCard()
            }
        }
        val timeout = Runnable { finish() }
        swipe.postDelayed(timeout, 18_000L)
        val onData: () -> Unit = {
            swipe.removeCallbacks(timeout)
            finish()
        }
        if (r != null) r.reload(onData) else onData()
    }

    // ---------- 四栏切换 ----------

    private fun paintStripChips() {
        stripHolder.removeAllViews()
        stripChips.clear()
        val enabled = HomeTabs.enabled()
        if (strip !in enabled) strip = "featured"
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 4),
                Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 6))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        enabled.forEach { id ->
            val active = strip == id
            val chip: View
            if (id == "2027") {
                val chip27 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = if (active) Ui.shape(this@MainActivity, Ui.accentFill, 0, 18)
                    else Ui.shape(this@MainActivity, 0x00000000, Ui.STROKE, 18, 1)
                    setPadding(Ui.dp(this@MainActivity, 10), Ui.dp(this@MainActivity, 6),
                        Ui.dp(this@MainActivity, 14), Ui.dp(this@MainActivity, 6))
                    minimumHeight = Ui.dp(this@MainActivity, 36)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this@MainActivity, 36)
                    ).apply { setMargins(0, 0, Ui.dp(this@MainActivity, 8), 0) }
                    isClickable = true; isFocusable = true
                    contentDescription = "迈进2027，新功能"
                    setOnClickListener { Motion.pop(this); switchStrip("2027") }
                }
                chip27.addView(V4.blinkTag(this@MainActivity, "NEW", 0xFFFF7A45.toInt()))
                chip27.addView(Ui.text(this@MainActivity, "迈进2027", 13.5f,
                    if (active) Ui.WHITE else Ui.SUB, active).apply {
                    setPadding(Ui.dp(this@MainActivity, 5), 0, 0, 0)
                })
                chip = chip27
            } else {
                val label = HomeTabs.label(id)
                val c = V4.chip(this@MainActivity, label, active) { switchStrip(id) }
                c.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this@MainActivity, 36)
                ).apply { setMargins(0, 0, Ui.dp(this@MainActivity, 8), 0) }
                c.contentDescription = label + if (active) "，当前栏目" else "，切换栏目"
                chip = c
            }
            stripChips[id] = chip
            row.addView(chip)
        }
        val scroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(row)
        }
        outer.addView(scroll)
        // 右侧固定「栏目设置」按钮：选择开通/关闭哪些栏目
        val tune = ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_grid1)
            setColorFilter(Ui.TEXT)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 36), Ui.dp(this@MainActivity, 36))
            setPadding(Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8),
                Ui.dp(this@MainActivity, 8), Ui.dp(this@MainActivity, 8))
            background = Ui.shape(this@MainActivity, Ui.surface, Ui.STROKE, 12, 1)
            isClickable = true; isFocusable = true
            contentDescription = "栏目设置，选择首页显示哪些栏目"
            setOnClickListener {
                Motion.pop(this)
                HomeTabs.showPicker(this@MainActivity) {
                    if (!HomeTabs.enabled().contains(strip)) {
                        strip = "featured"
                        shownKey = null
                        openPage("home")
                    } else {
                        paintStripChips()
                    }
                }
            }
        }
        outer.addView(tune)
        stripHolder.addView(outer)
    }

    private fun homeStripView(which: String): View = when (which) {
        // 4.0.6：精选必须回到 4.0.4 那套首页（大图、要闻、分区），不能走通用分类页
        "featured" -> HomePages.featured(this)
        "virtual" -> HomePages.virtual(this)
        "video" -> HomePages.video(this)
        "2027" -> NewYear2027.strip(this)
        "live" -> HomePages.liveChannels(this)
        "audio" -> HomePages.audio(this)
        "tip" -> HomePages.simpleList(this, HomePages.KIND_TIP)
        "favorite" -> HomePages.favorite(this)
        "mine" -> HomePages.mine(this)
        else -> HomeTabs.item(which)?.let { HomePages.category(this, it) } ?: HomePages.featured(this)
    }

    private fun switchStrip(id: String) {
        if (!HomeTabs.enabled().contains(id)) return
        strip = id
        paintStripChips()
        // 读屏与长辈模式都要听得见「切到哪一栏了」
        val it = HomeTabs.item(id)
        if (it != null) {
            A11y.announce(null, "已切换到" + it.label + "栏目" +
                if (it.desc.isNotBlank()) "，" + it.desc else "")
        }
        if (page == "home") {
            // 切换到已缓存的其它栏目时强制重建一次，避免沿用上一栏的 SwipeRefresh 状态
            if (shownKey == "home:$id") shownKey = null
            openPage("home")
        }
    }

    // ---------- 页面管理 ----------

    private fun cacheKey(id: String): String = if (id == "home") "home:$strip" else id

    /** 找当前页最外层 ScrollView（SwipeRefreshLayout 包着的也算）。 */
    private fun findScroll(v: View?): ScrollView? {
        if (v is ScrollView) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val hit = findScroll(v.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun currentScrollY(): Int {
        if (shownKey == null || content.childCount == 0) return 0
        val sv = findScroll(content.getChildAt(0)) ?: return 0
        return if (sv.height > 0) sv.scrollY else 0
    }

    private fun openPage(id: String) {
        val key = cacheKey(id)
        val same = shownKey == key && content.childCount > 0
        val topChild = if (content.childCount > 0) content.getChildAt(0) else null
        // 离开/重建前记住当前页滚动位置；回来时按 key 还原，不再「点一下就弹回最上面」。
        // 注意：同 key 的非下拉刷新页（如「我的」从账户页返回时）也会重建，同样要先记。
        val earlyRefresh = same && topChild is SwipeRefreshLayout
        if (!earlyRefresh && shownKey != null && topChild != null) {
            val sv = findScroll(topChild)
            if (sv != null && sv.height > 0) scrollMem[shownKey!!] = sv.scrollY
        }
        val returning = shownKey == key
        shownKey = key
        page = id
        stripHolder.visibility = if (id == "home") View.VISIBLE else View.GONE
        if (id == "home") paintStripChips()
        // 底部四键
        navHolder.removeAllViews()
        navHolder.addView(V4.bottomNav(this, if (id == "home") "home" else id) { picked ->
            if (picked == "home") openPage("home") else openPage(picked)
        })

        if (same && content.getChildAt(0) is SwipeRefreshLayout) {
            triggerRefresh()
            return
        }
        val cacheable = (id == "home" || id == "live" || id == "tip") && !A11y.elderLayout()
        val cached = if (cacheable) pageViews[key] else null
        val shown: View = if (cached != null) cached else {
            val view: View = buildPage()
            val pageRefresher = HomePages.refresher(view)
            val swipeEnabled = (id == "home" || id == "live" || id == "tip") && !A11y.elderLayout()
            val made: View = if (swipeEnabled) {
                SwipeRefreshLayout(this).apply {
                    tag = pageRefresher
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    setColorSchemeColors(Ui.ACCENT)
                    setProgressBackgroundColorSchemeColor(Ui.surface)
                    addView(view)
                    setOnRefreshListener { triggerRefresh() }
                }
            } else {
                view.apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            }
            if (cacheable) pageViews[key] = made
            made
        }
        content.removeAllViews()
        content.addView(shown)
        attachRefreshCard()
        if (!same && !returning) Ui.enterPage(content, 240L, key)
        else {
            content.animate().cancel()
            content.alpha = 1f; content.translationY = 0f
        }
        val savedY = scrollMem[key] ?: 0
        if (id == "mine") mineSigCache = mineSig()
        Ui.restoreScroll(shown, savedY)
    }

    private fun buildPage(): View {
        // 单个栏目构建失败不许把整个首页带崩：记日志、给一张能继续用的错误卡
        return try { buildPageInner() } catch (t: Throwable) {
            DebugLog.e("PAGE", "构建页面失败 page=$page strip=$strip", t)
            errorPage(t)
        }
    }

    private fun errorPage(t: Throwable): View {
        val c = this as Context
        val box = Ui.vertical(c).apply { setPadding(Ui.dp(c, 16), Ui.dp(c, 24), Ui.dp(c, 16), Ui.dp(c, 16)) }
        box.addView(Ui.text(c, "这个栏目刚出了问题", 20f, Ui.TEXT, true))
        box.addView(Ui.text(c, (t.message ?: t.javaClass.simpleName), 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 12))
        })
        box.addView(V4.primaryButton(c, "重试") { shownKey = null; openPage(page) })
        box.addView(V4.outlineButton(c, "回精选") {
            strip = "featured"; shownKey = null; openPage("home")
        }.apply { setPadding(0, Ui.dp(c, 8), 0, 0) })
        return Ui.scroll(c, box)
    }

    private fun buildPageInner(): View {
        if (A11y.elderLayout()) {
            return ElderPages.home(this, { e -> openDetail(e) }) { triggerRefresh() }
        }
        return when (page) {
            "home" -> homeStripView(strip)
            "live" -> HomePages.liveChannels(this)
            "tip" -> HomePages.simpleList(this, HomePages.KIND_TIP)
            "mine" -> HomePages.mine(this)
            "message" -> HomePages.message(this)
            "favorite" -> HomePages.favorite(this)
            "settings" -> HomePages.settings(this)
            "notifications" -> HomePages.notifications(this)
            "more" -> HomePages.moreTools(this)
            else -> HomePages.featured(this)
        }
    }

    // ---------- 交互 ----------

    private fun openSearch() {
        startActivity(Intent(this, SearchActivity::class.java))
    }

    private fun switchNight() {
        Theme.toggle(this)
    }

    private fun showLoginDialog() { launchAccount() }

    private fun launchAccount() {
        startActivity(Intent(this, AccountActivity::class.java))
    }

    // ---------- HomePages.Host ----------

    override fun ctx(): Context = this
    override fun openList(kind: String, title: String) {
        val i = Intent(this, ListActivity::class.java)
        i.putExtra("kind", kind); i.putExtra("title", title)
        startActivity(i)
    }
    override fun openDetail(e: Entry) {
        val i = Intent(this, DetailActivity::class.java)
        Entry.putInto(i, e)
        startActivity(i)
    }
    override fun note(msg: String) { if (msg.isNotBlank()) Dialogs.toast(this, msg) }
    override fun openLogin() { showLoginDialog() }
    override fun openAccount() { launchAccount() }
    override fun switchTab(id: String) {
        if (page == "home") switchStrip(id)
        else { strip = id; openPage("home") }
    }

    override fun openTest() {
        Dialogs.password(this) {
            startActivity(Intent(this, TestModeActivity::class.java))
        }
    }
    override fun toggleNight() { switchNight() }
    override fun openNotifications() { openList("notifications", "通知") }
    override fun refreshPage() { openPage(page) }
}