package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * 富士专网 / 内网选路。
 *
 * 口径：专网不是梯子。普通应用读不出 VPN 名字，也不做任何识别或绕过。
 * 唯一判定依据 = 「内网端点能不能连上」：TCP 敲 10.31.3.10:28090，300ms。
 *   通 → 内网直连，DDNS 完全不碰
 *   不通 → 走 DDNS（仅当该内网端口在可编辑映射表里配了外网端口）
 *
 * 富士开发平台没有内网地址，固定走外网，不参与选路。
 */
object Intranet {

    const val LAN_HOST = "10.31.3.10"
    const val PROBE_PORT = 28090
    const val PROBE_TIMEOUT_MS = 300

    /** 富士开发平台 · 新闻中心：纯外网，固定地址 */
    const val FUJI_NEWS = "http://netfujidevpro.e.zwz.hk/4/2"
    const val FUJI_HOST = "netfujidevpro.e.zwz.hk"

    /** 静听年华个人博客：同一站两端点 */
    const val BLOG_LAN = "http://10.31.3.10:28090/"
    const val BLOG_DDNS = "http://fuxinnas.sytes.net:25564/"
    const val BLOG_DDNS_HOST = "fuxinnas.sytes.net"

    const val UA = "NewsPulseClassic/2.0 (Android news reader; private intranet build)"

    /** 选路结果 */
    data class Resolved(val url: String, val viaLan: Boolean, val ok: Boolean, val note: String)

    @Volatile var lanReachable: Boolean = false
    @Volatile var lastProbeMs: Long = -1L

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ---------- 可编辑端口映射（内网端口 → 外网端口） ----------

    data class PortMap(val lanPort: Int, val wanPort: Int)

    fun defaultMaps(): List<PortMap> = listOf(PortMap(28090, 25564))

