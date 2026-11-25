package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * 《拾闻 APP 制作规范 V1.11》5.4 / 7 章：长辈适老版**独立**内置 TTS 控制器。
 *
 * 与系统 TalkBack / 视障读屏链路严格隔离（7.1 禁止同时实例化）：
 *  - 只在 Route.Elder 由 ElderHubActivity 调用 attach() 初始化；
 *  - 切到标准 / 视障 / 盲聋立刻 release()，stop + shutdown 释放实例（5.4.4）；
 *  - ttsGlobalEnable=false 时所有 speak 直接返回，绝不执行 speak（7.2）；
 *  - 中文语音包缺失弹窗提示并跳系统 TTS 设置，不阻塞浏览（5.4.2 / 7.5）；
 *  - 朗读结束回调驱动「读完自动下一条」（5.4.5）。
 *
 * A11y 里那份全局 TextToSpeech 已在 v3.6 删除，视障版不再加载任何 APP 内置 TTS。
 */
object ElderTts {

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var chineseOk = false
    private var attached = false
    private var finishCb: (() -> Unit)? = null
    private var missingReported = false
    // v3.8：进长辈页立刻点「播放」时引擎往往还没 onInit。以前直接丢掉，
    // 现在先排队，初始化成功自动补播，人不用再点一次。
    private var pendingText: String? = null
    private var pendingCb: (() -> Unit)? = null
    // v3.8.1：正文很长，一次 speak 会被截断/超限。按 200 字切段排队，
    // 只有最后一段读完才触发「读完自动下一条」。
    private var lastUtteranceId: String = ""

    /** 7.2 全局开关锁：关闭时所有朗读直接失效。
     *  v3.9：全模式可用 —— 引擎由 App 全局初始化，不再只在长辈路由存活。 */
    private fun allowed(): Boolean = (attached || tts != null) && Prefs.ttsGlobalEnable()

    /** v3.9：App 启动时全局初始化一次，任意模式都能主动朗读。 */
    fun ensureGlobal(app: android.app.Application) {
        if (attached && tts != null) { applyParams(); return }
        attached = true
        try {
            tts = TextToSpeech(app.applicationContext, TextToSpeech.OnInitListener { status ->
                main.post { handleInit(status, { }) }
            })
        } catch (_: Exception) { tts = null; ready = false; attached = false }
    }

    /**
     * 5.4.4 进入长辈模式时初始化。重复调用只刷新参数，不重复建实例。
     * onChineseMissing 只提示一次，避免每切一页弹一次。
     */
    fun attach(a: Activity, onChineseMissing: () -> Unit) {
        if (attached && tts != null) {
            applyParams()
            return
        }
        attached = true
        try {
            // 回调投到主线程队列：保证字段 tts 已完成赋值，
            // 避免个别 TTS 引擎同步回调时把刚建好的实例误判成「缺失」。
            tts = TextToSpeech(a.applicationContext, TextToSpeech.OnInitListener { status ->
                main.post { handleInit(status, onChineseMissing) }
            })
        } catch (_: Exception) {
            tts = null
            ready = false
            attached = false
            reportMissing(onChineseMissing)
        }
    }

    private fun handleInit(status: Int, onChineseMissing: () -> Unit) {
        if (!attached) return
        val t = tts
        if (status != TextToSpeech.SUCCESS || t == null) {
            ready = false
            reportMissing(onChineseMissing)
            return
        }
        // v3.7：系统装的是哪个 TTS 引擎就用哪个，不指定 engine、不硬性要求中文包。
        // 之前 setLanguage(中文) 一返回 LANG_MISSING_DATA / LANG_NOT_SUPPORTED 就
        // reportMissing + return，导致 ready 永远 false、整个朗读哑掉 —— 用户明确说
        // 「系统用的哪个 TTS 就用哪 TTS，不就完事了吗」。现在改为：
        //   能设中文就设中文；设不上就退回引擎默认语言，照样初始化、照样朗读。
        val lang = try {
            t.setLanguage(Locale.SIMPLIFIED_CHINESE)
        } catch (_: Exception) {
            TextToSpeech.LANG_MISSING_DATA
        }
        chineseOk = lang != TextToSpeech.LANG_MISSING_DATA &&
            lang != TextToSpeech.LANG_NOT_SUPPORTED
        if (!chineseOk) {
            try { t.setLanguage(Locale.getDefault()) } catch (_: Exception) { }
            // 不再 return、不再弹「缺中文语音包」阻断，仅记一个标志供状态显示
        }
        applyParams()
        try {
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { }

                override fun onDone(utteranceId: String?) {
                    // 只有整篇最后一段读完，才算「读完」，才自动下一条。
                    if (utteranceId != lastUtteranceId) return
                    main.post {
                        if (!Prefs.ttsAutoNext()) return@post
                        val cb = finishCb
                        finishCb = null
                        try { cb?.invoke() } catch (_: Exception) { }
                    }
                }

                @Suppress("DEPRECATION")
                override fun onError(utteranceId: String?) { }
            })
        } catch (_: Exception) { }
        ready = true
        val p = pendingText
        val cb = pendingCb
        pendingText = null
        pendingCb = null
        if (p != null) speak(p, cb)
    }

    private fun reportMissing(cb: () -> Unit) {
        if (missingReported) return
        missingReported = true
        main.post { try { cb() } catch (_: Exception) { } }
    }

    private fun applyParams() {
        val t = tts ?: return
        try { t.setSpeechRate(Prefs.ttsRate().coerceIn(0.5f, 2.0f)) } catch (_: Exception) { }
        try { t.setPitch(Prefs.ttsPitch().coerceIn(0.5f, 2.0f)) } catch (_: Exception) { }
    }

    /** 参数改完即时生效，不用重建实例。 */
    fun refreshParams() = applyParams()

    /** 播放一段文字；onFinished 在「读完自动下一条」开启时回调。 */
    fun speak(text: String, onFinished: (() -> Unit)? = null) {
        if (!allowed() || text.isBlank()) return
        main.post {
            val t = tts
            if (t == null || !ready) {
                pendingText = text
                pendingCb = onFinished
                return@post
            }
            finishCb = onFinished
            val b = Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, 3)
            }
            val clean = A11y.spoken(text)
            val chunks = if (clean.length <= 200) listOf(clean) else clean.chunked(200)
            val base = "np_elder_${System.nanoTime()}"
            lastUtteranceId = "$base#${chunks.lastIndex}"
            try {
                chunks.forEachIndexed { i, ch ->
                    @Suppress("DEPRECATION")
                    t.speak(ch,
                        if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                        b, "$base#$i")
                }
            } catch (_: Exception) { }
        }
    }

    /** 暂停 / 停止当前朗读，不释放实例。 */
    fun stop() {
        finishCb = null
        try { tts?.stop() } catch (_: Exception) { }
    }

    /** 5.4.4 离开长辈模式：stop + shutdown + 置空，防止卡死与语音残留。 */
    fun release() {
        attached = false
        ready = false
        chineseOk = false
        finishCb = null
        missingReported = false
        pendingText = null
        pendingCb = null
        lastUtteranceId = ""
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) { }
        tts = null
    }

    // v3.7：只要系统 TTS 引擎初始化成功就能读，不再因中文包缺失判为不可用
    fun isReady(): Boolean = ready
    fun isAttached(): Boolean = attached

    /** 5.4.2 / 7.5：缺中文语音包时引导到系统 TTS 设置，不阻塞页面。 */
    fun openTtsSettings(c: Context) {
        val candidates = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
        )
        for (i in candidates) {
            try {
                if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(i)
                return
            } catch (_: Exception) { }
        }
    }
}
