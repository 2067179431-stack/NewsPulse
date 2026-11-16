package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

/**
 * 搜索页：顶部输入实时过滤本地条目 + 虚拟/直播/爆料演示条目，
 * 历史词 chips，结果逐条错峰淡入，不再硬切。
 */
class SearchActivity : AppCompatActivity() {

    private lateinit var input: EditText
    private lateinit var historyBox: LinearLayout
    private lateinit var resultBox: LinearLayout
    private lateinit var countLine: android.widget.TextView
    private var all: List<Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.WINDOW) }

        val bar = Ui.horizontal(c).apply {
            setBackgroundColor(Ui.BRAND)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12))
            addView(Ui.text(c, "‹  返回", 15f, Ui.WHITE, true).apply {
                setOnClickListener { finish() }
            })
            val edit = EditText(c).apply {
                hint = "输入关键词，实时过滤"
                setTextColor(Ui.WHITE)
                setHintTextColor(0xFFD1D5FA.toInt())
                textSize = 14f
                background = Ui.rounded(0x33FFFFFF, 0, 6)
                setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(Ui.dp(c, 10), 0, Ui.dp(c, 8), 0) }
            }
            this@SearchActivity.input = edit
            addView(edit)
            addView(Ui.text(c, "清除", 12f, Ui.WHITE, true).apply {
                setOnClickListener { input.setText("") }
            })
        }
        root.addView(bar)

        val body = Ui.vertical(c).apply {
            setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24))
        }
        historyBox = Ui.horizontal(c).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 8))
            layoutParams = lp
        }
        body.addView(Ui.text(c, "历史搜索", 12f, Ui.SUB, true).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), 0, 0)
            layoutParams = lp
        })
        body.addView(historyBox)

        countLine = Ui.text(c, "", 11f, Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 6))
            layoutParams = lp
        }
        body.addView(countLine)
        resultBox = Ui.vertical(c)
        body.addView(resultBox)
        root.addView(body)
        setContentView(Ui.scroll(c, root))

        all = collect()
        renderHistory()
        filter("")

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                filter(s?.toString().orEmpty())
            }
        })
    }

    private fun collect(): List<Entry> {
        val out = ArrayList<Entry>()
        DemoData.news().forEach {
            out.add(Entry("demo:${it.id}", it.title, it.summary, it.source, "", it.link))
        }
        RssHub.articleCache().forEach {
            out.add(Entry("rss:${it.id}", it.title, it.summary, it.source, "", it.link))
        }
        out.addAll(NewsSources.live())
        out.addAll(NewsSources.tip())
        out.addAll(NewsSources.history())
        return out.distinctBy { it.id }
    }

    private fun filter(q: String) {
        val key = q.trim().lowercase()
        val list = if (key.isEmpty()) emptyList() else all.filter {
            it.title.lowercase().contains(key) ||
                it.summary.lowercase().contains(key) ||
                it.source.lowercase().contains(key)
        }
        resultBox.removeAllViews()
        countLine.text = if (key.isEmpty())
            "输入关键词开始搜索 · 本地 ${all.size} 条可检索"
        else
            "找到 ${list.size} 条结果 · 关键词「${q.trim()}」"
        if (list.isEmpty()) {
            resultBox.addView(Ui.text(this,
                if (key.isEmpty()) "支持标题、摘要与来源的实时过滤。" else "没有匹配内容。",
                13f, Ui.SUB).apply { gravity = Gravity.CENTER })
            return
        }
        list.take(40).forEach { e ->
            resultBox.addView(Ui.newsRow(this, e) { openDetail(it) })
        }
        Ui.stagger(resultBox, 45L)
        if (key.isNotEmpty() && list.isNotEmpty()) saveHistory(q.trim())
    }

    private fun openDetail(e: Entry) {
        val i = Intent(this, DetailActivity::class.java)
        Entry.putInto(i, e)
        startActivity(i)
    }

    // ---------- 历史词 ----------

    private fun history(): List<String> = try {
        val a = JSONArray(Prefs.searchHistory())
        (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
    } catch (_: Exception) {
        emptyList()
    }

    private fun saveHistory(q: String) {
        val list = (listOf(q) + history()).distinct().take(8)
        val a = JSONArray()
        list.forEach { a.put(it) }
        Prefs.setSearchHistory(a.toString())
        renderHistory()
    }

    private fun renderHistory() {
        val c = this as Context
        historyBox.removeAllViews()
        val list = history()
        if (list.isEmpty()) {
            historyBox.addView(Ui.text(c, "暂无", 11f, Ui.SUB))
            return
        }
        list.forEach { word ->
            historyBox.addView(Ui.text(c, word, 11f, Ui.BRAND, false, Gravity.CENTER).apply {
                background = Ui.rounded(Ui.chip, Ui.BRAND, 8, Ui.dp(c, 1))
                setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, 0, Ui.dp(c, 8), 0)
                layoutParams = lp
                setOnClickListener { input.setText(word) }
            })
        }
        historyBox.addView(Ui.text(c, "清空", 11f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6))
            setOnClickListener {
                Prefs.setSearchHistory("[]")
                renderHistory()
            }
        })
    }
}
