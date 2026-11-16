package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 虚拟栏数据源（v17 换血）：
 *   - 富士开发平台 · 新闻中心：只有外网，固定地址，不参与专网选路
 *   - 静听年华个人博客：内网 / DDNS 两端点，由 Intranet.resolve 选路
 *
 * imgnews.cn 退役。两个源合并成一条列表，每条标来源。
 *
 * 页面结构我这边公网读不到，所以不写死选择器：
 *   列表页 → 宽容抽 <a href> 标题 → 前 3 条再用 FullText 抓详情页补完整段落 + 配图。
 *   抓不到就只给标题 + 链接，绝不编造新闻。测试模式「看原始页面」可贴结构回来再收紧。
 */
object HubSources {

    data class HubEntry(
        val id: String,
        val title: String,
        val date: String,
        val link: String,
        val paragraphs: List<String>,
        val sourceName: String,
        val imageUrl: String = ""
    ) {
        fun summary(): String = paragraphs.firstOrNull()?.take(110).orEmpty()
    }

    data class Source(val name: String, val url: String, val note: String)

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .build()

    /** 当前应该请求的源列表。内网不可达且没配端口映射时，该源会被标成不可达并跳过。 */
    fun sources(c: Context): List<Source> {
        val out = ArrayList<Source>()
        out.add(Source("富士开发平台", Intranet.FUJI_NEWS, "外部源 · 固定地址"))
        val r = Intranet.resolve(c, Intranet.BLOG_LAN)
        if (r.ok) {
            out.add(Source("静听年华", r.url, r.note))
        } else {
            out.add(Source("静听年华", "", r.note))
        }
        return out
    }

    fun refresh(c: Context, onDone: (List<HubEntry>, String) -> Unit) {
        val srcs = sources(c)
        val collected = Collections.synchronizedList(mutableListOf<HubEntry>())
        val notes = Collections.synchronizedList(mutableListOf<String>())
        val remain = AtomicInteger(srcs.size)

        fun finish() {
            val merged = collected.toList().distinctBy { it.link.ifBlank { it.title } }
                .sortedByDescending { it.date }
            val note = if (notes.isEmpty()) "未获取到内容" else notes.joinToString(" ｜ ")
            val targets = merged.filter { it.link.startsWith("http") }.take(8)
            if (targets.isEmpty()) {
                main.post { onDone(merged, note) }
                return
            }
            val left = AtomicInteger(targets.size)
            val enriched = Collections.synchronizedMap(
                mutableMapOf<String, Pair<List<String>, List<String>>>()
            )
            targets.forEach { e ->
                FullText.fetch(e.link) { b ->
                    if (b.ok && b.paragraphs.isNotEmpty()) {
                        enriched[e.link] = Pair(b.paragraphs, b.images)
                    }
                    if (left.decrementAndGet() == 0) {
                        val final = merged.map { m ->
                            val u = enriched[m.link]
                            if (u == null) m
                            else m.copy(
                                paragraphs = u.first,
                                imageUrl = m.imageUrl.ifBlank { u.second.firstOrNull().orEmpty() }
                            )
                        }
                        main.post { onDone(final, note) }
                    }
                }
            }
        }

        srcs.forEach { s ->
            if (s.url.isBlank()) {
                notes.add("${s.name}：${s.note}")
                if (remain.decrementAndGet() == 0) finish()
            } else {
                val req = Request.Builder().url(s.url)
                    .header("User-Agent", Intranet.UA)
                    .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                    .build()
                client.newCall(req).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        notes.add("${s.name}：连不上")
                        if (remain.decrementAndGet() == 0) finish()
                    }
                    override fun onResponse(call: Call, response: Response) {
                        response.use { r ->
                            if (!r.isSuccessful) {
                                notes.add("${s.name}：HTTP ${r.code}")
                            } else {
                                val html = r.body?.string().orEmpty().take(1_500_000)
                                val list = parseList(html, s.url, s.name)
                                collected.addAll(list)
                                notes.add("${s.name}：${list.size} 条")
                            }
                        }
                        if (remain.decrementAndGet() == 0) finish()
                    }
                })
            }
        }
    }

    /** 宽容抽列表：拿 <a href> 里像标题的文字，别把导航词当新闻。 */
    fun parseList(html: String, baseUrl: String, sourceName: String): List<HubEntry> {
        if (html.isBlank()) return emptyList()
        val clean = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")
        val out = ArrayList<HubEntry>()
        val re = Regex(
            """(?is)<a[^>]+href\s*=\s*["']([^"'#]+)["'][^>]*>(.*?)</a>"""
        )
        val skip = listOf("首页", "登录", "注册", "更多", "下一页", "上一页", "关于", "分类",
            "标签", "搜索", "返回", "评论", "归档", "友情链接", "RSS", "后台", "管理", "©",
            "登录 / 注册", "站点地图")
        for (m in re.findAll(clean)) {
            val href = m.groupValues[1].trim()
            var title = FullText.plain(m.groupValues[2])
            // <a> 里常把发布日期一起吞进来，从标题尾部切掉
            title = title.replace(
                Regex("""\s*\d{4}[-/年]\d{1,2}[-/月]\d{1,2}[日]?\s*(?:\d{1,2}:\d{2}(?::\d{2})?)?\s*$"""),
                ""
            ).trim()
            if (title.length < 8 || title.length > 90) continue
            // "# Halo (0)" 这类是标签归档，不是新闻条目
            if (title.startsWith("#") || Regex("""^#\s*.+\(\d+\)$""").matches(title)) continue
            if (skip.any { title == it || title.startsWith(it + " ") }) continue
            val link = FullText.absUrl(href, baseUrl)
            if (link.isBlank()) continue
            val date = Regex("""\d{4}[-/年]\d{1,2}[-/月]\d{1,2}""")
                .find(title + " " + href + " " + m.groupValues[2])?.value
                ?.replace('年', '-')?.replace('月', '-')?.replace('/', '-').orEmpty()
            val image = Regex("""(?is)<img[^>]+?(?:data-original|data-src|src)\s*=\s*["']([^"']+)["']""")
                .find(m.groupValues[2])?.groupValues?.get(1).orEmpty()
            out.add(HubEntry(
                id = link,
                title = title,
                date = date,
                link = link,
                paragraphs = emptyList(),
                sourceName = sourceName,
                imageUrl = FullText.absUrl(image, baseUrl)
            ))
            if (out.size >= 8) break
        }
        return out.distinctBy { it.link }
    }
}
