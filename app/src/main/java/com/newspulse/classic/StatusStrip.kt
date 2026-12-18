package com.newspulse.classic

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.graphics.Typeface
import android.text.Spanned
import android.util.TypedValue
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
    private val marquee: AnnounceMarquee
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
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 28))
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
        marquee = AnnounceMarquee(c, 11.5f * scale).apply {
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
 * 4.0.5 公告跑马灯：自绘 StaticLayout，文本一定从右侧屏外进入、向左滚动，
 * 完整走完一遍后无缝接上第二份，循环不停；不再出现「开头定住半截」「末尾被裁掉」。
 *
 * 关键点：
 *  - 文本宽度用 TextPaint 实测，不再依赖 TextView 的测量时机；
 *  - 竖直方向按行高居中，不再被 26dp 的胶囊高度裁掉上下；
 *  - 色块（Spanned）原样保留，公告彩色文字照常显示；
 *  - 进入动画与循环动画分开：先「从右进画面」，再进入匀速循环。
 */
private class AnnounceMarquee(c: Context, textSp: Float) : View(c) {

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, textSp, resources.displayMetrics)
        typeface = Typeface.DEFAULT
        color = Ui.TEXT
    }
    private var content: CharSequence? = null
    private var layout: StaticLayout? = null
    private var textW = 0f
    private var offset = 0f
    private var anim: ValueAnimator? = null
    private var entryAnim: ValueAnimator? = null
    private val gapPx: Float get() = Ui.dp(context, 48).toFloat()

    fun setContent(cs: CharSequence) {
        val same = content != null && TextUtils.equals(content, cs)
        content = cs
        build()
        if (!same) {
            // 文案换了才重新从右边进场；状态行每 20 秒刷新一次也不会把滚动拉回起点
            offset = width.toFloat()
            post { startEntry() }
        }
    }

    fun clearContent() {
        stop()
        content = null
        layout = null
        textW = 0f
        offset = 0f
        invalidate()
    }

    private fun build() {
        val cs = content ?: return
        val sp = if (cs is android.text.Spanned) cs else SpannableStringBuilder(cs)
        textW = paint.measureText(cs, 0, cs.length)
        if (textW <= 0f) { layout = null; return }
        val w = (textW + 2f).toInt().coerceAtLeast(1)
        layout = StaticLayout.Builder
            .obtain(sp, 0, sp.length, paint, w)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .setMaxLines(1)
            .setEllipsize(null)
            .build()
        invalidate()
    }

    private fun stop() {
        anim?.cancel(); anim = null
        entryAnim?.cancel(); entryAnim = null
    }

    /** 第一段：从右侧屏外滑到左边缘，让开头完整看得到。 */
    private fun startEntry() {
        stop()
        if (!isAttachedToWindow || width <= 0 || layout == null) return
        if (!Ui.Anim.enabled) { offset = 0f; invalidate(); return }
        val startX = width.toFloat()
        if (offset < startX) offset = startX
        val from = offset
        val dist = from
        if (dist <= 1f) { startLoop(); return }
        val speed = speedPxPerSec()
        entryAnim = ValueAnimator.ofFloat(from, 0f).apply {
            duration = (dist / speed * 1000f).toLong().coerceAtLeast(320L)
            interpolator = LinearInterpolator()
            addUpdateListener { a -> offset = a.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (isAttachedToWindow) startLoop()
                }
            })
            start()
        }
    }

    /** 第二段：0 → -(文本宽 + 间距)，两份副本无缝接续，无限循环。 */
    private fun startLoop() {
        anim?.cancel()
        if (!isAttachedToWindow || layout == null || textW <= 0f) return
        if (!Ui.Anim.enabled) { offset = 0f; invalidate(); return }
        val travel = textW + gapPx
        val speed = speedPxPerSec()
        offset = 0f
        anim = ValueAnimator.ofFloat(0f, -travel).apply {
            duration = (travel / speed * 1000f).toLong().coerceAtLeast(900L)
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { a -> offset = a.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun speedPxPerSec(): Float = Ui.dp(context, 42).toFloat().coerceAtLeast(20f)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val l = layout ?: return
        if (textW <= 0f || width <= 0) return
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        val y = ((height - l.height) / 2f).coerceAtLeast(0f)
        canvas.translate(offset, y)
        l.draw(canvas)
        canvas.translate(textW + gapPx, 0f)
        l.draw(canvas)
        canvas.restore()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (layout != null && (w != ow)) {
            offset = w.toFloat()
            post { startEntry() }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (layout != null) { offset = width.toFloat(); post { startEntry() } }
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}

/** 4.0 三格信号：三格绿 / 两格绿 / 一格黄 / 无信号灰格 + 红斜杠（划满整枚图标）。 */
private class Signal3View(c: Context, private val weight: Float) : View(c) {
    var lit = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 三格只占中间区域，四周留出余量，红斜杠才能「多出一点点」跨过整枚图标
        val insetX = w * 0.12f
        val insetY = h * 0.10f
        val innerW = w - insetX * 2f
        val innerH = h - insetY * 2f
        val bw = innerW * 0.20f
        val gap = innerW * 0.12f
        val base = insetY + innerH * 0.98f
        val hs = floatArrayOf(innerH * 0.38f, innerH * 0.60f, innerH * 0.84f)
        val green = Ui.OK
        val yellow = Ui.WARN
        val off = if (Ui.night) 0xFF3A4354.toInt() else 0xFFC9D2E0.toInt()
        for (i in 0 until 3) {
            p.color = when {
                lit == 0 -> off
                i >= lit -> off
                lit == 1 -> yellow
                else -> green
            }
            val x = insetX + i * (bw + gap)
            cv.drawRoundRect(x, base - hs[i], x + bw, base, 2f, 2f, p)
        }
        if (lit == 0) {
            p.color = Ui.DANGER
            p.strokeWidth = weight
            p.strokeCap = Paint.Cap.ROUND
            // 4.0.7：斜杠只比三格各多出一点，右端在最高格上沿之上、左端在最矮格下沿之下，
            // 整条压在三格中间，不再铺满整枚图标
            cv.drawLine(w * 0.80f, h * 0.17f, w * 0.10f, h * 0.92f, p)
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
