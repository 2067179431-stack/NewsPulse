package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * v3.8.20 状态行 · 统一色板。
 *
 * 三枚（内部 / 服务 / 信号）共用同一套色，浅色 / 深色各一整套，不每枚各调。
 * 行底：浅色直接取顶栏紫色 Ui.topBarBg（完全同色，含皮肤覆盖）；
 * 深色用同族深紫，与深色顶栏同配套。左侧整片空闲区就是行底色，没有白卡片。
 */
private object StatusPalette {
    val stripBg: Int get() = if (Ui.night) 0xFF342E78.toInt() else Ui.topBarBg
    val blue: Int get() = if (Ui.night) 0xFF4C9BFF.toInt() else 0xFF2A82F6.toInt()
    val green: Int get() = if (Ui.night) 0xFF3FD37A.toInt() else 0xFF26BE60.toInt()
    val yellow: Int get() = if (Ui.night) 0xFFF5C344.toInt() else 0xFFEEB220.toInt()
    val grey: Int get() = if (Ui.night) 0xFF6B7385.toInt() else 0xFFA3AAB8.toInt()
    val red: Int get() = if (Ui.night) 0xFFFF6B63.toInt() else 0xFFE03E38.toInt()
    /** v14：灭格回到最初那套灰白 / 深灰，不再用同族紫。 */
    val barOff: Int get() = if (Ui.night) 0xFF333A48.toInt() else 0xFFDEE2EB.toInt()
    val onStrip: Int get() = if (Ui.night) 0xFFDEDAF6.toInt() else 0xFFE8E4FC.toInt()
    val onBlock: Int get() = 0xFFFFFFFF.toInt()
}

/**
 * v14 细贯穿红杠：角度跟着包围盒走（atan2(h,w)），端点正好落在左下角 / 右上角。
 * 旧版把扁宽块硬抬到 35°、信号条写死 42°，半径再各减 1px / 取 max，
 * 于是字块只画了中间一截「没整全」、信号条又斜出条外。
 * inside = true  端点收在块边界上，各块各自一根，绝不斜到旁边；
 * inside = false 贯穿整排 6 格，两端各出头 2px。
 * 单根 2px 细线，无暗红衬底 —— 不再显粗。
 */
private fun drawCenterSlash(
    cv: Canvas, w: Float, h: Float, inside: Boolean, weight: Float, p: Paint
) {
    if (w <= 0f || h <= 0f) return
    val ang = atan2(h.toDouble(), w.toDouble()).toFloat()
    val ux = cos(ang)
    val uy = sin(ang)
    val r = if (inside)
        min((w / 2f) / ux, (h / 2f) / uy)
    else
        min((w / 2f + 2f) / ux, (h / 2f + 2f) / uy)
    val cx = w / 2f
    val cy = h / 2f
    val ax = cx - r * ux
    val ay = cy + r * uy
    val bx = cx + r * ux
    val by = cy - r * uy
    p.strokeWidth = weight
    p.color = StatusPalette.red
    cv.drawLine(ax, ay, bx, by, p)
}

private class SlashView(c: Context) : View(c) {
    var inside = true
    var weightPx = 2f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        drawCenterSlash(cv, width.toFloat(), height.toFloat(), inside, weightPx, p)
    }
}

/**
 * 老式 6 格方角实心信号条：等宽、共基线、高度线性递增。
 * 6 满 / 3 中 / 逐级衰减；0 格 = 全灭格 + 细贯穿红杠。
 */
private class BarsView(c: Context, private val s: Float) : View(c) {
    var lit = 0
    var barColor = StatusPalette.green
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // v14：按 View 实际尺寸算，不再用裸像素 7f*s。
        // 旧版在 3x 屏上只画了中间 57 像素一小条，与字块既不等宽也不等高，
        // 这就是真机上「信号图标好像不对、大小对不上」的根因。
        val gap = w * 0.055f
        val barW = (w - 5f * gap) / 6f
        val maxH = h * 0.86f
        val hs = FloatArray(6) { maxH * (0.30f + 0.70f * it / 5f) }
        val base = h / 2f + maxH / 2f      // 三枚共用垂直中心线：上下留白相等
        for (i in 0 until 6) {
            p.color = when {
                lit == 0 -> StatusPalette.grey       // 无信号：整条灰 + 红斜杠
                i < lit -> barColor
                else -> StatusPalette.barOff          // 衰减：灭格用灰白 / 深灰
            }
            val bx = i * (barW + gap)
            cv.drawRect(bx, base - hs[i], bx + barW, base, p)
        }
        if (lit == 0) {
            cv.save()
            cv.translate(0f, base - maxH)
            drawCenterSlash(cv, w, maxH, false, 2f * s, p)
            cv.restore()
        }
    }
}

private data class Chip(val root: FrameLayout, val label: TextView, val slash: SlashView)

