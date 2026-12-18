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
 * 4.0.4：首页顶部栏目（最多 9 个），首页「精选」与「虚拟」固定开启不可关闭，
 * 其余栏目可由状态行右侧的栏目设置按钮自由开关；全部关闭后仅保留首页与虚拟。
 */
object HomeTabs {

    data class Item(val id: String, val label: String, val locked: Boolean = false, val isNew: Boolean = false)

    const val MAX = 9
    const val DEFAULT = "featured,virtual,video,2027"

    val ALL: List<Item> = listOf(
        Item("featured", "精选", locked = true),
        Item("virtual", "虚拟", locked = true),
        Item("video", "视频"),
        Item("2027", "迈进2027", isNew = true),
        Item("live", "直播"),
        Item("audio", "广播"),
        Item("tip", "爆料"),
        Item("favorite", "收藏"),
        Item("mine", "我的")
    )

    fun label(id: String): String = ALL.firstOrNull { it.id == id }?.label ?: id

    /** 读取有效栏目列表：永远保证精选、虚拟开启，过滤未知项，最多 9 个。 */
    fun enabled(): MutableList<String> {
        val raw = Prefs.homeTabs().split(",").map { it.trim() }.filter { it.isNotBlank() }
        val validIds = ALL.map { it.id }.toSet()
        val out = ArrayList<String>()
        out.add("featured")
        out.add("virtual")
        raw.forEach { if (it in validIds && it !in out) out.add(it) }
        // 如果旧配置只有默认或损坏，保持用户原本 4 栏体验
        if (raw.none { it in validIds && it != "featured" && it != "virtual" } && Prefs.homeTabs().isBlank()) {
            listOf("video", "2027").forEach { if (it !in out) out.add(it) }
        }
        while (out.size > MAX) out.removeAt(out.size - 1)
        return out
    }

    fun save(ids: List<String>) {
        val clean = ArrayList<String>()
        clean.add("featured"); clean.add("virtual")
        ALL.forEach { item ->
            if (item.id != "featured" && item.id != "virtual" && item.id in ids && clean.size < MAX) clean.add(item.id)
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
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
        sheet.addView(Ui.text(c, "首页「精选」与「虚拟」固定开启不可关闭；其余栏目可自由开关，最多同时开启 9 个。", 11.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8))
        })

        val rowsBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun refreshRows() {
            rowsBox.removeAllViews()
            val countTv = titleRow.findViewWithTag<TextView>("count")
            countTv?.text = "已开启 ${current.size}/$MAX"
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
                    minimumHeight = Ui.dp(c, 52)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, Ui.dp(c, 3), 0, Ui.dp(c, 3)) }
                    if (!locked) {
                        isClickable = true; isFocusable = true
                        setOnClickListener {
                            if (current.contains(item.id)) {
                                current.remove(item.id)
                            } else {
                                if (current.size >= MAX) {
                                    Dialogs.toast(c, "最多开启 $MAX 个栏目，请先关闭一个")
                                    return@setOnClickListener
                                }
                                current.add(item.id)
                                // 保持栏目原始顺序
                                current.sortBy { id -> ALL.indexOfFirst { it.id == id } }
                            }
                            Motion.pop(this)
                            save(current)
                            refreshRows()
                        }
                    }
                }
                val dot = View(c).apply {
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)).apply {
                        setMargins(0, 0, Ui.dp(c, 10), 0)
                    }
                    background = Ui.shape(c, if (on) Ui.ACCENT else Ui.MUTED, 0, 4)
                }
                row.addView(dot)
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
                    if (locked) "固定栏目 · 不可关闭"
                    else if (item.id == "video") "视频直播与往期节目"
                    else if (item.id == "2027") "倒计时、节假日与愿望清单"
                    else if (item.id == "live") "广播流与视频流总览"
                    else if (item.id == "audio") "只显示广播音频频道"
                    else if (item.id == "tip") "查看与管理我的爆料草稿"
                    else if (item.id == "favorite") "我收藏的新闻"
                    else "账户、收藏与系统设置",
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
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 330)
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
        Ui.slideDownIn(sheet)
    }

    private fun dismissPicker(host: ViewGroup, overlay: FrameLayout?) {
        if (overlay == null) return
        overlay.animate().alpha(0f).setDuration(160L).withEndAction {
            try { host.removeView(overlay) } catch (_: Exception) { }
        }.start()
    }
}
