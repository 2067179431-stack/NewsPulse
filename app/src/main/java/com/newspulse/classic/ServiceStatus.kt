package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 4.0.10 状态行 · 数据层。
 *
 * 三个判定：
 *  - 内部 = 连没连内网           → Intranet.probeBlocking()
 *  - 服务 = 连没连在线服务器     → Prefs.serverUrl()（默认旧版内网地址）+ 真实 /health 往返
 *  - 信号 = 网络延迟 + 内容可用性（双判定） → 3 格正常 / 2 格部分功能受限 / 1 格仅基础功能 / 0 格无服务
 *
 * 4.0.14 起信号不再只看 /health 往返耗时，还看内容可用性（/health 返回的 modules）：
 *  - 延迟档：< 600ms 3 档，< 1500ms 2 档，≥ 1500ms 1 档；
 *  - 可用性档：全部在线服务模块齐全 = 3 档；核心模块齐全但有缺失 = 2 档；
 *              仅最基础健康检查可用 = 1 档；
 *  - 信号图标只判定在线服务，不判定内网；内网连接由左侧“内网连接”单独显示，内网直播不受信号格限制。
 *  - 最终格数 = 延迟档与可用性档取较小值，再限制到 0..3。
 * 不拿公开新闻源（中新网 / 人民网）冒充在线服务。
 *
 * 节流：最小 8 秒 + AtomicBoolean 防并发；每次刷新都重判，
 * 修「断过一次就永远回不来」——恢复联网后状态能自己回来。
 */
object ServiceStatus {

    /** 延迟分界：低于 FAST 为三档，低于 SLOW 为二档，其余一档。 */
    const val LATENCY_FAST_MS = 600L
    const val LATENCY_SLOW_MS = 1500L

    /** 在线服务必须上报的模块；旧服务端没有 modules 字段时按“齐全”兼容处理。 */
    val FULL_MODULES = listOf("core", "content", "auth", "sync", "update", "inherit", "passkey")
    private val STANDARD_MODULES = listOf("core", "content", "auth", "sync")

    data class Health(
        val ok: Boolean,
        val ms: Long,
        val note: String,
        val modules: List<String>,
        val reported: Boolean
    )

    data class Snapshot(
        val checked: Boolean = false,
        val internal: Boolean = false,     // 连着内网？
        val service: Boolean = false,      // 连上在线服务器？
        val bars: Int = 0,                 // 0..3 格：延迟 + 内容可用性双判定
        val pingMs: Long = -1L,
        val internalNote: String = "内网尚未检测",
        val serviceNote: String = "在线服务器尚未检测",
        val networkLabel: String = "尚未判定",   // 当前连的是哪个网络
        val at: Long = System.currentTimeMillis(),
        val latencyTier: Int = 0,          // 0..3 延迟档
        val availabilityTier: Int = 0,     // 0..3 内容可用性档
        val availableModules: List<String> = emptyList(),
        val missingModules: List<String> = emptyList()
    ) {
        val tierLabel: String
            get() = when {
                !checked -> "检测中"
                !service || bars <= 0 -> "无信号"
                bars >= 3 -> "全部功能正常"
                bars == 2 -> "部分功能受限"
                else -> "仅基础功能"
            }

        val signalNote: String
            get() = if (!checked) "正在检测在线服务"
                    else if (!service) "在线服务器未连接，信号为零"
                    else ServiceStatus.restrictionFor(bars.coerceIn(0, 3), missingModules)

        val moduleSummary: String
            get() = if (!service) "内容可用性：在线服务未连接"
                    else "内容可用性：${availableModules.size}/${ServiceStatus.FULL_MODULES.size}"
    }

    private val main = Handler(Looper.getMainLooper())
    /** v3.8.32：初始化 10 秒窗口里，头 5 秒状态行一律灰着（含信号 0 格）；
     *  第 6 秒起才允许把自检结果点亮。跟 SelfCheck.MIN_CHECK_MS=10_000 对齐。 */
    const val INIT_REVEAL_MS = 5_000L
    private var initStartedAt = 0L
    private var pending: Snapshot? = null
    private val reveal = Runnable {
        val s = pending ?: return@Runnable
        current = s
        lastAt = System.currentTimeMillis()
        initDone = true
        AppState.serviceOnline = s.service
        pending = null
        snapshotListeners().forEach { try { it(s) } catch (_: Exception) { } }
    }
    private val busy = AtomicBoolean(false)
    private val listeners = ArrayList<(Snapshot) -> Unit>()

