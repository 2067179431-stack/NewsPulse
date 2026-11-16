package com.newspulse.classic

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import java.util.Calendar
import java.util.Locale

/**
 * 下拉刷新时叠在页面顶部的「圆形加载 + 上次刷新时间」。
 * 系统 SwipeRefreshLayout 负责跟手下拉，这一层负责圆环与 12 小时制时间文案。
 */
object RefreshHeader {

    /** 「上次刷新 2026年11月10日 晚8:00」——带早/晚的 12 小时制。 */
    fun timeText(ms: Long): String {
        if (ms <= 0L) return "上次刷新 暂无记录"
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val h24 = cal.get(Calendar.HOUR_OF_DAY)
        val part = if (h24 < 12) "早" else "晚"
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        val min = cal.get(Calendar.MINUTE)
        return String.format(Locale.CHINA, "上次刷新 %d年%d月%d日 %s%d:%02d",
            y, m, d, part, h12, min)
    }

    /** 返回 [卡片, 圆环, 时间文字]，宿主负责淡入 / 渐出。 */
    fun build(c: Context): Triple<LinearLayout, RingView, android.widget.TextView> {
        val box = Ui.vertical(c).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = Ui.rounded(Ui.surface, Ui.DIVIDER, 10, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
            elevation = Ui.dp(c, 6).toFloat()
        }
        val ring = RingView(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 34), Ui.dp(c, 34))
        }
        box.addView(ring)
        val time = Ui.text(c, timeText(Prefs.lastRefresh()), 11f, Ui.SUB).apply {
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 8), 0, 0)
            layoutParams = lp
        }
        box.addView(time)
        return Triple(box, ring, time)
    }
}

/** 荧光绿渐变圆环，匀速旋转；老设备关动画时只静止显示。 */
class RingView(ctx: Context) : View(ctx) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(ctx, 3).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private var animator: ObjectAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f; val cy = h / 2f
        paint.shader = SweepGradient(cx, cy,
            intArrayOf(
                Color.TRANSPARENT, Ui.GREEN, Ui.CYAN, Ui.GREEN, Color.TRANSPARENT
            ), null)
        val inset = Ui.dp(context, 4).toFloat()
        rect.set(inset, inset, w - inset, h - inset)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawArc(rect, 0f, 290f, false, paint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    fun start() {
        if (!Ui.Anim.enabled) return
        if (animator != null) return
        animator = ObjectAnimator.ofFloat(this, "rotation", 0f, 360f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
        rotation = 0f
    }
}
