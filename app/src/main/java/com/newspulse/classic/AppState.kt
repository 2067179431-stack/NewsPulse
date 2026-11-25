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

    /** 双重认证是否可用：只在在线模式能用，离线一律 false。 */
    fun twoFactorAvailable(): Boolean = online && serverConfigured && serviceOnline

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