    @Volatile var lastAt: Long = 0L
    /**
     * 启动自检未完成前，任何页面刷新都不许并发发探测，灯只由 beginInit/seed 驱动。
     * 默认 true：被外部直接拉起 / 进程重建但没走启动页时，周期刷新仍正常工作。
     */
    @Volatile var initDone: Boolean = true
    /** v3.8.30：采样周期由 /config 下发，默认 8 秒；网络切换会强制立即重探。 */
    fun intervalMs(): Long = Prefs.signalIntervalMs()

    /** 初始化中先「没有信号」：三枚全不亮，等自检结果来点灯。 */
    @Volatile var current: Snapshot = Snapshot()
        private set

    /** 初始化开始：把状态打回全灭，并通知所有已挂的状态行重绘。 */
    fun beginInit(networkLabel: String = "尚未判定") {
        current = Snapshot(networkLabel = networkLabel)
        initStartedAt = android.os.SystemClock.elapsedRealtime()
        pending = null
        main.removeCallbacks(reveal)
        lastAt = 0L
        initDone = false
        main.post {
            snapshotListeners().forEach { try { it(current) } catch (_: Exception) { } }
        }
    }

    /**
     * 自检结果播种：内部 / 在线各自点灯，信号由延迟 + 内容可用性双判定。
     * 由 SelfCheck 在真探测完成后调用，状态行与初始化提示读的是同一份快照，
     * 不再各判各的；也不在启动阶段重复发一次 /health。
     */
    fun seed(networkOk: Boolean, lanOk: Boolean, serverOk: Boolean, note: String,
             networkLabel: String = current.networkLabel, pingMs: Long = -1L,
             modules: List<String>? = null) {
        val mods = modules ?: if (serverOk) FULL_MODULES else emptyList()
        val lat = if (serverOk) (if (pingMs >= 0) latencyTier(pingMs) else 3) else 0
        val avail = if (serverOk) availabilityTier(mods) else 0
        val bars = if (!serverOk || lat <= 0 || avail <= 0) 0 else minOf(lat, avail).coerceIn(0, 3)
        val snap = Snapshot(
            checked = true,
            internal = lanOk,
            service = serverOk,
            bars = bars,
            pingMs = pingMs,
            internalNote = if (lanOk) "内网端点 ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} 已连通"
                          else if (networkOk) "当前未连接内网" else "系统无网络，未连接内网",
            serviceNote = if (serverOk) note else note,
            networkLabel = networkLabel,
            latencyTier = lat,
            availabilityTier = avail,
            availableModules = if (serverOk) mods.filter { it in FULL_MODULES } else emptyList(),
            missingModules = if (serverOk) missingModules(mods) else emptyList()
        )
        AppState.serviceOnline = serverOk   // 业务判定可以早，灯按窗口走
        pending = snap
        main.removeCallbacks(reveal)
        val delay = if (initStartedAt <= 0L) 0L else
            maxOf(0L, INIT_REVEAL_MS - (android.os.SystemClock.elapsedRealtime() - initStartedAt))
        if (delay == 0L) {
            current = snap
            lastAt = System.currentTimeMillis()
            initDone = true
            pending = null
            main.post {
                snapshotListeners().forEach { try { it(snap) } catch (_: Exception) { } }
            }
        } else {
            main.postDelayed(reveal, delay)
        }
    }

    /** 物理层一个网络都没连：直接跳过初始化，落到离线终态。 */
    fun skipOffline(networkLabel: String) {
        val snap = Snapshot(
            checked = true,
            internal = false,
            service = false,
            bars = 0,
            pingMs = -1L,
            internalNote = "系统无可用网络，未连接内网",
            serviceNote = "系统无可用网络，已跳过初始化，未连接在线服务器",
            networkLabel = networkLabel
        )
        current = snap
        lastAt = System.currentTimeMillis()
        initDone = true
        AppState.serviceOnline = false
        main.post {
            snapshotListeners().forEach { try { it(snap) } catch (_: Exception) { } }
        }
    }

