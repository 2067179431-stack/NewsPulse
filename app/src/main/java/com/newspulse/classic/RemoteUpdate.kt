package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * v3.8.26 远端更新编排器：把「拉配置 → 拉页面包 → 校验安装 → 取页面树」串成一条
 * 可真机自测的完整链路。全程后台线程，主线程只收进度与结果。
 *
 * 引导地址需要先填一次（关于页 → 远端更新自检）；之后 server_url 由 /config 下发，
 * 写回 Prefs，服务灯与 /health 探测即改用新地址。
 */
object RemoteUpdate {

    const val DEFAULT_BASE = "https://nas.example.com:18080"
    private const val PACK = "pages_download.zip"
    private const val UID_KEY = "remote_uid"
    private const val TIMEOUT_CONN = 5000
    private const val TIMEOUT_READ = 8000

    private val main = Handler(Looper.getMainLooper())

    /** 稳定 uid：灰度分桶用，同一台设备不来回横跳。 */
    fun uid(ctx: Context): String {
        var u = Prefs.raw(UID_KEY)
        if (u.isBlank()) {
            u = java.util.UUID.randomUUID().toString()
            Prefs.putRaw(UID_KEY, u)
        }
        return u
    }

    data class Report(
        val lines: List<String>,
        val ok: Boolean,
        val cfg: RemoteConfig.Cfg?,
        val manifest: PackLoader.Manifest?,
        val pageTree: JSONObject?,
        val pageTitle: String
    )

    fun base(ctx: Context): String = Prefs.serverUrl().ifBlank { DEFAULT_BASE }

    /** 单次 GET。非 200 / 异常返回 null，不抛到调用方。 */
    private fun get(url: String, token: String = ""): ByteArray? = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_CONN
            readTimeout = TIMEOUT_READ
            requestMethod = "GET"
            if (token.isNotBlank()) setRequestProperty("X-Admin-Token", token)
        }
        val code = c.responseCode
        val body = if (code == 200) c.inputStream.use { it.readBytes() } else null
        c.disconnect()
        body
    } catch (e: Exception) { null }

    /** 完整链路。onStep / onDone 均在主线程回调。 */
    fun run(ctx: Context, baseUrl: String, hmacKey: String,
            onStep: (String) -> Unit, onDone: (Report) -> Unit) {
        val app = ctx.applicationContext
        val lines = ArrayList<String>()
        fun step(t: String) { lines.add(t); main.post { onStep(t) } }
        Thread {
            val deviceUid = uid(app)
            val base = baseUrl.trim().trimEnd('/')
            step("① 引导地址：$base")

            // 配置：用 val 表达式收口，避免可空 var 的智能转换问题
            val cfgBody = get("$base/config?app=${AppVer.CODE}&uid=$deviceUid")
            val cfg: RemoteConfig.Cfg? = if (cfgBody == null) {
                step("② /config 未通；改用本地快照")
                RemoteConfig.snapshot(app)
            } else {
                try {
                    val parsed = RemoteConfig.parse(String(cfgBody, Charsets.UTF_8))
                    if (parsed.minApp > AppVer.CODE) {
                        step("② 配置 min_app=${parsed.minApp} 高于本 APK，忽略")
                        null
                    } else {
                        step("② /config 成功：ver=${parsed.ver}，灰度 ${parsed.grayPercent}%，min_app=${parsed.minApp}")
                        if (parsed.serverUrl.isNotBlank()) {
                            Prefs.setServerUrl(parsed.serverUrl)
                            step("   下发服务器地址已写回：${parsed.serverUrl}")
                        }
                        File(app.filesDir, "remote_config.json")
                            .writeText(String(cfgBody, Charsets.UTF_8))
                        parsed
                    }
                } catch (e: Exception) {
                    step("② 配置解析失败：${e.javaClass.simpleName}")
                    null
                }
            }

            // 页面包：全程 if/else，不用 return@标签（SAM 构造 lambda 的隐式标签不稳定）
            val zipBytes = get("$base/pages/pages.zip?uid=$deviceUid")
            if (zipBytes == null) {
                step("③ /pages/pages.zip 未通（服务端可能还没发布版本）")
                val r = Report(lines, false, cfg, null, null, "")
                main.post { onDone(r) }
            } else {
                val zip = File(app.cacheDir, PACK)
                zip.writeBytes(zipBytes)
                step("③ 页面包 ${zipBytes.size} B 已下载")

                when (val res = PackLoader.install(app, zip, hmacKey)) {
                    is PackLoader.Result.Fail -> {
                        step("④ 校验/安装失败：${res.why}")
                        val r = Report(lines, false, cfg, null, null, "")
                        main.post { onDone(r) }
                    }
                    is PackLoader.Result.Ok -> {
                        step("④ 校验通过：ver=${res.m.ver}，SHA-256 + HMAC 均通过，已切为 current")
                        var tree: JSONObject? = null
                        var title = ""
                        try {
                            val mf = File(res.dir, "manifest.json")
                            val j = JSONObject(mf.readText())
                            val pages = j.optJSONArray("pages")
                            if (pages != null && pages.length() > 0) {
                                val p = pages.optJSONObject(0)
                                if (p != null) {
                                    title = p.optString("title", "未命名页")
                                    val f = File(res.dir, p.optString("file", ""))
                                    if (f.exists()) tree = JSONObject(f.readText())
                                }
                            }
                        } catch (e: Exception) {
                            step("   页面树读取失败：${e.javaClass.simpleName}")
                        }
                        if (tree != null) step("⑤ 取到页面「$title」，可在下方预览")
                        else step("⑤ 未取到可渲染页面树")
                        val r = Report(lines, tree != null, cfg, res.m, tree, title)
                        main.post { onDone(r) }
                    }
                }
            }
        }.start()
    }

    /** 草稿预览：拉 /admin/preview，只在内存渲染，不写正式目录。 */
    fun draft(ctx: Context, baseUrl: String, token: String,
              onDone: (JSONObject?) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val b = get(baseUrl.trim().trimEnd('/') + "/admin/preview", token)
            val j = try { if (b == null) null else JSONObject(String(b, Charsets.UTF_8)) }
                    catch (e: Exception) { null }
            main.post { onDone(j) }
        }.start()
    }

    /** 回滚到上一版；清包用于重测首装流程。 */
    fun rollback(ctx: Context): Boolean = PackLoader.rollback(ctx.applicationContext)

    fun clear(ctx: Context) {
        val d = ctx.applicationContext.filesDir
        listOf("pages_current", "pages_backup", "pages_tmp", "history").forEach {
            File(d, it).deleteRecursively()
        }
        File(d, "remote_config.json").delete()
    }
}
