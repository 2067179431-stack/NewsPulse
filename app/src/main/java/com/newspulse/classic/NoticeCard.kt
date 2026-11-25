package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * v3.8.18：按「不要轻提示，恢复所有报错」恢复报错弹窗视觉。
 *
 * 自检五档（SelfCheck.notice）、8091~8095（ErrorDialogs）、资源包回执
 * （ResPack.present）共用这一份模板：彩色标题条 + 正文行 + 等宽小码 +
 * 渐变呼吸边框，无按钮无关叉，淡入 320 → 停留 3400 → 渐出 520。
 * v3.8.13 停用时只留读屏播报、没有渐出，现在键入键出都补回来。
 *
 * v3.8.13 的「黑色弹窗取消」仍然成立：遮罩改透明（不再是 0x66000000
 * 黑幕），卡片跟深浅主题；顶部那条浮层轻提示 NoteBar 继续停用，本文件不管它。
 * 盲聋兜底按规范不渲染任何弹窗，仍只走震动。
 */
object NoticeCard {

    private val main = Handler(Looper.getMainLooper())
    private const val TAG = "np_notice_card"

    fun show(
        a: Activity, level: Int, title: String, lines: List<String>,
        code: String, onGone: () -> Unit
    ) {
        val levelName = when (level) {
            SelfCheck.LEVEL_GREEN -> "恢复正常"
            SelfCheck.LEVEL_BLUE -> "不重要，轻"
            SelfCheck.LEVEL_YELLOW -> "重要，重"
            SelfCheck.LEVEL_ORANGE -> "特别重要，特别重"
            else -> "非常重要，无法预估"
        }
        val spokenAll = "提示弹窗，${levelName}级别。标题：${title}。" +
            lines.joinToString("。") + "。${A11y.spoken(code)}。" +
            "建议操作：按正文提示检查网络、补全内容或稍后重试；如需帮助，请在设置中打开「无障碍帮助」。"

        // 盲聋兜底：不渲染视觉，只走震动；节奏不变，保证分派链不乱
        if (ModeUi.tactileOnly()) {
            ModeUi.tactileNotice(a, level, title, lines + listOf(code))
            main.postDelayed({ onGone() }, 3400L)
            return
        }

        // Activity 已经结束时不渲染，但回调必须走，别把 8081→8084→8082 卡死
        if (a.isFinishing || a.isDestroyed) {
            onGone()
            return
        }
        val host = a.findViewById<ViewGroup>(android.R.id.content)
        if (host == null) {
            onGone()
            return
        }

        // 同一时刻只留最新一张，避免连弹叠好几层黑卡片
        try {
            host.findViewWithTag<View>(TAG)?.let { old ->
                (old.parent as? ViewGroup)?.removeView(old)
            }
        } catch (_: Exception) { }

        val c = a as Context
        val (start, end, headColor) = when (level) {
            SelfCheck.LEVEL_GREEN -> Triple(Ui.GREEN, 0xFF35D07F.toInt(), Ui.GREEN)
            SelfCheck.LEVEL_BLUE -> Triple(0xFF4A90FF.toInt(), Ui.CYAN, 0xFF4A90FF.toInt())
            SelfCheck.LEVEL_YELLOW -> Triple(Ui.YELLOW, 0xFFFFB300.toInt(), Ui.YELLOW)
            SelfCheck.LEVEL_ORANGE -> Triple(Ui.ORANGE, Ui.AMBER, Ui.ORANGE)
            else -> Triple(Ui.RED, 0xFFFF7043.toInt(), Ui.RED)
        }
        val headText = A11y.onColor(headColor)
        val center = level == SelfCheck.LEVEL_GREEN ||
            level == SelfCheck.LEVEL_ORANGE || level == SelfCheck.LEVEL_RED
        val textGravity = if (center) Gravity.CENTER else Gravity.LEFT

        val (card, grad) = Ui.borderedBox(c, Ui.surface, start, end, borderDp = 3)
        val cardBody = Ui.boxContent(card)
        cardBody.addView(Ui.text(c, title, ModeUi.textSize(15f), headText, true).apply {
            gravity = textGravity or Gravity.CENTER_VERTICAL
            setBackgroundColor(headColor)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 8))
        }
        lines.forEach {
            body.addView(Ui.text(c, it, ModeUi.textSize(13f), Ui.TEXT).apply {
                gravity = textGravity
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
        }
        body.addView(Ui.text(c, code, ModeUi.textSize(11f), Ui.SUB).apply {
            gravity = textGravity
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 12), 0, 0)
            layoutParams = lp
            typeface = android.graphics.Typeface.MONOSPACE
        })
        cardBody.addView(body)

        val overlay = FrameLayout(c).apply {
            tag = TAG
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            // 透明遮罩：v3.8.13 之后不再回来那层黑色半透明黑幕
            setBackgroundColor(0x00000000)
            // 吞掉点击：无按钮弹窗不得「点任意屏幕关闭」，也不穿透误触页面
            isClickable = true
            val inner = FrameLayout.LayoutParams(
                Ui.dp(c, 300), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
            inner.setMargins(Ui.dp(c, 24), 0, Ui.dp(c, 24), 0)
            addView(card, inner)
            elevation = 100f
        }
        card.contentDescription = if (ModeUi.elder())
            spokenAll + "这条提示不用点按钮，几秒后会自动消失。"
            else spokenAll
        ModeUi.hideDecor(card)
        card.isFocusable = true
        card.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES

        host.addView(overlay)
        A11y.announce(card, spokenAll)
        Ui.blinkBorder(card, grad, 1200L)
        Ui.fadeIn(overlay, 320L)
        main.postDelayed({
            Ui.fadeOut(overlay, 520L) {
                try { (overlay.parent as? ViewGroup)?.removeView(overlay) }
                catch (_: Exception) { }
                onGone()
            }
        }, 3400L)
    }
}
