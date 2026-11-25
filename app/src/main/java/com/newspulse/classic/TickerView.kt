package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout

/**
 * 电视新闻节目下面那种字幕条：
 *  - 左边固定标签「最新」；只有出现突发类内容时才切成橙红「突发」
 *  - 右边文字垂直轮播：当前条向上滚出、下一条从下面进，平滑不硬切
 *  - v3.0：长文字必须**完整滚完**才切下一条，不再用固定 4.2 秒硬切把字截断
 * 不做成独立栏目，也不抓成滚动新闻列表——它是首页精选里的一条字幕。
 */
class TickerWidget(private val c: Context, private val onClick: (Entry) -> Unit) {

    val view: FrameLayout = FrameLayout(c).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 48)
        )
        lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 4))
        layoutParams = lp
        background = Ui.rounded(Ui.shade, Ui.DIVIDER, 8, Ui.dp(c, 1))
    }

    private val label = Ui.text(c, "最新", 12f, Ui.WHITE, true, Gravity.CENTER).apply {
        val lp = FrameLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 28), Gravity.START or Gravity.CENTER_VERTICAL)
        lp.setMargins(Ui.dp(c, 8), 0, 0, 0)
        layoutParams = lp
        background = Ui.rounded(Ui.tickerLabelBg, 0, 6)
    }

    private val clip = FrameLayout(c).apply {
        val lp = FrameLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        lp.setMargins(Ui.dp(c, 68), Ui.dp(c, 2), Ui.dp(c, 10), Ui.dp(c, 2))
        layoutParams = lp
        setClipChildren(true)
    }

    private var current: TextView = makeLine()
    private var incoming: TextView = makeLine()

    private var items: List<TickerItem> = emptyList()
    private var index = 0
    private var running = false
    private val main = Handler(Looper.getMainLooper())

    /** 只负责「滚完一次 → 再进下一条」；下一次的延时由 scheduleNext 按字宽算。 */
    private val loop = object : Runnable {
        override fun run() {
            if (!running || !view.isAttachedToWindow || items.isEmpty()) return
            advance()
        }
    }

    init {
        current.text = "正在获取实时内容…"
        view.addView(label)
        clip.addView(current)
        clip.addView(incoming)
        view.addView(clip)
        view.setOnClickListener { items.getOrNull(index)?.entry?.let(onClick) }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { start() }
            override fun onViewDetachedFromWindow(v: View) { stop() }
        })
    }

    private fun makeLine(): TextView = Ui.text(c, "", 13f, Ui.TEXT, true, Gravity.CENTER_VERTICAL).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        setSingleLine(true)
        setMaxLines(1)
        setEllipsize(TextUtils.TruncateAt.MARQUEE)
        setMarqueeRepeatLimit(-1)
        setHorizontallyScrolling(true)
        setSelected(true)   // 系统 marquee 平滑滚动，不闪不跳字
    }

    /** 数据回来后灌入；空数据保留「最新」空条，不崩。 */
    fun submit(entries: List<Entry>) {
        items = entries.map { TickerItem(Breaking.classify(it.title), it.title, it) }
        index = 0
        clip.removeAllViews()
        current = makeLine()
        incoming = makeLine()
        clip.addView(current)
        clip.addView(incoming)
        if (items.isEmpty()) {
            label.text = "最新"
            label.background = Ui.rounded(Ui.tickerLabelBg, 0, 6)
            current.text = "正在获取实时内容…"
            return
        }
        paintCurrent()
        if (!running) start() else scheduleNext()
    }

    private fun paintCurrent() {
        val it = items[index]
        label.text = if (it.type == Breaking.Type.BREAKING) "突发" else "最新"
        label.background = Ui.rounded(
            if (it.type == Breaking.Type.BREAKING) Ui.RED else Ui.tickerLabelBg, 0, 6
        )
        current.text = it.text
        current.alpha = 1f
        current.translationY = 0f
        current.setSelected(true)
        incoming.alpha = 0f
        incoming.translationY = Ui.dp(c, 48).toFloat()
    }

    private fun advance() {
        if (items.isEmpty()) return
        if (items.size < 2) { scheduleNext(); return }
        val h = if (clip.height > 0) clip.height.toFloat() else Ui.dp(c, 44).toFloat()
        val nextIdx = (index + 1) % items.size
        val next = items[nextIdx]

        incoming.text = next.text
        incoming.alpha = 0f
        incoming.translationY = h
        incoming.setSelected(true)

        if (!Ui.Anim.enabled) {
            index = nextIdx
            paintCurrent()
            scheduleNext()
            return
        }
        val interp = DecelerateInterpolator(1.1f)
        current.animate().translationY(-h).alpha(0f)
            .setDuration(460L).setInterpolator(interp).start()
        incoming.animate().translationY(0f).alpha(1f)
            .setDuration(460L).setInterpolator(interp)
            .withEndAction {
                val tmp = current
                current = incoming
                incoming = tmp
                index = nextIdx
                label.text = if (next.type == Breaking.Type.BREAKING) "突发" else "最新"
                label.background = Ui.rounded(
                    if (next.type == Breaking.Type.BREAKING) Ui.RED else Ui.tickerLabelBg, 0, 6
                )
                incoming.alpha = 0f
                incoming.translationY = h
                // 关键：等这一条完整滚完，再排下一次切换
                scheduleNext()
            }.start()
    }

    /**
     * 按当前条实际字数算停留时长：文字超出可见宽度的部分，按系统 marquee
     * 约 30 px/s 走一个来回；再加首尾停留。长标题因此能滚完再走，短标题也不拖沓。
     */
    private fun scheduleNext() {
        main.removeCallbacks(loop)
        if (!running || items.isEmpty()) return
        val it = items.getOrNull(index) ?: return
        val textW = try { current.paint.measureText(it.text) } catch (_: Exception) { 0f }
        val visibleW = if (clip.width > 0) clip.width.toFloat() else Ui.dp(c, 240).toFloat()
        val overflow = (textW - visibleW).coerceAtLeast(0f)
        val roundTripMs = if (overflow > 0f) ((overflow / 30f) * 2000L).toLong() else 0L
        val dwell = (1600L + roundTripMs + 900L).coerceIn(2600L, 30000L)
        main.postDelayed(loop, dwell)
    }

    fun start() {
        if (running || items.isEmpty()) return
        running = true
        scheduleNext()
    }

    fun stop() {
        running = false
        main.removeCallbacks(loop)
    }

    private data class TickerItem(val type: Breaking.Type, val text: String, val entry: Entry)
}

