package com.newspulse.classic

import android.content.Context

/**
 * 直播源（v17）：全部是内网平台播出的 M3U8。
 *
 * 可用 3 个：音频 1（富士广电音乐之声）+ 视频 2（富士高清测试频道 / 幻享视界 频道）。
 * 高清测试频道地址 v21 校正：28888/live/auto，不再复用音频的 aac_hi.m3u8。
 * 另外 3 个位置做「暂未接入」置灰占位，不编造频道名。
 *
 * 选路：连着富士专网 → 原内网地址；不在专网 → 按可编辑端口映射换 DDNS；
 * 没配映射就老实显示「暂无外网入口」。query（cookieCheck=1）原样保留。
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
        fun typeLabel(): String = if (kind == Kind.AUDIO) "音频直播" else "视频直播"
    }

    const val AUDIO_URL = "http://10.31.3.10:8099/hls/aac_hi.m3u8"
    const val VIDEO_HD_URL = "http://10.31.3.10:28888/live/auto/index.m3u8"
    const val VIDEO_FANTASY_URL = "http://10.31.3.10:28888/live/daobo/index.m3u8?cookieCheck=1"

    fun audio(): List<Channel> = listOf(
        Channel("live:a:1", "富士广电音乐之声", Kind.AUDIO, AUDIO_URL, true),
        Channel("live:a:2", "暂未接入", Kind.AUDIO, "", false),
        Channel("live:a:3", "暂未接入", Kind.AUDIO, "", false)
    )

    fun video(): List<Channel> = listOf(
        Channel("live:v:1", "富士高清测试频道", Kind.VIDEO, VIDEO_HD_URL, true),
        Channel("live:v:2", "幻享视界 频道", Kind.VIDEO, VIDEO_FANTASY_URL, true),
        Channel("live:v:3", "暂未接入", Kind.VIDEO, "", false)
    )

    fun all(): List<Channel> = audio() + video()

    fun byId(id: String): Channel? = all().firstOrNull { it.id == id }

    /** 当前该用的播放地址 + 端点说明。 */
    fun resolve(c: Context, ch: Channel): Intranet.Resolved {
        if (!ch.enabled || ch.lanUrl.isBlank()) {
            return Intranet.Resolved("", false, false, "暂未接入")
        }
        return Intranet.resolve(c, ch.lanUrl)
    }
}
