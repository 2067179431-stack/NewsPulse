package com.newspulse.classic

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * 《拾闻 APP 制作规范 V1.11》6.5：ShiwenAccessibilityService。
 *
 * 唯一职责：捕获系统 TalkBack 输出/焦点文本，同步下发盲文点显器。
 *  - 不擅自修改页面内容、不拦截辅助服务（1.2 / 6.5）；
 *  - 只在视障读屏版（Route.Blind）转发；盲聋模式下服务不转发（语音链路全冻结）；
 *  - 服务权限不能弹窗申请，由 Braille.openAccessibilitySettings 引导用户手动开启（8.4）；
 *  - canRetrieveWindowContent=false，不读窗口内容，权限最小化（8.6）。
 */
class ShiwenAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (A11y.mode != A11y.Mode.BLIND) return
        val parts = ArrayList<String>()
        when (e.eventType) {
            AccessibilityEvent.TYPE_ANNOUNCEMENT,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                try {
                    e.text?.forEach { cs ->
                        val s = cs?.toString().orEmpty().trim()
                        if (s.isNotBlank() && !parts.contains(s)) parts.add(s)
                    }
                } catch (_: Exception) { }
                if (parts.isEmpty()) {
                    try {
                        val cd = e.contentDescription?.toString().orEmpty().trim()
                        if (cd.isNotBlank()) parts.add(cd)
                    } catch (_: Exception) { }
                }
            }
            else -> return
        }
        if (parts.isEmpty()) return
        try {
            Braille.send(parts.joinToString("。"))
        } catch (_: Exception) { }
    }

    override fun onInterrupt() { }
}