/**
 * 状态行：另起一行、整簇靠右、左侧整片纯紫留白。
 * 从左到右 内部 → 服务 → 信号，三枚共用同一条垂直中心线。
 * 视觉无描述，读屏逐枚念完整句；盲聋兜底由 ServiceStatus.describe() 提供文本，
 * 但本视图在那两套模式里根本不创建。
 */
class StatusStripView(c: Context) : LinearLayout(c) {

    companion object { const val TAG = "np_status_strip" }

    private val scale = if (ModeUi.elder()) 1.25f else 1f
    private val main = Handler(Looper.getMainLooper())
    private val internal: Chip
    private val service: Chip
    private val bars: BarsView
    val stripHeight: Int = Ui.dp(c, (34 * scale).toInt())

    private val listener: (ServiceStatus.Snapshot) -> Unit = { s ->
        if (isAttachedToWindow) render(s)
    }
    private val tick = object : Runnable {
        override fun run() {
            ServiceStatus.refresh(context)
            main.postDelayed(this, ServiceStatus.intervalMs())
        }
    }

    init {
        tag = TAG
        orientation = HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setBackgroundColor(StatusPalette.stripBg)
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, stripHeight)
        setPadding(0, 0, Ui.dp(c, (16 * scale).toInt()), 0)
        // 纯状态提示，不可点：不设 isFocusable，否则 A11y.decorate 会把它当按钮
        // 挂双击语义、并把最小宽高撑到 44/60dp，破坏紧凑状态行。
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES

        internal = chip(c, "内部", scale)
        service = chip(c, "服务", scale)
        addView(internal.root)
        addView(service.root)

        bars = BarsView(c, scale).apply {
            val bw = (6 * 7 * scale + 5 * 3 * scale).toInt()
            val chipH = Ui.dp(c, (22 * scale).toInt())   // 与字块等高，三枚共中心线
            layoutParams = LinearLayout.LayoutParams(
                Ui.dp(c, bw), chipH
            ).apply { gravity = Gravity.CENTER_VERTICAL }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        addView(bars)

        render(ServiceStatus.current)
    }

    private fun chip(c: Context, name: String, s: Float): Chip {
        val w = Ui.dp(c, (52 * s).toInt())
        val h = Ui.dp(c, (22 * s).toInt())
        val root = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(w, h).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = Ui.dp(c, (5 * s).toInt())   // v14：三枚挤成一组
            }
        }
        val label = TextView(c).apply {
            text = name
            setTextColor(StatusPalette.onBlock)
            textSize = 14f * s
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            background = Ui.rounded(StatusPalette.grey, 0, (5 * s).toInt(), 0)
            layoutParams = FrameLayout.LayoutParams(w, h)
        }
        val slash = SlashView(c).apply {
            inside = true
            weightPx = 2f * s
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(w, h)
            ModeUi.hideDecor(this)
        }
        root.addView(label)
        root.addView(slash)
        return Chip(root, label, slash)
    }

    /** 深浅主题切换 / 重复 attach 时重取色板，不重建视图。 */
    fun retheme() {
        setBackgroundColor(StatusPalette.stripBg)
        render(ServiceStatus.current)
    }

    /** 初始化框里只观察：灯跟着自检走，不自己起周期探测、不并发发请求。 */
    fun observeOnly() {
        ServiceStatus.addListener(listener)
        render(ServiceStatus.current)
    }

    /** 真沉浸全屏那一帧让位给画面；退出全屏恢复。标记保证幂等。 */
    internal var fullscreenHidden = false

    fun start() {
        main.removeCallbacks(tick)
        ServiceStatus.addListener(listener)
        // 初始化阶段若已被 SelfCheck 播种，8 秒节流会把这次挡回，
        // 灯保持自检结果不闪；20 秒后才真探测。
        ServiceStatus.refresh(context)
        main.postDelayed(tick, 20_000L)
    }

    private fun paintChip(ch: Chip, ok: Boolean, goodColor: Int,
                          name: String, state: String, note: String) {
        ch.label.background = Ui.rounded(
            if (ok) goodColor else StatusPalette.grey, 0, (5 * scale).toInt(), 0
        )
        ch.slash.visibility = if (ok) View.GONE else View.VISIBLE
        val desc = "$name，$state。$note"
        ch.label.contentDescription = desc
        ch.root.contentDescription = desc
    }

    private fun render(s: ServiceStatus.Snapshot) {
        // v3.8.32：0~5 秒 current.checked 恒为 false → 三枚全灰、信号 0 格；
        // 第 6 秒起 seed 结果才成为 current，这里不需要另加时间判断。
        val lighting = s.checked
        paintChip(
            internal, lighting && s.internal, StatusPalette.blue,
            "内部",
            if (!lighting) "正在检测" else if (s.internal) "已连上内网，亮灯" else "未连上内网，不亮灯",
            if (!lighting) "初始化检测中，暂时没有信号" else s.internalNote
        )
        paintChip(
            service, lighting && s.service, StatusPalette.green,
            "服务",
            if (!lighting) "正在检测" else if (s.service) "已连上在线服务器，亮灯" else "未连上在线服务器，不亮灯",
            if (!lighting) "初始化检测中，暂时没有信号" else s.serviceNote
        )
        bars.lit = if (lighting) s.bars else 0
        bars.barColor = when {
            s.bars >= 4 -> StatusPalette.green
            s.bars >= 1 -> StatusPalette.yellow
            else -> StatusPalette.grey
        }
        bars.invalidate()
        bars.contentDescription =
            if (!lighting) "信号，正在初始化检测，暂时没有信号，零格。"
            else "信号，${if (s.service) "${s.bars} 格，共六格" else "零格，无信号"}。" +
                "${s.signalNote}。跟随在线服务同时变化，这是本行最右侧图标。"
        contentDescription = ServiceStatus.describe(s)
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(tick)
        ServiceStatus.removeListener(listener)
        super.onDetachedFromWindow()
    }
}

