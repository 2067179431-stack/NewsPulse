package com.newspulse.classic

import android.app.Activity
import android.content.Context

/**
 * 「发现新版本」弹窗，字段按定稿逐字保留。
 *
 * 两条轴交叉：
 *   在线更新 → 使用资源包更新 / 使用安装包更新
 *   手动更新 → 本地更新
 * 再加「暂不更新」，共四个入口。
 *
 * v3.8.4：四个入口全部是真动作 —— 资源包更新（在线未接入时转本地选包）、
 * 安装包更新（读 APK 版本，低于当前主应用一律拒绝）、本地更新（真应用资源包）、
 * 暂不更新。主应用程序永不降级；资源包配置只允许回退到历史三个版本或重要稳定版本。
 */
object UpdateDialogs {

    data class Info(
        val oldVer: String,
        val newVer: String,
        val notes: String,
        val stopAt: String
    )

    /** 旧两入口 choose()/show() 保留给测试模式预览，正常界面已改走 version()。 */
    fun choose(a: Activity, onOnline: () -> Unit, onLocal: () -> Unit) {
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "检查更新",
            listOf(
                "更新：连接在线服务，检查并下载资源包或安装包。",
                "本地更新：不连服务器，直接应用本机下载目录里的资源包。",
                "没连上在线服务会弹报错，可以改走本地更新。"
            ),
            listOf("更新" to onOnline, "本地更新" to onLocal, "暂不更新" to { }))
    }

    /**
     * v3.8.31 定稿：点「检查更新」先真查一次，再出这张信息卡。
     * 固定三按钮：更新 / 本地更新 / 暂不更新。
     *
     * 「注意:本版本将于某某日停止服务」由服务面板配置下发；没配就不画这一行。
     */
    fun version(a: Activity, info: OnlineService.UpdateInfo?,
                onUpdate: () -> Unit, onLocal: () -> Unit,
                title: String = "检查更新") {
        val latest = info?.ver?.takeIf { it.isNotBlank() } ?: AppVer.NAME
        val notes = when {
            info == null -> "在线服务未返回版本信息。"
            !info.has -> "当前已是最新版本。"
            info.notes.isBlank() ->
                "本次为" + (if (info.kind == "apk") "安装包" else "资源包") + "更新。"
            else -> info.notes
        }
        val rows = mutableListOf(
            "当前版本：" + AppVer.DISPLAY,
            "最新版本：" + latest,
            "更新内容：" + notes
        )
        // v3.8.32：这行只在服务面板真的下发了日期时才画，绝不留占位日期。
        val stop = info?.stopAt?.trim().orEmpty()
        if (stop.isNotEmpty()) rows.add("注意:本版本将于 " + stop + " 停止服务")
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, title, rows,
            listOf("更新" to onUpdate, "本地更新" to onLocal, "暂不更新" to { }))
    }

    fun show(
        c: Context,
        info: Info,
        onResource: () -> Unit,
        onInstall: () -> Unit,
        onLocal: () -> Unit
    ) {
        val a = c as? Activity ?: return
        // v3.2：不再用系统 AlertDialog，与自检 notice 同一套卡片骨架。
        // 四个入口逐字保留：资源包 / 安装包 / 本地 / 暂不更新。
        ChoiceCard.show(
            a, SelfCheck.LEVEL_ORANGE, "发现新版本",
            listOf(
                "旧版本：${info.oldVer}    新版本：${info.newVer}",
                "更新内容: ${info.notes}",
                "注意:本版本的停用时间将会在 ${info.stopAt} 停止服务",
                "停止服务后，部分功能可能无法使用"
            ),
            listOf(
                "使用资源包更新" to onResource,
                "使用安装包更新" to onInstall,
                "本地更新" to onLocal,
                "暂不更新" to { }
            )
        )
    }
}
