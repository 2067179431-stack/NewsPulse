package com.newspulse.classic

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 启动自检（v3.8.22 判定顺序）：
 *  ① 物理层先判「到底连没连网络、连的是哪个网络」——纯本地，不发任何请求
 *     一个网络都没连 → 直接跳过初始化：不展示初始化框、不跑 10 秒、不探测
 *  ② 连了网络 → 才开始初始化，10 秒窗口内判定内网连没连、在线服务器连没连
 *     结果回来就点灯；10 秒到点统一收口并分派提示
 *  - 启动页上盖一个「不可关闭」的初始化框，只有边框呼吸闪烁，满 10 秒才渐出
 *  - 分级（重排后）：绿 恢复正常 / 蓝 不重要 / 黄 重要 / 橙 特别重要 / 红 非常重要
 *  - 8081「本地模式」= 黄；8082「使用本地账号」= 蓝；8083 崩溃 = 红
 *  - 8084「未能连接至内网」与降级模式 = 黄；8091 类拦截 = 橙
 *  - 卡面同模板，只有边框色 / 标题条色 / 对齐不同；文案逐字沿用原文
 *  - 所有弹窗淡入 → 停留 → 渐出，遮罩、呼吸、停留全档一致，没有任何按钮
 *  - 老设备动画自动降级为静态显示
 */
object SelfCheck {

    const val CODE_OFFLINE = "8081"      // 黄：进入离线模式
    const val CODE_LOGIN = "8082"        // 蓝：进入本地账号 / 能力降级
    const val CODE_DEBUG = "8083"        // 红：崩溃 / debug 通知
    const val CODE_INTRANET = "8084"     // 黄：未能连接至内网
    const val CODE_RECOVER = "8085"      // 绿：已恢复内网连接
    const val CODE_EPG = "8086"          // 蓝：节目单暂未获取

    const val TXT_OFFLINE_1 = "暂时无法获取最新新闻与账号数据，相关更新会在下次连接在线服务器后同步。"
    const val TXT_OFFLINE_2 = "即使当前处于离线模式，本地浏览、收藏与稍后读仍可照常使用。"
    const val TXT_LOGIN_1 = "暂时无法完成在线账号登录，已为你启用本地登录。"
    const val TXT_LOGIN_2 = "本次的昵称、签名与收藏等变动，会在下次连上服务器后同步到账号；即使处于离线状态，你仍可照常使用本地功能。"
    const val TXT_DEGRADE = "您的设备目前暂不支持该功能，您将进入降级模式。部分功能将不可用，请您留意。"
    const val TXT_INTRANET = "当前无法连接至内网，您可以尝试连接 WiFi 内网、WAPI 内网或 VPN 内网"

    data class Result(
        val networkOk: Boolean,
        val capabilityOk: Boolean,
        val onlineOk: Boolean,
        val degradeReason: String,
        val serverConfigured: Boolean = false,
        val intranetOk: Boolean = true
    ) {
        val offline: Boolean get() = !networkOk || !onlineOk
    }

    /** 自检最短展示时长：出结果也要停留满 10 秒，别一闪而过。 */
    const val MIN_CHECK_MS = 10_000L

