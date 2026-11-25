package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * 需要用户做选择的弹窗（后台播放 / 发现新版本）用这一套自绘卡片，
 * 不再用系统 AlertDialog。骨架沿用最初的 notice：彩色标题条 + 正文 +
 * 等宽感的小字，底部补一排按钮。级别只由边框/标题条颜色表达。
 *
 * 与 NoticeCard（无按钮、自动渐出）分开：这里不自动消失，必须点一下。
 */
object ChoiceCard {

    fun show(
        a: Activity, level: Int, title: String, lines: List<String>,
        actions: List<Pair<String, () -> Unit>>
    ) {
        // 有确认键的弹窗必须始终有可关闭的按钮；调用方没给就补一个。
        val realActions: List<Pair<String, () -> Unit>> =
            if (actions.isEmpty()) listOf("知道了" to { }) else actions
        // v3.5：盲聋触觉模式不渲染任何视觉弹窗，改成震动信号 + 摩斯摘要
        if (ModeUi.tactileOnly()) {
            ModeUi.tactileDialog(a, level, title, lines, realActions.map { it.first })
            return
        }
        val c = a as Context
        var overlayRef: FrameLayout? = null
        var hostRef: ViewGroup? = null
        val (start, end, headColor) = when (level) {
            SelfCheck.LEVEL_GREEN -> Triple(Ui.GREEN, 0xFF35D07F.toInt(), Ui.GREEN)
            SelfCheck.LEVEL_BLUE -> Triple(0xFF4A90FF.toInt(), Ui.CYAN, 0xFF4A90FF.toInt())
            SelfCheck.LEVEL_YELLOW -> Triple(Ui.YELLOW, 0xFFFFB300.toInt(), Ui.YELLOW)
            SelfCheck.LEVEL_ORANGE -> Triple(Ui.ORANGE, Ui.AMBER, Ui.ORANGE)
            else -> Triple(Ui.RED, 0xFFFF7043.toInt(), Ui.RED)
        }
        val (card, grad) = Ui.borderedBox(c, Ui.surface, start, end, borderDp = 3)
        val bodyBox = Ui.boxContent(card)

        bodyBox.addView(Ui.text(c, title, ModeUi.textSize(15f),
            A11y.onColor(headColor), true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(headColor)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })

        lines.forEach {
            bodyBox.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.TEXT).apply {
                setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
        }
        bodyBox.addView(Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 8))
            realActions.forEachIndexed { idx, (label, act) ->
                addView(Ui.text(c, ModeUi.actionLabel(label), ModeUi.textSize(13f),
                    Ui.ACCENT, true, Gravity.CENTER).apply {
                    minimumHeight = ModeUi.buttonHeight(c)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "$label，双击激活。"
                    background = Ui.rounded(Ui.cardAlt, Ui.DIVIDER, 8, Ui.dp(c, 1))
                    setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6))
                    layoutParams = LinearLayout.LayoutParams(0, ModeUi.buttonHeight(c), 1f).apply {
                        setMargins(if (idx == 0) 0 else Ui.dp(c, 6), 0, 0, 0)
                    }
                    setOnClickListener {
                        ModeUi.confirmBuzz(a)   // 长辈模式强震动确认
                        // v3.9：有确认键的弹窗，点按钮也要渐出再移除，不再硬切消失。
                        val ov = overlayRef
                        val h = hostRef
                        if (ov != null && h != null) {
                            Ui.fadeOut(ov, 240L) {
                                try { h.removeView(ov) } catch (_: Exception) { }
                            }
                        }
                        act()
                    }
                })
            }
        })

        val overlay = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // v3.8.32：恢复灰色垫底。之前被清成全透明，弹窗浮在页面上没有背板，
            // 深浅两套都该有一层半透灰把内容压下去。60% 黑，不挡读屏焦点。
            setBackgroundColor(0x99000000.toInt())
            val inner = FrameLayout.LayoutParams(
                Ui.dp(c, 320), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
            inner.setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0)
            addView(card, inner)
            elevation = 100f
            // v3.4.3：有确认键的弹窗，点屏幕任意位置不关闭。
            // isClickable 只用来吞掉穿透点击，避免误触到下面的页面。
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
        Ui.blinkBorder(card, grad, 1200L)
        Ui.fadeIn(overlay, 320L)
        A11y.announce(card, ModeUi.spokenAll(level, title, lines,
            realActions.map { it.first }) +
            "必须点下方按钮关闭，点屏幕其它位置不会关闭。")
    }
}
