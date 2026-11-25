package com.newspulse.classic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/**
 * 运行中网络监听：突然断网 / 恢复联网都要立刻反映到状态条和列表，
 * 不是只在启动时判一次。用动态注册广播，minSdk 23 也能用。
 */
object NetworkWatcher {

    private var receiver: BroadcastReceiver? = null

    fun isOnline(c: Context): Boolean {
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val n = cm.activeNetwork ?: return false
            val cap = cm.getNetworkCapabilities(n) ?: return false
            cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            false
        }
    }

    fun start(c: Context, onChange: (Boolean) -> Unit) {
        stop(c)
        val app = c.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val now = isOnline(ctx)
                // v23：网络一变就重判 WiFi / WAPI / VPN 内网 / 蓝牙 / 移动，
                // 直播详情页与状态条拿到的始终是最新环境，不用等用户手动点「重新检测」。
                NetEnv.detect(ctx) { }
                if (now != AppState.online) {
                    AppState.online = now
                    if (!now) AppState.serviceOnline = false
                    onChange(now)
                }
            }
        }
        val filter = IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION)
        receiver = r
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(r, filter)
            }
        } catch (_: Exception) {
            receiver = null
        }
    }

    fun stop(c: Context) {
        val r = receiver ?: return
        try { c.applicationContext.unregisterReceiver(r) } catch (_: Exception) {}
        receiver = null
    }
}
