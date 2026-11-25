package com.newspulse.classic

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * v3.5：通知权限 + 通知渠道 + 后台通知窗。
 *
 * 之前工程里只有一个 VIBRATE，Manifest 完全没有 POST_NOTIFICATIONS /
 * FOREGROUND_SERVICE，也没有任何 Service —— 所以「后台通知窗」一直是零：
 * 开关存了值，但尚无可发送通知的触发链路。
 *
 * Android 13（API 33）起 POST_NOTIFICATIONS 必须运行时申请；低版本直接可用。
 */
object Notify {

    const val CH_PLAY = "np_playback"
    const val CH_NEWS = "np_news"
    const val REQ_PERM = 7201

    fun hasPermission(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    /** 进入播放页时申请一次；用户拒绝也不阻断播放，只是通知栏不显示。 */
    fun ensurePermission(a: Activity) {
        if (Build.VERSION.SDK_INT < 33) { createChannels(a); return }
        createChannels(a)
        if (!hasPermission(a)) {
            try { a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERM) }
            catch (_: Exception) { }
        }
    }

    fun onPermissionResult(a: Activity, granted: Boolean) {
        try {
            NoteBar.show(a, if (granted)
                "通知权限已开启，后台收听时通知栏会显示播放控制"
                else "未开启通知权限，后台播放仍可用，但通知栏不会显示控制")
        } catch (_: Exception) { }
    }

    fun createChannels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val play = NotificationChannel(
                CH_PLAY, "后台播放控制", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "收听直播时常驻，显示频道名与暂停/停止按钮"
                setSound(null, null)
                enableVibration(false)
            }
            val news = NotificationChannel(
                CH_NEWS, "新新闻提醒", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "退到后台后有新新闻时提醒（默认关闭）" }
            nm.createNotificationChannel(play)
            nm.createNotificationChannel(news)
        } catch (_: Exception) { }
    }

    private fun flags(): Int =
        if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else PendingIntent.FLAG_UPDATE_CURRENT

    /** 新闻推送：默认关闭，用户开了才会调用；听直播时静默不发。 */
    fun showNews(c: Context, title: String, text: String) {
        if (!hasPermission(c) || !Prefs.newsNotify()) return
        // 听直播时新闻推送静默：只在后台收听结束后才恢复
        if (Prefs.bgPlaying()) return
        createChannels(c)
        try {
            val pi = PendingIntent.getActivity(c, 2,
                Intent(c, MainActivity::class.java), flags())
            val b = builder(c, CH_NEWS)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(2001, b.build())
        } catch (_: Exception) { }
    }

    fun builder(c: Context, channel: String): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, channel)
        else {
            @Suppress("DEPRECATION")
            Notification.Builder(c)
        }
}
