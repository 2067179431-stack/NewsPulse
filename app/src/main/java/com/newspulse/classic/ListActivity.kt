package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** 「查看更多」落点：某一栏的完整列表页。点条目再进详情正文页。 */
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
        setBackgroundColor(Ui.BRAND)
        setPadding(Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10))
        val back = Ui.text(c, "‹  返回", 15f, Ui.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { finish() }
        }
        addView(back)
        val t = Ui.text(c, pageTitle, 16f, Ui.WHITE, true, Gravity.CENTER).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        addView(t)
    }

    private var rowsRef: LinearLayout? = null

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
            wrap.addView(Ui.section(c, pageTitle))
            wrap.addView(rows)
            wrap.addView(Ui.actionRow(c, { load(true) }, { note("已经是完整列表了") }))
            rowsRef = rows
            body.removeAllViews()
            body.addView(Ui.scroll(c, wrap))
        }

        fun fill(list: List<Entry>, status: String) {
            rows.removeAllViews()
            if (list.isEmpty()) rows.addView(Ui.text(c, "暂无内容", 13f, Ui.SUB))
            else list.forEach { e -> rows.addView(Ui.newsRow(c, e) { openDetail(it) }) }
            Ui.stagger(rows, 50L)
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
                    "settings" -> HomePages.settings(this)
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
        Prefs.setNight(!Prefs.isNight())
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (Prefs.isNight()) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        )
        recreate()
    }
    override fun openNotifications() { openList("notifications", "通知") }
}
