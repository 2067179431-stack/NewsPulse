package com.newspulse.classic

import android.content.Context

/**
 * v3.8.34：离线时产生的本地变更，联网后由 Reconnect 自动补传。
 * 只有一项（账号编号），以后收藏 / 签名 / 头像设置都往这里加。
 */
object PendingSync {

    private const val FILE = "np_pending_sync"
    private const val K_RENAME = "rename_account_no"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun markRename(c: Context, no: String) {
        sp(c).edit().putString(K_RENAME, no.trim()).apply()
    }

    fun takeRename(c: Context): String? {
        val v = sp(c).getString(K_RENAME, "") ?: ""
        return v.ifBlank { null }
    }

    fun clearRename(c: Context) {
        sp(c).edit().remove(K_RENAME).apply()
    }
}
