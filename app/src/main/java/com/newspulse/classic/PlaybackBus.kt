package com.newspulse.classic

import android.media.MediaPlayer

/**
 * v3.8.8：前台播放页与后台服务之间唯一的播放器桥。
 *
 * 之前通知栏「停止并退出」/「暂停」只改了 Prefs 布尔值，Service 拿不到
 * PlayerActivity 里的 MediaPlayer，所以点了没有任何效果。
 *
 * 现在播放器实例由这个进程内单例强引用：
 *  - Activity 在后台被销毁时不再 release，MediaPlayer 仍被持有 -> 声音继续
 *  - Service 通过它真正 stop / pause / start
 *  - 回到前台先 stop 再重建，避免双声
 */
object PlaybackBus {

    @Volatile private var mp: MediaPlayer? = null
    @Volatile var paused = false

    /** 通知栏远程关停后，让还活着的前台页面同步清空引用，避免野指针。 */
    var onRemoteStop: (() -> Unit)? = null

    fun attach(p: MediaPlayer?) {
        mp = p
        paused = false
    }

    /** 页面正常释放播放器时只断引用，不重复 release。 */
    fun clear() {
        mp = null
    }

    /** 4.0.12：只断开「自己那一个」播放器，避免旧页面 onDestroy 把新页面的播放器引用清掉。 */
    fun clearIf(p: MediaPlayer?) {
        if (p != null && mp === p) mp = null
    }

    fun has(): Boolean = mp != null

    /** 真停：stop + reset + release，一处调用，声音立刻断。 */
    fun stop() {
        val p = mp ?: return
        mp = null
        try { if (p.isPlaying) p.stop() } catch (_: Exception) { }
        try { p.reset() } catch (_: Exception) { }
        try { p.release() } catch (_: Exception) { }
        paused = false
        try { onRemoteStop?.invoke() } catch (_: Exception) { }
    }

    /** 真暂停 / 继续，返回当前是否为暂停态。 */
    fun toggle(): Boolean {
        val p = mp ?: return paused
        try {
            if (paused) { p.start(); paused = false }
            else { p.pause(); paused = true }
        } catch (_: Exception) { }
        return paused
    }
}
