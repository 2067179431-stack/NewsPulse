package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 4.0 状态行（只在首页壳内嵌）：左侧「版本更新：拾闻 4.0 正式版已上线」，
 * 右侧 3 格信号 + 「内网」「服务」两枚描边胶囊。
 * 其它独立页（详情、列表、播放器、设置等）按 4.0 设计稿不再显示状态行。
 */
class StatusStripView(c: Context) : LinearLayout(c) {

    companion object { const val TAG = "np_status_strip" }

    private val main = Handler(Looper.getMainLooper())
    private val scale = if (ModeUi.elder()) 1.2f else 1f
    private val announce: TextView
    private val internalChip: TextView
    private val serviceChip: TextView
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

        announce = TextView(c).apply {
            textSize = 11.5f * scale
            setLineSpacing(0f, 1.0f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(announce)

        internalChip = chip(c, "内网")
        serviceChip = chip(c, "服务")
        addView(internalChip)
        addView(serviceChip)

        bars = Signal3View(c, 2f * scale).apply {
            layoutParams = LayoutParams(Ui.dp(c, 24), Ui.dp(c, 18)).apply {
                marginStart = Ui.dp(c, 4)
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        addView(bars)

        internalChip.setOnClickListener {
            val s = ServiceStatus.current
            val act = context as? Activity
            if (act != null && !act.isFinishing) {
                ChoiceCard.show(act, SelfCheck.LEVEL_BLUE, "内网状态", listOf(
                    s.internalNote.ifBlank { if (s.internal) "当前已连接内网" else "当前未连接内网" },
                    "信号：${s.signalNote.ifBlank { s.bars.toString() + " 格" }}",
                    "只有连上内网（WiFi 内网 / WAPI 内网 / VPN 内网）才能播放内网直播流。"
                ), listOf("知道了" to { }))
            }
        }
        serviceChip.setOnClickListener {
            val s = ServiceStatus.current
            val act = context as? Activity
            if (act != null && !act.isFinishing) {
                ChoiceCard.show(act, SelfCheck.LEVEL_BLUE, "在线服务状态", listOf(
                    s.serviceNote.ifBlank { if (s.service) "在线服务连接正常" else "在线服务未连接" },
                    "新闻抓取与正文阅读不受在线服务影响，离线也能查看上次缓存。",
                    "版本：${AppVer.LINE}"
                ), listOf("知道了" to { }))
            }
        }
        render(ServiceStatus.current)
    }

    private fun chip(c: Context, name: String): TextView =
        Ui.text(c, name, 11f * scale, Ui.SUB, false, Gravity.CENTER).apply {
            background = Ui.shape(c, Ui.chip, Ui.STROKE, 8, 1)
            setPadding(Ui.dp(c, 9), Ui.dp(c, 4), Ui.dp(c, 9), Ui.dp(c, 4))
            minHeight = Ui.dp(c, 24)
            minWidth = Ui.dp(c, 42)
            isClickable = true
            isFocusable = true
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = Ui.dp(c, 6)
            }
            contentDescription = "$name，双击查看详情"
        }

    fun retheme() {
        setBackgroundColor(Ui.pageBg)
        internalChip.background = Ui.shape(context, Ui.chip, Ui.STROKE, 8, 1)
        serviceChip.background = Ui.shape(context, Ui.chip, Ui.STROKE, 8, 1)
        internalChip.setTextColor(Ui.SUB)
        serviceChip.setTextColor(Ui.SUB)
        announce.setTextColor(Ui.SUB)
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
        val sb = SpannableStringBuilder()
        val a = "版本更新："
        val b = "拾闻 4.0 正式版已上线"
        sb.append(a)
        sb.setSpan(ForegroundColorSpan(Ui.ACCENT), 0, a.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append(b)
        sb.setSpan(ForegroundColorSpan(0xFFFFB86B.toInt()), a.length, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        announce.text = sb
        announce.contentDescription = "$a$b"

        val online = s.checked && s.bars > 0 && s.service
        val lit = when {
            !s.checked -> 0
            s.bars >= 4 -> 3
            s.bars >= 1 -> 2
            else -> 0
        }
        bars.lit = lit
        bars.online = online
        bars.invalidate()
        bars.contentDescription = if (lit == 0) "信号，无信号" else "信号，$lit 格"
        internalChip.contentDescription = "内网，${if (s.internal) "已连接" else "未连接"}，双击查看详情"
        serviceChip.contentDescription = "服务，${if (s.service) "已连接" else "未连接"}，双击查看详情"
        contentDescription = ServiceStatus.describe(s)
    }

    override fun onDetachedFromWindow() {
        main.removeCallbacks(tick)
        ServiceStatus.removeListener(listener)
        super.onDetachedFromWindow()
    }
}

/** 4.0 三格信号：无信号时灰 + 红色细斜杠。 */
private class Signal3View(c: Context, private val weight: Float) : View(c) {
    var lit = 0
    var online = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val bw = w * 0.19f
        val gap = w * 0.11f
        val base = h * 0.92f
        val hs = floatArrayOf(h * 0.36f, h * 0.56f, h * 0.78f)
        val on = 0xFF34D399.toInt()
        val off = if (Ui.night) 0xFF3A4354.toInt() else 0xFFC9D2E0.toInt()
        for (i in 0 until 3) {
            p.color = when {
                lit == 0 -> off
                i < lit -> if (online) on else Ui.WARN
                else -> off
            }
            val x = i * (bw + gap)
            cv.drawRoundRect(x, base - hs[i], x + bw, base, 2f, 2f, p)
        }
        if (lit == 0) {
            p.color = 0xFFF87171.toInt()
            p.strokeWidth = weight
            cv.drawLine(w * 0.06f, base - h * 0.10f, w * 0.94f, h * 0.16f, p)
        }
    }
}

object StatusStrip {
    /** 4.0 不再给每个 Activity 自动加状态行：统一由 MainActivity 壳内嵌。 */
    fun attach(a: Activity): StatusStripView? = null

    fun repaintAll() { }

    fun onFullscreen(a: Activity, on: Boolean) { }
}