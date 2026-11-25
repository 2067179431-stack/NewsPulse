package com.newspulse.classic

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * v3.8.34 在线应用层客户端。
 *
 * 服务端 v3.1 一次给四样：全站文案、跨年专栏、公告、功能分级。
 * 离线时全部走内置默认值，绝不白屏、绝不阻塞启动；深浅 / 长辈 / 视障 / 盲聋
 * 仍由各页原有框架负责，本对象只提供文字与数据，不改布局结构。
 */
object OnlineContent {

    private const val CACHE = "np_online_content"
    private const val K_CONTENT = "content"
    private const val K_COLUMNS = "columns"
    private const val K_NOTICES = "notices"
    private const val K_FEATURES = "features"
    private val main = Handler(Looper.getMainLooper())

    private val FALLBACK = HashMap<String, String>()

    init {
        FALLBACK["home.title"] = "拾闻"
        FALLBACK["home.hint"] = "下拉刷新，看看今天有什么新事"
        FALLBACK["tab.home"] = "首页"
        FALLBACK["tab.live"] = "直播"
        FALLBACK["tab.tip"] = "爆料"
        FALLBACK["tab.mine"] = "我的"
        FALLBACK["mine.title"] = "我的"
        FALLBACK["mine.guest"] = "未登录"
        FALLBACK["mine.login"] = "登录至在线服务"
        FALLBACK["account.logged"] = "已登录"
        FALLBACK["settings.more"] = "更多"
        FALLBACK["more.title"] = "更多功能"
        FALLBACK["more.hint"] = "在线服务开启后可使用的功能"
        FALLBACK["dialog.connecting"] = "正在连接至伺服器..."
        FALLBACK["dialog.logging"] = "正在登录至在线服务"
        FALLBACK["dialog.login.done"] = "登录完成"
        FALLBACK["err.9085"] = "无法登录至在线服务！请检查在线服务是否开启或被 DNS 拦截"
        FALLBACK["live.title"] = "直播"
        FALLBACK["tip.title"] = "爆料"
    }

    data class NewYearColumn(
        val enabled: Boolean,
        val title: String,
        val badge: String,
        val blink: Boolean,
        val blinkMs: Long,
        val articles: List<String>
    )

    data class Notice(
        val id: String,
        val title: String,
        val body: String,
        val time: String,
        val level: String,
        val isNew: Boolean
    )

    private fun sp(c: Context) = c.getSharedPreferences(CACHE, Context.MODE_PRIVATE)

    private fun cached(c: Context, key: String): JSONObject {
        val s = sp(c).getString(key, "") ?: ""
        if (s.isEmpty()) return JSONObject()
        return try {
            JSONObject(s)
        } catch (ex: Exception) {
            JSONObject()
        }
    }

    /** 后台拉一次全部在线数据；回调一定在主线程。失败静默用缓存或默认值。 */
    fun fetch(c: Context, done: (Boolean) -> Unit) {
        Thread {
            var ok = false
            try {
                val base = baseUrl(c)
                val paths = listOf(
                    K_CONTENT to "/content",
                    K_COLUMNS to "/columns",
                    K_NOTICES to "/notice",
                    K_FEATURES to "/features?account=" +
                        java.net.URLEncoder.encode(onlineAccount(c), "UTF-8")
                )
                val got = HashMap<String, String>()
                for (p in paths) {
                    val s = get(base + p.second)
                    if (s != null) got[p.first] = s
                }
                if (got.containsKey(K_CONTENT)) {
                    val e = sp(c).edit()
                    for (g in got) e.putString(g.key, g.value)
                    e.apply()
                    ok = true
                }
            } catch (ex: Exception) {
                ok = false
            }
            main.post { done(ok) }
        }.start()
    }

    private fun onlineAccount(c: Context): String {
        return try {
            if (Prefs.onlineLoggedIn()) Prefs.onlineAccount() else ""
        } catch (ex: Exception) {
            ""
        }
    }

    private fun baseUrl(c: Context): String {
        val s = try {
            Prefs.serverUrl()
        } catch (ex: Exception) {
            ""
        }
        if (s.isBlank()) return "http://10.31.3.10:18080"
        return s.trimEnd('/')
    }

