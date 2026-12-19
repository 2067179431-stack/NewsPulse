package com.newspulse.classic

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * v3.8.33「更多功能」页。
 *
 * 原先那个没什么用的「更多」入口收进设置；这里新建一个真正装在线功能的页面：
 * 跨年专栏文章、在线服务、内容同步、收藏同步、诊断、信号状态、面板入口。
 *
 * 全部文字走 /content 内容表（离线用定稿默认值），条目本身也由内容表驱动，
 * 以后面板里加一条就多一项，不用再发 APK。
 */
class MoreFeaturesActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = this
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F2F3F7"))
        }
        val head = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#4F46E5"))
            val p = dp(16)
            setPadding(p, p, p, p)
        }
        head.addView(TextView(c).apply {
            text = "‹"
            textSize = 24f
            setTextColor(Color.WHITE)
            setOnClickListener { finish() }
        })
        head.addView(TextView(c).apply {
            text = OnlineContent.t(c, "more.title", "更多功能")
            textSize = 18f
            setTextColor(Color.WHITE)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(12)
            layoutParams = lp
        })
        root.addView(head)

        val body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(14)
            setPadding(p, p, p, p)
        }
        body.addView(hint(c, OnlineContent.t(c, "more.hint", "在线服务开启后可使用的功能")))

        val columnTitle = intent?.getStringExtra("column") ?: ""
        val ny = OnlineContent.newYear(c)
        val showTitle = if (columnTitle.isNotEmpty()) columnTitle else ny.title
        if (showTitle.isNotEmpty()) {
            body.addView(section(c, "跨年专栏"))
            val bar = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.WHITE)
                val p = dp(12)
                setPadding(p, p, p, p)
            }
            bar.addView(TextView(c).apply {
                text = showTitle
                textSize = 16f
                setTextColor(Color.parseColor("#20222B"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val badge = TextView(c).apply {
                text = ny.badge
                textSize = 11f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#FF9800"))
                val p = dp(6)
                setPadding(p, dp(2), p, dp(2))
                contentDescription = "最新专栏"
            }
            OnlineContent.blink(badge, ny.blink, ny.blinkMs)
            bar.addView(badge)
            body.addView(bar)
            if (ny.articles.isEmpty()) {
                body.addView(hint(c, "本专栏还没有文章，可在管理面板「跨年专栏」里添加"))
            } else {
                for (a in ny.articles) {
                    body.addView(row(c, a, "全文可在管理面板编辑"))
                }
            }
        }

        body.addView(section(c, "在线功能"))
        val svc = ServiceStatus.current
        if (svc.checked) {
            body.addView(hint(c, "当前信号：${svc.bars} 格 · ${svc.tierLabel} · ${svc.signalNote}"))
        }
        val keys = listOf(
            "feature.online" to "在线服务",
            "feature.content" to "内容同步",
            "feature.favorite" to "收藏同步",
            "feature.diagnose" to "在线诊断",
            "feature.signal" to "信号与服务状态",
            "feature.panel" to "管理面板"
        )
        for (k in keys) {
            val label = OnlineContent.t(c, k.first, k.second)
            body.addView(row(c, label, "由在线服务下发"))
        }

        val stop = OnlineContent.stopAt(c)
        if (stop.isNotEmpty()) {
            body.addView(hint(c, "注意:本版本将于 " + stop + " 停止服务"))
        }
        val sv = ScrollView(c)
        sv.addView(body)
        root.addView(sv)
        setContentView(root)

        OnlineContent.fetch(c) { buildDynamic(body) }
    }

    private fun buildDynamic(body: LinearLayout) {
        // 拉到新内容后补一行版本信息，不重建整页、不闪一下。
        val ny = OnlineContent.newYear(this)
        val line = "文案版本 " + OnlineContent.rev(this) + " · 专栏 " + ny.articles.size + " 篇"
        body.addView(hint(this, line))
    }

    private fun section(c: Activity, s: String): TextView = TextView(c).apply {
        text = s
        textSize = 13f
        setTextColor(Color.parseColor("#5B6376"))
        val p = dp(10)
        setPadding(0, p * 2, 0, p)
    }

    private fun hint(c: Activity, s: String): TextView = TextView(c).apply {
        text = s
        textSize = 12f
        setTextColor(Color.parseColor("#5B6376"))
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun row(c: Activity, title: String, sub: String): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        val p = dp(12)
        setPadding(p, p, p, p)
        val t = TextView(c).apply {
            text = title
            textSize = 15f
            setTextColor(Color.parseColor("#20222B"))
        }
        addView(t)
        addView(TextView(c).apply {
            text = sub
            textSize = 11f
            setTextColor(Color.parseColor("#8A93A6"))
        })
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
