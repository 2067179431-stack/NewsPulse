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
        // v22：容器关键词扩到国内站常见的 articleBody / TRS_Editor / 微信 js_content 等，
        // 并补一条 id 精确匹配，避免整页噪声被当成正文。
        val containers = listOf(
            Regex(
                """(?is)<(?:div|article|section)[^>]+(?:id|class)\s*=\s*["'][^"']*(?:content|article|detail|zoom|paragraph|post-body|entry-content|news_txt|text_con|articleBody|contentText|TRS_Editor|article-content|detail-content|news-content|post_text|main-body|rich_media_content|js_content)[^"']*["'][^>]*>(.*?)</(?:div|article|section)>""",
                RegexOption.IGNORE_CASE
            ),
            Regex("""(?is)<article[^>]*>(.*?)</article>"""),
            Regex(
                """(?is)<(?:div|section)[^>]+id\s*=\s*["'](?:content|main|article|artibody)["'][^>]*>(.*?)</(?:div|section)>""",
                RegexOption.IGNORE_CASE
            )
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

        // v22 兜底 ①：不少新闻站把正文只放在 LD+JSON 的 articleBody 里，
        // 页面上没有 <p>，旧版就抓不到。这里解出来按空行切段。
        val ld = Regex("""(?is)"articleBody"\s*:\s*"((?:\\.|[^"\\])*)""")
            .find(clean)?.groupValues?.get(1).orEmpty()
        val ldParagraphs = if (ld.isBlank()) emptyList() else ld
            .replace(Regex("""\\n\\n|\\n|\n{2,}"""), " NPBRK ")
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .split("NPBRK")
            .map { plain(it) }
            .filter { it.length >= 12 && !isFooter(it) }
            .distinct()
            .take(30)

        // v22 兜底 ②：连 JSON-LD 都没有时，用 og:description / description 顶一段，
        // 详情页至少是可读内容而不是空卡片；仍不冒充全文。
        val metaParagraphs = if (finalParagraphs.isEmpty() && ldParagraphs.isEmpty()) {
            val m = Regex(
                """(?is)<meta[^>]+(?:name|property)\s*=\s*["'](?:description|og:description)["'][^>]+content\s*=\s*["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            ).find(clean)?.groupValues?.get(1).orEmpty()
            val t = plain(m)
            if (t.length >= 40) listOf(t) else emptyList()
        } else emptyList()

        val resultParagraphs = when {
            finalParagraphs.isNotEmpty() -> finalParagraphs
            ldParagraphs.isNotEmpty() -> ldParagraphs
            else -> metaParagraphs
        }
        // 放宽成功判定：拿到一段有价值正文也算全文（短公告本来就只有一段），
        // 不再强制 ≥2 段，否则详情页老是退成「暂无正文」。
        val chars = resultParagraphs.sumOf { it.length }
        return Body(resultParagraphs, images, resultParagraphs.isNotEmpty() && chars >= 40)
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

    /**
     * v22：链接补全重做。
     * 旧版对「article.php?id=7」这类相对路径直接返回空，HubSources 抽到的详情链接
     * 一大半被丢掉，于是列表只剩标题、正文永远抓不到。现在：
     *  - 绝对 http/https 原样保留（内网源是明文，白名单在 network_security_config.xml）；
     *  - // 开头按 base 的协议补；
     *  - / 开头按 host 补；
     *  - 其余按 base 所在目录补成完整 URL。
     */
    fun absUrl(raw: String, base: String): String {
        val u = raw.trim().replace("&amp;", "&")
        if (u.isBlank()) return ""
        if (u.startsWith("data:", true) || u.startsWith("javascript:", true)) return ""
        val scheme = Regex("""^(https?)://""", RegexOption.IGNORE_CASE)
            .find(base)?.groupValues?.get(1) ?: "http"
        return when {
            u.startsWith("https://") || u.startsWith("http://") -> u
            u.startsWith("//") -> "$scheme:$u"
            u.startsWith("?") || u.startsWith("#") -> ""
            u.startsWith("/") -> {
                val host = Regex("""https?://[^/]+""").find(base)?.value
                if (host.isNullOrBlank()) "" else host + u
            }
            else -> {
                val m = Regex("""(https?://[^/]+)(/[^?#]*)?""").find(base) ?: return ""
                val origin = m.groupValues[1]
                val path = m.groupValues[2]
                val dir = if (path.isBlank()) "/" else path.substringBeforeLast('/', "/") + "/"
                origin + dir + u
            }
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
