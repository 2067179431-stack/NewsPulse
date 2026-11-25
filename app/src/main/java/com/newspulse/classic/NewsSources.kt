package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.Xml
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 统一内容模型与数据源。
 *
 * 合规边界：
 *  - 只请求公开 https RSS/Atom 或公开网页，带可识别 UA
 *  - 不绕过登录/付费墙/访问控制，不做 UA 伪装、不挂代理穿 WAF
 *  - 抓取失败一律回退内置内容，不编造真实新闻
 *  - 演示占位条目标注「拾闻演示源」，与真实抓取内容区分
 *
 * 实测可用源：
 *  - 国内  中新网即时新闻 https://www.chinanews.com.cn/rss/scroll-news.xml
 *  - 国际  CGTN World    https://www.cgtn.com/subscribe/rss/section/world.xml
 *  - 虚拟  富士开发平台 / 静听年华（内网 + DDNS 选路），见 HubSources
 */
data class Entry(
    val id: String,
    val title: String,
    val summary: String = "",
    val source: String = "",
    val date: String = "",
    val link: String = "",
    val imageUrl: String = "",
    val paragraphs: List<String> = emptyList()
) {
    fun put(b: Bundle, prefix: String = "") {
        b.putString(prefix + "id", id)
        b.putString(prefix + "title", title)
        b.putString(prefix + "summary", summary)
        b.putString(prefix + "source", source)
        b.putString(prefix + "date", date)
        b.putString(prefix + "link", link)
        b.putString(prefix + "imageUrl", imageUrl)
        b.putString(prefix + "paragraphs", paragraphs.joinToString("\u0001"))
    }

    companion object {
        fun get(b: Bundle?, prefix: String = ""): Entry? {
            b ?: return null
            val title = b.getString(prefix + "title") ?: return null
            val ps = b.getString(prefix + "paragraphs").orEmpty()
            return Entry(
                id = b.getString(prefix + "id").orEmpty(),
                title = title,
                summary = b.getString(prefix + "summary").orEmpty(),
                source = b.getString(prefix + "source").orEmpty(),
                date = b.getString(prefix + "date").orEmpty(),
                link = b.getString(prefix + "link").orEmpty(),
                imageUrl = b.getString(prefix + "imageUrl").orEmpty(),
                paragraphs = if (ps.isEmpty()) emptyList() else ps.split("\u0001")
            )
        }

        fun putInto(intent: Intent, e: Entry) {
            val b = Bundle()
            e.put(b)
            intent.putExtras(b)
        }
    }
}

object NewsSources {

