package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Html
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 「虚拟」栏专用数据源：公开演示源 https://example.invalid
 *
 * 合规边界：只请求公开的 https 页面，带可识别 UA；不做 UA 伪装、不加 Referer 绕过、
 * 不挂代理穿 WAF、不解析付费/登录内容。站点返回 403 或超时，一律回退内置快照。
 *
 * 已探明的真实结构（2026-11）：
 *   列表页  https://example.invalid/news.php
 *   详情页  https://example.invalid/article.php?id=N
 *   有效 id 不连续：7 = 临东市年报，3 = 北湾站，1 = 戊城两周年；其余 id 回落到列表页。
 *   详情页含「发布时间」「图片来源」「新闻来源/来源」字段与若干 <p> 正文段落。
 */
object VirtualHub {

    private const val BASE = "https://example.invalid"
    private const val LIST_URL = "$BASE/news.php"
    private const val DETAIL_URL = "$BASE/article.php?id="
    private const val UA = "NewsPulseClassic/2.0 (Android news reader; contact: you@example.com)"
    private const val MAX_BODY = 1_000_000

    // 列表页 href 抓不到时的兜底 id（按站点当前真实内容）
    private val KNOWN_IDS = listOf("7", "3", "1")

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .build()

    data class Article(
        val id: String,
        val title: String,
        val date: String,
        val link: String,
        val paragraphs: List<String>,
        val newsSource: String,
        val imageSource: String,
        val imageUrl: String = ""
    ) {
        fun summary(): String = paragraphs.firstOrNull()?.take(110).orEmpty()
    }

