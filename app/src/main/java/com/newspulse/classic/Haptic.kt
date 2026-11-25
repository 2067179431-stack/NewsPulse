package com.newspulse.classic

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * v3.5：盲聋触觉兜底模式的统一信号层。
 *
 * 之前震动逻辑只写在 DeafBlindActivity 内部，别的所有页面和所有弹窗
 * 在盲聋模式下仍然弹视觉卡片 —— 这就是「只有一个 UI」的毛病。
 * 现在把信号抽出来：任何页面、任何弹窗、任何状态变化都走这里。
 *
 * 信号表（规范 4.3）：
 *   短震 0.15s 焦点；长震 0.4s 标题/状态变更；双短震 列表到头；
 *   三连长震 播报结束；短-长-短 错误/失败。
 */
object Haptic {

    const val FOCUS = 0
    const val TITLE = 1
    const val EDGE = 2
    const val END = 3
    const val ERROR = 4

    private val main = Handler(Looper.getMainLooper())

    private fun vib(c: Context): Vibrator? = try {
        @Suppress("DEPRECATION")
        c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    } catch (_: Exception) { null }

    private fun pattern(c: Context, ms: LongArray) {
        val v = vib(c) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(ms, -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms, -1)
            }
        } catch (_: Exception) { }
    }

    fun signal(c: Context, which: Int) {
        val p = when (which) {
            FOCUS -> longArrayOf(0, 150)
            TITLE -> longArrayOf(0, 400)
            EDGE -> longArrayOf(0, 150, 120, 150)
            END -> longArrayOf(0, 400, 160, 400, 160, 400)
            else -> longArrayOf(0, 150, 120, 400, 120, 150)
        }
        pattern(c, p)
    }

    /** 级别 → 信号：越重震得越明确，红色（无法预估）用错误序列。 */
    fun forLevel(level: Int): Int = when (level) {
        SelfCheck.LEVEL_GREEN -> FOCUS
        SelfCheck.LEVEL_BLUE -> FOCUS
        SelfCheck.LEVEL_YELLOW -> TITLE
        SelfCheck.LEVEL_ORANGE -> ERROR
        else -> ERROR
    }

    /** 摩斯摘要：A-Z / 0-9 走标准表，汉字用固定占位（规范 4.4 允许降级）。 */
    private val MORSE = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
        'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
        'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
        'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
        'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
        'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--",
        '4' to "....-", '5' to ".....", '6' to "-....", '7' to "--...",
        '8' to "---..", '9' to "----."
    )

    /** 文本压缩：删修饰词，保留主体+动作，上限 20 字。 */
    fun compress(s: String): String {
        val cleaned = s.replace(Regex("[，。！？、：；,.!?;:\\s（）()]"), "")
            .replace("当前", "").replace("建议操作", "").replace("注意", "")
        return cleaned.take(20)
    }

    /**
     * 播一条摩斯摘要。点=0.12s 划=0.36s，字母间隔 0.2s，词间隔 0.6s，
     * 超 30 秒自动停止并给双短震（规范 4.4）。
     */
    fun morse(c: Context, text: String, onDone: (() -> Unit)? = null) {
        val seq = ArrayList<Long>()
        seq.add(0)
        val started = System.currentTimeMillis()
        for (ch in compress(text).uppercase()) {
            if (System.currentTimeMillis() - started > 30_000L) break
            val code = MORSE[ch] ?: "-.-"   // 汉字降级占位
            code.forEach { d ->
                seq.add(if (d == '.') 120L else 360L)
                seq.add(200L)
            }
            seq.add(600L)                    // 词间隔
        }
        if (seq.size > 1) {
            pattern(c, seq.toLongArray())
            main.postDelayed({
                signal(c, EDGE)
                onDone?.invoke()
            }, (seq.sum() + 200L).coerceAtMost(30_500L))
        } else {
            signal(c, EDGE)
            onDone?.invoke()
        }
    }
}
