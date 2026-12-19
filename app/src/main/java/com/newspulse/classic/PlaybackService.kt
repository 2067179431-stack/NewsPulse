package com.newspulse.classic

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.IBinder

/**
 * v3.5：后台播放的前台服务 + 通知栏媒体控制。
 *
 * 之前「音频不中断 / 后台播放」只有 Prefs 里的布尔值，全工程没有 MediaSession、
 * 没有 Service、没有通知栏控制 —— 开关存了值，实际行为是零。
 * 现在切后台继续收听时，通知栏常驻：频道名 / 当前节目 / 暂停或继续 / 停止并退出，
 * 点通知回到播放页。新闻通知在播放期间静默，不响铃不弹横幅。
 */
class PlaybackService : Service() {

    // Action 的 intent 不带频道名，留一份给刷新通知用，避免点一次暂停标题变默认
    private var lastName = "拾闻直播"
    private var lastProgram = "正在收听"
    /** 点通知回播放页必须带全套参数，否则 url 为空会直接 finish。 */
    private var lastExtras: Bundle? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notify.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // v3.8.8：真关停 —— 先断播放器，再撤通知、停服务。
                // 之前只 setBgPlaying(false)+stopForeground，MediaPlayer 照放不误。
                val keepPlayer = intent?.getBooleanExtra("keep_player", false) ?: false
                stopAll(keepPlayer)
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                // v3.8.8：真暂停 / 继续，不再只改布尔值。
                val paused = try {
                    if (PlaybackBus.has()) PlaybackBus.toggle()
                    else !Prefs.bgPlayingPaused()
                } catch (_: Exception) { Prefs.bgPlayingPaused() }
                Prefs.setBgPlayingPaused(paused)
                try { startForeground(ID, build(lastName, lastProgram)) }
                catch (_: Exception) { stopSelf() }
                return START_STICKY
            }
        }
        val name = intent?.getStringExtra("name").orEmpty().ifBlank { "拾闻直播" }
        val program = intent?.getStringExtra("program").orEmpty().ifBlank { "正在收听" }
        lastName = name
        lastProgram = program
        try { lastExtras = intent?.getBundleExtra("open_extras") } catch (_: Exception) { }
        Prefs.setBgPlaying(true)
        try { startForeground(ID, build(name, program)) }
        catch (_: Exception) { stopSelf() }
        return START_STICKY
    }

    /** 一处收口：真停播放器 + 清状态 + 显式撤通知（部分 ROM 只 stopForeground 不撤 Action 条）。
     *  keepPlayer=true 只撤后台服务，前台页面继续播（设置弹窗里的「停止」）。 */
    private fun stopAll(keepPlayer: Boolean = false) {
        if (!keepPlayer) try { PlaybackBus.stop() } catch (_: Exception) { }
        Prefs.setBgPlaying(false)
        Prefs.setBgPlayingPaused(false)
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ID)
        } catch (_: Exception) { }
    }

    private fun build(name: String, program: String): Notification {
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, PlayerActivity::class.java).apply {
                // v3.8.8：以前不带 url，点通知回播放页会立刻 finish，等于通知点不开
                lastExtras?.let { putExtras(it) }
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }, flags())
        val toggle = PendingIntent.getService(this, 1,
            Intent(this, PlaybackService::class.java).setAction(ACTION_TOGGLE), flags())
        val stop = PendingIntent.getService(this, 2,
            Intent(this, PlaybackService::class.java).setAction(ACTION_STOP), flags())

        val pauseLabel = if (Prefs.bgPlayingPaused()) "继续播放" else "暂停"
        return Notify.builder(this, Notify.CH_PLAY)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(name)
            .setContentText(program)
            .setSubText("拾闻 · 后台收听中")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_pause, pauseLabel, toggle)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止并退出", stop)
            .build()
    }

    private fun flags(): Int =
        if (Build.VERSION.SDK_INT >= 23)
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        else PendingIntent.FLAG_UPDATE_CURRENT

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else stopForeground(true)
    }

    companion object {
        const val ID = 1001
        const val ACTION_STOP = "com.newspulse.classic.STOP_PLAYBACK"
        const val ACTION_TOGGLE = "com.newspulse.classic.TOGGLE_PLAYBACK"

        /** 返回 false 表示没拿到通知权限，调用方要给真实回执，别再说「通知栏已出现」。 */
        fun start(c: Context, name: String, program: String, openExtras: Bundle? = null): Boolean {
            if (!Notify.hasPermission(c)) return false
            val i = Intent(c, PlaybackService::class.java)
                .putExtra("name", name).putExtra("program", program)
            if (openExtras != null) i.putExtra("open_extras", openExtras)
            return try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
                else c.startService(i)
                true
            } catch (_: Exception) { false }
        }

        /**
         * 4.0.12：停止后台服务不再走 startForegroundService(ACTION_STOP)。
         * 旧实现在 Android 8+ 上对前台服务发停止广播时没有 startForeground，会触发
         * ForegroundServiceDidNotStartInTimeException 闪退；而且会误杀刚启动的新音频播放器。
         * 现在直接停播放器（可选）+ 撤通知 + stopService，不启动新前台服务。
         */
        fun stop(c: Context, alsoStopPlayer: Boolean = true) {
            if (alsoStopPlayer) try { PlaybackBus.stop() } catch (_: Exception) { }
            try {
                Prefs.setBgPlaying(false)
                Prefs.setBgPlayingPaused(false)
            } catch (_: Exception) { }
            try {
                val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(ID)
            } catch (_: Exception) { }
            try { c.stopService(Intent(c, PlaybackService::class.java)) } catch (_: Exception) { }
        }
    }
}
