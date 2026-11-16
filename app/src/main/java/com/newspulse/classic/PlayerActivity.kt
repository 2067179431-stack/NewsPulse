package com.newspulse.classic

import android.animation.Animator
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AppCompatActivity

/**
 * 内嵌播放页（v21 动效版）：与设置页同一套减法语言，动画全部走 Motion，零新增依赖。
 *
 * 动效清单：
 *  - 缓冲：MediaPlayer/VideoView 的 BUFFERING_START/END 驱动三点轮转 + 覆盖层淡入，播放动效同时停住；
 *  - 暂停/播放：唱片与波形停转/续转、按钮文字淡入切换、点击回弹；
 *  - 播放中：唱片匀速旋转、20 条波形错峰起伏、LIVE 标呼吸；
 *  - 状态字与错误提示全部淡入淡出，不再硬跳；
 *  - onPause / onResume / onDestroy 统一暂停恢复与回收，不留动画泄漏。
 */
class PlayerActivity : AppCompatActivity() {

    private var player: MediaPlayer? = null
    private var video: VideoView? = null
    private var status: TextView? = null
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

    private val playAnims = mutableListOf<Animator>()
    private val bufAnims = mutableListOf<Animator>()
    private val waveBars = mutableListOf<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        url = intent.getStringExtra("url").orEmpty()
        audio = intent.getBooleanExtra("audio", false)
        name = intent.getStringExtra("name").orEmpty()
        if (url.isBlank()) { finish(); return }
        setContentView(build())
        if (audio) startAudio() else startVideo()
    }

    private fun build(): View {
        val c = this as Context
        val page = LeanUi.page(c)

        page.addView(Ui.horizontal(c).apply {
            setBackgroundColor(c.getColor(R.color.brand))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14))
            addView(Ui.text(c, "‹  返回", 15f, Ui.WHITE, true).apply {
                setOnClickListener { finish() }
            })
            addView(Ui.text(c, "正在播放", 17f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })

        // 频道卡
        val head = LeanUi.group(c)
        head.addView(Ui.horizontal(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 52)
            )
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 14), 0)
            addView(Ui.text(c, if (audio) "♫" else "▣", 22f, Ui.BRAND, true))
            val box = Ui.vertical(c).apply {
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(Ui.dp(c, 12), 0, 0, 0)
                layoutParams = lp
            }
            box.addView(Ui.text(c, name, 16f, Ui.TEXT, true))
            box.addView(Ui.text(c, if (audio) "音频直播 · M3U8" else "视频直播 · M3U8", 11f, Ui.SUB))
            addView(box)
            val tag = Ui.text(c, "LIVE", 12f, LeanUi.actionGreen, true).apply {
                background = GradientDrawable().apply {
                    setColor(if (Ui.night) 0x2239FF14.toInt() else 0x2215803D.toInt())
                    cornerRadius = Ui.dp(c, 8).toFloat()
                }
                setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3))
            }
            liveTag = tag
            addView(tag)
        })
        page.addView(head)

        // 播放区
        val stage = LeanUi.group(c)
        if (audio) {
            val sz = Ui.dp(c, 156)
            val frame = FrameLayout(c).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, sz
                ).apply { setMargins(0, Ui.dp(c, 20), 0, Ui.dp(c, 6)) }
            }
            val plate = View(c).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF1C2333.toInt())
                    setStroke(Ui.dp(c, 2), Ui.BRAND)
                }
            }
            frame.addView(plate, FrameLayout.LayoutParams(sz, sz, Gravity.CENTER))
            // 偏心点：旋转时看得见唱片在转
            val dot = View(c).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Ui.BRAND)
                }
            }
            val dl = FrameLayout.LayoutParams(Ui.dp(c, 14), Ui.dp(c, 14), Gravity.CENTER)
            dl.topMargin = -Ui.dp(c, 52)
            frame.addView(dot, dl)
            disc = frame
            stage.addView(frame)

            stage.addView(Ui.text(c, "♫", 34f, Ui.WHITE, true, Gravity.CENTER).apply {
                setPadding(0, 0, 0, Ui.dp(c, 8))
            })

            // 波形：20 条细竖条，播放时错峰起伏
            val waveRow = Ui.horizontal(c).apply {
                gravity = Gravity.CENTER
                setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 10))
            }
            for (i in 0 until 20) {
                val bar = View(c).apply {
                    background = GradientDrawable().apply {
                        setColor(Ui.BRAND)
                        cornerRadius = Ui.dp(c, 2).toFloat()
                    }
                    alpha = 0.75f
                }
                val lp = LinearLayout.LayoutParams(Ui.dp(c, 3), Ui.dp(c, 26))
                lp.setMargins(Ui.dp(c, 2), 0, Ui.dp(c, 2), 0)
                waveRow.addView(bar, lp)
                waveBars.add(bar)
            }
            stage.addView(waveRow)
        } else {
            val vv = VideoView(c).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 210)
                )
                setBackgroundColor(Ui.BLACK)
            }
            video = vv
            stage.addView(vv)
        }

        // 缓冲行：默认收起，由 BUFFERING_START / END 驱动
        val br = Ui.text(c, "缓冲中   ○○○", 12f, Ui.SUB, true, Gravity.CENTER).apply {
            visibility = View.GONE
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), 0)
        }
        bufferRow = br
        stage.addView(br)

        val statusText = Ui.text(c, "正在连接直播流…", 12f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 14))
        }
        status = statusText
        stage.addView(statusText)
        page.addView(stage)

        // 控制条
        page.addView(LeanUi.groupTitle(c, "播放控制"))
        val ctrl = LeanUi.group(c)
        val bar = Ui.horizontal(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 50)
            )
            gravity = Gravity.CENTER_VERTICAL
        }
        val toggle = smallBtn(c, "⏸  暂停") { togglePlay() }
        playBtn = toggle
        bar.addView(toggle, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f))
        bar.addView(smallBtn(c, "🔊  音量") {
            setStatus("请用系统音量键调节", true)
        }, LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f))
        bar.addView(smallBtn(c, "↗  其他应用") { openExternal() },
            LinearLayout.LayoutParams(0, Ui.dp(c, 40), 1f))
        ctrl.addView(bar)
        page.addView(ctrl)

        page.addView(Ui.text(c, "系统 HLS 解码，个别机型可能不支持；不行就用外部播放器。",
            10f, Ui.SUB, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), 0)
        })
        page.addView(LeanUi.footer(c, "拾闻 Classic v2.4 · 内网平台播出"))
        return Ui.scroll(c, page)
    }

    private fun smallBtn(c: Context, label: String, onClick: (View) -> Unit): TextView =
        Ui.text(c, label, 13f, Ui.TEXT, true, Gravity.CENTER).apply {
            background = Ui.rounded(LeanUi.glassFill(), 0, 8)
            setOnClickListener { v -> Motion.pop(v); onClick(v) }
        }

    private fun setStatus(text: String, ok: Boolean) {
        val t = status ?: return
        Motion.swap(
            t, text,
            if (ok) LeanUi.actionGreen
            else if (Ui.night) Ui.ORANGE else 0xFFB45309.toInt()
        )
    }

    /** 所有播放动效只创建一次，之后靠 pause / resume 切换，避免叠加。 */
    private fun startPlayMotion() {
        if (playAnims.isNotEmpty()) { Motion.resumeAll(playAnims); return }
        liveTag?.let { playAnims += Motion.breathe(it) }
        disc?.let { playAnims += Motion.spin(it, 14000L) }
        if (waveBars.isNotEmpty()) playAnims += Motion.wave(waveBars)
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
            setStatus(if (audio) "音频直播 · 正在播放" else "视频直播 · 正在播放", true)
        }
    }

    private fun onInfo(what: Int): Boolean = when (what) {
        MediaPlayer.MEDIA_INFO_BUFFERING_START -> { showBuffering(true); true }
        MediaPlayer.MEDIA_INFO_BUFFERING_END -> { showBuffering(false); true }
        MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> {
            setStatus("视频直播 · 画面已出", true); true
        }
        else -> false
    }

    private fun togglePlay() {
        val p = playBtn ?: return
        if (!prepared) { setStatus("还在连接直播流，稍等一下", false); return }
        if (audio) {
            val mp = player ?: return
            if (playing) { mp.pause(); playing = false } else { mp.start(); playing = true }
        } else {
            val vv = video ?: return
            if (playing) { vv.pause(); playing = false } else { vv.start(); playing = true }
        }
        Motion.swap(p, if (playing) "⏸  暂停" else "▶  播放")
        if (playing) Motion.resumeAll(playAnims) else Motion.pauseAll(playAnims)
    }

    private fun startVideo() {
        val vv = video ?: return
        val ctrl = MediaController(this)
        ctrl.setAnchorView(vv)
        vv.setMediaController(ctrl)
        vv.setVideoURI(Uri.parse(url))
        vv.setOnInfoListener { _, what, _ -> onInfo(what) }
        vv.setOnPreparedListener {
            prepared = true
            if (buffering) showBuffering(false)
            else setStatus("视频直播 · 正在播放", true)
            startPlayMotion()
            playing = true
            vv.start()
        }
        vv.setOnErrorListener { _, what, _ ->
            Motion.killAll(bufAnims); Motion.killAll(playAnims)
            setStatus("视频直播 · 系统解码失败（$what），请用其他应用打开", false)
            true
        }
        vv.requestFocus()
    }

    private fun startAudio() {
        try {
            val mp = MediaPlayer()
            player = mp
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
                else setStatus("音频直播 · 正在播放", true)
                startPlayMotion()
                playing = true
                it.start()
            }
            mp.setOnErrorListener { _, what, _ ->
                Motion.killAll(bufAnims); Motion.killAll(playAnims)
                setStatus("音频直播 · 解码失败（$what），请用其他应用打开", false)
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            setStatus("音频直播 · 无法打开流，请用其他应用打开", false)
        }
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
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (buffering) Motion.resumeAll(bufAnims)
        else if (playing) Motion.resumeAll(playAnims)
    }

    override fun onDestroy() {
        Motion.killAll(playAnims)
        Motion.killAll(bufAnims)
        try { player?.stop(); player?.release() } catch (_: Exception) { }
        player = null
        try { video?.stopPlayback() } catch (_: Exception) { }
        super.onDestroy()
    }
}
