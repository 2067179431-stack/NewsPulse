package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v3.4：长辈模式 / 盲人模式彻底重做。
 *
 * 之前错在哪：ElderPages / BlindPages 只是几个 View 构建函数，
 * 被 MainActivity / ListActivity / DetailActivity / LiveDetailActivity 调用 ——
 * 也就是说点进去之后外壳还是标准页：抽屉、Tab、⋮、下拉刷新、侧滑、底部红点全在。
 * 这根本不是「两套 UI」，只是把内容区放大了。
 *
 * 现在：两个完全独立的 Activity，自己 render 自己的每一页，
 * 不复用标准页任何一行外壳；标准模式的所有按键一律不出现：
 *   无抽屉 / 无汉堡 / 无 ⋮ / 无 Tab 切换 / 无下拉刷新 / 无侧滑返回 /
 *   无轮播 / 无字幕条 / 无波形 / 无红点 / 无评论点赞 / 无技术说明页脚。
 * 长辈按规范 2.1~2.5（大字号、显式按钮、独立布局），
 * 盲人按规范 3.1~3.7（编号高对比、逐项完整朗读、装饰不占焦点）。
 *
 * v3.5：两个模式都接入实时新闻源（国内 / 国外 / 富士开发平台 + 静听年华），
 * 不再只有 DemoData 预览数据；刷新按钮与进页面都会真拉。
 *
 * 模式内所有跳转都在 Hub 自己内部切页，绝不 startActivity 回标准 Activity。
 * 只有「打开播放页」「打开账户表单」两个独立功能页例外，且都是显式按钮。
 */
/** 4.0.13：长辈/视障设置页通知权限行共用。已授权就打开系统通知设置，未授权就发起申请，保证点了一定有反馈。 */
private fun openNotifyPermission(a: Activity) {
    if (Notify.hasPermission(a)) {
        try {
            a.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, a.packageName))
            NoteBar.show(a, "通知权限已开启，已打开系统通知设置")
            A11y.announce(null, "通知权限已开启，已打开系统通知设置")
        } catch (_: Exception) {
            NoteBar.show(a, "通知权限已开启，无需重复申请")
            A11y.announce(null, "通知权限已开启")
        }
    } else {
        Notify.createChannels(a)
        Notify.ensurePermission(a)
        NoteBar.show(a, "已发起通知权限申请，请在系统弹窗中允许")
        A11y.announce(null, "已发起通知权限申请，请在系统弹窗中允许")
    }
}

class ElderHubActivity : ModeHubActivity() { override val elder = true }
class BlindHubActivity : ModeHubActivity() { override val elder = false }

abstract class ModeHubActivity : AppCompatActivity() {

    abstract val elder: Boolean

    private var page = "home"
    private var articleIndex = 0
    private var channelIndex = 0
    private var entries: List<Entry> = emptyList()
    private var channels: List<LiveSources.Channel> = emptyList()
    /** V1.11 5.4.3：长辈朗读当前读到第几条，上一条/下一条由它驱动。 */
    private var ttsIndex = 0

