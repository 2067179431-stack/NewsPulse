package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * v3.4.1：版本切换统一到这一个独立页面。
 *
 * 之前为什么「怎么点都不对」：
 *  - ElderPages.showModeDialog 是 AlertDialog 五项单选
 *  - ModeHub.showModeDialog 是 ChoiceCard 五个按钮
 *  - ModeHome 里还传了个匿名空 Host 调第一份，note() 是空实现 → 点了完全没反应
 * 三份长得不一样、行为不一样，且没有「自适应版 / 手动」这条轴。
 * 另外 deafblind 那个独立 flag 在 homeFor() 第一行无条件覆盖用户选的 choice，
 * 残留一次就再也切不回来。
 *
 * 现在：所有入口一律跳这个 Activity，两段式，选完立刻换栈并写死。
 * 自适应版 / 手动 是第一层；手动下面才是 标准 / 长辈 / 盲人 / 盲聋 四个模式。
 */
class ModeSwitchActivity : AppCompatActivity() {

    private var manualExpanded = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Ui.applyNight(this)
        manualExpanded = Prefs.modeIsManual()
        render()
        A11y.attach(this)
        if (uiKind() == "standard") {
            A11y.announce(null,
                "版本切换页面。第一层两选一：自适应版，或手动。" +
                    "当前为${Prefs.modeAxisLabel()}，${Prefs.modeDetailLabel()}。" +
                    "选手动后会列出四个具体模式。选一次就存住，以后每次启动直接进对应菜单。")
        }
    }

    /** 用运行时态 + 持久化态双重判定，自适应版自动落视障时也能认出来。 */
    private fun uiKind(): String {
        val l = A11y.modeLabel()
        return when {
            l.contains("长辈") || Prefs.uiMode() == A11y.CHOICE_ELDER -> "elder"
            l.contains("盲人") || l.contains("视障") ||
                Prefs.uiMode() == A11y.CHOICE_BLIND -> "blind"
            else -> "standard"
        }
    }

    private fun render() {
        // v3.8.1：长辈 / 视障不再复用标准版那套小字白底页，各自画一套。
        when (uiKind()) {
            "elder" -> { renderElder(); return }
            "blind" -> { renderBlind(); return }
        }
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }

        // 顶栏：返回 + 居中标题 + 等宽占位
        val bar = Ui.horizontal(c).apply {
            setBackgroundColor(Ui.topBarBg)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
        }
        bar.addView(Ui.navBack(c))
        bar.addView(Ui.text(c, "版本切换", 16f, Ui.WHITE, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(Ui.navSpacer(c))
        root.addView(bar)

        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 20), Ui.dp(c, 16), Ui.dp(c, 24))
        }

        body.addView(sectionTitle(c, "第一层：怎么决定用哪套界面"))
        body.addView(desc(c, "当前：${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}"))

        val isAuto = Prefs.uiMode() == A11y.CHOICE_AUTO
        body.addView(option(c, "自适应版", "跟随系统。开启 TalkBack 或系统超大字号时自动调整界面。",
            isAuto, "自适应版，当前${if (isAuto) "已选中" else "未选中"}。双击立即生效。") {
            switchTo(A11y.CHOICE_AUTO)
        })
        body.addView(option(c, "手动", "锁定某一个模式，选一次就存住，重启也不变。",
            !isAuto, "手动，当前${if (!isAuto) "已选中" else "未选中"}。双击展开下面的四个模式。") {
            manualExpanded = true
            render()
            A11y.announce(null,
                "已展开手动模式列表，共四个：普通模式、长辈适老模式、视障读屏模式、盲聋兜底模式。")
        })

        if (manualExpanded) {
            body.addView(sectionTitle(c, "第二层：手动锁定哪一个模式"))
            body.addView(desc(c,
                "这一步还没改界面。请从下面四个里点一个，点完立刻进入对应界面并存住。"))

            // V1.11 2.1 / 10.1：四套独立路由，名称与规范一致
            val modes = listOf(
                Triple("普通模式（标准版）", A11y.CHOICE_STANDARD,
                    "高信息密度、完整设置；仅基础无障碍兜底，不加载内置语音。"),
                Triple("长辈适老模式", A11y.CHOICE_ELDER,
                    "大字大按钮、显式按钮、独立内置 TTS，不依赖系统读屏。"),
                Triple("视障读屏模式", A11y.CHOICE_BLIND,
                    "系统 TalkBack 朗读 + 盲文点显器输出，不加载内置 TTS。"),
                Triple("盲聋兜底模式", A11y.CHOICE_DEAFBLIND,
                    "无语音无画面，盲文点阵 + 震动摩斯双输出，只能手动进入。")
            )
            modes.forEach { (label, value, hint) ->
                val selected = Prefs.modeIsManual() && Prefs.uiMode() == value
                val act: () -> Unit = { switchTo(value) }
                body.addView(option(c, label, hint, selected,
                    "$label，当前${if (selected) "已选中" else "未选中"}。双击立即切换并锁定。", act))
            }
        }

        body.addView(desc(c,
            "选定后立刻进入对应界面；以后每次启动都直接落这个菜单，不再回默认。\n" +
                "想换回来，任何模式里都能找到「版本切换」。"))
        body.addView(Ui.text(c, AppVer.LINE, 12f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 24), 0, 0)
        })

        val scroll = Ui.scroll(c, body)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        root.addView(scroll)
        setContentView(root)
        Ui.fadeIn(root, 240L)
    }

    /**
     * 长辈适老版「模式切换」：一页列全五个选项，点一下就切并锁定，
     * 不再先点「手动」再点第二层 —— 少一层，少找一次。
     */
    private fun renderElder() {
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(Ui.text(c, "模式切换", 32f, Ui.TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 22), 0, Ui.dp(c, 14))
            contentDescription = "模式切换页。下面五个大按钮，点一个立刻换界面并存住。"
        })
        val body = Ui.vertical(c).apply { setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 16)) }
        val opts = listOf(
            Triple("自适应版", A11y.CHOICE_AUTO, "跟随系统设置自动调整"),
            Triple("普通模式", A11y.CHOICE_STANDARD, "信息多、设置全"),
            Triple("长辈适老模式", A11y.CHOICE_ELDER, "大字大按钮，能朗读"),
            Triple("视障读屏模式", A11y.CHOICE_BLIND, "配合系统读屏和盲文点显器"),
            Triple("盲聋兜底模式", A11y.CHOICE_DEAFBLIND, "盲文点阵加震动，不发声")
        )
        opts.forEach { (label, value, hint) ->
            val sel = Prefs.uiMode() == value
            // v3.9：以前把「✔ + 模式名 + 全角空格 + 说明」拼成一行 24sp，
            // 按钮只有 76dp 高，文字被截断/挤压成乱排。改成标题一行、说明一行，
            // 高度随内容自适应，不拼接符号、不省略。
            val b = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = Ui.rounded(Ui.accentFill, Ui.DIVIDER, 12, Ui.dp(c, 1))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, 0, 0, Ui.dp(c, 14))
                layoutParams = lp
                minimumHeight = Ui.dp(c, 88)
                setPadding(Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14))
                isClickable = true; isFocusable = true
                contentDescription = "$label。$hint。" +
                    (if (sel) "这是当前选中的模式。" else "") +
                    "双击立刻切换并锁定，重启也不变。"
                setOnClickListener { A11y.applyChoice(this@ModeSwitchActivity, value) }
            }
            b.addView(Ui.text(c, if (sel) "$label（当前）" else label,
                24f, Ui.WHITE, true, Gravity.CENTER).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            b.addView(Ui.text(c, hint, 17f, Ui.WHITE, false, Gravity.CENTER).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setPadding(0, Ui.dp(c, 6), 0, 0)
            })
            body.addView(b)
        }
        body.addView(Ui.text(c, "返回主菜单", 24f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.rounded(Ui.surface, Ui.DIVIDER, 12, Ui.dp(c, 1))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT)
            layoutParams = lp
            minimumHeight = Ui.dp(c, 88)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20))
            isClickable = true; isFocusable = true
            contentDescription = "返回主菜单。双击回到刚才的界面，不改模式。"
            setOnClickListener { finish() }
        })
        val scroll = Ui.scroll(c, body)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(scroll)
        setContentView(root)
        A11y.announce(null, "长辈适老版模式切换页。共六个大按钮，五个模式加返回主菜单。点一个就换，选完存住。")
    }

    /** 视障读屏版「模式切换」：黑底绿编号、逐项完整朗读、一页点完。 */
    private fun renderBlind() {
        val c = this as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(Ui.text(c,
            "当前：TalkBack ${if (A11y.talkBackOn) "开启" else "未开启"} · " +
                "盲文点显器 ${Braille.statusText()}", 16f, Ui.GREEN, true).apply {
            setPadding(Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 18))
        })
        val opts = listOf(
            Triple("自适应版", A11y.CHOICE_AUTO, "跟随系统设置自动调整界面"),
            Triple("普通模式", A11y.CHOICE_STANDARD, "高信息密度，完整设置"),
            Triple("长辈适老模式", A11y.CHOICE_ELDER, "大字大按钮，内置独立朗读"),
            Triple("视障读屏模式", A11y.CHOICE_BLIND, "系统读屏加盲文点显器输出"),
            Triple("盲聋兜底模式", A11y.CHOICE_DEAFBLIND, "盲文点阵加震动摩斯，无语音"),
            Triple("返回主菜单", "", "不改模式，直接回到刚才的界面")
        )
        opts.forEachIndexed { i, (label, value, hint) ->
            val sel = value.isNotEmpty() && Prefs.uiMode() == value
            val row = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.rounded(Ui.PANEL, Ui.GREEN, 4, Ui.dp(c, 1))
                setPadding(Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18))
                minimumHeight = Ui.dp(c, 92)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 12))
                layoutParams = lp
                isClickable = true; isFocusable = true
                contentDescription = "第 ${i + 1} 项，共 ${opts.size} 项。$label。$hint。" +
                    (if (sel) "这是当前选中的模式。" else "") +
                    (if (value.isEmpty()) "双击返回主菜单，不改模式。" else "双击立刻切换并锁定，重启也不变。")
                setOnClickListener {
                    if (value.isEmpty()) finish()
                    else A11y.applyChoice(this@ModeSwitchActivity, value)
                }
            }
            row.addView(Ui.text(c, String.format("%02d", i + 1) + "　" + label +
                (if (sel) "（当前）" else ""), 24f, Ui.GREEN, true))
            row.addView(Ui.text(c, hint, 16f, Ui.SUB))
            page.addView(row)
        }
        setContentView(Ui.scroll(c, page))
        A11y.announce(null, "视障读屏版模式切换页。共六项，五个模式加返回主菜单。向下滑动逐项收听，双击切换并锁定。")
    }

    private fun sectionTitle(c: Context, s: String): TextView =
        Ui.text(c, s, 16f, Ui.ACCENT, true).apply {
            setPadding(Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 8))
        }

    private fun desc(c: Context, s: String): TextView =
        Ui.text(c, s, 13f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 14))
            setLineSpacing(0f, 1.4f)
        }

    private fun option(c: Context, title: String, hint: String, selected: Boolean,
                       read: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 16), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 14))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, Ui.dp(c, 12))
            layoutParams = lp
            minimumHeight = Ui.dp(c, 64)
            isClickable = true
            isFocusable = true
            contentDescription = read
            setOnClickListener { v -> Motion.pop(v); onClick() }
        }
        val fill = if (selected) Ui.chip else Ui.surface
        val stroke = if (selected) Ui.ACCENT else Ui.DIVIDER
        row.background = Ui.rounded(fill, stroke, 12, Ui.dp(c, if (selected) 2 else 1))

        val head = Ui.horizontal(c).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(Ui.text(c, title, 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        head.addView(Ui.text(c, if (selected) "已选中" else "选择", 13f,
            if (selected) Ui.ACCENT else Ui.MUTED, true).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        row.addView(head)
        row.addView(Ui.text(c, hint, 13f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 6), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        A11y.tag(row, read)
        return row
    }

    private fun switchTo(choice: String) {
        A11y.applyChoice(this, choice)
    }

    companion object {
        /** 所有入口统一走这里，不再各自弹各自的框。 */
        fun open(c: Context) {
            val i = Intent(c, ModeSwitchActivity::class.java)
            if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
        }
    }
}
