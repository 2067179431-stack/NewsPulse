package com.newspulse.classic

import org.json.JSONObject

/** 测试模式里的订阅源。 */
data class Src(val name: String, val url: String) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("url", url)
    }

    companion object {
        fun from(o: JSONObject): Src = Src(o.optString("name"), o.optString("url"))
    }
}

/** 一条新闻：只保存标题、摘要、原文链接与元信息，不保存全文。 */
data class NewsItem(
    val id: String,
    val title: String,
    val link: String,
    val summary: String,
    val source: String,
    val time: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("link", link)
        put("summary", summary); put("source", source); put("time", time)
    }

    companion object {
        fun from(o: JSONObject): NewsItem = NewsItem(
            id = o.optString("id"),
            title = o.optString("title"),
            link = o.optString("link"),
            summary = o.optString("summary"),
            source = o.optString("source"),
            time = o.optLong("time", 0L)
        )
    }
}