    private fun get(url: String): String? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 4000
            conn.readTimeout = 6000
            conn.requestMethod = "GET"
            if (conn.responseCode != 200) return null
            val s = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(s)
            return s
        } catch (ex: Exception) {
            return null
        } finally {
            try {
                conn?.disconnect()
            } catch (ex: Exception) {
            }
        }
    }

    /** 装完新包上报一次，服务端据此判定「暂无更新版本」。 */
    fun reportApplied(c: Context) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val uid = try {
                    RemoteUpdate.uid(c)
                } catch (ex: Exception) {
                    ""
                }
                val j = JSONObject()
                j.put("uid", uid)
                j.put("ver", AppVer.NAME)
                j.put("kind", "apk")
                conn = URL(baseUrl(c) + "/update/applied").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val w = OutputStreamWriter(conn.outputStream, Charsets.UTF_8)
                w.write(j.toString())
                w.flush()
                w.close()
                conn.responseCode
            } catch (ex: Exception) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (ex: Exception) {
                }
            }
        }.start()
    }

    /** 全站文案统一出口。没连过服务器就用默认值，页面永远有字。 */
    fun t(c: Context, key: String, fallback: String = ""): String {
        val j = cached(c, K_CONTENT)
        val items = j.optJSONObject("items")
        if (items != null) {
            val one = items.optJSONObject(key)
            if (one != null) {
                val v = one.optString("v", "")
                if (v.isNotEmpty()) return v
            }
            val plain = items.optString(key, "")
            if (plain.isNotEmpty()) return plain
        }
        val f = FALLBACK[key]
        if (f != null) return f
        return fallback
    }

    fun rev(c: Context): Int = cached(c, K_CONTENT).optInt("rev", 0)

    fun stopAt(c: Context): String = cached(c, K_CONTENT).optString("stop_at", "")

    /** 消息页的真实数据源：服务端公告。缓存里带 notices 时也可直接从 /content 取。 */
    fun notices(c: Context): List<Notice> {
        var j = cached(c, K_NOTICES)
        if (!j.has("list")) {
            j = cached(c, K_CONTENT).optJSONObject("notices") ?: j
        }
        val arr = j.optJSONArray("list") ?: return emptyList()
        val out = ArrayList<Notice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Notice(
                    o.optString("id", ""),
                    o.optString("title", ""),
                    o.optString("body", ""),
                    o.optString("time", ""),
                    o.optString("level", "info"),
                    o.optBoolean("new", false)
                )
            )
        }
        return out
    }

    /** 功能分级：普通版 / 在线版。断网或没拉到时给基础集，保证不白屏。 */
    fun features(c: Context): List<String> {
        val j = cached(c, K_FEATURES)
        val arr = j.optJSONArray("features")
        if (arr != null) {
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotEmpty()) out.add(v)
            }
            if (out.isNotEmpty()) return out
        }
        return listOf("home", "live", "tip", "mine", "local_account")
    }

    fun hasFeature(c: Context, key: String): Boolean = features(c).contains(key)

    fun newYear(c: Context): NewYearColumn {
        val j = cached(c, K_COLUMNS)
        val n = j.optJSONObject("newyear")
        if (n == null || !n.optBoolean("enabled", false)) {
            return NewYearColumn(false, "", "NEW", false, 900L, emptyList())
        }
        val arts = ArrayList<String>()
        val arr = n.optJSONArray("articles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                if (o != null) {
                    val title = o.optString("title", "")
                    if (title.isNotEmpty()) arts.add(title)
                }
            }
        }
        val ms = n.optLong("blink_ms", 900L)
        return NewYearColumn(
            true,
            n.optString("title", ""),
            n.optString("badge", "NEW"),
            n.optBoolean("blink", true),
            if (ms < 200L) 900L else ms,
            arts
        )
    }

    /** 徽标闪烁。视障 / 盲聋模式下不靠颜色与闪烁表意，朗读词仍是标题本身。 */
    fun blink(v: View, on: Boolean, ms: Long) {
        if (!on) {
            v.alpha = 1f
            return
        }
        val a = ObjectAnimator.ofFloat(v, "alpha", 1f, 0.15f)
        a.duration = if (ms < 200L) 900L else ms
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.start()
    }

    fun openColumn(c: Context, title: String) {
        val i = Intent(c, MoreFeaturesActivity::class.java)
        i.putExtra("column", title)
        if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    }

    fun openMore(c: Context) {
        val i = Intent(c, MoreFeaturesActivity::class.java)
        if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    }
}
