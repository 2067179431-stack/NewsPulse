package com.newspulse.classic

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * 主界面（一套 UI）：
 *  顶栏 三横 / 搜索（居中）/ 铃铛通知 / 夜间模式
 *  橙警示条（自检结果自动填）
 *  首页三栏 精选 / 虚拟 / 视频
 *  底四键 首页 / 直播 / 爆料 / 我的
 *  抽屉 账号栏 + 消息/收藏/更多/设置/测试模式
 *
 * 测试模式是另一个独立 Activity（纯黑调试台），不在本套 UI 里。
 */
class MainActivity : AppCompatActivity(), HomePages.Host {

    private lateinit var drawer: DrawerLayout
    private lateinit var content: FrameLayout
    private lateinit var warnBar: TextView
    private lateinit var tabstrip: LinearLayout
    private lateinit var nightBtn: ImageButton
    private lateinit var headerNick: TextView
    private lateinit var headerSign: TextView
    private lateinit var headerLogin: TextView
    private lateinit var headerAvatar: ImageView

    private var refreshCard: LinearLayout? = null
    private var refreshRing: RingView? = null
    private var refreshTime: TextView? = null
    private var warnShowing = false

    private val bottomTabs = LinkedHashMap<String, View>()
    private val stripTabs = LinkedHashMap<String, TextView>()

    private var page = "home"
    private var strip = "featured"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        setContentView(R.layout.activity_main)
        A11y.showSwitchNoticeIfAny(this)
        // v3.2：长辈 / 盲人菜单点「新闻」「直播」时带 page，以前没读，一律回首页
        page = intent.getStringExtra("page")?.takeIf {
            it == "home" || it == "live" || it == "tip" || it == "mine"
        } ?: "home"

        drawer = findViewById(R.id.drawer)
        content = findViewById(R.id.content)
        warnBar = findViewById(R.id.warn_bar)
        tabstrip = findViewById(R.id.tabstrip)
        nightBtn = findViewById(R.id.btn_night)
        headerNick = findViewById(R.id.header_nick)
        headerSign = findViewById(R.id.header_sign)
        headerLogin = findViewById(R.id.header_login)
        headerAvatar = findViewById(R.id.header_avatar)

        bottomTabs["home"] = findViewById(R.id.tab_home)
        bottomTabs["live"] = findViewById(R.id.tab_live)
        bottomTabs["tip"] = findViewById(R.id.tab_tip)
        bottomTabs["mine"] = findViewById(R.id.tab_mine)
        bottomTabs.forEach { (id, v) -> v.setOnClickListener { openPage(id) } }
        if (A11y.elderLayout()) {
            // v1.0 2.1：图标 48dp、文字 16sp、去掉未读红点
            bottomTabs.forEach { (_, v) ->
                v.minimumHeight = Ui.dp(this, 56)
                if (v is android.view.ViewGroup) {
                    for (i in 0 until v.childCount) {
                        val child = v.getChildAt(i)
                        if (child is android.widget.TextView) child.textSize = 16f
                        if (child is android.widget.ImageView) {
                            val lp = child.layoutParams
                            lp.width = Ui.dp(this, 48); lp.height = Ui.dp(this, 48)
                            child.layoutParams = lp
                        }
                    }
                }
            }
        }

        stripTabs["featured"] = findViewById(R.id.tab_featured)
        stripTabs["virtual"] = findViewById(R.id.tab_virtual)
        stripTabs["video"] = findViewById(R.id.tab_video)
        stripTabs.forEach { (id, v) -> v.setOnClickListener { switchStrip(id) } }

        findViewById<ImageButton>(R.id.btn_menu).setOnClickListener {
            drawer.openDrawer(GravityCompat.START)
        }
        findViewById<View>(R.id.search_box).setOnClickListener { openSearch() }
        findViewById<ImageButton>(R.id.btn_bell).setOnClickListener {
            openList("notifications", "通知")
        }
        nightBtn.setOnClickListener { switchNight() }
        headerLogin.setOnClickListener { showLoginDialog() }