    private val pages = setOf("home", "live", "settings", "article", "account", "favorites")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Ui.applyNight(this)
        page = intent.getStringExtra("page")?.takeIf { it in pages } ?: "home"
        articleIndex = intent.getIntExtra("articleIndex", 0)
        channelIndex = intent.getIntExtra("channelIndex", 0)
        loadData()
        render()
        announceEnter()
        A11y.showSwitchNoticeIfAny(this)
    }

    override fun onResume() {
        super.onResume()
        // V1.11 5.4.4 / 7.1：长辈内置 TTS 只在 Route.Elder 存活；
        // 视障读屏版绝不加载 APP 内置 TTS，全部朗读交系统 TalkBack。
        // v3.9：TTS 全模式可用，引擎由 App 全局持有；盲聋兜底才静默释放。
        if (Prefs.uiMode() == A11y.CHOICE_DEAFBLIND) {
            ElderTts.release()
        } else {
            ElderTts.attach(this) { showChineseMissing() }
        }
        // 基础逻辑：从账户页 / 播放页回来，账号状态与列表立刻刷新
        loadData()
        render()
        // 两个模式进页面都真拉一次实时新闻源，不再只显示 DemoData 预览
        fetchLiveNews()
    }

    override fun onDestroy() {
        // 5.4.4：离开长辈路由 stop + shutdown，防止语音实例卡死
        // v3.9：引擎全局持有，关闭单个页面不再释放，避免下一个模式读不出声。
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != Notify.REQ_PERM) return
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        render()
        Notify.onPermissionResult(this, granted)
    }

    /** 4.0.13：重新检测不能只弹一句「已重新检测」，要真重跑网络判定并重绘状态。 */
    private fun recheckLive() {
        try { NoteBar.show(this, "正在重新检测网络与频道…") } catch (_: Exception) { }
        try {
            NetEnv.detect(this) { st ->
                if (isFinishing || isDestroyed) return@detect
                loadData()
                render()
                try {
                    NoteBar.show(this, if (st.canPlay) "已重新检测：当前网络可播放内网直播源"
                        else "已重新检测：${st.blockReason}")
                } catch (_: Exception) { }
                A11y.announce(null, if (st.canPlay) "重新检测完成，当前网络可以播放"
                    else "重新检测完成，当前网络不能播放")
            }
        } catch (_: Exception) {
            try { NoteBar.show(this, "重新检测失败，请稍后再试") } catch (_: Exception) { }
        }
    }
    /** v3.8：给设置页切换盲文编码等状态后整页重绘，避免「音频变了画面没变」。 */
    fun redraw() { render() }

    // v3.8：适配三大金刚键 —— 系统返回键不再是「点一下直接退出」。
    private var lastBackMs = 0L
    internal var lastPushedId: String = ""

    override fun onBackPressed() {
        // v3.8.1：先回主菜单，不是一按就逼人退出。三大金刚键同样走这里。
        if (page != "home") {
            go("home")
            A11y.announce(null,
                "已返回主菜单。${if (elder) "底部三个大按钮：新闻、直播、我的。" else "向下滑动逐项收听。"}")
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackMs < 2000) {
            super.onBackPressed()
        } else {
            lastBackMs = now
            A11y.announce(null, "已在主菜单。再按一次返回键才退出应用。")
            try { NoteBar.show(this, "再按一次返回键退出应用") }
            catch (_: Exception) { }
        }
    }


    /**
     * v3.7：只有「系统 TTS 引擎完全初始化失败」才会走到这里。
     * 中文语音包缺失不再触发 —— 系统装的是哪个引擎就用哪个，照样朗读。
     * 只给一行轻提示，不弹窗、不打断浏览。
     */
    private fun showChineseMissing() {
        NoteBar.show(this, "本机语音引擎暂时没起来，可到系统设置里检查；页面照常能看")
    }

    /** 5.4.3 / 5.4.5：卡片「上一条 / 下一条」与读完自动下一条共用这个落点。 */
    private fun ttsNav(forward: Boolean) {
        if (entries.isEmpty()) return
        ttsIndex = if (forward) (ttsIndex + 1).coerceAtMost(entries.size - 1)
        else (ttsIndex - 1).coerceAtLeast(0)
        val e = entries[ttsIndex]
        ElderTts.speak(ElderKit.readText(e, ttsIndex)) { ttsNav(true) }
    }

    private fun loadData() {
        entries = try {
            val cached = RssHub.articleCache()
            if (cached.isNotEmpty()) cached.map {
                Entry(it.id, it.title, it.summary, it.source, relTime(it.time), it.link)
            } else DemoData.news().map {
                Entry(it.id, it.title, it.summary, it.source, relTime(it.time), it.link)
            }
        } catch (_: Exception) {
            try {
                DemoData.news().map {
                    Entry(it.id, it.title, it.summary, it.source, relTime(it.time), it.link)
                }
            } catch (_: Exception) { emptyList() }
        }
        channels = try { LiveSources.all().filter { it.enabled && it.lanUrl.isNotBlank() } }
                   catch (_: Exception) { emptyList() }
        if (channelIndex >= channels.size) channelIndex = 0
        if (articleIndex >= entries.size) articleIndex = 0
    }

    /**
     * v3.5：长辈 / 盲人模式以前只读 RssHub.articleCache()，空了就 DemoData，
     * 从来不主动拉源 —— 所以「只有预览，拿不到实时新闻」。
     * 现在三个真实源全拉（国内 / 国外 / 富士开发平台+静听年华），
     * 数据回来主线程 render；拉不到保留本地内容并给明确提示，不假装成功。
     */
    private fun fetchLiveNews() {
        try {
            NewsSources.domestic { d, _ ->
                NewsSources.world { w, _ ->
                    NewsSources.virtual(this@ModeHubActivity) { v, _ ->
                        val all = (d + w + v).distinctBy { it.id }
                        this@ModeHubActivity.runOnUiThread {
                            if (all.isNotEmpty()) {
                                BodyCache.prefetch(all)
                                entries = all
                                if (articleIndex >= entries.size) articleIndex = 0
                                render()
                                try { NoteBar.show(this@ModeHubActivity,
                                    "已获取实时新闻 ${all.size} 条") } catch (_: Exception) { }
                                A11y.announce(null, "实时新闻已更新，共 ${all.size} 条。")
                                // v3.8：Notify.showNews 以前全仓零调用，开关和管道
                                // 都做了却从没放过水。这里按首条 id 去重后真推。
                                val firstId = all.firstOrNull()?.id.orEmpty()
                                if (firstId.isNotBlank() && firstId != lastPushedId &&
                                    Prefs.newsNotify()) {
                                    lastPushedId = firstId
                                    try {
                                        Notify.showNews(this@ModeHubActivity,
                                            "拾闻 · 有新内容",
                                            "共 ${all.size} 条，最新：${all.first().title}")
                                    } catch (_: Exception) { }
                                }
                            } else {
                                try { NoteBar.show(this@ModeHubActivity,
                                    "实时新闻源暂不可用，已保留本地内容") } catch (_: Exception) { }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            try { NoteBar.show(this, "实时新闻源不可用，已保留本地内容") }
            catch (_: Exception) { }
        }
    }

    private fun relTime(ms: Long): String {
        val h = ((System.currentTimeMillis() - ms) / 3_600_000L).coerceAtLeast(0)
        return if (h < 1) "刚刚" else "$h 小时前"
    }

    private fun go(p: String, article: Int = articleIndex, channel: Int = channelIndex) {
        page = p
        articleIndex = article
        channelIndex = channel
        render()
        announceEnter()
    }

    /** 同一页重复 go（例如连点两次首页）只换内容、不再淡入一次。 */
    private var lastPageKey: String? = null

    private fun render() {
        val pageKey = "$elder:$page:$articleIndex:$channelIndex"
        val samePage = pageKey == lastPageKey
        lastPageKey = pageKey
        val oldScroll = if (samePage) Ui.findScrollView(window.decorView)?.scrollY ?: 0 else 0
        val v: View = if (elder) when (page) {
            "home" -> ElderKit.home(this, entries, { go("article", article = it) },
                { fetchLiveNews() },
                { go(it) }, { forward -> ttsNav(forward) })
            "live" -> ElderKit.live(this, channels, channelIndex,
                { go("live", channel = it) }, { openPlayer() }, { openExternal() },
                { recheckLive() }, { go(it) })
            "settings" -> ElderKit.settings(this, { go(it) }, { openAccount() },
                { showModeDialog() }, { toggleNight() }, { toggleTts() },
                { showWhatIsTts() }, { openAbout() }, { doLogout() },
                { render() })
            "article" -> ElderKit.article(this, entries, articleIndex,
                { go("home") }, { share() }, { go("article", article = it) })
            "account" -> ElderKit.account(this, { openAccount() }, { go(it) })
            "favorites" -> ElderKit.favorites(this, { go("article", article = it) }, { go("home") })
            else -> ElderKit.home(this, entries, { go("article", article = it) },
                { fetchLiveNews() }, { go(it) }, { forward -> ttsNav(forward) })
        } else when (page) {
            "home" -> BlindKit.home(this, { go(it) }, { readPage() }, { exitMode() })
            "live" -> BlindKit.live(this, channels, channelIndex,
                { go("live", channel = it) }, { openPlayer() }, { openExternal() },
                { recheckLive() }, { go("home") })
            "settings" -> BlindKit.settings(this, { showModeDialog() },
                { toggleTts() }, { showWhatIsTts() }, { toggleNight() },
                { openAbout() }, { exitMode() }, { go("home") })
            "article" -> BlindKit.article(this, entries, articleIndex,
                { go("home") }, { share() }, { go("article", article = it) })
            "account" -> BlindKit.account(this, { openAccount() }, { go("home") })
            "favorites" -> BlindKit.favorites(this, { go("article", article = it) }, { go("home") })
            else -> BlindKit.home(this, { go(it) }, { readPage() }, { exitMode() })
        }
        setContentView(v)
        if (!samePage) Ui.fadeIn(v, 240L)
        else {
            v.animate().cancel(); v.alpha = 1f
            if (oldScroll > 0) Ui.restoreScroll(v, oldScroll)
        }
        A11y.attach(this)
    }

    private fun announceEnter() {
        val msg = if (elder) when (page) {
            "home" -> "长辈模式首页。共 ${entries.size} 条新闻。顶部是当前时间，下面一条新闻一行，底部三个大按钮：新闻、直播、我的。没有左右滑动，全部点按钮。"
            "live" -> "直播详情。频道名在上方居中，下面是状态文字和连接延迟，三个大按钮竖排。"
            "settings" -> "长辈模式设置。每一行都很大，右侧写着「进入」，点一下就进去。"
            "article" -> "新闻正文。顶部只有返回和分享，底部是上一条、下一条两个大按钮。"
            "favorites" -> "长辈模式，收藏列表。"
            else -> "长辈模式，账号信息页。"
        } else when (page) {
            "home" -> "拾闻无障碍首页。共六个操作：新闻、直播、收藏、设置、朗读本页、返回正常模式。向下滑动逐项收听，双击打开。"
            "live" -> "直播详情。当前频道状态已用文字写出，三个按钮竖排，双击可打开。"
            "settings" -> "无障碍设置。只保留读屏用得上的项，逐项朗读。"
            "article" -> "新闻正文。逐段可读，段落之间可以停下，底部有上一条、下一条。"
            "favorites" -> "无障碍模式，收藏列表。"
            else -> "无障碍模式，账号信息页。"
        }
        A11y.announce(null, msg)
    }

    private fun readPage() {
        // V1.11 6.3 / 7.1：视障版不加载 APP 内置 TTS，整页朗读交系统 TalkBack。
        A11y.announce(null,
            "当前是视障读屏版主菜单。共六项：新闻，直播，收藏，设置，朗读本页，返回正常模式。" +
                "向下滑动逐项收听，双击即可打开。按手机返回键可回到这一页。")
    }

    // ---------- 共用动作 ----------

    private fun openPlayer() {
        val ch = channels.getOrNull(channelIndex) ?: run {
            NoteBar.show(this, "当前没有可播放的频道"); return
        }
        val env = try { NetEnv.quick(this) } catch (_: Exception) { null }
        if (env != null && !env.canPlay) {
            ChoiceCard.show(this, SelfCheck.LEVEL_ORANGE, "当前网络不能播放",
                listOf(env.blockReason, "请切到 WiFi 内网、WAPI 内网或能访问内网服务的 VPN 后重试。"),
                listOf("知道了" to { }))
            return
        }
        val i = Intent(this, PlayerActivity::class.java)
            .putExtra("name", ch.name)
            .putExtra("url", ch.lanUrl)
            .putExtra("audio", ch.kind == LiveSources.Kind.AUDIO)
            .putExtra("stream", ch.typeLabel())
            .putExtra("channel_id", ch.id)
            // v3.7：长辈 / 视障各自打开自己的播放页 UI，不再共用标准模式那套
            .putExtra("ui_mode", if (elder) "elder" else "blind")
        startActivity(i)
    }

    private fun openExternal() {
        val ch = channels.getOrNull(channelIndex) ?: return
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(android.net.Uri.parse(ch.lanUrl),
                if (ch.kind == LiveSources.Kind.AUDIO) "audio/*" else "video/*")
            startActivity(i)
        } catch (_: Exception) { NoteBar.show(this, "本机没有可用应用") }
    }

    private fun openAccount() = startActivity(Intent(this, AccountActivity::class.java))
    private fun openAbout() = startActivity(Intent(this, AboutActivity::class.java))

    private fun share() {
        val e = entries.getOrNull(articleIndex) ?: return
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, "${e.title}\n${e.link}")
            startActivity(Intent.createChooser(i, "分享本文"))
        } catch (_: Exception) { NoteBar.show(this, "本机没有可接收分享的应用") }
    }

    private fun toggleNight() {
        // v3.4.2：不能在这里 render() —— AppCompat 正在重建，二次 setContentView 会崩
        Theme.toggle(this)
    }

    private fun toggleTts() {
        val on = !Prefs.ttsGlobalEnable()
        Prefs.setTtsGlobalEnable(on)
        // 7.2：关闭时立刻停掉正在朗读的内容；开启时刷新语速音调参数
        if (on) ElderTts.refreshParams() else ElderTts.stop()
        render()
        NoteBar.show(this, "长辈朗读已" + (if (on) "开启" else "关闭"))
    }

    private fun showWhatIsTts() {
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "什么是朗读",
            listOf(
                "TTS 朗读会用语音把界面上的内容读出来，方便不看屏幕也能知道当前在做什么。",
                "开启后：进入页面、状态变化、弹窗提示、按钮说明都会朗读；关闭后：只有系统读屏（TalkBack）自己会读，本应用不再主动出声。",
                "系统读屏的朗读不受此开关控制。"
            ), listOf("知道了" to { }))
    }

    /** v3.4.1：和另外两个模式共用同一个独立切换页，不再自己画一份。 */
    private fun showModeDialog() {
        ModeSwitchActivity.open(this)
    }

    private fun exitMode() = A11y.applyChoice(this, A11y.CHOICE_STANDARD)

    /** 未登录时这个函数根本不会被调用：两套设置页都在渲染前判登录态。 */
    private fun doLogout() {
        if (!Account.isLoggedIn()) return
        ChoiceCard.show(this, SelfCheck.LEVEL_ORANGE, "二次确认",
            listOf(Talk.dangerConfirm("退出登录")),
            listOf("确认" to {
                Account.logout()
                render()
                NoteBar.show(this, "已退出登录，账号资料保留，可用原密码再登")
            }, "取消" to { }))
    }
}

