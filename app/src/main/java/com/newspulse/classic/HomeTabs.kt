package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 4.0.5：首页顶部栏目（最多 9 个），按新闻客户端的惯例排：
 * 「精选 / 虚拟」固定，其余是科技、财经、体育、国际、社会、军事……
 * 视频、迈进2027、直播、广播、收藏、我的作为功能栏目可选。
 */
object HomeTabs {

    data class Item(
        val id: String,
        val label: String,
        val locked: Boolean = false,
        val isNew: Boolean = false,
        /** 对应 Entry.category，null 表示不是纯分类栏目。 */
        val cat: String? = null,
        val desc: String = ""
    )

    const val MAX = 9
    const val DEFAULT = "featured,virtual,video,2027,tech,finance,society,sports,world"

    val ALL: List<Item> = listOf(
        Item("featured", "精选", locked = true, desc = "头条、突发与专栏"),
        Item("virtual", "虚拟", locked = true, desc = "富士世界与开发平台"),
        Item("tech", "科技", cat = "科技", desc = "AI、芯片、数码与互联网"),
        Item("finance", "财经", cat = "经济", desc = "股市、消费与产业"),
        Item("sports", "体育", cat = "体育", desc = "赛事、球队与运动员"),
        Item("world", "国际", cat = "国际", desc = "全球局势与周边"),
        Item("society", "社会", cat = "社会", desc = "民生、社区与身边事"),
        Item("military", "军事", cat = "军事", desc = "国防、装备与演训"),
        Item("culture", "文化", cat = "文化", desc = "文博、影视与读书"),
        Item("entertainment", "娱乐", cat = "娱乐", desc = "明星、综艺与票房"),
        Item("health", "健康", cat = "健康", desc = "医院、药品与养生"),
        Item("edu", "教育", cat = "教育", desc = "升学、校园与考试"),
        Item("auto", "汽车", cat = "汽车", desc = "新车、车企与销量"),
        Item("house", "房产", cat = "房产", desc = "楼市、政策与租房"),
        Item("law", "法治", cat = "法治", desc = "案件、执法与立法"),
        Item("traffic", "交通", cat = "交通", desc = "铁路、航班与出行"),
        Item("video", "视频", desc = "往期节目与视频直播"),
        Item("2027", "迈进2027", isNew = true, desc = "倒计时、节假日与心愿"),
        Item("live", "直播", desc = "广播流与视频流总览"),
        Item("audio", "广播", desc = "只显示广播音频频道"),
        Item("favorite", "收藏", desc = "我收藏的新闻"),
        Item("mine", "我的", desc = "账户、收藏与系统设置")
    )

    fun item(id: String): Item? = ALL.firstOrNull { it.id == id }

    fun label(id: String): String = item(id)?.label ?: id

    /** 读取有效栏目列表：永远保证精选、虚拟开启，过滤未知项，最多 9 个。 */
    fun enabled(): MutableList<String> {
        val raw = Prefs.homeTabs().split(",").map { it.trim() }.filter { it.isNotBlank() }
        val validIds = ALL.map { it.id }.toSet()
        val out = ArrayList<String>()
        out.add("featured")
        out.add("virtual")
        raw.forEach { if (it in validIds && it !in out) out.add(it) }
        if (raw.none { it in validIds } && Prefs.homeTabs().isBlank()) {
            DEFAULT.split(",").drop(2).forEach { if (it !in out) out.add(it) }
        }
        while (out.size > MAX) out.removeAt(out.size - 1)
        return out
    }

    fun save(ids: List<String>) {
        val clean = ArrayList<String>()
        clean.add("featured"); clean.add("virtual")
        ALL.forEach { item ->
            if (item.id != "featured" && item.id != "virtual" && item.id in ids && clean.size < MAX) {
                clean.add(item.id)
            }
        }
        Prefs.setHomeTabs(clean.joinToString(","))
    }

