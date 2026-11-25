package com.newspulse.classic

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper

/**
 * 网络环境判定（v23 · 定稿口径）。
 *
 * 分类树：
 *   无线局域网  → WiFi 内网 / WiFi 外网 / WAPI 内网 / WAPI 外网
 *   其它承载    → 蓝牙网络共享 / 移动数据
 *   VPN        → VPN 内网 / VPN 非内网
 *   离线        → 无网络 / 飞行模式
 *
 * 唯一判据：先向内网服务发一次探测，能访问到就是内网，访问不到就不是。
 * 不看 SSID 名称、不看 VPN 开关、不看任何网络名称标签。
 * 放行白名单：WiFi 内网 / WAPI 内网 / VPN 内网。
 *
 * WAPI 说明：Android 公开 API 没有 WAPI 传输枚举，WAPI 落在 TRANSPORT_WIFI 下。
 * 这里尽力从扫描结果认证串识别；识别不到时按 WiFi 归类，并允许测试模式手动标记，
 * 绝不硬猜。
 */
object NetEnv {

    enum class Type {
        WIFI_INTRANET, WIFI_EXTERNAL,
        WAPI_INTRANET, WAPI_EXTERNAL,
        VPN_INTRANET, VPN_EXTERNAL,
        BLUETOOTH, MOBILE, NONE
    }

    data class State(
        val type: Type,
        val vpn: Boolean,
        val wifi: Boolean,
        val cellular: Boolean,
        val lanReachable: Boolean,
        val note: String,
        val bluetooth: Boolean = false,
        val wapi: Boolean = false
    ) {
        /** 白名单三类，且必须探测到内网端点可达。 */
        val canPlay: Boolean
            get() = lanReachable && (
                type == Type.WIFI_INTRANET ||
                type == Type.WAPI_INTRANET ||
                type == Type.VPN_INTRANET
            )

        val label: String
            get() = when (type) {
                Type.WIFI_INTRANET -> "WiFi 内网"
                Type.WIFI_EXTERNAL -> "WiFi 外网"
                Type.WAPI_INTRANET -> "WAPI 内网"
                Type.WAPI_EXTERNAL -> "WAPI 外网"
                Type.VPN_INTRANET -> "VPN 内网"
                Type.VPN_EXTERNAL -> "VPN 非内网"
                Type.BLUETOOTH -> "蓝牙网络共享"
                Type.MOBILE -> "移动数据"
                Type.NONE -> "无网络 / 飞行模式"
            }

        /** 连接方式：只认内网与非内网，不再区分任何网络名称。 */
        val connectLabel: String
            get() = if (canPlay) "内网" else "—"

        val blockReason: String
            get() = when {
                canPlay -> ""
                type == Type.NONE -> "当前无网络连接。"
                type == Type.BLUETOOTH -> "当前为蓝牙网络共享，直播源只在内网播出。"
                type == Type.MOBILE -> "当前使用移动数据，直播源只在内网播出。"
                type == Type.WIFI_EXTERNAL -> "当前是 WiFi 外网，直播源未添加外网访问。请连接内网 WiFi / WAPI，或让 VPN 能访问内网服务。"
                type == Type.WAPI_EXTERNAL -> "当前是 WAPI 外网，直播源未添加外网访问。请连接内网 WAPI 或让 VPN 能访问内网服务。"
                type == Type.VPN_EXTERNAL -> "VPN 已连接，但内网端点 ${Intranet.LAN_HOST}:${Intranet.PROBE_PORT} 不可达，判为 VPN 非内网。"
                else -> "当前网络不满足直播源访问条件。"
            }
    }

    @Volatile
    var current: State = State(Type.NONE, false, false, false, false, "尚未检测")
        private set

    private val main = Handler(Looper.getMainLooper())

    /** 同步快照：用上一次的内网探测结果，不发起新连接。 */
    fun quick(c: Context): State {
        val t = transports(c)
        return classify(t, Intranet.lanReachable)
    }