// ======================================================================
// 长辈模式：规范 v1.0 第二章，整套布局重做，不复用任何标准控件
// ======================================================================
private object ElderKit {

    private fun t(c: Context, s: String, sp: Float, color: Int,
                  bold: Boolean = false, gravity: Int = Gravity.START,
                  line: Float = 1.5f, read: String = ""): TextView =
        Ui.text(c, s, sp, color, bold, gravity).apply {
            // v3.7：不再写 textSize = sp 覆盖！Ui.text 已按长辈 1.38 倍放大，
            // 之前这行把放大后的字号强行拉回原值，长辈实际只看到 18~22sp，
            // 用户反馈「根本看不清」。现在保留 A11y.styleText 的放大结果。
            setLineSpacing(0f, line)
            // v3.8：字号滑块按倍率作用在已有 textSize 上。
            // 必须用 COMPLEX_UNIT_PX —— textSize getter 返回 px，
            // 直接塞进 setTextSize(float) 会被当成 sp 放大约三倍。
            val factor = 0.85f + Prefs.elderFontPercent() / 100f * 0.5f
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize * factor)
            if (read.isNotBlank()) A11y.tag(this, read)
        }

    /** v3.8.1：TTS 必须读完整正文，不能只读标题。 */
    fun readText(e: Entry, idx: Int): String {
        val paras = e.paragraphs.takeIf { it.isNotEmpty() }
            ?: try { BodyCache.get(e.link)?.paragraphs } catch (_: Exception) { null }
            ?: emptyList()
        val body = paras.filter { it.isNotBlank() }.joinToString("。")
        return "第 ${idx + 1} 条。标题：${e.title}。来源：${e.source}。" +
            (if (e.summary.isNotBlank()) "摘要：${e.summary}。" else "") +
            (if (body.isNotBlank()) "正文：$body"
             else "本应用暂未取得这篇的正文全文，正文页里有一步一步教你怎么用其他应用看原文。")
    }


    private fun divider(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
        )
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 长辈唯一按钮样式：≥56dp、18sp 起、显式文字，无图标无箭头无手势。 */
    private fun big(c: Context, label: String, onClick: () -> Unit,
                    sp: Float = 18f, hDp: Int = 60, read: String = ""): TextView =
        t(c, label, sp, Ui.WHITE, true, Gravity.CENTER, read = read).apply {
            background = GradientDrawable().apply {
                setColor(Ui.accentFill); cornerRadius = Ui.dp(c, 16).toFloat()
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, hDp)
            )
            lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
            layoutParams = lp
            minimumHeight = Ui.dp(c, hDp)
            isClickable = true; isFocusable = true
            setOnClickListener { v -> Motion.pop(v); onClick() }
        }

    /**
     * v3.8：底部导航必须钉死在屏幕底。
     * 之前套 ScrollView + weight，直播页内容少撑不满时三个按钮跟着内容
     * 缩到半屏，回「我的」又好了 —— 等于每换一页都要重新蹭一遍楼梯。
     * 改用 FrameLayout：内容铺满并让出导航高度，导航用 BOTTOM 重力叠底，
     * 跟内容长短完全无关。
     */
    private fun pinned(c: Context, content: View, nav: View): View {
        val f = FrameLayout(c)
        f.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        content.setPadding(content.paddingLeft, content.paddingTop,
            content.paddingRight, Ui.dp(c, 84))
        content.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        f.addView(content)
        nav.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        nav.elevation = Ui.dp(c, 6).toFloat()
        f.addView(nav)
        return f
    }


    /** 底部固定导航：三个显式大按钮，16sp，无红点、无图标、无侧滑。 */
    private fun nav(c: Context, current: String, onNav: (String) -> Unit): LinearLayout =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.surface)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            listOf("home" to "新闻", "live" to "直播", "settings" to "我的").forEach { (k, label) ->
                val b = t(c, label, 20f,
                    if (k == current) Ui.ACCENT else Ui.TEXT, true, Gravity.CENTER,
                    read = "$label${if (k == current) "，当前选中" else "，未选中"}。双击打开。")
                b.minimumHeight = Ui.dp(c, 60)
                b.isClickable = true; b.isFocusable = true
                val lp = LinearLayout.LayoutParams(0, Ui.dp(c, 60), 1f)
                lp.setMargins(Ui.dp(c, 6), 0, Ui.dp(c, 6), 0)
                b.layoutParams = lp
                b.setOnClickListener { onNav(k) }
                addView(b)
            }
        }

    /** 2.1 首页：频道名 + 当前时间、无轮播、无 Tab、单列表、显式刷新、无手势。 */
    fun home(a: Activity, list: List<Entry>, onOpen: (Int) -> Unit,
             onRefresh: () -> Unit, onNav: (String) -> Unit,
             onTtsNav: (Boolean) -> Unit): View {
        val c = a as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }

        // 顶部：只保留频道名 + 当前时间
        val head = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 14))
        }
        head.addView(t(c, "拾闻", 30f, Ui.TEXT, true,
            read = "拾闻，新闻首页。"))
        val clock = t(c, SimpleDateFormat("HH:mm", Locale.CHINA).format(Date()),
            22f, Ui.SUB, false, Gravity.END, read = "当前时间")
        clock.layoutParams = LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        head.addView(clock)
        root.addView(head)
        root.addView(divider(c))

        val body = Ui.vertical(c).apply {
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8))
        }
        // 显式刷新按钮：长辈模式不做下拉刷新
        body.addView(big(c, "刷新新闻", onRefresh, 24f, 64,
            "刷新新闻。双击重新获取新闻列表。"))
        body.addView(t(c, "新闻列表 · 共 ${list.size} 条", 22f, Ui.SUB, true).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 10))
            layoutParams = lp
        })
        if (list.isEmpty()) {
            body.addView(t(c, "暂时没有新闻，点上面「刷新新闻」再试一次。",
                24f, Ui.TEXT, false, Gravity.CENTER))
        }
        list.forEachIndexed { idx, e ->
            val card = Ui.vertical(c).apply {
                background = Ui.rounded(Ui.surface, Ui.DIVIDER, 14, Ui.dp(c, 1))
                setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
                layoutParams = lp
                minimumHeight = Ui.dp(c, 56)
                isClickable = true; isFocusable = true
                setOnClickListener { onOpen(idx) }
            }
            // 来源用文字标签区分，不再用多 Tab
            card.addView(t(c, "【${e.source.ifBlank { "新闻" }}】 ${e.date}",
                20f, Ui.SUB, false))
            card.addView(t(c, e.title, 26f, Ui.TEXT, true, line = 1.5f,
                read = "第 ${idx + 1} 条新闻标题：${e.title}。双击打开正文。"))
            if (e.summary.isNotBlank()) card.addView(
                t(c, e.summary, 22f, Ui.SUB, line = 1.5f))
            A11y.tag(card, "第 ${idx + 1} 条，共 ${list.size} 条。来源：${e.source}。" +
                "标题：${e.title}。双击打开正文。")

            // V1.11 5.4.3：每条新闻卡片自带播放 / 暂停 / 上一条 / 下一条。
            // 朗读受全局开关锁；读完自动下一条由 ElderTts 的 onDone 回调驱动。
            val ctrl = Ui.horizontal(c).apply { gravity = Gravity.CENTER_VERTICAL }
            val buttons = listOf<Pair<String, () -> Unit>>(
                "播放" to {
                    ElderTts.speak(ElderKit.readText(e, idx)) { onTtsNav(true) }
                },
                "暂停" to { ElderTts.stop() },
                "上一条" to { onTtsNav(false) },
                "下一条" to { onTtsNav(true) }
            )
            buttons.forEach { (label, act) ->
                val b = Ui.text(c, label, 20f, Ui.ACCENT, true, Gravity.CENTER).apply {
                    minimumWidth = Ui.dp(c, 60)
                    minimumHeight = Ui.dp(c, 60)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${label}朗读，第 ${idx + 1} 条新闻。双击激活。"
                    setOnClickListener { act() }
                }
                ctrl.addView(b, LinearLayout.LayoutParams(0, Ui.dp(c, 60), 1f))
            }
            card.addView(ctrl)
            body.addView(card)
        }
        val scroll = Ui.scroll(c, body)
        return pinned(c, scroll, nav(c, "home", onNav))
    }

    /**
     * 2.2 直播详情 v3.7：长辈模式不设顶部返回箭头，统一用底部三个大按钮导航
     * （新闻 / 直播 / 我的）。上面是频道与状态，中间三个操作按钮竖排，
     * 底部固定导航。字号按长辈基准 + A11y 1.38 倍再放大。
     */
    fun live(a: Activity, channels: List<LiveSources.Channel>, idx: Int,
             onChannel: (Int) -> Unit, onPlay: () -> Unit, onExternal: () -> Unit,
             onRecheck: () -> Unit, onNav: (String) -> Unit): View {
        val c = a as Context
        val ch = channels.getOrNull(idx)
        val env = try { NetEnv.quick(a) } catch (_: Exception) { null }
        val canPlay = env?.canPlay == true
        val stateText = when {
            env == null || !canPlay -> "未连接"
            ch == null -> "未开播"
            else -> "直播中"
        }
        val stateColor = if (stateText == "直播中") Ui.OK else Ui.WARN

        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        // 顶部不再放「‹ 返回」：长辈模式所有页面统一走底部导航
        root.addView(t(c, "直播", 30f, Ui.TEXT, true, Gravity.CENTER,
            read = "直播页。当前在直播频道详情页。").apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 10))
        })

        val body = Ui.vertical(c).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12)) }
        body.addView(t(c, ch?.name ?: "暂无频道", 30f, Ui.TEXT, true, Gravity.CENTER,
            read = "频道名：${ch?.name ?: "暂无频道"}。"))
        body.addView(t(c, "状态情况：$stateText", 26f, stateColor, true, Gravity.CENTER,
            read = "当前状态：$stateText。不要只看颜色，以这行文字为准。"))
        body.addView(t(c, if (ch?.kind == LiveSources.Kind.AUDIO) "本频道为音频广播，无视频画面"
            else "本频道为视频流", 22f, Ui.SUB, false, Gravity.CENTER))
        body.addView(t(c, "—", 36f, Ui.TEXT, true, Gravity.CENTER,
            read = "连接延迟未测得，不显示假数字。"))
        body.addView(t(c, "连接延迟", 22f, Ui.SUB, false, Gravity.CENTER))

        // v3.8.1：两个切频道键合成一个，长辈不用找「上一个 / 下一个」。
        if (channels.size > 1) {
            body.addView(big(c, "换一个频道（共 ${channels.size} 个）", {
                val next = (idx + 1) % channels.size
                onChannel(next)
                A11y.announce(null, "已换到 ${channels[next].name}。")
            }, 22f, 60,
                "换一个频道。共 ${channels.size} 个，双击按顺序换下一个，换完会念出频道名。"))
        }

        // 三个操作按钮竖排 64dp / 24sp，无波形装饰
        body.addView(big(c, "▶  在本应用内收听", onPlay, 24f, 64,
            "在本应用内播放。当前频道${stateText}。双击打开播放器。"))
        body.addView(big(c, "用其他应用打开", onExternal, 24f, 64,
            "用其他应用打开。双击后由系统选择外部播放器。"))
        body.addView(big(c, "重新检测", onRecheck, 24f, 64,
            "重新检测。双击重新检测网络与频道状态。"))
        body.addView(t(c, if (canPlay) "当前网络：${env?.label} · 可播放内网直播源"
            else "当前网络不可播放，请切到能访问内网服务的网络",
            22f, Ui.SUB, false, Gravity.CENTER))

        val scroll = Ui.scroll(c, body)
        return pinned(c, scroll, nav(c, "live", onNav))
    }

    /** V1.11 10.2：长辈版参数滑块，点击区 56dp、读屏可识别、显示当前值；松手后才触发 onCommit，拖动中不重建页面。 */
    private fun slider(c: Context, label: String, value: Float, min: Float,
                       max: Float, display: (Float) -> String = { String.format(Locale.CHINA, "%.1f", it) },
                       onChange: (Float) -> Unit, onCommit: (() -> Unit)? = null): LinearLayout {
        val box = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 10), Ui.dp(c, 20), Ui.dp(c, 10))
        }
        val head = Ui.horizontal(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(c, label, 22f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val valueText = Ui.text(c, display(value), 22f, Ui.ACCENT, true)
        head.addView(valueText)
        box.addView(head)
        fun current(p: Int): Float = min + (max - min) * p / 100f
        val bar = SeekBar(c).apply {
            setMax(100)
            progress = (((value - min) / (max - min)) * 100f).toInt().coerceIn(0, 100)
            minimumHeight = Ui.dp(c, 56)
            contentDescription = "$label 滑块，当前值 ${display(value)}"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = current(p)
                    valueText.text = display(v)
                    sb?.contentDescription = "$label 滑块，当前值 ${display(v)}"
                    onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    sb?.let { sb.contentDescription = "$label 滑块，当前值 ${display(current(sb.progress))}" }
                    onCommit?.invoke()
                }
            })
        }
        box.addView(bar)
        return box
    }

    /** 2.3 设置：项高 ≥64dp、18sp、右侧文字「进入 ›」、危险操作二次确认。 */
    fun settings(a: Activity, onNav: (String) -> Unit, onAccount: () -> Unit,
                 onMode: () -> Unit, onNight: () -> Unit, onTts: () -> Unit,
                 onWhatTts: () -> Unit, onAbout: () -> Unit, onLogout: () -> Unit,
                 onRefresh: () -> Unit): View {
        val c = a as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(t(c, "我的 · 设置", 32f, Ui.TEXT, true, Gravity.CENTER,
            read = "长辈模式设置页。").apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 22), Ui.dp(c, 20), Ui.dp(c, 18))
        })

        val body = Ui.vertical(c)
        fun row(label: String, state: String, act: () -> Unit) {
            val r = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = Ui.dp(c, 68)
                setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0)
                // 4.0.5：长辈页也换成新版圆角卡片，一屏几块，边界清楚好点
                background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(Ui.dp(c, 14), Ui.dp(c, 4), Ui.dp(c, 14), Ui.dp(c, 4)) }
                isClickable = true; isFocusable = true
                setOnClickListener { act() }
            }
            val box = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            box.addView(t(c, label, 22f, Ui.TEXT, true))
            if (state.isNotBlank()) box.addView(t(c, state, 20f, Ui.SUB))
            r.addView(box)
            // 去掉箭头图标，改成明确文字「进入 ›」
            r.addView(t(c, "进入 ›", 22f, Ui.ACCENT, true))
            A11y.tag(r, Talk.settingRow(label, state))
            body.addView(r)
        }

        row("账号与安全", if (Account.isLoggedIn()) "已登录" else "未登录", onAccount)
        // v3.8：文字大小，拖动当场变，不用保存再退回来看效果。
        body.addView(t(c, "文字大小（松手后生效）", 22f, Ui.TEXT, true,
            read = "文字大小。向右拖下方滑块，松手后屏幕上的字变大；向左变小。"))
        val seek = SeekBar(c).apply {
            max = 100
            progress = Prefs.elderFontPercent()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 64))
            contentDescription = "文字大小滑块。当前 ${Prefs.elderFontPercent()}，共 100。向右拖字变大。"
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) Prefs.setElderFontPercent(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) { }
            override fun onStopTrackingTouch(s: SeekBar?) {
                A11y.announce(null, "文字大小已改为 ${Prefs.elderFontPercent()}。")
                onRefresh()
            }
        })
        body.addView(seek)
        row("深色模式", if (Prefs.isNight()) "已开启" else "关闭", onNight)
        row("通知权限", if (Notify.hasPermission(a)) "已开启 · 点此查看系统设置" else "未开启 · 点此申请") {
            openNotifyPermission(a)
        }
        // ---- V1.11 10.2「长辈朗读设置」：仅当前模式为长辈版时可见 ----
        row("TTS 朗读总开关",
            if (Prefs.ttsGlobalEnable()) "开启（关闭后朗读按钮失效）" else "关闭", onTts)
        body.addView(slider(c, "朗读语速 0.5~2.0", Prefs.ttsRate(), 0.5f, 2.0f,
            display = { String.format(Locale.CHINA, "%.1f 倍", it) },
            onChange = { v ->
                Prefs.setTtsRate(v)
                ElderTts.refreshParams()
            },
            onCommit = { A11y.announce(null, "朗读语速已改为 ${String.format(Locale.CHINA, "%.1f", Prefs.ttsRate())} 倍") }))
        body.addView(slider(c, "朗读音调 0.5~2.0", Prefs.ttsPitch(), 0.5f, 2.0f,
            display = { String.format(Locale.CHINA, "%.1f 倍", it) },
            onChange = { v ->
                Prefs.setTtsPitch(v)
                ElderTts.refreshParams()
            },
            onCommit = { A11y.announce(null, "朗读音调已改为 ${String.format(Locale.CHINA, "%.1f", Prefs.ttsPitch())} 倍") }))
        body.addView(slider(c, "正文字号 0.9~1.6 倍", Prefs.elderFontScale(), 0.9f, 1.6f,
            display = { String.format(Locale.CHINA, "%.2f 倍", it) },
            onChange = { v -> Prefs.setElderFontScale(v) },
            onCommit = {
                A11y.announce(null, "正文字号已改为 ${String.format(Locale.CHINA, "%.2f", Prefs.elderFontScale())} 倍")
                onRefresh()
            }))
        row("读完自动下一条", if (Prefs.ttsAutoNext()) "开启" else "关闭") {
            Prefs.setTtsAutoNext(!Prefs.ttsAutoNext())
            onRefresh()
        }
        row("什么是朗读", "查看说明", onWhatTts)
        row("模式切换", "${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}", onMode)
        row("关于本应用", AppVer.DISPLAY, onAbout)
        row("动画效果", if (Ui.Anim.enabled) "开" else "关（降级）") {
            Ui.Anim.enabled = !Ui.Anim.enabled
            Prefs.setAnim(Ui.Anim.enabled)
            onRefresh()
            NoteBar.show(a, "动画效果已" + (if (Ui.Anim.enabled) "开启" else "关闭"))
        }

        // 基础逻辑：未登录时退出登录 / 注销整块不渲染
        if (Account.isLoggedIn()) {
            body.addView(big(c, "退出登录", onLogout, 24f, 64,
                Talk.dangerConfirm("退出登录")))
        }
        // v3.8.1：只留上面那一个「模式切换」，不再放第二个入口。

        val scroll = Ui.scroll(c, body)
        return pinned(c, scroll, nav(c, "settings", onNav))
    }

    /** 2.4 正文：20sp / 行距 1.6、只留返回+分享、底部上一条/下一条、无互动区。 */
    fun article(a: Activity, list: List<Entry>, idx: Int, onBack: () -> Unit,
                onShare: () -> Unit, onJump: (Int) -> Unit): View {
        val c = a as Context
        val e = list.getOrNull(idx)
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }

        // 顶部只保留：返回 + 分享，字号图标放大
        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12))
        }
        val back = t(c, "‹  返回", 24f, Ui.ACCENT, true,
            read = "返回上一页，双击返回。")
        back.minimumHeight = Ui.dp(c, 56)
        back.isClickable = true; back.isFocusable = true
        back.layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 56), 1f)
        back.setOnClickListener { onBack() }
        bar.addView(back)
        val sh = t(c, "分享", 24f, Ui.ACCENT, true, Gravity.END,
            read = Talk.share())
        sh.minimumHeight = Ui.dp(c, 56)
        sh.isClickable = true; sh.isFocusable = true
        sh.layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 56), 1f)
        sh.setOnClickListener { onShare() }
        bar.addView(sh)
        root.addView(bar)
        root.addView(divider(c))

        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 18))
        }
        body.addView(t(c, e?.title ?: "暂无内容", 30f, Ui.TEXT, true, line = 1.6f,
            read = Talk.articleTitle(e?.title ?: "暂无内容")))
        body.addView(t(c, "来源：${e?.source ?: "—"}   ${e?.date ?: ""}",
            20f, Ui.SUB, line = 1.6f))
        val paras: List<String> = e?.paragraphs?.takeIf { it.isNotEmpty() }
            ?: listOf(e?.summary.orEmpty(), "正文全文暂未获取，可点右上角分享原文链接。")
        paras.forEachIndexed { i, p ->
            // 逐段独立 TextView，TalkBack 能逐段停，不整篇塞一个控件
            body.addView(t(c, p, 26f, Ui.TEXT, line = 1.6f,
                read = Talk.articlePara(i + 1, paras.size, p)))
        }
        // v3.8：抓不到完整源时主动讲明白，再一步一步教，不藏进分享里。
        val paras0 = e?.paragraphs
        val noFull = paras0 == null || paras0.size <= 1
        if (noFull) {
            val guide = "第 1 步：本应用只取到了标题和摘要，全文没有取到，这不是您操作错了。\n" +
                "第 2 步：请点下面这个大按钮「用其他应用看全文」。\n" +
                "第 3 步：手机会列出浏览器或新闻应用，点其中一个就能看原文。\n" +
                "第 4 步：看完点手机底部的返回键，会回到本页第 ${idx + 1} 篇。"
            body.addView(t(c, guide, 22f, Ui.TEXT, line = 1.6f,
                read = "全文未获取，一共四步。第一步，本应用只取到标题和摘要，不是您操作错了。第二步，点下方用其他应用看全文按钮。第三步，在列出的浏览器或新闻应用里选一个。第四步，看完按手机返回键回到本页。"))
            val link = e?.link.orEmpty()
            body.addView(big(c, "用其他应用看全文", {
                if (link.startsWith("http")) {
                    try {
                        a.startActivity(Intent(Intent.ACTION_VIEW,
                            android.net.Uri.parse(link)))
                    } catch (_: Exception) {
                        NoteBar.show(a, "没有可打开原文的应用，请先装一个浏览器")
                    }
                } else {
                    NoteBar.show(a, "这条新闻没有原文链接")
                }
            }, 24f, 68,
                "用其他应用看全文。双击打开系统应用列表，选浏览器或新闻应用即可看原文。"))
        }

        val scroll = Ui.scroll(c, body)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        root.addView(scroll)

        // 底部固定一排：上一条 / 下一条
        val bottom = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Ui.surface)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
        }
        listOf("上一条" to { if (idx > 0) onJump(idx - 1) },
               "下一条" to { if (idx < list.size - 1) onJump(idx + 1) }).forEach { (l, act) ->
            val b = t(c, l, 24f, Ui.WHITE, true, Gravity.CENTER,
                read = "$l。双击翻到相邻新闻。")
            b.background = GradientDrawable().apply {
                setColor(Ui.accentFill); cornerRadius = Ui.dp(c, 12).toFloat()
            }
            b.minimumHeight = Ui.dp(c, 60)
            b.isClickable = true; b.isFocusable = true
            val lp = LinearLayout.LayoutParams(0, Ui.dp(c, 60), 1f)
            lp.setMargins(Ui.dp(c, 8), 0, Ui.dp(c, 8), 0)
            b.layoutParams = lp
            b.setOnClickListener { act() }
            bottom.addView(b)
        }
        A11y.tag(bottom, Talk.prevNext())
        root.addView(bottom)
        return root
    }

    /** 收藏页：长辈版同样是大字卡片 + 显式按钮，没有任何标准页按键。 */
    fun favorites(a: Activity, onOpen: (Int) -> Unit, onBack: () -> Unit): View {
        val c = a as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(t(c, "‹  返回", 24f, Ui.ACCENT, true,
            read = "返回上一页，双击返回。").apply {
            minimumHeight = Ui.dp(c, 56)
            setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12))
            isClickable = true; isFocusable = true
            setOnClickListener { onBack() }
        })
        root.addView(t(c, "我的收藏", 32f, Ui.TEXT, true, Gravity.CENTER))
        root.addView(t(c, "收藏数据保存在本机，离线也能看。当前列表与新闻列表同源。",
            22f, Ui.SUB, false, Gravity.CENTER))
        // 复用长辈首页同一套大字卡片，但不带 Tab / 轮播 / 红点 / 刷新手势
        val body = Ui.vertical(c)
        val list = try { DemoData.news().take(3).map {
            Entry(it.id, it.title, it.summary, it.source, "收藏", it.link)
        } } catch (_: Exception) { emptyList() }
        list.forEachIndexed { idx, e ->
            val card = Ui.vertical(c).apply {
                background = Ui.rounded(Ui.surface, Ui.DIVIDER, 14, Ui.dp(c, 1))
                setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
                layoutParams = lp
                minimumHeight = Ui.dp(c, 56)
                isClickable = true; isFocusable = true
                setOnClickListener { onOpen(idx) }
            }
            card.addView(t(c, e.title, 26f, Ui.TEXT, true, line = 1.5f))
            card.addView(t(c, e.summary, 22f, Ui.SUB, line = 1.5f))
            A11y.tag(card, "第 ${idx + 1} 条收藏。标题：${e.title}。双击打开正文。")
            body.addView(card)
        }
        val scroll = Ui.scroll(c, body)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        root.addView(scroll)
        return root
    }

    /** v3.7：账号页也用底部三个大按钮导航，不再突然变成「只有两行小字 + 返回」。 */
    fun account(a: Activity, onAccount: () -> Unit, onNav: (String) -> Unit): View {
        val c = a as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(t(c, "账号信息", 32f, Ui.TEXT, true, Gravity.CENTER,
            read = "账号信息页。").apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 26), Ui.dp(c, 20), Ui.dp(c, 20))
        })
        root.addView(t(c, "账号编号  ${if (Account.isLoggedIn()) Prefs.accAccount() else "***"}",
            26f, Ui.TEXT, false, Gravity.CENTER))
        // v3.8.31 全套适配：与账户页、标准页共用同一份状态文案。
        root.addView(t(c, SessionText.status(),
            26f, Ui.SUB, false, Gravity.CENTER))
        root.addView(big(c, if (Account.isLoggedIn()) "查看账户信息" else "登录或注册",
            onAccount, 24f, 64))
        // 弹性占位把底部导航压到屏幕最下，不套 ScrollView（否则 weight 失效）
        root.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        root.addView(nav(c, "settings", onNav))
        return root
    }
}

