package com.newspulse.classic

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity

/**
 * 启动页：渐变启动图作为底，上面盖「不可关闭」的初始化框。
 * 自检（网络 / 设备能力 / 在线服务）出结果或到 30 秒上限后，框渐出，
 * 再按结果分派橙 / 黄提醒弹窗，最后才进主界面。
 * 渐变启动图可在设置里关掉，但自检始终执行。
 */
class SplashActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)

        if (Prefs.splashEnabled()) {
            setContentView(R.layout.activity_splash)
            val root = findViewById<View>(R.id.splash_root)
            val logo = findViewById<View>(R.id.splash_logo)
            val title = findViewById<View>(R.id.splash_title)
            logo.alpha = 0f
            title.alpha = 0f
            Ui.fadeIn(logo, 900L)
            Ui.fadeIn(title, 900L)
            root.alpha = 1f
        } else {
            setContentView(FrameLayout(this).apply { setBackgroundColor(Ui.BLACK) })
        }

        SelfCheck.start(this) { r ->
            if (isFinishing || isDestroyed) return@start
            AppState.applyResult(r)
            val i = Intent(this, MainActivity::class.java)
            i.putExtra("sc_offline", !r.networkOk)
            i.putExtra("sc_no_server", !r.serverConfigured)
            i.putExtra("sc_degrade", !r.capabilityOk || r.degradeReason.isNotBlank())
            i.putExtra("sc_service", r.onlineOk)
            startActivity(i)
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            finish()
        }
    }
}
