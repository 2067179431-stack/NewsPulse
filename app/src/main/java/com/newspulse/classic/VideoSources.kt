package com.newspulse.classic

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 视频源：往期节目来自公开视频 RSS（中新网视频新闻），
 * 点开时再解析该视频页里的 mp4 地址，交给内置播放器播放。
 *
 * 只抓公开页面，不绕过任何登录或付费墙；解析不出来就明确提示，
 * 绝不会拿占位片冒充真实节目。
 */
object VideoSources {

    data class Src(val name: String, val url: String)

    /** 公开视频 RSS：目前用中新网视频新闻，后续可在测试模式里加自定义源。 */
    val FEEDS: List<Pair<String, String>> = listOf(
        "中新网·视频" to "https://www.chinanews.com.cn/rss/video.xml",
        "中新网·视频（备用）" to "https://www.chinanews.com.cn/rss/shipin.xml"
    )

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val CACHE_KEY = "v5_video_cache"
    private const val CACHE_AT = "v5_video_cache_at"

    fun all(): List<Src> {
        val raw = Prefs.videoSources()
        if (raw.isBlank() || raw == "[]") return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull {
                val o = a.optJSONObject(it) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                val url = o.optString("url").trim()
                if (name.isBlank() || url.isBlank() || url.startsWith("local://")) null
                else Src(name, url)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(list: List<Src>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("url", it.url)) }
        Prefs.setVideoSources(a.toString())
    }

    fun add(name: String, url: String) {
        if (name.isBlank()) return
        val list = ArrayList(all())
        list.add(Src(name.trim(), url.trim()))
        save(list)
    }

    fun remove(index: Int) {
        val list = ArrayList(all())
        if (index in list.indices) { list.removeAt(index); save(list) }
    }

    fun reset() { Prefs.setVideoSources("[]") }

    /** 缓存的真实往期节目；没有就返回空。 */
    fun cached(): List<Entry> {
        val raw = Prefs.raw(CACHE_KEY)
        if (raw.isBlank()) return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val link = o.optString("link")
                if (link.isBlank()) return@mapNotNull null
                Entry(
                    id = "vreal:" + link.hashCode(),
                    title = o.optString("title"),
                    summary = o.optString("summary"),
                    source = o.optString("source", "中新网视频"),
                    date = o.optString("date", ""),
                    link = link,
                    imageUrl = o.optString("image", ""),
                    timestamp = o.optLong("ts", 0L),
                    category = "视频",
                    region = "domestic"
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun saveCache(list: List<Entry>) {
        val a = JSONArray()
        list.take(40).forEach {
            a.put(JSONObject()
                .put("title", it.title).put("summary", it.summary)
                .put("link", it.link).put("source", it.source)
                .put("date", it.date).put("image", it.imageUrl).put("ts", it.timestamp))
        }
        Prefs.putRaw(CACHE_KEY, a.toString())
        Prefs.putRaw(CACHE_AT, System.currentTimeMillis().toString())
    }

    fun cacheAgeText(): String {
        val at = Prefs.raw(CACHE_AT).toLongOrNull() ?: return "未抓取"
        val min = (System.currentTimeMillis() - at) / 60000L
        return when {
            min < 1 -> "刚刚抓取"
            min < 60 -> "${min} 分钟前抓取"
            else -> "${min / 60} 小时前抓取"
        }
    }

    /** 拉一次真实视频列表；失败保留旧缓存并回报原因。 */
    fun pull(force: Boolean = false, onDone: (List<Entry>, String) -> Unit) {
        val old = cached()
        val at = Prefs.raw(CACHE_AT).toLongOrNull() ?: 0L
        if (!force && old.isNotEmpty() && System.currentTimeMillis() - at < 30 * 60_000L) {
            main.post { onDone(old, "本地缓存 · " + cacheAgeText()) }
            return
        }
        Thread {
            var lastErr = ""
            for ((name, url) in FEEDS) {
                try {
                    val req = Request.Builder().url(url)
                        .header("User-Agent", NewsSources.UA)
                        .header("Accept", "application/rss+xml, application/xml, text/xml, */*")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) { lastErr = "$name HTTP ${resp.code}"; return@use }
                        val xml = resp.body?.string().orEmpty()
                        val list = NewsSources.parseRss(xml, name, "视频", "domestic")
                            .filter { it.link.startsWith("http") }
                        if (list.isEmpty()) { lastErr = "$name 没有解析到条目"; return@use }
                        saveCache(list)
                        main.post { onDone(list, "$name · 共 ${list.size} 条") }
                        return@Thread
                    }
                } catch (t: Throwable) {
                    lastErr = name + " " + (t.message ?: t.javaClass.simpleName)
                    DebugLog.e("VIDEO", "视频源抓取失败 $url", t)
                }
            }
            main.post {
                onDone(old, if (old.isEmpty()) "视频源暂时不可用：$lastErr" else "沿用缓存 · $lastErr")
            }
        }.start()
    }

    /** 解析视频页里的 mp4 / m3u8 地址。 */
    fun resolve(pageUrl: String, onDone: (String?) -> Unit) {
        val clean = pageUrl.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            // local:// / demo:// / 空链接都不算可播放源，交给调用方弹第三方或无源提示
            onDone(null); return
        }
        if (clean.endsWith(".mp4") || clean.endsWith(".m3u8") ||
            clean.contains(".mp4?") || clean.contains(".m3u8?")) {
            onDone(clean); return
        }
        Thread {
            val found = try {
                val req = Request.Builder().url(clean)
                    .header("User-Agent", NewsSources.UA)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else {
                        val html = resp.body?.string().orEmpty()
                        extractMedia(html)
                    }
                }
            } catch (t: Throwable) {
                DebugLog.e("VIDEO", "解析视频页失败 $clean", t)
                null
            }
            main.post { onDone(found) }
        }.start()
    }

    private fun extractMedia(html: String): String? {
        val re = Regex("""https?://[^\s"'<>\\]+?\.(mp4|m3u8)(\?[^\s"'<>\\]*)?""")
        val all = re.findAll(html).map { it.value.replace("\\/", "/") }.toList()
        if (all.isEmpty()) return null
        // 优先 https、优先不带 query 的干净地址
        return all.firstOrNull { it.startsWith("https") && !it.contains("?") }
            ?: all.firstOrNull { it.startsWith("https") }
            ?: all.first()
    }

    /** 往期节目只返回真实抓取到的公开视频，不再预载演示占位。 */
    fun entries(): List<Entry> = cached().filter { it.link.startsWith("http") }.take(12)

    /** 相关推荐只从真实条目里选，排除当前节目。 */
    fun related(currentTitle: String, limit: Int = 3): List<Entry> {
        val key = currentTitle.trim()
        return cached().filter {
            it.link.startsWith("http") && it.title.trim() != key
        }.take(limit)
    }
}