package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat

/**
 * 两个专用页面（v3.0 重做）：
 *  - AccessibleHomeActivity：盲人模式，**编号 + 双行高对比列表**，读屏优先
 *  - ElderHomeActivity：长辈模式，**暖色大卡片 + 超大字居中**，不靠图标
 *
 * 两套视觉语言与标准模式完全不同，不是「把标准页放大加描述」。
 * 都跟随浅色 / 深色；颜色一律只从 Ui 统一色板取，不写死。
 */
/**
 * v3.4：这两个类名保留（Manifest 与旧引用还在），但不再渲染旧菜单，
 * 一律转发到完全独立的 Hub。这样任何遗留入口都不会再看到「套壳标准页」。
 */
class AccessibleHomeActivity : AppCompatActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        startActivity(Intent(this, BlindHubActivity::class.java))
        finish()
    }
}

class ElderHomeActivity : AppCompatActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        startActivity(Intent(this, ElderHubActivity::class.java))
        finish()
    }
}

object ModeHome {

    private data class Item(
        val title: String,
        val read: String,
        val go: (Context) -> Unit
    )

    fun build(c: Context, accessible: Boolean): View {
        val page = Ui.vertical(c).apply {
            setBackgroundColor(if (accessible) Ui.BLACK else Ui.pageBg)
        }

        // 页头：盲人 = 编号式状态条；长辈 = 大字居中
        if (accessible) {
            page.addView(Ui.text(c, "无障碍模式", 30f, Ui.GREEN, true).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 26), Ui.dp(c, 22), 0)
                ViewCompat.setAccessibilityHeading(this, true)
                contentDescription = "当前页面：无障碍模式。已开启完整语音朗读，所有按钮都可以双击打开。"
            })
            page.addView(Ui.text(c,
                "当前：${A11y.modeLabel()} · ${if (Ui.night) "深色" else "浅色"} · " +
                    "TalkBack ${if (A11y.talkBackOn) "已开启" else "未开启"} · " +
                    "TTS 朗读 ${if (Prefs.ttsGlobalEnable()) "开启" else "关闭"}",
                14f, Ui.SUB).apply {
                setPadding(Ui.dp(c, 22), Ui.dp(c, 10), Ui.dp(c, 22), Ui.dp(c, 18))
                contentDescription = "当前状态。" +
                    (if (Ui.night) "深色模式。" else "浅色模式。") +
                    (if (A11y.talkBackOn) "TalkBack 已开启。" else "TalkBack 未开启。") +
                    (if (Prefs.ttsGlobalEnable()) "语音朗读已开启。" else "语音朗读已关闭。")
            })
            page.addView(View(c).apply {
                setBackgroundColor(Ui.GREEN)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 2)
                )
            })
        } else {
            page.addView(Ui.text(c, "长辈模式", 42f, Ui.TEXT, true, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 24), Ui.dp(c, 40), Ui.dp(c, 24), 0)
                ViewCompat.setAccessibilityHeading(this, true)
                contentDescription = "当前页面：长辈模式。文字和按钮都已放大。"
            })
            page.addView(Ui.text(c, "字更大、按钮更大，操作更少", 20f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 24), Ui.dp(c, 14), Ui.dp(c, 24), Ui.dp(c, 30))
            })
        }

        val items = mutableListOf<Item>()
        items += Item("新闻", "打开新闻首页，查看最新新闻，双击打开") { ctx ->
            ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra("page", "home"))
        }
        items += Item("直播", "打开直播列表，查看正在播出的频道与节目单，双击打开") { ctx ->
            ctx.startActivity(Intent(ctx, MainActivity::class.java).putExtra("page", "live"))
        }
        items += Item("收藏", "打开我的收藏，查看已保存的新闻，双击打开") { ctx ->
            ctx.startActivity(Intent(ctx, ListActivity::class.java)
                .putExtra("kind", "favorite").putExtra("title", "我的收藏"))
        }
        items += Item("设置", "打开设置，可切换界面模式与语音朗读，双击打开") { ctx ->
            ctx.startActivity(Intent(ctx, ListActivity::class.java)
                .putExtra("kind", "settings").putExtra("title", "设置"))
        }
        items += Item("模式切换", "切换界面模式，双击打开") { ctx ->
            ModeSwitchActivity.open(ctx)
        }
        if (accessible) {
            items += Item("朗读本页", "由系统读屏重新朗读本页全部内容，双击即可开始") { _ ->
                // V1.11 6.3：视障版不加载 APP 内置 TTS，交系统 TalkBack
                A11y.announce(null,
                    "当前是视障读屏版页面。共六项：新闻，直播，收藏，设置，朗读本页，返回正常模式。" +
                        "当前为${if (Ui.night) "深色" else "浅色"}模式。" +
                        "向下滑动逐项收听，双击即可打开。")
            }
        }
        items += Item("返回正常模式", "退出${if (accessible) "无障碍" else "长辈"}模式，回到正常界面，双击确认") { ctx ->
            if (ctx is AppCompatActivity) A11y.applyChoice(ctx, A11y.CHOICE_NORMAL)
        }

        items.forEachIndexed { idx, it -> page.addView(bigButton(c, idx + 1, items.size, it, accessible)) }

        page.addView(Ui.text(c,
            "${AppVer.LINE} · ${if (accessible) "无障碍" else "长辈"}界面",
            if (accessible) 12f else 16f, Ui.MUTED, false, Gravity.CENTER
        ).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 30), Ui.dp(c, 16), Ui.dp(c, 36))
        })
        return Ui.scroll(c, page)
    }

    /** 盲人：编号 + 标题 + 完整朗读句 + 绿色左边条；长辈：超大字居中的暖色卡片。 */
    private fun bigButton(
        c: Context, index: Int, total: Int, item: Item, accessible: Boolean
    ): View {
        if (!accessible) {
            return Ui.text(c, item.title, 30f, Ui.TEXT, true, Gravity.CENTER).apply {
                background = GradientDrawable().apply {
                    setColor(Ui.shade)
                    cornerRadius = Ui.dp(c, 22).toFloat()
                    setStroke(Ui.dp(c, 2), Ui.DIVIDER)
                }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 104)
                )
                lp.setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 18))
                layoutParams = lp
                minimumHeight = Ui.dp(c, 104)
                isClickable = true
                isFocusable = true
                contentDescription = "第 $index 项，共 $total 项。${item.read}。"
                setOnClickListener { v -> Motion.pop(v); item.go(c) }
            }
        }

        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.PANEL, Ui.GREEN, 4, Ui.dp(c, 1))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 12))
            layoutParams = lp
            setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18))
            minimumHeight = Ui.dp(c, 92)
            isClickable = true
            isFocusable = true
            contentDescription = "第 $index 项，共 $total 项。${item.read}。"
            setOnClickListener { v -> Motion.pop(v); item.go(c) }
        }
        row.addView(Ui.text(c, String.format("%02d", index), 26f, Ui.GREEN, true).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 52), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        val texts = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(Ui.text(c, item.title, 24f, Ui.WHITE, true))
        texts.addView(Ui.text(c, item.read, 14f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 6), 0, 0)
        })
        row.addView(texts)
        return row
    }
}
