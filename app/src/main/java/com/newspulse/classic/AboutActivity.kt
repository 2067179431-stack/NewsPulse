package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/**
 * 「关于我们」点进去的独立页：关于本应用。
 * v21 文案按定稿逐字写入：去掉销售腔，制作/模型分开列，制作公司只留一家，
 * 对公位置与办公位置·商业咨询重排，地址与名称按校准后的写法。
 * 底部「返回主菜单」回主界面，不回抽屉。
 */
class AboutActivity : AppCompatActivity() {

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ResourcePack.onResult(this, requestCode, resultCode, data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        setContentView(build())
    }

    private val aboutLines: List<Pair<String, String>> = listOf(
        "版本" to AppVer.DISPLAY,
        "应用" to "拾闻 Classic · 离线优先",
        "简介" to "一款离线优先、面向内网环境的新闻阅读客户端。",
        "制作" to "元宝（Yuanbao）AI 助手",
        "使用模型" to "腾讯混元大模型",
        "制作公司" to "富士精文发展有限公司",
        "对公位置" to "富士旧城区国会大厦 6 楼，靠近人力资源主管办公室",
        "办公位置 · 商业咨询" to "富士海淀区合胜汇办公 A 栋 6 楼",
        "说明" to "内容来自网络，仅作技术验证与个人使用。"
    )

