package com.newspulse.classic

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.util.TypedValue
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.animation.LinearInterpolator
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 4.0 状态行（只在首页壳内嵌）：
 *  - 左侧：公告栏，默认隐藏（没有公告时连轮廓都不显示）；有公告时显示彩色描边胶囊 + 单行彩色滚动文字。
 *  - 右侧：两个纯状态文字「内网连接」「在线服务」+ 三格信号。
 *    · 内网连接：已连接蓝色，未连接灰色
 *    · 在线服务：已连接绿色，未连接灰色
 *    · 信号：三格绿（满格）/ 两格绿 / 一格黄 / 无信号灰格 + 红斜杠
 * 这两个状态不是按钮，不可点击、不带胶囊底色。
 */
class StatusStripView(c: Context) : LinearLayout(c) {

    companion object { const val TAG = "np_status_strip" }

    private val main = Handler(Looper.getMainLooper())
    private val scale = if (ModeUi.elder()) 1.2f else 1f

    private val announceBox: LinearLayout
    private val announcePill: LinearLayout
    private val announceDot: View
    private val announceBadge: TextView
    private val announceLine: View
    private val marquee: SmoothMarquee
    private val internalStatus: TextView
    private val serviceStatus: TextView
    private val bars: Signal3View

    val stripHeight: Int = Ui.dp(c, (40 * scale).toInt())
    internal var fullscreenHidden = false

    private val listener: (ServiceStatus.Snapshot) -> Unit = { s -> if (isAttachedToWindow) render(s) }
    private val tick = object : Runnable {
        override fun run() {
            ServiceStatus.refresh(context)
            main.postDelayed(this, ServiceStatus.intervalMs())
        }
    }