    /** 给启动自检用：真发一次 /health，同步阻塞，调用方必须放后台线程。 */
    fun serverHealth(): Triple<Boolean, Long, String> {
        val h = serverHealthDetailed()
        return Triple(h.ok, h.ms, h.note)
    }

    /** 给启动自检用：/health 详情（含服务模块可用性）。 */
    fun serverHealthDetailed(): Health = healthDetailed(Prefs.serverUrl())

    /** 设置页「测试连接」用：按 /health 真判在线服务，不是只敲 TCP 端口。 */
    fun probeUrl(raw: String): Triple<Boolean, Long, String> {
        val h = healthDetailed(raw)
        return Triple(h.ok, h.ms, h.note)
    }

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .build()

    @Synchronized
    fun addListener(l: (Snapshot) -> Unit) { if (!listeners.contains(l)) listeners.add(l) }

    @Synchronized
    fun removeListener(l: (Snapshot) -> Unit) { listeners.remove(l) }

    @Synchronized
    private fun snapshotListeners(): List<(Snapshot) -> Unit> = ArrayList(listeners)

    /** 供读屏与盲文/震动链路取文本；盲聋兜底不渲染视觉，也不自动播报骚扰。 */
    fun describe(s: Snapshot = current): String =
        if (!s.checked) {
            "状态行，正在初始化检测。当前网络：${s.networkLabel}。当前没有信号，" +
                "内网连接、在线服务、信号三项都未点亮。检测完成后，连上内网会显示蓝色内网连接，" +
                "连上在线服务会显示绿色在线服务，信号按网络延迟和内容可用性双判定。"
        } else {
            val barText = if (s.service) "${s.bars} 格信号，${s.tierLabel}" else "无信号，灰色格加红色斜杠"
            "状态行，当前网络：${s.networkLabel}。从左到右：" +
                "内网连接，${if (s.internal) "已连接，蓝色" else "未连接，灰色"}；" +
                "在线服务，${if (s.service) "已连接，绿色" else "未连接，灰色"}；" +
                "信号，$barText；${s.signalNote}。${s.serviceNote}"
        }

    /** 真探测。后台线程跑，结果回主线程；不阻塞页面。 */
    fun refresh(c: Context, force: Boolean = false, onDone: ((Snapshot) -> Unit)? = null) {
        if (!initDone) {
            main.post { onDone?.invoke(current) }
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastAt < intervalMs()) {
            main.post { onDone?.invoke(current) }
            return
        }
        if (!busy.compareAndSet(false, true)) {
            main.post { onDone?.invoke(current) }
            return
        }
        lastAt = now
        val app = c.applicationContext
        Thread {
            val snap = try { probe(app) } catch (_: Exception) { current }
            current = snap
            // 每次刷新都重判：恢复联网后服务状态能自己回来
            AppState.serviceOnline = snap.service
            main.post {
                snapshotListeners().forEach { try { it(snap) } catch (_: Exception) { } }
                try { onDone?.invoke(snap) } catch (_: Exception) { }
                busy.set(false)
            }
        }.start()
    }

    private fun probe(c: Context): Snapshot {
        // 1) 内部：只回答「连着内网吗」
        val lan = try { Intranet.probeBlocking() } catch (_: Exception) { false }
        Intranet.lanReachable = lan
        val internalNote = if (lan)
            "内网端点 ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} 已连通"
        else
            "当前未连接内网"

        // 2) 服务 + 可用性：/health 200 且返回体不否定 ok，同时读取可用模块
        val h = healthDetailed(Prefs.serverUrl())
        val mods = if (h.ok) h.modules else emptyList()
        val lat = if (h.ok) latencyTier(h.ms) else 0
        val avail = if (h.ok) availabilityTier(mods) else 0
        val bars = if (!h.ok || lat <= 0 || avail <= 0) 0 else minOf(lat, avail).coerceIn(0, 3)
        return Snapshot(
            checked = true,
            internal = lan,
            service = h.ok,
            bars = bars,
            pingMs = h.ms,
            internalNote = internalNote,
            serviceNote = h.note,
            networkLabel = current.networkLabel,
            latencyTier = lat,
            availabilityTier = avail,
            availableModules = if (h.ok) mods.filter { it in FULL_MODULES } else emptyList(),
            missingModules = if (h.ok) missingModules(mods) else emptyList()
        )
    }