        findViewById<View>(R.id.menu_message).setOnClickListener { go("message") }
        findViewById<View>(R.id.menu_favorite).setOnClickListener { go("favorite") }
        findViewById<View>(R.id.menu_more).setOnClickListener { go("more") }
        // 系统设置直接进独立设置页，不再套主壳、不再弹「首页/直播/爆料/我的」那一层
        findViewById<View>(R.id.menu_settings).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, ListActivity::class.java)
                .putExtra("kind", "settings").putExtra("title", "系统设置"))
        }
        findViewById<View>(R.id.menu_notice).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "公告",
                listOf(
                    "当前版本 ${AppVer.DISPLAY}。",
                    "本版本停用时间将由在线服务下发；停用后部分在线功能可能无法使用，本地浏览与收藏仍可照常使用。"
                ), listOf("知道了" to { }))
        }
        findViewById<View>(R.id.menu_test).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            openTest()
        }
        findViewById<View>(R.id.menu_about).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<View>(R.id.tool_night).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            switchNight()
        }
        findViewById<View>(R.id.tool_home).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            openPage("home")
        }
        findViewById<View>(R.id.tool_about).setOnClickListener {
            drawer.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, AboutActivity::class.java))
        }

        updateNightIcon()
        refreshHeader()
        // v3.8.20：状态行由 A11y.attach 统一挂载，仅标准版 / 长辈版存在。
        // 主壳走上面预留的 status_strip_slot，顶栏原控件一个不动。
        applySelfCheckResult()

        NetworkWatcher.start(this) { online ->
            AppState.online = online
            if (!online) AppState.serviceOnline = false
            // v3.8.19：恢复联网立刻重判在线服务，修「断过一次就永远红」
            ServiceStatus.refresh(this, force = true)
            syncWarnBar()
            if (online) triggerRefresh()   // 恢复联网 → 原地更新列表，不清空旧数据
        }

        openPage(intent.getStringExtra("page")
            ?: savedInstanceState?.getString("page")
            ?: "home")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", page)
    }

    override fun onResume() {
        super.onResume()
        // 账户信息 / 头像 / 墙纸在别的页面改完，回来立刻同步，不再各判各的
        refreshHeader()
        AppState.online = NetworkWatcher.isOnline(this)
        syncWarnBar()
        // 登录 / 改完账户资料回来，我的页立刻重建，不再停留在旧状态
        if (page == "mine") openPage("mine")
    }

    override fun onDestroy() {
        NetworkWatcher.stop(this)
        super.onDestroy()
    }

    private var lastBackAt = 0L

    /** 首页连续两次返回即退出：2 秒窗口，全程不弹任何系统提示或 Toast。 */
    override fun onBackPressed() {
        if (drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawer(GravityCompat.START); return
        }
        if (page != "home") { openPage("home"); return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBackAt < 2000L) { Ui.exit(this); return }
        lastBackAt = now
    }

    // ---------- 自检结果 + 运行中网络状态 → 状态条动态显隐 ----------

    private fun applySelfCheckResult() {
        AppState.online = !intent.getBooleanExtra("sc_offline", false)
        AppState.serverConfigured = !intent.getBooleanExtra("sc_no_server", true)
        AppState.degrade = intent.getBooleanExtra("sc_degrade", false)
        AppState.serviceOnline = intent.getBooleanExtra("sc_service", false)
        syncWarnBar()
    }

    /**
     * 断网 / 服务器未配置 / 兼容问题 → 显示；联网且无问题 → 撤下。
     * 每次网络变化、下拉刷新、回到前台都会重判，显隐都走动画。
     */
    private fun syncWarnBar() {
        val text: String
        val color: Int
        when {
            !AppState.online -> {
                text = "注意:当前处于离线模式 部分功能将不可用 请您留意"
                color = Ui.ORANGE
            }
            // 服务器预留位为空不算异常：有网就撤下，别常驻一条黄条
            !Intranet.lanReachable && AppState.online -> {
                text = "未连接至内网 部分服务将走外网 请您留意"
                color = Ui.YELLOW
            }
            AppState.degrade -> {
                text = SelfCheck.TXT_DEGRADE
                color = Ui.YELLOW
            }
            else -> { text = ""; color = Ui.ORANGE }
        }
        if (text.isEmpty()) {
            if (warnShowing) {
                warnShowing = false
                Ui.collapseOut(warnBar)
            }
            return
        }
        warnBar.text = text
        warnBar.setBackgroundColor(color)
        warnBar.setTextColor(Ui.BLACK)
        if (!warnShowing) {
            warnShowing = true
            Ui.slideDownIn(warnBar)
        }
    }

    /** 每次重建页面后，把「圆形加载 + 上次刷新时间」卡片叠回 content 顶层。 */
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
        card.scaleX = 1f
        card.scaleY = 1f
        card.visibility = View.VISIBLE
        refreshRing?.start()
        // 内容可以反复刷新，但卡片已经在场就不重播一次淡入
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

    /**
     * 下拉刷新真正做的事：不重建 View 树，只调页面注册的 Refresher 重新拉数据。
     * 旧数据一直留着，等异步回调回来才原地替换容器；刷新环也因此只在数据回来后才收。
     * 15 秒超时兜底，防止某个源卡住让圈一直转。
     */
    private fun triggerRefresh() {
        val swipe = content.getChildAt(0) as? SwipeRefreshLayout ?: return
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
        swipe.postDelayed(timeout, 15_000L)
        val onData: () -> Unit = {
            swipe.removeCallbacks(timeout)
            finish()
        }
        if (r != null) r.reload(onData) else onData()
    }

    // ---------- 导航 ----------

    private fun go(id: String) {
        drawer.closeDrawer(GravityCompat.START)
        openPage(id)
    }

    /**
     * v3.4.3：主内容页（首页 / 直播 / 爆料）建一次就缓存复用。
     * 之前每次点底部 Tab 或切栏目都 buildPage() 重建整棵 View 树，
     * 轮播跳回第一张、字幕条重置、滚动位置丢失 —— 这就是「刷新整个」。
     * 我的 / 设置 / 消息等状态页不缓存，保证登录态与开关状态回来就更新。
     */
    private val pageViews = HashMap<String, View>()
    /** 当前已显示的页：同一次停留期间重复点同一个 Tab，只刷数据、不再播入场动画。 */
    private var shownKey: String? = null
    private fun cacheKey(id: String): String =
        if (id == "home") "home:$strip" else id

    private fun openPage(id: String) {
        val key = cacheKey(id)
        val same = shownKey == key && content.childCount > 0
        shownKey = key
        page = id
        highlightBottom(id)
        tabstrip.visibility = if (id == "home" && !A11y.elderLayout()) View.VISIBLE else View.GONE

        // 同一页再点一次：内容可以重新刷新，动画不必要。
        // 带下拉刷新的页调 Refresher 原地拉数据；状态页（我的/设置）仍重建内容以同步开关，
        // 但下面的 enterPage 会被跳过，整页静态替换，不闪第二次。
        if (same && content.getChildAt(0) is SwipeRefreshLayout) {
            triggerRefresh()
            return
        }

        val cacheable = (id == "home" || id == "live" || id == "tip") &&
            !A11y.elderLayout()
        // key 已在函数开头声明（shownKey 判定要用），这里不再重复声明。
        val cached = if (cacheable) pageViews[key] else null
        val shown: View = if (cached != null) cached else {
            val view: View = buildPage()
            val pageRefresher = HomePages.refresher(view)
            // 只有 首页 / 直播 / 爆料 三页支持下拉刷新，其余页面直接放内容
            val swipeEnabled = (id == "home" || id == "live" || id == "tip") &&
                !A11y.elderLayout()
            val made: View = if (swipeEnabled) {
                SwipeRefreshLayout(this).apply {
                    // 存自身 tag，不要用 getChildAt(0)：内部还有 CircleView
                    tag = pageRefresher
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    setColorSchemeColors(Ui.GREEN, Ui.CYAN, Ui.BRAND_TEXT)
                    setProgressBackgroundColorSchemeColor(Ui.surface)
                    addView(view)
                    setOnRefreshListener {
                        // 不重建页面：调当前页的 Refresher，数据回来才结束刷新
                        triggerRefresh()
                    }
                }
            } else {
                view.apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
            }
            if (cacheable) pageViews[key] = made
            made
        }
        content.removeAllViews()
        content.addView(shown)
        attachRefreshCard()
        // v3.8.24：切到不同页才播一次入场；同页重复点击只静态替换内容。
        if (!same) Ui.enterPage(content, 260L, key)
        else {
            content.animate().cancel()
            content.alpha = 1f
            content.translationY = 0f
            shown.alpha = 1f
        }
    }

    private fun buildPage(): View {
        // v1.0 2.1：长辈模式整套布局重做，单独一套首页（去轮播 / 去多 Tab / 显式刷新）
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

    private fun homeStripView(which: String): View = when (which) {
        "virtual" -> HomePages.virtual(this)
        "video" -> HomePages.video(this)
        else -> HomePages.featured(this)
    }

    private fun switchStrip(id: String) {
        strip = id
        stripTabs.forEach { (key, v) ->
            val active = key == id
            v.setTextColor(if (active) Ui.BRAND_TEXT else Ui.SUB)
            v.paint.isFakeBoldText = active
            v.setBackgroundColor(if (active) Ui.chip else Ui.surface)
        }
        if (page == "home") openPage("home")
    }

    private fun highlightBottom(id: String) {
        // v1.0 3.2：底部导航每个 Tab 写死播报
        val labels = mapOf("home" to "首页", "live" to "直播", "tip" to "爆料", "mine" to "我的")
        bottomTabs.forEach { (key, v) ->
            val hint = if (key == "live") "共 ${LiveSources.all().size} 个频道" else ""
            A11y.tag(v, Talk.bottomTab(labels[key].orEmpty(), key == id, hint))
        }
        bottomTabs.forEach { (key, v) ->
            val on = key == id
            v.isSelected = on
            if (v is android.view.ViewGroup && v.childCount >= 3) {
                val icon = v.getChildAt(0)
                val label = v.getChildAt(1)
                val dot = v.getChildAt(2)
                dot.visibility = if (on) View.VISIBLE else View.INVISIBLE
                if (icon is android.widget.ImageView) {
                    icon.setColorFilter(if (on) Ui.BRAND_TEXT else Ui.SUB)
                }
                if (label is android.widget.TextView) {
                    label.setTextColor(if (on) Ui.BRAND_TEXT else Ui.SUB)
                }
            }
        }
    }

    // ---------- 顶栏交互 ----------

    private fun openSearch() {
        startActivity(Intent(this, SearchActivity::class.java))
    }

    private fun switchNight() {
        // v3.4.2：不再手动 recreate / 不再对 decorView 做带回调的 fadeOut。
        // setDefaultNightMode 自己会重建所有页面，重复重建会闪崩。
        Theme.toggle(this)
    }

    private fun updateNightIcon() {
        nightBtn.setImageResource(
            if (Prefs.isNight()) R.drawable.ic_day else R.drawable.ic_night
        )
    }

    private fun refreshHeader() {
        headerNick.text = Account.displayName()
        headerSign.text = Prefs.signature()
        headerLogin.text = if (Account.isLoggedIn()) "查看账户信息  ›" else "登录或注册  ›"
        // 头像与账户页读同一份 Prefs，改完回来立刻同步
        if (!Ui.loadLocal(Prefs.avatarPath(), headerAvatar)) {
            headerAvatar.setImageResource(Account.avatarRes(Prefs.avatarPreset()))
            headerAvatar.background = null
        } else {
            headerAvatar.background = null
        }
    }

    private fun showLoginDialog() { launchAccount() }

    private fun launchAccount() {
        startActivity(Intent(this, AccountActivity::class.java))
    }

    private fun editSignature() {
        Dialogs.input(this, "编辑个性签名", "写点什么吧", Prefs.signature()) {
            Prefs.setSign(it.ifBlank { Prefs.DEFAULT_SIGN })
            refreshHeader()
        }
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
    override fun openTest() {
        Dialogs.password(this) {
            startActivity(Intent(this, TestModeActivity::class.java))
        }
    }
    override fun toggleNight() { switchNight() }
    override fun openNotifications() { openList("notifications", "通知") }
}
