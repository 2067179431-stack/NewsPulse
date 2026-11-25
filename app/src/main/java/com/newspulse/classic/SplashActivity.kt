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
            // v3.1：手动选过的模式写死在 Prefs，冷启动直接落那个菜单。
            A11y.syncSystemState(this)

            // V1.11 9.1：TalkBack 开启 + 自动切换开关开 + 未手动锁定模式 +
            // 本次会话没拒绝过 → 弹确认，默认选「是」，可取消。
            if (Prefs.uiMode() == A11y.CHOICE_AUTO &&
                Prefs.autoSwitchBlindMode() &&
                A11y.talkBackOn &&
                !AppState.sessionRejectAuto
            ) {
                ChoiceCard.show(
                    this, SelfCheck.LEVEL_BLUE, "检测到读屏服务",
                    listOf(
                        "检测到系统读屏服务（TalkBack）已开启，是否切换至视障读屏版？",
                        "视障读屏版支持盲文点显器输出，全部朗读由系统读屏完成，本应用不加载内置语音。",
                        "选择取消后，本次运行不再提示；下次重新启动会重新检测。"
                    ),
                    listOf(
                        "是，切换到视障读屏版" to {
                            goHome(!r.networkOk, !r.serverConfigured,
                                !r.capabilityOk || r.degradeReason.isNotBlank(),
                                r.onlineOk, A11y.CHOICE_BLIND)
                        },
                        "取消" to {
                            AppState.sessionRejectAuto = true
                            goHome(!r.networkOk, !r.serverConfigured,
                                !r.capabilityOk || r.degradeReason.isNotBlank(),
                                r.onlineOk, Prefs.uiMode())
                        }
                    )
                )
                return@start
            }
            goHome(!r.networkOk, !r.serverConfigured,
                !r.capabilityOk || r.degradeReason.isNotBlank(),
                r.onlineOk, Prefs.uiMode())
        }
    }

    /** 所有落页统一走这里，避免弹窗分支和普通分支各写一份 Intent 造成字段遗漏。 */
    private fun goHome(offline: Boolean, noServer: Boolean, degrade: Boolean,
                       service: Boolean, choice: String) {
        if (isFinishing || isDestroyed) return
        val i = Intent(this, A11y.homeFor(choice))
        i.putExtra("sc_offline", offline)
        i.putExtra("sc_no_server", noServer)
        i.putExtra("sc_degrade", degrade)
        i.putExtra("sc_service", service)
        startActivity(i)
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }
}
