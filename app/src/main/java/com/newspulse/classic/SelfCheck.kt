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

/**
 * 启动自检：
 *  1) 网络连通状态  2) 设备能力支持情况  3) 在线服务可用性
 *  - 启动页上盖一个「不可关闭」的初始化框，只有边框呼吸闪烁，出结果（或 30 秒上限）后才渐出
 *  - 无网 → 橙框 8081「进入离线模式」；账号降级 → 黄框 8082「进入离线登录」
 *  - 设备能力缺失 → 黄框提示进入降级模式；红色 8083 只留给崩溃 / debug 通知
 *  - 所有弹窗淡入 → 停留 → 渐出，没有任何按钮
 *  - 老设备动画自动降级为静态显示
 */
object SelfCheck {

    const val CODE_OFFLINE = "8081"      // 橙
    const val CODE_LOGIN = "8082"        // 黄：离线登录 / 能力降级
    const val CODE_DEBUG = "8083"        // 红：崩溃 / debug 通知
    const val CODE_INTRANET = "8084"     // 黄：未能连接至内网

    const val TXT_OFFLINE_1 = "暂时无法获取最新新闻与账号数据，相关更新会在下次连接在线服务器后同步。"
    const val TXT_OFFLINE_2 = "即使当前处于离线模式，本地浏览、收藏与稍后读仍可照常使用。"
    const val TXT_LOGIN_1 = "暂时无法完成在线账号登录，已为你启用本地登录。"
    const val TXT_LOGIN_2 = "本次的昵称、签名与收藏等变动，会在下次连上服务器后同步到账号；即使处于离线状态，你仍可照常使用本地功能。"
    const val TXT_DEGRADE = "您的设备目前暂不支持该功能，您将进入降级模式。部分功能将不可用，请您留意。"
    const val TXT_INTRANET = "当前无法连接至内网，您可以尝试使用富士专网"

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

    /** 一次完整启动流程：初始化框 → 自检 → 分派弹窗 → 进主界面。 */
    fun start(activity: Activity, onFinish: (Result) -> Unit) {
        Ui.Anim.detect(activity)
        val dialog = initDialog(activity)
        dialog.show()

        val startedAt = android.os.SystemClock.elapsedRealtime()
        val done = AtomicBoolean(false)
        val finish = { r: Result ->
            if (done.compareAndSet(false, true)) {
                val root = dialog.findViewById<View>(android.R.id.content) ?: dialog.window?.decorView
                root?.let { Ui.fadeOut(it, 480L) { dialog.dismiss() } } ?: dialog.dismiss()
                main.postDelayed({ dispatch(activity, r, onFinish) }, 420L)
            }
        }

        // 30 秒硬上限：任何一项卡住都按离线兜底
        val guard = Runnable {
            finish(Result(false, capability(activity), false, "自检超时",
                Prefs.serverConfigured(), Intranet.lanReachable))
        }
        main.postDelayed(guard, 30_000L)

        check(activity) { r ->
            main.removeCallbacks(guard)
            // 结果再快也要把初始化框展示满 10 秒，加载条同步走完
            val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
            val wait = (MIN_CHECK_MS - elapsed).coerceAtLeast(0L)
            main.postDelayed({ finish(r) }, wait)
        }
    }

    // ---------- 三项检测 ----------

    fun check(context: Context, onResult: (Result) -> Unit) {
        // 专网判定：只敲 10.31.3.10:28090 一下，不识别 VPN 名字、不做任何绕过
        Intranet.detect(context) { lanOk -> checkAfterProbe(context, lanOk, onResult) }
    }

