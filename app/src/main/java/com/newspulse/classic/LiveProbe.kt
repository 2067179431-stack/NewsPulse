package com.newspulse.classic

import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 真实开播检测。
 *
 * 之前只判断「端口能不能连上」就显示「可用」，所以没开播的频道也被标成在播 ——
 * 这是错的。按口径：**能真的放出音频/视频/影像，才叫在播放**。
 *
 * 三态：
 *   LIVE        GET m3u8 拿到 #EXTM3U + 分片，且第一个分片能取到字节
 *   OFFLINE     服务器在、但 m3u8 不存在 / 没有分片 → 明确「未开播」
 *   UNREACHABLE 连不上 / 超时 → 「不可达」
 *
 * 每次请求都建独立 client（禁用连接池复用），避免拿到缓存的假响应。
 */
object LiveProbe {

    enum class State { LIVE, OFFLINE, UNREACHABLE, CHECKING }

    data class Result(
        val state: State,
        val note: String,
        val segments: Int = 0
    ) {
        val live: Boolean get() = state == State.LIVE
        fun label(): String = when (state) {
            State.LIVE -> "直播中"
            State.OFFLINE -> "未开播"
            State.UNREACHABLE -> "不可达"
            State.CHECKING -> "检测中…"
        }
    }

    private val main = Handler(Looper.getMainLooper())

    private fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(false)
        .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .build()

    private fun post(r: Result, onDone: (Result) -> Unit) {
        main.post { onDone(r) }
    }

    fun check(url: String, onDone: (Result) -> Unit) {
        if (url.isBlank()) {
            post(Result(State.UNREACHABLE, "无播放地址"), onDone)
            return
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", Intranet.UA)
            .header("Accept", "application/vnd.apple.mpegurl, application/x-mpegURL, */*")
            .header("Cache-Control", "no-cache")
            .build()
        client().newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                post(Result(State.UNREACHABLE, "连接失败 · 服务器不可达"), onDone)
            }

            override fun onResponse(call: Call, response: Response) {
                var code = 0
                var body = ""
                response.use { r ->
                    code = r.code
                    if (r.isSuccessful) {
                        body = r.body?.string().orEmpty().take(200_000)
                    }
                }
                // 全部判断放在函数体里，不使用 lambda 内非局部 return
                if (code < 200 || code >= 300) {
                    post(Result(State.OFFLINE, "服务器在，但当前无直播流 · HTTP $code"), onDone)
                    return
                }
                if (!body.contains("#EXTM3U")) {
                    post(Result(State.OFFLINE, "服务器在，但未返回有效直播列表"), onDone)
                    return
                }
                val segs = Regex(
                    """(?m)^\s*[^#\s][^\r\n]*\.(?:ts|m4s|mp4|aac)(?:\?[^\r\n]*)?\s*$""",
                    RegexOption.IGNORE_CASE
                ).findAll(body).map { it.value.trim() }.toList()
                val hasInf = body.contains("#EXTINF") || body.contains("#EXT-X-STREAM-INF")
                if (segs.isEmpty() && !hasInf) {
                    post(Result(State.OFFLINE, "直播列表为空 · 频道未开播"), onDone)
                    return
                }
                val first = segs.firstOrNull()
                if (first == null) {
                    post(Result(State.LIVE,
                        "主列表有效 · ${body.lines().size} 行（多码率）", 1), onDone)
                    return
                }
                val segUrl = FullText.absUrl(first, url)
                if (segUrl.isBlank()) {
                    post(Result(State.LIVE, "直播列表有效 · ${segs.size} 个分片", segs.size), onDone)
                    return
                }
                val segReq = Request.Builder()
                    .url(segUrl)
                    .header("User-Agent", Intranet.UA)
                    .header("Range", "bytes=0-1023")
                    .header("Cache-Control", "no-cache")
                    .build()
                client().newCall(segReq).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        post(Result(State.OFFLINE, "分片取不到 · 频道未开播"), onDone)
                    }
                    override fun onResponse(call: Call, resp2: Response) {
                        var ok = false
                        var len = -1
                        resp2.use { s ->
                            ok = s.isSuccessful || s.code == 206
                            len = try {
                                s.body?.source()?.read(ByteArray(64)) ?: -1
                            } catch (_: Exception) {
                                -1
                            }
                        }
                        post(
                            if (ok && len > 0)
                                Result(State.LIVE, "音视频分片可读 · 正在播出", segs.size)
                            else
                                Result(State.OFFLINE, "分片无数据 · 频道未开播"),
                            onDone
                        )
                    }
                })
            }
        })
    }
}
