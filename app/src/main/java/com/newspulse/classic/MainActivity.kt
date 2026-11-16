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
        findViewById<View>(R.id.menu_settings).setOnClickListener { go("settings") }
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
        applySelfCheckResult()

        NetworkWatcher.start(this) { online ->
            AppState.online = online
            if (!online) AppState.serviceOnline = false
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
        if (now - lastBackAt < 2000L) { finish(); return }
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
        card.animate().cancel()
        card.scaleX = 1f
        card.scaleY = 1f
        card.visibility = View.VISIBLE
        refreshRing?.start()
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

    private fun openPage(id: String) {
        page = id
        highlightBottom(id)
        tabstrip.visibility = if (id == "home") View.VISIBLE else View.GONE

        val view: View = buildPage()
        val pageRefresher = HomePages.refresher(view)
        // 只有 首页 / 直播 / 爆料 三页支持下拉刷新，其余页面直接放内容
        val swipeEnabled = id == "home" || id == "live" || id == "tip"
        val shown: View = if (swipeEnabled) {
            SwipeRefreshLayout(this).apply {
                // 存自身 tag，不要用 getChildAt(0)：内部还有 CircleView
                tag = pageRefresher
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setColorSchemeColors(Ui.GREEN, Ui.CYAN, Ui.BRAND)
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
        content.removeAllViews()
        content.addView(shown)
        attachRefreshCard()
        Ui.fadeIn(content, 220L)
    }

    private fun buildPage(): View = when (page) {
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

    private fun homeStripView(which: String): View = when (which) {
        "virtual" -> HomePages.virtual(this)
        "video" -> HomePages.video(this)
        else -> HomePages.featured(this)
    }

    private fun switchStrip(id: String) {
        strip = id
        stripTabs.forEach { (key, v) ->
            val active = key == id
            v.setTextColor(if (active) Ui.BRAND else Ui.SUB)
            v.paint.isFakeBoldText = active
            v.setBackgroundColor(if (active) Ui.chip else Ui.surface)
        }
        if (page == "home") openPage("home")
    }

    private fun highlightBottom(id: String) {
        bottomTabs.forEach { (key, v) ->
            val on = key == id
            v.isSelected = on
            if (v is android.view.ViewGroup && v.childCount >= 3) {
                val icon = v.getChildAt(0)
                val label = v.getChildAt(1)
                val dot = v.getChildAt(2)
                dot.visibility = if (on) View.VISIBLE else View.INVISIBLE
                if (icon is android.widget.ImageView) {
                    icon.setColorFilter(if (on) Ui.BRAND else Ui.SUB)
                }
                if (label is android.widget.TextView) {
                    label.setTextColor(if (on) Ui.BRAND else Ui.SUB)
                }
            }
        }
    }

    // ---------- 顶栏交互 ----------

    private fun openSearch() {
        startActivity(Intent(this, SearchActivity::class.java))
    }

    private fun switchNight() {
        val target = !Prefs.isNight()
        Prefs.setNight(target)
        AppCompatDelegate.setDefaultNightMode(
            if (target) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        recreate()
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
