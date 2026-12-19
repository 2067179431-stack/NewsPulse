package com.newspulse.classic

import android.app.Activity
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 4.0.8：播放失败 / 需要用户决策时用的卡片。
 *
 * 4.0.10：从「固定白底深字」换成新版弹窗样式（和 ChoiceCard / Sheet 同一套）：
 * 20dp 圆角 + 描边 + 左上角 4dp 橙色色条 + 标题 + 竖排按钮，
 * 深浅主题自动跟随 Ui，不再是一张跟界面不搭的纯白卡；标题 / 原因 / 错误码 / 按钮文案原样保留。
 */
object WhiteCard {

    fun show(
        a: Activity,
        title: String,
        lines: List<String>,
        code: String = "",
        actions: List<Pair<String, () -> Unit>>
    ) {
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null

        fun dismiss() {
            val o = overlayRef ?: return
            o.isClickable = false
            o.isFocusable = false
            Ui.fadeOut(o, 150L) { (o.parent as? ViewGroup)?.removeView(o) }
        }

        val overlay = FrameLayout(a).apply {
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { dismiss() }
        }
        overlayRef = overlay

        val accent = Ui.ORANGE
        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(a, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                setMargins(Ui.dp(a, 20), 0, Ui.dp(a, 20), 0)
            }
            isClickable = true
        }

        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(android.view.View(a).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(a, 4), Ui.dp(a, 18)).apply {
                setMargins(0, 0, Ui.dp(a, 10), 0)
            }
            background = Ui.shape(a, accent, 0, 2)
        })
        head.addView(Ui.text(a, title, 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head)

        // 4.0.13：原因/说明放进限高滚动区，错误细节长时也能看到底部各操作按钮。
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        lines.filter { it.isNotBlank() }.forEachIndexed { i, line ->
            body.addView(Ui.text(a, line, 13f, Ui.SUB).apply {
                setLineSpacing(0f, 1.4f)
                setPadding(0, if (i == 0) Ui.dp(a, 10) else Ui.dp(a, 5), 0, 0)
            })
        }
        if (code.isNotBlank()) {
            body.addView(TextView(a).apply {
                text = code
                setTextColor(Ui.MUTED)
                textSize = 11.5f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 4))
            })
        }
        if (body.childCount > 0) {
            val dm = a.resources.displayMetrics
            val maxBodyH = (dm.heightPixels * 0.45f).toInt().coerceAtLeast(Ui.dp(a, 100))
            val w = (dm.widthPixels - Ui.dp(a, 40) - Ui.dp(a, 36)).coerceAtLeast(1)
            body.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            val h = body.measuredHeight.coerceIn(1, maxBodyH)
            card.addView(android.widget.ScrollView(a).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)
                addView(body)
            })
        }

        actions.forEachIndexed { index, (label, act) ->
            val primary = index == 0
            val btn: TextView = if (primary) V4.primaryButton(a, label) { }
            else V4.outlineButton(a, label) { }
            btn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(a, 46)
            ).apply { setMargins(0, Ui.dp(a, if (index == 0) 14 else 8), 0, 0) }
            btn.setOnClickListener {
                dismiss()
                try { act() } catch (t: Throwable) {
                    DebugLog.e("UI", "失败卡片按钮执行失败：" + label, t)
                }
            }
            card.addView(btn)
        }

        overlay.addView(card)
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 220L)
    }
}