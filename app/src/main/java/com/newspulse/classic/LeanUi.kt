package com.newspulse.classic

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 减法 UI（借鉴网易云设置页）：大块半透明分组、偏大偏粗白字、右侧一个细箭头、
 * 无左图标、无成片副标题、无行分隔线、无彩色大色块，靠留白分组。
 *
 * 安卓 6~9 没有系统实时模糊，也不新增依赖，所以用极淡的半透明叠层模拟毛玻璃质感，
 * 底色仍是全站深色。
 */
object LeanUi {

    /** 全部走 Ui 的动态色板，昼夜两套自动跟随，不再写死深底白字。 */
    private val GLASS: Int get() = if (Ui.night) 0x14FFFFFF.toInt() else 0x0A000000.toInt()
    private val ARROW: Int get() = Ui.SUB
    private val GROUP_TITLE: Int get() = Ui.SUB
    val actionGreen: Int get() = if (Ui.night) Ui.GREEN else 0xFF15803D.toInt()
    fun glassFill(): Int = if (Ui.night) 0x14FFFFFF.toInt() else 0x0A000000.toInt()
    private val LINK: Int get() = Ui.BRAND_TEXT

    fun page(c: Context): LinearLayout = Ui.vertical(c).apply {
        setBackgroundColor(Ui.WINDOW)
        setPadding(0, 0, 0, Ui.dp(c, 28))
    }

    /** 分组标题：极小灰字，只靠它和留白分组，不加任何容器。 */
    fun groupTitle(c: Context, title: String): TextView =
        Ui.text(c, title, 11f, GROUP_TITLE, true).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 4))
            layoutParams = lp
        }

    /** 半透明分组块：圆角、无描边、无分隔线。 */
    fun group(c: Context): LinearLayout = Ui.vertical(c).apply {
        background = GradientDrawable().apply {
            setColor(GLASS)
            cornerRadius = Ui.dp(c, 14).toFloat()
        }
        setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4))
        layoutParams = lp
    }

    /** 一行：偏大偏粗白字 + 可选状态小字 + 右侧细箭头。无左图标、无分隔线。 */
    fun row(c: Context, label: String, value: String = "", onClick: () -> Unit): LinearLayout =
        Ui.horizontal(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 54)
            )
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0)
            setOnClickListener { onClick() }
            // v1.0 3.5：列表项完整朗读
            A11y.tag(this, Talk.settingRow(label, value))
            addView(Ui.text(c, label, 16f, Ui.TEXT, true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            if (value.isNotBlank()) {
                addView(Ui.text(c, value, 12f, Ui.SUB, false, Gravity.END))
            }
            addView(Ui.text(c, "  ›", 17f, ARROW))
        }

    /**
     * 可切换的设置行：副标题由 state() 现算，点完立刻就地刷新，
     * 不再依赖那条永远看不见的 toast。与 row 视觉完全一致。
     */
    fun switchRow(
        c: Context, label: String, state: () -> String, onToggle: () -> Unit
    ): LinearLayout = Ui.horizontal(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 54)
        )
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0)
        addView(Ui.text(c, label, 16f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        val sub = Ui.text(c, state(), 12f, Ui.SUB, false, Gravity.END)
        addView(sub)
        addView(Ui.text(c, "  ›", 17f, ARROW))
        A11y.tag(this, Talk.settingRow(label, state()))
        setOnClickListener {
            onToggle()
            sub.text = state()
            A11y.tag(this, Talk.settingRow(label, state()))
            // v3.8.3：按真机要求，不再在页面顶部弹浮层提示。
            // 视觉回执 = 本行副标题当场变；读屏回执 = 主动播报，不静默。
            A11y.announce(null, "$label：" + state())
        }
    }

    /** 底部大按钮：整行居中白字，无箭头、无图标。 */
    fun action(c: Context, label: String, onClick: () -> Unit): TextView =
        Ui.text(c, label, 16f, Ui.TEXT, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 52)
            )
            setOnClickListener { onClick() }
        }

    fun hairline(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 1
        )
        lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0)
        layoutParams = lp
    }

    fun footer(c: Context, text: String): TextView =
        Ui.text(c, text, 10f, GROUP_TITLE, false, Gravity.CENTER).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 22), 0, 0)
            layoutParams = lp
        }

    // ---------- 旧版融合（图 89 皮 + 图 90 行节奏），只给「我的」页用 ----------

    fun fusionCard(c: Context): LinearLayout = Ui.vertical(c).apply {
        background = GradientDrawable().apply {
            setColor(Ui.surface)
            cornerRadius = Ui.dp(c, 12).toFloat()
            setStroke(1, 0x334F46E5.toInt())
        }
        setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
        layoutParams = lp
    }

    /** 左细线性图标 + 主标题 + 灰副标题 + 右细箭头。 */
    fun fusionRow(
        c: Context, iconRes: Int, title: String, sub: String, onClick: () -> Unit
    ): LinearLayout = Ui.horizontal(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 58)
        )
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0)
        setOnClickListener { onClick() }
        addView(ImageView(c).apply {
            setImageResource(iconRes)
            setColorFilter(Ui.BRAND_TEXT)
            val sz = Ui.dp(c, 20)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
        })
        val box = Ui.vertical(c).apply {
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(Ui.dp(c, 14), 0, 0, 0)
            layoutParams = lp
        }
        box.addView(Ui.text(c, title, 15f, Ui.TEXT, true))
        box.addView(Ui.text(c, sub, 11f, Ui.SUB))
        addView(box)
        addView(Ui.text(c, "›", 17f, ARROW))
    }

    fun fusionDivider(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        lp.setMargins(Ui.dp(c, 46), 0, 0, 0)
        layoutParams = lp
    }
}
