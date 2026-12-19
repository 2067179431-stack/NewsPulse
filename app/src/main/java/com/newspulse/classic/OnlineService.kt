package com.newspulse.classic

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * v3.8.29 在线服务客户端：登录 / 注册 / 检查更新 / 带进度下载，全走这一个入口。
 *
 * 地址只从 Prefs.serverUrl() 取（由 /config 下发或初始化自检写回），没配就退回内网地址。
 * 全程后台线程，回调一律切主线程；不引第三方库、不碰初始化判网顺序。
 * 约定：连不上就是连不上，不拿手机有没有 WiFi/4G 冒充「服务在线」。
 */
object OnlineService {

    private val main = Handler(Looper.getMainLooper())
    private const val TIMEOUT_CONN = 5000
    private const val TIMEOUT_READ = 12000
    private const val FALLBACK_BASE = Prefs.DEFAULT_SERVER_URL

    fun base(ctx: Context): String {
        val s = Prefs.serverUrl().trim().trimEnd('/')
        return if (s.isBlank()) FALLBACK_BASE else s
    }

    data class AuthResult(val ok: Boolean, val token: String, val account: String, val note: String)

    /** v3.8.30 账号编号修改结果：次数由服务器裁决。 */
    data class RenameResult(
        val ok: Boolean, val accountNo: String,
        val dayLeft: Int, val monthLeft: Int, val note: String
    )

    data class UpdateInfo(
        val has: Boolean,
        val kind: String,          // "res" 资源包 / "apk" 安装包
        val ver: String,
        val url: String,
        val size: Long,
        val notes: String,
        /** v3.8.32：由服务面板「配置下发」设置，空串 = 不显示停用提示。 */
        val stopAt: String = "",
        /** v3.8.34：服务端按已装版本判定的结果。 */
        val state: String = "",        // none / apk / res
        val title: String = "",
        val message: String = "",
        val current: String = "",
        val latest: String = "",
        val checking: String = ""
    )

    /** 统一请求。返回 (HTTP 码, 字节)；异常一律 (-1, null)，不往调用方抛。 */
    private fun req(url: String, method: String = "GET", body: String? = null): Pair<Int, ByteArray?> {
        return try {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_CONN
                readTimeout = TIMEOUT_READ
                requestMethod = method
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val bytes = if (code in 200..299) c.inputStream.use { it.readBytes() } else null
            c.disconnect()
            Pair(code, bytes)
        } catch (e: Exception) {
            Pair(-1, null)
        }
    }

    /** 探测在线服务。只认 /health 200，别的一律 false。 */
    fun probe(ctx: Context, onDone: (Boolean) -> Unit) {
        val b = base(ctx)
        Thread {
            val r = req(b + "/health")
            val ok = r.first == 200 && r.second != null
            main.post { onDone(ok) }
        }.start()
    }

