package com.newspulse.classic

import android.animation.Animator
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 直播详情页：点卡片直接进，不走「查看更多 → 完整列表」。
 *
 * v18 修正：
 *  - 开播检测用 LiveProbe 真拉 m3u8 + 分片，没开播明确显示「未开播」，不再假装在播；
 *  - 两个播放选项：应用内打开（PlayerActivity）/ 用其他应用打开；
 *  - 延迟改成「TCP 握手 RTT + 首字节 TTFB」两项真实值，不再用复用连接的假 HEAD。
 */
class LiveDetailActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private var measureUrl = ""
    private var ch: LiveSources.Channel? = null
    private var resolved: Intranet.Resolved = Intranet.Resolved("", false, false, "")
    private var rttText: TextView? = null
    private var stateText: TextView? = null
    private var innerBtn: TextView? = null
    private var outerBtn: TextView? = null
    private val anims = mutableListOf<Animator>()

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            Intranet.measure(measureUrl) { r ->
                if (running) {
                    val t = rttText
                    if (t != null) {
                        if (!r.ok) {
                            Motion.swap(t, "TCP 握手  — ms · 首字节 — · 端点不可达",
                                0xFFEF5350.toInt())
                        } else {
                            val fb = if (r.firstByteMs >= 0) "${r.firstByteMs} ms" else "—"
                            val warn = r.connectMs > 300L || r.firstByteMs > 800L
                            Motion.swap(t, "TCP 握手  ${r.connectMs} ms  ·  首字节  $fb",
                                if (warn) Ui.ORANGE else Ui.GREEN)
                        }
                    }
                }
            }
            main.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        val id = intent.getStringExtra("channel_id").orEmpty()
        val c = LiveSources.byId(id)
        if (c == null) { finish(); return }
        ch = c
        resolved = LiveSources.resolve(this, c!!)
        measureUrl = resolved.url
        setContentView(build(c!!))
        running = true
        main.post(tick)
        probeLive()
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(tick)
        Motion.killAll(anims)
        super.onDestroy()
    }

    private fun probeLive() {
        Motion.killAll(anims)
        val c = ch ?: return
        if (!c.enabled || measureUrl.isBlank()) {
            applyState(LiveProbe.Result(LiveProbe.State.UNREACHABLE, "暂未接入"))
            return
        }
        applyState(LiveProbe.Result(LiveProbe.State.CHECKING, "正在检测直播流…"))
        stateText?.let { anims += Motion.breathe(it, 1100L) }
        LiveProbe.check(measureUrl) { r ->
            if (running) applyState(r)
        }
    }

    private fun applyState(r: LiveProbe.Result) {
        val c = ch ?: return
        val checking = r.state == LiveProbe.State.CHECKING
        if (!checking) {
            Motion.killAll(anims)
            stateText?.alpha = 1f
        }
        val label = "${r.label()}  ·  ${r.note}"
        if (checking) {
            // 检测态由 breathe 单独驱动 alpha，这里只换字，避免两套动画抢同一属性
            stateText?.text = label
            stateText?.setTextColor(Ui.SUB)
        } else {
            stateText?.let {
                Motion.swap(it, label, when (r.state) {
                    LiveProbe.State.LIVE -> Ui.GREEN
                    LiveProbe.State.OFFLINE -> Ui.ORANGE
                    LiveProbe.State.UNREACHABLE -> 0xFFEF5350.toInt()
                    else -> Ui.SUB
                })
            }
        }
        val can = r.live && resolved.url.isNotBlank()
        innerBtn?.isEnabled = can
        outerBtn?.isEnabled = can
        val a = if (can) 1f else 0.45f
        innerBtn?.let {
            Motion.swap(it,
                if (can) "在本应用内播放"
                else "在本应用内播放" + if (checking) "（检测中）" else "（未开播）",
                endAlpha = a)
        }
        outerBtn?.let { Motion.fadeTo(it, a) }
    }

    private fun build(ch: LiveSources.Channel): View {
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.WINDOW) }
        root.addView(Ui.horizontal(c).apply {
            setBackgroundColor(Ui.BRAND)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14))
            addView(Ui.text(c, "‹  返回", 15f, Ui.WHITE, true).apply {
                setOnClickListener { finish() }
            })
            addView(Ui.text(c, "直播详情", 16f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })

        val body = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24)) }
        val card = Ui.card(c, 16)
        card.addView(Ui.text(c, ch.name, 20f, Ui.TEXT, true))
        card.addView(Ui.text(c, ch.typeLabel() + " · M3U8 · 内网平台播出", 12f, Ui.SUB))
        card.addView(Ui.divider(c))
        card.addView(Ui.text(c, "当前端点  ${if (resolved.ok) "可达" else "不可用"}", 13f,
            if (resolved.ok) Ui.GREEN else Ui.ORANGE))
        card.addView(Ui.text(c, resolved.note, 12f, Ui.SUB))
        card.addView(Ui.text(c, "地址  ${if (resolved.url.isBlank()) "—" else resolved.url}", 11f, Ui.SUB))
        body.addView(card)

        body.addView(Ui.section(c, "播出状态"))
        val stateCard = Ui.card(c, 12)
        stateText = Ui.text(c, "正在检测直播流…", 14f, Ui.SUB, true)
        stateCard.addView(stateText)
        stateCard.addView(Ui.text(
            c, "真拉取 m3u8 与音视频分片，能放出内容才算在播", 11f, Ui.SUB))
        body.addView(stateCard)

        body.addView(Ui.section(c, "连接延迟"))
        val rttCard = Ui.card(c, 12)
        rttText = Ui.text(c, "TCP 握手  … ms", 16f, Ui.GREEN, true)
        rttCard.addView(rttText)
        rttCard.addView(Ui.text(
            c, "每 2 秒刷新 · 裸 Socket 新连接握手 + 独立请求首字节，不复用连接池", 11f, Ui.SUB))
        body.addView(rttCard)

        if (ch.enabled) {
            innerBtn = Ui.button(c, "在本应用内播放") { openInner(ch) }
            outerBtn = Ui.button(c, "用其他应用打开") { openOuter(ch) }
            listOf(innerBtn!!, outerBtn!!).forEach { b ->
                b.isEnabled = false
                b.alpha = 0.45f
                b.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
                ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 6)) }
                b.gravity = Gravity.CENTER
                body.addView(b)
            }
            body.addView(Ui.text(c, "仅在检测到真实音视频流后可点击", 11f, Ui.SUB).apply {
                gravity = Gravity.CENTER
            })
            body.addView(Ui.button(c, "重新检测") { probeLive() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 42)
                ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 6)) }
                gravity = Gravity.CENTER
            })
        } else {
            body.addView(Ui.text(c, "该频道暂未接入", 13f, Ui.SUB).apply {
                gravity = Gravity.CENTER
            })
        }
        root.addView(Ui.scroll(c, body))
        return root
    }

    private fun openInner(ch: LiveSources.Channel) {
        if (resolved.url.isBlank()) return
        val i = Intent(this, PlayerActivity::class.java)
        i.putExtra("url", resolved.url)
        i.putExtra("name", ch.name)
        i.putExtra("audio", ch.kind == LiveSources.Kind.AUDIO)
        startActivity(i)
    }

    private fun openOuter(ch: LiveSources.Channel) {
        if (resolved.url.isBlank()) return
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.parse(resolved.url),
                if (ch.kind == LiveSources.Kind.AUDIO) "audio/*" else "video/*")
            startActivity(i)
        } catch (_: Exception) { }
    }
}