    /** 回调：成果列表 / 状态码（0 表示用了快照）/ 给测试模式看的说明文字。 */
    fun refresh(context: Context, onDone: (List<Article>, Int, String) -> Unit) {
        val app = context.applicationContext
        val fallback = snapshot(app)
        val main = Handler(Looper.getMainLooper())

        val listReq = Request.Builder()
            .url(LIST_URL)
            .header("User-Agent", UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .build()

        client.newCall(listReq).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(fallback, 0, "网络不可达 · 已回退内置快照") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    val code = resp.code
                    if (!resp.isSuccessful) {
                        main.post {
                            onDone(fallback, code, "$code · 站点拒绝访问，已回退内置快照")
                        }
                        return
                    }
                    val html = resp.body?.string().orEmpty().take(MAX_BODY)
                    val ids = extractIds(html).ifEmpty { KNOWN_IDS }
                    fetchDetails(app, ids, fallback, code, main, onDone)
                }
            }
        })
    }

    /** 测试模式「新闻源测试」用：只探一次连通性，不改数据。 */
    fun probe(onDone: (Int, String) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        client.newCall(
            Request.Builder().url(LIST_URL).header("User-Agent", UA).build()
        ).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(0, "网络不可达") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val body = r.body?.string().orEmpty().take(MAX_BODY)
                    val n = Regex("article\\.php\\?id=\\d+").findAll(body).count()
                    val note = if (r.isSuccessful) {
                        "${r.code} · 可访问，检测到 $n 个详情链接"
                    } else {
                        "${r.code} · 站点拒绝（policy_default_denied）"
                    }
                    main.post { onDone(r.code, note) }
                }
            }
        })
    }

    // ---------- 内置快照 ----------

    fun snapshot(context: Context): List<Article> {
        return try {
            val text = context.assets.open("virtual_demo.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseSnapshot(JSONObject(text))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseSnapshot(o: JSONObject): List<Article> {
        val arr = o.optJSONArray("articles") ?: return emptyList()
        val out = mutableListOf<Article>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val ps = mutableListOf<String>()
            val pa = a.optJSONArray("paragraphs")
            if (pa != null) {
                for (j in 0 until pa.length()) ps.add(pa.optString(j))
            }
            out.add(
                Article(
                    id = a.optString("id"),
                    title = a.optString("title"),
                    date = a.optString("date"),
                    link = a.optString("link"),
                    paragraphs = ps,
                    newsSource = a.optString("news_source", "公开演示源"),
                    imageSource = a.optString("image_source", ""),
                    imageUrl = a.optString("image_url", "")
                )
            )
        }
        return out.sortedByDescending { it.date }
    }

    // ---------- 页面解析 ----------

    private fun extractIds(html: String): List<String> =
        Regex("""article\.php\?id=(\d+)""")
            .findAll(html)
            .map { it.groupValues[1] }
            .distinct()
            .toList()

    private fun fetchDetails(
        context: Context,
        ids: List<String>,
        fallback: List<Article>,
        listCode: Int,
        main: Handler,
        onDone: (List<Article>, Int, String) -> Unit
    ) {
        val remain = AtomicInteger(ids.size)
        val collected = java.util.Collections.synchronizedList(mutableListOf<Article>())
        val failed = AtomicInteger(0)
        val byId = fallback.associateBy { it.id }

        val finish = {
            val merged = (collected.toList() + fallback)
                .distinctBy { it.id }
                .sortedByDescending { it.date }
            val hit = collected.size
            val note = if (failed.get() > 0) {
                "$listCode · 抓到 $hit 篇，${failed.get()} 篇用快照补齐"
            } else {
                "$listCode · 实时抓取 $hit 篇"
            }
            main.post { onDone(merged, listCode, note) }
        }

        ids.forEach { id ->
            val req = Request.Builder()
                .url(DETAIL_URL + id)
                .header("User-Agent", UA)
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                .build()
            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    failed.incrementAndGet()
                    if (remain.decrementAndGet() == 0) finish()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        if (resp.isSuccessful) {
                            val body = resp.body?.string().orEmpty().take(MAX_BODY)
                            val article = parseArticle(body, id)
                            // 站点对不存在的 id 会回落成列表页；有正文才算抓到
                            if (article != null) collected.add(article)
                            else failed.incrementAndGet()
                        } else {
                            failed.incrementAndGet()
                        }
                    }
                    if (remain.decrementAndGet() == 0) finish()
                }
            })
        }
    }

    /** 宽容解析：站点结构若调整，优先保证不崩、抓不到就回退快照。 */
    fun parseArticle(html: String, id: String): Article? {
        if (html.isBlank()) return null
        val clean = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")

        val title = firstGroup(clean, Regex("(?is)<h1[^>]*>(.*?)</h1>"))
            ?: firstGroup(clean, Regex("(?is)<h2[^>]*>(.*?)</h2>"))
            ?: firstGroup(clean, Regex("(?is)<title[^>]*>(.*?)</title>"))
            ?: return null

        val flat = plain(clean)
        // 列表页没有「发布时间」，据此识别是否误落到列表页
        val date = Regex("""发布时间[:：]?\s*(\d{4}[-/年]\d{1,2}[-/月]\d{1,2})""")
            .find(flat)?.groupValues?.get(1)
            ?.replace('年', '-')?.replace('月', '-')?.replace('/', '-')
            ?: return null

        val paragraphs = Regex("(?is)<p[^>]*>(.*?)</p>")
            .findAll(clean)
            .map { plain(it.groupValues[1]) }
            .filter { p ->
                p.length > 8 &&
                    !p.startsWith("图片来源") &&
                    !p.startsWith("新闻来源") &&
                    !p.startsWith("来源") &&
                    !p.startsWith("友情链接") &&
                    !p.contains("All Rights Reserved")
            }
            .toList()

        if (paragraphs.isEmpty()) return null

        val newsSource = Regex("""(?:新闻来源|来源)[:：]\s*([^\n<]{2,40})""")
            .find(flat)?.groupValues?.get(1)?.trim() ?: "公开演示源"
        val imageSource = Regex("""图片来源[:：]\s*([^\n<]{2,40})""")
            .find(flat)?.groupValues?.get(1)?.trim().orEmpty()

        return Article(
            id = id,
            title = plain(title),
            date = date,
            link = DETAIL_URL + id,
            paragraphs = paragraphs,
            newsSource = newsSource,
            imageSource = imageSource,
            // 站点正文里若有 <img>，尽量把图也带出来；没有则留空由渐变块占位
            imageUrl = NewsSources.firstImage(clean, DETAIL_URL + id)
        )
    }

    private fun firstGroup(src: String, re: Regex): String? =
        re.find(src)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    @Suppress("DEPRECATION")
    private fun plain(raw: String): String = try {
        Html.fromHtml(raw).toString()
            .replace(Regex("\\s+"), " ")
            .trim()
    } catch (_: Exception) {
        raw.replace(Regex("<[^>]*>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
