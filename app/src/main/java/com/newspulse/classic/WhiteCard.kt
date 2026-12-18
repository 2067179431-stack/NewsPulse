package com.newspulse.classic

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 4.0.8：播放失败 / 需要用户决策时用的白色卡片。
 *
 * 不用系统 AlertDialog（黑底、样式跟应用完全不搭），
 * 固定白底深字，标题 + 原因 + 错误码 + 竖排按钮，深浅色模式都长一样。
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
            o.animate().alpha(0f).setDuration(150L).withEndAction {
                (o.parent as? ViewGroup)?.removeView(o)
            }.start()
        }

        val overlay = FrameLayout(a).apply {
            setBackgroundColor(0x88000000.toInt())
            isClickable = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { dismiss() }
        }
        overlayRef = overlay

        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(a, 0xFFFCFCFD.toInt(), 0xE5E7EB, 22, 1)
            setPadding(Ui.dp(a, 22), Ui.dp(a, 20), Ui.dp(a, 22), Ui.dp(a, 18))
            elevation = Ui.dp(a, 16).toFloat()
            isClickable = true
        }
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
            marginStart = Ui.dp(a, 26)
            marginEnd = Ui.dp(a, 26)
        }

        card.addView(TextView(a).apply {
            text = title
            setTextColor(0xFF111827.toInt())
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        lines.filter { it.isNotBlank() }.forEachIndexed { i, line ->
            card.addView(TextView(a).apply {
                text = line
                setTextColor(0xFF374151.toInt())
                textSize = 13.5f
                setLineSpacing(Ui.dp(a, 3).toFloat(), 1f)
                setPadding(0, if (i == 0) Ui.dp(a, 10) else Ui.dp(a, 6), 0, 0)
            })
        }
        if (code.isNotBlank()) {
            card.addView(TextView(a).apply {
                text = code
                setTextColor(0xFF6B7280.toInt())
                textSize = 11.5f
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 4))
            })
        }

        actions.forEachIndexed { index, (label, act) ->
            val primary = index == 0
            card.addView(TextView(a).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (primary) 0xFFFFFFFF.toInt() else 0xFF1F2937.toInt())
                background = if (primary)
                    Ui.shape(a, 0xFF2563EB.toInt(), 0, 14)
                else Ui.shape(a, 0x00000000, 0xD1D5DB, 14, 1)
                setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, Ui.dp(a, if (index == 0) 14 else 8), 0, 0) }
                setOnClickListener {
                    dismiss()
                    try { act() } catch (t: Throwable) {
                        DebugLog.e("UI", "白色卡片按钮执行失败：" + label, t)
                    }
                }
            })
        }

        overlay.addView(card, lp)
        host.addView(overlay)
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(160L).start()
        card.translationY = Ui.dp(a, 18).toFloat()
        card.animate().translationY(0f).setDuration(200L).start()
    }
}
