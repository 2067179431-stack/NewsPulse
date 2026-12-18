package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * v3.4.3：直播页「更多操作」的专用 UI。
 *
 * 之前 ⋮ 点开是系统 AlertDialog 的 setItems 列表 —— 没有分组、没有说明、
 * 点击区域小、和整套自绘界面完全不是一套东西。现在换成自绘底部面板：
 * 遮罩 + 从底部滑入的圆角卡片 + 分组标题 + 56dp 大行 + 底部「关闭」确认键。
 *
 * 遵守弹窗规则：**有确认键就只能点确认键关闭**。
 * 遮罩吞掉点击但不关闭，返回键也被吞掉，必须点「关闭」或某一项。
 */
object MoreSheet {

    data class Item(
        val title: String,
        val hint: String = "",
        val act: () -> Unit
    )

    data class Group(val title: String, val items: List<Item>)

    fun show(a: Activity, title: String, groups: List<Group>, onClose: (() -> Unit)? = null) {
        // v3.5：盲聋触觉模式不渲染视觉面板，用震动播报分组与项数
        if (ModeUi.tactileOnly()) {
            val labels = groups.flatMap { g -> g.items.map { it.title } } + listOf("关闭")
            ModeUi.tactileDialog(a, SelfCheck.LEVEL_BLUE, title,
                groups.map { g -> "${g.title}，${g.items.size} 项" }, labels)
            return
        }
        val c = a as Context
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null

        val card = Ui.vertical(c).apply {
            background = Ui.rounded(Ui.surface, Ui.DIVIDER, 18, Ui.dp(c, 1))
            setPadding(0, 0, 0, Ui.dp(c, 12))
        }

        // 4.0.10：标题改成新版弹窗样式 —— 左上角 4dp 色条 + 标题，不再用旧版实色标题条
        card.addView(LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 6))
            contentDescription = "$title。下面是可用操作，向下滑动逐项查看。"
            addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                    setMargins(0, 0, Ui.dp(c, 10), 0)
                }
                background = Ui.shape(c, Ui.ACCENT, 0, 2)
            })
            addView(Ui.text(c, title, ModeUi.textSize(17f), Ui.TEXT, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })

        val listBox = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
        }
        groups.forEach { g ->
            listBox.addView(Ui.text(c, g.title, ModeUi.textSize(12f), Ui.MUTED, true).apply {
                setPadding(Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 6))
            })
            g.items.forEach { item ->
                val row = Ui.vertical(c).apply {
                    background = Ui.rounded(Ui.cardAlt, 0, 10)
                    setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
                    val lp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.setMargins(0, 0, 0, Ui.dp(c, 6))
                    layoutParams = lp
                    minimumHeight = Ui.dp(c, if (ModeUi.elder()) 64 else 56)
                    isClickable = true
                    isFocusable = true
                    contentDescription = (if (item.hint.isBlank()) item.title
                        else item.title + "。" + item.hint) + "。双击激活。"
                    setOnClickListener { v ->
                        Motion.pop(v)
                        dismissSheet(host, overlayRef)
                        item.act()
                    }
                }
                row.addView(Ui.text(c, item.title, ModeUi.textSize(15f), Ui.TEXT, true))
                if (item.hint.isNotBlank()) {
                    row.addView(Ui.text(c, item.hint, ModeUi.textSize(12f), Ui.SUB).apply {
                        setPadding(0, Ui.dp(c, 4), 0, 0)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    })
                }
                listBox.addView(row)
            }
        }

        // 底部确认键：唯一关闭入口之一
        val close = Ui.text(c, ModeUi.actionLabel("关闭"), ModeUi.textSize(16f),
            Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.rounded(Ui.accentFill, 0, 12)
            minimumHeight = Ui.dp(c, 56)
            isClickable = true
            isFocusable = true
            contentDescription = "关闭更多操作面板。双击关闭。"
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 56)
            )
            lp.setMargins(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8))
            layoutParams = lp
            setOnClickListener {
                ModeUi.confirmBuzz(a)
                dismissSheet(host, overlayRef)
                onClose?.invoke()
            }
        }
        listBox.addView(close)

        val scroll = ScrollView(c).apply {
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        // 最多占屏 75%，超了内部滚
        card.addView(scroll)

        val overlay = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // 4.0.10：和 ChoiceCard / Sheet 统一半透明灰黑遮罩
            setBackgroundColor(0x99000000.toInt())
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 24), Ui.dp(c, 12), Ui.dp(c, 16))
            addView(card, lp)
            elevation = 120f
            // 关键：遮罩只吞点击，绝不移除自己。有确认键的面板只能点按钮关。
            isClickable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, ev ->
                keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP
            }
        }
        overlayRef = overlay
        host.addView(overlay)

        // 从底部滑入 + 淡入
        card.translationY = Ui.dp(c, 220).toFloat()
        card.alpha = 0f
        if (Ui.Anim.enabled) {
            card.animate().translationY(0f).alpha(1f).setDuration(280L)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
            Ui.fadeIn(overlay, 220L)
        } else {
            card.translationY = 0f
            card.alpha = 1f
        }
        A11y.attach(a)
        A11y.announce(null, "已打开更多操作面板。$title。共 " +
            groups.sumOf { it.items.size } + " 个操作，底部有关闭按钮。向下滑动逐项收听。")
    }

    /** v3.8.5：底部面板滑出 + 淡出后才移除，不再点一下硬切消失。
     *  overlay 由 show() 传入 —— 上一版把它当 object 级字段取，
     *  但 overlayRef 是 show() 的局部变量，跨作用域导致 Unresolved reference。 */
    private fun dismissSheet(host: ViewGroup, overlay: FrameLayout?) {
        val ov = overlay ?: return
        val card = ov.getChildAt(0)
        if (Ui.Anim.enabled && card != null) {
            card.animate().translationY(Ui.dp(host.context, 220).toFloat())
                .alpha(0f).setDuration(220L).start()
        }
        Ui.fadeOut(ov, 220L) {
            try { host.removeView(ov) } catch (_: Exception) { }
        }
    }
}
