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
 * 测试模式（v22）：与主菜单完全不是一套 UI 的纯黑调试台。
 *
 * v22 新增：
 *  - 新闻源 / 视频源 / 直播源三类都能添加、删除、恢复默认；
 *  - 登录接口、在线服务器地址都有预留位与测试按钮（只存地址 / 只探可达性）；
 *  - 任何配置「保存到设置即应用」，不重启、不退出测试模式；
 *  - 改过配置后点退出，会重新跑一遍「初始化中」的完整启动自检再回主界面；
 *  - 新增 8091~8095 五个可交互报错弹窗，既能预览也会在真实校验失败时弹出。
 */
class TestModeActivity : AppCompatActivity() {

    private lateinit var stage: FrameLayout
    private lateinit var crumb: TextView
    private var level = 0          // 0=分类，1=类内列表，2=明细，3=结果
    private var which = -1         // 当前分类索引
    private var detailIdx = -1     // 当前明细索引
    private val main = Handler(Looper.getMainLooper())

    /** 进入测试模式时的配置快照：退出时比对，判断要不要重跑初始化自检。 */
    private var enteredFingerprint = ""
    private var exiting = false

    private val netClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        enteredFingerprint = Prefs.configFingerprint()
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(header(c))
        val line = View(c).apply {
            setBackgroundColor(Ui.STROKE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
            )
        }
        root.addView(line)
        crumb = mono(c, "测试模式 · v4.0.5", 10.5f, Ui.MUTED).apply {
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
        root.addView(mono(c, "返回键 = 返回 / 退出（改过配置会先重跑自检）", 10f, Ui.MUTED).apply {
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
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 6))
        addView(V4.backChip(c) { goBack() })
        addView(Ui.text(c, "测试模式", 17f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 10), 0, 0, 0)
        })
        addView(View(c).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        addView(V4.badge(c, "v4.0.5", Ui.SURFACE2, Ui.ACCENT, 10.5f))
    }

    private fun mono(c: Context, s: String, size: Float, color: Int): TextView =
        Ui.text(c, s, size, color).apply { typeface = Typeface.MONOSPACE }

    private fun put(view: View) {
        stage.removeAllViews()
        stage.addView(view)
    }

    private fun scroll(c: Context, body: LinearLayout): ScrollView = Ui.scroll(c, body).apply {
        setBackgroundColor(Ui.pageBg)
    }

    // ---------- 一级菜单 ----------

    private val items = listOf(
        "网络测试", "新闻源测试", "视频源测试",
        "最新字幕条类型预览", "账号与双重认证测试",
        "降级与自检测试", "关于测试模式",
        "内网链路测试", "看原始页面",
        "新闻源配置 · 添加/删除", "直播源配置 · 添加/删除",
        "接口预留 / 报错弹窗",
        "发现新版本弹窗", "手动更新（本地资源包）",
        "远端更新自检", "在线服务与更新流程", "滚动公告预览", "聚合新闻源总览",
        "下载日志", "查看日志"
    )

    /** 4.0：按四大类收口，保留全部 16 个旧测试项，并增加第 17 项「滚动公告预览」。 */
    private val groups = listOf(
        "连接与网络" to listOf(0, 7, 8),
        "内容源" to listOf(1, 2, 9, 10, 17),
        "客户端" to listOf(3, 4, 11, 16, 18, 19),
        "旧版测试项目" to listOf(5, 6, 12, 13, 14, 15)
    )

    private fun showMenu() {
        level = 0; which = -1; detailIdx = -1
        crumb.text = "测试模式 · ${groups.size} 个分类 · 共 ${items.size} 项"
        val c = this as Context
        val body = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 20)) }
        val subs = listOf(
            "网络连通、内网链路与页面预览",
            "新闻源、视频源、直播源配置与接口预留",
            "字幕条、账号双重认证、公告栏预览与报错弹窗",
            "自检、关于、版本更新与资源包流程"
        )
        groups.forEachIndexed { i, (name, members) ->
            val card = V4.card(c, 3)
            card.addView(V4.row(
                c, name, "${members.size} 项 · " + (subs.getOrNull(i) ?: ""),
                symbol = String.format("%02d", i + 1), symbolColor = Ui.ACCENT,
                rightText = "›", onClick = { showGroup(i) }
            ))
            body.addView(card)
        }
        body.addView(Ui.text(c, "测试模式独立于主界面；改动任何配置后退出会重新执行启动自检。",
            11.5f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 8), Ui.dp(c, 18), 0)
        })
        put(scroll(c, body))
    }

    /** 二级：列出该大类下的原明细，点进去才是原来的测试按钮页。 */
    private fun showGroup(i: Int) {
        level = 1; which = i; detailIdx = -1
        crumb.text = "测试模式 / ${groups[i].first}"
        val c = this as Context
        val body = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 20)) }
        val card = V4.card(c, 3)
        groups[i].second.forEachIndexed { pos, idx ->
            card.addView(V4.row(
                c, items[idx], "", symbol = String.format("%02d", idx + 1),
                symbolColor = Ui.ACCENT, rightText = "›",
                onClick = { showDetail(idx) }
            ))
            if (pos < groups[i].second.lastIndex) card.addView(Ui.divider(c))
        }
        body.addView(card)
        put(scroll(c, body))
    }

    // ---------- 二级 ----------

    private fun showDetail(i: Int) {
        level = 2; detailIdx = i
        crumb.text = "ROOT / 分类 / ${items[i]}"
        val c = this as Context
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
        }
        body.addView(subTitle(c, items[i]))
        body.addView(resultBox(c))

        when (i) {
            // v3.8.29：远端更新自检从关于页移到这里，仍保留可测。
            14 -> {
                subTitle(c, "远端更新自检（配置下发 · 页面包 · 草稿预览）")
                subMenu(c, body, "打开远端更新自检页") {
                    startActivity(android.content.Intent(this, RemoteUpdateActivity::class.java))
                }
                subMenu(c, body, "说明") {
                    setResult(listOf(
                        "引导地址 / 验签密钥 / 后台 Token 三栏填好，点「跑完整链路」。",
                        "服务端没起会写明卡在哪一步，不崩不白屏。",
                        "这一项不再出现在关于本应用里。"))
                }
            }
            15 -> {
                subTitle(c, "在线服务与更新流程（真连服务器）")
                subMenu(c, body, "检查更新 · 连接 → 下载 → 安装") { UpdateFlow.check(this) }
                subMenu(c, body, "本地更新 · 下载成功，正在应用") { UpdateFlow.local(this) }
                subMenu(c, body, "登录至在线服务 · 确认弹窗") {
                    UpdateFlow.loginEntry(this) { setResult(listOf("登录流程已结束")) }
                }
                subMenu(c, body, "预览报错 9085 · 无法登录至在线服务") {
                    ErrorDialogs.loginFailed(this)
                }
                subMenu(c, body, "预览进度弹窗（连接 / 下载条）") {
                    val h = ProgressCard.show(this, UpdateFlow.MSG_CONNECT,
                        listOf("请稍候，正在与在线服务建立连接。"))
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        h.determinate(true)
                        h.message(UpdateFlow.MSG_DOWNLOAD)
                        h.progress(46)
                    }, 900L)
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        h.message(UpdateFlow.MSG_OK_RES)
                        h.dismiss()
                    }, 2200L)
                }
            }
            12 -> {
                subMenu(c, body, "预览「发现新版本」弹窗（四入口都能用）") {
                    UpdateDialogs.show(this,
                        UpdateDialogs.Info(
                            oldVer = AppVer.DISPLAY,
                            newVer = "${Prefs.resVersion().ifBlank { "由在线服务下发" }}",
                            notes = "资源包可就地改皮肤、文案、源配置与节目单；涉及代码或权限请装新 APK。",
                            stopAt = "由在线服务下发"
                        ),
                        onResource = {
                            setResult(listOf("在线资源包服务未接入，已转本地选包，请选择 .zip"))
                            ResourcePack.pick(this)
                        },
                        onInstall = { ResPack.pickApk(this) },
                        onLocal = { ResourcePack.pick(this) }
                    )
                }
                subMenu(c, body, "更新分流说明") {
                    setResult(listOf(
                        "资源包更新：新闻源 / 直播源 / 视频源 / 服务器地址 / EPG / 文案 / 皮肤",
                        "安装包更新：原生代码 / 权限 / 新增组件（Android 限制）",
                        "在线更新 = 资源包 + 安装包两条；服务未接入时资源包转本地选包",
                        "手动更新 = 本地选资源包，无需重下安装包再打开",
                        "选包不再限制 MIME：任何文件都能在系统列表里看见；也可用「从下载目录直接选包」完全绕开系统选择器",
                        "不要解压：应用收的是未解压的 .zip 整包，散文件夹一律不认",
                        "安装包更新 = 选 APK，版本低于当前主应用一律拒绝",
                        "版本规则：升级任意放行；降级只准回历史三个版本或重要稳定版本",
                        "主应用程序（APK）永不降级，回退只动资源包配置",
                        "校验：包名、最低应用版本、主应用禁止降级、逐文件 SHA-256 完整性",
                        "应用前整份备份，可一键回滚或回退到历史版本；应用后重跑轻量自检",
                        "证书签名待在线服务下发公钥；当前是完整性校验"
                    ))
                }
            }
            13 -> {
                subMenu(c, body, "生成并立即应用示例资源包（一键验全流程）") {
                    val rep = ResPack.installSample(this)
                    ResPack.present(this, rep)
                    setResult(listOf("=== ${rep.title} ===") + rep.lines + listOf(
                        "提示：回到直播页看节目单，已变成资源包下发的真数据"
                    ))
                }
                subMenu(c, body, "生成示例资源包到下载目录（可自己改）") {
                    val f = ResPack.makeSample(this)
                    setResult(if (f == null) listOf("生成失败：无法写入下载目录")
                    else listOf(
                        "已生成：${f.absolutePath}",
                        "大小：${f.length()} 字节",
                        "文件选择器里浏览到应用下载目录即可选中",
                        "也可以直接点上面「生成并立即应用」省掉这一步"
                    ))
                }
                subMenu(c, body, "从下载目录直接选包（不经过系统选择器）") {
                    ResPack.showLocalPicker(this)
                }
                subMenu(c, body, "查看放包目录（不用解压，直接放 .zip 整包）") {
                    setResult(ResPack.packDirText(this) + listOf(
                        "系统文件选择器扫不到包时，把 .zip 放进上面任一目录，再用上一项直接选。",
                        "也可以先点「生成示例资源包到下载目录」，应用内闭环测试，无需往手机传文件。"))
                }
                subMenu(c, body, "从手机选择本地资源包（.zip）") { ResourcePack.pick(this) }
                subMenu(c, body, "选择安装包更新（主应用只升不降）") { ResPack.pickApk(this) }
                subMenu(c, body, "查看当前资源包状态") { setResult(ResPack.summary()) }
                subMenu(c, body, "查看可回退版本（历史三个 + 稳定版）") {
                    setResult(ResPack.historySummary() +
                        ResPack.historyEntries().map { (_, label, hint) -> "$label — $hint" })
                }
                subMenu(c, body, "回退到历史版本（一键恢复，不用重新找包）") {
                    val es = ResPack.historyEntries()
                    val acts: List<Pair<String, () -> Unit>> = es.map { e ->
                        val ver = e.first
                        e.second to {
                            val rep = ResPack.restoreHistory(this, ver)
                            ResPack.present(this, rep)
                            setResult(listOf("=== ${rep.title} ===") + rep.lines)
                        }
                    }
                    ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "回退到历史版本",
                        listOf("仅允许历史三个版本或重要稳定版本。",
                            "主应用程序 ${AppVer.NAME} 不变，不会降级。"),
                        acts + listOf("取消" to { }))
                }
                subMenu(c, body, "把已应用版本标记为重要稳定版本") {
                    val cur = Prefs.resVersion()
                    if (cur.isBlank()) setResult(listOf("当前没有已应用的资源包版本。"))
                    else {
                        val rep = ResPack.markStable(cur)
                        ResPack.present(this, rep)
                        setResult(listOf("=== ${rep.title} ===") + rep.lines + ResPack.historySummary())
                    }
                }
                subMenu(c, body, "回滚上次资源包") {
                    val rep = ResPack.rollback(this)
                    ResPack.present(this, rep)
                    setResult(listOf("=== ${rep.title} ===") + rep.lines)
                }
                subMenu(c, body, "资源包格式说明（manifest / 校验 / 能改什么）") {
                    setResult(listOf(
                        "manifest.json：package、res_version、min_app、files{名→sha256}",
                        "可选：news_sources / live_sources / video_sources / epg / strings / theme / server .json",
                        "能改：新闻源、直播源、视频源、服务器地址、EPG、文案、皮肤三色",
                        "不能改：原生代码、权限、四大组件（必须走安装包更新）",
                        "版本规则：升级任意放行；降级只准回历史三个版本或重要稳定版本",
                        "主应用程序永不降级：包内指定更低 app_version 或 downgrade_app 一律拒绝",
                        "校验：包名、最低版本、主应用禁止降级、逐文件 SHA-256、JSON 结构",
                        "全部通过才写入；写入前整份备份，失败原样恢复",
                        "当前是完整性校验，证书签名待在线服务下发公钥",
                        "应用后：配置版本 +1、皮肤/文案缓存刷新、重跑轻量自检、记入历史"
                    ))
                }
            }
            0 -> {
                subMenu(c, body, "网络环境判定（WiFi / WAPI / VPN 内网 / 蓝牙 / 移动）") { showEnv(c) }
                subMenu(c, body, "网络延迟检测测试") { showLatency() }
                subMenu(c, body, "在线服务连接性测试") { showConnectivity() }
                subMenu(c, body, "在线服务器预留配置") {
                    setResult(listOf(
                        "服务器 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置（预留位）"}",
                        "说明   : 自检据此判定是否使用本地账号"
                    ))
                    Dialogs.input(c, "在线服务器预留地址",
                        "留空 = 未配置；保存到设置即应用", Prefs.serverUrl()) { v ->
                        Prefs.setServerUrl(v)
                        applyNow(c,
                            "服务器 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置（预留位）"}",
                            "状态   : 已保存并立即应用",
                            "结论   : 退出时按此配置重跑自检"
                        )
                    }
                }
            }
            1 -> {
                subMenu(c, body, "列出当前正在提供的新闻源（${NewsSources.FEEDS.size} 个聚合源）") {
                    setResult(NewsSources.FEEDS.mapIndexed { k, f ->
                        "${String.format("%02d", k + 1)} [${f.category}] ${f.name} · ${f.url}"
                    } + listOf(
                        "合计 : ${NewsSources.FEEDS.size} 个公开 RSS 聚合源",
                        "另有 : 自定义订阅 ${RssHub.sources().size} 个 · 虚拟源 ${HubSources.sources(c).size} 个"
                    ))
                }
                subMenu(c, body, "逐个检测当前聚合新闻源（并发）") {
                    val feeds = NewsSources.FEEDS
                    setResult(listOf("正在并发检测 ${feeds.size} 个新闻源…"))
                    val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
                    val left = java.util.concurrent.atomic.AtomicInteger(feeds.size)
                    feeds.forEach { f ->
                        netClient.newCall(Request.Builder().url(f.url)
                            .header("User-Agent", NewsSources.UA).build())
                            .enqueue(object : Callback {
                                override fun onFailure(call: Call, e: IOException) {
                                    lines.add("${f.name} : FAIL · ${e.javaClass.simpleName}")
                                    if (left.decrementAndGet() == 0) main.post {
                                        val ok = lines.count { it.contains(" : OK") }
                                        setResult(lines.sorted() + listOf("合计 : ${feeds.size} 个 · 正常 $ok 个 · 失败 ${feeds.size - ok} 个"))
                                    }
                                }
                                override fun onResponse(call: Call, response: Response) {
                                    response.use { r ->
                                        val body = r.body?.string().orEmpty().take(500_000)
                                        val n = Regex("""<(?:item|entry)[\s>]""", RegexOption.IGNORE_CASE).findAll(body).count()
                                        lines.add("${f.name} : ${if (r.isSuccessful && n > 0) "OK" else "WARN"} · HTTP ${r.code} · $n 条")
                                    }
                                    if (left.decrementAndGet() == 0) main.post {
                                        val ok = lines.count { it.contains(" : OK") }
                                        setResult(lines.sorted() + listOf("合计 : ${feeds.size} 个 · 正常 $ok 个 · 异常 ${feeds.size - ok} 个"))
                                    }
                                }
                            })
                    }
                }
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
                        when {
                            name.isBlank() -> ErrorDialogs.emptyInput(c, "视频源名称")
                            url.isBlank() -> ErrorDialogs.emptyInput(c, "视频源地址")
                            else -> {
                                VideoSources.add(name, url)
                                applyNow(c,
                                    "已添加 : $name",
                                    "地址   : $url",
                                    "当前   : ${VideoSources.all().size} 个源",
                                    "结论   : OK / 视频页刷新后生效"
                                )
                            }
                        }
                    }
                }
                subMenu(c, body, "删除最后一个视频源") {
                    val n = VideoSources.all().size
                    VideoSources.remove(n - 1)
                    applyNow(c, "已删除最后一个", "当前 : ${VideoSources.all().size} 个源")
                }
                subMenu(c, body, "恢复默认视频源") {
                    VideoSources.reset()
                    applyNow(c, "已恢复默认", "当前 : ${VideoSources.all().size} 个源")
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
                    applyNow(c,
                        "动画效果 : ${if (Ui.Anim.enabled) "ON" else "OFF（静态降级）"}",
                        "影响范围 : 字幕条 / 轮播 / 弹窗 / 列表错峰 / 页面入场"
                    )
                }
            }
            4 -> {
                subMenu(c, body, "UUID 发行流程预览") {
                    setResult(listOf("已触发：注册 → 发行中 → 已发行（两步渐出弹窗）"))
                    SelfCheck.notice(this@TestModeActivity, SelfCheck.LEVEL_YELLOW,
                        "账户已注册成功，UUID 正在发行中",
                        listOf("正在为本地账号生成 UUID，请稍候。"),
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
                subMenu(c, body, "双重认证 TOTP 旁路入口（真二维码）") {
                    startActivity(Intent(c, TwoFactorTestActivity::class.java))
                    setResult(listOf(
                        "已进入黑色独立页（离线也能看全套）",
                        "v22  : 绑定页为可扫描的标准 QR 码",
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
                        "使用本地账号",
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
                    applyNow(c, "演示数据 : ${if (v) "ON" else "OFF"}", "结论 : 已保存并立即应用")
                }
            }
            6 -> {
                setResult(listOf(
                    "应用      : 拾闻 Classic v2.5",
                    "测试密码  : ${Prefs.password()}",
                    "minSdk    : 23 (Android 6.0)",
                    "UI        : 独立黑色调试台，不复用主菜单",
                    "方向      : 全版本锁定竖屏",
                    "网络      : 仅 WiFi 内网 / WAPI 内网 / VPN 内网可播直播源",
                    "三类源    : 新闻源 / 视频源 / 直播源均可添加",
                    "2FA       : 绑定页已换真二维码"
                ))
                body.addView(Ui.button(c, "退出测试模式（改过配置先自检）") {
                    exitWithCheck()
                }.apply {
                    setTextColor(Ui.GREEN)
                    background = Ui.rounded(Ui.PANEL, Ui.GREEN, 6, Ui.dp(c, 1))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
                    ).apply { setMargins(0, Ui.dp(c, 14), 0, 0) }
                })
            }
            7 -> {
                subMenu(c, body, "内网端点探测 · ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT}") {
                    Intranet.detect(c) { ok ->
                        setResult(listOf(
                            "结果     : ${if (ok) "内网可达（局域网 / VPN 内网）" else "内网不可达"}",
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
                        if (!ch.enabled || ch.lanUrl.isBlank()) {
                            lines.add("${ch.typeLabel()} ${ch.name} : 暂未接入")
                            if (left.decrementAndGet() == 0) {
                                setResult(lines.sorted() + listOf("合计 : ${all.size} 个"))
                            }
                        } else {
                            LiveProbe.check(ch.lanUrl) { pr ->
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
                        applyNow(c,
                            "28090 → ${if (p > 0) p else "未映射"}",
                            "说明 : 内网不可达且有映射时才走 DDNS（新闻源用）"
                        )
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
            // ---------- v22 新增 ----------
            9 -> {
                subMenu(c, body, "列出新闻源（聚合 RSS + 自定义订阅）") {
                    val feeds = NewsSources.FEEDS
                    val custom = RssHub.sources()
                    val lines = ArrayList<String>()
                    lines.add("—— 正在提供 · ${feeds.size} 个公开聚合源 ——")
                    feeds.forEachIndexed { k, f ->
                        lines.add("${String.format("%02d", k + 1)} [${f.category}] ${f.name} : ${f.url}")
                    }
                    lines.add("—— 自定义订阅 · ${custom.size} 个 ——")
                    if (custom.isEmpty()) lines.add("暂无自定义订阅 · 点「添加新闻源」")
                    else custom.forEachIndexed { k, s -> lines.add("${String.format("%02d", k + 1)} ${s.name} : ${s.url}") }
                    lines.add("合计 : ${feeds.size + custom.size} 个源 · 保存即应用")
                    setResult(lines)
                }
                subMenu(c, body, "添加新闻源") {
                    Dialogs.addSource(c) { name, url ->
                        when {
                            name.isBlank() -> ErrorDialogs.emptyInput(c, "新闻源名称")
                            url.isBlank() -> ErrorDialogs.emptyInput(c, "新闻源地址")
                            !url.startsWith("http://") && !url.startsWith("https://") ->
                                ErrorDialogs.invalidUrl(c, "新闻源地址")
                            RssHub.sources().any { it.url == url.trim() } ->
                                ErrorDialogs.duplicate(c, "该新闻源地址")
                            else -> {
                                val list = RssHub.sources()
                                list.add(Src(name.trim(), url.trim()))
                                RssHub.saveSources(list)
                                applyNow(c,
                                    "新闻源已添加并生效",
                                    "名称 : $name",
                                    "地址 : $url",
                                    "当前 : ${RssHub.sources().size} 个",
                                    "提示 : 下拉刷新首页即走新源"
                                )
                            }
                        }
                    }
                }
                subMenu(c, body, "删除最后一个新闻源") {
                    val list = RssHub.sources()
                    if (list.isEmpty()) {
                        ErrorDialogs.emptyInput(c, "新闻源列表")
                    } else {
                        list.removeAt(list.size - 1)
                        RssHub.saveSources(list)
                        applyNow(c, "已删除并生效", "当前 : ${RssHub.sources().size} 个")
                    }
                }
                subMenu(c, body, "恢复默认新闻源") {
                    RssHub.saveSources(emptyList())
                    applyNow(c, "已恢复默认", "当前 : ${RssHub.sources().size} 个")
                }
                subMenu(c, body, "抓取一次聚合新闻并测试正文抓取") {
                    setResult(listOf("正在抓取 ${NewsSources.FEEDS.size} 个聚合新闻源…"))
                    NewsSources.all(force = true) { list, note ->
                        val first = list.firstOrNull { it.link.isNotBlank() }
                        if (first == null) {
                            setResult(listOf("结果 : $note", "没有可测试正文的条目"))
                        } else {
                            FullText.fetch(first.link) { body ->
                                main.post {
                                    setResult(listOf(
                                        "结果     : $note",
                                        "聚合条目 : ${list.size} 条",
                                        "首页正文 : ${BodyCache.size()} 篇（预取缓存）",
                                        "正文样本 : ${first.title.take(24)}",
                                        "正文提取 : ${if (body.paragraphs.isNotEmpty()) "成功 · ${body.paragraphs.size} 段 / ${body.paragraphs.joinToString("").length} 字" else "未抓到（将显示摘要）"}",
                                        "说明     : 首页列表回来即后台预取前 6 条正文"
                                    ))
                                }
                            }
                        }
                    }
                }
            }
            10 -> {
                subMenu(c, body, "列出直播源") {
                    val list = LiveSources.all()
                    setResult(list.mapIndexed { k, ch ->
                        "${String.format("%02d", k + 1)} ${ch.typeLabel()} ${ch.name} : " +
                            (if (ch.lanUrl.isBlank()) "暂未接入" else ch.lanUrl)
                    } + listOf(
                        "合计   : ${list.size} 个（内置 6 + 自定义 ${LiveSources.custom().size}）",
                        "保存   : 立即应用，首页直播列表同步"
                    ))
                }
                subMenu(c, body, "添加直播源 · 广播流") { addLiveDialog(c, true) }
                subMenu(c, body, "添加直播源 · 视频流") { addLiveDialog(c, false) }
                subMenu(c, body, "删除最后一个自定义直播源") {
                    if (LiveSources.removeLast()) {
                        applyNow(c, "已删除并生效", "当前自定义 : ${LiveSources.custom().size} 个")
                    } else {
                        ErrorDialogs.emptyInput(c, "自定义直播源列表")
                    }
                }
                subMenu(c, body, "恢复默认直播源") {
                    LiveSources.reset()
                    applyNow(c, "已恢复默认", "当前自定义 : 0 个")
                }
                subMenu(c, body, "网络环境判定（WiFi / WAPI / VPN 内网 / 蓝牙 / 移动）") { showEnv(c) }
                subMenu(c, body, "直播源真检测（是否开播）") {
                    val all = LiveSources.all().filter { it.enabled && it.lanUrl.isNotBlank() }
                    if (all.isEmpty()) {
                        setResult(listOf("没有可检测的直播源"))
                        return@subMenu
                    }
                    val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
                    val left = java.util.concurrent.atomic.AtomicInteger(all.size)
                    all.forEach { ch ->
                        LiveProbe.check(ch.lanUrl) { r ->
                            lines.add("${ch.typeLabel()} ${ch.name} : ${r.label()} · ${r.note}")
                            if (left.decrementAndGet() == 0) {
                                setResult(lines.sorted() + listOf("合计 : ${all.size} 个"))
                            }
                        }
                    }
                }
            }
            11 -> {
                subMenu(c, body, "在线服务器地址（预留）") {
                    setResult(listOf(
                        "当前 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置"}",
                        "说明 : 只本地保存，不真连、不存凭证"
                    ))
                    Dialogs.input(c, "在线服务器预留地址",
                        "留空 = 未配置；保存到设置即应用", Prefs.serverUrl()) { v ->
                        Prefs.setServerUrl(v)
                        applyNow(c,
                            "服务器 : ${if (Prefs.serverConfigured()) Prefs.serverUrl() else "未配置（预留位）"}",
                            "状态   : 已保存并立即应用",
                            "自检   : 退出时会按此配置重跑"
                        )
                    }
                }
                subMenu(c, body, "登录接口地址（预留）") {
                    Dialogs.input(c, "登录接口预留地址",
                        "只存地址，服务端接入后替换 OnlineApi.login()", Prefs.loginApiUrl()) { v ->
                        Prefs.setLoginApiUrl(v)
                        applyNow(c,
                            "登录接口 : ${Prefs.loginApiUrl().ifBlank { "未配置" }}",
                            "状态     : 已保存并立即应用（占位，不真调）"
                        )
                    }
                }
                subMenu(c, body, "连接在线服务器（预留探测）") { probeServer(c) }
                subMenu(c, body, "模拟登录接口调用（占位）") {
                    setResult(listOf(
                        "接口 : POST ${Prefs.loginApiUrl().ifBlank { "<未配置>" }}/login",
                        "结果 : 占位成功（未发请求）",
                        "说明 : 接真服务端时替换 OnlineApi.login() 分支"
                    ))
                }
                subMenu(c, body, "重跑「初始化中」自检") {
                    setResult(listOf("正在重新初始化…"))
                    SelfCheck.check(this@TestModeActivity) { r ->
                        AppState.applyResult(r)
                        setResult(listOf(
                            "网络连通 : ${if (r.networkOk) "OK" else "FAIL"}",
                            "内网端点 : ${if (r.intranetOk) "可达" else "不可达"}",
                            "在线服务 : ${if (r.onlineOk) "OK" else "未接入"}",
                            "结论     : ${if (r.offline) "进入离线模式" else "全部通过"}",
                            "提示     : 点退出时跑带「初始化中」框的完整自检"
                        ))
                    }
                }
                subMenu(c, body, "预览报错 8091 · 网络被拦") {
                    ErrorDialogs.networkBlocked(c, NetEnv.quick(c))
                    setResult(listOf("已触发 8091 · 当前 ${NetEnv.quick(c).label}"))
                }
                subMenu(c, body, "预览报错 8092 · 地址非法") {
                    ErrorDialogs.invalidUrl(c, "直播地址")
                    setResult(listOf("已触发 8092"))
                }
                subMenu(c, body, "预览报错 8093 · 服务器未配置") {
                    ErrorDialogs.serverNotConfigured(c)
                    setResult(listOf("已触发 8093"))
                }
                subMenu(c, body, "预览报错 8094 · 自检未通过") {
                    ErrorDialogs.selfCheckFailed(
                        c, SelfCheck.Result(false, true, false, "预览", false, false)
                    )
                    setResult(listOf("已触发 8094"))
                }
                subMenu(c, body, "预览报错 8095 · 空输入 / 重复") {
                    ErrorDialogs.emptyInput(c, "新闻源名称")
                    setResult(listOf("已触发 8095"))
                }
                subMenu(c, body, "退出测试模式（改过配置先自检）") { exitWithCheck() }
            }
            17 -> {
                val feeds = NewsSources.FEEDS
                val byCat = feeds.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }
                subTitle(c, "当前正在提供的聚合新闻源 · ${feeds.size} 个")
                val bodyCard = V4.card(c, 14, 12, 6)
                bodyCard.addView(mono(c, "按分类：" + byCat.joinToString(" · ") { "${it.key} ${it.value}" }, 11.5f, Ui.ACCENT))
                feeds.forEachIndexed { idx, f ->
                    val row = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 7), 0, Ui.dp(c, 7)) }
                    row.addView(Ui.text(c, "${String.format("%02d", idx + 1)}  ${f.name}", 13.5f, Ui.TEXT, true))
                    row.addView(mono(c, "[${f.category} · ${if (f.region == "world") "国外" else "国内"}] ${f.url}", 10.5f, Ui.MUTED))
                    bodyCard.addView(row)
                    if (idx < feeds.lastIndex) bodyCard.addView(Ui.divider(c))
                }
                body.addView(bodyCard)
                val extra = V4.card(c, 14, 12, 6)
                extra.addView(Ui.text(c, "其他内容源", 14.5f, Ui.TEXT, true))
                extra.addView(mono(c, "自定义 RSS : ${RssHub.sources().size} 个", 12f, Ui.SUB))
                extra.addView(mono(c, "视频源     : ${VideoSources.all().size} 个", 12f, Ui.SUB))
                extra.addView(mono(c, "直播源     : ${LiveSources.all().size} 个（广播 ${LiveSources.all().count { it.kind == LiveSources.Kind.AUDIO }} / 视频 ${LiveSources.all().count { it.kind == LiveSources.Kind.VIDEO }}）", 12f, Ui.SUB))
                extra.addView(mono(c, "虚拟源     : ${HubSources.sources(c).size} 个", 12f, Ui.SUB))
                extra.addView(mono(c, "说明 : 视频播放已切换开源 libVLC 内核；正文抓取为 FullText + BodyCache。", 11.5f, Ui.MUTED).apply {
                    setPadding(0, Ui.dp(c, 8), 0, 0)
                })
                body.addView(extra)
            }
            16 -> {
                subTitle(c, "顶部滚动公告栏（4 条预留文案 · 应用到首页状态行）")
                Announcements.TEMPLATES.forEachIndexed { idx, item ->
                    subMenu(c, body, "文案 ${idx + 1} · ${Announcements.kindLabel(item.kind)}") {
                        Announcements.save(listOf(item))
                        StatusStrip.repaintAll()
                        setResult(listOf(
                            "已应用文案 ${idx + 1}：",
                            item.text,
                            "回到首页即可看到顶部彩色描边公告栏滚动；点「关闭公告」可恢复隐藏。"
                        ))
                    }
                }
                subMenu(c, body, "4 条全部拼接滚动（服务器一次下发多条时）") {
                    val arr = org.json.JSONArray()
                    Announcements.TEMPLATES.forEach { item ->
                        arr.put(org.json.JSONObject().apply {
                            put("id", item.id)
                            put("kind", item.kind)
                            put("text", item.text)
                            put("active", true)
                        })
                    }
                    Announcements.applyServerPayload(arr.toString())
                    StatusStrip.repaintAll()
                    setResult(listOf(
                        "已启用 4 条公告，首页按顺序拼接滚动。",
                        "服务器对接入口：Announcements.applyServerPayload(json)"
                    ))
                }
                subMenu(c, body, "关闭公告（恢复默认不显示）") {
                    Announcements.clear()
                    StatusStrip.repaintAll()
                    setResult(listOf("公告已关闭；首页顶部不再显示公告胶囊，右侧状态仍然贴右。"))
                }
                subMenu(c, body, "查看当前公告 JSON（供服务器对接）") {
                    setResult(listOf(
                        "Prefs key：v4_announcements",
                        "当前内容：${Prefs.announcements().ifBlank { "（空，默认不显示公告）" }}",
                        "服务器下发支持：JSON 数组，或 { announcements / items / data: [...] }",
                        "字段：id、kind（service_end / maintenance / update / deprecated）、text 或 content / message / body、active"
                    ))
                }
            }
            18 -> {
                subTitle(c, "下载日志")
                body.addView(mono(c, "中文摘要版给普通排查用；原版 debug 日志带堆栈，给开发定位用。", 11.5f, Ui.MUTED))
                subMenu(c, body, "导出中文日志到「下载」") {
                    val path = DebugLog.export(this, false)
                    setResult(listOf(if (path != null) "已导出：$path" else "导出失败，可在下方直接查看"))
                }
                subMenu(c, body, "导出原版 debug 日志到「下载」") {
                    val path = DebugLog.export(this, true)
                    setResult(listOf(if (path != null) "已导出：$path" else "导出失败，可在下方直接查看"))
                }
                subMenu(c, body, "清空日志") {
                    DebugLog.clear()
                    setResult(listOf("日志已清空"))
                }
                body.addView(mono(c, "当前日志大小：" + DebugLog.sizeText(), 11.5f, Ui.MUTED))
            }
            19 -> {
                subTitle(c, "查看日志")
                body.addView(mono(c, "崩溃、播放失败、抓取失败都会记在这里。默认看中文版。", 11.5f, Ui.MUTED))
                subMenu(c, body, "看中文摘要") {
                    showLog(false)
                }
                subMenu(c, body, "看原版 debug 日志") {
                    showLog(true)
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
                level = 3
                val gname = groups.getOrNull(which)?.first ?: "测试"
                crumb.text = "ROOT / $gname / $label"
                action()
            }
        }
        // v1.0 3.6：每个测试按钮都播报它干什么
        A11y.tag(row, Talk.testButton(label, "待执行，双击运行"))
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


    /** 日志查看：整页滚动，中文版只留人话，原版保留全部标记与堆栈。 */
    private fun showLog(raw: Boolean) {
        level = 3
        val c = this as Context
        crumb.text = "ROOT / 客户端 / 日志"
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 18))
            setBackgroundColor(Ui.pageBg)
        }
        body.addView(Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(V4.chip(c, "中文摘要", !raw) { showLog(false) })
            addView(V4.chip(c, "原版 DEBUG", raw) { showLog(true) }.apply {
                setPadding(Ui.dp(c, 14), Ui.dp(c, 7), Ui.dp(c, 14), Ui.dp(c, 7))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 34))
                lp.setMargins(Ui.dp(c, 8), 0, 0, 0)
                layoutParams = lp
            })
            addView(android.view.View(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            addView(mono(c, DebugLog.sizeText(), 11f, Ui.MUTED))
        })
        val text = if (raw) DebugLog.read() else DebugLog.readChinese()
        val tv = mono(c, text, 11.5f, if (Ui.night) 0xFFD1D5DB.toInt() else 0xFF334155.toInt())
        tv.setTextIsSelectable(true)
        tv.setLineSpacing(0f, 1.25f)
        body.addView(tv, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, Ui.dp(c, 10), 0, 0) })
        put(scroll(c, body))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ResourcePack.onResult(this, requestCode, resultCode, data)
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

    // ---------- v22：保存即应用 / 网络环境 / 三类源 / 接口预留 ----------

    /** 配置保存后立刻生效：刷新运行时状态与结果面板，不退出测试模式。 */
    private fun applyNow(c: Context, vararg lines: String) {
        AppState.serverConfigured = Prefs.serverConfigured()
        NetEnv.detect(c) { }
        Intranet.detect(c) { }
        setResult(lines.toList() + listOf(
            "状态   : 已保存并立即应用（未退出测试模式）",
            "退出   : 点返回 / 退出会重跑「初始化中」自检"
        ))
    }

    private fun showEnv(c: Context) {
        setResult(listOf("正在判定网络环境…"))
        NetEnv.detect(c) { st ->
            setResult(listOf(
                "网络情况 : ${st.label}",
                "传输     : VPN ${if (st.vpn) "是" else "否"} · WiFi ${if (st.wifi) "是" else "否"} · 移动 ${if (st.cellular) "是" else "否"}",
                "内网端点 : ${if (st.lanReachable) "可达" else "不可达"} · ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT}",
                "连接方式 : ${st.connectLabel}",
                "可否播放 : ${if (st.canPlay) "可用（内网直播源）" else "不可用"}",
                "说明     : ${st.note}",
                if (st.canPlay) "结论 : OK" else "原因 : ${st.blockReason}"
            ))
        }
    }

    private fun addLiveDialog(c: Context, audio: Boolean) {
        Dialogs.addSource(c) { name, url ->
            when {
                name.isBlank() -> ErrorDialogs.emptyInput(c, "直播频道名")
                url.isBlank() -> ErrorDialogs.emptyInput(c, "直播地址")
                !url.startsWith("http://") && !url.startsWith("https://") ->
                    ErrorDialogs.invalidUrl(c, "直播地址")
                else -> {
                    val kind = if (audio) LiveSources.Kind.AUDIO else LiveSources.Kind.VIDEO
                    if (!LiveSources.add(name, kind, url)) {
                        ErrorDialogs.duplicate(c, "该直播地址")
                    } else {
                        applyNow(c,
                            "直播源已添加并生效",
                            "类型 : ${if (audio) "广播流" else "视频流"}",
                            "频道 : $name",
                            "地址 : $url",
                            "当前 : ${LiveSources.all().size} 个频道"
                        )
                    }
                }
            }
        }
    }

    /** 只探可达性：不调用登录接口、不传凭证、不存 token。 */
    private fun probeServer(c: Context) {
        val url = Prefs.serverUrl()
        if (url.isBlank()) {
            ErrorDialogs.serverNotConfigured(c)
            setResult(listOf("结论 : FAIL / 在线服务器未配置"))
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            ErrorDialogs.invalidUrl(c, "在线服务器地址")
            return
        }
        setResult(listOf("正在探测 $url …"))
        netClient.newCall(Request.Builder().url(url).head()
            .header("User-Agent", NewsSources.UA).build())
            .enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    main.post {
                        ErrorDialogs.show(c, ErrorDialogs.E_SELFCHECK, "连接在线服务器失败",
                            "地址：$url\n网络不可达或超时。配置已保留，稍后可重试。")
                        setResult(listOf(
                            "目标 : $url", "结果 : FAIL / 不可达",
                            "说明 : 只探可达性，未调用登录接口"
                        ))
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        val code = r.code
                        main.post {
                            setResult(listOf(
                                "目标     : $url",
                                "状态码   : HTTP $code",
                                "登录接口 : ${Prefs.loginApiUrl().ifBlank { "未配置（占位）" }}",
                                "结论     : ${if (r.isSuccessful) "REACHABLE" else "WARN / 服务未就绪"}",
                                "说明     : 仅探测可达性，未调用登录接口、不存凭证"
                            ))
                        }
                    }
                }
            })
    }

    // ---------- 真实检测 ----------

    private fun showLatency() {
        val c = this as Context
        setResult(listOf("正在测速…"))
        val targets = listOf(
            "中新网" to NewsSources.DOMESTIC_URL,
            "CGTN" to NewsSources.WORLD_URL,
            "富士开发平台" to Intranet.FUJI_NEWS,
            "静听年华个人主页" to Intranet.BLOG_LAN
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
                    !r.serverConfigured -> "使用本地账号（服务器未配置）"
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

    // ---------- 返回栈 / 退出自检 ----------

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

    /** 「看原始页面」：把前 14 行贴进结果框，方便收紧解析规则。 */
    private fun showRaw(url: String) {
        if (url.isBlank()) {
            setResult(listOf("地址为空 · 当前端点不可用"))
            return
        }
        Intranet.raw(url) { code, text ->
            val head = text.lines().take(14).map { it.take(110) }
            setResult(listOf(
                "这是源站返回的原始 HTML / 播放列表，仅供排查抓取规则，不是给读者看的新闻内容。",
                "怎么看：先看 HTTP 状态码是不是 200，再看下面有没有标题或 m3u8 地址。",
                "HTTP : $code",
                "URL  : $url",
                "--- 原始内容前 14 行 ---"
            ) + head)
        }
    }

    private fun configChanged(): Boolean = Prefs.configFingerprint() != enteredFingerprint

    /** 改过配置后点退出：不直接走，先重跑「初始化中」那套完整启动自检。 */
    private fun exitWithCheck() {
        if (exiting) return
        if (!configChanged()) {
            exiting = true
            finish()
            return
        }
        exiting = true
        showMenu()
        SelfCheck.start(this@TestModeActivity) { r ->
            if (isFinishing || isDestroyed) return@start
            AppState.applyResult(r)
            enteredFingerprint = Prefs.configFingerprint()
            if (!r.networkOk || !r.intranetOk) {
                ErrorDialogs.selfCheckFailed(this@TestModeActivity, r) { backToMain() }
            } else {
                backToMain()
            }
        }
    }

    private fun backToMain() {
        val i = Intent(this@TestModeActivity, MainActivity::class.java)
        i.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(i)
        finish()
    }

    private fun goBack() {
        when (level) {
            3 -> showDetail(detailIdx)
            2 -> showGroup(which)
            1 -> showMenu()
            else -> if (exiting) return else exitWithCheck()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { goBack(); return true }
        return super.onKeyDown(keyCode, event)
    }
}
