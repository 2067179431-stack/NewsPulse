package com.newspulse.classic

import android.content.Context

/**
 * 本地账号「下一次连上服务器时自动上传为在线账号」的待办标记。
 * 只存账号名，不存密码 / 令牌。连上后由 UpdateFlow 取走并调 /auth/register
 * 建档（服务端按账号幂等），取走即清，不会反复传。
 */
object PendingUpload {
    private const val P = "np_pending_upload"
    fun mark(ctx: Context, name: String) {
        if (name.isBlank()) return
        ctx.getSharedPreferences(P, 0).edit()
            .putString("name", name.trim()).putBoolean("dirty", true).apply()
    }
    fun take(ctx: Context): String? {
        val sp = ctx.getSharedPreferences(P, 0)
        if (!sp.getBoolean("dirty", false)) return null
        val n = sp.getString("name", "") ?: ""
        sp.edit().clear().apply()
        return n.takeIf { it.isNotBlank() }
    }
}
