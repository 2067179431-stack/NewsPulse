package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.Xml
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 订阅式能力全部收在这里，且只有「测试模式」页面会调用。
 * 合规边界：仅 https 公开 RSS/Atom 或已授权接口；带可识别 UA；不绕过登录、付费墙与任何访问控制。
 */
object RssHub {

    private const val UA =
        "NewsPulseClassic/2.0 (Android RSS reader; contact: you@example.com)"
    private const val MAX_BODY = 1_000_000

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    // ---------- 本地 JSON 存取 ----------

    private fun array(raw: String): JSONArray = try {
        JSONArray(raw)
    } catch (_: Exception) {
        JSONArray()
    }

    fun sources(): MutableList<Src> {
        val arr = array(Prefs.sources())
        val out = mutableListOf<Src>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val s = Src.from(o)
            if (s.url.isNotBlank()) out.add(s)
        }
        return out
    }

    fun saveSources(list: List<Src>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        Prefs.setSources(arr.toString())
    }

    fun articleCache(): MutableList<NewsItem> = readItems(Prefs.articles())
    fun favorites(): MutableList<NewsItem> = readItems(Prefs.favorites())

    private fun readItems(raw: String): MutableList<NewsItem> {
        val arr = array(raw)
        val out = mutableListOf<NewsItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val item = NewsItem.from(o)
            if (item.title.isNotBlank()) out.add(item)
        }
        return out
    }

    fun saveArticles(list: List<NewsItem>) {
        val arr = JSONArray()
        list.take(120).forEach { arr.put(it.toJson()) }
        Prefs.setArticles(arr.toString())
    }

    fun saveFavorites(list: List<NewsItem>) {
        val arr = JSONArray()
        list.take(200).forEach { arr.put(it.toJson()) }
        Prefs.setFavorites(arr.toString())
    }

    // ---------- 抓取 ----------

    fun refresh(context: Context, onDone: (String) -> Unit) {
        val list = sources().filter { it.url.startsWith("https://", ignoreCase = true) }
        if (list.isEmpty()) {
            onDone("还没有订阅源，点「添加源」")
            return
        }
        val main = Handler(Looper.getMainLooper())
        val remain = AtomicInteger(list.size)
        val failed = AtomicInteger(0)
        val collected = Collections.synchronizedList(mutableListOf<NewsItem>())

        val finish = {
            val merged = (collected.toList() + articleCache())
                .distinctBy { it.id }
                .sortedByDescending { it.time }
                .take(120)
            saveArticles(merged)
            val tail = if (failed.get() > 0) "，${failed.get()} 个源失败" else ""
            onDone("更新 ${collected.size} 条$tail")
        }

        list.forEach { src ->
            val request = Request.Builder()
                .url(src.url)
                .header("User-Agent", UA)
                .header(
                    "Accept",
                    "application/rss+xml, application/atom+xml, application/xml, */*;q=0.8"
                )
                .build()
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    failed.incrementAndGet()
                    if (remain.decrementAndGet() == 0) main.post { finish() }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty().take(MAX_BODY)
                            collected.addAll(parse(body, src.name))
                        } else {
                            failed.incrementAndGet()
                        }
                    }
                    if (remain.decrementAndGet() == 0) main.post { finish() }
                }
            })
        }
    }

    // ---------- RSS 2.0 / Atom 解析 ----------

    fun parse(xml: String, sourceName: String): List<NewsItem> {
        if (xml.isBlank()) return emptyList()
        return try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xml))
            val out = mutableListOf<NewsItem>()
            var inItem = false
            var tag = ""
            val buf = StringBuilder()
            var title = ""
            var link = ""
            var desc = ""
            var date = ""

            fun reset() {
                title = ""; link = ""; desc = ""; date = ""
                tag = ""; buf.setLength(0)
            }

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val local = (parser.name ?: "").substringAfterLast(':')
                        when {
                            local.equals("item", true) || local.equals("entry", true) -> {
                                inItem = true; reset()
                            }
                            inItem && local.equals("link", true) -> {
                                val href = parser.getAttributeValue(null, "href")
                                if (!href.isNullOrBlank()) link = href
                                else { tag = "link"; buf.setLength(0) }
                            }
                            inItem -> { tag = local; buf.setLength(0) }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inItem && tag.isNotEmpty()) buf.append(parser.text.orEmpty())
                    }
                    XmlPullParser.END_TAG -> {
                        val local = (parser.name ?: "").substringAfterLast(':')
                        if (inItem && tag == local && tag.isNotEmpty()) {
                            val value = buf.toString().trim()
                            when (local.lowercase(Locale.US)) {
                                "title" -> title = value
                                "link" -> if (link.isBlank()) link = value
                                "description", "summary", "encoded", "content" ->
                                    if (desc.isBlank()) desc = value
                                "pubdate", "published", "updated", "date" ->
                                    if (date.isBlank()) date = value
                            }
                            tag = ""; buf.setLength(0)
                        }
                        if (local.equals("item", true) || local.equals("entry", true)) {
                            inItem = false
                            if (title.isNotBlank() && link.isNotBlank()) {
                                out.add(
                                    NewsItem(
                                        id = hash(link),
                                        title = plain(title).ifBlank { "（无标题）" },
                                        link = link,
                                        summary = plain(desc).take(180),
                                        source = sourceName,
                                        time = parseDate(date)
                                    )
                                )
                            }
                        }
                    }
                }
                event = parser.next()
            }
            out.distinctBy { it.link }.take(40)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun plain(raw: String): String = try {
        Html.fromHtml(raw).toString().replace(Regex("\\s+"), " ").trim()
    } catch (_: Exception) {
        raw.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun hash(link: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(link.toByteArray(Charsets.UTF_8))
        return bytes.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun parseDate(raw: String): Long {
        if (raw.isBlank()) return System.currentTimeMillis()
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (p in patterns) {
            val t = try {
                SimpleDateFormat(p, Locale.US).parse(raw)
            } catch (_: Exception) {
                null
            }
            if (t != null) return t.time
        }
        return System.currentTimeMillis()
    }
}
