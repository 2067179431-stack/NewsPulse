package com.newspulse.classic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 4.0 文章详情页：标题 / 来源 / 摘要卡 / 正文段落 / 配图 / 收藏 / 朗读 / 字号 / 分享 / 原文。
 *
 * 正文抓取修复（4.0 关键修复）：
 *  - 先展示 RSS 自带段落或预取缓存；
 *  - 只要没拿到缓存，就再走 FullText v4 抓一次完整正文（不再因摘要只有一段就跳过）；
 *  - 抓取失败会显示具体原因与「重试抓取」按钮，并保留摘要与查看原文，不伪造正文。
 */
class DetailActivity : AppCompatActivity() {

    private var entry: Entry? = null
    private var readBtn: TextView? = null
    private var favBtn: TextView? = null
    private var bodyBox: LinearLayout? = null
    private var noteBox: LinearLayout? = null
    private var speaking = false
    private var articleScale = 1f
    private val scaledViews = ArrayList<Pair<TextView, Float>>()
    private var currentParagraphs: List<String> = emptyList()
    private var fetchedOnce = false
    private var loadingNote: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        entry = Entry.get(intent.extras)
        val e = entry
        val c = this as Context

        if (A11y.elderLayout()) {
            val v = ElderPages.article(this, e,
                { finish() }, { shareEntry() },
                { next ->
                    val b = Bundle()
                    next.put(b)
                    startActivity(Intent(this, DetailActivity::class.java).putExtras(b))
                })
            setContentView(v)
            if (e != null) A11y.announce(v, Talk.articleTitle(e.title))
            return
        }

        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(buildTopBar(c, e))