    private fun checkAfterProbe(
        context: Context, lanOk: Boolean, onResult: (Result) -> Unit
    ) {
        val networkOk = network(context)
        val capabilityOk = capability(context)
        // 关键：先读「在线服务器是否已配置」这个预留位。
        // 没配置 → 不假连、不探测自有服务，直接判定为未接入离线。
        val configured = Prefs.serverConfigured()
        val degrade = if (!capabilityOk) "通知能力受限 / 动画已降级" else ""

        if (!networkOk) {
            onResult(Result(false, capabilityOk, false, degrade, configured, lanOk))
            return
        }

        if (!configured) {
            // 服务器未配置：只做一次公开端点连通性探测确认「网是通的」，
            // 但 onlineOk 仍为 false —— 没有服务器就不算在线服务可用。
            probePublic { _ ->
                // 预留位为空只走「进入离线登录」黄框，不再额外弹「进入降级模式」
                onResult(Result(true, capabilityOk, false, "", configured, lanOk))
            }
            return
        }

        // 已配置预留地址：这里仍不真连（没有服务端），只记录「已配置但未接入」。
        // 接真服务器时把下面这段换成接口健康检查即可。
        onResult(Result(true, capabilityOk, false,
            "服务器已配置，服务尚未接入", configured, lanOk))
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
        // 黄色「进入离线登录」看的是「服务器配没配置 / 能不能用」，不是单纯看网络
        val afterIntranet: () -> Unit = {
            if (!r.onlineOk) {
                val reason = if (!r.serverConfigured)
                    "在线服务器未配置（测试模式预留位）"
                else
                    "在线服务尚未接入"
                notice(a, LEVEL_YELLOW, "进入离线登录",
                    listOf(TXT_LOGIN_1, TXT_LOGIN_2, reason), CODE_LOGIN) {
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
            notice(a, LEVEL_ORANGE, "进入离线模式",
                listOf(TXT_OFFLINE_1, TXT_OFFLINE_2), CODE_OFFLINE) { afterNetwork() }
        } else {
            afterNetwork()
        }
    }

    private fun degradeIfNeeded(a: Activity, r: Result, onFinish: (Result) -> Unit) {
        if (!r.capabilityOk || r.degradeReason.isNotBlank()) {
            notice(a, LEVEL_YELLOW, "进入降级模式",
                listOf(TXT_DEGRADE), CODE_LOGIN) { onFinish(r) }
        } else {
            onFinish(r)
        }
    }

    const val LEVEL_ORANGE = 0
    const val LEVEL_YELLOW = 1
    const val LEVEL_RED = 2

    /** 三色边框提醒弹窗：淡入 → 停留 → 自动渐出，无按钮、无「错误码」字样。 */
    fun notice(
        a: Activity, level: Int, title: String, lines: List<String>,
        code: String, onGone: () -> Unit
    ) {
        val c = a as Context
        val (start, end, headColor, headText) = when (level) {
            LEVEL_ORANGE -> listOf(Ui.ORANGE, Ui.AMBER, Ui.ORANGE, Ui.WHITE)
            LEVEL_YELLOW -> listOf(Ui.YELLOW, 0xFFFFB300.toInt(), Ui.YELLOW, Ui.BLACK)
            else -> listOf(Ui.RED, 0xFFFF7043.toInt(), Ui.RED, Ui.WHITE)
        }

        val (card, grad) = Ui.borderedBox(
            c, Ui.surface, start, end, borderDp = 3
        )
        val cardBody = Ui.boxContent(card)
        val head = Ui.text(c, title, 15f, headText, true).apply {
            setBackgroundColor(headColor)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        cardBody.addView(head)
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 8))
        }
        lines.forEach { body.addView(Ui.text(c, it, 13f, Ui.TEXT)) }
        val tag = Ui.text(c, code, 11f, Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 12), 0, 0)
            layoutParams = lp
            typeface = android.graphics.Typeface.MONOSPACE
        }
        body.addView(tag)
        cardBody.addView(body)

        val overlay = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x66000000)
            val inner = FrameLayout.LayoutParams(
                Ui.dp(c, 300), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
            inner.setMargins(Ui.dp(c, 24), 0, Ui.dp(c, 24), 0)
            addView(card, inner)   // 显式传居中参数，卡片高度只随内容
            elevation = 100f
        }

        val host = a.findViewById<ViewGroup>(android.R.id.content)
        host.addView(overlay)
        Ui.blinkBorder(card, grad, 1200L)   // 只有渐变边框呼吸
        Ui.fadeIn(overlay, 320L)
        main.postDelayed({
            Ui.fadeOut(overlay, 520L) {
                host.removeView(overlay)
                onGone()
            }
        }, 3400L)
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
