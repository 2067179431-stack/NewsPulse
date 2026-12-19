package com.newspulse.classic

/**
 * 运行时全局状态。启动自检把结果写进来，之后所有页面读同一份，
 * 避免抽屉 / 我的 / 设置 / 2FA 入口各判各的导致状态不同步。
 */
object AppState {

    /** 网络是否连通（自检结果 + 运行中网络监听都会更新它）。 */
    var online: Boolean = false

    /** 在线服务器预留位是否已配置。 */
    var serverConfigured: Boolean = false

    /** 设备能力是否受限（通知权限缺失 / 动画降级等）。 */
    var degrade: Boolean = false

    /** 在线服务是否真正可用：需要「有网 + 服务器已配置 + 服务已接入」。 */
    var serviceOnline: Boolean = false

    /** 当前信号格数：0 无服务 / 1 仅基础功能 / 2 部分功能受限 / 3 全部正常。 */
    fun signalBars(): Int {
        if (!online || !serverConfigured) return 0
        val s = ServiceStatus.current
        if (!s.checked || !s.service) return 0
        return s.bars.coerceIn(0, 3)
    }

    fun signalLabel(): String = when (signalBars()) {
        3 -> "三格正常"
        2 -> "两格 · 部分功能受限"
        1 -> "一格 · 仅基础功能"
        else -> "无信号"
    }

    /**
     * 在线功能门禁：minBars 2 = 基础在线能力（账号登录、资料同步、双重认证）；
     * minBars 3 = 完整能力（账号继承、通行密钥、账号改名、在线更新）。
     * 返回 null 表示可用；否则返回给用户看的原因。
     */
    fun gateBlocked(feature: String, minBars: Int): String? {
        val bars = signalBars()
        if (bars >= minBars) return null
        if (!online) return "当前处于离线模式，$feature 需要连接在线服务。"
        if (!serverConfigured) return "在线服务器未配置，$feature 不可用。"
        val s = ServiceStatus.current
        if (!s.checked) return "正在检测在线服务，$feature 暂不可用，请稍后重试。"
        if (!s.service) return "在线服务未连接，$feature 不可用。"
        val need = if (minBars >= 3) "三格正常" else "两格及以上"
        return "当前信号 ${bars} 格（${s.tierLabel}），$feature 需要${need}信号。${s.signalNote}"
    }

    /** 双重认证是否可用：至少两格（基础在线能力），离线或一格一律 false。 */
    fun twoFactorAvailable(): Boolean = online && serverConfigured && signalBars() >= 2

    /**
     * V1.11 9.1.2 sessionRejectAuto：用户取消「检测到读屏服务」弹窗后，
     * 本次 APP 生命周期内不再自动弹窗；**不持久化**，下次冷启动重新检测。
     */
    @Volatile
    var sessionRejectAuto: Boolean = false

    fun applyResult(r: SelfCheck.Result) {
        online = r.networkOk
        serverConfigured = r.serverConfigured
        degrade = !r.capabilityOk || r.degradeReason.isNotBlank()
        serviceOnline = r.onlineOk
    }

    fun statusText(): String = when {
        !online -> "离线模式"
        !serverConfigured -> "服务器未配置状态"
        degrade -> "降级模式"
        else -> ""
    }
}
