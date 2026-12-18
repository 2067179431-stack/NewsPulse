package com.newspulse.classic

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        // 4.0.5：先装日志与崩溃记录，后面的初始化即使炸了也能留下证据。
        DebugLog.install(this)
        // v3.4.1：老版本把盲聋存成独立 flag，可能和 uiMode 不一致。
        // 以 uiMode 为准归一，避免残留 flag 让冷启动永远进黑屏、切不回来。
        val saved = Prefs.uiMode()
        Prefs.setDeafBlind(saved == A11y.CHOICE_DEAFBLIND)
        Ui.applyNight(this)
        Ui.Anim.detect(this)
        if (!Prefs.animEnabled()) Ui.Anim.enabled = false
        // DayNight 由 AppCompat 统一处理：Android 6.0 到最新系统都是同一套主题
        AppCompatDelegate.setDefaultNightMode(
            if (Prefs.isNight()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
        // v2.8：注册无障碍总控。之后所有页面 setContentView 完自动补朗读、
        // 字号与高对比；TalkBack / 系统大字体变化会自动切到专用页面。
        A11y.watch(this)
        // v3.8.33：启动后台拉一次 /content 与 /columns，失败静默用定稿默认值。
        OnlineContent.fetch(this) {}
        // v3.8.34：掉线重连（指数退避 + 恢复后自动重拉内容 / 补传）。
        Reconnect.start(this)
        OnlineContent.reportApplied(this)
        // v3.9：内置语音朗读全模式可用，引擎在应用启动时初始化一次，
        // 由各模式的「TTS 朗读」开关控制是否出声；盲聋模式仍全程静默。
        ElderTts.ensureGlobal(this)
    }

    override fun onTerminate() {
        A11y.shutdownTts()
        super.onTerminate()
    }
}