    fun maps(c: Context): List<PortMap> {
        val raw = Prefs.portMaps()
        if (raw.isBlank() || raw == "[]") return defaultMaps()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<PortMap>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i)
                if (o != null) out.add(PortMap(o.optInt("lan"), o.optInt("wan")))
            }
            out.filter { it.lanPort > 0 }
        } catch (_: Exception) {
            defaultMaps()
        }
    }

    fun setWanPort(c: Context, lanPort: Int, wanPort: Int) {
        val list = ArrayList(maps(c))
        val idx = list.indexOfFirst { it.lanPort == lanPort }
        if (idx >= 0) list[idx] = PortMap(lanPort, wanPort)
        else list.add(PortMap(lanPort, wanPort))
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("lan", it.lanPort).put("wan", it.wanPort))
        }
        Prefs.setPortMaps(a.toString())
    }

    /** 把内网 URL 转成 DDNS URL；该端口没配映射时返回空。 */
    fun wanUrl(c: Context, lanUrl: String): String {
        val port = Regex(""":(\d+)""").find(lanUrl)?.groupValues?.get(1)?.toIntOrNull() ?: 80
        val m = maps(c).firstOrNull { it.lanPort == port } ?: return ""
        if (m.wanPort <= 0) return ""
        val tail = lanUrl.substringAfter(":$port")
        return "http://$BLOG_DDNS_HOST:${m.wanPort}$tail"
    }

    /** 选路：内网通就用原地址；不通且有映射就换 DDNS；都没有则明确失败。 */
    fun resolve(c: Context, lanUrl: String): Resolved {
        if (lanReachable) return Resolved(lanUrl, true, true, "内网直连 · 富士专网可达")
        val wan = wanUrl(c, lanUrl)
        if (wan.isNotBlank()) return Resolved(wan, false, true, "DDNS 兜底 · 未检测到内网")
        return Resolved("", false, false, "内网不可达 · 该端口暂无外网入口")
    }

    /** 纯外网源（富士站）不走选路。 */
    fun external(url: String): Resolved = Resolved(url, false, true, "外部源 · 固定地址")

    // ---------- 敲门 ----------

    /** 同步 TCP 探测，调用方负责放到后台线程。 */
    fun probeBlocking(): Boolean {
        var socket: Socket? = null
        return try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            socket = Socket()
            socket.connect(InetSocketAddress(LAN_HOST, PROBE_PORT), PROBE_TIMEOUT_MS)
            lastProbeMs = android.os.SystemClock.elapsedRealtime() - t0
            socket.close()
            true
        } catch (_: Exception) {
            lastProbeMs = -1L
            try { socket?.close() } catch (_: Exception) { }
            false
        }
    }

    /** 异步判定，结果回主线程，并同步缓存到 lanReachable。 */
    fun detect(c: Context, onDone: (Boolean) -> Unit) {
        Thread {
            val ok = probeBlocking()
            lanReachable = ok
            main.post { onDone(ok) }
        }.start()
    }

    /** 延迟结果：TCP 握手 + 首字节，两项分开显示，不再拿一个假 ping 糊弄。 */
    data class Rtt(val connectMs: Long, val firstByteMs: Long, val ok: Boolean)

    /**
     * 延迟探测重做（v18）。
     *
     * 之前用共享 OkHttpClient 发 HEAD：连接被池复用、CDN 对 HEAD 秒回，
     * 于是稳定显示 7ms 这种假数字。现在：
     *   1) 裸 Socket 对 host:port 做 TCP 三次握手计时 —— 每次都是新连接，不复用；
     *   2) 独立 client（禁用连接池）GET 目标 URL，记录读到首字节的时间。
     * Android 普通应用发不了 ICMP，所以这不是 shell ping，是「握手 RTT + 首字节 TTFB」，
     * 但比 HEAD 真实得多，也不会因为连接复用固定显示个位数。
     */
    fun measure(url: String, onDone: (Rtt) -> Unit) {
        Thread {
            val r = measureBlocking(url)
            main.post { onDone(r) }
        }.start()
    }

    /** 同步测量，供后台线程调用；不放任何 UI 操作。 */
    private fun measureBlocking(url: String): Rtt {
        if (url.isBlank()) return Rtt(-1L, -1L, false)
        val host: String
        val port: Int
        try {
            val u = java.net.URI(url)
            host = u.host.orEmpty()
            port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        } catch (_: Exception) {
            return Rtt(-1L, -1L, false)
        }
        if (host.isBlank()) return Rtt(-1L, -1L, false)

        // 两次裸握手取较小值，避开单次抖动
        var best = Long.MAX_VALUE
        var connected = false
        for (i in 0 until 2) {
            var sock: Socket? = null
            try {
                val t0 = android.os.SystemClock.elapsedRealtime()
                sock = Socket()
                sock.connect(InetSocketAddress(host, port), 1200)
                val ms = android.os.SystemClock.elapsedRealtime() - t0
                if (ms < best) best = ms
                connected = true
            } catch (_: Exception) { } finally {
                try { sock?.close() } catch (_: Exception) { }
            }
        }
        val connectMs = if (connected && best != Long.MAX_VALUE) best else -1L
        lastProbeMs = connectMs
        if (!connected) return Rtt(-1L, -1L, false)

        // 独立 client，禁用连接池，读首字节
        val single = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .followRedirects(true)
            .retryOnConnectionFailure(false)
            .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .build()
        val t1 = android.os.SystemClock.elapsedRealtime()
        var ttfb = -1L
        try {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Cache-Control", "no-cache")
                .build()
            single.newCall(req).execute().use { r ->
                val s = r.body?.source()
                if (s != null) {
                    s.read(ByteArray(1))
                    ttfb = android.os.SystemClock.elapsedRealtime() - t1
                }
            }
        } catch (_: Exception) {
            // 握手通但 HTTP 拿不到：仍返回握手值，TTFB 记 -1
        }
        return Rtt(connectMs, ttfb, true)
    }

    /** 测试模式「看原始页面」：取响应前若干字符，用于收紧解析规则。 */
    fun raw(url: String, onDone: (Int, String) -> Unit) {
        if (url.isBlank()) {
            main.post { onDone(0, "地址为空") }
            return
        }
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(0, "连不上：$url") }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val body = r.body?.string().orEmpty().take(4000)
                    val code = r.code
                    main.post { onDone(code, body) }
                }
            }
        })
    }

    /** 明文白名单说明（实际配置在 res/xml/network_security_config.xml）。 */
    fun cleartextHosts(): List<String> = listOf(
        LAN_HOST, BLOG_DDNS_HOST, FUJI_HOST
    )
}
