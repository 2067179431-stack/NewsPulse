package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * v3.8.29 带加载条 / 下载条的弹窗。
 *
 * 「正在连接至伺服器…」「正在下载…」「下载完成，正在安装…」全程只用这一张卡，
 * 靠 message()/lines()/progress() 改内容，不重新弹窗 —— 上一轮刚修的重复动画不许回来。
 *
 * 视觉沿用 ChoiceCard / NoticeCard 那套骨架（彩色标题条 + 渐变呼吸边框 + 透明遮罩），
 * 深浅跟 Ui.surface / Ui.TEXT；盲聋兜底不渲染视觉，只走读屏与震动。
 */
object ProgressCard {

    private const val TAG = "np_progress_card"
    private val main = Handler(Looper.getMainLooper())

    interface Handle {
        fun message(msg: String)
        fun lines(items: List<String>)
        fun determinate(on: Boolean)
        fun progress(p: Int)
        /** 转报错：本卡渐出后接 ErrorDialogs（橙），不叠两层。 */
        fun finish(title: String, code: String, items: List<String>)
        fun dismiss()
    }

    /** 盲聋 / Activity 已结束时的空实现：流程照样跑完，只是没有视觉。 */
    private class Noop(private val a: Activity) : Handle {
        override fun message(msg: String) { A11y.announce(null, msg) }
        override fun lines(items: List<String>) { A11y.announce(null, items.joinToString("。")) }
        override fun determinate(on: Boolean) { }
        override fun progress(p: Int) { }
        override fun finish(title: String, code: String, items: List<String>) {
            ErrorDialogs.show(a, code, title, items.joinToString("\n"))
        }
        override fun dismiss() { }
    }

    private class Visual(
        private val a: Activity,
        private val host: ViewGroup,
        private val overlay: FrameLayout,
        private val card: FrameLayout,
        private val titleView: TextView,
        private val bodyBox: LinearLayout,
        private val bar: ProgressBar,
        private val grad: GradientDrawable
    ) : Handle {
        private var closed = false

        override fun message(msg: String) {
            if (closed) return
            main.post {
                titleView.text = msg
                A11y.announce(titleView, msg)
            }
        }

        override fun lines(items: List<String>) {
            if (closed) return
            val c = a as Context
            main.post {
                bodyBox.removeAllViews()
                items.forEach {
                    bodyBox.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.TEXT).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    })
                }
            }
        }

        override fun determinate(on: Boolean) {
            if (closed) return
            main.post {
                bar.isIndeterminate = !on
                if (on) bar.progress = 0
            }
        }

        override fun progress(p: Int) {
            if (closed) return
            main.post {
                bar.isIndeterminate = false
                bar.progress = p.coerceIn(0, 100)
            }
        }

        override fun finish(title: String, code: String, items: List<String>) {
            if (closed) return
            closed = true
            main.post {
                Ui.fadeOut(overlay, 240L) {
                    try { host.removeView(overlay) } catch (e: Exception) { }
                    ErrorDialogs.show(a, code, title, items.joinToString("\n"))
                }
            }
        }

        override fun dismiss() {
            if (closed) return
            closed = true
            main.post {
                Ui.fadeOut(overlay, 520L) {
                    try { host.removeView(overlay) } catch (e: Exception) { }
                }
            }
        }
    }

    fun show(a: Activity, title: String, items: List<String>, determinate: Boolean = false): Handle {
        if (ModeUi.tactileOnly() || a.isFinishing || a.isDestroyed) return Noop(a)
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return Noop(a)
        try {
            host.findViewWithTag<View>(TAG)?.let { old ->
                (old.parent as? ViewGroup)?.removeView(old)
            }
        } catch (e: Exception) { }

        val c = a as Context
        val start = 0xFF4A90FF.toInt()
        val end = Ui.CYAN
        val headColor = 0xFF4A90FF.toInt()
        val (card, grad) = Ui.borderedBox(c, Ui.surface, start, end, borderDp = 3)
        val box = Ui.boxContent(card)

        val titleView = Ui.text(c, title, ModeUi.textSize(15f), A11y.onColor(headColor), true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(headColor)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(titleView)

        val bodyBox = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 4))
        }
        items.forEach {
            bodyBox.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.TEXT).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
        }
        box.addView(bodyBox)

        val barWrap = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = !determinate
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 8)
            )
        }
        barWrap.addView(bar)
        box.addView(barWrap)

        val overlay = FrameLayout(c).apply {
            tag = TAG
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // v3.8.32：与 ChoiceCard 同一份灰色垫底，进度弹窗不再裸浮。
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            val inner = FrameLayout.LayoutParams(
                Ui.dp(c, 320), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
            inner.setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0)
            addView(card, inner)
            elevation = 100f
        }
        host.addView(overlay)
        Ui.blinkBorder(card, grad, 1200L)
        Ui.fadeIn(overlay, 320L)
        A11y.announce(card, title + "。" + items.joinToString("。"))
        return Visual(a, host, overlay, card, titleView, bodyBox, bar, grad)
    }
}
