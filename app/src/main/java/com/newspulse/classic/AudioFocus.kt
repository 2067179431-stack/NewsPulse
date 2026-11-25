package com.newspulse.classic

import android.content.Context
import android.media.AudioManager

/**
 * v3.4：让「音频不中断」这个开关具备实际行为，不再只是存个布尔值。
 *
 * 三档策略（Prefs.audioFocusMode）：
 *   0  继续播放 —— 别的应用抢焦点也不停
 *   1  短暂降低音量 —— 被短暂打断时 duck，恢复后还原
 *   2  暂停后恢复 —— 被短暂打断时暂停，焦点回来自动继续（默认）
 *
 * 用 AudioManager 原生焦点，不引 media / media3 依赖；minSdk 23 用旧版
 * requestAudioFocus 三参签名即可，不需要 API 26 的 AudioFocusRequest。
 *
 * 边界：这里管的是「被其它音频打断」和「切后台不暂停」。
 * 系统通知栏媒体控制 / 前台服务需要 Service，尚未接入，不冒充。
 */
object AudioFocus {

    private var am: AudioManager? = null
    private var listener: AudioManager.OnAudioFocusChangeListener? = null
    private var granted = false
    private var pausedByFocus = false

    /** 三档里的当前档位说明，给 ⋮ 菜单显示用。 */
    fun modeLabel(): String = when (Prefs.audioFocusMode()) {
        0 -> "继续播放"
        1 -> "短暂降低音量"
        else -> "暂停后恢复"
    }

    @Suppress("DEPRECATION")
    fun request(
        c: Context,
        setVolume: (Float) -> Unit,
        pause: () -> Unit,
        resume: () -> Unit
    ): Boolean {
        release(c)
        val manager = c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        am = manager
        val mode = Prefs.audioFocusMode()
        val cb = AudioManager.OnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    setVolume(1f)
                    if (pausedByFocus) { pausedByFocus = false; resume() }
                }
                AudioManager.AUDIOFOCUS_LOSS -> {
                    if (mode != 0) { pause(); pausedByFocus = true }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    when (mode) {
                        0 -> Unit                       // 继续播放
                        1 -> setVolume(0.3f)            // duck
                        else -> { pause(); pausedByFocus = true }
                    }
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    if (mode == 0) Unit else setVolume(0.3f)
                }
            }
        }
        listener = cb
        granted = manager.requestAudioFocus(
            cb, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN
        ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return granted
    }

    @Suppress("DEPRECATION")
    fun release(c: Context) {
        val cb = listener
        try {
            if (granted && cb != null) {
                (am ?: c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
                    ?.abandonAudioFocus(cb)
            }
        } catch (_: Exception) { }
        am = null
        listener = null
        granted = false
        pausedByFocus = false
    }
}
