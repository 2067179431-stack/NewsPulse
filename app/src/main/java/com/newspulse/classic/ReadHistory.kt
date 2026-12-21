package com.newspulse.classic

import org.json.JSONArray
import org.json.JSONObject

/**
 * 4.0.17 阅读历史：真实记录用户在详情页打开过的文章。
 * 只存本机（不上传、不统计），最多保留 100 条，去重按链接/ID。
 * 「我的 → 阅读历史」可看、可逐条删除、可一键清空。
 */
object ReadHistory {

    private const val KEY = "v4_read_history"
    private const val MAX = 100

    data class Item(
        val id: String,
        val title: String,
        val source: String,
        val date: String,
        val link: String,
        val imageUrl: String,
        val timestamp: Long
    ) {
        fun toEntry(): Entry = Entry(
            id = id, title = title, summary = "", source = source,
            date = date, link = link, imageUrl = imageUrl, timestamp = timestamp
        )

        fun json(): JSONObject = JSONObject()
            .put("id", id).put("title", title).put("source", source)
            .put("date", date).put("link", link).put("image", imageUrl)
            .put("ts", timestamp)
    }

    private fun parse(raw: String): MutableList<Item> {
        if (raw.isBlank()) return mutableListOf()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val title = o.optString("title")
                if (title.isBlank()) return@mapNotNull null
                Item(
                    id = o.optString("id"), title = title,
                    source = o.optString("source"), date = o.optString("date"),
                    link = o.optString("link"), imageUrl = o.optString("image"),
                    timestamp = o.optLong("ts", 0L)
                )
            }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun list(): List<Item> = parse(Prefs.raw(KEY))

    /** 详情页打开时调用；演示/占位条目不计入。 */
    fun record(e: Entry) {
        if (e.title.isBlank() || e.title.startsWith("暂无") || e.id.startsWith("demo:")) return
        if (e.source.contains("演示")) return
        val list = parse(Prefs.raw(KEY))
        list.removeAll { it.id == e.id || (e.link.isNotBlank() && it.link == e.link) }
        list.add(0, Item(
            id = e.id, title = e.title, source = e.source, date = e.date,
            link = e.link, imageUrl = e.imageUrl,
            timestamp = System.currentTimeMillis()
        ))
        save(list.take(MAX))
    }

    fun remove(item: Item) {
        save(parse(Prefs.raw(KEY)).filterNot { it.id == item.id && it.timestamp == item.timestamp })
    }

    fun clear() = Prefs.putRaw(KEY, "[]")

    private fun save(list: List<Item>) {
        val a = JSONArray()
        list.forEach { a.put(it.json()) }
        Prefs.putRaw(KEY, a.toString())
    }
}
