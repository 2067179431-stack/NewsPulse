package com.newspulse.classic

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 4.0 全新「迈进2027」首页第四栏 + 专栏。
 *
 * 内容：
 *  - 跨年倒计时卡片（天/时/分/秒 实时跳动，含 2026 年度进度条）；
 *  - 拾闻专栏：迈向2027、2026 年度新闻盘点、年度关键词；
 *  - 2027 年节假日与重要日子（按国务院办公厅 2027 年放假安排通知）；
 *  - 新年愿望清单（本地持久化，可添加、勾选完成、删除）；
 *  - 年度关键词（从当前聚合新闻标题实时统计）。
 */
object NewYear2027 {

    private const val PREF_WISH = "v4_wishes"

    private val HOLIDAYS: List<Triple<String, String, String>> = listOf(
        Triple("1月1日 — 1月3日", "元旦", "放假 3 天 · 自然连休不调休"),
        Triple("2月5日 — 2月13日", "春节", "放假 9 天 · 2月5日除夕，1月31日、2月14日上班"),
        Triple("4月3日 — 4月5日", "清明节", "放假 3 天 · 与周末自然相连"),
        Triple("5月1日 — 5月5日", "劳动节", "放假 5 天 · 5月8日上班"),
        Triple("6月9日", "端午节", "放假 1 天 · 周三不调休"),
        Triple("9月15日", "中秋节", "放假 1 天 · 周三不调休"),
        Triple("10月1日 — 10月7日", "国庆节", "放假 7 天 · 9月26日、10月9日上班")
    )

    private val KEYWORDS = listOf(
        "人工智能", "大模型", "芯片", "航天", "文旅", "消费", "经济", "冰雪", "寒潮",
        "教育", "医疗", "体育", "新能源", "交通", "房地产", "股市", "关税", "导弹",
        "电影", "演出", "就业", "养老", "未成年人", "网络安全", "机器人", "电动车",
        "春节", "春运", "天气", "地震", "救援", "科技", "金融", "足球", "篮球"
    )

    fun targetMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(2027, Calendar.JANUARY, 1, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun yearStart(): Long {
        val cal = Calendar.getInstance()
        cal.set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** 2026 年度已走过的比例 0..1。 */
    fun yearProgress(now: Long = System.currentTimeMillis()): Float {
        val s = yearStart()
        val e = targetMillis()
        return ((now - s).toFloat() / (e - s).toFloat()).coerceIn(0f, 1f)
    }

    fun countdownText(now: Long = System.currentTimeMillis()): String {
        val left = (targetMillis() - now).coerceAtLeast(0L) / 1000L
        val d = left / 86400
        val h = (left % 86400) / 3600
        val m = (left % 3600) / 60
        val s = left % 60
        return String.format(Locale.CHINA, "%d 天 %02d:%02d:%02d", d, h, m, s)
    }

    private class BarView(c: Context) : View(c) {
        var progress = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f) return
            val r = h / 2f
            p.color = 0x40FFFFFF
            cv.drawRoundRect(0f, 0f, w, h, r, r, p)
            p.color = 0xE6FFFFFF.toInt()
            cv.drawRoundRect(0f, 0f, (w * progress).coerceAtLeast(h * 0.6f), h, r, r, p)
        }
    }

