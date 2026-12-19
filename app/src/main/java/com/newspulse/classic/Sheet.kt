package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * 4.0.5 统一弹窗（底部卡片式）。
 *
 * 旧版弹窗混着系统 AlertDialog、彩色标题条、方角卡片三套样式，
 * 4.0 之后统一成这一套：半透明遮罩 + 20dp 圆角卡片 + 描边 + 大按钮，
 * 深色/浅色都跟着 Ui 走，读屏也能整块读出来。
 */
object Sheet {

    /**
     * @param actions 按钮标签 → 回调；回调参数是输入框内容（没有输入框时为空串）
     *                第一个按钮是主按钮（实心蓝），其余描边。
     */
    fun show(
        a: Activity,
        title: String,
        lines: List<String> = emptyList(),
        input: Boolean = false,
        inputHint: String = "",
        inputValue: String = "",
        mask: Boolean = false,
        number: Boolean = false,
        cancelable: Boolean = true,
        actions: List<Pair<String, (String) -> Unit>>
    ) {
        val c = a as Context
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null

        val overlay = FrameLayout(c).apply {
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val sheet = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply { setMargins(Ui.dp(c, 10), 0, Ui.dp(c, 10), Ui.dp(c, 12)) }
            setOnClickListener { }   // 吞掉点击，避免点内容穿透到遮罩
        }

        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                setMargins(0, 0, Ui.dp(c, 10), 0)
            }
            background = Ui.shape(c, Ui.ACCENT, 0, 2)
        })
        head.addView(Ui.text(c, title, 18f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        sheet.addView(head)

        lines.forEachIndexed { i, line ->
            sheet.addView(Ui.text(c, line, 13f, Ui.SUB).apply {
                setLineSpacing(0f, 1.35f)
                setPadding(0, if (i == 0) Ui.dp(c, 10) else Ui.dp(c, 4), 0, 0)
            })
        }

        var edit: EditText? = null
        if (input) {
            edit = EditText(c).apply {
                hint = inputHint
                setText(inputValue)
                setSelection(text.length)
                textSize = 15f
                setTextColor(Ui.TEXT)
                setHintTextColor(Ui.MUTED)
                setSingleLine(true)
                background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 12, 1)
                setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
                if (number) {
                    inputType = if (mask)
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    else InputType.TYPE_CLASS_NUMBER
                } else if (mask) {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, Ui.dp(c, 12), 0, 0) }
            }
            sheet.addView(edit)
        }

        overlay.addView(sheet)

        actions.forEachIndexed { i, (label, act) ->
            val btn = if (i == 0) V4.primaryButton(c, label) { } else V4.outlineButton(c, label) { }
            btn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(0, Ui.dp(c, 10), 0, 0) }
            btn.setOnClickListener {
                val text = edit?.text?.toString().orEmpty()
                dismiss(host, overlayRef, sheet)
                act(text)
            }
            sheet.addView(btn)
        }

        overlayRef = overlay
        if (cancelable) {
            overlay.setOnClickListener { dismiss(host, overlayRef, sheet) }
            overlay.isFocusableInTouchMode = true
            overlay.setOnKeyListener { _, keyCode, ev ->
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP) {
                    dismiss(host, overlayRef, sheet); true
                } else false
            }
        }
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.slideUpIn(sheet, 44, 220L)
        A11y.announce(sheet, "弹窗：$title。" +
            (if (lines.isNotEmpty()) lines.joinToString("。") + "。" else "") +
            actions.joinToString("，") { it.first } + "。")
    }

    private fun dismiss(host: ViewGroup, overlay: FrameLayout?, card: LinearLayout? = null) {
        val ov = overlay ?: return
        // 立刻失能，退场动画期间不再拦截点击
        ov.isClickable = false
        ov.isFocusable = false
        if (Ui.Anim.enabled && card != null && card.parent != null) {
            card.animate().cancel()
            Ui.slideDownOut(card, 40, 150L)
            ov.animate().cancel()
            ov.animate().alpha(0f).setDuration(150L)
                .withEndAction { try { host.removeView(ov) } catch (_: Exception) { } }
                .start()
        } else {
            try { host.removeView(ov) } catch (_: Exception) { }
        }
    }
}