    /** 在线登录 / 注册。服务端按 account 建档，本地 UUID 作设备标识，不上传自定义头像图片。 */
    fun auth(ctx: Context, register: Boolean, account: String,
             onDone: (AuthResult) -> Unit) {
        val block = AppState.gateBlocked(if (register) "在线账号注册" else "在线账号登录", 2)
        if (block != null) {
            main.post { onDone(AuthResult(false, "", account, block)) }
            return
        }
        val b = base(ctx)
        val uuid = Prefs.accUuid()
        Thread {
            val path = if (register) "/auth/register" else "/auth/login"
            val j = JSONObject()
            j.put("account", account)
            j.put("uuid", uuid)
            j.put("app", AppVer.CODE)
            if (register) {
                // 4.0.4：本地注册/登录后连上在线服务，一并把本地账号资料上传建档
                j.put("local_account", Prefs.accName())
                j.put("nickname", Prefs.displayNick().ifBlank { Prefs.nickname() }.ifBlank { account })
                j.put("account_no", Prefs.accAccount())
                j.put("signature", Prefs.signature())
                j.put("avatar_preset", Prefs.avatarPreset())
                j.put("password_hash", Prefs.accPassHash())
            }
            val r = req(b + path, "POST", j.toString())
            val bytes = r.second
            val out = if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    AuthResult(o.optBoolean("ok", false), o.optString("token", ""),
                        o.optString("account", account), o.optString("note", ""))
                } catch (e: Exception) {
                    AuthResult(false, "", account, "返回内容无法解析")
                }
            } else {
                AuthResult(false, "", account, "在线服务返回 ${r.first}")
            }
            main.post { onDone(out) }
        }.start()
    }

    /** 修改账号编号：服务端按「一天 1 次、一月 3 次」记账并同步。 */
    fun rename(ctx: Context, accountNo: String, onDone: (RenameResult) -> Unit) {
        val block = AppState.gateBlocked("账号改名", 3)
        if (block != null) {
            main.post { onDone(RenameResult(false, accountNo, 0, 0, block)) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("account_no", accountNo)
            j.put("token", Prefs.onlineToken())
            j.put("uuid", Prefs.accUuid())
            val r = req(b + "/account/rename", "POST", j.toString())
            val bytes = r.second
            val out = if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    RenameResult(o.optBoolean("ok", false),
                        o.optString("account_no", accountNo),
                        o.optInt("day_left", 0), o.optInt("month_left", 0),
                        o.optString("note", ""))
                } catch (e: Exception) {
                    RenameResult(false, accountNo, 0, 0, "返回内容无法解析")
                }
            } else {
                RenameResult(false, accountNo, 0, 0, "在线服务返回 ${r.first}")
            }
            main.post { onDone(out) }
        }.start()
    }

    /** 昵称同步：不上传自定义头像图片，只同步账户资料。 */
    fun syncProfile(ctx: Context, nickname: String, onDone: (Boolean) -> Unit) {
        val block = AppState.gateBlocked("在线资料同步", 2)
        if (block != null) {
            main.post { onDone(false) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("nickname", nickname)
            j.put("token", Prefs.onlineToken())
            j.put("uuid", Prefs.accUuid())
            // 4.0.12：资料一起同步，供新设备继承头像预设 / 签名 / 密码摘要
            j.put("avatar_preset", Prefs.avatarPreset())
            j.put("signature", Prefs.signature())
            j.put("password_hash", Prefs.accPassHash())
            j.put("account_no", Prefs.accAccount())
            val r = req(b + "/account/profile", "POST", j.toString())
            val bytes = r.second
            val ok = if (r.first == 200 && bytes != null) {
                try {
                    JSONObject(String(bytes, Charsets.UTF_8)).optBoolean("ok", false)
                } catch (e: Exception) {
                    false
                }
            } else {
                false
            }
            main.post { onDone(ok) }
        }.start()
    }

    /** 检查更新：服务端决定这回发资源包还是 APK。 */
    fun checkUpdate(ctx: Context, onDone: (UpdateInfo?) -> Unit) {
        if (AppState.gateBlocked("在线检查更新", 3) != null) {
            main.post { onDone(null) }
            return
        }
        val b = base(ctx)
        val app = AppVer.CODE
        val uid = RemoteUpdate.uid(ctx)
        Thread {
            // v3.8.34：带上当前已装版本，服务端据此判断是不是「暂无更新版本」。
        val r = req("$b/update/check?app=$app&uid=$uid&cur=" +
            java.net.URLEncoder.encode(AppVer.NAME, "UTF-8"))
            val bytes = r.second
            val info = if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    UpdateInfo(
                        has = o.optBoolean("has", false),
                        kind = o.optString("kind", "res"),
                        ver = o.optString("ver", ""),
                        url = o.optString("url", ""),
                        size = o.optLong("size", 0L),
                        notes = o.optString("notes", ""),
                        stopAt = o.optString("stop_at", ""),
                        state = o.optString("state", ""),
                        title = o.optString("title", ""),
                        message = o.optString("message", ""),
                        current = o.optString("current", ""),
                        latest = o.optString("latest", ""),
                        checking = o.optString("checking", "")
                    )
                } catch (e: Exception) {
                    null
                }
            } else null
            main.post { onDone(info) }
        }.start()
    }

    /**
     * 带进度下载到 cacheDir。回调 (文件, 结果码)：
     *   ok      正常下完且格式头校验通过
     *   network 连不上 / 中途断开
     *   badfile 大小或文件头不对（未能下载正确文件）
     *   unknown 其它
     */
    fun download(ctx: Context, info: UpdateInfo,
                 onProgress: (Int) -> Unit,
                 onDone: (File?, String) -> Unit) {
        if (AppState.gateBlocked("在线更新下载", 3) != null) {
            main.post { onDone(null, "restricted") }
            return
        }
        val app = ctx.applicationContext
        val url = if (info.url.startsWith("http")) info.url
                  else base(app) + (if (info.url.startsWith("/")) info.url else "/" + info.url)
        val ext = if (info.kind == "apk") ".apk" else ".zip"
        val out = File(app.cacheDir, "online_update" + ext)
        Thread {
            try { if (out.exists()) out.delete() } catch (e: Exception) { }
            val conn: HttpURLConnection? = try {
                (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = TIMEOUT_CONN
                    readTimeout = TIMEOUT_READ
                    requestMethod = "GET"
                }
            } catch (e: Exception) {
                null
            }
            if (conn == null) {
                main.post { onDone(null, "network") }
            } else {
            val c = conn
            var why = "ok"
            var done: File? = null
            try {
                val code = c.responseCode
                if (code != 200) {
                    why = if (code < 0) "network" else "badfile"
                } else {
                    val total = if (info.size > 0) info.size
                                else c.getHeaderFieldLong("Content-Length", 0L)
                    val buf = ByteArray(8192)
                    var read = 0L
                    var lastPct = -1
                    c.inputStream.use { src ->
                        FileOutputStream(out).use { dst ->
                            while (true) {
                                val n = src.read(buf)
                                if (n <= 0) break
                                dst.write(buf, 0, n)
                                read += n
                                val pct = if (total > 0) (read * 100 / total).toInt().coerceIn(0, 99) else -1
                                if (pct >= 0 && pct != lastPct) {
                                    lastPct = pct
                                    main.post { onProgress(pct) }
                                }
                            }
                        }
                    }
                    main.post { onProgress(100) }
                    if (read <= 0L) {
                        why = "badfile"
                    } else if (info.size > 0 && read != info.size) {
                        why = "badfile"
                    } else if (!headOk(out, info.kind)) {
                        why = "badfile"
                    } else {
                        done = out
                    }
                }
            } catch (e: java.net.SocketTimeoutException) {
                why = "network"
            } catch (e: java.io.IOException) {
                why = "network"
            } catch (e: Exception) {
                why = "unknown"
            } finally {
                try { c.disconnect() } catch (e: Exception) { }
            }
            if (done == null) {
                try { if (out.exists()) out.delete() } catch (e: Exception) { }
            }
            val resultWhy = why
            val resultFile = done
            main.post { onDone(resultFile, resultWhy) }
            }
        }.start()
    }

    // ---------- 4.0.12：账号继承（QR 码 / NFC 卡 / 通行密钥） ----------

    data class InheritResult(
        val ok: Boolean,
        val account: String,
        val token: String,
        val uuid: String,
        val nickname: String,
        val accountNo: String,
        val signature: String,
        val avatarPreset: Int,
        val passwordHash: String,
        val passkeyCount: Int,
        val note: String
    )

    private fun parseInherit(o: JSONObject, fallbackAccount: String, note: String): InheritResult {
        val acc = o.optString("account", "").ifBlank { fallbackAccount }
        return InheritResult(
            ok = o.optBoolean("ok", false),
            account = acc,
            token = o.optString("token", ""),
            uuid = o.optString("uuid", ""),
            nickname = o.optString("nickname", ""),
            accountNo = o.optString("account_no", ""),
            signature = o.optString("signature", ""),
            avatarPreset = o.optInt("avatar_preset", 0),
            passwordHash = o.optString("password_hash", ""),
            passkeyCount = o.optInt("passkey_count", 0),
            note = o.optString("note", note)
        )
    }

    /** 旧设备生成一次性继承码（3 分钟有效），二维码与 NFC 写卡共用。 */
    fun createInheritCode(ctx: Context, onDone: (String?, String) -> Unit) {
        val block = AppState.gateBlocked("继承至另一部设备", 3)
        if (block != null) {
            main.post { onDone(null, block) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("token", Prefs.onlineToken())
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            val r = req(b + "/auth/qr/create", "POST", j.toString())
            val bytes = r.second
            if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    val code = o.optString("code", "")
                    val uri = o.optString("uri", "").ifBlank {
                        if (code.isNotBlank()) "newspulse://inherit?code=" + code else ""
                    }
                    if (o.optBoolean("ok", false) && code.isNotBlank()) {
                        main.post { onDone(uri, "一次性继承码已生成，3 分钟内有效") }
                    } else {
                        main.post { onDone(null, o.optString("note", "生成继承码失败")) }
                    }
                } catch (e: Exception) {
                    main.post { onDone(null, "返回内容无法解析") }
                }
            } else {
                main.post { onDone(null, "在线服务返回 ${r.first}") }
            }
        }.start()
    }

    /** 新设备扫到二维码 / 读到 NFC 卡后兑换旧账号，成功后旧账号资料随结果返回。 */
    fun redeemInheritCode(ctx: Context, code: String, onDone: (InheritResult) -> Unit) {
        val block = AppState.gateBlocked("QR 码 / NFC 继承登录", 3)
        if (block != null) {
            main.post { onDone(InheritResult(false, "", "", "", "", "", "", 0, "", 0, block)) }
            return
        }
        val b = base(ctx)
        val rawCode = code.trim()
        Thread {
            val j = JSONObject()
            j.put("code", rawCode)
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            val r = req(b + "/auth/qr/redeem", "POST", j.toString())
            val bytes = r.second
            val out = if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    parseInherit(o, "", "账号已继承")
                } catch (e: Exception) {
                    InheritResult(false, "", "", "", "", "", "", 0, "", 0, "返回内容无法解析")
                }
            } else {
                InheritResult(false, "", "", "", "", "", "", 0, "", 0,
                    "在线服务返回 ${r.first}（二维码或 NFC 卡可能已过期）")
            }
            main.post { onDone(out) }
        }.start()
    }

    private fun innerOptions(o: JSONObject?): Pair<JSONObject?, String> {
        if (o == null) return Pair(null, "返回内容无法解析")
        if (!o.optBoolean("ok", false)) return Pair(null, o.optString("note", "在线服务拒绝请求"))
        return Pair(o.optJSONObject("options"), o.optString("note", ""))
    }

    /** 通行密钥注册 option（需已登录在线账号）。 */
    fun passkeyRegisterOptions(ctx: Context, onDone: (org.json.JSONObject?, String) -> Unit) {
        val block = AppState.gateBlocked("通行密钥绑定", 3)
        if (block != null) {
            main.post { onDone(null, block) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("token", Prefs.onlineToken())
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            val r = req(b + "/auth/passkey/register/options", "POST", j.toString())
            val o = if (r.first == 200 && r.second != null) try {
                JSONObject(String(r.second!!, Charsets.UTF_8))
            } catch (e: Exception) { null } else null
            val (opt, note) = innerOptions(o)
            main.post { onDone(opt, note.ifBlank { if (r.first != 200) "在线服务返回 ${r.first}" else "" }) }
        }.start()
    }

    /** 提交通行密钥创建结果（registrationResponseJson）。 */
    fun passkeyRegister(ctx: Context, responseJson: String, onDone: (Boolean, String) -> Unit) {
        val block = AppState.gateBlocked("通行密钥绑定", 3)
        if (block != null) {
            main.post { onDone(false, block) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("token", Prefs.onlineToken())
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            try { j.put("credential", JSONObject(responseJson)) }
            catch (e: Exception) { j.put("credential", responseJson) }
            val r = req(b + "/auth/passkey/register", "POST", j.toString())
            val bytes = r.second
            val out = if (r.first == 200 && bytes != null) try {
                val o = JSONObject(String(bytes, Charsets.UTF_8))
                Pair(o.optBoolean("ok", false), o.optString("note", ""))
            } catch (e: Exception) { Pair(false, "返回内容无法解析") }
            else Pair(false, "在线服务返回 ${r.first}")
            main.post { onDone(out.first, out.second) }
        }.start()
    }

    /** 通行密钥登录 option（无需先知道账号，走可发现凭据）。 */
    fun passkeyLoginOptions(ctx: Context, onDone: (org.json.JSONObject?, String) -> Unit) {
        val block = AppState.gateBlocked("通行密钥登录", 3)
        if (block != null) {
            main.post { onDone(null, block) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            val r = req(b + "/auth/passkey/login/options", "POST", j.toString())
            val o = if (r.first == 200 && r.second != null) try {
                JSONObject(String(r.second!!, Charsets.UTF_8))
            } catch (e: Exception) { null } else null
            val (opt, note) = innerOptions(o)
            main.post { onDone(opt, note.ifBlank { if (r.first != 200) "在线服务返回 ${r.first}" else "" }) }
        }.start()
    }

    /** 提交通行密钥断言（authenticationResponseJson），服务端验签后返回账号资料。 */
    fun passkeyLogin(ctx: Context, responseJson: String, onDone: (InheritResult) -> Unit) {
        val block = AppState.gateBlocked("通行密钥登录", 3)
        if (block != null) {
            main.post { onDone(InheritResult(false, "", "", "", "", "", "", 0, "", 0, block)) }
            return
        }
        val b = base(ctx)
        Thread {
            val j = JSONObject()
            j.put("uuid", Prefs.accUuid())
            j.put("app", AppVer.CODE)
            try { j.put("credential", JSONObject(responseJson)) }
            catch (e: Exception) { j.put("credential", responseJson) }
            val r = req(b + "/auth/passkey/login", "POST", j.toString())
            val bytes = r.second
            val out = if (r.first == 200 && bytes != null) {
                try {
                    val o = JSONObject(String(bytes, Charsets.UTF_8))
                    parseInherit(o, "", if (o.optBoolean("ok", false)) "通行密钥登录成功" else "")
                } catch (e: Exception) {
                    InheritResult(false, "", "", "", "", "", "", 0, "", 0, "返回内容无法解析")
                }
            } else {
                InheritResult(false, "", "", "", "", "", "", 0, "", 0,
                    if (r.first == 401) "通行密钥验证失败或未绑定"
                    else "在线服务返回 ${r.first}")
            }
            main.post { onDone(out) }
        }.start()
    }

    /** 文件头校验：zip 是 PK，apk 也是 zip 容器，同样认 PK。 */
    private fun headOk(f: File, kind: String): Boolean {
        return try {
            val b = ByteArray(4)
            val n = java.io.FileInputStream(f).use { it.read(b) }
            n >= 2 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()
        } catch (e: Exception) {
            false
        }
    }
}