/** 类型判断：平时「最新」，只有命中强突发信号才切「突发」。规则集中在这里，方便测试模式预览。 */
object Breaking {
    enum class Type { LATEST, BREAKING }

    /**
     * 「最新」= 外交部/国家发布的正式内容（例行记者会、发言人表态、部委通报），
     *          或地方事故通报 —— 默认状态，标签不变字。
     * 「突发」= 某国出现突发问题：军事打击、国家领导人逝世、紧急暂停签证、
     *          政变/断交/撤侨/恐怖袭击等 —— 命中才切一次橙红标签。
     * 不再用「快讯/速报/刚刚/breaking」这类泛时间词乱切。
     */
    private val signals = listOf(
        "军事打击", "空袭", "导弹袭击", "发动袭击", "开战", "宣战", "军事行动",
        "政变", "紧急状态", "戒严", "断交", "驱逐大使", "撤侨", "关闭领空",
        "领导人逝世", "总统逝世", "首相逝世", "国王逝世", "遇刺", "病逝",
        "紧急暂停", "暂停签证", "中止签证", "暂停签发", "紧急叫停",
        "核试验", "恐怖袭击", "爆炸袭击", "坠机", "强震", "海啸", "核泄漏"
    )

    fun classify(title: String): Type {
        val t = title.lowercase()
        return if (signals.any { t.contains(it) }) Type.BREAKING else Type.LATEST
    }

    fun demo(): List<String> = listOf(
        "2026年11月10日外交部发言人主持例行记者会",
        "商务部就调整出口管制管控名单措施答记者问",
        "某地发生交通事故，当地已启动应急处置",
        "某国宣布紧急暂停签证发放 领事部门发布通知",
        "国家发改委发布下一阶段民生保障工作安排"
    )
}
