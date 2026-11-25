package com.newspulse.classic

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * v3.8.33 登录动画。
 *
 * 以前注册完弹的是「UUID 正在发行中 → 已发行完成」，没有动画、也没有登录态；
 * 现在不再发行 UUID，改成一张蓝色进行卡：
 *   正在连接至伺服器...  →  正在登录至在线服务  →  登录完成  →  渐出
 * 下面是一条循环加载条，全过程中不重弹第二张卡片（一次淡入、一次渐出）。
 *
 * 只用原生 View，不依赖项目自绘 Ui，避免和深浅 / 长辈 / 视障四套布局耦合。
 * 文案可从在线内容表取；没连服务器时用内置定稿文字。
 */
object LoginFlow {

    private val main = Handler(Looper.getMainLooper())

    fun show(activity: Activity, onDone: () -> Unit) {
        val c = activity
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#12306B"))
            val p = (18 * resources.displayMetrics.density).toInt()
            setPadding(p * 2, p * 2, p * 2, p * 2)
        }
        val title = TextView(c).apply {
            text = OnlineContent.t(c, "dialog.connecting", "正在连接至伺服器...")
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        box.addView(title)
        val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (4 * c.resources.displayMetrics.density).toInt()
            )
            lp.topMargin = (16 * c.resources.displayMetrics.density).toInt()
            layoutParams = lp
        }
        box.addView(bar)
        val dialog = AlertDialog.Builder(c)
            .setView(box)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#12306B")))
        dialog.show()
        box.alpha = 0f
        box.animate().alpha(1f).setDuration(220L).start()

        val steps = ArrayList<String>()
        steps.add(OnlineContent.t(c, "dialog.connecting", "正在连接至伺服器..."))
        steps.add(OnlineContent.t(c, "dialog.logging", "正在登录至在线服务"))
        steps.add(OnlineContent.t(c, "dialog.login.done", "登录完成"))
        var idx = 0
        val tick = object : Runnable {
            override fun run() {
                if (activity.isFinishing) {
                    try {
                        dialog.dismiss()
                    } catch (ex: Exception) {
                    }
                    onDone()
                    return
                }
                idx += 1
                if (idx < steps.size) {
                    title.text = steps[idx]
                    main.postDelayed(this, 560L)
                } else {
                    box.animate().alpha(0f).setDuration(300L).withEndAction {
                        try {
                            dialog.dismiss()
                        } catch (ex: Exception) {
                        }
                        onDone()
                    }.start()
                }
            }
        }
        main.postDelayed(tick, 560L)
    }
}
