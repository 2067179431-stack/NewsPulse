package com.newspulse.classic

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Ui.applyNight(this)
        Ui.Anim.detect(this)
        if (!Prefs.animEnabled()) Ui.Anim.enabled = false
        // DayNight 由 AppCompat 统一处理：Android 6.0 到最新系统都是同一套主题
        AppCompatDelegate.setDefaultNightMode(
            if (Prefs.isNight()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )
    }
}
