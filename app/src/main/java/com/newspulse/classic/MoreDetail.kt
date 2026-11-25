package com.newspulse.classic

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * v3.4.3：「查看更多 / 更多详情」落点的专用 UI。
 *
 * 之前点「查看更多 ›」进的是通用 ListActivity，头部只有一个 Ui.section 小标题，
 * 和首页栏目长得一模一样，根本看不出这是专门一页，也没有任何概览信息。
 * 现在给这一页一套专属头部：栏目标题、栏目说明、条目数、更新时间、空态，
 * 与首页 / 设置页明确区分。
 */
object MoreDetail {

    private val DESC = mapOf(
        HomePages.KIND_DOMESTIC to "国内新闻完整列表，按发布时间倒序。",
        HomePages.KIND_WORLD to "国外新闻完整列表，按发布时间倒序。",
        HomePages.KIND_VIRTUAL to "富士开发平台 / 静听年华个人主页 的全部条目。",
        HomePages.KIND_VIDEO to "历史节目完整列表，可回看已播出的内容。",
        HomePages.KIND_LIVE to "正在直播的频道与节目单。",
        HomePages.KIND_TIP to "最新爆料完整列表。",
        "favorite" to "你收藏的新闻，保存在本机，离线也能看。",
        "message" to "本地消息与通知记录。",
        "search" to "按关键词检索到的全部结果。"
    )

    fun descFor(kind: String): String =
        DESC[kind] ?: "本栏目的完整列表，点条目可打开正文。"

    /** 专属概览头：大标题 + 说明 + 数量 chip + 一条分割。 */
    fun header(c: Context, title: String, kind: String, count: Int): LinearLayout =
        Ui.vertical(c).apply {
            background = Ui.rounded(Ui.surface, Ui.DIVIDER, 14, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 16))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 10))
            layoutParams = lp

            addView(Ui.text(c, "完整列表", 12f, Ui.MUTED, true))
            addView(Ui.text(c, title, 24f, Ui.TEXT, true).apply {
                setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8))
                contentDescription = "栏目：$title。完整列表页。"
            })
            addView(Ui.text(c, descFor(kind), 13f, Ui.SUB).apply {
                setLineSpacing(0f, 1.4f)
            })
            val meta = Ui.horizontal(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(c, 14), 0, 0)
            }
            meta.addView(Ui.text(c, "共 $count 条", 12f, Ui.ACCENT, true).apply {
                tag = "md_count"
                background = Ui.rounded(Ui.chip, 0, 8)
                setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5))
                contentDescription = "本栏目共 $count 条。"
            })
            meta.addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            meta.addView(Ui.text(c, "离线优先 · 本地缓存", 11f, Ui.MUTED))
            addView(meta)
        }

    /** 完整列表页专属操作行：不再是首页那个「查看更多 ›」。
     *  这一页本身已经是完整列表，只留「刷新本页」和「返回上一页」。 */
    fun actions(c: Context, onRefresh: () -> Unit, onBack: () -> Unit): LinearLayout =
        Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 16))
            layoutParams = lp
            listOf("↻  刷新本页" to onRefresh, "‹  返回上一页" to onBack).forEachIndexed { i, (label, act) ->
                addView(Ui.text(c, label, 14f, Ui.ACCENT, true, Gravity.CENTER).apply {
                    background = Ui.rounded(Ui.cardAlt, Ui.DIVIDER, 10, Ui.dp(c, 1))
                    minimumHeight = Ui.dp(c, 48)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "$label。双击激活。"
                    val blp = LinearLayout.LayoutParams(0, Ui.dp(c, 48), 1f)
                    blp.setMargins(if (i == 0) 0 else Ui.dp(c, 8), 0, 0, 0)
                    layoutParams = blp
                    setOnClickListener { v -> Motion.pop(v); act() }
                })
            }
        }

    /** 空态：不是一句「暂无内容」，给出能做什么。 */
    fun empty(c: Context, kind: String): LinearLayout = Ui.vertical(c).apply {
        gravity = Gravity.CENTER
        setPadding(Ui.dp(c, 24), Ui.dp(c, 40), Ui.dp(c, 24), Ui.dp(c, 40))
        addView(Ui.text(c, "这一栏暂时没有内容", 16f, Ui.TEXT, true, Gravity.CENTER))
        addView(Ui.text(c, descFor(kind), 13f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 10), 0, 0)
        })
        addView(Ui.text(c, "回到首页下拉刷新，或在测试模式里检查订阅源。",
            12f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 14), 0, 0)
        })
    }
}
