package com.newspulse.classic

import android.app.Activity
import android.os.Handler
import android.os.Looper

/**
 * v3.8.33 登录动画。
 *
 * 以前注册完弹的是「UUID 正在发行中 → 已发行完成」，没有动画、也没有登录态；
 * 现在不再发行 UUID，改成一张蓝色进行卡：
 *   正在连接至伺服器...  →  正在登录至在线服务  →  登录完成  →  渐出
 * 下面是一条循环加载条，全过程中不重弹第二张卡片（一次淡入、一次渐出）。
 *
 * 4.0.10：不再自己画旧版蓝底系统 AlertDialog，直接走新版 ProgressCard
 * （20dp 圆角卡片 + 左上角色条 + 进度条），文案与步骤节奏不变。
 */
object LoginFlow {

    private val main = Handler(Looper.getMainLooper())

    fun show(activity: Activity, onDone: () -> Unit) {
        val h = ProgressCard.show(
            activity,
            OnlineContent.t(activity, "dialog.connecting", "正在连接至伺服器..."),
            listOf("正在与在线服务建立连接，请稍候。")
        )
        val steps = listOf(
            OnlineContent.t(activity, "dialog.logging", "正在登录至在线服务"),
            OnlineContent.t(activity, "dialog.login.done", "登录完成")
        )
        var idx = 0
        val tick = object : Runnable {
            override fun run() {
                if (activity.isFinishing) {
                    h.dismiss()
                    onDone()
                    return
                }
                if (idx < steps.size) {
                    h.message(steps[idx])
                    idx += 1
                    main.postDelayed(this, 560L)
                } else {
                    h.dismiss()
                    main.postDelayed({ try { onDone() } catch (_: Exception) { } }, 560L)
                }
            }
        }
        main.postDelayed(tick, 560L)
    }
}