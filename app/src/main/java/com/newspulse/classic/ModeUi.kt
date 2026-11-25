package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View

/**
 * 《拾闻 APP 制作规范 V1.11》：所有 UI / 所有弹窗按「当前模式」分发。
 *
 * 分发落在弹窗组件内部（ChoiceCard / NoticeCard / MoreSheet），不靠调用方记得切。
 * 标准 → 原卡片；长辈 → 大字大按钮 + 强震动；盲人 → 完整朗读、装饰不占焦点；
 * 盲聋 → 不渲染任何视觉弹窗，改「盲文点显器 + 震动摩斯」双输出（6.7.3）。
 *
 * 6.7.7 摩斯四参数（点 / 划 / 字符间隔 / 单词间隔）全部从 Prefs 读取，
 * 用户可在盲聋兜底设置里调，持久化保存；不再是写死的 120/360/200/600。
 * 输出通道三选：braille_auto / braille_only / morse_only。
 */
object ModeUi {

    private val main = Handler(Looper.getMainLooper())

    fun tactileOnly(): Boolean =
        Prefs.uiMode() == A11y.CHOICE_DEAFBLIND || A11y.mode == A11y.Mode.DEAFBLIND

    fun elder(): Boolean =
        Prefs.uiMode() == A11y.CHOICE_ELDER || A11y.elderLayout()

    fun blind(): Boolean =
        Prefs.uiMode() == A11y.CHOICE_BLIND || A11y.mode == A11y.Mode.BLIND

    /** 长辈模式字号；盲人模式保持标准字号但强制真粗体。 */
    fun textSize(base: Float): Float =
        if (elder()) base * Prefs.elderFontScale().coerceIn(0.9f, 1.6f) * 1.45f else base

    fun buttonHeight(c: Context): Int = Ui.dp(c, if (elder()) 60 else 48)

    /** 长辈把「知道了」写成「点击知道了」，避免不知道要按。 */
    fun actionLabel(s: String): String =
        if (elder() && !s.startsWith("点击")) "点击$s" else s

