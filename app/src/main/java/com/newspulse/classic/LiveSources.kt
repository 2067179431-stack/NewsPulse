package com.newspulse.classic

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 直播源（v22）：内置 6 个频道位 + 测试模式可添加的自定义源。
 *
 * 内置 3 个可用：音频 1（富士广电音乐之声）+ 视频 2（富士高清测试频道 / 幻享视界）。
 * 其余位置是「暂未接入」占位，不编造频道名。
 *
 * v22 变化：
 *  - 自定义直播源落 SharedPreferences，测试模式里可「添加 / 删除 / 恢复默认」，
 *    保存即生效，首页直播列表与直播详情按同一份数据渲染；
 *  - 能否播放由 NetEnv 判定（只允许 WiFi 内网 / WAPI 内网 / VPN 内网），
 *    播放地址一律用内网 lanUrl，不再拿 DDNS 外网兜底去播内网流。
 *
 * 选路：Intranet.resolve 仍保留给新闻源（富士站 / 静听年华）与测试模式的选路测试。
 */
object LiveSources {

    enum class Kind { AUDIO, VIDEO }

    data class Channel(
        val id: String,
        val name: String,
        val kind: Kind,
        val lanUrl: String,
        val enabled: Boolean
    ) {
        fun typeLabel(): String = if (kind == Kind.AUDIO) "广播流" else "视频流"
        fun kindTag(): String = if (kind == Kind.AUDIO) "audio" else "video"
    }

    const val AUDIO_URL = "http://10.31.3.10:8099/hls/aac_hi.m3u8"
    const val VIDEO_HD_URL = "http://10.31.3.10:28888/live/auto/index.m3u8"
    const val VIDEO_FANTASY_URL = "http://10.31.3.10:28888/live/daobo/index.m3u8?cookieCheck=1"

    /** 出厂频道位。 */
    private fun builtins(): List<Channel> = listOf(
        Channel("live:a:1", "富士广电音乐之声", Kind.AUDIO, AUDIO_URL, true),
        Channel("live:a:2", "暂未接入", Kind.AUDIO, "", false),
        Channel("live:a:3", "暂未接入", Kind.AUDIO, "", false),
        Channel("live:v:1", "富士高清测试频道", Kind.VIDEO, VIDEO_HD_URL, true),
        Channel("live:v:2", "幻享视界 频道", Kind.VIDEO, VIDEO_FANTASY_URL, true),
        Channel("live:v:3", "暂未接入", Kind.VIDEO, "", false)
    )

    /** 测试模式里添加的自定义源。 */
    fun custom(): List<Channel> {
        val raw = Prefs.liveSources()
        if (raw.isBlank() || raw == "[]") return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Channel>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val url = o.optString("url")
                val name = o.optString("name")
                if (name.isBlank() || url.isBlank()) continue
                val kind = if (o.optString("kind") == "audio") Kind.AUDIO else Kind.VIDEO
                out.add(
                    Channel(
                        id = o.optString("id").ifBlank { "live:custom:$i" },
                        name = name,
                        kind = kind,
                        lanUrl = url,
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<Channel>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("kind", it.kindTag())
                    .put("url", it.lanUrl)
                    .put("enabled", it.enabled)
            )
        }
        Prefs.setLiveSources(a.toString())
    }

    fun all(): List<Channel> = builtins() + custom()

    fun audio(): List<Channel> = all().filter { it.kind == Kind.AUDIO }
    fun video(): List<Channel> = all().filter { it.kind == Kind.VIDEO }

    fun byId(id: String): Channel? = all().firstOrNull { it.id == id }

    /** 返回 false = 名称/地址不合法或重复，由调用方弹报错弹窗。 */
    fun add(name: String, kind: Kind, url: String): Boolean {
        val n = name.trim()
        val u = url.trim()
        if (n.isBlank() || u.isBlank()) return false
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        if (all().any { it.lanUrl == u }) return false
        val list = ArrayList(custom())
        list.add(
            Channel(
                id = "live:custom:${System.currentTimeMillis()}:${(0..999).random()}",
                name = n,
                kind = kind,
                lanUrl = u,
                enabled = true
            )
        )
        save(list)
        return true
    }

    /** 只删自定义源，内置频道位不动；返回是否成功删除了一条。 */
    fun removeLast(): Boolean {
        val list = ArrayList(custom())
        if (list.isEmpty()) return false
        list.removeAt(list.size - 1)
        save(list)
        return true
    }

    fun reset() { Prefs.setLiveSources("[]") }

    /** 新闻源 / 测试模式选路测试仍用这个；直播详情播放不再走 DDNS 兜底。 */
    fun resolve(c: Context, ch: Channel): Intranet.Resolved {
        if (!ch.enabled || ch.lanUrl.isBlank()) {
            return Intranet.Resolved("", false, false, "暂未接入")
        }
        return Intranet.resolve(c, ch.lanUrl)
    }
}