    private val main = Handler(Looper.getMainLooper())
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    /** 一次完整启动流程：先判物理网络 → 才决定是否初始化 → 分派弹窗 → 进主界面。 */
    fun start(activity: Activity, onFinish: (Result) -> Unit) {
        Ui.Anim.detect(activity)

        // ① 物理层：到底连没连网络、连的是哪个网络。纯本地，不发任何请求。
        val physical = network(activity)
        val netLabel = try { NetEnv.quick(activity).label }
                       catch (_: Exception) { "尚未判定" }

        if (!physical) {
            // 一个网络都没连 / 物理没有连接网络 → 直接跳过初始化。
            // 不展示初始化框、不跑 10 秒、不敲内网、不发 /health。
            ServiceStatus.skipOffline(netLabel)
            val r = Result(false, capability(activity), false, "",
                Prefs.serverConfigured(), false)
            // 提示照走（本地模式 / 本地账号都带同一份状态句），直接进主界面。
            main.post { dispatch(activity, r, onFinish) }
            return
        }

        // v3.8.26：连网后先异步拉一次 /config，不占 10 秒窗口、不阻塞初始化。
        // 下发的 server_url 写回 Prefs，服务灯与 /health 探测即改用新地址；
        // 拉不到就用本地快照，什么都不会卡住。
        val bootBase = Prefs.serverUrl()
        if (bootBase.isNotBlank()) {
            RemoteConfig.load(activity, bootBase, RemoteUpdate.uid(activity)) { cfg ->
                if (cfg != null && cfg.serverUrl.isNotBlank() && cfg.serverUrl != bootBase) {
                    Prefs.setServerUrl(cfg.serverUrl)
                    ServiceStatus.refresh(activity, true)
                }
            }
        }

        // ② 连了网络 → 才开始初始化。10 秒窗口内判定内网 / 在线服务器到底连没连。
        ServiceStatus.beginInit(netLabel)
        val dialog = initDialog(activity)
        dialog.show()

        val done = AtomicBoolean(false)
        val latest = AtomicReference<Result?>(null)
        val finish = { r: Result ->
            if (done.compareAndSet(false, true)) {
                val root = dialog.findViewById<View>(android.R.id.content) ?: dialog.window?.decorView
                root?.let { Ui.fadeOut(it, 480L) { dialog.dismiss() } } ?: dialog.dismiss()
                main.postDelayed({ dispatch(activity, r, onFinish) }, 420L)
            }
        }

        // 结果一回来就点灯（10 秒内可见），但不提前关框、不提前进主界面。
        check(activity) { r -> if (!done.get()) latest.set(r) }

        // 10 秒到点统一收口：没回来的项一律按「没连上」，不再有 30 秒上限。
        main.postDelayed({
            val got = latest.get()
            val r = got ?: kotlin.run {
                ServiceStatus.seed(true, false, false,
                    "10 秒内未取得检测结果，按未连接处理", netLabel)
                Result(true, capability(activity), false, "",
                    Prefs.serverConfigured(), false)
            }
            finish(r)
        }, MIN_CHECK_MS)
    }

    // ---------- 10 秒窗口内的两项真检测 ----------

    /**
     * 只在「已经连上网络」之后调用（start 判过；这里再兜一层，供设置/测试模式手动自检）。
     * 不再自己 beginInit —— 初始化全灭那一帧由 start 控制，没网时根本不进来。
     */
    fun check(context: Context, onResult: (Result) -> Unit) {
        val netLabel = try { NetEnv.quick(context).label }
                       catch (_: Exception) { "尚未判定" }
        if (!network(context)) {
            ServiceStatus.skipOffline(netLabel)
            onResult(Result(false, capability(context), false, "",
                Prefs.serverConfigured(), false))
            return
        }
        // 内网：只敲 10.31.3.10:28090 一下，不识别 VPN 名字、不做任何绕过
        Intranet.detect(context) { lanOk -> checkAfterProbe(context, lanOk, netLabel, onResult) }
    }

    private fun checkAfterProbe(
        context: Context, lanOk: Boolean, netLabel: String, onResult: (Result) -> Unit
    ) {
        val capabilityOk = capability(context)
        val configured = Prefs.serverConfigured()

        // 内部 / 在线各自点灯，互不牵连；信号独立按公开新闻源延迟判，不等在线服务。
        Thread {
            val ping = try { ServiceStatus.signalPing() } catch (_: Exception) { -1L }
            if (!configured) {
                ServiceStatus.seed(true, lanOk, false, "在线服务器未配置", netLabel, ping)
                main.post {
                    onResult(Result(true, capabilityOk, false, "", configured, lanOk))
                }
                return@Thread
            }
            // 已配置：真发一次 /health（已在后台线程）
            val h = ServiceStatus.serverHealth()
            ServiceStatus.seed(true, lanOk, h.first, h.third, netLabel, ping)
            main.post {
                onResult(Result(true, capabilityOk, h.first,
                    if (h.first) "" else "在线服务器已配置但当前连不上",
                    configured, lanOk))
            }
        }.start()
    }

