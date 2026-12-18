package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 4.0.9 状态行 · 数据层。
 *
 * 三个判定互相独立，信号不再追在线服务：
 *  - 内部 = 连没连内网           → Intranet.probeBlocking()
 *  - 服务 = 连没连在线服务器     → Prefs.serverUrl() + 真实 /health 往返
 *  - 信号 = 公开新闻源的往返耗时 → 在线服务没接入 / 连不上时照样判
 *           < 1200ms 三格（绿）/ < 2000ms 两格（绿）/ ≥ 2000ms 一格（黄）
 *           一个都连不上（无网 / 超时）→ 无信号：灰格 + 红斜杠
 *
 * 三格档位沿用旧版 6 格阈值压缩：旧 4~6 格（<1200）→ 3 格，
 * 旧 3 格（1200~2000）→ 2 格，旧 1~2 格（≥2000）→ 1 格，连不上 → 0 格。
 *
 * 节流：最小 8 秒 + AtomicBoolean 防并发；每次刷新都重判，
 * 修「断过一次就永远回不来」——恢复联网后状态能自己回来。
 */
object ServiceStatus {

    data class Snapshot(
        val checked: Boolean = false,
        val internal: Boolean = false,     // 连着内网？
        val service: Boolean = false,      // 连上在线服务器？
        val bars: Int = 0,                 // 0..3 格，按公开新闻源延迟判，与在线服务无关
        val pingMs: Long = -1L,
        val internalNote: String = "内网尚未检测",
        val serviceNote: String = "在线服务器尚未检测",
        val networkLabel: String = "尚未判定",   // 当前连的是哪个网络
        val at: Long = System.currentTimeMillis()
    ) {
        val signalNote: String
            get() = when {
                bars >= 3 -> "网络延迟${if (pingMs > 0) " ${pingMs} 毫秒" else "低"}，信号满格"
                bars == 2 -> "网络延迟${if (pingMs > 0) " ${pingMs} 毫秒" else "一般"}，信号两格"
                bars == 1 -> "网络延迟${if (pingMs > 0) " ${pingMs} 毫秒" else "偏高"}，信号一格"
                else -> "网络连不上，信号为零"
            }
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

    /**
     * 初始化开始：把状态打回全灭，并通知所有已挂的状态行重绘。
     * 不发请求、不播报——「先是没有信号」就是这一帧。
     */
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
     * 自检结果播种：内部 / 在线各自点灯，信号追服务。
     * 由 SelfCheck 在真探测完成后调用，状态行与初始化提示读的是同一份快照，
     * 不再各判各的；也不在启动阶段重复发一次 /health。
     */
    fun seed(networkOk: Boolean, lanOk: Boolean, serverOk: Boolean, note: String,
             networkLabel: String = current.networkLabel, pingMs: Long = -1L) {
        // 4.0.9：信号只认公开新闻源的往返耗时（pingMs），在线服务通不通都不影响；
        // 没拿到耗时（超时 / 调用点没测）就 0 格。
        val bars = if (pingMs > 0) barsFromPing(pingMs) else 0
        val snap = Snapshot(
            checked = true,
            internal = lanOk,
            service = serverOk,
            bars = bars,
            pingMs = pingMs,
            internalNote = if (lanOk) "内网端点 ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} 已连通"
                          else if (networkOk) "当前未连接内网" else "系统无网络，未连接内网",
            serviceNote = if (serverOk) "在线服务器已连接" else note,
            networkLabel = networkLabel
        )
        // v3.8.32：探测可能 2 秒就回来了，但灯不许提前亮。
        // 结果先存 pending，等到 beginInit 起满 5 秒才切成 current 并广播；
        // 0~5 秒 current 一直是 beginInit 那张全灭快照（checked=false → 三枚全灰、
        // 信号 0 格、读屏报「初始化检测中，暂时没有信号」）。
        // 没走过启动页（initStartedAt=0，例如运行中重探）就立即生效，不误伤常态刷新。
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

    /**
     * 物理层一个网络都没连：直接跳过初始化。
     * 状态落到终态（不是「检测中」）——三枚全不亮，并说明是没网而不是没检测完。
     */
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
    fun serverHealth(): Triple<Boolean, Long, String> = health(Prefs.serverUrl())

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
                "连上在线服务会显示绿色在线服务，信号按网络延迟判，和在线服务是否接通无关。"
        } else {
            "状态行，当前网络：${s.networkLabel}。从左到右：" +
                "内网连接，${if (s.internal) "已连接，蓝色" else "未连接，灰色"}；" +
                "在线服务，${if (s.service) "已连接，绿色" else "未连接，灰色"}；" +
                "信号，${if (s.bars > 0) "${s.bars} 格信号" else "无信号，灰色格加红色斜杠"}；" +
                "最右侧是信号图标。${s.signalNote}。${s.serviceNote}"
        }

    /** 真探测。后台线程跑，结果回主线程；不阻塞页面。 */
    fun refresh(c: Context, force: Boolean = false, onDone: ((Snapshot) -> Unit)? = null) {
        // 启动自检还没出结果：不并发发探测，也不许把灯提前改亮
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

        // 2) 服务：只回答「连上在线服务器了吗」
        val (service, ms, serviceNote) = health(Prefs.serverUrl())
        // 3) 信号：独立测公开新闻源的往返耗时，在线服务没接入也照常判；
        //    公开源都不通但在线服务能通时，用服务的往返耗时兜底。
        var ping = signalPing()
        if (ping < 0 && service) ping = ms
        val bars = if (ping > 0) barsFromPing(ping) else 0
        return Snapshot(true, lan, service, bars, ping, internalNote, serviceNote)
    }

    /**
     * 真实往返耗时 → 三格信号（旧版 6 档压缩到 3 档，阈值沿用旧版分界）：
     *   < 1200ms → 3 格（绿）
     *   < 2000ms → 2 格（绿）
     *   ≥ 2000ms → 1 格（黄）
     * 连不上 → 0 格（灰格 + 红斜杠），由调用方判。
     */
    private fun barsFromPing(ms: Long): Int = when {
        ms < 1_200 -> 3
        ms < 2_000 -> 2
        else -> 1
    }

    /** 信号延迟目标：公开新闻源（先中新网，连不上再试人民网），和在线服务无关。 */
    private val SIGNAL_TARGETS = listOf(
        NewsSources.DOMESTIC_URL,
        "http://www.people.com.cn/rss/politics.xml"
    )

    /**
     * 信号延迟（毫秒）：对公开新闻源发一次不复用连接的 GET，记「发请求 → 收到响应头」的往返耗时。
     * 这是状态行信号唯一的判定依据，在线服务没接入 / 连不上时也能用；全部失败返回 -1。
     * 同步阻塞，调用方必须放后台线程。
     */
    fun signalPing(): Long {
        for (url in SIGNAL_TARGETS) {
            val ms = roundTrip(url)
            if (ms >= 0) return ms
        }
        return -1L
    }

    private fun signalClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .build()

    /** 一次新连接的 GET，收到响应头即算通（不读正文）；失败返回 -1。 */
    private fun roundTrip(url: String): Long = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", Intranet.UA)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        val t0 = android.os.SystemClock.elapsedRealtime()
        signalClient().newCall(req).execute().use {
            android.os.SystemClock.elapsedRealtime() - t0
        }
    } catch (_: Exception) {
        -1L
    }

    private fun health(raw: String): Triple<Boolean, Long, String> {
        if (raw.isBlank()) return Triple(false, -1L, "在线服务器未配置")
        if (!raw.startsWith("http://") && !raw.startsWith("https://"))
            return Triple(false, -1L, "服务器地址格式不对，需以 http:// 或 https:// 开头")
        val base = raw.trimEnd('/')
        val t0 = System.currentTimeMillis()
        val ok = reachable("$base/health") || reachable(base)
        val ms = System.currentTimeMillis() - t0
        return if (ok)
            Triple(true, ms, "在线服务器已连接，往返 ${ms} 毫秒")
        else
            Triple(false, -1L, "地址已配置，但当前连不上在线服务器")
    }

    private fun reachable(url: String): Boolean = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", Intranet.UA)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        client().newCall(req).execute().use { r ->
            r.isSuccessful || (r.code in 300..399)
        }
    } catch (_: Exception) {
        false
    }
}
