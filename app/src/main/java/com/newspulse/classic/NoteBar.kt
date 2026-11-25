package com.newspulse.classic

import android.app.Activity
import android.view.View
import android.view.ViewGroup

/**
 * v3.8.13：页面顶部那条浮层轻提示 **全部停用**。
 *
 * 之前是深/黑圆角条浮在页面顶部，用户已经说过「以前没有，怎么又恢复了」；
 * 上一版只删了设置开关那一处，收藏、复制、资源包结果等仍在弹。
 * 现在一个都不弹：只保留读屏播报（视障用户不静默落空），视觉上彻底清零。
 * 有确认键的 ChoiceCard / MoreSheet 不受这里影响。
 */
object NoteBar {

    private const val TAG = "np_inline_note"

    fun show(a: Activity, msg: String) {
        if (msg.isBlank() || a.isFinishing || a.isDestroyed) return
        try { A11y.announce(null, msg) } catch (_: Exception) { }
        // 清掉旧版本可能已经挂在页面上的浮条，避免残留
        try {
            val host = a.findViewById<ViewGroup>(android.R.id.content) ?: return
            val old = host.findViewWithTag<View>(TAG) ?: return
            old.visibility = View.GONE
            (old.parent as? ViewGroup)?.removeView(old)
        } catch (_: Exception) { }
    }
}
