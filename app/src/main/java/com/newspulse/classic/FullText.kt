package com.newspulse.classic

import android.os.Handler
import android.os.Looper
import android.text.Html
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 详情页全文抓取。
 *
 * 之前只接了 RSS 的 description 摘要，所以详情页常只有开头一小段。
 * 现在：RSS 当索引（标题/时间/链接），点进详情后再按链接抓一次详情页，
 * 把完整段落 + 配图灌进 paragraphs。中新网 / 新华网详情页实测能拿到多段完整正文。
 *
 * 宽容策略：不写死任何站点的选择器 —— 先试常见正文容器，抓不到就退「按 <p> 顺序全收」，
 * 再不行返回 ok=false，由调用方保留摘要并提示查看原文。不编造内容。
 */
object FullText {

    data class Body(
        val paragraphs: List<String>,
        val images: List<String>,
        val ok: Boolean
    )

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .build()

    fun fetch(url: String, onDone: (Body) -> Unit) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            main.post { onDone(Body(emptyList(), emptyList(), false)) }
            return
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", NewsSources.UA)
            .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
            .build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(Body(emptyList(), emptyList(), false)) }
            }
            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        main.post { onDone(Body(emptyList(), emptyList(), false)) }
                        return
                    }
                    val html = r.body?.string().orEmpty().take(1_500_000)
                    val body = parse(html, url)
                    main.post { onDone(body) }
                }
            }
        })
    }

    /** 宽容解析：正文段落 + 配图。 */
    fun parse(html: String, baseUrl: String): Body {
        if (html.isBlank()) return Body(emptyList(), emptyList(), false)
        val clean = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")
            .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")

        // 先试常见正文容器；命中就用容器内 HTML，没命中就整页
        val containers = listOf(
            Regex("""(?is)<(?:div|article|section)[^>]+(?:id|class)\s*=\s*["'][^"']*(?:content|article|detail|zoom|paragraph|post-body|entry-content|news_txt|text_con)[^"']*["'][^>]*>(.*?)</(?:div|article|section)>"""),
            Regex("""(?is)<article[^>]*>(.*?)</article>""")
        )
        var scope = clean
        for (re in containers) {
            val m = re.find(clean)
            if (m != null && m.groupValues[1].length > 200) {
                scope = m.groupValues[1]
                break
            }
        }

        val paragraphs = Regex("""(?is)<p[^>]*>(.*?)</p>""")
            .findAll(scope)
            .map { plain(it.groupValues[1]) }
            .filter { p -> p.length >= 12 && !isFooter(p) }
            .distinct()
            .toList()

        // 段落太少时，按块级标签边界切大段文本。
        // 注意：plain() 会把 \s+ 压成空格，换行会消失，所以不能靠换行切 ——
        // 先把 </p> / <br> / </div> / </li> / </hN> 换成哨兵，plain 之后再切。
        val finalParagraphs = if (paragraphs.size >= 2) {
            paragraphs
        } else {
            val marked = Regex(
                """(?is)</?\s*(?:p|div|br|li|h[1-6]|section|blockquote|tr)[^>]*>"""
            ).replace(scope, " NPBRK ")
            val fallbackText = plain(marked)
                .split("NPBRK")
                .map { it.trim() }
                .filter { it.length >= 24 && !isFooter(it) }
                .distinct()
                .take(30)
            if (fallbackText.size > paragraphs.size) fallbackText else paragraphs
        }

        val images = Regex(
            """<img[^>]+?(?:data-original|data-src|src)\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).findAll(scope)
            .map { absUrl(it.groupValues[1], baseUrl) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(6)
            .toList()

        // 放宽成功判定：拿到一段有价值正文也算全文（短公告本来就只有一段），
        // 不再强制 ≥2 段，否则详情页老是退成「暂无正文」。
        val chars = finalParagraphs.sumOf { it.length }
        return Body(finalParagraphs, images, finalParagraphs.isNotEmpty() && chars >= 40)
    }

    /** 页脚 / 版权 / 客服 / 备案这类噪声，不进正文。 */
    private fun isFooter(p: String): Boolean {
        val t = p.trim()
        if (t.length < 12) return true
        val heads = listOf("图片来源", "新闻来源", "来源：", "来源:", "责任编辑", "编辑：", "编辑:",
            "扫一扫", "点击查看", "相关新闻", "友情链接", "上一篇", "下一篇", "分享到",
            "©", "Copyright", "All Rights Reserved", "版权所有", "此网站由", "验证授权码",
            "用户协议", "用户条例", "客服：", "客服:", "邮箱：", "邮箱:", "联系电话",
            "办公A栋", "备案号", "ICP备", "Powered by")
        if (heads.any { t.startsWith(it) }) return true
        if (t.contains("@qq.com") || t.contains("@gmail.com")) return true
        if (Regex("""^0\d{2,3}-\d{6,8}""").containsMatchIn(t)) return true
        if (t.startsWith("©") || t.contains("All Rights Reserved")) return true
        return false
    }

    /** 允许 http/https（内网源是明文），相对路径按 base 补全。只用于白名单域名。 */
    fun absUrl(raw: String, base: String): String {
        val u = raw.trim().replace("&amp;", "&")
        return when {
            u.startsWith("https://") || u.startsWith("http://") -> u
            u.startsWith("//") -> "http:$u"
            u.startsWith("/") -> {
                val host = Regex("""https?://[^/]+""").find(base)?.value
                if (host.isNullOrBlank()) "" else host + u
            }
            else -> ""
        }
    }

    @Suppress("DEPRECATION")
    fun plain(raw: String): String {
        val s0 = try {
            Html.fromHtml(raw).toString()
        } catch (_: Exception) {
            raw.replace(Regex("<[^>]*>"), " ")
        }
        // Html.fromHtml 会把部分图片/实体转成 OBJ 控制字符（标题里那串乱码就是它）
        return s0
            .replace(Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\uFFFC\uFFFD]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
