package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * 头像大图预览（4.0.11：墙纸功能已移除，只保留头像）。
 * 新版弹窗样式：半透明遮罩 + 20dp 圆角卡片 + 4dp 色条标题 + 居中大头像；
 * 点遮罩 / 卡片 / 返回键都能关闭，带淡入淡出，不再用系统 AlertDialog。
 */
object MediaPreview {

    fun show(c: Context, which: String = "avatar") {
        val a = c as? Activity ?: return
        if (a.isFinishing || a.isDestroyed) return
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null
        var closed = false

        fun dismiss() {
            if (closed) return
            closed = true
            val o = overlayRef ?: return
            o.isClickable = false
            Ui.fadeOut(o, 160L) { try { (o.parent as? ViewGroup)?.removeView(o) } catch (_: Exception) { } }
        }

        val overlay = FrameLayout(a).apply {
            setBackgroundColor(0xE6000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusableInTouchMode = true
            setOnClickListener { dismiss() }
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    dismiss(); true
                } else false
            }
        }
        overlayRef = overlay

        val card = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(a, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 16))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { setMargins(Ui.dp(a, 24), 0, Ui.dp(a, 24), 0) }
            isClickable = true
            setOnClickListener { dismiss() }
        }

        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(android.view.View(a).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(a, 4), Ui.dp(a, 18)).apply {
                setMargins(0, 0, Ui.dp(a, 10), 0)
            }
            background = Ui.shape(a, Ui.ACCENT, 0, 2)
        })
        head.addView(Ui.text(a, "头像大图", 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(Ui.text(a, "点击关闭", 11.5f, Ui.MUTED))
        card.addView(head)

        val iv = ImageView(a).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val bmp = try { Account.customAvatar() } catch (_: Exception) { null }
            if (bmp != null) setImageBitmap(bmp)
            else setImageResource(Account.avatarRes(Prefs.avatarPreset()))
            contentDescription = "头像大图，点击关闭"
            layoutParams = LinearLayout.LayoutParams(Ui.dp(a, 240), Ui.dp(a, 240)).apply {
                setMargins(0, Ui.dp(a, 14), 0, 0)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener { dismiss() }
        }
        card.addView(iv)

        overlay.addView(card)
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 200L)
        A11y.announce(card, "头像大图。点击任意位置关闭。")
    }
}