    /** 异步完整判定：后台 TCP 敲门内网端点，结果回主线程，并同步更新缓存。 */
    fun detect(c: Context, onDone: (State) -> Unit) {
        Thread {
            val t = transports(c)
            val lan = Intranet.probeBlocking()
            Intranet.lanReachable = lan
            val s = classify(t, lan)
            current = s
            main.post { onDone(s) }
        }.start()
    }

    private data class T(
        val vpn: Boolean, val wifi: Boolean, val cell: Boolean,
        val bt: Boolean, val wapi: Boolean
    )

    @Suppress("DEPRECATION")
    private fun transports(c: Context): T = try {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        var vpn = false; var wifi = false; var cell = false; var bt = false
        for (n in cm.allNetworks) {
            val cap = cm.getNetworkCapabilities(n) ?: continue
            if (!cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cell = true
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)) bt = true
        }
        if (!vpn && !wifi && !cell && !bt) {
            val info = cm.activeNetworkInfo
            if (info != null && info.isConnected) {
                when (info.type) {
                    ConnectivityManager.TYPE_WIFI -> wifi = true
                    ConnectivityManager.TYPE_MOBILE -> cell = true
                    ConnectivityManager.TYPE_VPN -> vpn = true
                    ConnectivityManager.TYPE_BLUETOOTH -> bt = true
                }
            }
        }
        // WAPI：尽力识别，识别不到按 WiFi 归类；也可在测试模式手动标记
        var wapi = Prefs.wapiManual()
        if (wifi && !wapi) {
            try {
                val wm = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val info = wm?.connectionInfo
                val ssid = info?.ssid?.trim('"') ?: ""
                if (ssid.isNotBlank()) {
                    for (r in wm?.scanResults ?: emptyList()) {
                        if (r.SSID == ssid && r.capabilities.contains("WAPI", true)) { wapi = true; break }
                    }
                }
            } catch (_: Exception) { }
        }
        T(vpn, wifi, cell, bt, wapi)
    } catch (_: Exception) {
        T(false, false, false, false, false)
    }

    private fun classify(t: T, lan: Boolean): State = when {
        !t.vpn && !t.wifi && !t.cell && !t.bt ->
            State(Type.NONE, t.vpn, t.wifi, t.cell, lan, "未检测到可用网络", t.bt, t.wapi)
        t.vpn && lan ->
            State(Type.VPN_INTRANET, t.vpn, t.wifi, t.cell, lan, "VPN 内网 · 内网端点可达", t.bt, t.wapi)
        t.vpn ->
            State(Type.VPN_EXTERNAL, t.vpn, t.wifi, t.cell, lan, "VPN 非内网 · 内网端点不可达", t.bt, t.wapi)
        t.bt && !t.wifi ->
            State(Type.BLUETOOTH, t.vpn, t.wifi, t.cell, lan, "蓝牙网络共享 · 直播源不开放外网", t.bt, t.wapi)
        t.cell && !t.wifi ->
            State(Type.MOBILE, t.vpn, t.wifi, t.cell, lan, "移动数据 · 直播源不开放外网", t.bt, t.wapi)
        t.wifi && t.wapi && lan ->
            State(Type.WAPI_INTRANET, t.vpn, t.wifi, t.cell, lan, "WAPI 内网 · 内网端点可达", t.bt, t.wapi)
        t.wifi && t.wapi ->
            State(Type.WAPI_EXTERNAL, t.vpn, t.wifi, t.cell, lan, "WAPI 外网 · 内网端点不可达", t.bt, t.wapi)
        t.wifi && lan ->
            State(Type.WIFI_INTRANET, t.vpn, t.wifi, t.cell, lan, "WiFi 内网 · 内网端点可达", t.bt, t.wapi)
        t.wifi ->
            State(Type.WIFI_EXTERNAL, t.vpn, t.wifi, t.cell, lan, "WiFi 外网 · 内网端点不可达", t.bt, t.wapi)
        else ->
            State(Type.MOBILE, t.vpn, t.wifi, t.cell, lan, "蜂窝网络 · 直播源不开放外网", t.bt, t.wapi)
    }
}
