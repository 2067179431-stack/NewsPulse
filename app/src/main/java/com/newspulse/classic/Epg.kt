package com.newspulse.classic

import org.json.JSONArray
import org.json.JSONObject

/**
 * EPG 节目单 v3.5：按频道分开，内置两条真实节目，不再编造模板节目。
 *
 * 用户定稿（只有这两条）：
 *   - 富士高清测试频道 live:v:1 → 全天播《海河》纪录片
 *   - 富士广电音乐之声 live:a:1 → 全天音乐
 * 其余频道一律「本频道暂无节目单」，不生成占位节目、不显示「节目单数据暂未获取」。
 *
 * 之前只有一份全局 Prefs.epg()，所以视频频道会串出音乐之声的节目 —— 这是
 * 真机截图里「富士高清测试频道」下面写着「午间新闻 · 富士广电音乐之声」的原因。
 *
 * 资源包仍可覆盖：epg.json 里写 channels{ "live:v:1": {...} } 按频道覆盖；
 * 也兼容旧的全局 {now,next,全天} 形式，作为未命中频道的兜底。
 */
object Epg {

    data class Schedule(
        val now: String,
        val next: String,
        val all: List<Pair<String, String>>,
        val source: String
    )

    /** 公开供页面判断「无节目单」，避免字符串比较。 */
    val NONE = Schedule(
        "本频道暂无节目单", "本频道暂无节目单", emptyList(), "无"
    )

    /** 内置真实节目，只有这两个频道有。 */
    private val BUILTIN: Map<String, Schedule> = mapOf(
        "live:a:1" to Schedule(
            "全天音乐",
            "全天音乐 · 不间断播出",
            listOf(
                "00:00" to "全天音乐",
                "06:00" to "全天音乐",
                "12:00" to "全天音乐",
                "18:00" to "全天音乐"
            ),
            "内置"
        ),
        "live:v:1" to Schedule(
            "海河（纪录片）",
            "海河（纪录片）· 全天轮播",
            listOf(
                "00:00" to "海河（纪录片）",
                "06:00" to "海河（纪录片）",
                "12:00" to "海河（纪录片）",
                "18:00" to "海河（纪录片）"
            ),
            "内置"
        )
    )

    private fun obj(): JSONObject = try {
        JSONObject(Prefs.epg())
    } catch (_: Exception) {
        JSONObject()
    }

    private fun parseDay(a: JSONArray?): List<Pair<String, String>> {
        if (a == null) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val t = o.optString("time", "")
            val n = o.optString("title", "")
            if (t.isNotBlank() && n.isNotBlank()) out.add(t to n)
        }
        return out
    }

    private fun fromJson(o: JSONObject, src: String): Schedule = Schedule(
        o.optString("now", "").ifBlank { "本频道暂无节目单" },
        o.optString("next", "").ifBlank { "本频道暂无节目单" },
        parseDay(o.optJSONArray("全天")),
        src
    )

    /**
     * 按频道取节目单：资源包 channels[id] > 内置两条 > 无。
     *
     * 注意：**不再用资源包的全局 now/next 兜底**。真机截图里「富士高清测试
     * 频道」下面写着「午间新闻 · 富士广电音乐之声」，就是旧代码把一份全局
     * EPG 套到所有频道上造成的。全局字段只作格式兼容保留，不参与按频道取值。
     */
    fun forChannel(id: String): Schedule {
        if (id.isNotBlank()) {
            val o = obj()
            val ch = o.optJSONObject("channels")
            val hit = ch?.optJSONObject(id)
            if (hit != null) return fromJson(hit, "资源包")
        }
        BUILTIN[id]?.let { return it }
        return NONE
    }

    /** 名称兜底：自定义源没有内置 id 时按频道名认。 */
    fun forChannel(id: String, name: String): Schedule {
        val byId = forChannel(id)
        if (byId !== NONE) return byId
        val key = when {
            name.contains("音乐之声") -> "live:a:1"
            name.contains("高清测试") || name.contains("海河") -> "live:v:1"
            else -> ""
        }
        return if (key.isBlank()) NONE else forChannel(key)
    }

    fun has(id: String, name: String = ""): Boolean =
        forChannel(id, name) !== NONE

    fun now(id: String, name: String = ""): String = forChannel(id, name).now
    fun next(id: String, name: String = ""): String = forChannel(id, name).next
    fun all(id: String, name: String = ""): List<Pair<String, String>> =
        forChannel(id, name).all
    fun sourceOf(id: String, name: String = ""): String = forChannel(id, name).source

    fun describe(id: String, name: String = ""): String {
        val s = forChannel(id, name)
        if (s === NONE) return "节目单。本频道暂无节目单。"
        val tail = if (s.all.isEmpty()) "" else "全天共 ${s.all.size} 档，均为${s.now}。"
        return "节目单。现在正在播出：${s.now}。接下来：${s.next}。$tail"
    }

    // ---------- 无参兼容：取当前正在看的频道 ----------
    private fun cur(): Pair<String, String> =
        Prefs.lastChannelId() to Prefs.lastChannelName()

    fun has(): Boolean = has(cur().first, cur().second)
    fun now(): String = now(cur().first, cur().second)
    fun next(): String = next(cur().first, cur().second)
    fun all(): List<Pair<String, String>> = all(cur().first, cur().second)
    fun describe(): String = describe(cur().first, cur().second)
}
