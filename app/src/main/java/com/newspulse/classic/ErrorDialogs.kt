package com.newspulse.classic

import android.app.Activity
import android.content.Context

/**
 * v22 新增的一组报错弹窗。
 *
 * v3.2：与 SelfCheck.notice 共用 NoticeCard 同一模板（彩色标题条 / 两行正文 /
 * 等宽小码 / 无按钮无关叉），不再是可交互的系统 AlertDialog。
 * 用于配置校验失败、网络被拦、服务器未配置、自检未通过等场景。
 */
object ErrorDialogs {

    const val E_NETWORK = "8091"     // 网络环境不允许播放
    const val E_URL = "8092"         // 地址格式不对
    const val E_SERVER = "8093"      // 在线服务器未配置 / 没有可用分享应用
    const val E_SELFCHECK = "8094"   // 退出测试模式时自检未通过
    const val E_EMPTY = "8095"       // 空输入 / 重复配置

    // v3.8.29 在线服务 / 更新流程专用码，全部走橙色
    const val E_LOGIN = "9085"       // 无法登录至在线服务
    const val E_CONNECT = "9086"     // 无法连接至在线服务
    const val E_BADFILE = "9087"     // 未能下载正确文件
    const val E_NET_UPD = "9088"     // 网络错误 请本地更新
    const val E_UNKNOWN = "9089"     // 未知错误
    const val E_RENAME = "9090"      // 账号编号修改被服务器拒绝 / 次数用尽

    /**
     * v3.2：不再用系统 AlertDialog。与自检弹窗共用 NoticeCard 那套最初模板：
     * 彩色标题条 / 两行长句 / 底部等宽小码 / 渐变边框 / 无按钮无关叉。
     * 级别只由颜色表达：8091、8094 橙（特别重要），8092、8093 黄，8095 蓝。
     */
    fun show(
        c: Context, code: String, title: String, msg: String,
        onOk: (() -> Unit)? = null
    ) {
        val a = c as? Activity ?: return
        val level = when (code) {
            E_NETWORK, E_SELFCHECK, E_LOGIN, E_CONNECT, E_BADFILE,
            E_NET_UPD, E_UNKNOWN, E_RENAME -> SelfCheck.LEVEL_ORANGE
            E_EMPTY -> SelfCheck.LEVEL_BLUE
            else -> SelfCheck.LEVEL_YELLOW
        }
        val lines = msg.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        try {
            NoticeCard.show(a, level, title, lines, code) { onOk?.invoke() }
        } catch (_: Exception) {
            // Activity 正在结束时忽略，避免抛窗崩溃；回调仍要执行，别把流程卡住
            onOk?.invoke()
        }
    }

    fun networkBlocked(c: Context, s: NetEnv.State) = show(
        c, E_NETWORK, "当前网络无法播放",
        (if (s.blockReason.isBlank()) "当前网络不满足直播源访问条件。" else s.blockReason) +
            "\n\n建议操作：切换到 WiFi 内网、WAPI 内网或 VPN 内网，再点「重新检测」。" +
                "\n可用连接方式只有：WiFi 内网、WAPI 内网、VPN 内网。\n网络情况：" + s.label
    )

    fun invalidUrl(c: Context, what: String) = show(
        c, E_URL, "地址格式不对",
        "$what 需要以 http:// 或 https:// 开头，且不能为空。配置未保存。\n\n建议操作：补全地址后重新保存。"
    )

    fun emptyInput(c: Context, what: String) = show(
        c, E_EMPTY, "内容不能为空", "$what 没填，配置未保存。\n\n建议操作：填写内容后重试。"
    )

    fun duplicate(c: Context, what: String) = show(
        c, E_EMPTY, "重复或无效", "$what 已存在或无效，配置未保存。\n\n建议操作：换一个名称或地址后重试。"
    )

    fun serverNotConfigured(c: Context) = show(
        c, E_SERVER, "在线服务器未配置",
        "请先在「接口预留与报错弹窗 → 在线服务器地址」保存地址，再测试连接。\n" +
            "该地址只做本地保存与可达性探测，不存任何凭证。"
    )

    /** v3.8.29：登录在线服务失败，橙窗，文案逐字按定稿。 */
    fun loginFailed(c: Context) = show(
        c, E_LOGIN, "无法登录至在线服务！",
        "请检查在线服务是否开启或被 DNS 拦截。\n\n" +
            "本次已改用本地账号，功能不受影响。"
    )

    fun shareFailed(c: Context) = show(
        c, E_SERVER, "没有可用的分享应用", "本机没有可接收分享内容的应用。\n\n建议操作：安装任意一个支持分享的应用后重试。"
    )

    // onOk 可选：退出测试模式时传「确认后回主界面」，预览时只弹框不跳转。
    fun selfCheckFailed(c: Context, r: SelfCheck.Result, onOk: (() -> Unit)? = null) = show(
        c, E_SELFCHECK, "自检未全部通过",
        buildString {
            append("退出测试模式时重新跑了「初始化中」自检，结果如下：\n\n")
            append("网络连通：").append(if (r.networkOk) "OK" else "FAIL").append('\n')
            append("设备能力：").append(if (r.capabilityOk) "OK" else "降级").append('\n')
            append("内网端点：").append(if (r.intranetOk) "可达" else "不可达").append('\n')
            append("在线服务：").append(if (r.onlineOk) "可用" else "未接入").append('\n')
            append('\n').append("配置已保存并生效；离线功能仍可照常使用。")
        },
        onOk
    )
}
