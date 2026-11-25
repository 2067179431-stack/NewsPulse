package com.newspulse.classic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * 本地账号体系：不存明文密码；连上服务器后可上传为在线账号。
 * 登录标识支持「账号 / 用户名 / UUID」三种；注册后 UUID 延迟发行（演示流程）。
 * 头像与墙纸：4 套默认款 + 从系统文件选择器上传，随时一键更换，只存内部 filesDir。
 */
object Account {

    const val PRESET_COUNT = 4

    private val presetPairs = arrayOf(
        intArrayOf(0xFF3730A3.toInt(), 0xFF8B5CF6.toInt()),
        intArrayOf(0xFF0F766E.toInt(), 0xFF22D3EE.toInt()),
        intArrayOf(0xFFB45309.toInt(), 0xFFF5B544.toInt()),
        intArrayOf(0xFF334155.toInt(), 0xFF64748B.toInt())
    )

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
        // v3.8.34：昵称是独立显示字段，在线登录也优先显示它，
        // 在线账号名单独一行展示，不再把用户刚改的昵称盖掉。
        Prefs.displayNick().isNotBlank() -> Prefs.displayNick()
        isOnline() -> Prefs.onlineAccount().ifBlank { localDisplayName() }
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

    /** 注册：写入用户名、账号编号与密码摘要；UUID 暂空，等发行流程补上。 */
    fun register(username: String, password: String): Boolean {
        val name = username.trim()
        if (name.isEmpty() || password.isEmpty()) return false
        val acc = "NP" + (100000 + (name.hashCode() and 0x7FFFFFFF) % 900000).toString()
        Prefs.setAccName(name)
        Prefs.setAccAccount(acc)
        Prefs.setAccPassHash(hash(password))
        Prefs.setAccUuid("")
        Prefs.setLoggedIn(true)   // 注册完即为已登录，不然下一步登录态还是关的
        return true
    }

    /** 登录：账号 / 用户名 / UUID 三选一 + 密码摘要比对。 */
    fun login(identity: String, password: String): Boolean {
        val id = identity.trim()
        if (id.isEmpty() || password.isEmpty()) return false
        val match = id == Prefs.accName() || id == Prefs.accAccount() ||
            (Prefs.accUuid().isNotBlank() && id.equals(Prefs.accUuid(), ignoreCase = true))
        return match && Prefs.accPassHash() == hash(password)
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

    // ---------- 默认款 ----------

    fun presetDrawable(idx: Int, round: Boolean): GradientDrawable {
        val p = presetPairs[((idx % PRESET_COUNT) + PRESET_COUNT) % PRESET_COUNT]
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, p).apply {
            if (round) {
                setShape(GradientDrawable.OVAL)
            } else {
                cornerRadius = 18f
            }
        }
    }

    /** 4 款动漫默认头像（男 2 / 女 2），工程内置 PNG；越界回退到渐变款。 */
    fun avatarRes(idx: Int): Int = when (((idx % PRESET_COUNT) + PRESET_COUNT) % PRESET_COUNT) {
        0 -> R.drawable.avatar_preset_1
        1 -> R.drawable.avatar_preset_2
        2 -> R.drawable.avatar_preset_3
        else -> R.drawable.avatar_preset_4
    }

    fun avatarDrawable(idx: Int): GradientDrawable = presetDrawable(idx, true)
    fun wallpaperDrawable(idx: Int): GradientDrawable = presetDrawable(idx, false)

    // ---------- 自定义图片 ----------

    private fun file(c: Context, which: String): File =
        File(c.filesDir, if (which == "avatar") "avatar.png" else "wallpaper.png")

    private fun pathFor(which: String): String =
        if (which == "avatar") Prefs.avatarPath() else Prefs.wallpaperPath()

    private fun setPath(which: String, p: String) {
        if (which == "avatar") Prefs.setAvatarPath(p) else Prefs.setWallpaperPath(p)
    }

    fun customBitmap(which: String): Bitmap? {
        val p = pathFor(which)
        if (p.isBlank()) return null
        val f = File(p)
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null }
    }

    /** 从系统文件选择器拿到的 Uri 复制进内部存储，等比压缩，避免大图 OOM。 */
    fun saveFromUri(c: Context, uri: Uri, which: String): Boolean {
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
            val dest = file(c, which)
            FileOutputStream(dest).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            bmp.recycle()
            setPath(which, dest.absolutePath)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearCustom(c: Context, which: String) {
        try { file(c, which).delete() } catch (_: Exception) {}
        setPath(which, "")
    }

    /** v3.8.31：全部页面统一读 SessionText，不再各写一套来源后缀。 */
    fun description(): String = when {
        !isLoggedIn() -> "未登录 · 可登录或注册账号"
        else -> SessionText.LOGGED
    }
}
