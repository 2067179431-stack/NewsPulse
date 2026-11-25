package com.newspulse.classic

import android.animation.Animator
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaCodecList
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 内嵌播放页（v2.7 · 单页双形态）。
 *
 * 音频流 / 视频流共用同一套页面骨架，只换中间主体与控制文案：
 *  - 广播流：节目单时间轴为主体，无唱片、无波形柱、无进度条
 *  - 视频流：16:9 TextureView 画面 + LIVE + 观看
 *
 * 【硬解「只有声音没画面」修复说明】
 * 旧实现用 VideoView 且给它 setBackgroundColor(BLACK)。VideoView 继承 SurfaceView，
 * 视频 surface 是在窗口上「打洞」显示的，View 自己再画一层不透明背景就会把洞盖住 →
 * 音频照常解码、画面全黑。这一版：
 *  1) 换成 TextureView：普通 View，走正常合成，不存在打洞被遮挡；
 *  2) 黑底放在父容器，TextureView 自身不设任何 background；
 *  3) 必须等 onSurfaceTextureAvailable 拿到 Surface 才 setSurface + prepareAsync，
 *     杜绝「surface 还没好就开始播」；
 *  4) setVideoScalingMode + 视频宽高监听，保证画面尺寸有效；
 *  5) 渲染看门狗：prepare 后 6 秒仍没收到 MEDIA_INFO_VIDEO_RENDERING_START，
 *     判为硬解未输出画面 → 自动重建一次 → 仍失败则明确给出解码器探测原因，
 *     并高亮「用其他应用打开」。
 *
 * 不新增任何三方依赖，仍是系统 MediaPlayer / 系统 HLS。
 */
class PlayerActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var texture: TextureView? = null
    private var surface: Surface? = null
    private var surfaceReady = false
    private var status: TextView? = null
    private var hintBar: TextView? = null
    /** v3.8.15：报错提示条几秒后自动渐出，重复显示时取消上一次计时。 */
    private var hintDismiss: Runnable? = null
    private var playBtn: TextView? = null
    private var bufferRow: TextView? = null
    private var liveTag: View? = null
    private var disc: View? = null
    private var playing = false
    private var prepared = false
    private var buffering = false
    private var audio = false
    private var url = ""
    private var name = ""

    private var renderWatchdog: Runnable? = null
    private var videoRendered = false
    private var retryCount = 0
    private var codecNote = ""
    private var videoW = 0
    private var videoH = 0
    /** v3.8.12：已设置的 SurfaceTexture buffer 尺寸，用于幂等判断。 */
    private var bufW = 0
    private var bufH = 0

    // v3.5：全屏 / 横竖屏切换
    private var pageRoot: LinearLayout? = null
    private var videoWrap: FrameLayout? = null
    /** v3.8.6：全屏控制层（顶部频道条 + 底部播放条），不再是孤零零一枚退出键。 */
    private var fsChrome: FrameLayout? = null
    private var fsPlayBtn: TextView? = null
    private var pagePad: IntArray? = null
    /** v3.8.9：全屏控制条自动淡出的计时，退出全屏必须撤掉。 */
    private var fsHideTimer: Runnable? = null
    /** v3.8.11：全屏前各行的显示状态，退出时原样还原，不把隐藏行全点亮。 */
    private var pageVisibility: IntArray? = null
    private var fullscreen = false
    private var channelId = ""
    /** v3.7：normal / elder / blind —— 长辈与视障各自用独立播放页 UI。 */
    private var uiMode = "normal"

    private val playAnims = mutableListOf<Animator>()
    private val bufAnims = mutableListOf<Animator>()
    private val waveBars = mutableListOf<View>()
    /** v3.8.8：通知栏远程关停时同步本页状态；onDestroy 里解注册防泄漏。 */
    private var remoteStopCb: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        url = intent.getStringExtra("url").orEmpty()
        audio = intent.getBooleanExtra("audio", false)
        name = intent.getStringExtra("name").orEmpty()
        channelId = intent.getStringExtra("channel_id").orEmpty()
        uiMode = intent.getStringExtra("ui_mode").orEmpty().ifBlank { "normal" }
        Prefs.setLastChannel(channelId, name)
        val stream = intent.getStringExtra("stream").orEmpty()
        if (stream == "audio") audio = true
        if (stream == "video") audio = false
        if (url.isBlank()) { finish(); return }
        // 非全屏时仍固定竖屏；全屏按钮再切横屏
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // v3.5：Android 13+ 通知权限，后台播放/媒体控制需要
        Notify.ensurePermission(this)
        // v3.8.10：视频播放页持续亮屏，不再跟系统休眠设置走。
        // 只对视频生效；广播收听页不设这个标志，锁屏熄屏后声音继续。
        if (!audio) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        codecNote = probeCodecs()
        val root = build()
        setContentView(root)
        // 新播放页顶栏已去掉品牌色条，状态栏跟着页面底色走：浅底深字 / 深底白字
        applyStatusBarTheme()
        Ui.enterPage(root)

        // v3.8.8：从后台回到页面，先停掉后台续播实例再重建，避免两个播放器同时出声。
        if (PlaybackBus.has()) {
            PlaybackBus.onRemoteStop = null
            try { PlaybackBus.stop() } catch (_: Exception) { }
        }
        remoteStopCb = {
            player = null
            prepared = false
            playing = false
            try { setStatus("已停止播放", false) } catch (_: Exception) { }
        }
        PlaybackBus.onRemoteStop = remoteStopCb

        if (audio) startAudio() else bindVideoSurface()
    }

    /** 只作用于本页：浅色模式浅底 + 深色状态栏图标，深色模式深底 + 白色图标。 */
    @Suppress("DEPRECATION")
    private fun applyStatusBarTheme() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        window.statusBarColor = Ui.pageBg
        val v = window.decorView
        v.systemUiVisibility = if (Ui.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
    }

    // ---------------- 新版单页：无紫条 / 无灰方块 / 无调试说明 ----------------

    /**
     * v3.5 重排（对齐你给的真机截图）：
     *  - 之前「节目单大卡片」和「节目单·现在灰条」同时存在，重复两块；
     *    灰条还串了别的频道的数据。现在整页只留一条节目单，位置固定在底部操作区。
     *  - 之前播放按钮 / 收听中 / 用其他应用打开挤一排，
     *    「重新检测 / 重试解码」孤零零居中，下面近半屏空白。
     *    现在底部是一块固定操作区：节目单 → 主控制行 → 次要行，弹性占位把整块推到底。
     *  - 不再套 ScrollView（内容一屏放得下），否则 weight=1 不生效、底部贴不住。
     */
    /**
     * v3.7：长辈 / 视障版点「在本应用打开」不再落到标准播放页。
     * 三套 UI 各自独立构建，只共享底层 MediaPlayer 引擎与状态字段。
     */
    private fun build(): View = when (uiMode) {
        "elder" -> buildElderPlayer()
        "blind" -> buildBlindPlayer()
        else -> buildNormal()
    }

    /** 视频形态在两套模式里各建一份容器，TextureView 自身绝不设背景。 */
    private fun buildModeVideo(c: Context, page: LinearLayout) {
        val wrap = FrameLayout(c).apply {
            setBackgroundColor(Ui.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, stageHeight()
            ).apply {
                setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 16))
            }
        }
        val tv = TextureView(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            contentDescription = "视频直播画面区。当前频道：$name。画面由系统解码输出。"
        }
        texture = tv
        wrap.addView(tv)
        videoWrap = wrap
        page.addView(wrap)
    }

    /** 长辈播放页的大按钮：72dp、24sp 起、中文标签、完整朗读。 */
    private fun bigModeButton(c: Context, label: String, read: String): TextView =
        Ui.text(c, label, 24f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = GradientDrawable().apply {
                setColor(Ui.accentFill)
                cornerRadius = Ui.dp(c, 14).toFloat()
            }
            minimumHeight = Ui.dp(c, 72)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 72)
            ).apply { setMargins(0, 0, 0, Ui.dp(c, 14)) }
            isClickable = true
            isFocusable = true
            contentDescription = read
        }

    /** 视障播放页的逐项朗读行：编号 + 黑底绿边 + 完整动宾描述。 */
    private fun blindRow(c: Context, no: Int, total: Int, label: String, read: String): TextView =
        Ui.text(c, String.format("%02d  %s", no, label), 24f, Ui.WHITE, true).apply {
            background = Ui.rounded(Ui.PANEL, Ui.GREEN, 4, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 16), Ui.dp(c, 20), Ui.dp(c, 16), Ui.dp(c, 20))
            minimumHeight = Ui.dp(c, 92)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, Ui.dp(c, 12)) }
            isClickable = true
            isFocusable = true
            contentDescription = "第 $no 项，共 $total 项。$read。双击激活。"
        }

    /** 长辈播放页：超大字、三个中文大按钮、无 ⋮ 无全屏无波形。 */
    private fun buildElderPlayer(): View {
        val c = this as Context
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(Ui.dp(c, 20), Ui.dp(c, 24), Ui.dp(c, 20), Ui.dp(c, 24))
        }
        pageRoot = page
        page.addView(Ui.text(c, name.ifBlank { "直播" }, 30f, Ui.TEXT, true, Gravity.CENTER).apply {
            contentDescription = "频道名：$name。长辈播放页。"
        })
        val st = Ui.text(c, "正在连接直播流…", 24f, Ui.WARN, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 12))
            contentDescription = "播放状态。正在连接直播流。"
        }
        status = st
        page.addView(st)

        val sched = Epg.forChannel(channelId, name)
        val nowText = if (sched === Epg.NONE) "本频道暂无节目单" else sched.now
        page.addView(Ui.text(c, "现在播出：$nowText", 22f, Ui.SUB, true, Gravity.CENTER).apply {
            setPadding(0, 0, 0, Ui.dp(c, 18))
            contentDescription = "节目单。现在正在播出：$nowText。"
        })
        if (!audio) buildModeVideo(c, page)

        val br = Ui.text(c, "缓冲中   ○○○", 20f, Ui.SUB, true, Gravity.CENTER).apply {
            visibility = View.GONE
        }
        bufferRow = br
        page.addView(br)
        val hb = Ui.text(c, "", 20f, Ui.SUB, false, Gravity.CENTER).apply {
            visibility = View.GONE
            background = Ui.rounded(Ui.hintBg, Ui.DIVIDER, 10, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
        }
        hintBar = hb
        page.addView(hb)

        page.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })

        val pb = bigModeButton(c, "暂停", "主按钮，暂停或继续收听。双击即可暂停或继续")
        pb.setOnClickListener { togglePlay() }
        playBtn = pb
        page.addView(pb)
        val ext = bigModeButton(c, "用其他应用打开", "用其他应用打开。双击后由系统选择外部播放器")
        ext.setOnClickListener { openExternal() }
        page.addView(ext)
        val back = bigModeButton(c, "返回上一页", "返回上一页。双击回到频道详情页")
        back.setOnClickListener { finish() }
        page.addView(back)
        return page
    }

    /** 视障播放页：黑底绿边编号行、逐项完整朗读、无装饰无波形。 */
    private fun buildBlindPlayer(): View {
        val c = this as Context
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 22))
        }
        pageRoot = page
        page.addView(Ui.text(c, "视障读屏播放页", 22f, Ui.GREEN, true).apply {
            setPadding(0, 0, 0, Ui.dp(c, 12))
            contentDescription = "视障读屏专用播放页。下面每一项都可逐项收听，双击操作。"
        })
        page.addView(Ui.text(c, "频道：$name", 26f, Ui.GREEN, true).apply {
            setPadding(0, 0, 0, Ui.dp(c, 8))
            contentDescription = "当前频道：$name。"
        })
        val st = Ui.text(c, "播放状态：正在连接直播流", 20f, Ui.WARN, true).apply {
            setPadding(0, 0, 0, Ui.dp(c, 14))
            contentDescription = "播放状态。正在连接直播流。"
        }
        status = st
        page.addView(st)

        val sched = Epg.forChannel(channelId, name)
        val nowText = if (sched === Epg.NONE) "本频道暂无节目单" else sched.now
        page.addView(Ui.text(c, "现在播出：$nowText", 16f, Ui.SUB, false).apply {
            setPadding(0, 0, 0, Ui.dp(c, 14))
            contentDescription = "节目单。现在正在播出：$nowText。"
        })
        if (!audio) buildModeVideo(c, page)

        val br = Ui.text(c, "缓冲中", 18f, Ui.SUB, true).apply { visibility = View.GONE }
        bufferRow = br
        page.addView(br)
        val hb = Ui.text(c, "", 18f, Ui.SUB, false).apply { visibility = View.GONE }
        hintBar = hb
        page.addView(hb)

        val pb = blindRow(c, 1, 3, "暂停或继续播放",
            "主按钮，暂停或继续收听当前频道。双击即可暂停或继续")
        pb.setOnClickListener { togglePlay() }
        playBtn = pb
        page.addView(pb)
        val ext = blindRow(c, 2, 3, "用其他应用打开",
            "用其他应用打开当前直播流。双击后由系统选择外部播放器")
        ext.setOnClickListener { openExternal() }
        page.addView(ext)
        val back = blindRow(c, 3, 3, "返回上一页",
            "返回上一页。双击回到频道详情页")
        back.setOnClickListener { finish() }
        page.addView(back)
        return page
    }

    private fun buildNormal(): View {
        val c = this as Context
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        pageRoot = page

        // ---- 顶栏：返回 / 弹性占位 / 全屏（仅视频）/ 更多 ----
        val bar = Ui.horizontal(c).apply {
            tag = "chrome"
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 12), Ui.dp(c, 6))
        }
        bar.addView(Ui.text(c, "‹", 30f, Ui.TEXT, true).apply {
            minimumWidth = Ui.dp(c, 48)
            minimumHeight = Ui.dp(c, 48)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "返回上一页，双击返回频道列表。"
            setOnClickListener { Ui.exit(this@PlayerActivity) }
        })
        bar.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        if (!audio) {
            bar.addView(Ui.text(c, "⛶", 24f, Ui.ACCENT, true, Gravity.CENTER).apply {
                minimumWidth = Ui.dp(c, 56)
                minimumHeight = Ui.dp(c, 56)
                isClickable = true
                isFocusable = true
                contentDescription = "全屏播放。双击切换到横屏全屏，再点一次回到竖屏。"
                setOnClickListener { v -> Motion.pop(v); toggleFullscreen() }
            })
        }
        bar.addView(Ui.text(c, "⋮", 26f, Ui.SUB, true).apply {
            minimumWidth = Ui.dp(c, 56)
            minimumHeight = Ui.dp(c, 56)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "更多操作。双击打开完整功能菜单。"
            setOnClickListener { showMoreMenu() }
        })
        page.addView(bar)

        // ---- 超大字重频道名 ----
        val head = Ui.vertical(c).apply { tag = "chrome" }
        val title = if (name.length > 4) name.substring(0, 4) else name
        val title2 = if (name.length > 4) name.substring(4) else ""
        head.addView(Ui.text(c, title, 46f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 26), Ui.dp(c, 22), Ui.dp(c, 26), 0)
        })
        if (title2.isNotBlank()) {
            head.addView(Ui.text(c, title2, 46f, Ui.TEXT, true).apply {
                setPadding(Ui.dp(c, 26), 0, Ui.dp(c, 26), 0)
            })
        }
        page.addView(head)

        // ---- 状态行：绿点 + ON AIR/LIVE …… 形态文字 ----
        val stateRow = Ui.horizontal(c).apply {
            tag = "chrome"
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 26), Ui.dp(c, 18), Ui.dp(c, 26), Ui.dp(c, 12))
        }
        val d = View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Ui.OK)
            }
        }
        stateRow.addView(d, LinearLayout.LayoutParams(Ui.dp(c, 10), Ui.dp(c, 10)))
        val liveLabel = Ui.text(c, if (audio) "ON AIR" else "LIVE", 12f, Ui.SUB, true).apply {
            setPadding(Ui.dp(c, 10), 0, 0, 0)
        }
        liveTag = liveLabel
        stateRow.addView(liveLabel)
        stateRow.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        stateRow.addView(Ui.text(c, if (audio) "音频流" else "视频流", 12f, Ui.SUB, true))
        page.addView(stateRow)

        // ---- 主体区 ----
        if (audio) buildAudioStage(c, page) else buildVideoStage(c, page)

        // ---- 状态提示（一行，靠左，不再孤零零居中）----
        val st = Ui.text(
            c, if (audio) "正在连接广播流…" else "正在连接视频流…",
            12f, Ui.SUB, false, Gravity.LEFT
        ).apply {
            tag = "chrome"
            setPadding(Ui.dp(c, 26), Ui.dp(c, 12), Ui.dp(c, 26), Ui.dp(c, 6))
            contentDescription = "播放状态。正在连接" + if (audio) "广播流。" else "视频流。"
        }
        status = st
        page.addView(st)

        val br = Ui.text(c, "缓冲中   ○○○", 12f, Ui.SUB, true, Gravity.LEFT).apply {
            tag = "chrome"
            visibility = View.GONE
            setPadding(Ui.dp(c, 26), Ui.dp(c, 6), Ui.dp(c, 26), 0)
        }
        bufferRow = br
        page.addView(br)

        page.addView(Ui.text(c, "", 11f, Ui.SUB).apply {
            tag = "chrome"
            visibility = View.GONE
            setBackgroundColor(Ui.hintBg)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10))
        }.also { hintBar = it })

        // ---- 弹性占位：把底部操作区推到底，不再留半屏空白 ----
        page.addView(View(c).apply {
            tag = "spacer"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })

        // ================= 底部固定操作区 =================
        val bottom = Ui.vertical(c).apply {
            tag = "chrome"
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 26))
        }

        // 唯一一条节目单（按当前频道，去掉「资源包已生效」这类实现词）
        val sched = Epg.forChannel(channelId, name)
        val epgLine = if (sched === Epg.NONE) "本频道暂无节目单" else sched.now
        bottom.addView(Ui.text(c, "节目单 · 现在：$epgLine   ›", 13f, Ui.SUB).apply {
            background = Ui.rounded(Ui.cardAlt, 0, 10)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 12))
            layoutParams = lp
            isClickable = true
            isFocusable = true
            contentDescription = Epg.describe(channelId, name) + "双击查看节目单详情。"
            setOnClickListener { showEpgSheet() }
        })

        // 主控制行：一枚主按钮 + 状态文字 + 外部打开
        val ctrl = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 24), Ui.dp(c, 4), Ui.dp(c, 24), Ui.dp(c, 6))
            layoutParams = lp
        }
        ctrl.addView(Ui.text(c, "❚❚", 22f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = GradientDrawable().apply {
                setColor(Ui.accentFill)
                cornerRadius = Ui.dp(c, 36).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 72), Ui.dp(c, 72))
            contentDescription = if (audio)
                "主按钮，暂停收听。双击即可暂停或继续收听广播流。"
            else
                "主按钮，暂停观看。双击即可暂停或继续播放视频流。"
            setOnClickListener { v -> Motion.pop(v); togglePlay() }
        }.also { playBtn = it })
        ctrl.addView(Ui.text(c, if (audio) "收听中" else "观看中", 13f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        ctrl.addView(Ui.text(c, "用其他应用打开", 12f, Ui.ACCENT, true).apply {
            setOnClickListener { v -> Motion.pop(v); openExternal() }
        })
        bottom.addView(ctrl)

        // 次要行：三个等宽文字按钮，不再单独居中飘着
        val secondary = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 20), Ui.dp(c, 6), Ui.dp(c, 20), 0)
            layoutParams = lp
        }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions.add(if (audio) "重新检测" to { retryDecode() }
                    else "重试解码" to { retryDecode() })
        actions.add("后台播放" to { showBackgroundDialog() })
        if (!audio) actions.add("全屏" to { toggleFullscreen() })
        actions.forEachIndexed { idx, (label, act) ->
            secondary.addView(Ui.text(c, label, 13f, Ui.ACCENT, true, Gravity.CENTER).apply {
                background = Ui.rounded(Ui.cardAlt, Ui.DIVIDER, 10, Ui.dp(c, 1))
                minimumHeight = Ui.dp(c, 48)
                isClickable = true
                isFocusable = true
                contentDescription = "$label。双击激活。"
                val blp = LinearLayout.LayoutParams(0, Ui.dp(c, 48), 1f)
                blp.setMargins(if (idx == 0) 0 else Ui.dp(c, 8), 0, 0, 0)
                layoutParams = blp
                setOnClickListener { v -> Motion.pop(v); act() }
            })
        }
        bottom.addView(secondary)
        page.addView(bottom)

        return page
    }

    // ---------------- 全屏 / 横竖屏 ----------------

    /**
     * v3.8.14：安全边只取「虚拟导航键宽度」这一个固定值，左右用同一个数。
     *
     * 绝不能读系统的左右「稳定插入量」：横屏 rotation=270 时
     * 虚拟导航键贴在左边，系统会把 content 从左侧推进 nav 宽（LAYOUT_STABLE
     * 下即使隐藏导航键也算这个 inset）。我再按两者最大值补一条边，
     * 结果就是「左边 = 系统 nav + 我的 v，右边 = 我的 v」—— 图里那条
     * 多出来的左边，正是系统自己加的那一条。
     *
     * v3.8.17：不再读系统 insets，也不再叠加任何偏移层；
     * 只按 navigation_bar_width（切到虚拟导航键时的宽度）+ 12dp 兜底，
     * 左右用同一个值，且只作用在视频容器一个 View 上。
     */
    private fun safeInsetPx(): Int {
        val min = Ui.dp(this, 12)
        return try {
            val nav = try {
                val id = resources.getIdentifier("navigation_bar_width", "dimen", "android")
                if (id > 0) resources.getDimensionPixelSize(id) else 0
            } catch (_: Exception) { 0 }
            maxOf(min, nav)
        } catch (_: Exception) { min }
    }

    /**
     * v3.8.17：删除 3.8.11~3.8.16 的所有偏移猜测层。
     * 全屏下不再清 decor/content padding、不再消费 WindowInsets、
     * 不再用 translationX/Y 硬掰画面 —— 这些都不是成熟播放器的做法，
     * 而且只要有一层没猜对画面就偏。
     * 现在画面居中只由 AspectStage 里 Gravity.CENTER 一个点负责，
     * 系统栏只用沉浸隐藏（不带任何 LAYOUT_* flag），控制条单独避让边缘。
     */

    /** 视频全屏：切横屏、隐藏所有 chrome，只留 TextureView 填满 + 一枚退出键。 */
    private fun toggleFullscreen() {
        if (audio) return
        fullscreen = !fullscreen
        requestedOrientation = if (fullscreen)
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        applyFullscreenLayout()
        // v3.8.21：真全屏那一帧状态行让位给画面，退出全屏恢复。
        StatusStrip.onFullscreen(this, fullscreen)
        A11y.announce(null, if (fullscreen)
            "已切换到横屏全屏播放。画面铺满屏幕，控制条轻触画面可唤出，几秒后自动隐藏；右上或系统返回键退出全屏。"
            else "已退出全屏，回到竖屏播放页。")
    }

    @Suppress("DEPRECATION")
    private fun applyFullscreenLayout() {
        // v3.7：长辈 / 视障播放页没有全屏按钮，也不能被这套逻辑把 GONE 的
        // 缓冲/提示行改成 VISIBLE；转屏回调同样直接放行。
        if (uiMode != "normal") return
        val page = pageRoot ?: return
        val wrap = videoWrap ?: return
        // v3.8.14：先关掉系统那一层单边 insets，再谈左右统一
        if (fullscreen) {
            // 记住原来的内边距，退出时原样还回去，不留白边
            if (pagePad == null) pagePad = intArrayOf(
                page.paddingLeft, page.paddingTop, page.paddingRight, page.paddingBottom)
            page.setPadding(0, 0, 0, 0)
            page.setBackgroundColor(Ui.BLACK)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BLACK))
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        } else {
            pagePad?.let { page.setPadding(it[0], it[1], it[2], it[3]) }
            page.setBackgroundColor(Ui.pageBg)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.pageBg))
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }

        if (fullscreen) {
            if (pageVisibility == null) {
                pageVisibility = IntArray(page.childCount) { page.getChildAt(it).visibility }
            }
            for (i in 0 until page.childCount) {
                val v = page.getChildAt(i)
                if (v !== wrap) v.visibility = View.GONE
            }
        } else {
            // v3.8.11：旧版退出全屏把所有行一律设 VISIBLE，缓冲/提示行被凭空点亮
            for (i in 0 until page.childCount) {
                val v = page.getChildAt(i)
                if (v !== wrap) {
                    val saved = pageVisibility
                    v.visibility = if (saved != null && i < saved.size) saved[i] else View.VISIBLE
                }
            }
            pageVisibility = null
        }

        if (fullscreen) {
            // v3.8.9：真机图里画面缩成中间一小块，根因是垂直 LinearLayout 里
            // MATCH_PARENT 高度不保证占满；weight=1f / height=0 才把整屏剩余全给舞台。
            // 黑底由容器负责，画面由 AspectStage.onMeasure 按原始比例 FIT 撑满、只留窄黑边。
            wrap.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                // 显式清零：旧 LP 带 20dp 左右 margin，不能留一丝残影
                setMargins(0, 0, 0, 0)
            }
            // v3.8.17：安全边只作用在视频容器一个 View 上，左右同值；
            // 画面居中由容器内 Gravity.CENTER 负责，不再碰窗口层
            (wrap as? AspectStage)?.setSafeInset(safeInsetPx())
            // v3.8.17 / 官方建议：只做沉浸隐藏，不带任何 LAYOUT_* flag。
            // LAYOUT_STABLE 会让系统按「系统栏显示时」的 insets 布局，
            // 横屏导航键贴一侧就把 content 单边推进去 —— 正是左边多一条边的根因。
            // 隐藏后系统栏临时滑出是覆盖画面，不挤压布局。
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
            addFullscreenChrome()
        } else {
            // 退出全屏按视频比例还原容器高度，不再写死 210dp 把 16:9 压成 4:3
            wrap.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, stageHeight()
            ).apply {
                gravity = Gravity.CENTER
                setMargins(Ui.dp(this@PlayerActivity, 20), 0,
                    Ui.dp(this@PlayerActivity, 20), 0)
            }
            // 退出全屏取消安全边，回到非全屏自己的 20dp 边距
            (wrap as? AspectStage)?.setSafeInset(0)
            removeFullscreenChrome()
            applyStatusBarTheme()
        }
        // 布局定稿后把原始比例交给舞台；容器 onSizeChanged 会自动重算一次。
        refitVideo()
        texture?.requestLayout()
    }

    /**
     * v3.8.9：全屏控制层按成熟播放器的样子 —— 浮在画面之上、不占布局、
     * 常驻透明、几秒自动淡出、轻触唤出。不再用两条大灰块把画面夹成中间小窗。
     */
    private fun addFullscreenChrome() {
        val wrap = videoWrap ?: return
        if (fsChrome != null) return
        val c = this as Context
        val chrome = FrameLayout(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT)
            // 整层透明，只有按钮自身带半透明底；不画上下两条灰带
            setBackgroundColor(0)
            isClickable = false
        }

        val chip: (String, String, () -> Unit) -> TextView = { label, read, act ->
            Ui.text(c, label, 15f, Ui.WHITE, true, Gravity.CENTER).apply {
                // v3.8.13：黑色胶囊底全部取消，纯文字 + 轻阴影
                background = null
                setShadowLayer(4f, 0f, 1f, 0xFF000000.toInt())
                minimumHeight = Ui.dp(c, 48)
                setPadding(Ui.dp(c, 18), Ui.dp(c, 10), Ui.dp(c, 18), Ui.dp(c, 10))
                isClickable = true
                isFocusable = true
                contentDescription = read
                setOnClickListener { v -> Motion.pop(v); act(); scheduleFsHide() }
            }
        }

        // 顶部：频道名 / LIVE / 唯一一个「退出全屏」
        val top = Ui.horizontal(c).apply {
            tag = "fs_top"
            setBackgroundColor(0)          // 不再整条灰底
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 24), Ui.dp(c, 14), Ui.dp(c, 16), Ui.dp(c, 8))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        top.addView(Ui.text(c, name.ifBlank { "直播" }, 17f, Ui.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            // v3.8.13：黑色薄底取消，不再出现任何黑块；用阴影保证亮画面上可读
            background = null
            setShadowLayer(4f, 0f, 1f, 0xFF000000.toInt())
            setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6))
            contentDescription = "当前频道：" + (name.ifBlank { "直播" }) + "，正在全屏播放。"
        })
        top.addView(Ui.text(c, "LIVE", 12f, 0xFFFF6B6B.toInt(), true).apply {
            background = null
            setShadowLayer(4f, 0f, 1f, 0xFF000000.toInt())
            setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 10), Ui.dp(c, 6))
            contentDescription = "直播中。"
        })
        top.addView(chip("退出全屏", "退出全屏。双击回到竖屏播放页，也可按系统返回键。") {
            toggleFullscreen()
        })
        chrome.addView(top)

        // 底部：只留两个，且不再等宽铺满整条
        val bottom = Ui.horizontal(c).apply {
            tag = "fs_bottom"
            setBackgroundColor(0)
            gravity = Gravity.CENTER
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 18))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        fsPlayBtn = chip(if (playing) "暂停" else "继续播放",
            "播放控制。双击暂停或继续播放。") {
            togglePlay()
            fsPlayBtn?.text = if (playing) "暂停" else "继续播放"
        }
        bottom.addView(fsPlayBtn)
        bottom.addView(chip("重新检测", "重新检测。双击重新连接直播流。") { retryDecode() })
        chrome.addView(bottom)

        wrap.addView(chrome)
        fsChrome = chrome

        // 点画面唤出 / 隐藏；系统返回键始终能退出全屏
        texture?.apply {
            isClickable = true
            setOnClickListener {
                val ch = fsChrome ?: return@setOnClickListener
                val show = ch.visibility != View.VISIBLE
                ch.visibility = if (show) View.VISIBLE else View.GONE
                A11y.announce(null, if (show)
                    "已显示全屏控制条：右上有退出全屏，底部有暂停和重新检测。"
                    else "已隐藏全屏控制条。点画面可再次显示。")
                if (show) scheduleFsHide()
            }
        }
        scheduleFsHide()
    }

    /** 3 秒后自动淡出控制条；任何按钮操作后重新计时。 */
    private fun scheduleFsHide() {
        cancelFsHide()
        val r = Runnable {
            val ch = fsChrome ?: return@Runnable
            if (!fullscreen) return@Runnable
            ch.visibility = View.GONE
            fsHideTimer = null
        }
        fsHideTimer = r
        Handler(Looper.getMainLooper()).postDelayed(r, 3000L)
    }

    private fun cancelFsHide() {
        fsHideTimer?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        fsHideTimer = null
    }

    private fun removeFullscreenChrome() {
        cancelFsHide()
        val ch = fsChrome ?: return
        try { (ch.parent as? ViewGroup)?.removeView(ch) } catch (_: Exception) { }
        fsChrome = null
        fsPlayBtn = null
        texture?.setOnClickListener(null)
    }

    /** 全屏时按系统返回键 = 退出全屏，不直接退出应用。 */
    override fun onBackPressed() {
        if (fullscreen) { toggleFullscreen(); return }
        super.onBackPressed()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyFullscreenLayout()
    }

    /**
     * v3.0 广播形态：撤掉那个会旋转的方形封面和等高波形柱，
     * 改成以「节目单时间轴」为主体 —— 广播是听节目的，不是看图形。
     */
    private fun buildAudioStage(c: Context, page: LinearLayout) {
        val box = Ui.vertical(c).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0)
            layoutParams = lp
            background = Ui.rounded(Ui.coverFrame, Ui.DIVIDER, 24, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 22), Ui.dp(c, 22))
        }
        box.tag = "audio_stage"
        // v3.5：节目名用 EPG 真实数据，不再拿频道名当模板节目，也不写「暂未获取」
        val sched = Epg.forChannel(channelId, name)
        val nowText = if (sched === Epg.NONE) "本频道暂无节目单" else sched.now
        val nextText = if (sched === Epg.NONE) "本频道暂无节目单" else sched.next
        box.contentDescription = "节目单。当前频道：$name。现在正在播出：$nowText。接下来：$nextText。"
        box.addView(Ui.text(c, "节目单 · 现在", 12f, Ui.SUB, true))
        box.addView(Ui.text(c, nowText, 24f, Ui.TEXT, true).apply {
            setPadding(0, Ui.dp(c, 14), 0, 0)
        })
        box.addView(Ui.text(c, "直播中 · 全天播出", 13f, Ui.OK).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
        })
        box.addView(Ui.text(c, "接下来 · $nextText", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 22), 0, 0)
        })
        disc = box
        page.addView(box)
        waveBars.clear()   // 不再渲染波形柱
    }

    /** 视频形态：16:9 TextureView，自身绝不设背景（否则遮挡画面）。 */
    private fun buildVideoStage(c: Context, page: LinearLayout) {
        val wrap = AspectStage(c).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, stageHeight()
            ).apply { gravity = Gravity.CENTER }
            lp.setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0)
            layoutParams = lp
            // 黑底放在父容器；TextureView 保持透明
            setBackgroundColor(Ui.BLACK)
        }
        val tv = TextureView(c).apply {
            // v3.8.12：铺满容器，绝不改这个尺寸；居中由解码层负责
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        tv.tag = "video_stage"
        tv.contentDescription = "视频直播画面区。当前频道：$name。画面由系统解码输出。"
        // v3.8.17：View 尺寸一变就把 buffer 同步成同尺寸，避免解码器
        // 按旧 buffer 二次居中（VLC setScale(0) 的等价做法），全局只留一层缩放
        tv.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l
            val h = b - t
            if (w > 0 && h > 0) {
                try { tv.surfaceTexture?.let { syncBufferSize(it, w, h) } }
                catch (_: Exception) { }
            }
        }
        texture = tv
        wrap.addView(tv)
        videoWrap = wrap
        page.addView(wrap)
    }

    // ---------------- 播放控制 ----------------

    private fun setStatus(text: String, ok: Boolean) {
        val t = status ?: return
        Motion.swap(t, text, if (ok) Ui.OK else Ui.WARN)
        // TalkBack：连接中 → 画面已出 → 解码失败，每次变化都完整播报
        t.contentDescription = "播放状态。" + A11y.spoken(text)
        A11y.announce(t, "播放状态变化。" + text)
    }

    private fun showHint(text: String) {
        val h = hintBar ?: return
        h.text = text
        h.contentDescription = text
        Motion.reveal(h, true)   // 渐入
        // v3.8.15：以前只有渐入、没有自动渐出，报错条一直挂着不下去。
        // 6 秒后走 Motion.reveal(false) 渐出隐藏；重复提示取消旧计时重新算。
        hintDismiss?.let { main.removeCallbacks(it) }
        val r = Runnable {
            if (h.visibility == View.VISIBLE) Motion.reveal(h, false)
            hintDismiss = null
        }
        hintDismiss = r
        main.postDelayed(r, 6000L)
    }

    private fun hideHint() {
        val h = hintBar ?: return
        hintDismiss?.let { main.removeCallbacks(it) }
        hintDismiss = null
        if (h.visibility == View.VISIBLE) Motion.reveal(h, false)
    }

    private fun startPlayMotion() {
        if (playAnims.isNotEmpty()) { Motion.resumeAll(playAnims); return }
        liveTag?.let { playAnims += Motion.breathe(it) }
        // v3.0：广播页不再有「旋转的大方块」，节目单文字就是主体
        if (waveBars.isNotEmpty()) playAnims += Motion.wave(waveBars)
        maybeShowBackgroundPrompt()
    }

    private fun showBuffering(on: Boolean) {
        if (buffering == on) return
        buffering = on
        val br = bufferRow ?: return
        if (on) {
            Motion.reveal(br, true)
            bufAnims += Motion.bufferDots(br)
            Motion.pauseAll(playAnims)
            setStatus("缓冲中，正在续流…", false)
        } else {
            Motion.killAll(bufAnims)
            Motion.reveal(br, false)
            Motion.resumeAll(playAnims)
            setStatus(if (audio) "广播流 · 正在收听" else "视频流 · 正在播放", true)
        }
    }

    private fun onInfo(what: Int): Boolean = when (what) {
        MediaPlayer.MEDIA_INFO_BUFFERING_START -> { showBuffering(true); true }
        MediaPlayer.MEDIA_INFO_BUFFERING_END -> { showBuffering(false); true }
        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> {
            videoRendered = true
            cancelRenderWatchdog()
            hideHint()
            setStatus("视频流 · 画面已出", true)
            true
        }
        else -> false
    }

    private fun togglePlay() {
        val p = playBtn ?: return
        val mp = player ?: run {
            setStatus("还在连接直播流，稍等一下", false)
            return
        }
        if (!prepared) { setStatus("还在连接直播流，稍等一下", false); return }
        if (playing) { mp.pause(); playing = false } else { mp.start(); playing = true }
        // v3.7：长辈 / 视障按钮用中文，不显示看不懂的 ❚❚ / ▶ 符号
        val label = if (uiMode == "normal") {
            if (playing) "❚❚" else "▶"
        } else {
            if (playing) "暂停" else "继续播放"
        }
        Motion.swap(p, label)
        p.contentDescription = if (playing)
            "正在播放。$label。双击暂停。" else "已暂停。$label。双击继续。"
        if (playing) Motion.resumeAll(playAnims) else Motion.pauseAll(playAnims)
    }

    /** 「重试解码 / 重新检测」：重置计数、重建播放器，不重启 Activity。 */
    private fun retryDecode() {
        retryCount = 0
        videoRendered = false
        hideHint()
        setStatus(if (audio) "正在重新连接广播流…" else "正在重新解码视频流…", false)
        if (audio) startAudio() else {
            if (surfaceReady) prepareVideoPlayer()
            else bindVideoSurface()
        }
    }

    // ---------------- 视频：TextureView + 硬解看门狗 ----------------

    /**
     * v3.8.12：SurfaceTexture 的默认 buffer 尺寸若不跟 View 一致，MediaPlayer
     * 的 SCALE_TO_FIT 会按旧尺寸居中，再被 TextureView 拉伸到新尺寸 —— 这是
     * 画面偏右、左右黑边一宽一窄的真正原因。尺寸没变就不重设，防回调回环。
     */
    private fun syncBufferSize(st: SurfaceTexture, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (bufW == w && bufH == h) return
        bufW = w
        bufH = h
        try { st.setDefaultBufferSize(w, h) } catch (_: Exception) { }
    }

    private fun bindVideoSurface() {
        val tv = texture ?: return
        val listener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                // v3.8.12：buffer 尺寸必须等于 View 尺寸，否则 MediaPlayer 的
                // SCALE_TO_FIT 按旧 buffer 居中，画面就会偏、左右黑边不均。
                syncBufferSize(st, w, h)
                surface = Surface(st)
                surfaceReady = true
                applyAspect(w)
                prepareVideoPlayer()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                // 转屏 / 进全屏 / 退全屏 / 容器高度变化，buffer 都要跟上
                syncBufferSize(st, w, h)
                applyAspect(w)
            }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                surfaceReady = false
                releasePlayer()
                try { surface?.release() } catch (_: Exception) { }
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) { }
        }
        tv.surfaceTextureListener = listener
        // v3.9：长辈 / 视障播放页不进入全屏逻辑，也要保证首次按比例居中。
        videoWrap?.post { refitVideo() }
        // 已经可用时系统不会再回调一次，这里手动补上
        val st = tv.surfaceTexture
        if (st != null) {
            syncBufferSize(st, tv.width, tv.height)
            surface = Surface(st)
            surfaceReady = true
            applyAspect(tv.width)
            prepareVideoPlayer()
        }
    }

    private fun applyAspect(w: Int) {
        if (w <= 0) return
        val wrap = videoWrap ?: return
        // 非全屏：容器高度按视频比例算，不再写死固定 dp，
        // 否则退出全屏时画面会被压成 4:3。
        if (!fullscreen) {
            val lp = wrap.layoutParams as? LinearLayout.LayoutParams ?: return
            lp.height = stageHeight()
            wrap.layoutParams = lp
        }
        refitVideo()
    }

    /**
     * v3.8.12：不再自己算画面尺寸。视频比例只用来决定「非全屏时容器多高」；
     * 画面居中交给 MediaPlayer 的 SCALE_TO_FIT + 与 View 等大的 buffer，
     * 系统算出的左右黑边必然相等。全屏时容器由 weight 撑满，不用改高度。
     */
    private fun refitVideo() {
        val wrap = videoWrap as? AspectStage ?: return
        val ratio = if (videoW > 0 && videoH > 0)
            videoW.toFloat() / videoH.toFloat() else 16f / 9f
        // v3.8.15：全屏也要按真实比例算画面尺寸，舞台才能把左右边摆对称
        wrap.setAspectRatio(ratio)
        if (fullscreen) return
        val lp = wrap.layoutParams as? LinearLayout.LayoutParams ?: return
        val h = stageHeight()
        if (lp.height != h) {
            lp.height = h
            wrap.layoutParams = lp
        }
    }

    /** 非全屏时容器高度 = 可用宽度 ÷ 视频比例，保持原始比例。 */
    private fun stageHeight(): Int {
        val w = resources.displayMetrics.widthPixels - Ui.dp(this, 40)
        val ratio = if (videoW > 0 && videoH > 0)
            videoW.toFloat() / videoH.toFloat() else 16f / 9f
        return (w / ratio).toInt().coerceAtLeast(Ui.dp(this, 160))
    }

    private fun prepareVideoPlayer() {
        val s = surface
        if (s == null || audio || url.isBlank()) return
        releasePlayer()
        try {
            val mp = MediaPlayer()
            player = mp
            PlaybackBus.attach(mp)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            // 先绑 Surface 再 prepare，顺序反了就会只解音频不出画面
            mp.setSurface(s)
            mp.setDataSource(url)
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            mp.setOnInfoListener { _, what, _ -> onInfo(what) }
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w
                videoH = h
                applyAspect(texture?.width ?: 0)
            }
            mp.setOnPreparedListener { p ->
                prepared = true
                videoRendered = false
                p.start()
                playing = true
                startPlayMotion()
                bindAudioFocus()
                if (buffering) showBuffering(false)
                else setStatus("视频流 · 正在等待首帧…", false)
                scheduleRenderWatchdog()
            }
            mp.setOnErrorListener { _, what, _ ->
                cancelRenderWatchdog()
                Motion.killAll(bufAnims)
                setStatus("视频流 · 解码失败（$what），请用其他应用打开", false)
                showHint("系统解码器返回错误 $what。$codecNote 可点「用其他应用打开」。")
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            setStatus("视频流 · 无法打开流，请用其他应用打开", false)
            showHint("无法打开该直播流：$codecNote")
        }
    }

    /** 6 秒仍无 VIDEO_RENDERING_START → 硬解没出画面：自动重建一次，再不行给明确原因。 */
    private fun scheduleRenderWatchdog() {
        cancelRenderWatchdog()
        val r = Runnable {
            if (!audio && prepared && !videoRendered) {
                if (retryCount < 1) {
                    retryCount++
                    setStatus("硬解未输出画面，正在重建解码…", false)
                    prepareVideoPlayer()
                } else {
                    setStatus("本机硬解未输出画面", false)
                    showHint("有声音但没画面：多为视频编码不被本机硬解支持（$codecNote）。已自动重试一次，建议点「用其他应用打开」。")
                }
            }
        }
        renderWatchdog = r
        main.postDelayed(r, 6000L)
    }

    private fun cancelRenderWatchdog() {
        renderWatchdog?.let { main.removeCallbacks(it) }
        renderWatchdog = null
    }

    /** 只做诊断文案，不改系统解码策略。 */
    private fun probeCodecs(): String = try {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS)
        val types = mutableSetOf<String>()
        for (info in list.codecInfos) {
            if (info.isEncoder) continue
            for (t in info.supportedTypes) {
                if (t.startsWith("video/", true)) types.add(t.lowercase())
            }
        }
        val avc = types.any { it.contains("avc") }
        val hevc = types.any { it.contains("hevc") || it.contains("h265") }
        "H.264 ${if (avc) "支持" else "未声明"} / H.265 ${if (hevc) "支持" else "未声明"}"
    } catch (_: Exception) {
        "解码器信息不可用"
    }

    // ---------------- 音频：保持系统 MediaPlayer，不动口径 ----------------

    private fun startAudio() {
        releasePlayer()
        try {
            val mp = MediaPlayer()
            player = mp
            PlaybackBus.attach(mp)
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(url)
            mp.setOnInfoListener { _, what, _ -> onInfo(what) }
            mp.setOnPreparedListener {
                prepared = true
                if (buffering) showBuffering(false)
                else setStatus("广播流 · 正在收听", true)
                startPlayMotion()
                playing = true
                it.start()
                bindAudioFocus()
            }
            mp.setOnErrorListener { _, what, _ ->
                Motion.killAll(bufAnims)
                setStatus("广播流 · 解码失败（$what），请用其他应用打开", false)
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            setStatus("广播流 · 无法打开流，请用其他应用打开", false)
        }
    }

    private fun releasePlayer() {
        cancelRenderWatchdog()
        try { player?.reset() } catch (_: Exception) { }
        try { player?.release() } catch (_: Exception) { }
        player = null
        prepared = false
        playing = false
        PlaybackBus.clear()
    }

    /**
     * v3.4：把「音频不中断」真正接到 AudioManager。
     * 开关关着就不申请焦点（系统默认行为：被其它音频打断即停）。
     */
    private fun bindAudioFocus() {
        if (!Prefs.audioKeepAlive()) return
        AudioFocus.request(this,
            setVolume = { v -> try { player?.setVolume(v, v) } catch (_: Exception) { } },
            pause = {
                try { player?.pause() } catch (_: Exception) { }
                playing = false
            },
            resume = {
                if (prepared) {
                    try { player?.start() } catch (_: Exception) { }
                    playing = true
                }
            }
        )
    }

    /** ⋮ 里点「音频不中断」时立刻生效，不用退出重进。 */
    private fun toggleAudioKeepAlive() {
        val on = !Prefs.audioKeepAlive()
        Prefs.setAudioKeepAlive(on)
        if (on) bindAudioFocus() else AudioFocus.release(this)
        showHint("音频不中断已" + (if (on) "开启" else "关闭") +
            " · 当前策略：" + AudioFocus.modeLabel())
    }

    /**
     * v3.4.3：⋮ 换成专用自绘 UI（MoreSheet），不再用系统 AlertDialog 的
     * setItems 列表。分三组、56dp 大行、带说明文字、底部「关闭」确认键；
     * 遵守弹窗规则：点屏幕任意位置不关闭，必须点按钮。
     */
    private fun showMoreMenu() {
        val mime = if (audio) "audio/*" else "video/*"
        val base = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mime)
        val resolved = try {
            packageManager.queryIntentActivities(base, 0)
        } catch (_: Exception) {
            listOf<android.content.pm.ResolveInfo>()
        }

        // 第一组：本机每个能打开这条流的应用，逐个列出（不是一个文字链）
        val openItems = ArrayList<MoreSheet.Item>()
        resolved.forEach { ri ->
            val appName = try {
                ri.loadLabel(packageManager).toString()
            } catch (_: Exception) { "其他应用" }
            val pkg = ri.activityInfo?.packageName.orEmpty()
            openItems.add(MoreSheet.Item(
                "用 $appName 打开",
                if (pkg.isNotBlank()) pkg else "由系统选择外部播放器"
            ) {
                try {
                    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mime)
                    if (pkg.isNotBlank()) i.setPackage(pkg)
                    startActivity(i)
                } catch (_: Exception) { openExternal() }
            })
        }
        if (openItems.isEmpty()) {
            openItems.add(MoreSheet.Item(
                "用其他应用打开", "本机暂无可识别的外部播放器，点此由系统尝试"
            ) { openExternal() })
        }

        val groups = listOf(
            MoreSheet.Group("用其他应用打开", openItems),
            MoreSheet.Group("播放与网络", listOf(
                MoreSheet.Item("重新检测", "重新检测网络、频道状态与解码") { retryDecode() },
                MoreSheet.Item("节目单（EPG）", "查看当前节目与接下来要播的") { showEpgSheet() },
                MoreSheet.Item("后台播放", "按 Home 或锁屏后是否继续收听") { showBackgroundDialog() },
                MoreSheet.Item(
                    if (Prefs.audioKeepAlive()) "音频不中断：开启（点击关闭）"
                    else "音频不中断：关闭（点击开启）",
                    "开关立即生效，不用退出重进"
                ) { toggleAudioKeepAlive() },
                MoreSheet.Item(
                    "被其它音频打断时：" + AudioFocus.modeLabel() + "（点击切换）",
                    "三档循环：继续播放 / 短暂降低音量 / 暂停后恢复"
                ) {
                    Prefs.setAudioFocusMode((Prefs.audioFocusMode() + 1) % 3)
                    if (Prefs.audioKeepAlive()) bindAudioFocus()
                    showHint("已切换为：" + AudioFocus.modeLabel())
                }
            )),
            MoreSheet.Group("其他", listOf(
                MoreSheet.Item("分享频道", "把频道名与地址发给其它应用") { shareChannel() },
                MoreSheet.Item("报错弹窗预览", "查看网络拦截时的提示长什么样") {
                    ErrorDialogs.show(this, ErrorDialogs.E_NETWORK, "当前网络无法播放",
                        "当前网络不满足直播源访问条件。\n\n建议操作：切换到 WiFi 内网、WAPI 内网或 VPN 内网后重新检测。")
                }
            ))
        )
        MoreSheet.show(this,
            "更多操作 · ${if (audio) "广播流" else "视频流"}", groups)
    }

    /** 节目单弹层：按当前频道取，不再串到别的频道；没有就直说，不编造。 */
    private fun showEpgSheet() {
        val sched = Epg.forChannel(channelId, name)
        val lines = mutableListOf<String>()
        lines.add("频道：$name")
        if (sched === Epg.NONE) {
            lines.add("本频道暂无节目单。")
            lines.add("内置节目单目前只覆盖「富士广电音乐之声」与「富士高清测试频道」。")
        } else {
            lines.add("现在：${sched.now}")
            lines.add("接下来：${sched.next}")
            if (sched.all.isNotEmpty()) {
                lines.add("全天 ${sched.all.size} 档：")
                sched.all.take(8).forEach { (t, n) -> lines.add("  $t  $n") }
            }
            lines.add("数据来源：${sched.source}节目单")
        }
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "节目单",
            lines.take(9), listOf("知道了" to { }))
        A11y.announce(null, Epg.describe(channelId, name))
    }

    private fun shareChannel() {
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, "$name\n$url")
            startActivity(Intent.createChooser(i, "分享频道"))
        } catch (_: Exception) {
            showHint("本机没有可接收分享内容的应用。")
        }
    }

    /** 后台播放弹窗：按最初那套卡片骨架，三按钮确认，不再用系统 AlertDialog。 */
    private fun showBackgroundDialog() {
        // v3.8.10：广播是「收听」、视频是「观看」，两套说法分开；
        // 并把常亮规则写进说明，用户不用猜为什么广播可以熄屏。
        val verb = if (audio) "收听" else "观看"
        val keepLine = if (audio)
            "广播收听时屏幕可以熄灭，声音会继续；本页不会强制常亮。"
        else
            "视频播放时本页保持屏幕常亮，不会自动熄屏。"
        ChoiceCard.show(
            this, SelfCheck.LEVEL_BLUE, "后台播放",
            listOf(
                "按 Home 键或锁屏后，是否继续$verb「$name」？",
                "开启后媒体控制会常驻通知栏，可暂停或停止并退出；新闻通知静默不响铃。",
                "选「仅在本页$verb」则切到后台即停止，不挂通知栏。",
                keepLine
            ),
            listOf(
                "后台继续$verb" to {
                    Prefs.setAudioKeepAlive(true)
                    val shown = PlaybackService.start(this@PlayerActivity, name,
                        currentProgram(), intent.extras)
                    showHint(if (shown)
                        "已开启后台继续$verb，通知栏已出现播放控制，可暂停或停止并退出"
                    else
                        "未开启通知权限：后台仍会继续$verb，但通知栏不显示控制。可在系统设置里开启本应用通知")
                },
                "仅在本页$verb" to {
                    Prefs.setAudioKeepAlive(false)
                    // 只关后台服务与通知，前台这一页继续播，不掐声音
                    PlaybackService.stop(this@PlayerActivity, false)
                    showHint("已设为仅在本页$verb，切到后台即停止")
                },
                "不再提示" to { Prefs.setBgPromptShown(true) }
            )
        )
        // 弹窗一出现就完整报一次，读屏用户不用自己找
        A11y.announce(null,
            "后台播放选择。按返回键或锁屏后，是否继续$verb $name。共三个选项：" +
                "后台继续$verb、仅在本页$verb、不再提示。" + keepLine)
    }

    /** 通知栏副标题：当前频道的真实节目，没有就写形态。 */
    private fun currentProgram(): String {
        val s = Epg.forChannel(channelId, name)
        return if (s === Epg.NONE) (if (audio) "广播收听中" else "视频观看中")
        else s.now
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Notify.REQ_PERM) {
            val ok = grantResults.isNotEmpty() &&
                grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            Notify.onPermissionResult(this, ok)
            // 权限刚给、且已经在后台收听，立刻把通知补上
            if (ok && Prefs.audioKeepAlive() && playing) {
                PlaybackService.start(this, name, currentProgram(), intent.extras)
            }
        }
    }

    /** 按 Home / 锁屏：开关开着就把前台服务与通知栏控制挂上。 */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Prefs.audioKeepAlive() && playing) {
            PlaybackService.start(this, name, currentProgram(), intent.extras)
        }
    }

    /** 首次开播时问一次；点过「不再提示」或已答过就不再打扰。 */
    private fun maybeShowBackgroundPrompt() {
        if (Prefs.bgPromptShown()) return
        showBackgroundDialog()
    }

    private fun openExternal() {
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.parse(url), if (audio) "audio/*" else "video/*")
            startActivity(i)
        } catch (_: Exception) { }
    }

    override fun onPause() {
        Motion.pauseAll(playAnims)
        Motion.pauseAll(bufAnims)
        // v3.4：开了「音频不中断 / 后台继续收听」就别在切后台时停掉播放。
        // 之前这里只停动画没停播放器，但焦点被别的应用抢走就断，
        // 现在由 AudioFocus 按三档策略接管。
        if (Prefs.audioKeepAlive()) {
            // 保持 player 存活；焦点回调负责 duck / 暂停 / 恢复
        } else {
            try { if (playing) { player?.pause(); playing = false } }
            catch (_: Exception) { }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (buffering) Motion.resumeAll(bufAnims)
        else if (playing) Motion.resumeAll(playAnims)
        if (Prefs.audioKeepAlive() && prepared && !playing) {
            try { player?.start(); playing = true } catch (_: Exception) { }
        }
    }

    override fun onDestroy() {
        // 页面销毁就撤掉常亮，后台续播时屏幕按系统设置正常熄灭
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hintDismiss?.let { main.removeCallbacks(it) }
        hintDismiss = null
        Motion.killAll(playAnims)
        Motion.killAll(bufAnims)
        cancelRenderWatchdog()
        AudioFocus.release(this)
        if (PlaybackBus.onRemoteStop === remoteStopCb) PlaybackBus.onRemoteStop = null

        val keep = Prefs.audioKeepAlive() && playing
        if (keep) {
            // v3.8.8：后台继续收听成立的关键 —— 页面销毁不 release 播放器，
            // MediaPlayer 由 PlaybackBus 单例强引用继续存活，Service 才能通过通知按钮控制它。
            // 视频只解绑画面，保留音频轨；前台服务与通知保持常驻，不在这里 stop。
            if (!audio) try { player?.setSurface(null) } catch (_: Exception) { }
            try { surface?.release() } catch (_: Exception) { }
            surface = null
            surfaceReady = false
        } else {
            // 先释放页面播放器（会断掉桥接引用），再停服务，避免 Service 重复 release
            releasePlayer()
            PlaybackService.stop(this)
            try { surface?.release() } catch (_: Exception) { }
            surface = null
            surfaceReady = false
        }
        super.onDestroy()
    }
}
