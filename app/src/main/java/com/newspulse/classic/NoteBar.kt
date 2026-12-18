package com.newspulse.classic

import android.app.Activity
import android.view.Gravity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 4.0.8：页面内轻提示改成自己的白色胶囊，不再用系统 Toast（黑底）。
 *
 * 之前这里只播报、不显示，点了「播放」没有任何反馈，看起来像按钮没接上。
 * 现在：白色圆角卡片 + 深色字，底部浮起，2.6 秒自动淡出，点一下可立即关掉。
 */
object NoteBar {

    private const val TAG = "np_note_pill"
    private val main = Handler(Looper.getMainLooper())
    private var current: Runnable? = null

    fun show(a: Activity, msg: String) {
        if (msg.isBlank() || a.isFinishing || a.isDestroyed) return
        try { A11y.announce(null, msg) } catch (_: Exception) { }
        val host = try { a.findViewById<ViewGroup>(android.R.id.content) } catch (_: Exception) { null } ?: return
        // 同一页只留一条，新的顶掉旧的
        try {
            current?.let { main.removeCallbacks(it) }
            current = null
            host.findViewWithTag<View>(TAG)?.let { old ->
                (old.parent as? ViewGroup)?.removeView(old)
            }
        } catch (_: Exception) { }

        val tv = TextView(a).apply {
            tag = TAG
            text = msg
            setTextColor(0xFF111827.toInt())
            textSize = 13.5f
            gravity = Gravity.CENTER
            maxLines = 3
            setPadding(Ui.dp(a, 18), Ui.dp(a, 11), Ui.dp(a, 18), Ui.dp(a, 11))
            background = Ui.shape(a, 0xFFFDFDFD.toInt(), 0x1F2937, 24, 1)
            elevation = Ui.dp(a, 10).toFloat()
            alpha = 0f
            translationY = Ui.dp(a, 14).toFloat()
            isClickable = true
            contentDescription = msg
        }
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = Ui.dp(a, 96)
            marginStart = Ui.dp(a, 24)
            marginEnd = Ui.dp(a, 24)
        }
        host.addView(tv, lp)
        tv.animate().alpha(1f).translationY(0f).setDuration(170L).start()

        val dismiss = Runnable {
            if (tv.parent == null) return@Runnable
            tv.animate().alpha(0f).translationY(Ui.dp(a, 10).toFloat()).setDuration(190L)
                .withEndAction { (tv.parent as? ViewGroup)?.removeView(tv) }
                .start()
        }
        tv.setOnClickListener {
            main.removeCallbacks(dismiss)
            dismiss.run()
        }
        current = dismiss
        main.postDelayed(dismiss, 2600L)
    }
}
