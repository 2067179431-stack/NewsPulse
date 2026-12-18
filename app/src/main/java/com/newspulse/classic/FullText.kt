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
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * 详情页正文抓取（v4.0 重做）。
 *
 * 旧版用非贪婪正则截「正文容器」，遇到嵌套 div 会在第一个 </div> 就截断，
 * 结果要么只剩一段摘要、要么把整页导航都抓进来 —— 这就是「未能抓取正文」的根因；
 * 另外不少中文站点用 GBK/GB2312，旧版按 UTF-8 解码会整段乱码。
 *
 * 4.0 改为：
 *  1) 按 HTTP 头 / meta charset 正确解码（GBK、GB18030、Big5、UTF-8）；
 *  2) 轻量 DOM 解析建树，去掉脚本、样式、导航、页脚、侧栏、评论等噪声节点；
 *  3) 给每个候选容器按「有效段落总字数」打分，取分数最高且层级最深的节点，
 *     不再依赖任何站点写死的 class 正则（嵌套多深都不会被截断）；
 *  4) 没有 <p> 的站点改按 <br>/块级边界切段；再兜底 JSON-LD articleBody、meta 描述；
 *  5) 失败返回明确 note，由详情页提示原因与重试，不编造正文。
 */
object FullText {

    data class Body(
        val paragraphs: List<String>,
        val images: List<String>,
        val ok: Boolean,
        val note: String = ""
    )

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    fun fetch(url: String, onDone: (Body) -> Unit) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            main.post { onDone(Body(emptyList(), emptyList(), false, "该条目没有可抓取的网页链接")) }
            return
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", NewsSources.UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .build()
        client.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onDone(Body(emptyList(), emptyList(), false, "网络请求失败：${e.javaClass.simpleName}")) }
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        main.post { onDone(Body(emptyList(), emptyList(), false, "网页返回 HTTP ${r.code}")) }
                        return
                    }
                    try {
                        val bytes = r.body?.bytes() ?: ByteArray(0)
                        if (bytes.isEmpty()) {
                            main.post { onDone(Body(emptyList(), emptyList(), false, "网页内容为空")) }
                            return
                        }
                        val html = decode(bytes, r.header("Content-Type")).take(2_000_000)
                        val body = parse(html, url)
                        main.post { onDone(body) }
                    } catch (e: Exception) {
                        main.post { onDone(Body(emptyList(), emptyList(), false, "正文解析失败：${e.javaClass.simpleName}")) }
                    }
                }
            }
        })
    }

    /** 正确识别中文站编码：HTTP 头优先，其次 BOM / meta charset，GB2312 统一按 GBK 解。 */
    private fun decode(bytes: ByteArray, contentType: String?): String {
        var cs: Charset? = null
        fun pick(name: String): Charset? = try {
            when (name.lowercase()) {
                "gb2312", "gbk", "x-gbk" -> Charset.forName("GBK")
                "gb18030" -> Charset.forName("GB18030")
                "big5", "big5-hkscs" -> Charset.forName("Big5")
                else -> Charset.forName(name)
            }
        } catch (_: Exception) { null }

        Regex("""charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)
            .find(contentType.orEmpty())?.groupValues?.get(1)?.let { cs = pick(it) }
        if (cs == null) {
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                cs = Charsets.UTF_8
            } else {
                val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
                Regex("""<meta[^>]+charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)
                    .find(head)?.groupValues?.get(1)?.let { cs = pick(it) }
            }
        }
        val csFinal = cs ?: Charsets.UTF_8
        val s = String(bytes, csFinal)
        // 解出大量替换符说明猜错编码：回退 GB18030 再试一次
        if (cs == null && s.count { it == '\uFFFD' } > 8) {
            val gb = String(bytes, Charset.forName("GB18030"))
            if (gb.count { it == '\uFFFD' } < s.count { it == '\uFFFD' }) return gb
        }
        return s
    }

    // ---------------- 轻量 DOM ----------------

    private class Node(val tag: String, val attrs: Map<String, String>, val parent: Node?) {
        val kids = ArrayList<Node>()
        val texts = ArrayList<String>()
    }

    private val VOID = setOf("br", "img", "meta", "link", "input", "hr", "source", "area", "base", "col", "embed", "param", "track", "wbr")
    private val SKIP_TAG = setOf("script", "style", "noscript", "template", "svg", "canvas", "iframe", "nav", "footer", "aside", "form", "button", "select", "textarea")
    private val BLOCK = setOf("div", "section", "article", "main", "td", "body", "li", "blockquote", "dd")
    private val NOISE_ATTR = Regex("""(?:^|[\s_-])(?:nav|menu|footer|foot|sidebar|side|related|recommend|comment|share|copyright|breadcrumb|advert|ads?|banner|toolbar|pagination|pager|login|subscribe)(?:$|[\s_-])""", RegexOption.IGNORE_CASE)

    private fun attrMap(raw: String): Map<String, String> {
        val out = HashMap<String, String>()
        val re = Regex("""([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
        re.findAll(raw).forEach { m ->
            val v = m.groupValues[2].ifEmpty { m.groupValues[3].ifEmpty { m.groupValues[4] } }
            out[m.groupValues[1].lowercase()] = v
        }
        return out
    }

    private fun buildDom(html: String): Node {
        val root = Node("#root", emptyMap(), null)
        var cur = root
        var i = 0
        val n = html.length
        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                cur.texts.add(decodeEntities(html.substring(i)))
                break
            }
            if (lt > i) cur.texts.add(decodeEntities(html.substring(i, lt)))
            if (html.startsWith("<!--", lt)) {
                val end = html.indexOf("-->", lt + 4)
                i = if (end < 0) n else end + 3
                continue
            }
            val gt = html.indexOf('>', lt + 1)
            if (gt < 0) break
            val raw = html.substring(lt + 1, gt).trim()
            i = gt + 1
            if (raw.isEmpty() || raw.startsWith("!") || raw.startsWith("?")) continue
            val closing = raw.startsWith("/")
            val name = raw.trimStart('/').trimStart().takeWhile { it.isLetterOrDigit() || it == ':' || it == '-' }.lowercase()
            if (name.isEmpty()) continue
            if (closing) {
                var p: Node? = cur
                while (p != null && p !== root && p.tag != name) p = p.parent
                if (p != null && p !== root) cur = p.parent ?: root
                continue
            }
            val selfClose = raw.endsWith("/") || name in VOID
            if (!selfClose && name in SKIP_TAG) {
                // 脚本 / 样式 / 导航 / 页脚整棵子树直接跳过，不进入 DOM
                val m = Regex("(?i)</" + Regex.escape(name) + "\\s*>").find(html, i)
                i = if (m == null) n else m.range.last + 1
                continue
            }
            val attrs = attrMap(raw.substring(name.length))
            val node = Node(name, attrs, cur)
            cur.kids.add(node)
            if (!selfClose) cur = node
        }
        return root
    }

    private fun decodeEntities(s: String): String {
        if (!s.contains('&')) return s
        return try {
            @Suppress("DEPRECATION")
            Html.fromHtml(s).toString()
        } catch (_: Exception) {
            s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
        }
    }

    private fun rawText(n: Node): String {
        val sb = StringBuilder()
        fun walk(x: Node) {
            x.texts.forEach { sb.append(it) }
            for (k in x.kids) {
                if (k.tag == "br") sb.append('\n')
                else if (k.tag == "img") { /* 图片不算文字 */ }
                else walk(k)
            }
        }
        walk(n)
        return sb.toString()
    }

    private fun isNoise(n: Node): Boolean {
        if (n.tag in SKIP_TAG) return true
        val idc = (n.attrs["id"].orEmpty() + " " + n.attrs["class"].orEmpty())
        if (idc.isNotBlank() && NOISE_ATTR.containsMatchIn(idc)) {
            // 正文容器常带 content / article 字样，避免误杀
            val low = idc.lowercase()
            if (!low.contains("content") && !low.contains("article") && !low.contains("main")) return true
        }
        return false
    }

    private class Candidate(val node: Node, val paras: List<String>, val score: Int, val depth: Int)

    private fun collectParagraphs(n: Node, out: MutableList<String>) {
        if (isNoise(n)) return
        if (n.tag == "p") {
            val t = cleanText(rawText(n))
            if (t.length >= 10 && !isFooter(t)) out.add(t)
            // p 内一般不再嵌套 p；但个别站会嵌，继续走也无妨
        }
        for (k in n.kids) collectParagraphs(k, out)
    }

    private fun collectImages(n: Node, out: MutableList<String>, base: String) {
        if (isNoise(n)) return
        if (n.tag == "img") {
            val w = n.attrs["width"]?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            val h = n.attrs["height"]?.filter { it.isDigit() }?.toIntOrNull() ?: 0
            if (w in 1..60 || h in 1..60) return
            val raw = n.attrs["data-original"] ?: n.attrs["data-src"] ?: n.attrs["src"] ?: ""
            val u = absUrl(raw, base)
            if (u.isNotBlank() && !Regex("""(?:logo|icon|qr|qrcode|avatar|pixel|spacer|blank)\.(?:png|gif|jpg|svg)""", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
                out.add(u)
            }
        }
        for (k in n.kids) collectImages(k, out, base)
    }

    private fun scanCandidates(n: Node, depth: Int, list: MutableList<Candidate>) {
        if (isNoise(n)) return
        if (n.tag in BLOCK || n.tag == "article") {
            val ps = ArrayList<String>()
            collectParagraphs(n, ps)
            // 同一段落去重
            val distinct = ps.distinct()
            val score = distinct.sumOf { it.length }
            if (score >= 80 && distinct.size >= 1) {
                list.add(Candidate(n, distinct, score, depth))
            }
        }
        for (k in n.kids) scanCandidates(k, depth + 1, list)
    }

    /** 无 <p> 站点：按块级/换行边界切段。 */
    private fun blockParagraphs(n: Node, out: MutableList<String>) {
        if (isNoise(n)) return
        var hasBlockChild = false
        for (k in n.kids) {
            if (k.tag in BLOCK || k.tag == "p" || k.tag in listOf("h1", "h2", "h3", "h4", "ul", "ol", "table")) {
                hasBlockChild = true
                break
            }
        }
        if (!hasBlockChild) {
            val t = rawText(n)
            t.split('\n').forEach { line ->
                val c = cleanText(line)
                if (c.length >= 24 && !isFooter(c)) out.add(c)
            }
            return
        }
        for (k in n.kids) {
            if (k.tag == "p") {
                val t = cleanText(rawText(k))
                if (t.length >= 12 && !isFooter(t)) out.add(t)
            } else if (k.tag in BLOCK || k.tag in listOf("li", "blockquote", "td")) {
                blockParagraphs(k, out)
            }
        }
    }

    private fun cleanText(s: String): String = s
        .replace('\u00A0', ' ')
        .replace('\u3000', ' ')
        .replace(Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\uFFFC\uFFFD]"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** 宽容解析：正文段落 + 配图。 */
    fun parse(html: String, baseUrl: String): Body {
        if (html.isBlank()) return Body(emptyList(), emptyList(), false, "网页内容为空")
        val dom = buildDom(html)

        val candidates = ArrayList<Candidate>()
        scanCandidates(dom, 0, candidates)
        var best: Candidate? = null
        if (candidates.isNotEmpty()) {
            val maxScore = candidates.maxOf { it.score }
            val top = candidates.filter { it.score >= (maxScore * 0.82).toInt() }
            // 分数接近时取层级最深（最贴近正文）的容器
            best = top.maxWithOrNull(compareBy<Candidate> { it.depth }.thenBy { it.paras.size })
        }

        var paragraphs = best?.paras?.toMutableList() ?: ArrayList()
        var scope: Node? = best?.node

        // 兜底 1：全局 <p>
        if (paragraphs.sumOf { it.length } < 80) {
            val all = ArrayList<String>()
            collectParagraphs(dom, all)
            val d = all.distinct().filter { it.length >= 14 && !isFooter(it) }
            if (d.sumOf { it.length } > paragraphs.sumOf { it.length }) {
                paragraphs = d.toMutableList()
                scope = dom
            }
        }
        // 兜底 2：按 <br>/块切段
        if (paragraphs.sumOf { it.length } < 80) {
            val blocks = ArrayList<String>()
            blockParagraphs(scope ?: dom, blocks)
            val d = blocks.distinct()
            if (d.sumOf { it.length } > paragraphs.sumOf { it.length }) paragraphs = d.toMutableList()
        }
        // 兜底 3：JSON-LD articleBody
        if (paragraphs.sumOf { it.length } < 80) {
            val ld = Regex("""(?is)"articleBody"\s*:\s*"((?:\\.|[^"\\])*)""")
                .find(html)?.groupValues?.get(1).orEmpty()
            if (ld.isNotBlank()) {
                val ldParas = ld.replace("\\n", "\n").replace("\\\"", "\"").replace("\\/", "/")
                    .split('\n').map { cleanText(it) }
                    .filter { it.length >= 12 && !isFooter(it) }.distinct()
                if (ldParas.sumOf { it.length } > paragraphs.sumOf { it.length }) paragraphs = ldParas.toMutableList()
            }
        }
        // 兜底 4：og:description / description，至少可读（标注为非全文）
        var fromMeta = false
        if (paragraphs.sumOf { it.length } < 40) {
            val m = Regex(
                """(?is)<meta[^>]+(?:name|property)\s*=\s*["'](?:og:description|description)["'][^>]+content\s*=\s*["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            ).find(html)?.groupValues?.get(1).orEmpty()
                .ifBlank {
                    Regex("""(?is)<meta[^>]+content\s*=\s*["']([^"']+)["'][^>]+(?:name|property)\s*=\s*["'](?:og:description|description)["']""",
                        RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1).orEmpty()
                }
            val t = cleanText(plain(m))
            if (t.length >= 40) {
                paragraphs = arrayListOf(t)
                fromMeta = true
                if (scope == null) scope = dom
            }
        }

        // 去掉短噪声段（版权、编辑署名、分享提示）
        val finalParas = paragraphs
            .map { it.replace(Regex("""^【编辑[:：][^】]*】.*$"""), "").trim() }
            .filter { it.length >= 12 && !isFooter(it) }
            .distinct()
            .take(60)

        val images = ArrayList<String>()
        scope?.let { collectImages(it, images, baseUrl) }
        val finalImages = images.distinct().take(8)

        val chars = finalParas.sumOf { it.length }
        if (chars < 40) {
            return Body(emptyList(), finalImages, false, "页面中没有找到可读的正文段落")
        }
        return Body(finalParas, finalImages, true, if (fromMeta) "网页限制抓取，先显示站点摘要" else "")
    }

    /** 页脚 / 版权 / 客服 / 备案这类噪声，不进正文。 */
    private fun isFooter(p: String): Boolean {
        val t = p.trim()
        if (t.length < 10) return true
        val heads = listOf(
            "图片来源", "新闻来源", "来源：", "来源:", "责任编辑", "编辑：", "编辑:", "编辑 |",
            "总监制", "监制", "主编", "统筹", "策划", "美编", "制图",
            "扫一扫", "点击查看", "相关新闻", "相关阅读", "相关稿件", "友情链接", "上一篇", "下一篇", "分享到", "分享让更多人",
            "©", "Copyright", "All Rights Reserved", "版权所有", "此网站由", "验证授权码",
            "用户协议", "用户条例", "客服：", "客服:", "邮箱：", "邮箱:", "联系电话", "举报电话", "举报邮箱",
            "办公A栋", "备案号", "ICP备", "Powered by", "人民日报社概况", "关于人民网", "广告服务", "合作加盟",
            "信息网络传播视听节目许可证", "互联网新闻信息服务许可证", "增值电信业务经营许可证", "网站声明", "网站律师", "联系我们"
        )
        if (heads.any { t.startsWith(it) }) return true
        if (t.contains("@qq.com") || t.contains("@gmail.com") || t.contains("jubao@")) return true
        if (Regex("""^0\d{2,3}-\d{6,8}""").containsMatchIn(t)) return true
        if (t.startsWith("©") || t.contains("All Rights Reserved")) return true
        return false
    }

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
        return s0
            .replace(Regex("""[\x00-\x08\x0B\x0C\x0E-\x1F\uFFFC\uFFFD]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}