    fun showPicker(a: Activity, onChanged: () -> Unit) {
        val c = a as Context
        val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val current = enabled()
        var overlayRef: FrameLayout? = null

        val overlay = FrameLayout(c).apply {
            setBackgroundColor(0x99000000.toInt())
            isClickable = true
            isFocusableInTouchMode = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP) {
                    dismissPicker(host, overlayRef)
                    onChanged()
                    true
                } else false
            }
            // 4.0.13：点遮罩空白处也能关闭并刷新栏目条，不再像点不动
            setOnClickListener {
                dismissPicker(host, overlayRef)
                onChanged()
            }
        }
        val sheet = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(c, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 16), Ui.dp(c, 12))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply { setMargins(Ui.dp(c, 8), 0, Ui.dp(c, 8), Ui.dp(c, 10)) }
            // 4.0.13：卡片自身吞掉点击，别让点空白处穿透到遮罩把面板关掉
            setOnClickListener { }
        }
        val titleRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(Ui.text(c, "首页栏目设置", 18f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        titleRow.addView(Ui.text(c, "已开启 ${current.size}/$MAX", 12f, Ui.ACCENT, true).apply {
            tag = "count"
            background = Ui.shape(c, 0x00000000, Ui.ACCENT, 10, 1)
            setPadding(Ui.dp(c, 9), Ui.dp(c, 5), Ui.dp(c, 9), Ui.dp(c, 5))
        })
        sheet.addView(titleRow)
        sheet.addView(Ui.text(c,
            "按新闻客户端的分类排：科技、财经、体育、国际……最多同时开启 9 个；「精选」与「虚拟」固定不可关。",
            11.5f, Ui.SUB).apply { setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8)) })

        val rowsBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun refreshRows() {
            rowsBox.removeAllViews()
            titleRow.findViewWithTag<TextView>("count")?.text = "已开启 ${current.size}/$MAX"
            ALL.forEach { item ->
                val on = current.contains(item.id)
                val locked = item.locked
                val row = LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.shape(c,
                        if (on) Ui.SURFACE2 else 0x00000000,
                        if (on) Ui.ACCENT else Ui.STROKE, 12, 1)
                    setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
                    minimumHeight = Ui.dp(c, 50)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, Ui.dp(c, 3), 0, Ui.dp(c, 3)) }
                    if (!locked) {
                        isClickable = true; isFocusable = true
                        contentDescription = item.label + if (on) "，已开启" else "，已关闭"
                        setOnClickListener {
                            if (current.contains(item.id)) {
                                current.remove(item.id)
                            } else {
                                if (current.size >= MAX) {
                                    Dialogs.toast(c, "最多开启 $MAX 个栏目，请先关一个")
                                    return@setOnClickListener
                                }
                                current.add(item.id)
                                current.sortBy { id -> ALL.indexOfFirst { it.id == id } }
                            }
                            Motion.pop(this)
                            save(current)
                            refreshRows()
                        }
                    }
                }
                row.addView(View(c).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)).apply {
                        setMargins(0, 0, Ui.dp(c, 10), 0)
                    }
                    background = Ui.shape(c, if (on) Ui.ACCENT else Ui.MUTED, 0, 4)
                })
                val texts = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val labelRow = LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                labelRow.addView(Ui.text(c, item.label, 14.5f, if (on) Ui.TEXT else Ui.SUB, true))
                if (item.isNew) {
                    labelRow.addView(Ui.text(c, "NEW", 9f, Ui.WHITE, true, Gravity.CENTER).apply {
                        background = Ui.shape(c, 0xFFFF7A45.toInt(), 0, 6)
                        setPadding(Ui.dp(c, 5), Ui.dp(c, 1), Ui.dp(c, 5), Ui.dp(c, 1))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(Ui.dp(c, 6), 0, 0, 0) }
                    })
                }
                texts.addView(labelRow)
                texts.addView(Ui.text(c,
                    if (locked) "固定栏目 · 不可关闭" else item.desc,
                    11f, Ui.MUTED).apply { setPadding(0, Ui.dp(c, 2), 0, 0) })
                row.addView(texts)
                row.addView(Ui.text(c, if (locked) "固定" else if (on) "已开启" else "已关闭",
                    if (locked) 11.5f else 12f,
                    if (locked) Ui.MUTED else if (on) Ui.ACCENT else Ui.SUB, true).apply {
                    if (!locked) {
                        background = Ui.shape(c,
                            if (on) Ui.accentFill else 0x00000000,
                            if (on) 0 else Ui.STROKE, 10, 1)
                        if (on) setTextColor(Ui.WHITE)
                        setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5))
                    }
                })
                rowsBox.addView(row)
            }
        }
        refreshRows()
        val scroll = ScrollView(c).apply {
            isFillViewport = false
            addView(rowsBox)
        }
        sheet.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 360)
        ))
        val done = V4.primaryButton(c, "完成", {
            dismissPicker(host, overlayRef)
            onChanged()
        }).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
        }
        sheet.addView(done)
        overlay.addView(sheet)
        overlayRef = overlay
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.slideUpIn(sheet, 44, 220L)
    }

    private fun dismissPicker(host: ViewGroup, overlay: FrameLayout?) {
        if (overlay == null) return
        overlay.isClickable = false
        overlay.isFocusable = false
        val sheet = overlay.getChildAt(0)
        if (Ui.Anim.enabled && sheet != null) {
            Ui.slideDownOut(sheet, 44, 150L)
            overlay.animate().cancel()
            overlay.animate().alpha(0f).setDuration(150L).withEndAction {
                try { host.removeView(overlay) } catch (_: Exception) { }
            }.start()
        } else {
            try { host.removeView(overlay) } catch (_: Exception) { }
        }
    }
}