        val scroll = Ui.scroll(c, Ui.vertical(c))
        val body = (scroll.getChildAt(0) as LinearLayout).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), Ui.dp(c, 24))
        }
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        root.addView(scroll)

        if (e == null) {
            body.addView(Ui.text(c, "内容已失效，请返回重试", 15f, Ui.SUB))
            setContentView(root)
            return
        }
        ReadHistory.record(e)

        // 标题
        val title = Ui.text(c, FullText.plain(e.title), 24f, Ui.TEXT, true).apply {
            A11y.tag(this, Talk.articleTitle(e.title))
            setLineSpacing(0f, 1.25f)
        }
        body.addView(title)
        scaledViews.add(title to 24f)

        // 来源 · 时间 · 分类
        val meta = buildString {
            if (e.source.isNotBlank()) append(e.source)
            if (e.date.isNotBlank()) append("  ·  ").append(e.date)
            if (e.category.isNotBlank() && e.category != "综合") append("  ·  ").append(e.category)
        }
        body.addView(Ui.text(c, meta, 12.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 12))
        })
        if (e.breaking) {
            body.addView(V4.badge(c, "突发", Ui.DANGER, Ui.WHITE, 10.5f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, Ui.dp(c, 10)) }
            })
        }

        // 头图
        if (e.imageUrl.isNotBlank()) {
            val img = ImageView(c).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 190)
                ).apply { setMargins(0, Ui.dp(c, 2), 0, Ui.dp(c, 12)) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.thumbPlaceholder(e.id)
                A11y.tag(this, Talk.image(null))
            }
            body.addView(img)
            Ui.loadImage(e.imageUrl, img)
        }

        // 摘要卡
        if (e.summary.isNotBlank()) {
            val sum = Ui.vertical(c).apply {
                background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 14, 1)
                setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, Ui.dp(c, 14)) }
            }
            sum.addView(Ui.text(c, "摘要", 11.5f, Ui.ACCENT, true))
            val st = Ui.text(c, e.summary, 14f, Ui.TEXT).apply {
                setPadding(0, Ui.dp(c, 5), 0, 0)
            }
            sum.addView(st)
            scaledViews.add(st to 14f)
            body.addView(sum)
        }

        // 正文容器
        val bodyWrap = Ui.vertical(c)
        body.addView(bodyWrap)
        bodyBox = Ui.vertical(c)
        bodyWrap.addView(bodyBox)
        noteBox = Ui.vertical(c)
        bodyWrap.addView(noteBox)

        // 底部操作条
        root.addView(buildBottomBar(c, e))

        setContentView(root)

        val cached = if (e.link.isNotBlank()) BodyCache.get(e.link) else null
        val initial = (cached?.paragraphs ?: e.paragraphs).filter { it.isNotBlank() }
        currentParagraphs = initial
        if (cached?.ok == true && initial.isNotEmpty()) {
            renderBody(initial, "")
            fetchedOnce = true
        } else if (initial.isNotEmpty()) {
            renderBody(initial, "正在获取完整正文…")
        } else {
            renderBody(emptyList(), "正在获取正文…")
        }

        val canFetch = e.link.startsWith("http://") || e.link.startsWith("https://")
        if (canFetch && cached?.ok != true) {
            fetchFull(e, initial)
        } else if (!canFetch && initial.isEmpty()) {
            showNote("该条目没有可抓取的网页链接，已保留摘要。", false, null)
        }
        updateFav()
    }

    // ---------- 顶栏 ----------

    private fun buildTopBar(c: Context, e: Entry?): LinearLayout = Ui.horizontal(c).apply {
        setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 6))
        addView(V4.backChip(c) { Ui.exit(this@DetailActivity) }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 36)
            ).apply { setMargins(0, 0, Ui.dp(c, 8), 0) }
        })
        if (e != null) {
            val tag = when {
                e.region == "world" -> "国际"
                e.category.isNotBlank() && e.category != "综合" -> e.category
                e.region == "virtual" -> "虚拟"
                else -> "国内"
            }
            addView(Ui.text(c, tag, 12.5f, Ui.ACCENT, true).apply {
                setPadding(Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6))
            })
        }
        addView(android.view.View(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        readBtn = V4.btnText(c, "朗读全文", 12f, Ui.TEXT, false).apply {
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6))
            minimumHeight = Ui.dp(c, 34)
            isClickable = true; isFocusable = true
            setOnClickListener { toggleRead() }
        }
        addView(readBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 34)
        ).apply { setMargins(0, 0, Ui.dp(c, 6), 0) })
        addView(V4.btnText(c, "A+", 13.5f, Ui.TEXT, true).apply {
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5))
            minimumHeight = Ui.dp(c, 34)
            isClickable = true; isFocusable = true
            contentDescription = "增大正文字号"
            setOnClickListener {
                articleScale = when {
                    articleScale < 1.1f -> 1.12f
                    articleScale < 1.2f -> 1.24f
                    else -> 1f
                }
                applyScale()
                A11y.announce(this, if (articleScale == 1f) "字号已恢复标准" else "字号已放大")
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 34)
        ).apply { setMargins(0, 0, Ui.dp(c, 6), 0) })
        favBtn = Ui.text(c, "☆", 19f, Ui.ACCENT, false, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 34))
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            isClickable = true; isFocusable = true
            contentDescription = "收藏"
            setOnClickListener { toggleFav() }
        }
        addView(favBtn)
    }

    private fun buildBottomBar(c: Context, e: Entry): LinearLayout = Ui.horizontal(c).apply {
        setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 10))
        setBackgroundColor(Ui.pageBg)
        addView(V4.primaryButton(c, "查看原文 ↗", {
            if (e.link.startsWith("http")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.link))) }
                catch (_: Exception) { Dialogs.toast(this@DetailActivity, "没有可打开网页的应用") }
            } else Dialogs.toast(this@DetailActivity, "该条目没有原文链接")
        }).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f).apply {
                setMargins(0, 0, Ui.dp(c, 8), 0)
            }
        })
        addView(V4.outlineButton(c, "复制链接", {
            val e2 = entry
            if (e2 == null || e2.link.isBlank()) {
                Dialogs.toast(this@DetailActivity, "该条目没有可复制的链接")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("原文链接", e2.link))
                Dialogs.toast(this@DetailActivity, "链接已复制")
            }
        }).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f).apply {
                setMargins(0, 0, Ui.dp(c, 8), 0)
            }
        })
        addView(V4.outlineButton(c, "分享", { shareEntry() }).apply {
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f)
        })
    }

    // ---------- 正文渲染 ----------

    private fun applyScale() {
        val user = Prefs.fontPercent() / 100f
        scaledViews.forEach { (tv, base) ->
            tv.textSize = base * articleScale * A11y.scale() / user.coerceAtLeast(0.01f)
        }
    }

    private fun renderBody(list: List<String>, tail: String) {
        val c = this as Context
        val box = bodyBox ?: return
        box.removeAllViews()
        loadingNote?.let { loadingNote = null }
        currentParagraphs = list
        if (list.isEmpty()) {
            val hint = if (tail.isNotBlank()) tail else "该条目暂无正文，可点下方「查看原文」。"
            box.addView(Ui.text(c, hint, 13f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(0, Ui.dp(c, 24), 0, Ui.dp(c, 16))
            })
        } else {
            list.forEachIndexed { i, p ->
                val tv = Ui.text(c, p, 16f, Ui.TEXT).apply {
                    A11y.tag(this, Talk.articlePara(i + 1, list.size, p))
                    setLineSpacing(Ui.dp(c, 7).toFloat(), 1.25f)
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, 0, 0, Ui.dp(c, 14))
                    layoutParams = lp
                }
                box.addView(tv)
                scaledViews.add(tv to 16f)
            }
            applyScale()
        }
        if (tail.isNotBlank()) {
            loadingNote = Ui.text(c, tail, 12f, if (tail.contains("完整正文") || tail.contains("正文…")) Ui.SUB else Ui.WARN, false, Gravity.CENTER).apply {
                setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 10))
            }
            box.addView(loadingNote)
        }
    }

    private fun showNote(text: String, retry: Boolean, onClick: (() -> Unit)?) {
        val c = this as Context
        val box = noteBox ?: return
        box.removeAllViews()
        val card = Ui.vertical(c).apply {
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 12, 1)
            setPadding(Ui.dp(c, 13), Ui.dp(c, 11), Ui.dp(c, 13), Ui.dp(c, 11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 6), 0, Ui.dp(c, 10)) }
        }
        card.addView(Ui.text(c, text, 12.5f, Ui.SUB))
        if (retry && onClick != null) {
            card.addView(V4.outlineButton(c, "重试抓取正文", onClick).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 36)
                ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
            })
        }
        box.addView(card)
    }

    private fun fetchFull(e: Entry, fallback: List<String>) {
        val c = this as Context
        val tryNo = ++fetchAttempts
        if (fetchAttempts == 1) renderBody(fallback, "正在获取完整正文…")
        FullText.fetch(e.link) { b ->
            if (isFinishing || isDestroyed) return@fetch
            if (b.ok && b.paragraphs.isNotEmpty()) {
                fetchedOnce = true
                BodyCache.put(e.link, b)
                noteBox?.removeAllViews()
                val hadInline = e.paragraphs.size >= 2
                // 原 RSS 已带多段时，若抓到的全文更长就用全文
                val use = if (b.paragraphs.sumOf { it.length } >= e.paragraphs.sumOf { it.length } || b.paragraphs.size >= 2)
                    b.paragraphs else e.paragraphs
                renderBody(use, if (b.note.isNotBlank()) b.note else "")
                return@fetch
            }
            // 失败：保留 RSS 自带段落（若有），明确提示原因
            val hasBody = fallback.isNotEmpty()
            renderBody(fallback, if (hasBody) "" else "暂未获取到正文内容")
            val reason = b.note.ifBlank { "目标站点拒绝访问或页面结构异常" }
            if (tryNo >= 2) {
                showNote("未能抓取正文：$reason。已保留 RSS 摘要，可点下方「查看原文」。", true) {
                    fetchAttempts = 0
                    fetchFull(e, fallback)
                }
            } else {
                showNote("未能抓取正文：$reason。", true) {
                    fetchFull(e, fallback)
                }
            }
        }
    }

    private var fetchAttempts = 0

    // ---------- 收藏 / 朗读 / 分享 ----------

    private fun isFav(): Boolean {
        val e = entry ?: return false
        return RssHub.favorites().any { it.id == e.id || (e.link.isNotBlank() && it.link == e.link) }
    }

    private fun updateFav() {
        favBtn?.text = if (isFav()) "★" else "☆"
        favBtn?.contentDescription = if (isFav()) "已收藏，双击取消收藏" else "收藏，双击加入收藏"
    }

    private fun toggleFav() {
        val e = entry ?: return
        val list = RssHub.favorites().toMutableList()
        val idx = list.indexOfFirst { it.id == e.id || (e.link.isNotBlank() && it.link == e.link) }
        if (idx >= 0) {
            list.removeAt(idx)
            Dialogs.toast(this, "已取消收藏")
        } else {
            list.add(0, NewsItem(e.id, e.title, e.link, e.summary, e.source, System.currentTimeMillis()))
            Dialogs.toast(this, "已收藏")
        }
        RssHub.saveFavorites(list)
        updateFav()
    }

    private fun toggleRead() {
        val e = entry ?: return
        if (speaking) {
            ElderTts.stop()
            speaking = false
            readBtn?.text = "朗读全文"
            readBtn?.contentDescription = "朗读全文"
            return
        }
        val text = buildString {
            append(e.title).append("。")
            if (e.summary.isNotBlank()) append(e.summary).append("。")
            currentParagraphs.forEach { append(it).append("。") }
        }
        ElderTts.speak(text)
        speaking = true
        readBtn?.text = "停止朗读"
        readBtn?.contentDescription = "停止朗读"
    }

    private fun shareEntry() {
        val e = entry ?: return
        val text = e.title + (if (e.link.isNotBlank()) "\n" + e.link else "") + "\n—— 来自拾闻 4.0"
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(i, "分享到")) }
        catch (_: Exception) { Dialogs.toast(this, "没有可接收分享的应用") }
    }

    override fun onDestroy() {
        if (speaking) { try { ElderTts.stop() } catch (_: Exception) { } }
        super.onDestroy()
    }
}