    private fun probePublic(onDone: (Boolean) -> Unit) {
        val req = Request.Builder()
            .url("https://www.cgtn.com/subscribe/rss/section/world.xml")
            .header("User-Agent", "NewsPulseClassic/2.0 (Android RSS reader)")
            .head()
            .build()
        probeClient.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(false) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { r -> main.post { onDone(r.isSuccessful) } }
            }
        })
    }

    private fun network(c: Context): Boolean {
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val n = cm.activeNetwork
            if (n == null) {
                false
            } else {
                val cap = cm.getNetworkCapabilities(n)
                cap != null &&
                    cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        } catch (_: Exception) {
            false
        }
    }

    /** 设备能力：通知权限（API 33+ 才需运行时申请）、动画开关。 */
    /** 铃铛只是占位，通知权限用不上：不再因「没给通知权限」误判设备能力缺失、弹降级提示。 */
    fun capability(c: Context): Boolean = true

    /** 不再申请通知权限（用不上），所以永远不需要弹系统的权限框。 */
    fun needNotificationPermission(c: Context): Boolean = false

    // ---------- 不可关初始化框（黑底 + 荧光绿渐变边框，仅边框闪烁） ----------

    private fun initDialog(a: Activity): AlertDialog {
        val c = a as Context
        // 只有渐变 drawable 会呼吸；内容容器常亮，弹窗本体绝不一闪一闪
        val (shell, grad) = Ui.borderedBox(
            c, Ui.BLACK, Ui.GREEN, Ui.CYAN, Ui.PURPLE, borderDp = 3
        )
        val box = Ui.boxContent(shell).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18))
        }

        // 顶部深灰纹理条带 + 上下荧光绿细线 + 白色斜体「初始化中」
        val band = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(0xFF2A2A2A.toInt(), 0, 2)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val topLine = View(c).apply {
            setBackgroundColor(Ui.GREEN)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 2)
            )
        }
        band.addView(topLine)
        val title = Ui.text(c, "初始化中", 22f, Ui.WHITE, true, Gravity.CENTER).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD_ITALIC)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 12), 0, Ui.dp(c, 12))
            layoutParams = lp
        }
        band.addView(title)
        val bottomLine = View(c).apply {
            setBackgroundColor(Ui.GREEN)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 2)
            )
        }
        band.addView(bottomLine)
        box.addView(band)

        // v3.8.32：框里那条状态行删了。主界面本来就挂着同一条 StatusStrip，
        // 初始化弹窗再内联一份是重复图标；用户明确说「以前本身就有了，不要再加一个」。
        // 状态仍然由 ServiceStatus 驱动，只是不再画两遍。

        // 荧光绿加载条（轨道 + 无限滑动的填充块）
        val track = FrameLayout(c).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 6)
            )
            lp.setMargins(0, Ui.dp(c, 16), 0, 0)
            layoutParams = lp
            background = Ui.rounded(0xFF1F2937.toInt(), 0, 3)
        }
        val fill = View(c).apply {
            setBackgroundColor(Ui.GREEN)
            layoutParams = FrameLayout.LayoutParams(Ui.dp(c, 90), Ui.dp(c, 6))
        }
        track.addView(fill)
        box.addView(track)
        // 10 秒确定性进度：从 0 走到轨道末端，跟最短自检时长对齐
        track.post {
            val w = track.width - Ui.dp(c, 90)
            if (w <= 0) return@post
            if (Ui.Anim.enabled) {
                // 只平滑滑动，不做 alpha 呼吸：整框唯一会「闪」的只有边框
                android.animation.ValueAnimator.ofFloat(0f, w.toFloat()).apply {
                    duration = MIN_CHECK_MS
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { fill.translationX = it.animatedValue as Float }
                    start()
                }
            } else {
                fill.translationX = w.toFloat()
            }
        }

        val sep = View(c).apply {
            setBackgroundColor(0xFF333333.toInt())
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
            )
            lp.setMargins(0, Ui.dp(c, 14), 0, Ui.dp(c, 12))
            layoutParams = lp
        }
        box.addView(sep)

        box.addView(Ui.text(c, "为什么要进行初始化", 13f, Ui.WHITE, true))
        listOf(
            "检测网络连通状态",
            "检测设备能力支持情况",
            "检测在线服务可用性"
        ).forEach {
            box.addView(Ui.text(c, "·  $it", 12f, 0xFF9CA3AF.toInt()).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, Ui.dp(c, 4), 0, 0)
                layoutParams = lp
            })
        }
        box.addView(Ui.text(c, "初始化完成前无法进入应用", 11f, 0xFF6B7280.toInt()).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 16), 0, 0)
            layoutParams = lp
        })

        val d = AlertDialog.Builder(a)
            .setView(shell)
            .setCancelable(false)
            .create()
        d.setCanceledOnTouchOutside(false)
        d.window?.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )
        d.setOnKeyListener { _, keyCode, _ -> keyCode == KeyEvent.KEYCODE_BACK }
        // 只闪边框：独立渐变层呼吸，内容与文字保持常亮
        d.setOnShowListener { Ui.blinkBorder(shell, grad, 1300L) }
        return d
    }

    // ---------- 分派：橙 → 黄 → 进主界面 ----------

    private fun dispatch(a: Activity, r: Result, onFinish: (Result) -> Unit) {
        // 黄色「使用本地账号」看的是「服务器是否已配置 / 是否可用」，不是单纯看网络
        val afterIntranet: () -> Unit = {
            if (!r.onlineOk) {
                val reason = if (!r.serverConfigured)
                    "在线服务器未配置（测试模式预留位）"
                else
                    ServiceStatus.current.serviceNote.ifBlank { "在线服务尚未接入" }
                notice(a, LEVEL_BLUE, "使用本地账号",
                    listOf(TXT_LOGIN_1, TXT_LOGIN_2, reason,
                        ServiceStatus.describe()), CODE_LOGIN) {
                    degradeIfNeeded(a, r, onFinish)
                }
            } else {
                degradeIfNeeded(a, r, onFinish)
            }
        }

        // 8084 只在「有网、但内网敲不通」时弹；断网时归 8081 管，不重复打扰
        val afterNetwork: () -> Unit = {
            if (r.networkOk && !r.intranetOk) {
                notice(a, LEVEL_YELLOW, "未能连接至内网",
                    listOf(TXT_INTRANET), CODE_INTRANET) { afterIntranet() }
            } else {
                afterIntranet()
            }
        }

        if (!r.networkOk) {
            notice(a, LEVEL_YELLOW, "进入离线模式",
                listOf(TXT_OFFLINE_1, TXT_OFFLINE_2,
                    ServiceStatus.describe()), CODE_OFFLINE) { afterNetwork() }
        } else {
            afterNetwork()
        }
    }

    private fun degradeIfNeeded(a: Activity, r: Result, onFinish: (Result) -> Unit) {
        if (!r.capabilityOk || r.degradeReason.isNotBlank()) {
            notice(a, LEVEL_YELLOW, "进入降级模式",
                listOf(TXT_DEGRADE, ServiceStatus.describe()),
                CODE_LOGIN) { onFinish(r) }
        } else {
            onFinish(r)
        }
    }

    // 保留原数值，新增两档；排序语义见文件头
    const val LEVEL_ORANGE = 0   // 特别重要
    const val LEVEL_YELLOW = 1   // 重要
    const val LEVEL_RED = 2      // 非常重要
    const val LEVEL_GREEN = 3    // 恢复正常（不算严重度）
    const val LEVEL_BLUE = 4     // 不重要

    /** 五色边框提醒弹窗：与 8091~8095 报错弹窗共用 NoticeCard 同一模板。 */
    fun notice(
        a: Activity, level: Int, title: String, lines: List<String>,
        code: String, onGone: () -> Unit
    ) {
        NoticeCard.show(a, level, title, lines, code, onGone)
    }

    /** 搜索框上方的橙色常驻警示条。状态位由自检结果自动填。 */
    fun warningBar(c: Context, state: String): TextView =
        Ui.text(c, "注意:当前处于$state 部分功能将不可用 请您留意", 11f, Ui.WHITE).apply {
            setBackgroundColor(Ui.ORANGE)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

    /** debug / 崩溃通知：红色 8083，测试模式里可手动预览。 */
    fun debugNotice(a: Activity, msg: String, onGone: () -> Unit) =
        notice(a, LEVEL_RED, "DEBUG 通知", listOf(msg), CODE_DEBUG, onGone)
}
