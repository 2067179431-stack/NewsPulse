package com.newspulse.classic

import org.json.JSONArray
import org.json.JSONObject

/**
 * 视频源：属于测试项目，测试模式里可随时添加 / 删除。
 * 只本地保存名称与地址，不真拉流、不播放在线视频；视频页用它们生成节目占位。
 */
object VideoSources {

    private fun defaults(): List<Src> = listOf(
        Src("历史节目 · 演示源", "local://demo/history"),
        Src("架空城市频道 · 本地占位", "local://demo/fantasy")
    )

    fun all(): List<Src> {
        val raw = Prefs.videoSources()
        if (raw.isBlank() || raw == "[]") return defaults()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.optJSONObject(it) ?: JSONObject()
                Src(o.optString("name"), o.optString("url"))
            }
        } catch (_: Exception) {
            defaults()
        }
    }

    fun save(list: List<Src>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        Prefs.setVideoSources(a.toString())
    }

    fun add(name: String, url: String) {
        if (name.isBlank()) return
        val list = ArrayList(all())
        list.add(Src(name.trim(), url.trim()))
        save(list)
    }

    fun remove(index: Int) {
        val list = ArrayList(all())
        if (index in list.indices) {
            list.removeAt(index)
            save(list)
        }
    }

    fun reset() { Prefs.setVideoSources("[]") }

    /** 视频页「历史节目三排」的条目：每个源生成 3 期占位，不编造真实节目。 */
    fun entries(): List<Entry> {
        val out = ArrayList<Entry>()
        all().forEachIndexed { si, s ->
            for (i in 1..3) {
                out.add(Entry(
                    id = "vsrc:$si:$i",
                    title = "${s.name} · 第 $i 期",
                    summary = "视频源测试占位，接入公开节目单后替换",
                    source = s.name,
                    date = "—",
                    link = s.url
                ))
            }
        }
        while (out.size < 9) {
            val n = out.size + 1
            out.add(Entry("vsrc:ph:$n", "历史节目 · 第 $n 期",
                "视频源预留位", "拾闻演示源", "—"))
        }
        return out.take(9)
    }
}
