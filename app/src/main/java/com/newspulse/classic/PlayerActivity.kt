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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer as VlcMediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout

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

    private companion object {
        @Volatile private var activePlayers = 0
    }


    private val main = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var vlc: LibVLC? = null
    private var vlcPlayer: VlcMediaPlayer? = null
    private var vlcMedia: Media? = null
    private var usingVlc = false
    /** 4.0.8：视频主内核。纯 Java，HLS 与全屏都由它兜住，不会像 libVLC 那样把进程带走。 */
    private var exo: ExoPlayer? = null
    /** 点播（非直播）才有进度条；mp4 往期节目属于这一类。 */
    private var vodMode = false
    /** 4.0.7：系统内核失败次数，用来决定是否切 VLC。 */
    private var sysFail = 0
    private var onAirBadge: TextView? = null
    private var onAirAnim: android.animation.ObjectAnimator? = null
    private var vlcVoutListener: IVLCVout.OnNewVideoLayoutListener? = null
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
        activePlayers += 1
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
        isDemo = url.startsWith("demo://") || url.startsWith("local://")
        DebugLog.context("播放器/" + (if (audio) "音频" else "视频") + "/" + url)
        DebugLog.i("PLAY", "打开播放页 name=" + name + " audio=" + audio + " demo=" + isDemo)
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
    private fun build(): View = try {
        when (uiMode) {
            "elder" -> buildElderPlayer()
            "blind" -> buildBlindPlayer()
            else -> buildNormal()
        }
    } catch (t: Throwable) {
        // 播放页自己画崩了也不能把整个应用带走：给一张能退出的卡片
        DebugLog.e("PLAY", "播放页构建失败 url=$url", t)
        val c = this as Context
        Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            setPadding(Ui.dp(c, 20), Ui.dp(c, 60), Ui.dp(c, 20), Ui.dp(c, 20))
            addView(Ui.text(c, "播放页没能打开", 22f, Ui.TEXT, true))
            addView(Ui.text(c, (t.message ?: t.javaClass.simpleName), 13f, Ui.SUB).apply {
                setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 16))
            })
            addView(V4.primaryButton(c, "返回") { finish() })
        }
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

    // v4.0 播放器新增状态
    private var seekBar: android.widget.SeekBar? = null
    private var timeNow: TextView? = null
    private var timeTotal: TextView? = null
    private var videoOverlay: TextView? = null
    private var subtitleView: TextView? = null
    private var subtitleOn = false
    private var qualityIdx = 0
    private var qualityBtn: TextView? = null
    private var speedIdx = 1
    private var speedBtn: TextView? = null
    private var favBtn40: TextView? = null
    private var timerRun: Runnable? = null
    private var progressTick: Runnable? = null
    private var isDemo = false
    private var seeking = false
    private var preparedAt = 0L

    // ====================== v4.0 标准播放页（预览 14 / 15） ======================

    private fun buildNormal(): View {
        val c = this as Context
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        pageRoot = page
        page.addView(buildPlayerTopBar(c))
        if (audio) {
            val sv = Ui.scroll(c, buildAudio40(c))
            sv.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            page.addView(sv)
        } else {
            buildVideo40(c, page)
        }
        return page
    }

    private fun buildPlayerTopBar(c: Context): LinearLayout = Ui.horizontal(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 6))
        addView(V4.backChip(c) { Ui.exit(this@PlayerActivity) })
        addView(Ui.text(c, if (audio) "广播播放器" else "视频播放器", 16f, Ui.TEXT, true).apply {
            setPadding(Ui.dp(c, 10), 0, 0, 0)
        })
        addView(View(c).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        val pill = Ui.text(c, if (isDemo) "本地演示" else "直播流", 11.5f,
            if (isDemo) Ui.ACCENT else Ui.OK, true, Gravity.CENTER).apply {
            background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 5), Ui.dp(c, 10), Ui.dp(c, 5))
            isClickable = true; isFocusable = true
            contentDescription = "播放来源：" + (if (isDemo) "本地演示" else "直播流") + "。点按打开更多操作。"
            setOnClickListener { showMoreMenu() }
        }
        addView(pill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 32)
        ))
    }

    private fun hLine(c: Context): View = View(c).apply {
        background = Ui.shape(c, Ui.STROKE, 0, 1)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)
        )
    }

    // ---------- 音频 4.0 ----------

    private fun buildAudio40(c: Context): LinearLayout {
        val root = Ui.vertical(c).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 24))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val sched = Epg.forChannel(channelId, name)
        val hasEpg = sched !== Epg.NONE
        val nowText = when {
            hasEpg -> sched.now
            isDemo -> "拾闻 4.0 广播 · 本地演示音频"
            else -> "本频道暂无节目单"
        }

        // 蓝色大圆标
        val discWrap = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 142), Ui.dp(c, 142)).apply {
                setMargins(0, Ui.dp(c, 14), 0, Ui.dp(c, 4))
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        discWrap.addView(View(c).apply {
            layoutParams = FrameLayout.LayoutParams(Ui.dp(c, 142), Ui.dp(c, 142))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Ui.accentFill)
            }
            elevation = Ui.dp(c, 6).toFloat()
        })
        discWrap.addView(Ui.text(c, "♫", 56f, Ui.WHITE, true, Gravity.CENTER).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        })
        // 4.0.13：大圆标也能点按播放/暂停，不用只找底部小按钮
        discWrap.isClickable = true
        discWrap.isFocusable = true
        discWrap.contentDescription = "播放或暂停音频"
        discWrap.setOnClickListener { v -> Motion.pop(v); togglePlay() }
        root.addView(discWrap)

        // 正在直播胶囊
        root.addView(Ui.text(c, "● 正在直播", 12f, 0xFF4ADE80.toInt(), true, Gravity.CENTER).apply {
            background = Ui.shape(c, 0x1F22C55E, 0x3322C55E, 13, 1)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 5), Ui.dp(c, 12), Ui.dp(c, 5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 8)) }
        })

        // 频道名 / 节目名
        root.addView(Ui.text(c, name.ifBlank { if (audio) "广播播放器" else "视频播放器" },
            24f, Ui.TEXT, true, Gravity.CENTER))
        root.addView(Ui.text(c, nowText, 14f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 24), Ui.dp(c, 6), Ui.dp(c, 24), Ui.dp(c, 12))
        })

        // 进度或直播条
        if (isDemo) {
            val prog = Ui.horizontal(c).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(Ui.dp(c, 16), Ui.dp(c, 2), Ui.dp(c, 16), 0)
            }
            val sb = android.widget.SeekBar(c).apply {
                max = 1000
                progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
                thumbTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
                layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 32), 1f)
                contentDescription = "音频播放进度"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: android.widget.SeekBar?, p: Int, fromUser: Boolean) { }
                    override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) { seeking = true }
                    override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                        seeking = false
                        if (prepared) seekToProgress(seekBar?.progress ?: 0)
                    }
                })
            }
            seekBar = sb
            prog.addView(sb)
            timeNow = Ui.text(c, "0:00", 11.5f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 6), 0, 0, 0)
            }
            prog.addView(timeNow)
            timeTotal = Ui.text(c, " / 0:00", 11.5f, Ui.MUTED, false, Gravity.CENTER)
            prog.addView(timeTotal)
            root.addView(prog, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        } else {
            root.addView(Ui.text(c, "实时音频流 · 无法拖动进度", 12f, Ui.OK, false, Gravity.CENTER).apply {
                setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6))
            })
        }

        // 状态 / 缓冲 / 提示
        val st = Ui.text(c, "正在连接广播流…", 12f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 6), Ui.dp(c, 20), 0)
            contentDescription = "播放状态。正在连接广播流。"
        }
        status = st
        root.addView(st, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val br = Ui.text(c, "缓冲中   ○○○", 12f, Ui.SUB, true, Gravity.CENTER).apply {
            visibility = View.GONE
            setPadding(0, Ui.dp(c, 2), 0, 0)
        }
        bufferRow = br
        root.addView(br)
        val hb = Ui.text(c, "", 12f, Ui.WARN, false, Gravity.CENTER).apply {
            visibility = View.GONE
            background = Ui.shape(c, Ui.hintBg, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 16), Ui.dp(c, 4), Ui.dp(c, 16), Ui.dp(c, 4)) }
        }
        hintBar = hb
        root.addView(hb)

        // 主控制行：上一首 / 播放暂停 / 下一首
        val ctrl = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 6))
        }
        fun roundBtn(sym: String, size: Int, bgColor: Int, stroke: Int, fg: Int, read: String, act: () -> Unit): TextView =
            Ui.text(c, sym, if (size >= 60) 21f else 18f, fg, true, Gravity.CENTER).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgColor)
                    if (stroke != 0) setStroke(Ui.dp(c, 1), stroke)
                }
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, size), Ui.dp(c, size)).apply {
                    setMargins(Ui.dp(c, 14), 0, Ui.dp(c, 14), 0)
                }
                isClickable = true; isFocusable = true
                contentDescription = read
                setOnClickListener { v -> Motion.pop(v); act() }
            }
        ctrl.addView(roundBtn("⏮", 46, Ui.SURFACE2, Ui.STROKE, Ui.TEXT, "上一首", { switchAudioChannel(-1) }))
        val pb = roundBtn("❚❚", 64, Ui.accentFill, 0, Ui.WHITE, "暂停或继续播放", { togglePlay() })
        playBtn = pb
        ctrl.addView(pb)
        ctrl.addView(roundBtn("⏭", 46, Ui.SURFACE2, Ui.STROKE, Ui.TEXT, "下一首", { switchAudioChannel(1) }))
        root.addView(ctrl)

        // 倍速 / 定时关闭 / 收藏
        val sec = Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 6))
        }
        fun smallBtn(label: String, read: String, act: () -> Unit): TextView =
            V4.btnText(c, label, 12.5f, Ui.TEXT, false).apply {
                background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
                minHeight = Ui.dp(c, 40)
                gravity = Gravity.CENTER
                isClickable = true; isFocusable = true
                contentDescription = read
                setOnClickListener { v -> Motion.pop(v); act() }
            }
        val sp = smallBtn("倍速 " + speedLabel(), "倍速播放，当前" + speedLabel()) { cycleSpeed() }
        speedBtn = sp
        val tm = smallBtn("定时关闭", "定时关闭播放器") { showSleepTimer() }
        val fav = smallBtn(favLabel(), "收藏或取消收藏本频道") { toggleRadioFav() }
        favBtn40 = fav
        listOf(sp, tm, fav).forEachIndexed { i, v ->
            sec.addView(v, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f).apply {
                setMargins(if (i == 0) 0 else Ui.dp(c, 6), 0, 0, 0)
            })
        }
        root.addView(sec, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // 接下来
        root.addView(Ui.section(c, "接下来"), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val card = V4.card(c, 2, 12, 4)
        val list = if (hasEpg && sched.all.isNotEmpty()) sched.all.take(6)
        else listOf(
            "现在" to nowText,
            "稍后" to "拾闻快讯 · 整点播报",
            "2027 跨年" to "迈进 2027 · 倒计时特别节目"
        )
        list.forEachIndexed { i, (t, n) ->
            val row = Ui.horizontal(c).apply {
                setPadding(Ui.dp(c, 12), Ui.dp(c, 11), Ui.dp(c, 12), Ui.dp(c, 11))
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(Ui.text(c, t, 12.5f, if (i == 0) Ui.ACCENT else Ui.MUTED, true).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 74), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            row.addView(Ui.text(c, n, 14f, Ui.TEXT, i == 0).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            card.addView(row)
            if (i < list.lastIndex) card.addView(Ui.divider(c))
        }
        root.addView(card)
        return root
    }

    // ---------- 视频 4.0 ----------

    private fun buildVideo40(c: Context, page: LinearLayout) {
        val wrap = AspectStage(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, stageHeight()
            )
            setBackgroundColor(Ui.BLACK)
        }
        val tv = TextureView(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            contentDescription = "视频播放画面区。当前播放：${name.ifBlank { "视频播放器" }}。"
        }
        tv.tag = "video_stage"
        tv.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            if (w > 0 && h > 0) {
                try { tv.surfaceTexture?.let { syncBufferSize(it, w, h) } } catch (_: Exception) { }
            }
        }
        texture = tv
        wrap.addView(tv)

        // 字幕层
        val sub = Ui.text(c, if (isDemo) "拾闻 4.0 · 本地演示片" else "直播字幕", 13f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.shape(c, 0xB3000000.toInt(), 0, 6)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 4), Ui.dp(c, 10), Ui.dp(c, 4))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = Ui.dp(c, 14) }
            visibility = View.GONE
        }
        subtitleView = sub
        wrap.addView(sub)

        // 中央播放/暂停浮层（暂停时显示；播放时隐藏不挡画面）
        val overlay = Ui.text(c, "▶", 24f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x73000000)
                setStroke(Ui.dp(c, 1), 0x66FFFFFF)
            }
            layoutParams = FrameLayout.LayoutParams(Ui.dp(c, 60), Ui.dp(c, 60)).apply {
                gravity = Gravity.CENTER
            }
            isClickable = true; isFocusable = true
            contentDescription = "播放或暂停视频"
            setOnClickListener { v -> Motion.pop(v); togglePlay() }
        }
        videoOverlay = overlay
        playBtn = overlay
        wrap.addView(overlay)
        // 4.0.13：点画面任意位置都能播放/暂停；全屏时由 texture 自己的点击接管显示控制条
        wrap.isClickable = true
        wrap.isFocusable = true
        wrap.contentDescription = "视频播放画面区，点按播放或暂停"
        wrap.setOnClickListener { v -> Motion.pop(v); togglePlay() }
        videoWrap = wrap
        page.addView(wrap)

        val content = Ui.vertical(c).apply {
            setPadding(0, 0, 0, Ui.dp(c, 24))
        }

        // 进度条
        val prog = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), 0)
        }
        val sb = android.widget.SeekBar(c).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
            thumbTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT)
            layoutParams = LinearLayout.LayoutParams(0, Ui.dp(c, 32), 1f)
            contentDescription = "视频播放进度"
        }
        seekBar = sb
        if (isDemo || vodMode) {
            sb.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, p: Int, fromUser: Boolean) { }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) { seeking = true }
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                    seeking = false
                    if (prepared) seekToProgress(seekBar?.progress ?: 0)
                }
            })
        } else {
            sb.isEnabled = false
            sb.progress = 1000
        }
        prog.addView(sb)
        // 直播「ON AIR」标记：播放时闪烁，暂停/停止时常亮
        val air = Ui.text(c, "ON AIR", 8.5f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.shape(c, 0xFFE5484D.toInt(), 0, 5)
            setPadding(Ui.dp(c, 5), Ui.dp(c, 1), Ui.dp(c, 5), Ui.dp(c, 1))
            letterSpacing = 0.06f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 4), 0, Ui.dp(c, 6), 0) }
            visibility = if (isDemo) View.GONE else View.VISIBLE
            contentDescription = "直播信号 ON AIR"
        }
        onAirBadge = air
        prog.addView(air)
        timeNow = Ui.text(c, if (isDemo) "0:00" else "● 直播中", 11.5f,
            if (isDemo) Ui.SUB else Ui.OK, isDemo.not(), Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 6), 0, 0, 0)
        }
        prog.addView(timeNow)
        timeTotal = Ui.text(c, if (isDemo) " / 0:00" else " 实时", 11.5f, Ui.MUTED, false, Gravity.CENTER)
        prog.addView(timeTotal)
        content.addView(prog, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // 高清 / 字幕 / 全屏
        val tools = Ui.horizontal(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 4))
        }
        fun toolBtn(label: String, read: String, act: () -> Unit): TextView =
            V4.btnText(c, label, 12.5f, Ui.TEXT, false).apply {
                background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 10, 1)
                minHeight = Ui.dp(c, 40)
                gravity = Gravity.CENTER
                isClickable = true; isFocusable = true
                contentDescription = read
                setOnClickListener { v -> Motion.pop(v); act() }
            }
        val q = toolBtn("高清", "清晰度切换，当前高清") { cycleQuality() }
        qualityBtn = q
        val subBtn = toolBtn("字幕", "开关字幕") { toggleSubtitle() }
        val fs = toolBtn("全屏", "全屏播放。切换到横屏全屏模式") { toggleFullscreen() }
        val audioBtn = toolBtn("听音频", "切换到音频播放器，只收听声音") { switchToAudio() }
        listOf(q, subBtn, fs, audioBtn).forEachIndexed { i, v ->
            tools.addView(v, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f).apply {
                setMargins(if (i == 0) 0 else Ui.dp(c, 8), 0, 0, 0)
            })
        }
        content.addView(tools, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // 状态 / 缓冲 / 提示
        val st = Ui.text(c, if (isDemo) "本地演示 · 正在准备播放" else "正在连接视频流…",
            11.5f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), 0)
        }
        status = st
        content.addView(st, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val br = Ui.text(c, "缓冲中   ○○○", 11.5f, Ui.SUB, true, Gravity.CENTER).apply {
            visibility = View.GONE
        }
        bufferRow = br
        content.addView(br)
        val hb = Ui.text(c, "", 12f, Ui.WARN, false, Gravity.CENTER).apply {
            visibility = View.GONE
            background = Ui.shape(c, Ui.hintBg, Ui.STROKE, 10, 1)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), 0) }
        }
        hintBar = hb
        content.addView(hb)

        // 简介
        content.addView(Ui.section(c, "简介"), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) })
        val info = V4.card(c, 14, 12, 4)
        info.addView(Ui.text(c, name.ifBlank { "拾闻 4.0 视频播放器" }, 16f, Ui.TEXT, true))
        info.addView(Ui.text(c,
            (if (isDemo) "正在播放 · 本地演示" else "正在播放 · 直播流") + "  ·  拾闻 " + AppVer.NAME,
            12f, Ui.ACCENT, true).apply { setPadding(0, Ui.dp(c, 6), 0, 0) })
        info.addView(Ui.text(c, if (isDemo)
            "内置本地演示片，用于验证 16:9 舞台、进度拖动、字幕层、横屏全屏与暂停续播，不消耗流量、不需要联网。"
        else
            "当前正在播放直播流：$url\n若画面加载失败，可在右上角「直播流」菜单里重新检测或用其他应用打开。",
            13f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
            setLineSpacing(Ui.dp(c, 4).toFloat(), 1.15f)
        })
        content.addView(info)

        // 相关视频：只列真实抓取到的公开视频，点进去先提示“正在获取视频源”，无源走第三方确认
        val entries = if (isDemo) emptyList() else VideoSources.related(name, 3)
        if (entries.isNotEmpty()) {
            content.addView(Ui.section(c, "相关视频"), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 6), 0, 0) })
            val rel = V4.card(c, 2, 12, 4)
            entries.forEachIndexed { i, e ->
                val row = Ui.horizontal(c).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setPadding(Ui.dp(c, 10), Ui.dp(c, 9), Ui.dp(c, 10), Ui.dp(c, 9))
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true; isFocusable = true
                    setOnClickListener { v ->
                        Motion.pop(v)
                        if (!e.link.startsWith("http")) { showHint("该条目没有可用的视频源"); return@setOnClickListener }
                        showHint("正在获取视频源…")
                        val handle = ProgressCard.show(this@PlayerActivity, "正在获取视频源…",
                            listOf("正在解析：${e.title}"))
                        VideoSources.resolve(e.link) { media ->
                            handle.dismiss()
                            if (media.isNullOrBlank()) {
                                showHint("当前视频没有站内视频源，需要前往第三方应用打开")
                                ThirdPartyVideo.confirmOpen(this@PlayerActivity, e.link)
                                return@resolve
                            }
                            val j = Intent(this@PlayerActivity, PlayerActivity::class.java)
                            j.putExtra("url", media)
                            j.putExtra("link", e.link)
                            j.putExtra("audio", false)
                            j.putExtra("stream", "video")
                            j.putExtra("name", e.title)
                            j.putExtra("ui_mode", "normal")
                            startActivity(j)
                            finish()
                        }
                    }
                }
                row.addView(Ui.text(c, "▶", 16f, Ui.WHITE, true, Gravity.CENTER).apply {
                    background = Ui.shape(c, Ui.accentFill, 0, 8)
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 78), Ui.dp(c, 48)).apply {
                        setMargins(0, 0, Ui.dp(c, 10), 0)
                    }
                })
                val col = Ui.vertical(c).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    gravity = Gravity.CENTER_VERTICAL
                }
                col.addView(Ui.text(c, e.title, 14f, Ui.TEXT, true))
                col.addView(Ui.text(c, e.source + if (e.date.isNotBlank()) " · ${e.date}" else "", 11.5f, Ui.SUB).apply {
                    setPadding(0, Ui.dp(c, 4), 0, 0)
                })
                row.addView(col)
                rel.addView(row)
                if (i < entries.lastIndex) rel.addView(Ui.divider(c))
            }
            content.addView(rel)
        }

        val sv = Ui.scroll(c, content)
        sv.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        page.addView(sv)
    }

    // ---------- 4.0 播放器交互辅助 ----------

    private fun speedLabel(): String = when (speedIdx) {
        0 -> "0.75x"; 2 -> "1.25x"; 3 -> "1.5x"; else -> "1.0x"
    }

    private fun cycleSpeed() {
        speedIdx = (speedIdx + 1) % 4
        val sp = when (speedIdx) { 0 -> 0.75f; 2 -> 1.25f; 3 -> 1.5f; else -> 1.0f }
        speedBtn?.text = "倍速 " + speedLabel()
        speedBtn?.contentDescription = "倍速播放，当前" + speedLabel()
        try {
            if (exo != null) {
                exo?.setPlaybackSpeed(sp)
            } else if (usingVlc) {
                vlcPlayer?.setRate(sp)
            } else {
                val mp = player
                if (mp != null && prepared) {
                    @Suppress("DEPRECATION")
                    val params = mp.playbackParams ?: android.media.PlaybackParams()
                    params.speed = sp
                    mp.playbackParams = params
                    if (playing) { try { mp.start() } catch (_: Exception) { } }
                }
            }
        } catch (_: Exception) {
            showHint("当前设备/流不支持变速播放，已记录所选倍速：" + speedLabel())
        }
        showHint("播放倍速：" + speedLabel())
    }

    private fun showSleepTimer() {
        fun arm(minutes: Int) {
            timerRun?.let { main.removeCallbacks(it) }
            timerRun = null
            if (minutes <= 0) { showHint("已关闭定时停止"); return }
            val r = Runnable {
                if (playing) togglePlay()
                showHint("定时 $minutes 分钟已到，已暂停播放")
                timerRun = null
            }
            timerRun = r
            main.postDelayed(r, minutes * 60_000L)
            showHint("将在 $minutes 分钟后自动暂停播放")
        }
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "定时关闭", listOf(
            "到点后自动暂停当前播放，不会退出页面。",
            "已开启：${if (timerRun != null) "有定时任务" else "未设置"}"
        ), listOf(
            "15 分钟" to { arm(15) },
            "30 分钟" to { arm(30) },
            "60 分钟" to { arm(60) },
            "关闭定时" to { arm(0) }
        ))
    }

    private fun radioKey(): String = channelId.ifBlank { name.ifBlank { "demo-radio" } }

    private fun isRadioFav(): Boolean =
        Prefs.radioFav().split(",").any { it.trim() == radioKey() }

    private fun favLabel(): String = if (isRadioFav()) "★ 已收藏" else "☆ 收藏"

    private fun toggleRadioFav() {
        val cur = Prefs.radioFav().split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
        val key = radioKey()
        if (cur.contains(key)) {
            cur.remove(key)
            showHint("已取消收藏该频道")
        } else {
            cur.add(key)
            showHint("已收藏该频道")
        }
        Prefs.setRadioFav(cur.joinToString(","))
        favBtn40?.text = favLabel()
        favBtn40?.contentDescription = if (isRadioFav()) "已收藏，点击取消收藏" else "收藏本频道"
    }

    private fun switchAudioChannel(delta: Int) {
        // 4.0.16：只切真正启用的广播频道，绝不把「暂未接入」占位或 demo:// 本地演示当下一台
        val list = LiveSources.audio().filter {
            it.enabled && it.name != "暂未接入" && it.lanUrl.isNotBlank()
        }
        if (list.size <= 1) {
            val p = exo
            if (delta < 0 && p != null && prepared) {
                try { p.seekTo(0); if (!p.isPlaying) p.play(); playing = true; updatePlayUi() } catch (_: Exception) { }
                showHint("已回到开头")
            } else showHint("暂时没有更多广播频道")
            return
        }
        val cur = list.indexOfFirst { it.id == channelId || it.name == name }.let { if (it < 0) 0 else it }
        val next = ((cur + delta) % list.size + list.size) % list.size
        val ch = list[next]
        if (!NetEnv.current.canPlay || ch.lanUrl.isBlank()) {
            ChoiceCard.show(this, SelfCheck.LEVEL_YELLOW, "当前无法切换广播频道",
                listOf("该频道需要连接内网才能收听。", "当前网络：${NetEnv.current.label} · ${NetEnv.current.blockReason}"),
                listOf("知道了" to { }))
            return
        }
        try { playing = false; releasePlayer() } catch (_: Exception) { }
        val j = Intent(this, PlayerActivity::class.java)
        j.putExtra("url", ch.lanUrl)
        j.putExtra("audio", true)
        j.putExtra("name", ch.name)
        j.putExtra("channel_id", ch.id)
        j.putExtra("ui_mode", "normal")
        startActivity(j)
        finish()
    }

    private fun cycleQuality() {
        qualityIdx = (qualityIdx + 1) % 3
        val q = when (qualityIdx) { 0 -> "高清"; 1 -> "超清"; else -> "标清" }
        qualityBtn?.text = q
        qualityBtn?.contentDescription = "清晰度切换，当前$q"
        showHint(if (isDemo) "演示片为单码率；已切换清晰度档位显示为「$q」" else "已选择「$q」档位（以直播源实际码率为准）")
    }

    private fun toggleSubtitle() {
        subtitleOn = !subtitleOn
        subtitleView?.visibility = if (subtitleOn && playing) View.VISIBLE else View.GONE
        showHint(if (subtitleOn) "字幕已开启" else "字幕已关闭")
    }

    private fun updatePlayUi() {
        val p = playBtn ?: return
        val sym = if (uiMode == "normal") { if (playing) "❚❚" else "▶" } else { if (playing) "暂停" else "继续播放" }
        Motion.swap(p, sym)
        p.contentDescription = if (playing) "正在播放。双击暂停。" else "已暂停。双击继续播放。"
        if (!audio && uiMode == "normal" && p === videoOverlay) {
            p.visibility = if (playing) View.GONE else View.VISIBLE
        }
        subtitleView?.visibility = if (subtitleOn && playing) View.VISIBLE else View.GONE
        fsPlayBtn?.text = if (playing) "暂停" else "继续播放"

        // 直播 ON 标记：播放时闪，暂停时停
        onAirBadge?.let { v ->
            if (isDemo) {
                v.visibility = View.GONE
            } else {
                v.visibility = View.VISIBLE
                if (playing) {
                    if (onAirAnim == null) onAirAnim = Ui.blink(v, 800L)
                } else {
                    onAirAnim?.cancel(); onAirAnim = null
                    v.alpha = 1f
                }
            }
        }
        liveTag?.let { v ->
            if (playing) {
                if (v.tag != "blink_on") { v.tag = "blink_on"; Ui.blink(v, 900L) }
            } else {
                v.animate().cancel(); v.alpha = 1f
            }
        }
    }

    private fun formatTime(ms: Int): String {
        if (ms <= 0) return "0:00"
        val sec = ms / 1000
        val m = sec / 60; val s = sec % 60
        val h = m / 60; val mm = m % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, mm, s) else String.format("%d:%02d", mm, s)
    }

    private fun startProgressTicker() {
        stopProgressTicker()
        val r = object : Runnable {
            override fun run() {
                tickProgress()
                main.postDelayed(this, 400L)
            }
        }
        progressTick = r
        main.postDelayed(r, 400L)
    }

    private fun stopProgressTicker() {
        progressTick?.let { main.removeCallbacks(it) }
        progressTick = null
    }

    private fun seekToProgress(progress: Int) {
        val p = exo
        if (p != null) {
            val dur = try { p.duration } catch (_: Exception) { -1L }
            if (dur > 0) {
                try { p.seekTo(progress.toLong() * dur / 1000L) } catch (_: Exception) { }
            }
            return
        }
        if (usingVlc) {
            val vp = vlcPlayer ?: return
            val dur = try { vp.length } catch (_: Exception) { -1L }
            if (dur > 0) {
                try { vp.time = (progress.toLong() * dur / 1000L).coerceAtLeast(0L) } catch (_: Exception) { }
            }
        } else {
            val mp = player ?: return
            val dur = try { mp.duration } catch (_: Exception) { -1 }
            if (dur > 0) {
                try { mp.seekTo((progress.toLong() * dur / 1000L).toInt()) } catch (_: Exception) { }
            }
        }
    }

    private fun tickProgress() {
        if (!prepared || seeking) return
        val p = exo
        if (p != null) {
            val dur = try { p.duration } catch (_: Exception) { -1L }
            val pos = try { p.currentPosition } catch (_: Exception) { 0L }
            if (vodMode && dur > 0) {
                seekBar?.let { it.progress = (pos * 1000 / dur).toInt().coerceIn(0, 1000) }
                timeNow?.text = formatTime(pos.toInt())
                timeTotal?.text = " / " + formatTime(dur.toInt())
            } else if (!audio) {
                timeNow?.text = if (playing) "● 直播中" else "已暂停"
            }
            return
        }
        if (usingVlc) {
            val vp = vlcPlayer ?: return
            val dur = try { vp.length.toInt() } catch (_: Exception) { -1 }
            val pos = try { vp.time.toInt() } catch (_: Exception) { 0 }
            if (isDemo && dur > 0) {
                val sb = seekBar
                if (sb != null) sb.progress = (pos.toLong() * 1000 / dur).toInt().coerceIn(0, 1000)
                timeNow?.text = formatTime(pos)
                timeTotal?.text = " / " + formatTime(dur)
            } else if (!audio) {
                timeNow?.text = if (playing) "● 直播中" else "已暂停"
            }
            return
        }
        val mp = player ?: return
        val dur = try { mp.duration } catch (_: Exception) { 0 }
        val pos = try { mp.currentPosition } catch (_: Exception) { 0 }
        if (isDemo && dur > 0) {
            val sb = seekBar
            if (sb != null) sb.progress = (pos.toLong() * 1000 / dur).toInt().coerceIn(0, 1000)
            timeNow?.text = formatTime(pos)
            timeTotal?.text = " / " + formatTime(dur)
        } else if (!audio) {
            timeNow?.text = if (playing) "● 直播中" else "已暂停"
        }
    }

    /** 本地演示素材：把 assets 复制到 cacheDir 后返回本地绝对路径；直播流原样返回。 */
    private fun dataSource(): String {
        if (url.startsWith("demo://") || url.startsWith("local://")) {
            // 演示素材以 base64 文本随 assets 打包，运行时解码到 cacheDir 后交给 MediaPlayer。
            val name = if (audio) "demo_audio" else "demo_video"
            val ext = if (audio) "m4a" else "mp4"
            val f = java.io.File(cacheDir, "$name.$ext")
            if (!f.exists() || f.length() < 1024) {
                val text = assets.open("$name.b64").bufferedReader().use { it.readText() }
                val bytes = android.util.Base64.decode(text.trim(), android.util.Base64.DEFAULT)
                val tmp = java.io.File(cacheDir, "$name.tmp")
                tmp.outputStream().use { it.write(bytes) }
                if (!tmp.renameTo(f)) { tmp.copyTo(f, true); tmp.delete() }
            }
            return f.absolutePath
        }
        if (url.startsWith("file://")) return Uri.parse(url).path ?: url
        return url
    }

    private fun buildNormalLegacy(): View {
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
                setMargins(0, 0, 0, 0)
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
        texture?.isClickable = false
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
        val p = exo
        if (p != null) {
            if (!prepared) {
                setStatus(if (audio) "还在连接音频，稍等一下" else "还在准备画面，稍等一下", false)
                return
            }
            if (p.isPlaying) p.pause() else p.play()
            playing = p.isPlaying
            updatePlayUi()
            if (playing) Motion.resumeAll(playAnims) else Motion.pauseAll(playAnims)
            return
        }
        if (usingVlc) {
            val vp = vlcPlayer ?: run {
                setStatus("VLC 还在加载视频，稍等一下", false)
                return
            }
            if (!prepared) { setStatus("VLC 还在连接视频流，稍等一下", false); return }
            try {
                if (playing) { vp.pause(); playing = false } else { vp.play(); playing = true }
            } catch (_: Exception) { return }
            updatePlayUi()
            if (playing) Motion.resumeAll(playAnims) else Motion.pauseAll(playAnims)
            return
        }
        val mp = player ?: run {
            setStatus(if (audio) "还在连接音频，稍等一下" else "还在准备画面，稍等一下", false)
            return
        }
        if (!prepared) { setStatus(if (audio) "还在连接音频，稍等一下" else "还在准备画面，稍等一下", false); return }
        if (playing) { mp.pause(); playing = false } else { mp.start(); playing = true }
        updatePlayUi()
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
                // 4.0.8：buffer 尺寸交给 ExoPlayer 自己设，手改会和它打架
                surface = Surface(st)
                surfaceReady = true
                applyAspect(w)
                prepareVideoPlayer()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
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
        val w = resources.displayMetrics.widthPixels
        val ratio = if (videoW > 0 && videoH > 0)
            videoW.toFloat() / videoH.toFloat() else 16f / 9f
        return (w / ratio).toInt().coerceAtLeast(Ui.dp(this, 180))
    }

    /**
     * 4.0.7：网络视频改成「系统内核优先、VLC 兜底」。
     * libVLC 是原生库，一旦在某个流上崩掉，Java 层 catch 不住，整页直接闪退回桌面；
     * 系统 MediaPlayer 出错只会回调 onError，不会带走进程。HLS 大多数机型也能直接放。
     */
    private fun prepareVideoPlayer() {
        if (audio || url.isBlank()) return
        // 4.0.8：视频统一走 ExoPlayer；它起不来才退回系统 MediaPlayer。
        // libVLC 不再自动参与视频播放，避免原生库在个别流上直接把页面带走。
        if (startExoVideo()) return
        if (prepareVideoPlayerSystem()) return
        playerError("7001", "播放器没能启动",
            "ExoPlayer 与系统内核都没有成功初始化。可换一个网络或点「用其他应用打开」。")
    }

    /** ExoPlayer 视频内核：HLS / MP4 / 本地文件 / 直播流统一入口。 */
    private fun startExoVideo(): Boolean {
        val tv = texture ?: return false
        return try {
            releasePlayer()
            val p = ExoPlayer.Builder(this).build()
            exo = p
            usingVlc = false
            vodMode = !isDemo && !url.contains(".m3u8", true) && !url.startsWith("rtsp")
            prepared = false
            playing = false
            videoRendered = false
            videoW = 0
            videoH = 0
            p.videoComponent?.setVideoTextureView(tv)
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_BUFFERING -> showBuffering(true)
                        Player.STATE_READY -> {
                            showBuffering(false)
                            prepared = true
                            playing = p.isPlaying
                            vodMode = !p.isCurrentMediaItemLive
                            seekBar?.isEnabled = vodMode
                            val d = p.duration
                            if (d > 0) timeTotal?.text = " / " + formatTime(d.toInt())
                            updatePlayUi()
                            startProgressTicker()
                            startPlayMotion()
                            bindAudioFocus()
                            setStatus(if (isDemo) "本地演示 · 正在播放" else "视频流 · 正在播放", true)
                            if (!videoRendered) scheduleRenderWatchdog()
                        }
                        Player.STATE_ENDED -> finishPlayback()
                        else -> { }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (prepared) updatePlayUi()
                }

                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.width <= 0 || size.height <= 0) return
                    videoW = size.width
                    videoH = size.height
                    videoRendered = true
                    cancelRenderWatchdog()
                    hideHint()
                    applyAspect(texture?.width ?: 0)
                    Prefs.putRaw("np_playing", "")
                }

                override fun onPlayerError(error: PlaybackException) {
                    cancelRenderWatchdog()
                    Motion.killAll(bufAnims)
                    showBuffering(false)
                    prepared = false
                    playing = false
                    updatePlayUi()
                    DebugLog.e("PLAY", "ExoPlayer 错误 type=" + error.errorCode + " url=" + url, error)
                    val reason = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                            "网络连接失败或超时，直播/视频地址在当前网络不可达。"
                        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                            "服务器返回了错误状态，地址可能已失效。"
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                            "这个视频的封装或编码本机解不了。"
                        PlaybackException.ERROR_CODE_DECODING_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                            "解码器处理不了这个视频（可能是 4K / H.265）。"
                        else -> "播放器返回错误：" + (error.message ?: "未知原因")
                    }
                    playerError("7002", "播放失败", reason)
                }
            })
            val uri = if (isDemo || url.startsWith("file://")) {
                Uri.fromFile(java.io.File(dataSource()))
            } else Uri.parse(url)
            p.setMediaItem(MediaItem.fromUri(uri))
            Prefs.putRaw("np_playing", "exo|" + url)
            setStatus(if (isDemo) "正在加载本地演示…" else "正在连接视频流…", false)
            p.prepare()
            p.playWhenReady = true
            true
        } catch (t: Throwable) {
            DebugLog.e("PLAY", "ExoPlayer 启动失败 url=" + url, t)
            runCatching { exo?.release() }
            exo = null
            false
        }
    }

    private fun releaseExo() {
        try { exo?.stop() } catch (_: Exception) { }
        try { exo?.release() } catch (_: Exception) { }
        exo = null
    }

    /** 播放失败：自己的白色卡片，给错误码、原因和可执行动作，不用系统黑框。 */
    private fun playerError(code: String, title: String, reason: String) {
        if (isFinishing || isDestroyed) return
        val codeLine = "错误码 $code"
        setStatus(title + " · " + codeLine, false)
        WhiteCard.show(
            this, title,
            listOf(reason, "地址：" + (if (url.length > 64) url.take(64) + "…" else url)),
            codeLine,
            listOf(
                "重试" to {
                    retryCount = 0
                    sysFail = 0
                    prepareVideoPlayer()
                },
                "返回主菜单" to {
                    finish()
                },
                "用其他应用打开" to { openExternal() }
            )
        )
    }

    private fun isNetworkSource(): Boolean {
        val u = url.lowercase()
        return !isDemo && (u.startsWith("http") || u.startsWith("rtsp") || u.startsWith("rtmp") || u.startsWith("rtp"))
    }

    /** 4.0.4：优先 libVLC，HLS / RTSP / RTMP / HTTP / 本地文件都走同一套解码。 */
    private fun startVlcVideo(): Boolean {
        val tv = texture ?: return false
        // 上次用 VLC 播这个地址整机崩溃过：本次直接走系统解码，不再重复踩坑
        if (url.isNotBlank() && Prefs.raw("np_vlc_bad") == url) {
            DebugLog.w("PLAY", "VLC 上次在该源崩溃，改用系统解码：$url")
            showHint("上次这个源用 VLC 播放崩溃过，本次改用系统解码")
            return false
        }
        return try {
            releasePlayer()
            if (vlc == null) {
                // 4.0.5：优先稳定。软件解码几乎不会因为厂商硬解驱动崩，
                // 卡顿由缓存与丢帧策略兜住；确实需要硬解可在播放页手动切「硬解」。
                val opts = arrayListOf(
                    "--network-caching=2000",
                    "--live-caching=1200",
                    "--file-caching=800",
                    "--avcodec-hw=none",
                    "--no-video-title-show",
                    "--no-osd",
                    "--no-audio-time-stretch",
                    "--rtsp-tcp",
                    "--http-reconnect",
                    "--drop-late-frames",
                    "--no-skip-frames",
                    "--clock-jitter=0"
                )
                vlc = LibVLC(applicationContext, opts)
            }
            val lib = vlc ?: return false
            val mp = VlcMediaPlayer(lib)
            val source = if (isDemo || url.startsWith("file://")) {
                Uri.fromFile(java.io.File(dataSource()))
            } else {
                Uri.parse(url)
            }
            val media = Media(lib, source)
            try { media.setHWDecoderEnabled(false, false) } catch (_: Exception) { }
            if (!isDemo) {
                try { media.addOption(":network-caching=1200") } catch (_: Exception) { }
                try { media.addOption(":live-caching=800") } catch (_: Exception) { }
                try { media.addOption(":http-reconnect=true") } catch (_: Exception) { }
            }
            try { mp.setVideoScale(VlcMediaPlayer.ScaleType.SURFACE_BEST_FIT) } catch (_: Exception) { }
            val vout = mp.vlcVout
            vout.setVideoView(tv)
            val layoutListener = IVLCVout.OnNewVideoLayoutListener { _, width, height, _, _, sarNum, sarDen ->
                if (width > 0 && height > 0) {
                    videoW = width
                    videoH = height
                    applyAspect(tv.width)
                }
            }
            vlcVoutListener = layoutListener
            vout.attachViews(layoutListener)
            mp.setEventListener { ev -> onVlcEvent(ev) }
            mp.media = media
            vlcPlayer = mp
            vlcMedia = media
            usingVlc = true
            Prefs.putRaw("np_playing", "vlc|" + url)
            DebugLog.context("播放器/VLC/" + url)
            prepared = false
            playing = false
            videoRendered = false
            videoW = 0
            videoH = 0
            setStatus(if (isDemo) "VLC · 正在加载本地演示…" else "VLC · 正在连接视频流…", false)
            mp.play()
            true
        } catch (t: Throwable) {
            releaseVlcPlayback()
            usingVlc = false
            showHint("VLC 内核初始化失败，已回退系统播放器")
            false
        }
    }

    private fun onVlcEvent(ev: VlcMediaPlayer.Event) {
        try { handleVlcEvent(ev) } catch (t: Throwable) {
            DebugLog.e("PLAY", "处理 VLC 事件失败 type=" + ev.type, t)
        }
    }

    private fun handleVlcEvent(ev: VlcMediaPlayer.Event) {
        when (ev.type) {
            VlcMediaPlayer.Event.Opening -> {
                if (usingVlc) setStatus(if (isDemo) "VLC · 正在打开本地演示…" else "VLC · 正在打开视频流…", false)
            }
            VlcMediaPlayer.Event.Buffering -> {
                val b = ev.buffering
                if (b > 0f && b < 100f) showBuffering(true) else if (b >= 100f) showBuffering(false)
            }
            VlcMediaPlayer.Event.Playing -> {
                if (!usingVlc) return
                prepared = true
                playing = true
                preparedAt = System.currentTimeMillis()
                if (buffering) showBuffering(false)
                updatePlayUi()
                startProgressTicker()
                startPlayMotion()
                bindAudioFocus()
                setStatus(if (isDemo) "本地演示 · 正在播放（VLC）" else "VLC · 正在播放", true)
                if (!videoRendered) scheduleRenderWatchdog()
            }
            VlcMediaPlayer.Event.Vout -> {
                if (ev.voutCount > 0 && usingVlc) {
                    videoRendered = true
                    // 画面已经出来，说明这次 VLC 没崩，撤掉崩溃保护标记
                    Prefs.putRaw("np_playing", "")
                    Prefs.putRaw("np_vlc_bad", "")
                    cancelRenderWatchdog()
                    hideHint()
                    setStatus(if (isDemo) "本地演示 · 画面已出" else "视频流 · 画面已出", true)
                }
            }
            VlcMediaPlayer.Event.LengthChanged -> {
                val d = ev.lengthChanged
                if (d > 0) { try { timeTotal?.text = " / " + formatTime(d.toInt()) } catch (_: Exception) { } }
            }
            VlcMediaPlayer.Event.EndReached -> finishPlayback()
            VlcMediaPlayer.Event.Paused -> { playing = false; updatePlayUi() }
            VlcMediaPlayer.Event.Stopped -> { playing = false; updatePlayUi() }
            VlcMediaPlayer.Event.EncounteredError -> {
                if (!usingVlc) return
                cancelRenderWatchdog()
                Motion.killAll(bufAnims)
                if (buffering) showBuffering(false)
                prepared = false
                playing = false
                updatePlayUi()
                setStatus("VLC · 视频流加载失败", false)
                DebugLog.w("PLAY", "VLC 解码失败 attempt=$retryCount url=$url")
                val attempt = ++retryCount
                when (attempt) {
                    1 -> {
                        showHint("VLC 播不了这个源，改用系统解码重试…")
                        main.postDelayed({
                            if (!audio && !isFinishing) {
                                releaseVlcPlayback()
                                usingVlc = false
                                prepareVideoPlayerSystem()
                            }
                        }, 500L)
                    }
                    2, 3 -> {
                        showHint("系统解码也不行，回到 VLC 再试（第 ${attempt - 1} 次）…")
                        main.postDelayed({
                            if (!audio && !isFinishing) prepareVideoPlayer()
                        }, 1200L)
                    }
                    else -> showHint("两种解码内核都打不开这个源，请检查内网连接，或点「用其他应用打开」。")
                }
            }
        }
    }

    /** 系统 MediaPlayer 兜底（VLC 内核不可用时，例如缺少当前 ABI 的 so）。 */
    private fun prepareVideoPlayerSystem(): Boolean {
        val s = surface
        if (s == null || audio || url.isBlank()) return false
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
            mp.setSurface(s)
            mp.setDataSource(dataSource())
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
                preparedAt = System.currentTimeMillis()
                try { videoW = p.videoWidth; videoH = p.videoHeight } catch (_: Exception) { }
                p.start()
                playing = true
                updatePlayUi()
                startProgressTicker()
                try { timeTotal?.text = " / " + formatTime(p.duration) } catch (_: Exception) { }
                startPlayMotion()
                bindAudioFocus()
                if (buffering) showBuffering(false)
                else setStatus(if (isDemo) "本地演示 · 正在播放" else "视频流 · 正在等待首帧…", false)
                scheduleRenderWatchdog()
            }
            mp.setOnCompletionListener { finishPlayback() }
            mp.setOnErrorListener { _, what, extra ->
                cancelRenderWatchdog()
                Motion.killAll(bufAnims)
                playing = false
                updatePlayUi()
                DebugLog.w("PLAY", "系统内核错误 what=" + what + " extra=" + extra + " url=" + url)
                if (isNetworkSource() && sysFail == 0) {
                    sysFail++
                    setStatus("系统内核解码失败，换 VLC 重试…", false)
                    showHint("系统解码器报错 $what/$extra，正在换 VLC 内核重试")
                    main.postDelayed({
                        if (!audio && !isFinishing) {
                            runCatching { player?.release() }
                            player = null
                            if (!startVlcVideo()) {
                                setStatus("视频流 · 两个内核都打不开", false)
                                showHint("系统内核和 VLC 都打不开这个流（$codecNote），可点右上角用其他应用打开。")
                            }
                        }
                    }, 500L)
                } else {
                    setStatus("视频流 · 解码失败（$what），请用其他应用打开", false)
                    showHint("系统解码器返回错误 $what/$extra。$codecNote 可点右上角「直播流」菜单用其他应用打开。")
                }
                true
            }
            mp.prepareAsync()
            return true
        } catch (e: Throwable) {
            DebugLog.e("PLAY", "系统内核启动失败 url=" + url, e)
            runCatching { player?.release() }
            player = null
            setStatus("视频流 · 无法打开流，正在换内核…", false)
            return false
        }
    }

    /** 6 秒仍无 VIDEO_RENDERING_START → 硬解没出画面：自动重建一次，再不行给明确原因。 */
    private fun scheduleRenderWatchdog() {
        cancelRenderWatchdog()
        val r = Runnable {
            if (!audio && prepared && !videoRendered) {
                if (!usingVlc && isNetworkSource() && sysFail == 0) {
                    // 系统内核能起播但一直没画面：换 VLC 试一次，别原地重建
                    sysFail++
                    setStatus("系统内核没有输出画面，换 VLC 重试…", false)
                    runCatching { player?.release() }
                    player = null
                    if (!startVlcVideo()) {
                        setStatus("播放器未输出画面", false)
                        showHint("系统内核没出画面，VLC 也没能启动，可点右上角用其他应用打开。")
                    }
                } else if (retryCount < 2) {
                    retryCount++
                    setStatus("画面未出，正在重建解码…", false)
                    prepareVideoPlayer()
                } else {
                    setStatus("播放器未输出画面", false)
                    showHint("多次重试仍未出画面：可能是视频编码/网络流不兼容（$codecNote）。建议检查内网或用其他应用打开。")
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
        if (isFinishing || isDestroyed) return
        releasePlayer()
        try {
            // 4.0.16：音频改用 ExoPlayer（与视频同一解码内核），切视频→音频不再因系统 MediaPlayer 解 HLS 崩溃
            val p = ExoPlayer.Builder(this).build()
            exo = p
            usingVlc = false
            vodMode = true
            prepared = false
            playing = false
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    when (state) {
                        Player.STATE_BUFFERING -> showBuffering(true)
                        Player.STATE_READY -> {
                            showBuffering(false)
                            prepared = true
                            playing = p.isPlaying
                            preparedAt = System.currentTimeMillis()
                            val d = p.duration
                            if (d > 0) timeTotal?.text = " / " + formatTime(d.toInt())
                            setStatus(if (isDemo) "本地演示 · 正在播放" else "广播流 · 正在收听", true)
                            startPlayMotion()
                            updatePlayUi()
                            startProgressTicker()
                            bindAudioFocus()
                        }
                        Player.STATE_ENDED -> finishPlayback()
                        else -> { }
                    }
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (prepared) updatePlayUi()
                }
                override fun onPlayerError(error: PlaybackException) {
                    Motion.killAll(bufAnims)
                    showBuffering(false)
                    prepared = false
                    playing = false
                    updatePlayUi()
                    val attempt = ++retryCount
                    if (attempt <= 2) {
                        setStatus("广播流 · 连接失败，正在自动重试（第 $attempt 次）…", false)
                        main.postDelayed({ if (audio && !isFinishing && !isDestroyed) startAudio() }, 1000L)
                    } else {
                        setStatus("广播流 · 解码失败，请用其他应用打开", false)
                        showHint("无法播放该音频，可点右上角菜单用其他应用打开。")
                    }
                }
            })
            val uri = if (isDemo || url.startsWith("file://")) Uri.fromFile(java.io.File(dataSource()))
            else Uri.parse(url)
            p.setMediaItem(MediaItem.fromUri(uri))
            setStatus(if (isDemo) "正在加载本地演示音频…" else "正在连接广播流…", false)
            p.prepare()
            p.playWhenReady = true
        } catch (t: Throwable) {
            playing = false
            prepared = false
            updatePlayUi()
            setStatus("广播流 · 无法打开流，请用其他应用打开", false)
            showHint("无法打开该音频地址：" + (t.message ?: url))
        }
    }

    private fun finishPlayback() {
        playing = false
        val p = exo
        if (p != null) {
            if (isDemo) { try { p.seekTo(0) } catch (_: Exception) { } }
            try { p.pause() } catch (_: Exception) { }
            updatePlayUi()
            setStatus(if (isDemo) "播放完成 · 可再次播放" else "播放结束", true)
            Motion.pauseAll(playAnims)
            return
        }
        if (usingVlc) {
            if (isDemo) { try { vlcPlayer?.time = 0L } catch (_: Exception) { } }
        } else {
            val mp = player
            if (isDemo && mp != null) {
                try { mp.seekTo(0) } catch (_: Exception) { }
            }
        }
        updatePlayUi()
        setStatus(if (isDemo) "播放完成 · 可再次播放" else "播放结束", true)
        Motion.pauseAll(playAnims)
    }

    private fun releaseVlcPlayback() {
        try { vlcPlayer?.setEventListener(null) } catch (_: Exception) { }
        try { if (vlcPlayer?.vlcVout?.areViewsAttached() == true) vlcPlayer?.vlcVout?.detachViews() } catch (_: Exception) { }
        try { vlcPlayer?.stop() } catch (_: Exception) { }
        try { vlcPlayer?.release() } catch (_: Exception) { }
        try { vlcMedia?.release() } catch (_: Exception) { }
        vlcPlayer = null
        vlcMedia = null
        vlcVoutListener = null
        usingVlc = false
        if (Prefs.raw("np_playing").startsWith("vlc|")) Prefs.putRaw("np_playing", "")
    }

    private fun releasePlayer() {
        cancelRenderWatchdog()
        stopProgressTicker()
        releaseExo()
        releaseVlcPlayback()
        val own = player
        player = null
        try { own?.reset() } catch (_: Exception) { }
        try { own?.release() } catch (_: Exception) { }
        // 4.0.12：只断自己这一只播放器，避免旧页面 onDestroy 把新页面的音频播放器引用清掉
        PlaybackBus.clearIf(own)
        prepared = false
        playing = false
    }

    /**
     * v3.4：把「音频不中断」真正接到 AudioManager。
     * 开关关着就不申请焦点（系统默认行为：被其它音频打断即停）。
     */
    private fun bindAudioFocus() {
        if (!Prefs.audioKeepAlive()) return
        AudioFocus.request(this,
            setVolume = { v ->
                try { player?.setVolume(v, v) } catch (_: Exception) { }
                try { exo?.volume = v } catch (_: Exception) { }
                try { vlcPlayer?.setVolume((v * 100).toInt().coerceIn(0, 100)) } catch (_: Exception) { }
            },
            pause = {
                if (exo != null) {
                    try { if (playing) exo?.pause() } catch (_: Exception) { }
                } else if (usingVlc) {
                    try { if (playing) vlcPlayer?.pause() } catch (_: Exception) { }
                } else {
                    try { player?.pause() } catch (_: Exception) { }
                }
                playing = false
            },
            resume = {
                if (prepared) {
                    if (exo != null) {
                        try { exo?.play() } catch (_: Exception) { }
                    } else if (usingVlc) {
                        try { vlcPlayer?.play() } catch (_: Exception) { }
                    } else {
                        try { player?.start() } catch (_: Exception) { }
                    }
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

    /** 4.0.8：系统内核与 ExoPlayer 之间手动切换，方便确认问题在源还是在解码。 */
    private fun switchEngine() {
        if (audio) return
        cancelRenderWatchdog()
        retryCount = 0
        sysFail = 0
        if (exo != null) {
            releaseExo()
            showHint("已切到系统内核，正在重新打开…")
            main.postDelayed({ if (!isFinishing) {
                if (!prepareVideoPlayerSystem()) playerError("7003", "系统内核打不开", "可切回 ExoPlayer 或点「用其他应用打开」。")
            } }, 200L)
        } else {
            runCatching { player?.release() }
            player = null
            showHint("已切到 ExoPlayer，正在重新打开…")
            main.postDelayed({ if (!isFinishing) {
                if (!startExoVideo()) playerError("7004", "ExoPlayer 没能启动", "可切回系统内核或点「用其他应用打开」。")
            } }, 200L)
        }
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
                if (!audio) MoreSheet.Item("仅听音频", "切换到音频播放器，只收听这个视频的声音") { switchToAudio() }
                else MoreSheet.Item("音频播放中", "当前已经是音频播放器") { showHint("当前正在音频播放") },
                MoreSheet.Item(
                    "换解码内核（当前：" + (if (exo != null) "ExoPlayer" else if (usingVlc) "VLC" else "系统") + "）",
                    "ExoPlayer 与系统内核之间切换，用来判断是源的问题还是解码的问题"
                ) { switchEngine() },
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
        // 4.0.13：视频切后台只暂停画面，不再假装能后台“观看”；要后台继续听可由这里直接切音频页。
        if (audio) {
            ChoiceCard.show(
                this, SelfCheck.LEVEL_BLUE, "后台播放",
                listOf(
                    "按 Home 键或锁屏后，是否继续收听「$name」？",
                    "开启后媒体控制会常驻通知栏，可暂停或停止并退出；新闻通知静默不响铃。",
                    "选「仅在本页收听」则切到后台即停止，不挂通知栏。",
                    "广播收听时屏幕可以熄灭，声音会继续；本页不会强制常亮。"
                ),
                listOf(
                    "后台继续收听" to {
                        Prefs.setAudioKeepAlive(true)
                        val shown = PlaybackService.start(this@PlayerActivity, name,
                            currentProgram(), intent.extras)
                        showHint(if (shown)
                            "已开启后台继续收听，通知栏已出现播放控制，可暂停或停止并退出"
                        else
                            "未开启通知权限：后台仍会继续收听，但通知栏不显示控制。可在系统设置里开启本应用通知")
                    },
                    "仅在本页收听" to {
                        Prefs.setAudioKeepAlive(false)
                        PlaybackService.stop(this@PlayerActivity, false)
                        showHint("已设为仅在本页收听，切到后台即停止")
                    },
                    "不再提示" to { Prefs.setBgPromptShown(true) }
                )
            )
            A11y.announce(null,
                "后台播放选择。按返回键或锁屏后，是否继续收听 $name。共三个选项：" +
                    "后台继续收听、仅在本页收听、不再提示。广播收听时屏幕可以熄灭，声音会继续。")
        } else {
            ChoiceCard.show(
                this, SelfCheck.LEVEL_BLUE, "后台播放",
                listOf(
                    "视频切到后台或锁屏后画面会暂停，避免系统回收画面导致闪退。",
                    "如果想在后台只听声音，可以切换到「听音频」播放页；音频页支持后台继续收听与通知栏控制。",
                    "在当前页面观看时屏幕保持常亮，不会自动熄屏。"
                ),
                listOf(
                    "切换到听音频" to {
                        Prefs.setAudioKeepAlive(true)
                        showHint("正在切换到音频播放页，后台会继续播放声音")
                        switchToAudio()
                    },
                    "仅在本页观看" to {
                        Prefs.setAudioKeepAlive(false)
                        PlaybackService.stop(this@PlayerActivity, false)
                        Prefs.setBgPromptShown(true)
                        showHint("已设为仅在本页观看，切到后台画面会暂停")
                    },
                    "不再提示" to { Prefs.setBgPromptShown(true) }
                )
            )
            A11y.announce(null,
                "后台播放说明。视频切到后台画面会暂停。共三个选项：切换到听音频、仅在本页观看、不再提示。")
        }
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
        if (isDemo || Prefs.bgPromptShown()) return
        showBackgroundDialog()
    }

    private fun openExternal() {
        if (url.isBlank()) {
            ThirdPartyVideo.confirmOpen(this, "")
            return
        }
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(Uri.parse(url), if (audio) "audio/*" else "video/*")
            startActivity(i)
        } catch (_: Throwable) {
            // 没有可处理的外部应用 / 没有可用视频源时，按抓取渠道视频口径提醒
            ThirdPartyVideo.confirmOpen(this, url)
        }
    }

    /** 4.0.12：视频播放器切到音频播放器（独立页面，切过去后旧页面销毁不会再误杀新播放器）。 */
    private fun switchToAudio() {
        if (audio) return
        if (url.isBlank()) {
            ThirdPartyVideo.confirmOpen(this, "")
            return
        }
        try {
            // 4.0.13：切页前先暂停旧视频，避免新音频页起来的一瞬间两路同时出声。
            try { if (playing) { exo?.pause(); vlcPlayer?.pause(); player?.pause(); playing = false } } catch (_: Exception) { }
            val j = Intent(this, PlayerActivity::class.java)
            j.putExtra("url", url)
            j.putExtra("audio", true)
            j.putExtra("stream", "audio")
            j.putExtra("name", name.ifBlank { "音频播放" })
            j.putExtra("channel_id", channelId)
            j.putExtra("ui_mode", uiMode.ifBlank { "normal" })
            startActivity(j)
            finish()
        } catch (t: Throwable) {
            showHint("切换音频失败：" + (t.message ?: "未知错误"))
        }
    }

    override fun onPause() {
        Motion.pauseAll(playAnims)
        Motion.pauseAll(bufAnims)
        // v3.4：开了「音频不中断 / 后台继续收听」就别在切后台时停掉播放。
        // 之前这里只停动画没停播放器，但焦点被别的应用抢走就断，
        // 现在由 AudioFocus 按三档策略接管。
        if (audio && Prefs.audioKeepAlive()) {
            // 只在广播/音频时允许后台继续；视频切后台一律暂停，避免 Surface 被系统回收后 native 崩溃
        } else {
            try {
                if (playing) {
                    if (exo != null) exo?.pause()
                    else if (usingVlc) vlcPlayer?.pause()
                    else player?.pause()
                    playing = false
                }
            } catch (_: Exception) { }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (buffering) Motion.resumeAll(bufAnims)
        else if (playing) Motion.resumeAll(playAnims)
        if (audio && Prefs.audioKeepAlive() && prepared && !playing) {
            try {
                if (usingVlc) vlcPlayer?.play() else player?.start()
                playing = true
            } catch (_: Exception) { }
        }
        // 回到前台重新算一次画面比例，全屏进出后也走这里
        main.postDelayed({ applyAspect(texture?.width ?: 0); refitVideo() }, 120L)
    }

    override fun onDestroy() {
        // 页面销毁就撤掉常亮，后台续播时屏幕按系统设置正常熄灭
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hintDismiss?.let { main.removeCallbacks(it) }
        hintDismiss = null
        Motion.killAll(playAnims)
        Motion.killAll(bufAnims)
        cancelRenderWatchdog()
        stopProgressTicker()
        timerRun?.let { main.removeCallbacks(it) }
        timerRun = null
        AudioFocus.release(this)
        if (PlaybackBus.onRemoteStop === remoteStopCb) PlaybackBus.onRemoteStop = null

        val remainingPlayers: Int = synchronized(this) {
            activePlayers = (activePlayers - 1).coerceAtLeast(0)
            activePlayers
        }
        val keep = audio && Prefs.audioKeepAlive() && playing
        if (keep) {
            // v3.8.8：后台继续收听成立的关键 —— 页面销毁不 release 播放器，
            // MediaPlayer 由 PlaybackBus 单例强引用继续存活，Service 才能通过通知按钮控制它。
            // 视频只解绑画面，保留音频轨；前台服务与通知保持常驻，不在这里 stop。
            if (!audio) try { player?.setSurface(null) } catch (_: Exception) { }
            try { surface?.release() } catch (_: Exception) { }
            surface = null
            surfaceReady = false
        } else {
            // 4.0.12：先释放自己的播放器（只断自己的桥接引用），再只撤服务/通知；
            // 不调用 PlaybackBus.stop()，避免切换到新音频页时旧页销毁误杀新页面的播放器。
            releasePlayer()
            // 4.0.12：如果已经切到新的播放页（activePlayers>0），旧页销毁不要撤掉新页面的后台服务/通知
            if (remainingPlayers == 0) PlaybackService.stop(this, alsoStopPlayer = false)
            try { surface?.release() } catch (_: Exception) { }
            surface = null
            surfaceReady = false
        }
        // VLC 内核只在页面真正销毁时释放，避免重复初始化拖慢重试
        try { vlc?.release() } catch (_: Exception) { }
        vlc = null
        super.onDestroy()
    }
}
