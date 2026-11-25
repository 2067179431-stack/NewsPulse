package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/**
 * 详情正文页（v22）：标题 / 来源 / 日期 / 全文段落 / 收藏 / 分享 / 原文链接。
 *
 * v22 两处改动：
 *  - 首页 BodyCache 预取到的正文优先渲染，不用等进详情页再抓一次（修「首页没正文」）；
 *  - 新增分享按钮，走系统分享面板；没有可接收应用时弹 8093，不再静默失败。
 */
class DetailActivity : AppCompatActivity() {

    private var entry: Entry? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        entry = Entry.get(intent.extras)
        val e = entry
        val c = this as Context

        // v1.0 2.4：长辈版正文页（20sp/1.6、只留返回+分享、底部上一条下一条、去互动区）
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
            setBackgroundColor(Ui.WINDOW)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(topBar(c))

        val scrollBody = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        if (e == null) {
            scrollBody.addView(Ui.text(c, "内容已失效，请返回重试", 14f, Ui.SUB))
        } else {
            scrollBody.addView(Ui.text(c, FullText.plain(e!!.title), 20f, Ui.TEXT, true).apply {
                A11y.tag(this, Talk.articleTitle(e!!.title))
            })
            val meta = buildString {
                if (e!!.source.isNotBlank()) append(e!!.source)
                if (e!!.date.isNotBlank()) append("  ·  ").append(e!!.date)
            }
            scrollBody.addView(Ui.text(c, meta, 12f, Ui.SUB).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 14))
                layoutParams = lp
            })

            val card = Ui.card(c)

            // 有图尽量显示真图；没图或加载失败时由渐变色块占位，不留空白
            if (e!!.imageUrl.isNotBlank()) {
                val img = android.widget.ImageView(c).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 200)
                    )
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = Ui.thumbPlaceholder(e!!.id)
                }
                A11y.tag(img, Talk.image(null))
                card.addView(img)
                Ui.loadImage(e!!.imageUrl, img)
                card.addView(Ui.text(c, "图片来源：${e!!.source}", 10f, Ui.SUB).apply {
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, Ui.dp(c, 6), 0, Ui.dp(c, 12))
                    layoutParams = lp
                })
            }

            // v22：首页已经后台预取过正文时直接用缓存，不再重复抓一次
            val cached = BodyCache.get(e!!.link)
            val paragraphs = (cached?.paragraphs ?: e!!.paragraphs)
                .filter { it.isNotBlank() }
            val bodyBox = Ui.vertical(c)
            card.addView(bodyBox)

            fun renderBody(list: List<String>, tail: String) {
                bodyBox.removeAllViews()
                if (list.isEmpty()) {
                    if (tail.isBlank() || tail.contains("正在获取")) {
                        bodyBox.addView(Ui.text(
                            c, e!!.summary.ifBlank { "该条目暂无正文，可点下方「查看原文」。" },
                            14f, Ui.TEXT
                        ))
                    }
                } else {
                    list.forEachIndexed { i, p ->
                        bodyBox.addView(Ui.text(c, p, 14f, Ui.TEXT).apply {
                            A11y.tag(this, Talk.articlePara(i + 1, list.size, p))
                            val lp = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            )
                            lp.setMargins(0, 0, 0, Ui.dp(c, 12))
                            layoutParams = lp
                        })
                    }
                }
                if (tail.isNotBlank()) {
                    bodyBox.addView(Ui.text(c, tail, 11f, Ui.SUB))
                }
                Ui.stagger(bodyBox, 45L)
            }

            val needFull = e!!.link.isNotBlank() && paragraphs.size <= 1 && cached == null
            renderBody(paragraphs, if (needFull) "正在获取完整正文…" else "")
            scrollBody.addView(card)

            // 详情页补抓全文：RSS 只给摘要时按链接抓一次详情页，回来原地替换，不硬切
            if (needFull) {
                FullText.fetch(e!!.link) { b ->
                    if (b.ok && b.paragraphs.isNotEmpty()) {
                        BodyCache.put(e!!.link, b)
                        renderBody(b.paragraphs, "")
                        // 抓到配图时补进正文（列表阶段没图或只有占位图）
                        if (b.images.isNotEmpty()) {
                            val box = Ui.vertical(c)
                            b.images.take(3).forEach { u ->
                                val iv = android.widget.ImageView(c).apply {
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 180)
                                    )
                                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                                    background = Ui.thumbPlaceholder(u)
                                }
                                box.addView(iv)
                                Ui.loadImage(u, iv)
                            }
                            bodyBox.addView(box, 0)
                        }
                    } else {
                        // 补抓失败不清空：RSS 摘要照常留着，只追加一行说明
                        renderBody(paragraphs,
                            "未能取得完整正文，点下方「查看原文」在浏览器打开。")
                    }
                }
            }

            // 收藏按钮双态：未收藏=加入收藏，已收藏=取消收藏
            val fav = Ui.button(c, "") { }
            fun syncFav() {
                val has = RssHub.favorites().any { it.id == e!!.id }
                fav.text = if (has) "★  取消收藏" else "☆  加入收藏"
            }
            fav.setOnClickListener {
                val list = RssHub.favorites()
                if (list.any { it.id == e!!.id }) {
                    RssHub.saveFavorites(list.filterNot { it.id == e!!.id })
                    Dialogs.toast(this@DetailActivity, "已取消收藏")
                } else {
                    list.add(0, NewsItem(
                        id = e!!.id,
                        title = e!!.title,
                        link = e!!.link,
                        summary = e!!.summary.ifBlank { e!!.paragraphs.firstOrNull().orEmpty() },
                        source = e!!.source,
                        time = System.currentTimeMillis()
                    ))
                    RssHub.saveFavorites(list)
                    Dialogs.toast(this@DetailActivity, "已加入收藏")
                }
                syncFav()
            }
            syncFav()
            fav.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, Ui.dp(c, 14), 0, Ui.dp(c, 8)) }
            scrollBody.addView(fav)

            // v22：详情正文分享按钮
            val share = Ui.button(c, "↗  分享这条新闻") { shareEntry() }
            A11y.tag(share, Talk.share())
            share.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, 0, 0, Ui.dp(c, 8)) }
            scrollBody.addView(share)

            if (e!!.link.startsWith("https://") || e!!.link.startsWith("http://")) {
                val origin = Ui.button(c, "查看原文  ›") {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e!!.link)))
                    } catch (_: Exception) {
                        Dialogs.toast(this@DetailActivity, "没有可打开原文的浏览器")
                    }
                }
                origin.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
                ).apply { setMargins(0, 0, 0, Ui.dp(c, 8)) }
                scrollBody.addView(origin)
            }

            scrollBody.addView(Ui.text(
                c,
                "版权归原作者及来源站所有。本应用仅展示公开标题、摘要与链接，不替代原文。",
                11f, Ui.SUB
            ).apply { gravity = Gravity.CENTER })
        }

        root.addView(Ui.scroll(c, scrollBody))
        setContentView(root)
        Ui.enterPage(root)
    }

    /** 分享标题 + 原文链接（无链接时退摘要），走系统 chooser。 */
    private fun shareEntry() {
        val e = entry ?: return
        val text = buildString {
            append(FullText.plain(e.title))
            append('\n')
            append(if (e.link.isNotBlank()) e.link else FullText.plain(e.summary))
            append("\n—— 拾闻 Classic")
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, FullText.plain(e.title))
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "分享到"))
        } catch (_: Exception) {
            ErrorDialogs.shareFailed(this)
        }
    }

    private fun topBar(c: Context): LinearLayout = Ui.horizontal(c).apply {
        setBackgroundColor(Ui.topBarBg)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
        addView(Ui.navBack(c))
        addView(Ui.text(c, "详情正文", 16f, Ui.WHITE, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(Ui.navSpacer(c))
    }
}
