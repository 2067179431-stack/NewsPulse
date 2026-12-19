package com.newspulse.classic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * 本地账号体系：不存明文密码；连上服务器后可上传为在线账号。
 * 登录标识支持「账号 / 用户名 / UUID」三种；注册后 UUID 延迟发行（演示流程）。
 * 头像：4 套默认动漫款 + 从系统文件选择器上传，随时一键更换，只存内部 filesDir。
 * 4.0.11：墙纸功能已移除。
 */
object Account {

    const val PRESET_COUNT = 4

    fun isLoggedIn(): Boolean = Prefs.isLoggedIn()
    /** v3.8.29：是否已登录在线服务。在线时「本地账号」相关行不显示。 */
    fun isOnline(): Boolean = Prefs.onlineLoggedIn()
    /**
     * v3.8.30 双源读取：本地账号与在线账号都能读到，但退出登录后一律回默认。
     * 未登录 → Guest；在线登录 → 在线账号名；本地登录 → 本地账号名。
     * 旧实现只看 accName，退出后 acc_name 没清，就一直显示上一个人的名字。
     */
    fun displayName(): String = when {
        !isLoggedIn() -> "Guest"
        // 4.0.16：注册后上传在线服务，显示名始终回到真实账号/昵称；
        // display_nick 的旧占位值 cleanName 已清理，绝不再把 "user" 当账号名。
        Prefs.displayNick().isNotBlank() -> Prefs.displayNick()
        isOnline() && Prefs.onlineAccount().isNotBlank() ->
            Prefs.onlineAccount().ifBlank { localDisplayName() }
        else -> localDisplayName()
    }
    /** 本地那一路：优先显示昵称，再退回登录用户名，再退回老数据。 */
    private fun localDisplayName(): String =
        Prefs.displayNick().ifBlank {
            Prefs.accName().ifBlank { Prefs.nickname().ifBlank { "Guest" } }
        }
    /** 本地账号名（登录标识），账户信息页「本地账号」这一行读它。 */
    fun localName(): String = Prefs.accName().ifBlank { Prefs.nickname() }
    /** 在线账号名（未登录在线服务时为空），账户信息页单独展示这一路。 */
    fun onlineName(): String = if (isOnline()) Prefs.onlineAccount() else ""
    /** 登录态文案统一，不再出现「已登录本地账号」。 */
    fun statusText(): String = if (isLoggedIn()) "已登录" else "未登录"
    fun uuid(): String = Prefs.accUuid()
    /** 昵称、账号编号可改；UUID 只读，只能复制，由 UI 层调用。 */
    fun setNickname(v: String) {
        val t = v.trim()
        if (t.isEmpty()) return
        // 只写显示昵称，不动 acc_name —— 账号 / 用户名 / UUID 仍可用原值登录。
        Prefs.setDisplayNick(t)
    }
    fun setAccountNo(v: String) { Prefs.setAccAccount(v.trim()) }