/**
 * 挂载入口：**标准版 + 长辈版的全部页面、全部 UI 都有**。
 * 视障读屏模式与盲聋兜底模式里这个组件根本不存在：不建视图、不注册监听、
 * 不发起探测、不占焦点。
 *
 * 为什么挂 decor 层而不是页面根：长辈 / 标准 Hub 会在同一个 Activity 内反复
 * setContentView 切页，挂页面根会被清掉；独立页的根又可能是 ScrollView /
 * FrameLayout。挂 decor 一处覆盖全部，且切页不丢。
 */
object StatusStrip {

    /** 所有已挂的状态行；深浅切换时不等重建，立刻整体重取色板。 */
    private val attached = java.util.WeakHashMap<StatusStripView, Long>()

    private fun register(v: StatusStripView) {
        synchronized(attached) { attached[v] = System.currentTimeMillis() }
    }

    fun repaintAll() {
        val main = Handler(Looper.getMainLooper())
        val list = synchronized(attached) { attached.keys.toList() }
        main.post {
            list.forEach {
                try { if (it.isAttachedToWindow) it.retheme() } catch (_: Exception) { }
            }
        }
    }

    fun attach(a: Activity): StatusStripView? {
        if (ModeUi.blind() || ModeUi.tactileOnly()) return null
        if (a is DeafBlindActivity || a is BlindHubActivity ||
            a is AccessibleHomeActivity) return null

        val decor = a.window?.decorView as? ViewGroup ?: return null
        val content = a.findViewById<View>(android.R.id.content) ?: return null
        val old = decor.findViewWithTag<View>(StatusStripView.TAG)
        if (old is StatusStripView) {
            register(old)
            old.retheme()
            ServiceStatus.refresh(a)
            return old
        }

        val strip = StatusStripView(a)
        val h = strip.stripHeight
        val sb = statusBarHeight(a, decor)

        // 另起一行：落在状态栏下方、页面顶栏上方，整条紫色，左侧空闲区纯紫。
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, h, Gravity.TOP
        ).apply { topMargin = sb }
        decor.addView(strip, lp)

        // 页面内容整体下移一条高度，状态行不盖住顶栏原控件。
        val clp = content.layoutParams
        if (clp is FrameLayout.LayoutParams) {
            clp.topMargin = clp.topMargin + h
            content.layoutParams = clp
        } else {
            content.setPadding(content.paddingLeft, content.paddingTop + h,
                content.paddingRight, content.paddingBottom)
        }
        register(strip)
        strip.start()
        return strip
    }

    /** 播放页真全屏那一帧隐藏、退出恢复；不是排除播放页，页面本身仍有这个组件。 */
    fun onFullscreen(a: Activity, on: Boolean) {
        val decor = a.window?.decorView as? ViewGroup ?: return
        val strip = decor.findViewWithTag<View>(StatusStripView.TAG) as? StatusStripView ?: return
        if (strip.fullscreenHidden == on) return
        strip.fullscreenHidden = on
        strip.visibility = if (on) View.GONE else View.VISIBLE
        val content = a.findViewById<View>(android.R.id.content) ?: return
        val clp = content.layoutParams
        if (clp is FrameLayout.LayoutParams) {
            clp.topMargin = if (on) (clp.topMargin - strip.stripHeight).coerceAtLeast(0)
                            else clp.topMargin + strip.stripHeight
            content.layoutParams = clp
        }
    }

    private fun statusBarHeight(a: Activity, decor: View): Int {
        val v = try {
            androidx.core.view.ViewCompat.getRootWindowInsets(decor)
                ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top
        } catch (_: Exception) { null }
        if (v != null && v > 0) return v
        val id = a.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) a.resources.getDimensionPixelSize(id) else 0
    }
}
