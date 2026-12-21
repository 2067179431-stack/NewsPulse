package com.newspulse.classic

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * v21 动效层：全部基于系统属性动画，零新增依赖，minSdk 23 可用。
 *
 * 覆盖：缓冲（三点循环 + 覆盖层淡入）、暂停/播放（唱片停转 + 按钮回弹 + 文字淡入）、
 * 波形起伏、LIVE 呼吸、状态字与延迟毫秒淡入、检测中呼吸。
 * 所有动画都登记进列表，页面销毁时一次性 cancel，不留泄漏。
 */
object Motion {

    /** 匀速旋转：唱片、缓冲圈。传字符串属性名，避免版本差异。 */
    fun spin(v: View, ms: Long = 14000L): Animator =
        ObjectAnimator.ofFloat(v, "rotation", 0f, 360f).apply {
            duration = ms
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            start()
        }

    /** 呼吸：LIVE 标、状态点。alpha 1 → 0.45 → 1。 */
    fun breathe(v: View, ms: Long = 1500L): Animator =
        ObjectAnimator.ofFloat(v, "alpha", 1f, 0.45f, 1f).apply {
            duration = ms
            repeatCount = ValueAnimator.INFINITE
            start()
        }

    /** 摆动：唱针 / 刻度指针，-7° → 7° → -7°。 */
    fun sway(v: View, ms: Long = 2600L): Animator =
        ObjectAnimator.ofFloat(v, "rotation", -7f, 7f, -7f).apply {
            duration = ms
            repeatCount = ValueAnimator.INFINITE
            start()
        }

    /** 波形：一批细竖条按相位错峰缩放，不硬跳、不重绘。 */
    fun wave(bars: List<View>, ms: Long = 960L): Animator {
        val va = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        va.addUpdateListener { a ->
            val t = a.animatedValue as Float
            val n = bars.size.coerceAtLeast(1)
            bars.forEachIndexed { i, b ->
                val phase = (t + i.toFloat() / n) % 1f
                b.scaleY = 0.28f + 0.72f * abs(sin((phase * PI).toFloat()))
            }
        }
        va.start()
        return va
    }

    /** 缓冲三点：○ / ● 轮转，配整行呼吸，比转圈更贴电台那套。 */
    fun bufferDots(tv: TextView): Animator {
        val frames = arrayOf(
            "缓冲中   ●○○", "缓冲中   ○●○", "缓冲中   ○○●", "缓冲中   ○○○"
        )
        val va = ValueAnimator.ofInt(0, frames.size).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
        va.addUpdateListener { a ->
            tv.text = frames[(a.animatedValue as Int) % frames.size]
        }
        va.start()
        return va
    }

    /** 文字淡出 → 换字换色 → 淡入：状态、按钮、延迟毫秒都不再硬跳。 */
    fun swap(tv: TextView, text: String, color: Int? = null, endAlpha: Float = 1f) {
        if (tv.text.toString() == text && (color == null || tv.currentTextColor == color)
            && kotlin.math.abs(tv.alpha - endAlpha) < 0.01f) return
        tv.animate().cancel()
        tv.animate().alpha(0f).setDuration(110L).withEndAction {
            tv.text = text
            if (color != null) tv.setTextColor(color)
            tv.animate().alpha(endAlpha).setDuration(180L).start()
        }.start()
    }

    /** 双击防抖：500ms 内的重复点击直接忽略，避免连点开出两个页面。 */
    private val lastClick = java.util.WeakHashMap<View, Long>()

    fun clickOnce(v: View, block: () -> Unit) {
        val now = android.os.SystemClock.elapsedRealtime()
        val last = lastClick[v] ?: 0L
        if (now - last < 500L) return
        lastClick[v] = now
        pop(v)
        block()
    }

    /** 点击回弹：0.92 → 1。 */
    fun pop(v: View) {
        v.animate().cancel()
        v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80L).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(170L).start()
        }.start()
    }

    /** 覆盖层淡入 / 淡出，带 visibility 收尾。 */
    fun reveal(v: View, show: Boolean) {
        v.animate().cancel()
        if (show) {
            v.visibility = View.VISIBLE
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(180L).start()
        } else {
            v.animate().alpha(0f).setDuration(160L).withEndAction {
                v.visibility = View.GONE
            }.start()
        }
    }

    /** 平滑改 alpha（按钮可用/置灰）。 */
    fun fadeTo(v: View, a: Float) {
        v.animate().cancel()
        v.animate().alpha(a).setDuration(220L).start()
    }

    fun pauseAll(list: List<Animator>) { list.forEach { if (it.isRunning) it.pause() } }

    fun resumeAll(list: List<Animator>) { list.forEach { if (it.isPaused) it.resume() } }

    fun killAll(list: MutableList<Animator>) {
        list.forEach { it.cancel() }
        list.clear()
    }
}
