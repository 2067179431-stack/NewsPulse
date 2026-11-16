package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 测试模式：与主菜单完全不是一套 UI 的纯黑调试台。
 * 没有靛蓝工具栏、没有抽屉、没有底部四键；密码校验通过后整屏切到这里。
 * 6 个一级菜单，每层都有返回。
 */
class TestModeActivity : AppCompatActivity() {

    private lateinit var stage: FrameLayout
    private lateinit var crumb: TextView
    private var level = 0          // 0=一级菜单，1=子菜单，2=结果
    private var which = -1
    private val main = Handler(Looper.getMainLooper())

    private val netClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(header(c))
        val line = View(c).apply {
            setBackgroundColor(Ui.GREEN)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
            )
        }
        root.addView(line)
        crumb = mono(c, "ROOT / TEST MODE", 10f, Ui.GREEN).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 4))
            layoutParams = lp
        }
        root.addView(crumb)
        stage = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(stage)
        root.addView(mono(c, "RETURN = 返回主菜单    ·    独立于主界面", 10f, Ui.GREEN).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 14))
            layoutParams = lp
        })
        setContentView(root)
        showMenu()
    }

    private fun header(c: Context): LinearLayout = Ui.horizontal(c).apply {
        setPadding(Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 12))
        val back = mono(c, "<", 20f, Ui.WHITE).apply {
            setOnClickListener { goBack() }
            setPadding(0, 0, Ui.dp(c, 16), 0)
        }
        addView(back)
        addView(mono(c, "TEST MODE / v2.0", 14f, Ui.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER
        })
        val dot = View(c).apply {
            background = Ui.rounded(Ui.GREEN, 0, 6)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 10), Ui.dp(c, 10))
        }
        addView(dot)
    }

    private fun mono(c: Context, s: String, size: Float, color: Int): TextView =
        Ui.text(c, s, size, color).apply { typeface = Typeface.MONOSPACE }

    private fun put(view: View) {
        stage.removeAllViews()
        stage.addView(view)
    }

    private fun scroll(c: Context, body: LinearLayout): ScrollView = Ui.scroll(c, body).apply {
        setBackgroundColor(Ui.BLACK)
    }

    // ---------- 一级菜单 ----------

    private val items = listOf(
        "网络测试", "新闻源测试", "视频源测试",
        "最新字幕条类型预览", "账号与双重认证测试",
        "降级与自检测试", "关于测试模式",
        "内网与专网选路测试", "看原始页面"
    )

    private fun showMenu() {
        level = 0; which = -1
        crumb.text = "ROOT / TEST MODE"
        val c = this as Context
        val body = Ui.vertical(c)
        items.forEachIndexed { i, name ->
            val row = Ui.horizontal(c).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 58)
                )
                layoutParams = lp
                setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 14), 0)
            }
            row.addView(mono(c, String.format("%02d", i + 1), 13f, Ui.GREEN).apply {
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(c, 40), LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
            row.addView(mono(c, name, 15f, Ui.WHITE).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(mono(c, ">", 14f, 0xFF6B7280.toInt()))
            row.setOnClickListener { showSub(i) }
            body.addView(row)
            body.addView(View(c).apply {
                setBackgroundColor(0xFF222222.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
                )
            })
        }
        put(scroll(c, body))
    }

    // ---------- 二级 ----------

    private fun showSub(i: Int) {
        level = 1; which = i
        crumb.text = "ROOT / ${String.format("%02d", i + 1)} ${items[i]}"
        val c = this as Context
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
        }
        body.addView(subTitle(c, items[i]))
        body.addView(resultBox(c))

        when (i) {
            0 -> {
                subMenu(c, body, "网络延迟检测测试") { showLatency() }
                subMenu(c, body, "在线服务连接性测试") { showConnectivity() }
                subMenu(c, body, "在线服务器预留配置") {
                    setResult(listOf(
                        "服务器 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置（预留位）"}",
                        "说明   : 自检据此判定是否进入离线登录"
                    ))
                    Dialogs.input(c, "在线服务器预留地址",
                        "留空 = 未配置；只本地保存，不真连", Prefs.serverUrl()) { v ->
                        Prefs.setServerUrl(v)
                        setResult(listOf(
                            "服务器 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置（预留位）"}",
                            "状态   : 仅本地保存，不真连、不存凭证",
                            "结论   : 下次启动自检会按此配置判定",
                            "提示   : 接真服务端时替换 SelfCheck.check 的健康检查分支"
                        ))
                    }
                }
            }
            1 -> {
                subMenu(c, body, "国内新闻源 · 中新网") { probeRss("中新网", NewsSources.DOMESTIC_URL) }
                subMenu(c, body, "国际新闻源 · CGTN") { probeRss("CGTN", NewsSources.WORLD_URL) }
                subMenu(c, body, "虚拟源 · 富士站 / 静听年华") { probeHubs(c) }
            }
            2 -> {
                subMenu(c, body, "列出视频源") {
                    val list = VideoSources.all()
                    setResult(list.mapIndexed { k, src ->
                        "${String.format("%02d", k + 1)} ${src.name} : ${src.url}"
                    } + listOf(
                        "合计   : ${list.size} 个源",
                        "节目位 : ${VideoSources.entries().size} 条（历史节目三排）"
                    ))
                }
                subMenu(c, body, "添加视频源") {
                    setResult(listOf("弹出输入框：填名称与地址"))
                    Dialogs.addSource(c) { name, url ->
                        VideoSources.add(name, url)
                        setResult(listOf(
                            "已添加 : $name",
                            "地址   : $url",
                            "当前   : ${VideoSources.all().size} 个源",
                            "结论   : OK / 视频页刷新后生效"
                        ))
                    }
                }
                subMenu(c, body, "删除最后一个视频源") {
                    val n = VideoSources.all().size
                    VideoSources.remove(n - 1)
                    setResult(listOf("已删除最后一个", "当前 : ${VideoSources.all().size} 个源"))
                }
                subMenu(c, body, "恢复默认视频源") {
                    VideoSources.reset()
                    setResult(listOf("已恢复默认", "当前 : ${VideoSources.all().size} 个源"))
                }
            }
            3 -> {
                subMenu(c, body, "最新 / 突发 类型判定") {
                    setResult(Breaking.demo().map { t ->
                        val tag = if (Breaking.classify(t) == Breaking.Type.BREAKING) "[突发]" else "[最新]"
                        "$tag $t"
                    } + listOf("结论 : 平时不切字，命中突发信号才变"))
                }
                subMenu(c, body, "预览字幕条组件（可动画）") {
                    val w = TickerWidget(c) { }
                    val demo = Breaking.demo().mapIndexed { k, t ->
                        Entry("ticker:$k", t, "", "预览", "—")
                    }
                    w.submit(demo)
                    val wrap = Ui.vertical(c).apply {
                        addView(w.view)
                        addView(mono(c, "  >  左标签固定「最新」，突发才切「突发」", 12f, Ui.GREEN))
                        addView(mono(c, "  >  右侧文字向上滚出、下一条从下进", 12f, Ui.GREEN))
                        addView(mono(c, "  >  超长标题平滑跑马灯，不磕巴", 12f, Ui.GREEN))
                    }
                    put(scroll(c, wrap))
                }
                subMenu(c, body, "切换动画开关（跟手/降级）") {
                    Ui.Anim.enabled = !Ui.Anim.enabled
                    Prefs.setAnim(Ui.Anim.enabled)
                    setResult(listOf(
                        "动画效果 : ${if (Ui.Anim.enabled) "ON" else "OFF（静态降级）"}",
                        "影响范围 : 字幕条 / 轮播 / 弹窗 / 列表错峰"
                    ))
                }
            }
            4 -> {
                subMenu(c, body, "UUID 发行流程预览") {
                    setResult(listOf("已触发：注册 → 发行中 → 已发行（两步渐出弹窗）"))
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                        "账户已注册成功，UUID 正在发行中",
                        listOf("正在为本地测试账号生成 UUID，请稍候。"),
                        SelfCheck.CODE_LOGIN) {
                        SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                            "UUID 已发行完成",
                            listOf("UUID 已写入本地账号，可在「我的」页面查看。"),
                            SelfCheck.CODE_LOGIN) {
                            setResult(listOf(
                                "流程 : 注册 → 发行中 → 已发行",
                                "结论 : OK / 仅本地演示"
                            ))
                        }
                    }
                }
                subMenu(c, body, "头像墙纸一键换（账户页）") {
                    startActivity(Intent(c, AccountActivity::class.java))
                    setResult(listOf(
                        "已打开账户页",
                        "4 套默认款 + 上传，随时随地一键更换",
                        "与主菜单状态同步"
                    ))
                }
                subMenu(c, body, "双重认证 TOTP 旁路入口") {
                    startActivity(Intent(c, TwoFactorTestActivity::class.java))
                    setResult(listOf(
                        "已进入黑色独立页（离线也能看全套）",
                        "UI : 与主菜单在线版不是一套",
                        "页面 : 总览 / 绑定 / 验证 / 恢复码 / 登录 / 重绑"
                    ))
                }
                subMenu(c, body, "查看本地账号状态") {
                    setResult(listOf(
                        "登录   : ${if (Account.isLoggedIn()) "已登录" else "未登录"}",
                        "用户名 : ${Account.displayName()}",
                        "账号   : ${Prefs.accAccount().ifBlank { "—" }}",
                        "UUID   : ${Prefs.accUuid().ifBlank { "未发行" }}",
                        "2FA    : ${if (AppState.twoFactorAvailable()) "在线可用" else "离线不可用"}"
                    ))
                }
            }
            5 -> {
                subMenu(c, body, "预览橙色弹窗 8081") {
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_ORANGE,
                        "进入离线模式",
                        listOf(SelfCheck.TXT_OFFLINE_1, SelfCheck.TXT_OFFLINE_2),
                        SelfCheck.CODE_OFFLINE) { }
                    setResult(listOf("已触发 8081 预览"))
                }
                subMenu(c, body, "预览黄色弹窗 8082") {
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                        "进入离线登录",
                        listOf(SelfCheck.TXT_LOGIN_1, SelfCheck.TXT_LOGIN_2),
                        SelfCheck.CODE_LOGIN) { }
                    setResult(listOf("已触发 8082 预览"))
                }
                subMenu(c, body, "预览红色 DEBUG 8083") {
                    SelfCheck.debugNotice(this@TestModeActivity, "测试模式手动触发的调试通知") { }
                    setResult(listOf("已触发 8083 预览"))
                }
                subMenu(c, body, "重新运行启动自检") {
                    setResult(listOf("自检进行中…"))
                    SelfCheck.check(this@TestModeActivity) { r ->
                        setResult(listOf(
                            "网络连通 : ${if (r.networkOk) "OK" else "FAIL"}",
                            "设备能力 : ${if (r.capabilityOk) "OK" else "DEGRADE"}",
                            "在线服务 : ${if (r.onlineOk) "OK" else "未接入"}",
                            "结论     : ${if (r.offline) "进入离线模式" else "全部通过"}"
                        ))
                    }
                }
                subMenu(c, body, "设备降级提示") {
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                        "进入降级模式", listOf(SelfCheck.TXT_DEGRADE), SelfCheck.CODE_LOGIN) { }
                    setResult(listOf("已触发降级提示"))
                }
                subMenu(c, body, "切换演示数据开关") {
                    val v = !Prefs.demoMode(); Prefs.setDemo(v)
                    setResult(listOf("演示数据 : ${if (v) "ON" else "OFF"}", "结论 : OK"))
                }
            }
            6 -> {
                setResult(listOf(
                    "应用      : 拾闻 Classic v2.3",
                    "测试密码  : ${Prefs.password()}",
                    "minSdk    : 23 (Android 6.0)",
                    "UI        : 独立黑色调试台，不复用主菜单",
                    "网络      : 仅公开 https，不绕过访问控制",
                    "视频源    : 可添加，属于测试项目",
                    "2FA       : 旁路可进全套，离线主入口置灰"
                ))
                body.addView(Ui.button(c, "返回主菜单") {
                    startActivity(Intent(this@TestModeActivity, MainActivity::class.java))
                    finish()
                }.apply {
                    setTextColor(Ui.GREEN)
                    background = Ui.rounded(Ui.PANEL, Ui.GREEN, 6, Ui.dp(c, 1))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
                    ).apply { setMargins(0, Ui.dp(c, 14), 0, 0) }
                })
            }
            7 -> {
                subMenu(c, body, "专网敲门 · 10.31.3.10:28090") {
                    Intranet.detect(c) { ok ->
                        setResult(listOf(
                            "结果     : ${if (ok) "内网可达（富士专网 / 局域网）" else "内网不可达"}",
                            "耗时     : ${Intranet.lastProbeMs} ms",
                            "当前端点 : ${if (ok) "内网直连，DDNS 不碰" else "DDNS / 外网兜底"}",
                            "说明     : 不识别 VPN 名字，只看端口能不能连上"
                        ))
                    }
                }
                subMenu(c, body, "直播源状态 · 真检测是否开播") {
                    val all = LiveSources.all()
                    val lines = java.util.Collections.synchronizedList(
                        mutableListOf<String>())
                    val left = java.util.concurrent.atomic.AtomicInteger(all.size)
                    all.forEach { ch ->
                        val r = LiveSources.resolve(c, ch)
                        if (!ch.enabled || !r.ok) {
                            lines.add("${ch.typeLabel()} ${ch.name} : ${r.note}")
                            if (left.decrementAndGet() == 0) {
                                setResult(lines.sorted() + listOf("合计 : ${all.size} 个"))
                            }
                        } else {
                            LiveProbe.check(r.url) { pr ->
                                lines.add("${ch.typeLabel()} ${ch.name} : ${pr.label()} · ${pr.note}")
                                if (left.decrementAndGet() == 0) {
                                    setResult(lines.sorted() + listOf("合计 : ${all.size} 个"))
                                }
                            }
                        }
                    }
                }
                subMenu(c, body, "编辑端口映射（28090 → 25564）") {
                    Dialogs.input(c, "28090 的外网端口",
                        "填 DDNS 上转发的端口，留空 = 不映射", "25564") { v ->
                        val p = v.trim().toIntOrNull() ?: 0
                        Intranet.setWanPort(c, 28090, p)
                        setResult(listOf(
                            "28090 → ${if (p > 0) p else "未映射"}",
                            "说明 : 内网不可达且有映射时才走 DDNS"
                        ))
                    }
                }
                subMenu(c, body, "预览 8084「未能连接至内网」") {
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                        "未能连接至内网",
                        listOf(SelfCheck.TXT_INTRANET), SelfCheck.CODE_INTRANET) { }
                    setResult(listOf("已触发 8084 弹窗"))
                }
            }
            8 -> {
                subMenu(c, body, "看原始页面 · 富士站") { showRaw(Intranet.FUJI_NEWS) }
                subMenu(c, body, "看原始页面 · 静听年华（当前端点）") {
                    showRaw(Intranet.resolve(c, Intranet.BLOG_LAN).url)
                }
                subMenu(c, body, "看原始页面 · 幻享视界 M3U8") {
                    showRaw(LiveSources.VIDEO_FANTASY_URL)
                }
                subMenu(c, body, "看原始页面 · 富士高清 M3U8") {
                    showRaw(LiveSources.VIDEO_HD_URL)
                }
            }
        }
        put(scroll(c, body))
    }

    private fun subTitle(c: Context, s: String): TextView = mono(c, s, 17f, Ui.WHITE).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(0, 0, 0, Ui.dp(c, 12))
        layoutParams = lp
    }

    private fun subMenu(c: Context, body: LinearLayout, label: String, action: () -> Unit) {
        val row = mono(c, "  >  $label", 13f, Ui.GREEN).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            )
            layoutParams = lp
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.PANEL, 0, 4)
            setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0)
            setOnClickListener {
                level = 2
                crumb.text = "ROOT / ${String.format("%02d", which + 1)} / $label"
                action()
            }
        }
        body.addView(row)
        body.addView(Ui.space(c, 8))
    }

    private var resultView: LinearLayout? = null

    private fun resultBox(c: Context): View {
        val box = Ui.vertical(c).apply {
            background = Ui.rounded(Ui.PANEL, 0, 4)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 12)) }
        }
        box.addView(mono(c, "--- 结果 ---", 11f, Ui.GREEN))
        resultView = box
        return box
    }

    private fun setResult(lines: List<String>) {
        val box = resultView ?: return
        val c = this as Context
        while (box.childCount > 1) box.removeViewAt(1)
        lines.forEach {
            box.addView(mono(c, it, 12f, if (it.contains("FAIL") || it.contains("403")) Ui.ORANGE else 0xFFD1D5DB.toInt()).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, Ui.dp(c, 6), 0, 0)
                layoutParams = lp
            })
        }
    }

    // ---------- 真实检测 ----------

    private fun showLatency() {
        val c = this as Context
        setResult(listOf("正在测速…"))
        val targets = listOf(
            "中新网" to NewsSources.DOMESTIC_URL,
            "CGTN" to NewsSources.WORLD_URL,
            "IMG团队" to "https://imgnews.cn/news.php"
        )
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        var left = targets.size
        targets.forEach { (name, url) ->
            val t0 = System.currentTimeMillis()
            netClient.newCall(Request.Builder().url(url).head()
                .header("User-Agent", NewsSources.UA).build())
                .enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        lines.add("$name : -- ms  /  FAIL")
                        synchronized(this@TestModeActivity) {
                            left--; if (left == 0) main.post { setResult(lines.sorted()) }
                        }
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use { r ->
                            val ms = System.currentTimeMillis() - t0
                            lines.add("$name : ${ms}ms  /  HTTP ${r.code}")
                        }
                        synchronized(this@TestModeActivity) {
                            left--; if (left == 0) main.post { setResult(lines.sorted()) }
                        }
                    }
                })
        }
    }

    private fun showConnectivity() {
        setResult(listOf("正在检测在线服务…"))
        SelfCheck.check(this) { r ->
            setResult(listOf(
                "目标     : 公开在线服务（预留位）",
                "网络     : ${if (r.networkOk) "CONNECTED" else "OFFLINE"}",
                "能力     : ${if (r.capabilityOk) "OK" else "DEGRADE"}",
                "服务器   : ${if (r.serverConfigured) "已配置 ${Prefs.serverUrl()}" else "未配置（预留位）"}",
                "服务     : ${if (r.onlineOk) "REACHABLE" else "未接入 / OFFLINE"}",
                "结论     : ${when {
                    !r.serverConfigured -> "进入离线登录（服务器未配置）"
                    r.offline -> "进入离线模式"
                    else -> "全部通过"
                }}"
            ))
        }
    }

    private fun probeRss(name: String, url: String) {
        setResult(listOf("正在请求 $name …"))
        netClient.newCall(Request.Builder().url(url)
            .header("User-Agent", NewsSources.UA).build())
            .enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    main.post { setResult(listOf("$name : 网络不可达", "结论 : FAIL")) }
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        val body = r.body?.string().orEmpty().take(500_000)
                        val n = Regex("""<(?:item|entry)[\s>]""", RegexOption.IGNORE_CASE).findAll(body).count()
                        main.post {
                            setResult(listOf(
                                "$name : HTTP ${r.code}",
                                "条目数 : $n",
                                "结论   : ${if (r.isSuccessful && n > 0) "OK" else "WARN / 回退"}"
                            ))
                        }
                    }
                }
            })
    }

    private fun probeImg() {
        setResult(listOf("正在请求 IMG团队网站 …"))
        ImgHub.probe { code, note ->
            setResult(listOf("状态码 : $code", "说明   : $note", "快照   : 3 篇全文已内置"))
        }
    }

    // ---------- 返回栈 ----------

    /** 虚拟栏两个源逐条探连通 + 首行，用于确认页面结构。 */
    private fun probeHubs(c: Context) {
        val srcs = HubSources.sources(c)
        val lines = ArrayList<String>()
        val remain = java.util.concurrent.atomic.AtomicInteger(srcs.size)
        fun done() {
            if (remain.decrementAndGet() == 0) setResult(lines)
        }
        srcs.forEach { s ->
            if (s.url.isBlank()) {
                lines.add("${s.name} : ${s.note}")
                done()
            } else {
                Intranet.raw(s.url) { code, text ->
                    lines.add("${s.name} : HTTP $code / ${text.length} 字符")
                    lines.add("  端点 : ${s.url}")
                    lines.add("  首行 : ${text.lines().firstOrNull().orEmpty().take(90)}")
                    done()
                }
            }
        }
    }

    /** 「看原始页面」：把前 14 行贴进结果框，方便你截图给我收紧解析规则。 */
    private fun showRaw(url: String) {
        if (url.isBlank()) {
            setResult(listOf("地址为空 · 当前端点不可用"))
            return
        }
        Intranet.raw(url) { code, text ->
            val head = text.lines().take(14).map { it.take(110) }
            setResult(listOf("HTTP $code", "URL : $url", "--- 前 14 行 ---") + head)
        }
    }

    private fun goBack() {
        when (level) {
            2 -> showSub(which)
            1 -> showMenu()
            else -> finish()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { goBack(); return true }
        return super.onKeyDown(keyCode, event)
    }
}