    const val DOMESTIC_URL = "https://www.chinanews.com.cn/rss/scroll-news.xml"
    const val WORLD_URL = "https://www.cgtn.com/subscribe/rss/section/world.xml"
    const val UA = "NewsPulseClassic/2.0 (Android RSS reader; contact: you@example.com)"

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(16, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    // ---------- 抓取 ----------

    fun domestic(onDone: (List<Entry>, String) -> Unit) =
        fetch("国内新闻 · 中新网", DOMESTIC_URL, fallbackDemo("国内"), onDone)

    fun world(onDone: (List<Entry>, String) -> Unit) =
        fetch("国外新闻 · CGTN", WORLD_URL, fallbackDemo("国际"), onDone)

    /** 虚拟栏（v17）：富士开发平台 + 静听年华（内网/DDNS 选路），两源合并、每条标来源。 */
    fun virtual(context: Context, onDone: (List<Entry>, String) -> Unit) {
        HubSources.refresh(context) { hubs, note ->
            val list = hubs.map { a ->
                Entry(
                    id = "hub:${a.link}",
                    title = a.title,
                    summary = a.summary(),
                    source = a.sourceName,
                    date = a.date,
                    link = a.link,
                    imageUrl = a.imageUrl,
                    paragraphs = a.paragraphs
                )
            }
            // 两个源都连不上 / 没抽到条目时不白屏：给一条明确说明，不编造新闻
            if (list.isEmpty()) {
                onDone(listOf(Entry(
                    id = "hub:empty",
                    title = "虚拟栏暂时没有内容",
                    summary = note,
                    source = "拾闻",
                    date = "",
                    paragraphs = listOf(note, "连上内网或配置 DDNS 端口映射后再下拉刷新。")
                )), note)
            } else {
                BodyCache.prefetch(list)
                onDone(list, note)
            }
        }
    }

    private fun fetch(
        label: String, url: String, fallback: List<Entry>,
        onDone: (List<Entry>, String) -> Unit
    ) {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Accept", "application/rss+xml, application/xml, text/xml, */*;q=0.8")
            .build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(fallback, "网络不可达 · 已回退本地内容") }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        main.post { onDone(fallback, "${r.code} · 已回退本地内容") }
                        return
                    }
                    val xml = r.body?.string().orEmpty().take(1_000_000)
                    val parsed = parseRss(xml, label)
                    if (parsed.isEmpty()) {
                        main.post { onDone(fallback, "源格式未识别 · 已回退本地内容") }
                    } else {
                        // v22：首页渲染的同时后台预取前几条正文，点进详情不必再等一次抓取
                        BodyCache.prefetch(parsed)
                        main.post { onDone(parsed, "${r.code} · 实时抓取 ${parsed.size} 条") }
                    }
                }
            }
        })
    }

    /** 宽容解析 RSS 2.0 / Atom：标题、链接、时间、摘要、可选配图。 */
    fun parseRss(xml: String, source: String): List<Entry> {
        val out = mutableListOf<Entry>()
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            var event = p.eventType
            var inItem = false
            var title = ""
            var link = ""
            var date = ""
            var desc = ""
            var image = ""
            var tag = ""
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    tag = p.name ?: ""
                    when {
                        tag.equals("item", true) || tag.equals("entry", true) -> {
                            inItem = true
                            title = ""; link = ""; date = ""; desc = ""; image = ""
                        }
                        inItem && (tag.equals("media:content", true) ||
                            tag.equals("media:thumbnail", true) ||
                            tag.equals("enclosure", true) ||
                            tag.equals("image", true)) -> {
                            val u = p.getAttributeValue(null, "url").orEmpty()
                                .ifBlank { p.getAttributeValue(null, "src").orEmpty() }
                            if (image.isBlank() && u.isNotBlank()) image = absUrl(u, link)
                        }
                        inItem && tag.equals("link", true) -> {
                            val href = p.getAttributeValue(null, "href").orEmpty()
                            if (href.isNotBlank()) link = href
                        }
                    }
                } else if (event == XmlPullParser.TEXT && inItem) {
                    val t = p.text.orEmpty()
                    when {
                        tag.equals("title", true) -> title += t
                        tag.equals("link", true) && link.isBlank() -> link += t
                        tag.equals("pubDate", true) || tag.equals("published", true) ||
                            tag.equals("updated", true) -> date += t
                        tag.equals("description", true) || tag.equals("summary", true) ||
                            tag.equals("content", true) ||
                            tag.equals("content:encoded", true) -> desc += t
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    val end = p.name ?: ""
                    if (end.equals("item", true) || end.equals("entry", true)) {
                        if (title.isNotBlank()) {
                            // media 标签没给图时，从 description / content:encoded 里抽第一张
                            val finalImage = image.ifBlank { firstImage(desc, link) }
                            val cleanDesc = plain(desc).trim()
                            // v22：content:encoded / description 里常自带完整 HTML 正文，
                            // 旧版一律压成一段摘要，详情页就以为「没正文」而重新抓一次，
                            // 站点一拒绝就只剩一句话。这里先把内嵌正文拆成段落。
                            val inline = if (desc.contains("<p", true) || desc.contains("<br", true)) {
                                FullText.parse(desc, link).paragraphs
                            } else emptyList()
                            val paragraphs = when {
                                inline.size >= 2 -> inline
                                cleanDesc.isBlank() -> emptyList()
                                else -> listOf(cleanDesc)
                            }
                            out.add(
                                Entry(
                                    id = link.ifBlank { "$source:$title" },
                                    title = plain(title).trim(),
                                    summary = cleanDesc.take(300),
                                    source = source,
                                    date = formatDate(date.trim()),
                                    link = link.trim(),
                                    imageUrl = finalImage,
                                    paragraphs = paragraphs
                                )
                            )
                        }
                        inItem = false
                    }
                    tag = ""
                }
                event = p.next()
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out.distinctBy { it.id }
    }

    /**
     * v22：统一走 FullText.absUrl。
     * 旧版只认 https，且相对路径一律丢弃 —— 内网 http 源与站点相对图片地址全被扔掉。
     * 现在支持 http / https / // / 绝对路径 / 相对路径，明文仍受 NSC 白名单约束。
     */
    fun absUrl(raw: String, base: String = ""): String = FullText.absUrl(raw, base)

    /** 从 HTML 描述里抽第一张可用图片地址。 */
    fun firstImage(html: String, base: String = ""): String {
        val re = Regex("""<img[^>]+?(?:data-original|data-src|src)\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE)
        for (m in re.findAll(html)) {
            val u = absUrl(m.groupValues[1], base)
            if (u.isNotBlank()) return u
        }
        // 有些源把图片放在 <a href> 或直接给图片 URL 文本（内网源是 http）
        val direct = Regex("""https?://[^\s"'<>]+\.(?:jpg|jpeg|png|webp)""",
            RegexOption.IGNORE_CASE).find(html)?.value
        return direct?.let { absUrl(it, base) }.orEmpty()
    }

    private fun formatDate(raw: String): String {
        if (raw.isBlank()) return ""
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss z",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pat in patterns) {
            try {
                val d = SimpleDateFormat(pat, Locale.US).parse(raw)
                if (d != null) return SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(d)
            } catch (_: Exception) { }
        }
        val m = Regex("""\d{4}-\d{2}-\d{2}""").find(raw)
        return m?.value ?: raw.take(10)
    }

    @Suppress("DEPRECATION")
    private fun plain(s: String): String = try {
        Html.fromHtml(s).toString().replace(Regex("\\s+"), " ")
    } catch (_: Exception) {
        s.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ")
    }

    // ---------- 占位内容（明确标注为演示，不冒充真实新闻） ----------

    private fun fallbackDemo(kind: String): List<Entry> =
        DemoData.news().take(5).mapIndexed { i, n ->
            Entry(
                id = "demo:$kind:$i",
                title = n.title,
                summary = n.summary,
                source = "拾闻演示源 · 待联网刷新",
                date = "—",
                link = "",
                paragraphs = listOf(n.summary, "联网后点「刷新」即可获取该栏目的公开 RSS 内容。")
            )
        }

    /** 没有真实内容时的占位行，不编造新闻。 */
    fun placeholder(): Entry = Entry(
        id = "placeholder",
        title = "暂无更多内容",
        summary = "该栏目目前只有以上条目，联网刷新后会自动补充。",
        source = "拾闻",
        date = ""
    )

    // ---------- 其它栏目（离线优先，等真实源接入） ----------

    fun live(): List<Entry> = listOf(
        Entry("live:1", "拾闻直播间", "直播能力已预留，接入推流地址后启用", "拾闻演示源", "—"),
        Entry("live:2", "图文直播 · 架空城市频道", "与「虚拟」栏共用 演示源 源", "拾闻演示源", "—"),
        Entry("live:3", "新闻直播 · 待接入", "在线服务预留位", "拾闻演示源", "—")
    )

    fun tip(): List<Entry> = listOf(
        Entry("tip:1", "爆料入口已预留", "本地草稿可离线保存，联网后提交", "拾闻演示源", "—"),
        Entry("tip:2", "我的草稿", "暂无草稿", "拾闻演示源", "—"),
        Entry("tip:3", "提交规范", "不收集手机号、位置与通讯录", "拾闻演示源", "—")
    )

    fun history(): List<Entry> = (1..9).map { i ->
        Entry(
            id = "video:$i",
            title = "历史节目 · 第 $i 期",
            summary = "视频源预留位，接入公开节目单后替换",
            source = "拾闻演示源",
            date = "—"
        )
    }
}