    /** 倒计时卡片：每秒刷新，离开窗口自动停表。 */
    fun countdownCard(c: Context): LinearLayout {
        val card = Ui.vertical(c).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF16326E.toInt(), 0xFF2F6FEB.toInt(), 0xFF6D5DF6.toInt())
            ).apply { cornerRadius = Ui.dp(c, 18).toFloat() }
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 6)) }
        }
        val top = Ui.horizontal(c)
        top.addView(Ui.text(c, "距离 2027 年还有", 12.5f, 0xFFD8E4FF.toInt(), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(V4.badge(c, "迈进2027", 0x33FFFFFF, Ui.WHITE, 10f))
        card.addView(top)

        val big = Ui.text(c, countdownText(), 30f, Ui.WHITE, true).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 2))
        }
        card.addView(big)
        val dateNote = Ui.text(c, "2026年12月18日 → 2027年1月1日 00:00", 11f, 0xCCE4EEFF.toInt())
        card.addView(dateNote)

        val progLabel = Ui.text(c, "", 11f, 0xFFD8E4FF.toInt()).apply {
            setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 5))
        }
        card.addView(progLabel)
        val bar = BarView(c).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 6))
        }
        card.addView(bar)

        val main = Handler(Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                big.text = countdownText(now)
                val p = yearProgress(now)
                bar.progress = p
                bar.invalidate()
                progLabel.text = "2026 年已走过 ${(p * 100).toInt()}%（还剩 ${(100 - (p * 100).toInt())}%）"
                big.contentDescription = "距离 2027 年还有 " + countdownText(now)
                main.postDelayed(this, 1000L)
            }
        }
        card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { tick.run() }
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(tick) }
        })
        tick.run()
        A11y.tag(card, "迈进2027 倒计时。距离 2027 年还有 " + countdownText())
        return card
    }

    // ---------- 页面主体 ----------

    fun strip(h: HomePages.Host, withHeader: Boolean = false): View {
        val c = h.ctx()
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            setPadding(0, 0, 0, Ui.dp(c, 20))
        }
        if (withHeader) {
            root.addView(Ui.text(c, "迈进2027", 24f, Ui.TEXT, true).apply {
                setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), 0)
            })
            root.addView(Ui.text(c, "倒计时 · 专栏 · 节假日 · 新年愿望", 12f, Ui.SUB).apply {
                setPadding(Ui.dp(c, 16), Ui.dp(c, 3), Ui.dp(c, 16), Ui.dp(c, 4))
            })
        }
        root.addView(countdownCard(c))

        // 专栏
        root.addView(Ui.section(c, "专栏"))
        val col1 = V4.card(c, 14).apply {
            setOnClickListener { Motion.pop(this); h.openList("review2026", "2026 年度新闻盘点") }
            A11y.tag(this, "2026 年度新闻盘点，专栏，点击进入")
        }
        col1.addView(Ui.horizontal(c).apply {
            addView(V4.iconBox(c, "2026", Ui.ACCENT, 46).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 46)).apply {
                    setMargins(0, 0, Ui.dp(c, 12), 0)
                }
            })
            val t = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            t.addView(Ui.text(c, "回望 2026 · 年度新闻盘点", 16f, Ui.TEXT, true))
            t.addView(Ui.text(c, "这一年值得重读的头条，按时间重新梳理", 11.5f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 4), 0, 0)
            })
            addView(t)
            addView(Ui.text(c, "›", 20f, Ui.MUTED))
        })
        root.addView(col1)

        val col2 = V4.card(c, 14).apply {
            setOnClickListener { Motion.pop(this); h.openList("keyword", "年度关键词") }
            A11y.tag(this, "年度关键词，专栏，点击进入")
        }
        col2.addView(Ui.horizontal(c).apply {
            addView(V4.iconBox(c, "#", Ui.PURPLE, 46).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 46), Ui.dp(c, 46)).apply {
                    setMargins(0, 0, Ui.dp(c, 12), 0)
                }
            })
            val t = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            t.addView(Ui.text(c, "2026 年度关键词", 16f, Ui.TEXT, true))
            t.addView(Ui.text(c, "从实时新闻标题里读出这一年大家在关心什么", 11.5f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 4), 0, 0)
            })
            addView(t)
            addView(Ui.text(c, "›", 20f, Ui.MUTED))
        })
        root.addView(col2)

        root.addView(Ui.section(c, "2027 重要日子"))
        val holCard = V4.card(c, 4)
        HOLIDAYS.forEachIndexed { i, (date, name, note) ->
            val row = Ui.horizontal(c).apply {
                setPadding(Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10))
                minimumHeight = Ui.dp(c, 54)
                A11y.tag(this, "$name，$date，$note")
            }
            row.addView(V4.iconBox(c, name.take(1), Ui.ACCENT, 36).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 36)).apply {
                    setMargins(0, 0, Ui.dp(c, 12), 0)
                }
            })
            val col = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(Ui.text(c, name, 15f, Ui.TEXT, true))
            col.addView(Ui.text(c, note, 11.5f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 2), 0, 0)
            })
            row.addView(col)
            row.addView(Ui.text(c, date.substringBefore(" —"), 12f, Ui.ACCENT, true))
            holCard.addView(row)
            if (i < HOLIDAYS.lastIndex) holCard.addView(Ui.divider(c))
        }
        root.addView(holCard)
        root.addView(Ui.text(c, "节假日安排依据国务院办公厅 2027 年部分节假日安排通知。", 10.5f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), 0)
        })

        // 新年愿望
        root.addView(Ui.section(c, "新年愿望清单"))
        val wishBox = V4.card(c, 12)
        root.addView(wishBox)
        fun repaintWishes() {
            wishBox.removeAllViews()
            val list = readWishes()
            if (list.isEmpty()) {
                wishBox.addView(Ui.text(c, "还没有新年愿望。写下一个 2027 年想完成的小目标吧。", 13f, Ui.SUB).apply {
                    setPadding(Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 10))
                })
            }
            list.forEachIndexed { idx, pair ->
                val (done, text) = pair
                val row = Ui.horizontal(c).apply {
                    setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8))
                    minimumHeight = Ui.dp(c, 44)
                }
                val check = Ui.text(c, if (done) "☑" else "☐", 19f, if (done) Ui.OK else Ui.MUTED, true, Gravity.CENTER).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30))
                    isClickable = true; isFocusable = true
                    contentDescription = if (done) "已完成，双击取消" else "未完成，双击标记完成"
                    setOnClickListener {
                        val l = readWishes().toMutableList()
                        if (idx in l.indices) l[idx] = Pair(!l[idx].first, l[idx].second)
                        saveWishes(l)
                        repaintWishes()
                    }
                }
                row.addView(check)
                row.addView(Ui.text(c, text, 14.5f, if (done) Ui.SUB else Ui.TEXT, !done).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    paintFlags = if (done) paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
                })
                val del = Ui.text(c, "删除", 12f, Ui.MUTED).apply {
                    setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 6))
                    isClickable = true; isFocusable = true
                    setOnClickListener {
                        val l = readWishes().toMutableList()
                        if (idx in l.indices) l.removeAt(idx)
                        saveWishes(l)
                        repaintWishes()
                    }
                }
                row.addView(del)
                wishBox.addView(row)
                if (idx < list.lastIndex) wishBox.addView(Ui.divider(c))
            }
            wishBox.addView(V4.primaryButton(c, "＋ 添加新年愿望", {
                Dialogs.input(c, "添加新年愿望", "例如：读完 12 本书、坚持夜骑、学会一项新技能", "") { v ->
                    val t = v.trim()
                    if (t.isNotBlank()) {
                        val l = readWishes().toMutableList()
                        l.add(Pair(false, t.take(60)))
                        saveWishes(l)
                        repaintWishes()
                        h.note("已加入愿望清单")
                    }
                }
            }).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
            })
        }
        repaintWishes()

        // 年度关键词
        root.addView(Ui.sectionMore(c, "年度关键词", "查看全部") { h.openList("keyword", "年度关键词") })
        val kwBox = Ui.vertical(c)
        root.addView(kwBox)
        fun paintKeywords() {
            kwBox.removeAllViews()
            val counts = keywordCounts()
            if (counts.isEmpty()) {
                kwBox.addView(Ui.text(c, "刷新首页后，这里会从当日新闻标题中统计关键词。", 12f, Ui.SUB).apply {
                    setPadding(Ui.dp(c, 16), Ui.dp(c, 4), Ui.dp(c, 16), 0)
                })
                return
            }
            var line: LinearLayout? = null
            counts.take(12).forEachIndexed { i, (word, n) ->
                if (i % 3 == 0) {
                    line = Ui.horizontal(c).apply {
                        setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4))
                    }
                    kwBox.addView(line)
                }
                line?.addView(Ui.text(c, "$word $n", 13f, Ui.ACCENT, true, Gravity.CENTER).apply {
                    background = Ui.shape(c, Ui.chip, Ui.STROKE, 12, 1)
                    setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(Ui.dp(c, 3), 0, Ui.dp(c, 3), 0)
                    }
                    isClickable = true; isFocusable = true
                    setOnClickListener { h.openList("keyword:$word", word) }
                })
            }
        }
        paintKeywords()

        root.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 16), 0, 0)
        })

        val scroll = Ui.scroll(c, root)
        return HomePages.attach(scroll, HomePages.Refresher { onDone ->
            NewsSources.all(false) { _, _ -> paintKeywords(); onDone() }
        })
    }

    // ---------- 愿望存储 ----------

    private fun readWishes(): List<Pair<Boolean, String>> {
        val raw = Prefs.wishes()
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val t = line.trim()
            if (t.length < 3) null
            else if (t.startsWith("[x]")) Pair(true, t.removePrefix("[x]").trim())
            else Pair(false, t.removePrefix("[ ]").trim())
        }
    }

    private fun saveWishes(list: List<Pair<Boolean, String>>) {
        Prefs.setWishes(list.joinToString("\n") { (d, t) -> (if (d) "[x] " else "[ ] ") + t })
    }

    // ---------- 关键词统计 ----------

    fun keywordCounts(): List<Pair<String, Int>> {
        val list = NewsSources.cached()
        if (list.isEmpty()) return emptyList()
        val map = HashMap<String, Int>()
        list.forEach { e ->
            val t = e.title
            KEYWORDS.forEach { k -> if (t.contains(k)) map[k] = (map[k] ?: 0) + 1 }
        }
        return map.entries.sortedByDescending { it.value }.map { it.key to it.value }.take(20)
    }

    /** 2026 年度盘点用的条目：优先缓存里 2026 年且非突发的头条。 */
    fun review2026(): List<Entry> {
        val cal = Calendar.getInstance()
        cal.set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        val start = cal.timeInMillis
        cal.set(2027, Calendar.JANUARY, 1, 0, 0, 0)
        val end = cal.timeInMillis
        val all = NewsSources.cached()
        val year = all.filter { it.timestamp in start until end }
        val src = if (year.isNotEmpty()) year else all
        return src.sortedByDescending { it.timestamp }.take(24)
    }

    fun todayLabel(): String =
        SimpleDateFormat("yyyy年MM月dd日 EEEE", Locale.CHINA).format(Date())
}