package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.view.View
import androidx.appcompat.app.AppCompatActivity

/**
 * 盲人模式专用设置页：只留读屏用户用得上的项，不混进演示数据、视频源、
 * 在线服务器预留、双重认证这些和读屏无关的开关。
 * 颜色一律从 Ui 统一色板取，浅深两套都跟。
 */
object BlindPages {
    fun settings(c: Context, h: HomePages.Host): View {
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        page.addView(LeanUi.groupTitle(c, "读屏与朗读"))
        val g = LeanUi.group(c)
        g.addView(LeanUi.row(c, "模式切换",
            "${Prefs.modeAxisLabel()} · ${Prefs.modeDetailLabel()}") {
            ElderPages.showModeDialog(c, h)
        })
        g.addView(LeanUi.switchRow(c, "TTS 朗读",
            { if (Prefs.ttsGlobalEnable()) "开启" else "关闭" }) {
            Prefs.setTtsGlobalEnable(!Prefs.ttsGlobalEnable())
        })
        g.addView(LeanUi.row(c, "什么是朗读", "查看说明") {
            val a = c as? android.app.Activity
            if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "什么是朗读",
                listOf(
                    "TTS 朗读会用语音把界面上的内容读出来。开启后进入页面、状态变化、弹窗提示、按钮说明都会朗读；关闭后只有系统读屏（TalkBack）自己会读。",
                    "系统读屏的朗读不受此开关控制。"
                ), listOf("知道了" to { }))
        })
        g.addView(LeanUi.row(c, "无障碍帮助（TalkBack 可读）", "手势与震动说明") {
            val a = c as? android.app.Activity
            if (a != null) ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "无障碍帮助",
                listOf(Talk.deafBlindHelp()), listOf("知道了" to { }))
        })
        g.addView(LeanUi.row(c, "盲聋触觉兜底模式",
            if (Prefs.deafBlindEnabled()) "已开启（全黑屏）" else "关闭") {
            val act = c as? AppCompatActivity
            if (act != null) A11y.applyChoice(act, A11y.CHOICE_DEAFBLIND)
        })
        g.addView(LeanUi.switchRow(c, "动画效果",
            { if (Ui.Anim.enabled) "开" else "关（降级）" }) {
            Ui.Anim.enabled = !Ui.Anim.enabled
            Prefs.setAnim(Ui.Anim.enabled)
        })
        g.addView(LeanUi.row(c, "关于本应用", "版本号") {
            c.startActivity(Intent(c, AboutActivity::class.java))
        })
        page.addView(g)
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }
}
