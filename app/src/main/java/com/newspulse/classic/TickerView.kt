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
        includeFontPadding = false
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
        // 用父容器垂直居中 + 去掉字体上下留白，修复文字偏上问题
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_VERTICAL
        )
        includeFontPadding = false
        setLineSpacing(0f, 1f)
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine(true)
        setMaxLines(1)
        setEllipsize(TextUtils.TruncateAt.MARQUEE)
        setMarqueeRepeatLimit(-1)
        setHorizontallyScrolling(true)
        setSelected(true)   // 系统 marquee 平滑滚动，不闪不跳字
    }

    /** 数据回来后灌入；只保留正面好消息，空数据不崩。 */
    fun submit(entries: List<Entry>) {
        items = GoodNews.filter(entries).map { TickerItem(Breaking.classify(it.title), it.title, it) }
        index = 0
        clip.removeAllViews()
        current = makeLine()
        incoming = makeLine()
        clip.addView(current)
        clip.addView(incoming)
        if (items.isEmpty()) {
            label.text = "最新"
            label.background = Ui.rounded(Ui.tickerLabelBg, 0, 6)
            current.text = "今天暂时没有好消息，稍后刷新看看"
            current.setSelected(false)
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
        "多地启动新一轮民生保障提升行动，便民服务陆续上线",
        "新一代绿色能源项目建成投产，年度发电量创新高",
        "公益助学计划新增一批助学名额，惠及更多学生",
        "城市公共交通线路优化升级，新增多条便民接驳线",
        "本地文化展演季开幕，多项非遗体验活动免费开放"
    )
}


/** 4.0.4：顶部「最新」滚动条的好消息过滤：只展示积极、建设性内容，过滤事故灾难与负面新闻。 */
object GoodNews {
    private val negative = listOf(
        "事故", "车祸", "碰撞", "起火", "火灾", "爆炸", "遇难", "死亡", "遇害", "受伤", "伤亡",
        "坠机", "坠毁", "沉船", "地震", "洪水", "山火", "台风", "暴雨", "灾害", "灾情", "疫情",
        "确诊", "病毒", "裁员", "失业", "破产", "倒闭", "亏损", "暴跌", "下跌", "诉讼", "判刑",
        "被捕", "拘留", "刑拘", "诈骗", "腐败", "受贿", "违纪", "被查", "双开", "落马",
        "战争", "冲突", "袭击", "空袭", "导弹", "制裁", "断交", "撤侨", "恐怖", "枪击",
        "刺杀", "遇刺", "病逝", "逝世", "去世", "讣告", "丑闻", "争议", "抗议", "骚乱",
        "暴乱", "犯罪", "嫌犯", "警方通报", "立案", "问责", "警告", "危机", "失联", "失踪",
        "坠楼", "跳楼", "中毒", "塌方", "矿难", "泄漏", "污染", "车祸", "翻车", "溺亡",
        "强震", "海啸", "核泄漏", "紧急暂停", "紧急状态", "戒严", "政变", "开战", "宣战"
    )
    private val positive = listOf(
        "发布", "启动", "建成", "通车", "开幕", "举办", "举行", "获奖", "荣获", "夺冠", "胜利",
        "突破", "创新", "成功", "上线", "签约", "合作", "增长", "提升", "改善", "惠民", "保障",
        "免费", "开放", "恢复", "丰收", "投产", "竣工", "落地", "亮相", "首发", "首飞",
        "发射", "入选", "表彰", "捐赠", "捐献", "志愿", "帮扶", "救助", "暖心", "温暖", "团聚",
        "团圆", "回归", "好消息", "便利", "提速", "降费", "减税", "补贴", "就业", "助学",
        "教育", "养老", "托育", "绿色", "环保", "修复", "保护", "规划", "登顶", "晋级",
        "纪录", "试点", "开通", "扩建", "新建", "增产", "增收", "致富", "振兴", "旅游",
        "文化", "非遗", "演出", "展览", "科普", "公益", "慈善", "便民", "新增", "优化",
        "升级", "投产", "惠民", "惠及", "亮相", "开幕", "圆满", "签署", "达成", "投运",
        "点亮", "义诊", "送温暖", "奖学金", "减免", "延时", "新建", "畅通", "焕新"
    )

    fun isGood(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (negative.any { t.contains(it) }) return false
        return positive.any { t.contains(it) }
    }

    fun filter(entries: List<Entry>): List<Entry> = entries.filter { isGood(it.title) }
}
