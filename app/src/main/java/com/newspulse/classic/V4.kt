package com.newspulse.classic

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 拾闻 4.0 设计系统（V4）。
 *
 * 统一色板来自 Ui（深色 #0B0E14 / 卡片 #121722 + 1px 描边 / 主色 #3B7BF0），
 * 本文件只放 4.0 版式的通用积木：顶栏、筛选胶囊、底栏、卡片、分组行、图标盒。
 */
object V4 {

    /** 按钮文字单独受「按钮字号」滑块影响，同时仍吃全局字号倍率。 */
    fun btnSize(size: Float): Float {
        val user = try { Prefs.btnFontPercent() / 100f } catch (_: Exception) { 1f }
        val font = try { Prefs.fontPercent() / 100f } catch (_: Exception) { 1f }
        return size * user / font
    }

    fun btnText(c: Context, s: String, size: Float = 14f, color: Int = Ui.WHITE, bold: Boolean = true): TextView =
        Ui.text(c, s, btnSize(size), color, bold, Gravity.CENTER)

    /** 4.0 二级页顶栏：‹ 返回 + 标题 + 可选右侧控件。 */
    fun topBar(
        c: Context, title: String, onBack: (() -> Unit)? = null,
        right: (LinearLayout.() -> Unit)? = null
    ): LinearLayout = Ui.horizontal(c).apply {
        setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
        if (onBack != null) {
            addView(backChip(c, onBack).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 38)
                ).apply { setMargins(0, 0, Ui.dp(c, 10), 0) }
            })
        }
        addView(Ui.text(c, title, 20f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
        })
        right?.invoke(this)
    }

    fun backChip(c: Context, onClick: () -> Unit): TextView =
        btnText(c, "‹ 返回", 13.5f, Ui.TEXT, false).apply {
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 11), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "返回上一页"
            setOnClickListener { Motion.pop(this); onClick() }
        }

    fun iconButton(c: Context, symbol: String, desc: String, color: Int = Ui.TEXT, onClick: () -> Unit): TextView =
        Ui.text(c, symbol, 19f, color, false, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38))
            isClickable = true
            isFocusable = true
            contentDescription = desc
            background = Ui.shape(c, 0x00000000, 0, 19)
            setOnClickListener { Motion.pop(this); onClick() }
        }

    /** 筛选胶囊：选中态实心蓝，未选中透明底描边。 */
    fun chip(c: Context, label: String, active: Boolean, onClick: () -> Unit): TextView =
        btnText(c, label, 13.5f, if (active) Ui.WHITE else Ui.SUB, active).apply {
            background = if (active) Ui.shape(c, Ui.accentFill, 0, 18)
            else Ui.shape(c, 0x00000000, Ui.STROKE, 18, 1)
            setPadding(Ui.dp(c, 15), Ui.dp(c, 7), Ui.dp(c, 15), Ui.dp(c, 7))
            gravity = Gravity.CENTER
            minHeight = Ui.dp(c, 34)
            isClickable = true
            isFocusable = true
            contentDescription = if (active) "$label，已选中" else label
            setOnClickListener { Motion.pop(this); onClick() }
        }

    /** 横向可滚动的胶囊行。 */
    fun chipRow(c: Context, items: List<String>, selected: String, onPick: (String) -> Unit): android.widget.HorizontalScrollView {
        val row = Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 2), Ui.dp(c, 12), Ui.dp(c, 2))
        }
        items.forEachIndexed { i, label ->
            row.addView(chip(c, label, label == selected) { onPick(label) }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, uiHeight(c)
                ).apply { setMargins(0, 0, if (i < items.lastIndex) Ui.dp(c, 8) else 0, 0) }
            })
        }
        return android.widget.HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(row)
        }
    }

    private fun uiHeight(c: Context): Int = Ui.dp(c, 36)

    /** 4.0 卡片容器：圆角 16、1px 描边、无阴影。 */
    fun card(c: Context, pad: Int = 14, marginH: Int = 12, marginV: Int = 6): LinearLayout =
        Ui.vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, marginH), Ui.dp(c, marginV), Ui.dp(c, marginH), Ui.dp(c, marginV)) }
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
            setPadding(Ui.dp(c, pad), Ui.dp(c, pad), Ui.dp(c, pad), Ui.dp(c, pad))
        }

    /** 图标底盒：带淡色底的圆角方块。 */
    fun iconBox(c: Context, symbol: String, color: Int = Ui.ACCENT, size: Int = 44): TextView {
        val fill = Color.argb(30, Color.red(color), Color.green(color), Color.blue(color))
        return Ui.text(c, symbol, (size * 0.42f), color, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size))
            background = Ui.shape(c, fill, 0, 12)
            gravity = Gravity.CENTER
        }
    }

    /** 绑定式分组行：图标盒 + 标题/副标题 + 右侧文本或箭头。 */
    fun row(
        c: Context, title: String, sub: String = "", symbol: String = "",
        symbolColor: Int = Ui.ACCENT, rightText: String = "", danger: Boolean = false,
        onClick: (() -> Unit)? = null
    ): LinearLayout = Ui.horizontal(c).apply {
        // 行必须占满卡片宽度，否则右侧空白区点不到，像按钮失灵
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
        minimumHeight = Ui.dp(c, 54)
        isClickable = onClick != null
        isFocusable = onClick != null
        if (symbol.isNotBlank()) {
            addView(iconBox(c, symbol, symbolColor, 38).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 38), Ui.dp(c, 38)).apply {
                    setMargins(0, 0, Ui.dp(c, 12), 0)
                }
            })
        }
        val col = Ui.vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        col.addView(Ui.text(c, title, 15.5f, if (danger) Ui.DANGER else Ui.TEXT, true,
            Gravity.CENTER_VERTICAL))
        if (sub.isNotBlank()) {
            col.addView(Ui.text(c, sub, 11.5f, Ui.SUB).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, Ui.dp(c, 3), 0, 0) }
                layoutParams = lp
            })
        }
        addView(col)
        if (rightText.isNotBlank()) {
            addView(Ui.text(c, rightText, 12.5f, if (danger) Ui.DANGER else Ui.SUB, false,
                Gravity.CENTER_VERTICAL).apply {
                setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 4), 0)
            })
        }
        if (onClick != null) {
            addView(Ui.text(c, "›", 19f, Ui.MUTED, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 4), 0, 0, 0)
            })
            setOnClickListener { Motion.clickOnce(this) { onClick() } }
            A11y.tag(this, title + if (sub.isNotBlank()) "，$sub" else "" + "，双击进入")
        }
    }

    /** 独立成卡的设置行。 */
    fun cardRow(
        c: Context, title: String, sub: String = "", symbol: String = "",
        symbolColor: Int = Ui.ACCENT, rightText: String = "", danger: Boolean = false,
        onClick: (() -> Unit)? = null
    ): LinearLayout = row(c, title, sub, symbol, symbolColor, rightText, danger, onClick).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4)) }
        background = Ui.shape(c, Ui.surface, Ui.STROKE, 14, 1)
    }

    /** 主按钮：蓝底白字。 */
    fun primaryButton(c: Context, label: String, onClick: () -> Unit): TextView =
        btnText(c, label, 14.5f, Ui.WHITE, true).apply {
            background = Ui.shape(c, Ui.accentFill, 0, 12)
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12))
            minHeight = Ui.dp(c, 46)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { Motion.pop(this); onClick() }
        }

    /** 次按钮：描边。 */
    fun outlineButton(c: Context, label: String, onClick: () -> Unit): TextView =
        btnText(c, label, 14.5f, Ui.TEXT, false).apply {
            background = Ui.shape(c, 0x00000000, Ui.STROKE, 12, 1)
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12))
            minHeight = Ui.dp(c, 46)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { Motion.pop(this); onClick() }
        }

    fun badge(c: Context, label: String, bg: Int, fg: Int = Ui.WHITE, size: Float = 10f): TextView =
        Ui.text(c, label, size, fg, true, Gravity.CENTER).apply {
            background = Ui.shape(c, bg, 0, 6)
            setPadding(Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 2))
            includeFontPadding = false
        }

    fun dot(c: Context, color: Int, size: Int = 7): View = View(c).apply {
        background = Ui.shape(c, color, 0, size)
        layoutParams = LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size))
    }

    fun line(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
        ).apply { setMargins(Ui.dp(c, 16), Ui.dp(c, 4), Ui.dp(c, 16), Ui.dp(c, 4)) }
    }

    fun mono(c: Context, s: String, size: Float, color: Int): TextView =
        Ui.text(c, s, size, color).apply { typeface = Typeface.MONOSPACE }

    /** 底部四栏导航：首页 / 直播 / 爆料 / 我的。 */
    fun bottomNav(
        c: Context, current: String,
        onPick: (String) -> Unit
    ): LinearLayout = Ui.horizontal(c).apply {
        setBackgroundColor(Ui.pageBg)
        gravity = Gravity.CENTER
        setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8))
        val items = listOf(
            Triple("home", "⌂", "首页"),
            Triple("live", "◉", "直播"),
            Triple("tip", "✎", "爆料"),
            Triple("mine", "◉", "我的")
        )
        items.forEach { (id, sym, label) ->
            val active = id == current
            val col = Ui.vertical(c).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                isClickable = true
                isFocusable = true
                setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 4))
                setOnClickListener { Motion.pop(this); onPick(id) }
                contentDescription = "$label${if (active) "，当前选中" else ""}"
            }
            col.addView(Ui.text(c, if (id == "home") "⌂" else if (id == "live") "▣" else if (id == "tip") "✎" else "☺",
                17f, if (active) Ui.ACCENT else Ui.MUTED, active, Gravity.CENTER))
            col.addView(Ui.text(c, label, 11.5f, if (active) Ui.ACCENT else Ui.MUTED, active, Gravity.CENTER).apply {
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, Ui.dp(c, 2), 0, 0) }
                layoutParams = lp
            })
            addView(col)
        }
    }

    /** 支持闪烁的「NEW」徽标；关闭动画时保持常亮。 */
    fun blinkTag(c: Context, label: String, color: Int = 0xFFFF7A45.toInt()): TextView =
        badge(c, label, color, Ui.WHITE, 9f).apply {
            Ui.blink(this, 900L)
            contentDescription = "新功能"
        }
}