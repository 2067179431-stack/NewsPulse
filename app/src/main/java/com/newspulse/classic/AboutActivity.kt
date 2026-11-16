package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import androidx.appcompat.app.AppCompatActivity

/**
 * 「关于我们」点进去的独立页：关于本应用。
 * v21 文案按定稿逐字写入：去掉销售腔，制作/模型分开列，制作公司只留一家，
 * 对公位置与办公位置·商业咨询重排，地址与名称按校准后的写法。
 * 底部「返回主菜单」回主界面，不回抽屉。
 */
class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        setContentView(build())
    }

    private fun build(): View {
        val c = this as Context
        val page = LeanUi.page(c)

        page.addView(Ui.horizontal(c).apply {
            setBackgroundColor(c.getColor(R.color.brand))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14))
            addView(Ui.text(c, "‹  返回", 15f, Ui.WHITE, true).apply {
                setOnClickListener { finish() }
            })
            addView(Ui.text(c, "关于本应用", 17f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
        })

        // 主视觉
        val hero = LeanUi.group(c)
        hero.addView(Ui.text(c, "拾  闻", 26f, Ui.TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 18), 0, Ui.dp(c, 6))
        })
        hero.addView(Ui.text(c, "拾闻 Classic", 17f, Ui.TEXT, true, Gravity.CENTER))
        hero.addView(Ui.text(c, "v2.4 · 离线优先", 11f, Ui.SUB, false, Gravity.CENTER).apply {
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

        val actions = LeanUi.group(c)
        actions.addView(LeanUi.action(c, "返回主菜单") {
            val i = Intent(this, MainActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
            finish()
        })
        page.addView(actions)
        page.addView(LeanUi.footer(c, "拾闻 Classic v2.4 · 离线优先"))
        return Ui.scroll(c, page)
    }
}
