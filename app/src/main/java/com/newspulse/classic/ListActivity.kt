package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 「查看更多」落点：某一栏的完整列表页。点条目再进详情正文页。
 * v3.4.3：这一页现在有专属 UI（MoreDetail 概览头 + 专属操作行 + 空态），
 * 不再只是套一个和首页栏目一样的小标题。
 */
class ListActivity : AppCompatActivity(), HomePages.Host {

    private lateinit var body: FrameLayout
    private var kind: String = HomePages.KIND_DOMESTIC
    private var pageTitle: String = "完整列表"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        kind = intent.getStringExtra("kind") ?: HomePages.KIND_DOMESTIC
        pageTitle = intent.getStringExtra("title") ?: "完整列表"

        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.WINDOW)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(topBar(c))
        body = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(body)
        setContentView(root)
        load()
    }

    private fun topBar(c: Context): LinearLayout = Ui.horizontal(c).apply {
        setBackgroundColor(Ui.topBarBg)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
        addView(Ui.navBack(c))
        val t = Ui.text(c, pageTitle, 16f, Ui.WHITE, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(t)
        addView(Ui.navSpacer(c))
    }

    private var rowsRef: LinearLayout? = null
    private var countRef: TextView? = null

    /**
     * soft=true = 点「刷新」或下拉：复用现有列表容器，不在数据回来前清空 body。
     * 新数据回调里才 removeAllViews + 重新填行，中间没有空白窗口。
     */
    private fun load(soft: Boolean = false) {
        val c = this as Context
        val rows: LinearLayout
        if (soft && rowsRef != null) {
            rows = rowsRef!!
        } else {
            val wrap = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 12)) }
            rows = Ui.vertical(c)
            rows.addView(Ui.loadingRow(c))
            // 专属概览头：栏目标题 / 说明 / 条目数 / 本地缓存标注
            wrap.addView(MoreDetail.header(c, pageTitle, kind, 0))
            wrap.addView(rows)
            // 这一页已经是完整列表，不再摆「查看更多 ›」；改成刷新 + 返回
            wrap.addView(MoreDetail.actions(c,
                { load(true) }, { Ui.exit(this) }))
            rowsRef = rows
            countRef = wrap.findViewWithTag<TextView>("md_count")
            body.removeAllViews()
            body.addView(Ui.scroll(c, wrap))
        }

        fun fill(list: List<Entry>, status: String) {
            rows.removeAllViews()
            if (list.isEmpty()) rows.addView(MoreDetail.empty(c, kind))
            else list.forEach { e -> rows.addView(Ui.newsRow(c, e) { openDetail(it) }) }
            Ui.stagger(rows, 50L)
            // 概览头里的数量就地更新，不重建头部、不丢滚动位置
            countRef?.text = "共 ${list.size} 条"
            countRef?.contentDescription = "本栏目共 ${list.size} 条。"
            note(status)
        }

        when (kind) {
            HomePages.KIND_DOMESTIC -> NewsSources.domestic { l, st -> fill(l, st) }
            HomePages.KIND_WORLD -> NewsSources.world { l, st -> fill(l, st) }
            HomePages.KIND_VIRTUAL -> NewsSources.virtual(c) { l, st -> fill(l, st) }
            HomePages.KIND_VIDEO -> fill(VideoSources.entries(), "历史节目占位")
            HomePages.KIND_LIVE -> fill(NewsSources.live(), "直播占位")
            HomePages.KIND_TIP -> fill(NewsSources.tip(), "爆料占位")
            "search" -> {
                val q = intent.getStringExtra("keyword").orEmpty()
                note("正在搜索「$q」…")
                NewsSources.domestic { d, _ ->
                    NewsSources.world { w, _ ->
                        NewsSources.virtual(c) { v, _ ->
                            val all = (d + w + v).distinctBy { it.id }.filter {
                                it.title.contains(q, true) || it.summary.contains(q, true)
                            }
                            fill(all, "匹配 ${all.size} 条")
                        }
                    }
                }
            }
            "favorite" -> {
                val l = RssHub.favorites().map {
                    Entry(it.id, it.title, it.summary, it.source, "", it.link)
                }
                fill(l, "收藏 ${l.size} 条")
                // 收藏页每行补一个「取消收藏」，点完原地重列
                // 倒序插入，避免边遍历边 addView 打乱索引
                for (i in l.indices.reversed()) {
                    val entry = l[i]
                    val btn = Ui.button(c, "取消收藏") {
                        RssHub.saveFavorites(RssHub.favorites().filterNot { it.id == entry.id })
                        load(true)
                        note("已取消收藏")
                    }
                    rows.addView(btn, i + 1)
                }
            }
            "message", "settings", "notifications" -> {
                rowsRef = null
                body.removeAllViews()
                val page = when (kind) {
                    "message" -> HomePages.message(this)
                    // v3.4.1：严格按用户存下来的模式分派，不再参考运行时系统态。
                    // 之前 A11y.mode 会在 TalkBack 开着时把手动选的标准页渲染成盲人版。
                    "settings" -> when (Prefs.uiMode()) {
                        A11y.CHOICE_BLIND -> BlindPages.settings(this, this)
                        A11y.CHOICE_ELDER -> ElderPages.settings(this, this)
                        else -> HomePages.settings(this)
                    }
                    else -> HomePages.notifications(this)
                }
                body.addView(page)
                note("")
            }
            else -> fill(emptyList(), "未知栏目")
        }
    }

    // ---------- HomePages.Host ----------

    override fun ctx(): Context = this
    override fun openList(kind: String, title: String) {
        val i = Intent(this, ListActivity::class.java)
        i.putExtra("kind", kind); i.putExtra("title", title)
        startActivity(i)
    }
    override fun openDetail(e: Entry) {
        val i = Intent(this, DetailActivity::class.java)
        Entry.putInto(i, e)
        startActivity(i)
    }
    override fun note(msg: String) { if (msg.isNotBlank()) Dialogs.toast(this, msg) }
    override fun openLogin() { openAccount() }
    override fun openAccount() {
        startActivity(Intent(this, AccountActivity::class.java))
    }
    override fun openTest() { Dialogs.password(this) { startActivity(Intent(this, TestModeActivity::class.java)) } }
    override fun toggleNight() {
        // v3.4.2：只交给 Theme / AppCompatDelegate，绝不手动 recreate
        Theme.toggle(this)
    }
    override fun openNotifications() { openList("notifications", "通知") }
}
