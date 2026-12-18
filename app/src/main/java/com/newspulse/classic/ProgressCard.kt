package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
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
 * 4.0.10：视觉换成新版弹窗样式（和 ChoiceCard / Sheet 同一套）：
 * 20dp 圆角卡片 + 描边 + 左上角 4dp 蓝色色条 + 标题，
 * 不再用旧版的彩色实色标题条和渐变呼吸边框；遮罩统一半透明灰黑。
 * 盲聋兜底不渲染视觉，只走读屏与震动。
 */
object ProgressCard {

    private const val TAG = "np_progress_card"
    private val main = Handler(Looper.getMainLooper())

    interface Handle {
        fun message(msg: String)
        fun lines(items: List<String>)
        fun determinate(on: Boolean)
        fun progress(p: Int)
        /** 转报错：本卡渐出后接 ErrorDialogs（旧弹窗样式），不叠两层。 */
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
        private val titleView: TextView,
        private val bodyBox: LinearLayout,
        private val bar: ProgressBar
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
                    bodyBox.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.SUB).apply {
                        setLineSpacing(0f, 1.35f)
                        setPadding(0, Ui.dp(c, 4), 0, 0)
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
        val accent = Ui.ACCENT

        // 新版骨架：20dp 圆角 + 描边 + 左上角 4dp 色条 + 标题
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0) }
        }

        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                setMargins(0, 0, Ui.dp(c, 10), 0)
            }
            background = Ui.shape(c, accent, 0, 2)
        })
        val titleView = Ui.text(c, title, ModeUi.textSize(17f), Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        head.addView(titleView)
        card.addView(head)

        val bodyBox = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 6), 0, 0) }
        items.forEach {
            bodyBox.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.SUB).apply {
                setLineSpacing(0f, 1.35f)
                setPadding(0, Ui.dp(c, 4), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
        }
        card.addView(bodyBox)

        val barWrap = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(c, 14), 0, Ui.dp(c, 4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = !determinate
            progressTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 8)
            )
        }
        barWrap.addView(bar)
        card.addView(barWrap)

        val overlay = FrameLayout(c).apply {
            tag = TAG
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            addView(card)
            elevation = 100f
        }
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 220L)
        A11y.announce(card, title + "。" + items.joinToString("。"))
        return Visual(a, host, overlay, titleView, bodyBox, bar)
    }
}