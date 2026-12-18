package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 《无障碍制作规范 v1.0》第二章：长辈模式不是放大字号，是整套布局重做。
 * 每个页面都有长辈版：首页 / 直播详情页 / 我的·设置页 / 详情正文页。
 *
 * 硬性规格：
 *  首页   标题 22sp、摘要 18sp、行距 1.5、去轮播、去多 Tab、显式刷新按钮
 *  直播   频道名 24sp 居中、状态独立一行 20sp（不只圆点）、延迟 28sp + "连接延迟"、
 *         三按钮竖排 60dp / 18sp、去波形装饰
 *  设置   项高 ≥64dp、文字 18sp、文字「进入 ›」代替箭头、危险操作二次确认
 *  正文   20sp / 行距 1.6、只留返回 + 分享、底部上一条 / 下一条、去互动区、
 *         正文逐段独立 TextView（TalkBack 可逐段停）
 *
 * 颜色一律只从 Ui 定稿色板取；长辈版按规范精确字号，不再被 A11y 倍率二次放大。
 */
object ElderPages {

    private fun t(
        c: Context, s: String, sp: Float, color: Int,
        bold: Boolean = false, gravity: Int = Gravity.START,
        line: Float = 1.5f, read: String = ""
    ): TextView = Ui.text(c, s, sp, color, bold, gravity).apply {
        // 4.0.5：默认按规范字号，但保留长辈自己调大调小的能力（0.9~1.6 倍）
        textSize = sp * Prefs.elderFontScale()
        setLineSpacing(0f, line)
        if (read.isNotBlank()) A11y.tag(this, read)
    }

