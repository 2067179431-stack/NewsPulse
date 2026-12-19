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
                isFocusable = true
                contentDescription = "第 ${i + 1} 项，共 ${rows.size} 项。$k：$v。" +
                    (if (i == rows.lastIndex) "双击返回主菜单。" else "")
                // 4.0.13：普通说明行不声明可点击，只有最后的「返回主菜单」响应双击。
                if (i == rows.lastIndex) {
                    isClickable = true
                    setOnClickListener { finish() }
                }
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
        when (uiKind()) {
            "elder" -> return buildElder(c)
            "blind" -> return buildBlind(c)
        }
        val root = android.widget.FrameLayout(c).apply {
            setBackgroundColor(Ui.pageBg)
        }
        // 4.0：居中「关于弹窗」卡片（预览 20）
        val scroll = Ui.scroll(c, Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 26))
            gravity = Gravity.CENTER_HORIZONTAL
        })
        val body = scroll.getChildAt(0) as LinearLayout
        val card = Ui.vertical(c).apply {
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 20), Ui.dp(c, 22), Ui.dp(c, 20), Ui.dp(c, 18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        // 图标
        card.addView(Ui.text(c, "闻", 30f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.shape(c, Ui.accentFill, 0, 18)
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 68), Ui.dp(c, 68)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        card.addView(Ui.text(c, "关于拾闻 4.0", 22f, Ui.TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 12), 0, 0)
        })
        card.addView(V4.badge(c, AppVer.DISPLAY, 0x263B7BF0, Ui.ACCENT, 11.5f).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 8))
            }
            setPadding(Ui.dp(c, 10), Ui.dp(c, 3), Ui.dp(c, 10), Ui.dp(c, 3))
        })
        card.addView(Ui.text(c, "一款离线优先、面向内网环境的新闻阅读客户端。",
            13f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(0, 0, 0, Ui.dp(c, 12))
        })
        card.addView(Ui.divider(c))

        val rows = listOf(
            "制作" to "元宝（Yuanbao）AI 助手",
            "使用模型" to "腾讯混元大模型",
            "制作公司" to "富士精文发展有限公司",
            "对公位置" to "富士旧城区国会大厦 6 楼，靠近人力资源主管办公室",
            "办公位置 · 商业咨询" to "富士海淀区合胜汇办公 A 栋 6 楼",
            "版本说明" to "拾闻 Classic · 离线优先 · 内网环境友好",
            "说明" to "内容来自网络，仅作技术验证与个人使用。"
        )
        rows.forEachIndexed { i, (k, v) ->
            val box = Ui.vertical(c).apply {
                setPadding(0, Ui.dp(c, 11), 0, Ui.dp(c, 11))
            }
            box.addView(Ui.text(c, k, 11.5f, Ui.MUTED))
            box.addView(Ui.text(c, v, 14f, Ui.TEXT, k == "制作公司").apply {
                setPadding(0, Ui.dp(c, 3), 0, 0)
                setLineSpacing(Ui.dp(c, 3).toFloat(), 1.15f)
            })
            card.addView(box)
            if (i < rows.lastIndex) card.addView(Ui.divider(c))
        }

        card.addView(V4.primaryButton(c, "检查更新", {
            val a = c as? android.app.Activity
            if (a != null) UpdateFlow.check(a)
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(0, Ui.dp(c, 14), 0, 0) }
        })
        card.addView(V4.outlineButton(c, "返回", {
            finish()
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
        })
        body.addView(card)
        body.addView(Ui.text(c, AppVer.LINE, 11f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 12), 0, 0)
        })
        root.addView(scroll)
        return root
    }
}