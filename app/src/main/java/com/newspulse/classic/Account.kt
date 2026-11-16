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
 * 本地测试账号体系：不连服务器、不存明文密码、不存任何远端凭证。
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
    fun displayName(): String = Prefs.accName().ifBlank { "Guest" }
    fun uuid(): String = Prefs.accUuid()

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

    /** 退出登录只切状态，账号资料留着，随时能再登录。 */
    fun logout() { Prefs.setLoggedIn(false) }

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

    fun description(): String = when {
        !isLoggedIn() -> "未登录 · 可登录或注册本地测试账号"
        uuid().isBlank() -> "已登录 · UUID 发行中"
        else -> "已登录 · 本地测试账号"
    }
}