    /** 延迟档：0 未知 / 1 慢 / 2 一般 / 3 快。 */
    fun latencyTier(ms: Long): Int = when {
        ms < 0L -> 0
        ms < LATENCY_FAST_MS -> 3
        ms < LATENCY_SLOW_MS -> 2
        else -> 1
    }

    /** 可用性档：3 在线模块齐全；2 核心模块齐全但存在部分受限；1 仅基础服务。 */
    fun availabilityTier(modules: List<String>): Int {
        val set = modules.toSet()
        val standard = STANDARD_MODULES.all { it in set }
        val fullOnline = FULL_MODULES.all { it in set }
        return when {
            fullOnline -> 3
            standard -> 2
            else -> 1
        }
    }

    fun missingModules(modules: List<String>): List<String> {
        val set = modules.toSet()
        val out = ArrayList<String>()
        for (m in FULL_MODULES) if (m !in set) out.add(m)
        return out
    }

    fun moduleLabel(id: String): String = when (id) {
        "core" -> "基础健康检查"
        "content" -> "内容服务"
        "auth" -> "账号认证"
        "sync" -> "资料同步"
        "update" -> "更新服务"
        "inherit" -> "账号继承"
        "passkey" -> "通行密钥"
        "intranet" -> "内网服务"
        else -> id
    }

    /** 各档位对用户的功能限制说明，状态行、读屏、门禁与弹窗共用。 */
    fun restrictionFor(bars: Int, missing: List<String> = emptyList()): String = when (bars.coerceIn(0, 3)) {
        3 -> "三格正常：延迟正常，在线服务齐全，全部功能可用。"
        2 -> "两格受限：延迟偏高或部分内容/服务不可用" +
            (if (missing.isNotEmpty()) "（缺${missing.joinToString("、") { moduleLabel(it) }}）" else "") +
            "；在线账号继承、通行密钥、账号改名与在线更新暂不可用，浏览、登录与资料同步可用；内网直播按内网连接单独判断，不受信号格限制。"
        1 -> "一格基础：延迟过高或大部分内容/服务不可用；仅保留本地浏览、收藏、设置与本地账号，在线账号、同步、继承、通行密钥、双重认证与在线更新暂不可用；内网直播由内网连接单独决定，不受信号格限制。"
        else -> "无信号：在线服务未连接，仅本地功能可用。"
    }

    private fun healthDetailed(raw: String): Health {
        if (raw.isBlank()) return Health(false, -1L, "在线服务器未配置", emptyList(), false)
        if (!raw.startsWith("http://") && !raw.startsWith("https://"))
            return Health(false, -1L, "服务器地址格式不对，需以 http:// 或 https:// 开头", emptyList(), false)
        val base = raw.trimEnd('/')
        val t0 = System.currentTimeMillis()
        val r = fetchHealth("$base/health")
        val ms = System.currentTimeMillis() - t0
        if (!r.first) return Health(false, -1L, "地址已配置，但当前连不上在线服务器", emptyList(), false)
        var modules: List<String>? = null
        try {
            val o = JSONObject(r.second ?: "")
            if (o.has("ok") && !o.optBoolean("ok", false)) {
                return Health(false, -1L, "在线服务器健康检查未通过", emptyList(), false)
            }
            val arr = o.optJSONArray("modules")
            if (arr != null) {
                val list = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val m = arr.optString(i, "")
                    if (m.isNotBlank()) list.add(m)
                }
                modules = list
            }
        } catch (_: Exception) { }
        val mods = modules ?: FULL_MODULES
        val note = "在线服务器已连接，往返 ${ms} 毫秒 · 服务可用 ${mods.count { it in FULL_MODULES }}/${FULL_MODULES.size}"
        return Health(true, ms, note, mods, modules != null)
    }

    private fun fetchHealth(url: String): Pair<Boolean, String?> = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", Intranet.UA)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        client().newCall(req).execute().use { r ->
            if (!r.isSuccessful && r.code !in 300..399) Pair(false, null)
            else {
                val body = try { r.body?.string() ?: "" } catch (_: Exception) { "" }
                Pair(true, body)
            }
        }
    } catch (_: Exception) {
        Pair(false, null)
    }
}
