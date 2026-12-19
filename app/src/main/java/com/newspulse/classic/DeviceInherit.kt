package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.net.Uri
import java.util.UUID

/**
 * 4.0.12：把旧设备账号继承到新设备（QR 码 / NFC 读卡 / 通行密钥共用）。
 * 线上校验由在线服务完成，客户端只负责把返回的账号资料写入本地并提示设置 4~6 位数字登录密码。
 */
object DeviceInherit {

    /** 从二维码文本或 NFC 卡内容里提取继承码；兼容 URI 与纯码。 */
    fun extractCode(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        try {
            if (t.startsWith("newspulse://", ignoreCase = true)) {
                val c = Uri.parse(t).getQueryParameter("code")
                if (!c.isNullOrBlank()) return c.trim()
            }
            if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
                val c = Uri.parse(t).getQueryParameter("code")
                if (!c.isNullOrBlank()) return c.trim()
            }
        } catch (_: Exception) { }
        val m = Regex("""[?&]code=([A-Za-z0-9_\-]+)""").find(t)
        if (m != null) return m.groupValues[1]
        if (Regex("""[A-Za-z0-9_\-]{16,}""").matches(t)) return t
        return null
    }

    /** 把在线服务返回的旧账号资料写入本机；新设备默认清空旧 PIN，要求重新设置 4~6 位登录密码。 */
    fun applyProfile(c: Context, r: OnlineService.InheritResult): Boolean {
        if (!r.ok || r.account.isBlank()) return false
        val acc = r.account.trim()
        Prefs.setAccName(acc)
        Prefs.setAccAccount(r.accountNo.ifBlank {
            "NP" + (100000 + (acc.hashCode() and 0x7FFFFFFF) % 900000).toString()
        })
        Prefs.setAccPassHash(r.passwordHash.ifBlank { Account.hash(UUID.randomUUID().toString()) })
        Prefs.setAccUuid(r.uuid.ifBlank { UUID.randomUUID().toString() })
        val nick = r.nickname.ifBlank { acc }
        Prefs.setNick(nick)
        Prefs.setDisplayNick(nick)
        if (r.signature.isNotBlank()) Prefs.setSign(r.signature) else Prefs.setSign(Prefs.DEFAULT_SIGN)
        Prefs.setAvatarPath("")
        Prefs.setAvatarPreset(r.avatarPreset)
        Prefs.setAccPinHash("")
        Prefs.setLoggedIn(true)
        Prefs.setPasskeyBound(r.passkeyCount > 0)
        if (r.token.isNotBlank()) {
            Prefs.setOnlineLoggedIn(true)
            Prefs.setOnlineToken(r.token)
            Prefs.setOnlineAccount(acc)
        }
        // 继承完成时若之前有未上传的本地待办，清理掉避免把旧设备资料覆盖到新账号
        try { PendingUpload.take(c) } catch (_: Exception) { }
        return true
    }

    /** 继承登录成功后提示设置 4~6 位数字登录密码（可留空跳过）。 */
    fun promptSetPin(a: Activity, errorLine: String = "", onDone: () -> Unit) {
        val lines = ArrayList<String>()
        lines.add("账号已继承到本机，可在「账户信息」中使用旧账号资料。")
        lines.add("可设置 4~6 位数字登录密码，用于本机快捷登录；留空表示暂不设置。")
        if (errorLine.isNotBlank()) lines.add(errorLine)
        Sheet.show(
            a, "设置登录密码", lines,
            input = true, inputHint = "4~6 位数字", mask = true, number = true,
            actions = listOf(
                "保存并进入" to { text ->
                    val pin = text.trim()
                    if (pin.isNotEmpty() && !Account.pinValid(pin)) {
                        promptSetPin(a, "登录密码只支持 4~6 位数字，请重新输入。", onDone)
                    } else {
                        Account.setPin(pin)
                        Dialogs.toast(a, if (pin.isBlank()) "未设置登录密码" else "已设置 4~6 位登录密码")
                        onDone()
                    }
                },
                "跳过" to { onDone() }
            )
        )
    }
}