    init {
        tag = TAG
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Ui.pageBg)
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, stripHeight)
        setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 10), 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES

        // 左侧公告容器永远占 weight=1；没有公告时只隐藏里面的胶囊，右侧状态依然贴右。
        announceBox = LinearLayout(c).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = Ui.dp(c, 4)
            }
        }
        announcePill = LinearLayout(c).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 26))
            setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 6), 0)
            visibility = View.GONE
        }
        announceDot = View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 6), Ui.dp(c, 6)).apply {
                marginEnd = Ui.dp(c, 5)
            }
        }
        announceBadge = TextView(c).apply {
            text = "公告"
            textSize = 10.5f * scale
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            includeFontPadding = false
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        announceLine = View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 1), Ui.dp(c, 10)).apply {
                marginStart = Ui.dp(c, 6)
                marginEnd = Ui.dp(c, 6)
            }
        }
        marquee = SmoothMarquee(c, 11f * scale).apply {
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        announcePill.addView(announceDot)
        announcePill.addView(announceBadge)
        announcePill.addView(announceLine)
        announcePill.addView(marquee)
        announceBox.addView(announcePill)
        addView(announceBox)

        internalStatus = statusLabel(c, "内网连接")
        serviceStatus = statusLabel(c, "在线服务")
        addView(internalStatus)
        addView(serviceStatus)

        bars = Signal3View(c, Ui.dp(c, 2) * scale).apply {
            layoutParams = LayoutParams(Ui.dp(c, 24), Ui.dp(c, 18)).apply {
                marginStart = Ui.dp(c, 2)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        addView(bars)

        render(ServiceStatus.current)
    }

    private fun statusLabel(c: Context, name: String): TextView =
        TextView(c).apply {
            text = name
            textSize = 11.5f * scale
            typeface = android.graphics.Typeface.DEFAULT
            includeFontPadding = false
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 0)
            background = null
            isClickable = false
            isFocusable = false
            isLongClickable = false
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = Ui.dp(c, 9)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

    fun retheme() {
        setBackgroundColor(Ui.pageBg)
        render(ServiceStatus.current)
    }

    fun observeOnly() {
        ServiceStatus.addListener(listener)
        render(ServiceStatus.current)
    }

    fun start() {
        main.removeCallbacks(tick)
        ServiceStatus.addListener(listener)
        ServiceStatus.refresh(context)
        main.postDelayed(tick, 20_000L)
    }

    private fun render(s: ServiceStatus.Snapshot) {
        // —— 顶部滚动公告：默认不显示，有通知才出现 ——
        val items = Announcements.load()
        if (items.isEmpty()) {
            announcePill.visibility = View.GONE
            announcePill.contentDescription = null
            marquee.clearContent()
        } else {
            val primary = Announcements.primary(items.first().kind)
            val secondary = Announcements.secondary(items.first().kind)
            announcePill.visibility = View.VISIBLE
            announcePill.background = Ui.shape(context, Ui.surface, primary, 12, 1)
            announceDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(primary)
            }
            announceBadge.setTextColor(primary)
            announceLine.setBackgroundColor(Ui.STROKE)
            val sb = SpannableStringBuilder()
            items.forEachIndexed { idx, item ->
                if (idx > 0) {
                    val sep = "　•　"
                    val st = sb.length
                    sb.append(sep)
                    sb.setSpan(ForegroundColorSpan(Ui.MUTED), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append(Announcements.colored(item))
            }
            marquee.setContent(sb)
            announcePill.contentDescription = "公告：" + items.joinToString("；") { it.text }
            // 让次要色也参与（供调试/主题切换时一眼可见）
            announceBadge.tag = secondary
        }

        // —— 内网连接 / 在线服务：纯状态文字，颜色区分 ——
        internalStatus.setTextColor(if (s.internal) Ui.BRAND_TEXT else Ui.MUTED)
        serviceStatus.setTextColor(if (s.service) Ui.OK else Ui.MUTED)
        internalStatus.contentDescription = "内网连接，${if (s.internal) "已连接" else "未连接"}"
        serviceStatus.contentDescription = "在线服务，${if (s.service) "已连接" else "未连接"}"

        // —— 三格信号 ——
        val lit = when {
            !s.checked -> 0
            s.bars >= 4 -> 3     // 4~6 格映射三格全绿
            s.bars >= 2 -> 2     // 2~3 格映射两格绿
            s.bars == 1 -> 1     // 1 格映射一格黄
            else -> 0
        }
        bars.lit = lit
        bars.invalidate()
        bars.contentDescription = when (lit) {
            3 -> "信号，三格，满格"
            2 -> "信号，两格"
            1 -> "信号，一格，较弱"
            else -> "信号，无信号"
        }
        contentDescription = ServiceStatus.describe(s)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        StatusStrip.register(this)
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(tick)
        StatusStrip.unregister(this)
        ServiceStatus.removeListener(listener)
        super.onDetachedFromWindow()
    }
}

/**
 * 4.0.4 平滑循环跑马灯：自绘双副本 + 线性 ValueAnimator 匀速滚动，
 * 一份滚出后第二份无缝接上并回到起点，全程循环、不依赖系统 TextView 焦点 marquee。
 */
private class SmoothMarquee(c: Context, private val textSizeSp: Float) : FrameLayout(c) {

    private val row = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    }
    private val first: TextView = makeCopy()
    private val gap: View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT)
    }
    private val second: TextView = makeCopy()
    private var content: CharSequence? = null
    private var anim: ValueAnimator? = null

    init {
        clipChildren = true
        clipToPadding = true
        setPadding(0, 0, 0, 0)
        row.addView(first)
        row.addView(gap)
        row.addView(second)
        addView(row)
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol) post { restart() }
        }
    }

    private fun makeCopy(): TextView = TextView(context).apply {
        includeFontPadding = false
        setLineSpacing(0f, 1f)
        setPadding(0, 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        setSingleLine(true)
        isSingleLine = true
        ellipsize = null
        layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
    }

    fun setContent(text: CharSequence) {
        // 同一份文案刷新时不要重启动画，避免 8 秒一次的刷新把滚动拉回起点
        if (content != null && content.toString() == text.toString() && first.text.toString() == text.toString()) {
            return
        }
        content = text
        first.text = text
        second.text = text
        row.translationX = 0f
        post { restart() }
    }

    fun clearContent() {
        stop()
        content = null
        first.text = ""
        second.text = ""
        row.translationX = 0f
    }

    private fun stop() {
        anim?.cancel()
        anim = null
    }

    private fun restart() {
        stop()
        val text = content ?: return
        row.translationX = 0f
        if (!isAttachedToWindow || width <= 0) return
        val available = width
        if (available <= 0) return
        // 先按自然宽度测量一份文本
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        first.measure(unspec, unspec)
        val textW = first.measuredWidth.toFloat()
        if (textW <= 0f) return
        if (!Ui.Anim.enabled || textW <= available - Ui.dp(context, 4)) {
            // 短文案不滚动，完整静态显示
            val lp = gap.layoutParams as LinearLayout.LayoutParams
            lp.width = 0
            gap.layoutParams = lp
            second.visibility = View.GONE
            return
        }
        second.visibility = View.VISIBLE
        val gapPx = Ui.dp(context, 56)
        (gap.layoutParams as LinearLayout.LayoutParams).width = gapPx
        val distance = textW + gapPx
        val speedPxPerSec = Ui.dp(context, 48).toFloat().coerceAtLeast(24f)
        val duration = (distance / speedPxPerSec * 1000f).toLong().coerceAtLeast(1200L)
        anim = ValueAnimator.ofFloat(0f, -distance).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { a -> row.translationX = a.animatedValue as Float }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { restart() }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}

/** 4.0 三格信号：三格绿 / 两格绿 / 一格黄 / 无信号灰格 + 红斜杠。 */
private class Signal3View(c: Context, private val weight: Float) : View(c) {
    var lit = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val bw = w * 0.19f
        val gap = w * 0.11f
        val base = h * 0.92f
        val hs = floatArrayOf(h * 0.36f, h * 0.56f, h * 0.78f)
        val green = Ui.OK
        val yellow = Ui.WARN
        val off = if (Ui.night) 0xFF3A4354.toInt() else 0xFFC9D2E0.toInt()
        for (i in 0 until 3) {
            p.color = when {
                lit == 0 -> off
                i >= lit -> off
                lit == 1 -> yellow          // 一格：黄色
                else -> green               // 两格 / 三格：绿色
            }
            val x = i * (bw + gap)
            cv.drawRoundRect(x, base - hs[i], x + bw, base, 2f, 2f, p)
        }
        if (lit == 0) {
            p.color = Ui.DANGER
            p.strokeWidth = weight
            p.strokeCap = Paint.Cap.ROUND
            // 从右上到左下划满整个图标，不再只划半截
            cv.drawLine(w * 0.94f, h * 0.06f, w * 0.06f, h * 0.94f, p)
            p.strokeCap = Paint.Cap.BUTT
        }
    }
}

object StatusStrip {
    private val live = java.util.WeakHashMap<StatusStripView, Boolean>()

    internal fun register(v: StatusStripView) { live[v] = true }
    internal fun unregister(v: StatusStripView) { live.remove(v) }

    /** 4.0 不再给每个 Activity 自动加状态行：统一由 MainActivity 壳内嵌。 */
    fun attach(a: Activity): StatusStripView? = null

    /** 公告或主题变化后，让已挂载的状态行立即重绘。 */
    fun repaintAll() {
        try {
            live.keys.toList().forEach { v ->
                try { v.retheme() } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }

    fun onFullscreen(a: Activity, on: Boolean) { }
}
