package com.newspulse.classic

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * v3.4.2：深浅色切换的唯一入口。
 *
 * 之前为什么闪崩 / UI 崩：
 *  AppCompatDelegate.setDefaultNightMode() 自己就会重建进程里所有 AppCompatActivity；
 *  三处调用点又在它之后 Ui.fadeOut(window.decorView) { recreate() } 手动重建一次，
 *  动画结束回调还落在已被销毁的旧 Activity 上，overridePendingTransition 抛异常；
 *  A11y.watch 的 onActivityResumed 发现 Ui.night 与 Prefs 不一致又 recreate() 一次，
 *  叠成双重建 / 死循环。ModeHub 还在同一帧 render() 二次 setContentView。
 *
 * 现在：只做三件事 —— 写 Prefs、同步静态色板、交给 AppCompat 统一重建。
 * 绝不手动 recreate，绝不对 decorView 做带回调的 fadeOut。
 * 过渡动画落在「重建后的新页面」上（onActivityCreated 里淡入），不会碰销毁中的旧窗口。
 */
object Theme {

    /** 本次重建是否由深浅切换触发，用于给新页面加一次淡入。 */
    @Volatile
    private var pendingFade = false

    fun toggle(c: Context) = apply(c, !Prefs.isNight())

    fun apply(c: Context, on: Boolean) {
        Prefs.setNight(on)
        // 立刻同步静态色板，避免 A11y.watch 的 onActivityResumed 判定出错再触发重建
        Ui.applyNight(c)
        // v3.8.24：不等 AppCompat 重建，先把已挂的状态行整体重绘一遍，
        // 浅色 / 深色与信号图标色板同一刻同步。
        StatusStrip.repaintAll()
        pendingFade = true
        AppCompatDelegate.setDefaultNightMode(
            if (on) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        // 注意：这里之后什么都不做。AppCompatDelegate 会重建所有页面。
    }

    /**
     * 由 A11y.watch 在新页面创建后调用。
     * v3.8.24：这里**不再**额外 Ui.fadeIn —— 页面入场由各页自己的一次动画负责，
     * 否则主题重建时同一次进页会叠两层淡入。只消费标记并同步状态行。
     */
    fun fadeInIfSwitched(a: Activity) {
        if (!pendingFade) return
        pendingFade = false
        if (a.isFinishing || a.isDestroyed) return
        StatusStrip.repaintAll()
    }
}
