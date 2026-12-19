package com.newspulse.classic

import android.app.Activity
import android.content.Intent
import android.net.Uri

/** 4.0.12：抓取渠道视频没有站内直链时，先确认再前往第三方应用打开。 */
object ThirdPartyVideo {

    const val LINE = "当前为抓取渠道视频，您需要前往第三方应用，打开这个视频。"

    fun confirmOpen(a: Activity, url: String) {
        ChoiceCard.show(
            a, SelfCheck.LEVEL_BLUE, "前往第三方应用",
            listOf(LINE),
            listOf(
                "不前往" to { },
                "前往" to { open(a, url) }
            )
        )
    }

    private fun open(a: Activity, url: String) {
        val link = url.trim()
        if (link.isEmpty()) {
            Dialogs.toast(a, "没有可打开的视频链接")
            return
        }
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (_: Throwable) {
            Dialogs.toast(a, "本机没有可打开该视频的第三方应用")
        }
    }
}