    fun confirmBuzz(a: Activity) {
        if (!elder()) return
        try {
            val v = a.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26)
                v.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE))
            else {
                @Suppress("DEPRECATION")
                v.vibrate(90L)
            }
        } catch (_: Exception) { }
    }

    /** 装饰 View 在盲人/盲聋模式一律不占焦点。 */
    fun hideDecor(v: View) {
        if (blind() || tactileOnly())
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 弹窗完整朗读：级别 + 标题 + 正文逐行 + 按钮逐个，盲人一次听懂。 */
    fun spokenAll(level: Int, title: String, lines: List<String>, labels: List<String>): String {
        val lv = when (level) {
            SelfCheck.LEVEL_GREEN -> "恢复正常"
            SelfCheck.LEVEL_BLUE -> "轻，不重要"
            SelfCheck.LEVEL_YELLOW -> "重，重要"
            SelfCheck.LEVEL_ORANGE -> "特别重，特别重要"
            else -> "非常重要，无法预估"
        }
        val body = lines.filter { it.isNotBlank() }.joinToString("。")
        val acts = if (labels.isEmpty()) "" else "。请选择：" + labels.joinToString("、") { "$it 按钮" } + "。"
        return "提示弹窗，$lv 级别。标题：$title。$body。$acts"
    }

    // ================================================================
    // 盲聋触觉：不渲染视觉，用盲文 + 震动摩斯双输出
    // ================================================================

    private val MORSE = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
        'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
        'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
        'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
        'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
        'Z' to "--..", '0' to "-----", '1' to ".----", '2' to "..---",
        '3' to "...--", '4' to "....-", '5' to ".....", '6' to "-....",
        '7' to "--...", '8' to "---..", '9' to "----."
    )

    private fun dotMs(): Long = Prefs.morseDotMs().toLong().coerceIn(40L, 600L)
    private fun dashMs(): Long = Prefs.morseDashMs().toLong().coerceIn(80L, 1200L)
    private fun charGap(): Long = Prefs.morseCharGap().toLong().coerceIn(50L, 1000L)
    private fun wordGap(): Long = Prefs.morseWordGap().toLong().coerceIn(100L, 2000L)

    private fun vib(a: Activity, ms: Long) {
        if (ms <= 0) return
        try {
            val v = a.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26)
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        } catch (_: Exception) { }
    }

    private fun buzzSeq(a: Activity, seq: List<Long>, gap: Long = 160L) {
        var t = 0L
        seq.forEach { d ->
            main.postDelayed({ vib(a, d) }, t)
            t += d + gap
        }
    }

    /** 级别信号：绿蓝=短+长，黄=短+短长，橙红=短长短（错误/需确认）。 */
    private fun levelBuzz(a: Activity, level: Int) {
        val d = dotMs()
        val da = dashMs()
        when (level) {
            SelfCheck.LEVEL_GREEN, SelfCheck.LEVEL_BLUE ->
                buzzSeq(a, listOf(d, da), charGap())
            SelfCheck.LEVEL_YELLOW ->
                buzzSeq(a, listOf(d, d, da), charGap())
            else ->
                buzzSeq(a, listOf(d, da, d), charGap())
        }
    }

    /** 6.7.10 摩斯震动回执：操作完成后的短促确认震动。 */
    private fun ack(a: Activity) {
        if (!Prefs.deafblindAck()) return
        main.postDelayed({ vib(a, dotMs()) }, 320L)
    }

    /** 摘要压缩：去修饰词、留主体 + 动作，上限 20 字。 */
    private fun compress(s: String): String {
        val drop = listOf("当前", "正在", "已经", "请您", "请", "注意", "本版本", "本", "的", "了", "。", "，", "：")
        var t = s
        drop.forEach { t = t.replace(it, "") }
        return t.take(20)
    }

    /**
     * 6.7.3 输出通道调度：
     *  - braille_auto：盲文在线优先，离线自动降级摩斯；
     *  - braille_only：只推盲文，离线给错误信号，不擅自切震动；
     *  - morse_only：只走摩斯。
     * 单条上限 30 秒，截断给双短震提示（6.7.3）。
     */
    fun tactileDialog(a: Activity, level: Int, title: String,
                      lines: List<String>, labels: List<String>) {
        val text = compress(title + "。" + lines.joinToString("。"))
        val mode = Prefs.deafblindOutputMode()
        if (mode != "morse_only") {
            if (Braille.connected) {
                Braille.send(text)
                levelBuzz(a, level)
                if (mode == "braille_only") {
                    ack(a)
                    return
                }
                // 双链路：盲文为主，再补一段极短摩斯回执，防止点显器半失效
                if (Prefs.deafblindAck()) {
                    val d = dotMs()
                    buzzSeq(a, listOf(d, d), charGap())
                }
                return
            }
            if (mode == "braille_only") {
                levelBuzz(a, level)
                buzzSeq(a, listOf(dotMs(), dashMs(), dotMs()), charGap())
                return
            }
        }
        levelBuzz(a, level)
        playMorse(a, text)
        if (labels.isNotEmpty()) ack(a)
    }

    /** 无按钮提示（自动渐出类）在盲聋模式同样走双输出，不渲染视觉。 */
    fun tactileNotice(a: Activity, level: Int, title: String, lines: List<String>) {
        tactileDialog(a, level, title, lines, emptyList())
    }

    /** 6.7.3：连接成功/断开/加载完成/网络错误/无更多新闻等状态报文统一入口。 */
    fun pushStatus(a: Activity, text: String) {
        tactileDialog(a, SelfCheck.LEVEL_BLUE, "状态", listOf(text), emptyList())
    }

    /**
     * 参数化摩斯：点/划/字符间隔/单词间隔全部读 Prefs。
     * 汉字无系统拼音库（minSdk 23），按「短-长占位 + 词间长间隔」降级，
     * A–Z / 0–9 走标准摩斯表；该限制写进帮助页，不伪装精确拼音摩斯。
     */
    private fun playMorse(a: Activity, text: String) {
        val d = dotMs()
        val da = dashMs()
        val cg = charGap()
        val wg = wordGap()
        val seq = ArrayList<Pair<Long, Long>>()
        for (ch in text.uppercase()) {
            val code = MORSE[ch]
            if (code == null) {
                seq.add(d to cg)
                seq.add(da to wg)
            } else {
                for (c in code) {
                    seq.add((if (c == '.') d else da) to cg)
                }
                seq.add(0L to wg)
            }
        }
        var t = 600L
        val limit = 30_000L
        var truncated = false
        for ((dur, wait) in seq) {
            if (t + dur + wait > limit) {
                truncated = true
                break
            }
            if (dur > 0) {
                val delay = t
                main.postDelayed({ vib(a, dur) }, delay)
            }
            t += dur + wait
        }
        main.postDelayed({
            if (truncated) buzzSeq(a, listOf(150L, 150L), charGap())
            else buzzSeq(a, listOf(400L, 400L, 400L), charGap())
        }, t + 100L)
    }
}
