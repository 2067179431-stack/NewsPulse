package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL

/**
 * v3.8.34：掉线重连。
 *
 * 以前服务断了就一直断着，内容不刷新、本地账号不补传、消息页永远是旧数据。
 * 现在按指数退避（3s 起，翻倍到 60s 封顶）探测 /health：
 *   连上 → 立刻重拉 /content /notice /features、补传本地账号与编号、
 *          通知已注册页面刷新（消息页、我的页）；
 *   断开 → 退避加长，不做任何弹窗打扰用户。
 *
 * 纯后台线程 + 主线程回调，不注册广播接收器、不加权限、不常驻服务。
 */
object Reconnect {

    private val main = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    @Volatile
    private var online = false

    @Volatile
    private var running = false

    private var delayMs = 3000L
    private const val MIN_DELAY = 3000L
    private const val MAX_DELAY = 60000L

    fun start(c: Context) {
        if (running) return
        running = true
        val app = c.applicationContext
        schedule(app, 0L)
    }

    fun isOnline(): Boolean = online

    fun onRecovered(f: () -> Unit) {
        listeners.add(f)
    }

    private fun schedule(c: Context, ms: Long) {
        main.postDelayed({ probe(c) }, ms)
    }

    private fun base(c: Context): String {
        val s = try {
            Prefs.serverUrl()
        } catch (ex: Exception) {
            ""
        }
        if (s.isBlank()) return "http://10.31.3.10:18080"
        return s.trimEnd('/')
    }

    private fun probe(c: Context) {
        Thread {
            val ok = try {
                val conn = URL(base(c) + "/health").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.requestMethod = "GET"
                val code = conn.responseCode
                conn.disconnect()
                code == 200
            } catch (ex: Exception) {
                false
            }
            main.post {
                val recovered = ok && !online
                online = ok
                if (ok) {
                    delayMs = MIN_DELAY
                    OnlineContent.fetch(c) { }
                    OnlineContent.reportApplied(c)
                    try {
                        UpdateFlow.flushPendingAny(c)
                    } catch (ex: Exception) {
                    }
                    if (recovered) {
                        for (f in ArrayList(listeners)) {
                            try {
                                f()
                            } catch (ex: Exception) {
                            }
                        }
                    }
                } else {
                    delayMs = (delayMs * 2).coerceAtMost(MAX_DELAY)
                }
                schedule(c, delayMs)
            }
        }.start()
    }
}
