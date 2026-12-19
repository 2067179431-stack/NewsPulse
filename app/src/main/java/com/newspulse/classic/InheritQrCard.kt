package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** 4.0.12：账户页「继承至另一部设备」弹出的二维码卡片（新设备扫码 / 写 NFC 卡共用同一个码）。 */
object InheritQrCard {

    fun show(
        a: Activity,
        uri: String,
        code: String,
        onRefresh: () -> Unit,
        onWriteNfc: () -> Unit
    ) {
        val c = a as Context
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null

        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { setMargins(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0) }
            setOnClickListener { }
        }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                setMargins(0, 0, Ui.dp(c, 10), 0)
            }
            background = Ui.shape(c, Ui.ACCENT, 0, 2)
        })
        head.addView(Ui.text(c, "继承至另一部设备", 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head)

        card.addView(Ui.text(c,
            "用新设备在登录页选择「QR 码反扫」扫描下面二维码；也可写入 NFC 卡后在新设备使用「NFC 读卡登录」。继承后新设备可设置 4~6 位数字登录密码。需要连接在线服务，此码 3 分钟内有效且只能使用一次。",
            12.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 10), 0, 0)
            setLineSpacing(0f, 1.35f)
        })

        val qrBox = FrameLayout(c).apply {
            background = Ui.shape(c, 0xFFFFFFFF.toInt(), 0, 14)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 244), Ui.dp(c, 244)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, Ui.dp(c, 14), 0, 0)
            }
        }
        val bmp: Bitmap? = QrCode.bitmap(uri, Ui.dp(c, 224))
        if (bmp != null) {
            qrBox.addView(ImageView(c).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(bmp)
                contentDescription = "旧账号继承二维码"
            })
        } else {
            qrBox.addView(Ui.text(c, "二维码生成失败，请刷新重试", 12f, Ui.DANGER, false, Gravity.CENTER).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
                )
            })
        }
        card.addView(qrBox)

        card.addView(Ui.text(c, "继承码：${code.take(12)}…", 11f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
        })

        fun actBtn(label: String, primary: Boolean, act: () -> Unit): View {
            val b = if (primary) V4.primaryButton(c, label) { } else V4.outlineButton(c, label) { }
            b.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
            b.setOnClickListener { act() }
            return b
        }
        fun dismiss() {
            val ov = overlayRef ?: return
            ov.isClickable = false; ov.isFocusable = false
            Ui.fadeOut(ov, 150L) { try { host.removeView(ov) } catch (_: Exception) { } }
        }
        card.addView(actBtn("写入 NFC 卡", true) { dismiss(); onWriteNfc() })
        card.addView(actBtn("刷新二维码", false) { dismiss(); onRefresh() })
        card.addView(actBtn("关闭", false) { dismiss() })

        val overlay = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x99000000.toInt())
            addView(card)
            elevation = 100f
            isClickable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    dismiss(); true
                } else false
            }
        }
        overlayRef = overlay
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 220L)
    }
}
