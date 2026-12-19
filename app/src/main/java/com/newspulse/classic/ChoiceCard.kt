package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 选择类弹窗（后台播放 / 发现新版本 / 二次确认）。
 *
 * 4.0.5 起统一成新版视觉：20dp 圆角卡片、无彩色标题条，
 * 用左上角一条 4dp 的色条 + 标题表达级别，按钮统一走 V4 的实心/描边。
 * 内容短就直接看，长了用卡片内滚动。
 */
object ChoiceCard {

    fun show(
        a: Activity, level: Int, title: String, lines: List<String>,
        actions: List<Pair<String, () -> Unit>>
    ) {
        val realActions: List<Pair<String, () -> Unit>> =
            if (actions.isEmpty()) listOf("知道了" to { }) else actions
        if (ModeUi.tactileOnly()) {
            ModeUi.tactileDialog(a, level, title, lines, realActions.map { it.first })
            return
        }
        val c = a as Context
        var overlayRef: FrameLayout? = null
        var hostRef: ViewGroup? = null

        val accent = when (level) {
            SelfCheck.LEVEL_GREEN -> Ui.OK
            SelfCheck.LEVEL_BLUE -> Ui.ACCENT
            SelfCheck.LEVEL_YELLOW -> Ui.WARN
            SelfCheck.LEVEL_ORANGE -> Ui.ORANGE
            else -> Ui.DANGER
        }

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
        head.addView(android.view.View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                setMargins(0, 0, Ui.dp(c, 10), 0)
            }
            background = Ui.shape(c, accent, 0, 2)
        })
        head.addView(Ui.text(c, title, 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head)

        // 4.0.13：长文案放卡片内滚动并限制高度，避免卡片超过屏幕把按钮顶出屏幕点不到。
        if (lines.isNotEmpty()) {
            val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            lines.forEachIndexed { i, line ->
                body.addView(Ui.text(c, line, 13f, Ui.SUB).apply {
                    setLineSpacing(0f, 1.4f)
                    setPadding(0, if (i == 0) Ui.dp(c, 10) else Ui.dp(c, 5), 0, 0)
                })
            }
            val dm = c.resources.displayMetrics
            val maxBodyH = (dm.heightPixels * 0.50f).toInt().coerceAtLeast(Ui.dp(c, 120))
            val w = (dm.widthPixels - Ui.dp(c, 40) - Ui.dp(c, 36)).coerceAtLeast(1)
            body.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            val h = body.measuredHeight.coerceIn(1, maxBodyH)
            card.addView(android.widget.ScrollView(c).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h)
                addView(body)
            })
        }

        // 4.0.13：3 个及以上选项改为竖排整行按钮，避免横排挤成一团点不准。
        val verticalActions = realActions.size > 2
        val actionsBox = LinearLayout(c).apply {
            orientation = if (verticalActions) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(0, Ui.dp(c, 14), 0, 0)
        }
        realActions.forEachIndexed { idx, (label, act) ->
            val primary = idx == realActions.lastIndex
            val btn: TextView = if (primary) V4.primaryButton(c, ModeUi.actionLabel(label)) { }
            else V4.outlineButton(c, ModeUi.actionLabel(label)) { }
            btn.layoutParams = if (verticalActions) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
                ).apply { setMargins(0, if (idx == 0) 0 else Ui.dp(c, 8), 0, 0) }
            } else {
                LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f).apply {
                    setMargins(if (idx == 0) 0 else Ui.dp(c, 8), 0, 0, 0)
                }
            }
            btn.setOnClickListener {
                ModeUi.confirmBuzz(a)
                val ov = overlayRef
                val h = hostRef
                if (ov != null && h != null) {
                    ov.isClickable = false
                    ov.isFocusable = false
                    Ui.fadeOut(ov, 160L) { try { h.removeView(ov) } catch (_: Exception) { } }
                }
                act()
            }
            actionsBox.addView(btn)
        }
        card.addView(actionsBox)

        val overlay = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0x99000000.toInt())
            addView(card)
            elevation = 100f
            isClickable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, ev ->
                keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP
            }
        }
        val host = a.findViewById<ViewGroup>(android.R.id.content)
        overlayRef = overlay
        hostRef = host
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 220L)
        A11y.announce(card, ModeUi.spokenAll(level, title, lines,
            realActions.map { it.first }) + "点下方按钮关闭。")
    }
}