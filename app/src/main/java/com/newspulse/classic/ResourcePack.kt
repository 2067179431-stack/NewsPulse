package com.newspulse.classic

import android.app.Activity
import android.content.Intent

/**
 * 兼容入口：v3.2 的「本地更新」薄壳，v3.3 起全部转发给 ResPack 真实现。
 * 保留类名是为了不改动 AboutActivity / TestModeActivity 里已有的调用点。
 */
object ResourcePack {

    const val REQ_PICK = ResPack.REQ_PICK

    fun pick(a: Activity) = ResPack.pick(a)

    fun onResult(a: Activity, req: Int, result: Int, data: Intent?): Boolean =
        ResPack.onResult(a, req, result, data)
}
