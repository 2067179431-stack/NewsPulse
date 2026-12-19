package com.newspulse.classic

import android.animation.Animator
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 直播详情页（v22 重做）。
 *
 * 用户定稿的字段顺序：
 *   频道名
 *   当前状态：可用 / 不可用       ← 网络允许 + 真检测到音视频流
 *   连接方式：内网 / 非内网         ← NetEnv 判定，只认 WiFi 内网 / WAPI 内网 / VPN 内网
 *   --------------
 *   状态情况：直播中 / 未连接 / 未开播 / 停机检修（四类分别判）
 *   连接状态：X 毫秒 · 首字节 X 毫秒
 *   --------------
 *   在本应用内打开 / 用其他应用打开 / 重新检测
 *
 * 「在本应用内打开」重新设计成两套 UI：广播流（节目单时间轴 + 收听）与
 * 视频流（16:9 预览 + 播放三角 + 观看），进入 PlayerActivity 后也各用一套。
 *
 * 网络口径：直播源没有添加外网访问，只有 WiFi 内网、WAPI 内网、VPN 内网可用；
 * WiFi 外网 / 移动数据 / 无网络一律禁用播放并弹 8091 报错弹窗。
 */
class LiveDetailActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var running = false
    private var ch: LiveSources.Channel? = null
    private var env = NetEnv.State(
        NetEnv.Type.NONE, false, false, false, false, "尚未检测"
    )
    private var probeResult = LiveProbe.Result(LiveProbe.State.CHECKING, "正在判定网络…")
    private var playUrl = ""
    private val anims = mutableListOf<Animator>()

    private var statusText: TextView? = null
    private var connText: TextView? = null
    private var netText: TextView? = null
    private var netNote: TextView? = null
    private var stateText: TextView? = null
    private var stateNote: TextView? = null
    private var rttText: TextView? = null
    private var innerBtn: TextView? = null
    private var innerHint: TextView? = null
    private var outerBtn: TextView? = null

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (playUrl.isNotBlank() && env.canPlay) {
                Intranet.measure(playUrl) { r ->
                    if (!running) return@measure
                    val t = rttText ?: return@measure
                    if (!r.ok) {
                        Motion.swap(t, "连接  — ms  ·  首字节  —", 0xFFEF5350.toInt())
                    } else {
                        val fb = if (r.firstByteMs >= 0) "${r.firstByteMs} ms" else "—"
                        val warn = r.connectMs > 300L || r.firstByteMs > 800L
                        Motion.swap(
                            t, "连接  ${r.connectMs} ms  ·  首字节  $fb",
                            if (warn) Ui.ORANGE else Ui.GREEN
                        )
                    }
                }
            } else {
                rttText?.let { Motion.swap(it, "连接  — ms  ·  首字节  —", Ui.SUB) }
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
        // v1.0 2.2：长辈模式直播详情整套重做（状态文字行 / 延迟大字 / 三按钮竖排 / 去波形）
        if (A11y.elderLayout()) {
            val v = ElderPages.liveDetail(this, c, { openInner() }, { openOuter() })
            setContentView(v)
            return
        }
        val root = build(c)
        setContentView(root)
        Ui.enterPage(root)
        running = true
        main.post(tick)
        recheck()
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(tick)
        Motion.killAll(anims)
        super.onDestroy()
    }

    /** 重新检测 = 重判网络环境 + 重拉开播检测；延迟由 tick 单独每 2 秒刷。 */
    private fun recheck() {
        Motion.killAll(anims)
        probeResult = LiveProbe.Result(LiveProbe.State.CHECKING, "正在判定网络…")
        render()
        NetEnv.detect(this) { st ->
            if (!running) return@detect
            env = st
            val c = ch
            playUrl = if (st.canPlay && c != null && c.enabled) c.lanUrl else ""
            when {
                !st.canPlay -> {
                    probeResult = LiveProbe.Result(LiveProbe.State.UNREACHABLE, st.blockReason)
                    A11y.announce(statusText, Talk.liveDisconnected())
                    render()
                }
                playUrl.isBlank() -> {
                    probeResult = LiveProbe.Result(LiveProbe.State.OFFLINE, "该频道暂未接入")
                    render()
                }
                else -> {
                    probeResult = LiveProbe.Result(LiveProbe.State.CHECKING, "正在检测直播流…")
                    render()
                    stateText?.let { anims += Motion.breathe(it, 1100L) }
                    LiveProbe.check(playUrl) { r ->
                        if (running) {
                            probeResult = r
                            render()
                            if (r.live && playUrl.isNotBlank()) {
                                // LiveProbe.Result 不带延迟，重连延迟由 Intranet 实测后播报
                                Intranet.measure(playUrl) { m ->
                                    if (running && m.ok)
                                        A11y.announce(statusText,
                                            Talk.liveReconnected(m.connectMs.toInt()))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun render() {
        val c = ch ?: return
        val checking = probeResult.state == LiveProbe.State.CHECKING
        if (!checking) {
            Motion.killAll(anims)
            stateText?.alpha = 1f
        }
        val available = env.canPlay && c.enabled &&
            playUrl.isNotBlank() && probeResult.live

        statusText?.let {
            Motion.swap(
                it, "当前状态：${if (available) "可用" else "不可用"}",
                if (available) Ui.GREEN else Ui.ORANGE
            )
        }
        connText?.let {
            Motion.swap(
                it, "连接方式：${env.connectLabel}",
                if (env.canPlay) Ui.GREEN else Ui.SUB
            )
        }
        netText?.let {
            Motion.swap(
                it, "网络情况：${env.label}",
                if (env.canPlay) Ui.GREEN else Ui.ORANGE
            )
        }
        netNote?.text = env.note +
            if (env.canPlay) "" else "  ·  " + env.blockReason

        // v3.2：四类分开判。网络层不通 = 未连接；网通了没节目 = 未开播；
        // 网通但源端维护 = 停机检修；源可达且有分片 = 直播中。
        val noLink = !env.canPlay && !env.lanReachable
        val stateLabel = when {
            noLink -> "未连接"
            probeResult.state == LiveProbe.State.LIVE -> "直播中"
            probeResult.state == LiveProbe.State.OFFLINE -> "未开播"
            probeResult.state == LiveProbe.State.UNREACHABLE -> "停机检修"
            else -> "检测中…"
        }
        stateText?.let {
            if (checking) {
                it.text = "状态情况：$stateLabel"
                it.setTextColor(Ui.SUB)
            } else {
                Motion.swap(it, "状态情况：$stateLabel", when {
                    noLink -> Ui.WARN
                    probeResult.state == LiveProbe.State.LIVE -> Ui.OK
                    probeResult.state == LiveProbe.State.OFFLINE -> Ui.SUB
                    else -> Ui.DANGER
                })
            }
        }
        stateNote?.text = probeResult.note

        val a = if (available) 1f else 0.55f
        innerBtn?.let { Motion.fadeTo(it, a) }
        outerBtn?.let { Motion.fadeTo(it, a) }
        innerHint?.text = when {
            !env.canPlay -> env.blockReason
            !c.enabled -> "该频道暂未接入"
            !probeResult.live -> "检测到可播放的音视频流后，才建议在本应用内打开"
            c.kind == LiveSources.Kind.AUDIO -> "广播流 · 节目单时间轴，支持暂停与后台收听"
            else -> "视频流 · 内置 16:9 画面播放器，系统 HLS 解码"
        }
    }

    private fun build(ch: LiveSources.Channel): View {
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(V4.topBar(c, "直播详情", { finish() }))

        val body = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24)) }

        // ① 频道名 / 当前状态 / 连接方式 / 网络情况
        val info = V4.card(c, 16)
        info.addView(Ui.text(c, ch.name, 20f, Ui.TEXT, true))
        info.addView(Ui.text(c, "${ch.typeLabel()} · M3U8 · 内网平台播出", 12f, Ui.SUB))
        info.addView(Ui.divider(c))
        statusText = Ui.text(c, "当前状态：检测中…", 14f, Ui.SUB, true)
        connText = Ui.text(c, "连接方式：—", 13f, Ui.SUB)
        netText = Ui.text(c, "网络情况：—", 13f, Ui.SUB)
        netNote = Ui.text(c, env.note, 11f, Ui.SUB)
        info.addView(statusText)
        info.addView(connText)
        info.addView(netText)
        info.addView(netNote)
        A11y.tag(statusText!!, Talk.liveState("检测中"))
        info.addView(Ui.text(
            c, "地址  ${if (ch.lanUrl.isBlank()) "—" else ch.lanUrl}", 10f, Ui.SUB
        ))
        body.addView(info)

        // ② 状态情况
        body.addView(Ui.section(c, "状态情况"))
        val stateCard = V4.card(c, 14)
        stateText = Ui.text(c, "状态情况：检测中…", 16f, Ui.SUB, true)
        stateNote = Ui.text(c, "正在判定网络…", 11f, Ui.SUB)
        stateCard.addView(stateText)
        stateCard.addView(stateNote)
        stateCard.addView(Ui.text(
            c, "真拉取 m3u8 与音视频分片，能放出内容才算在播", 10f, Ui.SUB
        ))
        body.addView(stateCard)

        // ③ 连接状态（握手 / 首字节）
        body.addView(Ui.section(c, "连接状态"))
        val rttCard = V4.card(c, 14)
        rttText = Ui.text(c, "连接  — ms  ·  首字节  —", 16f, Ui.GREEN, true)
        rttCard.addView(rttText)
        rttCard.addView(Ui.text(
            c, "每 2 秒刷新 · TCP 握手与首字节分别计时，不复用连接池", 10f, Ui.SUB
        ))
        body.addView(rttCard)

        // ④ 在本应用内打开：广播流 / 视频流两套 UI
        body.addView(Ui.section(c, "在本应用内打开"))
        val openCard = V4.card(c, 14)
        if (ch.kind == LiveSources.Kind.AUDIO) buildAudioUi(c, openCard)
        else buildVideoUi(c, openCard)
        body.addView(openCard)

        // ⑤ 三个操作
        outerBtn = V4.outlineButton(c, "用其他应用打开") { openOuter() }
        outerBtn?.let { A11y.tag(it, Talk.btnExternal()) }
        outerBtn?.let {
            it.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 6)) }
            it.gravity = Gravity.CENTER
            body.addView(it)
        }
        val recheck = V4.primaryButton(c, "重新检测") { recheck() }
        A11y.tag(recheck, Talk.btnRecheck(env.canPlay))
        recheck.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
        ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 6)) }
        recheck.gravity = Gravity.CENTER
        body.addView(recheck)
        body.addView(Ui.text(
            c, "仅支持 WiFi 内网 / WAPI 内网 / VPN 内网 · 直播源未开放外网访问",
            10f, Ui.SUB, false, Gravity.CENTER
        ))

        root.addView(Ui.scroll(c, body))
        A11y.announce(root, Talk.liveEnter(ch.name, "检测中", "检测中", 0))
        if (ch.kind == LiveSources.Kind.AUDIO) A11y.announce(root, Talk.audioNoVideo())
        return root
    }

    /**
     * v3.2 广播流入口：撤掉圆形唱片和 16 根静态波形柱（用户反复说这块不对）。
     * 按定稿 B 方案 —— 广播是「听节目」，主体就是节目单时间轴，播放控制贴底。
     */
    private fun buildAudioUi(c: Context, box: LinearLayout) {
        box.addView(Ui.text(c, "广播流", 20f, Ui.TEXT, true))
        box.addView(Ui.text(c, "仅音频 · M3U8 / AAC · 无视频画面", 12f, Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 4), 0, Ui.dp(c, 12))
            layoutParams = lp
        })

        // 节目单时间轴：纯文字卡片，不画任何装饰图形
        val epg = Ui.vertical(c).apply {
            background = Ui.rounded(Ui.surface, Ui.DIVIDER, 14, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, Ui.dp(c, 12))
            layoutParams = lp
        }
        // 4.0.13：按当前频道取节目单，不再用全局「最后看的频道」串台；去除假的「同步」入口。
        val channel = ch
        val sched = if (channel != null) Epg.forChannel(channel.id, channel.name) else Epg.NONE
        val hasEpg = sched !== Epg.NONE
        epg.addView(Ui.text(c, Res.s("epg_title", "节目单 · 现在"), 12f, Ui.SUB, true))
        epg.addView(Ui.text(c, if (hasEpg) sched.now else "本频道暂无节目单",
            16f, Ui.TEXT, true).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 6), 0, 0)
            layoutParams = lp
        })
        epg.addView(Ui.text(c, "实时流 · 不显示进度", 11f, Ui.MUTED).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 4), 0, Ui.dp(c, 10))
            layoutParams = lp
        })
        epg.addView(Ui.divider(c))
        epg.addView(Ui.text(c, if (hasEpg) sched.next
            else Res.s("epg_next", "本频道暂无节目单"), 13f, Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 10), 0, 0)
            layoutParams = lp
        })
        epg.addView(Ui.text(c, if (hasEpg)
            "${sched.source}节目单 · 全天 ${sched.all.size} 档"
            else "当前频道未配置节目单", 12f, Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 6), 0, 0)
            layoutParams = lp
        })
        A11y.tag(epg, (if (channel != null) Epg.describe(channel.id, channel.name) else "节目单。本频道暂无节目单。") +
            "当前频道正在收听。")
        box.addView(epg)

        addInnerButton(c, box, "▶  在本应用内收听")
    }

    /** 视频流入口：16:9 预览框 + 播放三角 + 观看按钮。 */
    private fun buildVideoUi(c: Context, box: LinearLayout) {
        val preview = FrameLayout(c).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF111827.toInt(), 0xFF312E81.toInt())
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 150)
            )
        }
        preview.addView(
            Ui.text(c, "▶", 34f, Ui.WHITE, true, Gravity.CENTER),
            FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        val tag = Ui.text(c, "VIDEO / HLS", 10f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3))
            // v3.8.13：黑色小底块取消
            background = null
            setShadowLayer(3f, 0f, 1f, 0xFF000000.toInt())
        }
        preview.addView(
            tag,
            FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, Ui.dp(c, 8), Ui.dp(c, 8)) }
        )
        preview.isClickable = true
        preview.isFocusable = true
        preview.contentDescription = "视频预览，双击在本应用内观看"
        preview.setOnClickListener { openInner() }
        box.addView(preview)
        box.addView(Ui.text(c, "▣  视频流 · 16:9 画面", 15f, Ui.TEXT, true).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 8), 0, 0)
            layoutParams = lp
        })
        box.addView(Ui.text(
            c, "系统 HLS 解码 · 画面异常会自动重建解码", 11f, Ui.SUB
        ))
        addInnerButton(c, box, "▶  在本应用内观看")
    }

    private fun addInnerButton(c: Context, box: LinearLayout, label: String) {
        innerBtn = Ui.button(c, label) { openInner() }
        innerBtn?.let {
            it.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(0, Ui.dp(c, 10), 0, Ui.dp(c, 4)) }
            it.gravity = Gravity.CENTER
            box.addView(it)
        }
        innerHint = Ui.text(c, "正在判定网络…", 10f, Ui.SUB, false, Gravity.CENTER)
        box.addView(innerHint)
    }

    private fun openInner() {
        val c = ch ?: return
        if (!env.canPlay || playUrl.isBlank()) {
            ErrorDialogs.networkBlocked(this, env)
            return
        }
        val i = Intent(this, PlayerActivity::class.java)
        i.putExtra("url", playUrl)
        i.putExtra("name", c.name)
        i.putExtra("audio", c.kind == LiveSources.Kind.AUDIO)
        i.putExtra("stream", c.kindTag())
        i.putExtra("channel_id", c.id)
        startActivity(i)
    }

    private fun openOuter() {
        val c = ch ?: return
        if (!env.canPlay || playUrl.isBlank()) {
            ErrorDialogs.networkBlocked(this, env)
            return
        }
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(
                Uri.parse(playUrl),
                if (c.kind == LiveSources.Kind.AUDIO) "audio/*" else "video/*"
            )
            startActivity(i)
        } catch (_: Exception) {
            ErrorDialogs.show(
                this, ErrorDialogs.E_SERVER, "没有可打开的应用",
                "本机没有能播放该直播流的外部应用，请用「在本应用内打开」。"
            )
        }
    }
}