    fun hash(pw: String): String = try {
        MessageDigest.getInstance("SHA-256").digest(pw.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    } catch (_: Exception) { pw }

    /** 4.0.12：常规账号密码 4~16 位；QR / NFC 继承后的快捷登录密码固定 4~6 位数字。 */
    const val PASS_MIN = 4
    const val PASS_MAX = 16
    const val PIN_MIN = 4
    const val PIN_MAX = 6

    fun passwordValid(pw: String): Boolean = pw.length in PASS_MIN..PASS_MAX
    fun pinValid(pin: String): Boolean = pin.length in PIN_MIN..PIN_MAX && pin.all { it.isDigit() }

    /** 注册：写入用户名、账号编号与密码摘要；UUID 暂空，等发行流程补上。 */
    fun register(username: String, password: String): Boolean {
        val name = username.trim()
        if (name.isEmpty() || !passwordValid(password)) return false
        val acc = "NP" + (100000 + (name.hashCode() and 0x7FFFFFFF) % 900000).toString()
        Prefs.setAccName(name)
        Prefs.setAccAccount(acc)
        Prefs.setAccPassHash(hash(password))
        Prefs.setAccUuid("")
        Prefs.setAccPinHash("")
        Prefs.setPasskeyBound(false)
        Prefs.setLoggedIn(true)   // 注册完即为已登录，不然下一步登录态还是关的
        return true
    }

    /** 登录：账号 / 用户名 / UUID 三选一 + 密码摘要比对。 */
    fun login(identity: String, password: String): Boolean {
        val id = identity.trim()
        if (id.isEmpty() || !passwordValid(password)) return false
        val match = id == Prefs.accName() || id == Prefs.accAccount() ||
            (Prefs.accUuid().isNotBlank() && id.equals(Prefs.accUuid(), ignoreCase = true))
        return match && Prefs.accPassHash() == hash(password)
    }

    // ---------- 4.0.12：4~6 位数字登录密码（QR / NFC 继承后设置） ----------

    fun hasPin(): Boolean = Prefs.accPinHash().isNotBlank()

    /** 设置 / 修改 4~6 位数字登录密码；传空串表示清除。 */
    fun setPin(pin: String): Boolean {
        if (pin.isBlank()) { Prefs.setAccPinHash(""); return true }
        if (!pinValid(pin)) return false
        Prefs.setAccPinHash(hash(pin))
        return true
    }

    /** 校验 4~6 位数字登录密码，只对已有本地账号生效。 */
    fun loginWithPin(pin: String): Boolean {
        if (!hasPin() || !pinValid(pin) || Prefs.accName().isBlank()) return false
        return Prefs.accPinHash() == hash(pin)
    }

    /** UUID 发行：标准随机 UUID。 */
    fun issueUuid(): String {
        val u = UUID.randomUUID().toString()
        Prefs.setAccUuid(u)
        return u
    }

    /** 退出登录：两套登录态一起清，避免重启后又自判为已登录。 */
    fun logout() {
        // v3.8.30：一次清干净会话显示态，页面立刻回 Guest / 未登录，
        // 但 acc_* 注册资料保留，可用原账号密码再登。
        Prefs.logout()
    }

    /** 注销：连本地账号资料一起清掉，之后必须重新注册。 */
    fun erase() { Prefs.eraseAccount() }

    // ---------- 默认头像 ----------

    /** 4 款动漫默认头像（男 2 / 女 2），工程内置 PNG。 */
    fun avatarRes(idx: Int): Int = when (((idx % PRESET_COUNT) + PRESET_COUNT) % PRESET_COUNT) {
        0 -> R.drawable.avatar_preset_1
        1 -> R.drawable.avatar_preset_2
        2 -> R.drawable.avatar_preset_3
        else -> R.drawable.avatar_preset_4
    }

    // ---------- 自定义头像 ----------

    private fun avatarFile(c: Context): File = File(c.filesDir, "avatar.png")

    fun customAvatar(): Bitmap? {
        val p = Prefs.avatarPath()
        if (p.isBlank()) return null
        val f = File(p)
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null }
    }

    /** 从系统文件选择器拿到的 Uri 复制进内部存储，等比压缩，避免大图 OOM。 */
    fun saveAvatarFromUri(c: Context, uri: Uri): Boolean {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
            var sample = 1
            val maxSide = maxOf(opts.outWidth, opts.outHeight)
            while (maxSide / sample > 900) sample *= 2
            val opts2 = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = c.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts2)
            } ?: return false
            val dest = avatarFile(c)
            FileOutputStream(dest).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            bmp.recycle()
            Prefs.setAvatarPath(dest.absolutePath)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearCustomAvatar(c: Context) {
        try { avatarFile(c).delete() } catch (_: Exception) {}
        Prefs.setAvatarPath("")
    }

    /** v3.8.31：全部页面统一读 SessionText，不再各写一套来源后缀。 */
    fun description(): String = when {
        !isLoggedIn() -> "未登录 · 可登录或注册账号"
        else -> SessionText.LOGGED
    }
}