    /** 长辈适老版关于页：大字单列、无小字堆、底部一个大按钮回主菜单。 */
    private fun buildElder(c: Context): View {
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(Ui.text(c, "关于本应用", 32f, Ui.TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 22), 0, Ui.dp(c, 18))
            contentDescription = "关于本应用页。下面逐条列出应用信息，最下面有返回主菜单按钮。"
        })
        val body = Ui.vertical(c).apply { setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 16)) }
        aboutLines.forEach { (k, v) ->
            body.addView(Ui.text(c, "$k：$v", 22f, Ui.TEXT).apply {
                setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 10))
                contentDescription = "$k：$v"
            })
        }
        body.addView(Ui.text(c, "返回主菜单", 24f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.rounded(Ui.accentFill, Ui.DIVIDER, 12, Ui.dp(c, 1))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 76))
            minimumHeight = Ui.dp(c, 76)
            isClickable = true; isFocusable = true
            contentDescription = "返回主菜单。双击回到刚才的界面。"
            setOnClickListener { finish() }
        })
        val scroll = Ui.scroll(c, body)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(scroll)
        return root
    }

    /** 视障读屏版关于页：黑底绿编号、每条完整朗读、最后一项返回主菜单。 */
    private fun buildBlind(c: Context): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        val rows = aboutLines + listOf("返回主菜单" to "不改设置，直接回到刚才的界面")
        rows.forEachIndexed { i, (k, v) ->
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
                contentDescription = "第 ${i + 1} 项，共 ${rows.size} 项。$k：$v。" +
                    (if (i == rows.lastIndex) "双击返回主菜单。" else "")
                if (i == rows.lastIndex) setOnClickListener { finish() }
            }
            row.addView(Ui.text(c, String.format("%02d", i + 1) + "　" + k, 24f, Ui.GREEN, true))
            row.addView(Ui.text(c, v, 16f, Ui.WHITE))
            page.addView(row)
        }
        return Ui.scroll(c, page)
    }

    private fun uiKind(): String {
        val l = A11y.modeLabel()
        return when {
            l.contains("长辈") || Prefs.uiMode() == A11y.CHOICE_ELDER -> "elder"
            l.contains("盲人") || l.contains("视障") ||
                Prefs.uiMode() == A11y.CHOICE_BLIND -> "blind"
            else -> "standard"
        }
    }

    /** v3.8.4：列可回退版本，点一个就从快照恢复，不需要重新找包。 */
    private fun showHistoryRollback(a: android.app.Activity) {
        val es = ResPack.historyEntries()
        val acts: List<Pair<String, () -> Unit>> = es.map { e ->
            val ver = e.first
            e.second to {
                val rep = ResPack.restoreHistory(a, ver)
                ResPack.present(a, rep)
            }
        }
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "回退到历史版本",
            listOf("仅允许回到历史三个版本或重要稳定版本。",
                "主应用程序保持 ${AppVer.NAME}，不会降级。",
                "点一个版本即可恢复当时的配置，不需要重新选包。") + listOf(hintHint(es)),
            acts + listOf("取消" to { }))
    }

    private fun hintHint(es: List<Triple<String, String, String>>): String =
        if (es.isEmpty()) "当前没有可回退版本。" else "共 ${es.size} 个可回退版本。"

    private fun build(): View {
        val c = this as Context
        // v3.8.1：长辈 / 视障不再跳标准版小字白底页，各自画一套。
        when (uiKind()) {
            "elder" -> return buildElder(c)
            "blind" -> return buildBlind(c)
        }
        val page = LeanUi.page(c)

        page.addView(Ui.horizontal(c).apply {
            setBackgroundColor(Ui.topBarBg)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
            addView(Ui.navBack(c))
            addView(Ui.text(c, "关于本应用", 17f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            addView(Ui.navSpacer(c))
        })

        // 主视觉
        val hero = LeanUi.group(c)
        hero.addView(Ui.text(c, "拾  闻", 26f, Ui.TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 18), 0, Ui.dp(c, 6))
        })
        hero.addView(Ui.text(c, "拾闻 Classic", 17f, Ui.TEXT, true, Gravity.CENTER))
        hero.addView(Ui.text(c, "${AppVer.DISPLAY} · 离线优先", 11f, Ui.SUB, false, Gravity.CENTER).apply {
            A11y.tag(this, Talk.version(AppVer.NAME))
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 8))
        })
        hero.addView(Ui.text(c, "一款离线优先、面向内网环境的新闻阅读客户端。",
            13f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 18))
        })
        page.addView(hero)

        page.addView(LeanUi.groupTitle(c, "制作 / 模型"))
        val g1 = LeanUi.group(c)
        listOf(
            "制作：元宝（Yuanbao）AI 助手",
            "使用模型：腾讯混元大模型",
            "内容来自网络，仅作技术验证与个人使用。"
        ).forEach {
            g1.addView(Ui.text(c, it, 14f, Ui.TEXT).apply {
                setPadding(Ui.dp(c, 16), Ui.dp(c, 9), Ui.dp(c, 16), Ui.dp(c, 9))
            })
        }
        page.addView(g1)

        page.addView(LeanUi.groupTitle(c, "制作公司"))
        val g2 = LeanUi.group(c)
        g2.addView(Ui.text(c, "富士精文发展有限公司", 15f, Ui.TEXT).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12))
        })
        page.addView(g2)

        page.addView(LeanUi.groupTitle(c, "对公位置"))
        val g3 = LeanUi.group(c)
        g3.addView(Ui.text(c, "富士旧城区国会大厦6楼", 14f, Ui.TEXT).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 11), Ui.dp(c, 16), Ui.dp(c, 4))
        })
        g3.addView(Ui.text(c, "靠近人力资源主管办公室", 13f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 12))
        })
        page.addView(g3)

        page.addView(LeanUi.groupTitle(c, "办公位置 · 商业咨询"))
        val g4 = LeanUi.group(c)
        g4.addView(Ui.text(c, "富士海淀区合胜汇办公 A 栋6楼", 14f, Ui.TEXT).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12))
        })
        page.addView(g4)

        // v3.8.31 更新栏收口：只留「检查更新」一行。
        // 点进去先真查，再出「当前版本 / 最新版本 / 更新内容」信息卡，
        // 卡里三按钮：更新 / 本地更新 / 暂不更新。
        // 原来「本地资源包」那七个按钮（选包、安装包、回滚、回退…）全部下架，
        // 能力仍在 ResPack 里，测试模式自测用，不占正常界面。
        page.addView(LeanUi.groupTitle(c, "更新"))
        val actions = LeanUi.group(c)
        actions.addView(LeanUi.row(c, "检查更新", "${AppVer.DISPLAY} · 检查并更新") {
            val a = c as? android.app.Activity
            if (a != null) UpdateFlow.check(a)
        })
        actions.addView(LeanUi.action(c, "返回主菜单") {
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
            finish()
        })
        page.addView(actions)
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }
}