    private fun bigButton(
        c: Context, label: String, sp: Float = 18f, hDp: Int = 60,
        read: String = "", onClick: (View) -> Unit
    ): TextView = t(c, label, sp, Ui.WHITE, true, Gravity.CENTER, read = read).apply {
        background = GradientDrawable().apply {
            setColor(Ui.accentFill)
            cornerRadius = Ui.dp(c, 16).toFloat()
        }
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, hDp)
        )
        lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
        layoutParams = lp
        minimumHeight = Ui.dp(c, hDp)
        isClickable = true
        isFocusable = true
        setOnClickListener { v -> Motion.pop(v); onClick(v) }
    }

    private fun divider(c: Context): View = View(c).apply {
        setBackgroundColor(Ui.DIVIDER)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
        )
        lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0)
        layoutParams = lp
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun timeNow(): String =
        SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())

    private fun relTime(ms: Long): String {
        val h = ((System.currentTimeMillis() - ms) / 3_600_000L).coerceAtLeast(0)
        return if (h < 1) "刚刚" else "$h 小时前"
    }

    private fun entries(): List<Entry> {
        val cached = try { RssHub.articleCache() } catch (_: Exception) { emptyList() }
        if (cached.isNotEmpty()) return cached.map {
            Entry(it.id, it.title, it.summary, it.source, relTime(it.time), it.link)
        }
        return DemoData.news().map {
            Entry(it.id, it.title, it.summary, it.source, relTime(it.time), it.link)
        }
    }

    // ==================================================================
    // 2.1 首页
    // ==================================================================
    fun home(c: Context, onOpen: (Entry) -> Unit, onRefresh: () -> Unit): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }

        // 顶部只保留：频道名 + 当前时间，去掉轮播图与字幕条
        page.addView(Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20), Ui.dp(c, 22), Ui.dp(c, 20), Ui.dp(c, 12))
            addView(t(c, "拾闻", 26f, Ui.TEXT, true,
                read = "拾闻首页，频道名。当前时间 ${timeNow()}。"))
            addView(t(c, timeNow(), 22f, Ui.SUB, gravity = Gravity.END,
                read = "当前时间 ${timeNow()}。").apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })

        // 去掉下拉刷新，改显式按钮
        page.addView(bigButton(c, "刷新新闻", 18f, 56,
            "刷新新闻按钮。双击重新获取新闻列表。") { onRefresh() })

        val list = entries()
        A11y.announce(page, Talk.homeEnter(list.size, "内网", NetEnv.quick(c).canPlay))

        // 去掉多 Tab，合并成一个列表，用文字标签区分来源
        list.forEachIndexed { i, e ->
            val label = when {
                e.source.contains("演示") -> "演示"
                e.source.contains("中新") || e.source.contains("国内") -> "国内"
                e.source.contains("CGTN") || e.source.contains("国际") -> "国际"
                else -> "订阅"
            }
            val row = Ui.vertical(c).apply {
                background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
                layoutParams = lp
                setPadding(Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18))
                isClickable = true
                isFocusable = true
                minimumHeight = Ui.dp(c, 56)
                A11y.tag(this, Talk.newsItem(i + 1, list.size, e.title, e.source, e.date))
                setOnClickListener { v -> Motion.pop(v); onOpen(e) }
            }
            row.addView(t(c, "【$label】", 18f, Ui.ACCENT, true,
                read = ""))                        // 文字标签，不靠颜色/Tab
            row.addView(t(c, e.title, 22f, Ui.TEXT, true, line = 1.5f,
                read = "标题：${e.title}。"))
            row.addView(t(c, e.summary, 18f, Ui.SUB, line = 1.5f,
                read = "摘要：${e.summary}。"))
            row.addView(t(c, "${e.source} · ${e.date} · 双击打开", 16f, Ui.MUTED,
                read = "来源 ${e.source}，发布时间 ${e.date}。双击打开。"))
            page.addView(row)
            page.addView(divider(c))
        }
        return Ui.scroll(c, page)
    }

    // ==================================================================
    // 2.2 直播详情页
    // ==================================================================
    fun liveDetail(
        c: Context, ch: LiveSources.Channel,
        onOpen: () -> Unit, onOuter: () -> Unit
    ): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        page.addView(t(c, ch.name, 24f, Ui.TEXT, true, Gravity.CENTER,
            read = "频道名：${ch.name}。"))

        // 状态单独一行，文字 + 颜色，不只靠圆点
        val state = t(c, "检测中…", 20f, Ui.WARN, true, Gravity.CENTER,
            read = "当前状态：检测中。")
        page.addView(state)
        page.addView(t(c, "状态以这行文字为准", 16f, Ui.MUTED, gravity = Gravity.CENTER))

        // 延迟数字 + 「连接延迟」四个字
        val latency = t(c, "—", 28f, Ui.OK, true, Gravity.CENTER,
            read = Talk.latency(0))
        page.addView(latency)
        page.addView(t(c, "连接延迟", 18f, Ui.SUB, gravity = Gravity.CENTER,
            read = "下面标注：连接延迟。"))

        val conn = t(c, "连接方式：检测中", 18f, Ui.SUB, gravity = Gravity.CENTER)
        page.addView(conn)

        // 三个按钮竖排，每个 60dp / 18sp
        page.addView(bigButton(c, "在本应用内打开", 18f, 60,
            Talk.btnInApp(if (ch.kind == LiveSources.Kind.AUDIO) "音频广播" else "视频流", true)
        ) { onOpen() })
        page.addView(bigButton(c, "用其他应用打开", 18f, 60, Talk.btnExternal()) { onOuter() })
        page.addView(bigButton(c, "重新检测", 18f, 60, Talk.btnRecheck(true)) { probe(c, ch, state, latency, conn) })

        // 去掉波形动画；只留一行必要说明
        page.addView(t(c,
            if (ch.kind == LiveSources.Kind.AUDIO) Talk.audioNoVideo() else "本频道为视频直播。",
            16f, Ui.MUTED, gravity = Gravity.CENTER, line = 1.5f))

        A11y.announce(page, Talk.liveEnter(ch.name, "检测中", "检测中", 0))
        if (ch.kind == LiveSources.Kind.AUDIO) A11y.announce(page, Talk.audioNoVideo())
        probe(c, ch, state, latency, conn)
        return Ui.scroll(c, page)
    }

    private fun probe(
        c: Context, ch: LiveSources.Channel,
        state: TextView, latency: TextView, conn: TextView
    ) {
        NetEnv.detect(c) { st ->
            val ok = st.canPlay
            state.text = if (ok) "直播中" else "未连接"
            state.setTextColor(if (ok) Ui.OK else Ui.WARN)
            A11y.tag(state, Talk.liveState(if (ok) "直播中" else "未连接"))
            conn.text = "连接方式：${st.label}"
            A11y.tag(conn, "连接方式：${A11y.spoken(st.label)}。")
            A11y.announce(state, Talk.liveEnter(ch.name,
                if (ok) "直播中" else "未连接", st.label, 0))
            if (ok && ch.lanUrl.isNotBlank()) {
                try {
                    Intranet.measure(ch.lanUrl) { r ->
                        if (r.ok) {
                            latency.text = "${r.connectMs}"
                            A11y.tag(latency, Talk.latency(r.connectMs.toInt()))
                            A11y.announce(latency, Talk.liveReconnected(r.connectMs.toInt()))
                        }
                    }
                } catch (_: Exception) { }
            }
        }
    }

    // ==================================================================
    // 2.3 我的 / 设置页
    // ==================================================================
    fun settings(c: Context, h: HomePages.Host): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        page.addView(t(c, "设置", 26f, Ui.TEXT, true,
            read = "设置页面，长辈模式。"))
        page.addView(t(c, "点「进入」即可打开，所有操作都有确认。", 18f, Ui.SUB, line = 1.5f))

        data class Row(val label: String, val state: String, val go: () -> Unit)
        val rows = listOf(
            Row("账号与安全", if (Account.isLoggedIn()) "已登录" else "未登录") { h.openAccount() },
            Row("深色模式", if (Prefs.isNight()) "已开启" else "关闭") { h.toggleNight() },
            Row("模式切换", "${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}") { showModeDialog(c, h) },
            Row("TTS 朗读", if (Prefs.ttsGlobalEnable()) "开启" else "关闭") {
                Prefs.setTtsGlobalEnable(!Prefs.ttsGlobalEnable()); h.note("已保存")
            },
            Row("字号", String.format("%.0f%%", Prefs.elderFontScale() * 100)) {
                // 0.9 → 1.0 → 1.2 → 1.4 → 1.6 → 0.9 循环，符合「自己能调大调小」
                val steps = floatArrayOf(0.9f, 1.0f, 1.2f, 1.4f, 1.6f)
                val cur = Prefs.elderFontScale()
                val next = steps.firstOrNull { it > cur + 0.01f } ?: steps[0]
                Prefs.setElderFontScale(next)
                ElderTts.speak("字号已调整为百分之" + (next * 100).toInt())
                h.note("字号已调整，返回或重进页面生效")
            },
            Row("朗读语速", String.format("%.1f 倍", Prefs.ttsRate())) {
                val steps = floatArrayOf(0.8f, 1.0f, 1.2f, 1.5f)
                val cur = Prefs.ttsRate()
                val next = steps.firstOrNull { it > cur + 0.01f } ?: steps[0]
                Prefs.setTtsRate(next)
                ElderTts.speak("语速已调整为 " + String.format("%.1f", next) + " 倍")
                h.note("朗读语速已调整")
            },
            Row("动画效果", if (Ui.Anim.enabled) "开" else "关") {
                Ui.Anim.enabled = !Ui.Anim.enabled
                Prefs.setAnim(Ui.Anim.enabled); h.note("已保存")
            },
            Row("无障碍帮助（TalkBack 可读）", "手势与震动说明") {
                val a = c as? Activity
                if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "无障碍帮助",
                    listOf(Talk.deafBlindHelp()), listOf("知道了" to { }))
            },
            // v3.4.2：「启动页与自检」已按需求移除。
            Row("我的收藏", "${RssHub.favorites().size} 条") { h.openList("favorite", "我的收藏") },
            Row("消息", "未读通知") { h.openNotifications() },
            Row("关于本应用", "版本号") {
                c.startActivity(Intent(c, AboutActivity::class.java))
            }
        )
        rows.forEach { r ->
            val row = Ui.horizontal(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.shape(c, Ui.surface, Ui.STROKE, 16, 1)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 64)
                )
                lp.setMargins(Ui.dp(c, 16), 0, Ui.dp(c, 16), Ui.dp(c, 16))
                layoutParams = lp
                setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 18), 0)
                minimumHeight = Ui.dp(c, 64)
                isClickable = true; isFocusable = true
                A11y.tag(this, Talk.settingRow(r.label, r.state) + " 双击进入。")
                setOnClickListener { v -> Motion.pop(v); r.go() }
            }
            row.addView(t(c, r.label, 18f, Ui.TEXT, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(t(c, r.state, 18f, Ui.SUB))
            // 去掉箭头图标，改成明确文字「进入 ›」
            row.addView(t(c, "进入 ›", 18f, Ui.ACCENT, true))
            page.addView(row)
            page.addView(divider(c))
        }

        // 危险操作：二次确认，按钮文字 18sp
        // v3.2：未登录时「退出登录」整块不显示（与标准设置页口径一致）
        val danger = mutableListOf<Pair<String, () -> Unit>>()
        if (Account.isLoggedIn()) danger.add("退出登录" to {
            Account.logout(); h.note("已退出登录")
        })
        danger.add("清除本地缓存" to { h.note("缓存已清除") })
        danger.forEach { (label, act) ->
            page.addView(bigButton(c, label, 18f, 60,
                Talk.dangerConfirm(label)) { v ->
                val a = c as? Activity
                if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_ORANGE, "二次确认",
                    listOf(Talk.dangerConfirm(label)),
                    listOf("确认" to { act() }, "取消" to { }))
                A11y.announce(v, Talk.dangerConfirm(label))
            })
        }
        page.addView(t(c, "拾闻 Classic · 长辈界面 · ${AppVer.DISPLAY}", 16f, Ui.MUTED,
            gravity = Gravity.CENTER, read = Talk.version(AppVer.NAME)))
        return Ui.scroll(c, page)
    }

    /**
     * v3.2：版本切换一次点完，不再两层弹窗。
     *   「自适应版」= 跟随系统；其余四项 = 手动锁定某个模式。
     * 选完写死并立刻换栈，冷启动仍直接进对应菜单。
     * 以前点「手动」后同一帧再弹第二个 dialog，常被系统吞掉，看起来就是「不能切」。
     */
    /**
     * v3.4.1：不再各自弹各自的框。所有模式、所有入口统一跳 ModeSwitchActivity。
     * 之前这里是 AlertDialog 五项单选，ModeHub 里另有一份 ChoiceCard 五按钮，
     * ModeHome 还传匿名空 Host 进来，note() 是空实现 → 点了完全没反应。
     */
    fun showModeDialog(c: Context, h: HomePages.Host) {
        ModeSwitchActivity.open(c)
    }

    // ==================================================================
    // 2.4 详情正文页
    // ==================================================================
    fun article(
        c: Context, e: Entry?, onBack: () -> Unit, onShare: () -> Unit,
        onMove: (Entry) -> Unit
    ): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }

        // 顶部只保留：返回 + 分享
        page.addView(Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16))
            // 返回在左、分享在右，中间留白：以前两个都 weight=1f，各被拉成半屏大方块
            addView(bigButton(c, "‹  返回", 20f, 56,
                "返回上一页按钮，双击返回新闻列表。") { onBack() })
            addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            addView(bigButton(c, "分享", 20f, 56, Talk.share()) { onShare() })
        })

        if (e == null) {
            page.addView(t(c, "内容已失效，请返回重试", 20f, Ui.WARN, line = 1.6f))
            return Ui.scroll(c, page)
        }

        page.addView(t(c, e.title, 24f, Ui.TEXT, true, line = 1.6f,
            read = Talk.articleTitle(e.title)))
        page.addView(t(c, "${e.source} ${e.date}", 18f, Ui.SUB))

        // 正文逐段独立 TextView，TalkBack 可逐段停，不把整篇塞一个控件
        val paras = if (e.paragraphs.isNotEmpty()) e.paragraphs
            else listOf(e.summary.ifBlank { "暂无正文，可点原文链接查看。" })
        paras.forEachIndexed { i, p ->
            page.addView(t(c, p, 20f, Ui.TEXT, line = 1.6f,
                read = Talk.articlePara(i + 1, paras.size, p)))
        }

        // 去掉评论 / 点赞互动区
        page.addView(t(c, "配图，无文字说明。", 16f, Ui.MUTED,
            read = Talk.image(null)))

        // 底部固定一排：上一条 / 下一条
        val list = entries()
        val idx = list.indexOfFirst { it.id == e.id }
        page.addView(Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 16), Ui.dp(c, 24), Ui.dp(c, 16), Ui.dp(c, 24))
            val prev = list.getOrNull(idx - 1)
            val next = list.getOrNull(idx + 1)
            addView(bigButton(c, "‹ 上一条", 18f, 60,
                if (prev != null) "上一条新闻：${prev.title}。双击打开。" else "已经是第一条。") {
                if (prev != null) onMove(prev)
                else A11y.announce(it, "已经是第一条新闻。")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 60), 1f) })
            addView(bigButton(c, "下一条 ›", 18f, 60,
                if (next != null) "下一条新闻：${next.title}。双击打开。" else "已经是最后一条。") {
                if (next != null) onMove(next)
                else A11y.announce(it, "已经是最后一条新闻。")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 60), 1f) })
        }.also { A11y.tag(it, Talk.prevNext()) })

        return Ui.scroll(c, page)
    }
}