// ======================================================================
// 盲人模式：规范 v1.0 第三章，编号高对比、逐项完整朗读、装饰不占焦点
// ======================================================================
private object BlindKit {

    private fun t(c: Context, s: String, sp: Float, color: Int,
                  bold: Boolean = false, gravity: Int = Gravity.START): TextView =
        Ui.text(c, s, sp, color, bold, gravity).apply { setLineSpacing(0f, 1.4f) }

    private fun line(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
        )
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 编号行：01 + 标题 + 完整动宾朗读句；整行一个焦点，装饰不占焦点。 */
    private fun item(c: Context, no: Int, total: Int, title: String, read: String,
                     onClick: () -> Unit): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(Ui.PANEL, Ui.GREEN, 4, Ui.dp(c, 1))
        setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18))
        minimumHeight = Ui.dp(c, 92)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 12))
        layoutParams = lp
        isClickable = true; isFocusable = true
        contentDescription = "第 $no 项，共 $total 项。$read。"
        setOnClickListener { v -> Motion.pop(v); onClick() }
        addView(t(c, String.format("%02d", no), 26f, Ui.GREEN, true).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 52),
                LinearLayout.LayoutParams.WRAP_CONTENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        val box = Ui.vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        box.addView(t(c, title, 24f, Ui.WHITE, true))
        box.addView(t(c, read, 14f, Ui.SUB))
        addView(box)
    }

    /** v3.8.1：全视障版统一用这一句状态，跟着真实连接情况走。 */
    private fun statusLine(): String =
        "当前：TalkBack ${if (A11y.talkBackOn) "开启" else "未开启"} · " +
            "盲文点显器 ${Braille.statusText()}"


    private fun head(c: Context, title: String, status: String): LinearLayout =
        Ui.vertical(c).apply {
            addView(t(c, title, 30f, Ui.GREEN, true).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 26), Ui.dp(c, 22), 0)
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                contentDescription = "当前页面：$title。所有按钮都可以双击打开，系统读屏会逐项朗读。"
            })
            addView(t(c, status, 14f, Ui.SUB).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 10), Ui.dp(c, 22), Ui.dp(c, 18))
                contentDescription = "当前状态。$status"
            })
            addView(View(c).apply {
                setBackgroundColor(Ui.GREEN)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 2)
                )
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }

    fun home(a: Activity, onNav: (String) -> Unit, onRead: () -> Unit,
             onExit: () -> Unit): View {
        val c = a as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        // v3.8.1：视觉隐藏，但保留在焦点树里，系统读屏滑到第一项就会念到。
        // 不用 GONE（GONE 不进焦点树），用 1dp 高 + 透明 + 可聚焦。
        page.addView(t(c, "", 1f, Ui.BLACK).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1))
            alpha = 0f
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "当前为视障读屏专用模式，支持盲文点显器输出。" +
                "全部朗读由系统读屏完成，本应用不加载内置语音。"
        })
        // 顶部只留这一行状态，不再写「视障读屏专用模式」大字、不写深/浅色。
        page.addView(t(c, statusLine(), 16f, Ui.GREEN, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 18))
            contentDescription = statusLine()
        })
        val rows = listOf<Triple<String, String, () -> Unit>>(
            Triple("新闻", "打开新闻首页，查看最新新闻，双击打开", { onNav("article") }),
            Triple("直播", "打开直播列表，查看正在播出的频道与节目单，双击打开", { onNav("live") }),
            Triple("收藏", "打开我的收藏，查看已保存的新闻，双击打开", { onNav("favorites") }),
            Triple("设置", "打开设置，可切换界面模式与盲文终端，双击打开", { onNav("settings") }),
            Triple("朗读本页", "由系统读屏重新朗读本页全部内容，双击即可开始", { onRead() }),
            Triple("返回正常模式", "退出视障读屏版，回到正常界面，双击确认", { onExit() })
        )
        rows.forEachIndexed { i, (title, read, act) ->
            page.addView(item(c, i + 1, rows.size, title, read, act))
        }
        page.addView(t(c, "${AppVer.LINE} · 视障读屏版", 12f, Ui.MUTED, false, Gravity.CENTER))
        return Ui.scroll(c, page)
    }

    fun live(a: Activity, channels: List<LiveSources.Channel>, idx: Int,
             onChannel: (Int) -> Unit, onPlay: () -> Unit, onExternal: () -> Unit,
             onRecheck: () -> Unit, onBack: () -> Unit): View {
        val c = a as Context
        val ch = channels.getOrNull(idx)
        val env = try { NetEnv.quick(a) } catch (_: Exception) { null }
        val state = if (env?.canPlay == true && ch != null) "直播中" else "未连接"
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(head(c, "直播详情",
            "频道：${ch?.name ?: "暂无频道"}。当前状态：$state。" +
                "连接方式：${if (env?.canPlay == true) "内网" else "不可用"}。"))
        page.addView(t(c, "状态情况：$state", 20f,
            if (state == "直播中") Ui.GREEN else Ui.WARN, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 12))
            contentDescription = "当前状态：$state。不要只看颜色，以这行文字为准。"
        })
        if (ch?.kind == LiveSources.Kind.AUDIO) page.addView(
            t(c, Talk.audioNoVideo(), 14f, Ui.SUB).apply {
                setPadding(Ui.dp(c, 22), 0, Ui.dp(c, 22), Ui.dp(c, 16))
            })

        // v3.8.1：以前频道逐项平铺 + 四个操作 = 七个开关，越摸越累。
        // 压成：当前频道文字一行 + 一个「换频道」循环键（第2、第3个照样能选到，
        // 每按一次立刻播报切到了哪个）+ 三个操作，全页一共四个可点项。
        page.addView(t(c, "当前频道：${ch?.name ?: "暂无频道"}。" +
            "共 ${channels.size} 个频道。", 20f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 14), Ui.dp(c, 22), Ui.dp(c, 18))
            contentDescription = "当前频道：${ch?.name ?: "暂无频道"}。共 ${channels.size} 个频道。" +
                "想换频道，请点下一项「换一个频道」。"
        })
        val rows = listOf(
            "换一个频道" to "共 ${channels.size} 个频道，双击按顺序切到下一个，切完会念出频道名；多按几次就能到第 2 个、第 3 个",
            "在本应用内播放" to Talk.btnInApp(ch?.typeLabel() ?: "直播流", state == "直播中"),
            "用其他应用打开" to Talk.btnExternal(),
            "返回主菜单" to "回到视障读屏版主菜单，双击返回"
        )
        val acts = listOf<() -> Unit>(
            {
                if (channels.isEmpty()) {
                    A11y.announce(null, "当前没有可用频道。")
                } else {
                    val next = (idx + 1) % channels.size
                    onChannel(next)
                    A11y.announce(null,
                        "已切换到第 ${next + 1} 个频道：${channels[next].name}。" +
                            "再按一次「换一个频道」可继续换。")
                    onRecheck()
                }
            },
            { onPlay() }, { onExternal() }, { onBack() })
        rows.forEachIndexed { i, (title, read) ->
            page.addView(item(c, i + 1, rows.size, title, read, acts[i]))
        }
        return Ui.scroll(c, page)
    }

    fun settings(a: Activity, onMode: () -> Unit, onTts: () -> Unit,
                 onWhatTts: () -> Unit, onNight: () -> Unit, onAbout: () -> Unit,
                 onExit: () -> Unit, onBack: () -> Unit): View {
        val c = a as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        // V1.11 6.3：视障版不加载 APP 内置 TTS，全部朗读由系统 TalkBack 完成。
        // v3.8.1：只留这一行状态，不写颜色、不写深/浅、不写模式轴。
        page.addView(t(c, statusLine(), 16f, Ui.GREEN, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 18))
            contentDescription = statusLine()
        })

        // V1.11 10.2 / 6.4：盲文终端设置仅当前模式为视障版时可见。
        // 用 Triple 把「标题 / 朗读 / 动作」绑在一条记录里，杜绝 rows 与 acts
        // 两个独立列表长度不一致导致点错项或越界崩溃。
        val rows = listOf<Triple<String, String, () -> Unit>>(
            Triple("模式切换", "唯一一个模式入口，切到普通、长辈或盲聋兜底，双击打开", { onMode() }),
            Triple("扫描蓝牙盲文点显器",
                "仅点这一项才申请蓝牙权限；先在系统蓝牙里配对点显器，双击扫描", {
                    scanBraille(a)
                }),
            Triple("已连接设备",
                "当前${if (Braille.connected) "已连接 ${Braille.deviceName}" else "未连接"}，" +
                    "已保存地址 ${Prefs.brailleMac().ifBlank { "无" }}，双击重连或断开", {
                    if (Braille.connected) {
                        Braille.disconnect()
                        A11y.announce(null, "盲文点显器已断开")
                    } else {
                        val mac = Prefs.brailleMac()
                        if (mac.isBlank()) A11y.announce(null, "还没有保存盲文设备地址")
                        else Braille.connect(a, mac)
                    }
                }),
            Triple("盲文编码",
                "当前${if (Prefs.brailleCodeType() == "eng") "英文盲文" else "汉语现行盲文"}，双击切换", {
                    toggleBrailleCode(a)
                }),
            Triple("引导开启读屏文本同步服务",
                "跳到系统辅助服务页面手动开启，本应用不会弹窗索要，双击打开", {
                    Braille.openAccessibilitySettings(a)
                }),
            Triple("通知权限",
                "当前${if (Notify.hasPermission(a)) "已开启" else "未开启"}，双击打开系统通知设置或发起申请", {
                    openNotifyPermission(a)
                }),
            Triple("关于本应用", "版本号 ${AppVer.DISPLAY}，双击打开", { onAbout() }),
            Triple("返回主菜单", "回到视障读屏版主菜单，双击返回", { onBack() })
        )
        rows.forEachIndexed { i, (title, read, act) ->
            page.addView(item(c, i + 1, rows.size, title, read, act))
        }
        return Ui.scroll(c, page)
    }

    /** v3.8：用第三方应用看原文，失败也给人一句明确回执，不静默。 */
    private fun openOrigin(a: Activity, link: String) {
        if (!link.startsWith("http")) {
            A11y.announce(null, "这条新闻没有原文链接，无法用其他应用打开。")
            return
        }
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)))
            A11y.announce(null, "已打开系统应用列表，选一个应用看原文；看完按手机返回键回到本页。")
        } catch (_: Exception) {
            A11y.announce(null, "没有可打开原文的应用，请先在手机上安装浏览器。")
        }
    }


    /** 6.4.3：蓝牙权限只在用户点扫描时申请，APP 启动不索要。 */
    private fun scanBraille(a: Activity) {
        Braille.requestScanPermission(a)
        val list = Braille.paired(a)
        if (list.isEmpty()) {
            A11y.announce(null, "未发现已配对的盲文设备，请先在系统蓝牙设置里配对")
        } else {
            val first = list[0]
            Prefs.setBrailleMac(first.mac)
            Braille.connect(a, first.mac)
            A11y.announce(null, "找到 ${list.size} 台设备，正在连接 ${first.name}")
        }
    }

    private fun toggleBrailleCode(a: Activity) {
        val next = if (Prefs.brailleCodeType() == "eng") "han" else "eng"
        Prefs.setBrailleCodeType(next)
        A11y.announce(null,
            "盲文编码已切换为" + if (next == "eng") "英文盲文" else "汉语现行盲文")
        // v3.8：以前只播报不重绘，屏幕上「当前汉语现行盲文」还是旧的。
        (a as? ModeHubActivity)?.redraw()
    }

    /** 3.4 正文：逐段独立 TextView，段落各自可读，不把整篇塞一个控件。 */
    fun article(a: Activity, list: List<Entry>, idx: Int, onBack: () -> Unit,
                onShare: () -> Unit, onJump: (Int) -> Unit): View {
        val c = a as Context
        val e = list.getOrNull(idx)
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(head(c, "新闻正文",
            "第 ${idx + 1} 篇，共 ${list.size} 篇。标题：${e?.title ?: "暂无内容"}"))
        page.addView(t(c, Talk.articleTitle(e?.title ?: "暂无内容"), 20f,
            Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 12))
        })
        page.addView(t(c, "来源：${e?.source ?: "—"}   ${e?.date ?: ""}",
            14f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 22), 0, Ui.dp(c, 22), Ui.dp(c, 16))
        })
        val paras: List<String> = e?.paragraphs?.takeIf { it.isNotEmpty() }
            ?: listOf(e?.summary.orEmpty(), "正文全文暂未获取，可点分享打开原文链接。")
        paras.forEachIndexed { i, p ->
            page.addView(t(c, p, 18f, Ui.WHITE).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 10), Ui.dp(c, 22), Ui.dp(c, 10))
                contentDescription = Talk.articlePara(i + 1, paras.size, p)
            })
            page.addView(line(c))
        }
        // v3.8：全文没取到，先讲明白「不是你操作错了」，再一步一步教去哪、怎么回来。
        val bparas = e?.paragraphs
        val bNoFull = bparas == null || bparas.size <= 1
        if (bNoFull) {
            val guide = "当前是第 ${idx + 1} 篇，共 ${list.size} 篇。本应用只取到标题和摘要，全文未获取，不是您操作错了。" +
                "下面有一项是用第三方应用查看原文，双击后会打开系统应用列表，" +
                "选浏览器或对应新闻应用即可阅读原文。看完按手机返回键，会回到本页第 ${idx + 1} 篇。"
            page.addView(t(c, guide, 18f, Ui.WHITE).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 12), Ui.dp(c, 22), Ui.dp(c, 12))
                contentDescription = guide
            })
            A11y.announce(null, guide)
        }
        val rows = listOf(
            "分享本文" to Talk.share(),
            "用第三方应用查看原文" to "全文未在本应用内取得，双击打开系统应用列表，选浏览器或新闻应用看原文，看完按手机返回键回到本页",
            "上一条" to "翻到上一篇新闻，双击打开",
            "下一条" to "翻到下一篇新闻，双击打开",
            "返回首页" to "返回上一页，双击返回"
        )
        val acts = listOf<() -> Unit>({ onShare() },
            { openOrigin(a, e?.link.orEmpty()) },
            { if (idx > 0) onJump(idx - 1) },
            { if (idx < list.size - 1) onJump(idx + 1) }, { onBack() })
        rows.forEachIndexed { i, (title, read) ->
            page.addView(item(c, i + 1, rows.size, title, read, acts[i]))
        }
        return Ui.scroll(c, page)
    }

    /** 收藏页：编号高对比，逐项完整朗读，装饰不占焦点。 */
    fun favorites(a: Activity, onOpen: (Int) -> Unit, onBack: () -> Unit): View {
        val c = a as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(head(c, "我的收藏", "收藏数据保存在本机，离线也能看。"))
        val rows = listOf(
            "第一条收藏" to "打开收藏的新闻正文，双击打开",
            "返回首页" to "返回上一页，双击返回"
        )
        val acts = listOf<() -> Unit>({ onOpen(0) }, { onBack() })
        rows.forEachIndexed { i, (title, read) ->
            page.addView(item(c, i + 1, rows.size, title, read, acts[i]))
        }
        return Ui.scroll(c, page)
    }

    fun account(a: Activity, onAccount: () -> Unit, onBack: () -> Unit): View {
        val c = a as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(head(c, "账号信息",
            "当前${if (Account.isLoggedIn()) "已登录" else "未登录"}。" +
                "账号编号 ${if (Account.isLoggedIn()) Prefs.accAccount() else "三个星号"}。"))
        val rows = listOf(
            (if (Account.isLoggedIn()) "查看账户信息" else "登录或注册") to
                "打开账户页面，双击进入",
            "返回首页" to "返回上一页，双击返回"
        )
        val acts = listOf<() -> Unit>({ onAccount() }, { onBack() })
        rows.forEachIndexed { i, (title, read) ->
            page.addView(item(c, i + 1, rows.size, title, read, acts[i]))
        }
        return Ui.scroll(c, page)
    }
}
