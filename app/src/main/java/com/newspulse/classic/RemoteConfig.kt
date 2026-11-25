package com.newspulse.classic

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * v0.1 草案：/config 客户端。
 *
 * 调用顺序由初始化流程保证：
 *   先判物理网络 → 无网直接跳过、用本地快照 → 有网才调 load() → 10 秒窗口判内网/服务。
 * 配置拉取绝不排在判网前面，否则断网时会卡住启动。
 *
 * v3.8.26：已合入主工程。
 */
object RemoteConfig {

    data class Cfg(
        val ver: Int,
        val serverUrl: String,
        val intranetHost: String,
        val intranetPort: Int,
        val grayPercent: Int,
        val minApp: Int,
        val statusLabel: String,
        val signalIntervalMs: Long,
        val renameDayLimit: Int,
        val renameMonthLimit: Int,
        val switches: Map<String, Boolean>,
        val raw: String
    )

    private const val SNAPSHOT = "remote_config.json"
    private const val TIMEOUT = 4000
    private val APP_VER get() = AppVer.CODE

    /** 本地快照：服务不可达 / 无网时返回它，绝不阻塞启动。 */
    fun snapshot(ctx: Context): Cfg? = try {
        val f = File(ctx.filesDir, SNAPSHOT)
        if (f.exists()) parse(f.readText()) else null
    } catch (e: Exception) { null }

    /**
     * 拉配置。成功落快照并回调；失败回调快照（可能为 null，由调用方走降级）。
     * uid 哈希取模决定灰度组，同一用户不来回横跳。
     */
    fun load(ctx: Context, base: String, uid: String, onDone: (Cfg?) -> Unit) {
        Thread {
            var out: Cfg? = null
            try {
                val u = URL(base.trimEnd('/') + "/config?app=" + APP_VER + "&uid=" + uid)
                val c = (u.openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT
                    readTimeout = TIMEOUT
                    requestMethod = "GET"
                }
                val body = if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else ""
                c.disconnect()
                if (body.isNotEmpty()) {
                    val cfg = parse(body)
                    // min_app：老 APK 不认新协议，直接沿用快照，不白屏。
                    if (cfg.minApp <= APP_VER) {
                        File(ctx.filesDir, SNAPSHOT).writeText(body)
                        // v3.8.30：策略随配置下发落地，信号采样与限次不用发版就能调。
                        Prefs.setSignalIntervalMs(cfg.signalIntervalMs)
                        Prefs.setRenameDayLimit(cfg.renameDayLimit)
                        Prefs.setRenameMonthLimit(cfg.renameMonthLimit)
                        if (cfg.serverUrl.isNotEmpty()) Prefs.setServerUrl(cfg.serverUrl)
                        out = cfg
                    }
                }
            } catch (e: Exception) {
                out = null
            }
            if (out == null) out = snapshot(ctx)
            val r = out
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(r) }
        }.start()
    }

    /** 灰度判定：配置里的 grayPercent 与本机 uid 桶比较。 */
    fun inGray(cfg: Cfg, uid: String): Boolean {
        val bucket = (uid.hashCode() and 0x7fffffff) % 100
        return bucket < cfg.grayPercent.coerceIn(0, 100)
    }

    fun parse(s: String): Cfg {
        val j = JSONObject(s)
        val swj = j.optJSONObject("switches") ?: JSONObject()
        val map = HashMap<String, Boolean>()
        val it = swj.keys()
        while (it.hasNext()) {
            val k = it.next()
            map[k] = swj.optBoolean(k, false)
        }
        return Cfg(
            ver = j.optInt("ver", 0),
            serverUrl = j.optString("server_url", ""),
            intranetHost = j.optString("intranet_host", "10.31.3.10"),
            intranetPort = j.optInt("intranet_port", 28090),
            grayPercent = j.optInt("gray_percent", 0),
            minApp = j.optInt("min_app", 0),
            statusLabel = j.optString("status_label", "已登录"),
            signalIntervalMs = j.optLong("signal_interval_ms", 8_000L),
            renameDayLimit = j.optInt("rename_limit_day", 1),
            renameMonthLimit = j.optInt("rename_limit_month", 3),
            switches = map,
            raw = s
        )
    }

    /** 「服务」灯的 /health 地址改由配置下发，不再写死；内部仍只判内网端点。 */
    fun healthUrl(cfg: Cfg?): String =
        if (cfg == null || cfg.serverUrl.isEmpty()) "" else cfg.serverUrl.trimEnd('/') + "/health"

    fun intranet(cfg: Cfg?): Pair<String, Int> =
        if (cfg == null) "10.31.3.10" to 28090 else cfg.intranetHost to cfg.intranetPort

}
