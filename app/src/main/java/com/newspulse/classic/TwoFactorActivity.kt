package com.newspulse.classic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray

/**
 * 双重认证 TOTP 全套页面（v22 重优化）。
 *
 * 两套 UI：
 *  - TwoFactorActivity（主菜单）：深色卡片分组，只有在线模式能进，离线整页置灰并锁住
 *  - TwoFactorTestActivity（测试模式黑页旁路）：纯黑等宽终端风，离线也能从测试模式进去看全套
 *
 * 页面：总览 / 绑定密钥 / 6 位码验证 / 恢复码 / 登录二次验证 / 关闭与重绑
 *
 * v22 修「无法使用二维码」：旧版是 Totp.qrPattern() 按密钥 hash 画的示意黑白格，
 * 任何验证器都扫不出来。现在绑定页用 ZXing 把 otpauth:// URI 编成标准 QR 码，
 * 白底黑块、可点开放大；otpauth URI 的中文昵称也做了转义。
 * 仍保留 Base32 密钥 / 链接复制作为手动添加兜底，不申请相机权限、不做扫码。
 */
open class TwoFactorActivity : AppCompatActivity() {

    protected open val black: Boolean get() = false

    private lateinit var stage: FrameLayout
    private lateinit var crumb: TextView
    private var page = 0
    private val main = Handler(Looper.getMainLooper())
    private var clock: Runnable? = null

    private val titles = listOf(
        "总览", "绑定密钥", "动态码验证", "备用恢复码", "登录二次验证", "关闭与重绑"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(if (black) Ui.BLACK else Ui.pageBg)
        }
        if (black) {
            // 测试模式黑页保留终端风：这是刻意的调试界面
            root.addView(Ui.horizontal(c).apply {
                setBackgroundColor(Ui.BLACK)
                setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
                addView(line(c, "<", 20f, Ui.WHITE).apply {
                    minimumWidth = Ui.dp(c, 88)
                    minimumHeight = Ui.dp(c, 48)
                    gravity = Gravity.CENTER_VERTICAL
                    contentDescription = "返回上一页"
                    setOnClickListener { goBack() }
                })
                addView(line(c, "TEST MODE / 2FA BYPASS", 15f, Ui.WHITE, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    gravity = Gravity.CENTER
                })
                addView(View(c).apply {
                    background = Ui.rounded(Ui.GREEN, 0, 6)
                    layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 10), Ui.dp(c, 10))
                })
            })
            root.addView(View(c).apply {
                setBackgroundColor(Ui.GREEN)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1))
            })
        } else {
            // 4.0.5：正常页统一走新版顶栏，不再有蓝色旧条
            root.addView(V4.topBar(c, "双重认证", { goBack() }))
            root.addView(View(c).apply {
                setBackgroundColor(Ui.STROKE)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 1))
            })
        }
        crumb = line(c, "", 10f, if (black) Ui.GREEN else Ui.MUTED).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 4))
            layoutParams = lp
        }
        root.addView(crumb)
        stage = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(stage)
        setContentView(root)
        Ui.enterPage(root)
        render()
    }

    override fun onDestroy() {
        clock?.let { main.removeCallbacks(it) }
        super.onDestroy()
    }

    // ---------- 风格工具 ----------

    private fun line(c: Context, s: String, size: Float, color: Int, bold: Boolean = false): TextView =
        Ui.text(c, s, size, color, bold).apply {
            if (black) typeface = Typeface.MONOSPACE
        }

    private fun card(c: Context): LinearLayout = if (black) {
        Ui.vertical(c).apply {
            background = Ui.rounded(Ui.PANEL, 0, 4)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 8)) }
        }
    } else {
        V4.card(c, 14)
    }

    private fun action(c: Context, label: String, onClick: () -> Unit): TextView = if (black) {
        line(c, "  >  $label", 13f, Ui.GREEN).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            )
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Ui.PANEL, Ui.GREEN, 4, Ui.dp(c, 1))
            setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0)
            setOnClickListener { onClick() }
        }
    } else {
        Ui.button(c, label) { onClick() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, Ui.dp(c, 6), 0, Ui.dp(c, 6)) }
            gravity = Gravity.CENTER
        }
    }

    private fun body(c: Context): LinearLayout = Ui.vertical(c).apply {
        setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 20))
    }

    private fun screen(v: ScrollView) {
        stage.removeAllViews()
        stage.addView(v)
        Ui.fadeIn(stage, 220L)
    }

    private fun edit(c: Context, hint: String): EditText = EditText(c).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER
        setTextColor(if (black) Ui.WHITE else Ui.TEXT)
        setHintTextColor(if (black) 0xFF6B7280.toInt() else Ui.SUB)
        textSize = 15f
        if (black) typeface = Typeface.MONOSPACE
        background = Ui.rounded(if (black) Ui.PANEL else Ui.shade, Ui.DIVIDER, 6, Ui.dp(c, 1))
        setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 8)) }
    }

    // ---------- 页面 ----------

    private fun render() {
        crumb.text = if (black)
            "ROOT / 05 / ${String.format("%02d", page + 1)} ${titles[page]}"
        else
            "双重认证  ›  ${titles[page]}"
        clock?.let { main.removeCallbacks(it) }
        val c = this as Context

        if (!black && !AppState.twoFactorAvailable() && page != 0) {
            page = 0
        }
        val b = body(c)

        when (page) {
            0 -> renderOverview(c, b)
            1 -> renderBind(c, b)
            2 -> renderVerify(c, b)
            3 -> renderRecovery(c, b)
            4 -> renderLoginStep(c, b)
            5 -> renderDisable(c, b)
        }
        screen(Ui.scroll(c, b))
    }

    private fun renderOverview(c: Context, b: LinearLayout) {
        val available = if (black) true else AppState.twoFactorAvailable()
        val head = card(c)
        head.addView(line(c, "双重认证 · TOTP", 19f,
            if (black) Ui.WHITE else Ui.TEXT, true))
        head.addView(line(c,
            if (available) "在线模式可用 · SHA1 / 6 位 / 30 秒"
            else "离线不可用 · 入口已置灰并锁定",
            12f, if (available) Ui.GREEN else if (Ui.night) 0xFF5A6270.toInt() else 0xFF9CA3AF.toInt()))
        head.addView(line(c,
            if (black) "旁路预览：来自测试模式，与主菜单不是一套 UI"
            else "本地模式不可用，图标置灰；仅在在线模式启用。",
            11f, if (black) Ui.GREEN else Ui.SUB))
        b.addView(head)

        if (!available && !black) {
            val locked = card(c)
            locked.addView(line(c, "🔒  当前处于离线模式", 15f, Ui.SUB, true))
            locked.addView(line(c, "恢复联网并接入在线服务器后，本页才会开放。", 12f, Ui.SUB))
            b.addView(locked)
            b.addView(action(c, "返回") { finish() })
            return
        }

        val status = card(c)
        status.addView(line(c,
            "状态  ${if (Prefs.totpEnabled()) "已启用" else "未启用"}",
            14f, if (black) Ui.GREEN else Ui.TEXT, true))
        status.addView(line(c,
            "密钥  ${if (Prefs.totpSecret().isBlank()) "尚未生成" else "已绑定"}",
            12f, if (black) 0xFFD1D5DB.toInt() else Ui.SUB))
        b.addView(status)

        for (i in 1 until titles.size) {
            val idx = i
            b.addView(action(c, "${String.format("%02d", i + 1)}  ${titles[i]}") {
                page = idx; render()
            })
        }
        b.addView(line(c,
            "说明：TOTP 码由本地标准算法计算，不联网上传密钥；绑定页二维码可被标准验证器直接扫描。",
            11f, if (black) Ui.GREEN else Ui.SUB).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 12), 0, 0)
            layoutParams = lp
        })
    }

    private fun renderBind(c: Context, b: LinearLayout) {
        var secret = Prefs.totpSecret()
        if (secret.isBlank()) {
            secret = Totp.newSecret()
            Prefs.setTotpSecret(secret)
        }
        val uri = Totp.otpauthUri(secret, Account.displayName())
        val box = card(c)
        box.addView(line(c, "① Base32 密钥", 14f,
            if (black) Ui.GREEN else Ui.TEXT, true))
        val keyView = line(c, secret.chunked(4).joinToString(" "), 13f,
            if (black) Ui.WHITE else Ui.BRAND_TEXT, true)
        box.addView(keyView)
        box.addView(line(c, "otpauth:// URI", 12f,
            if (black) Ui.GREEN else Ui.SUB, true))
        box.addView(line(c, uri, 10f,
            if (black) 0xFFD1D5DB.toInt() else Ui.SUB))
        b.addView(box)

        // v22：真二维码（白底黑块，点图放大）
        val qrCard = card(c)
        qrCard.addView(line(c, "② 扫码绑定（真二维码）", 14f,
            if (black) Ui.GREEN else Ui.TEXT, true))
        qrCard.addView(line(
            c, "用 Google / Microsoft Authenticator 等标准验证器扫描；点图可放大。",
            11f, if (black) 0xFFD1D5DB.toInt() else Ui.SUB
        ))
        val bmp = QrCode.bitmap(uri, Ui.dp(c, 200))
        if (bmp != null) {
            val qr = ImageView(c).apply {
                setImageBitmap(bmp)
                setBackgroundColor(Color.WHITE)
                val p = Ui.dp(c, 8)
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(c, 216), Ui.dp(c, 216)
                ).apply {
                    setMargins(0, Ui.dp(c, 10), 0, Ui.dp(c, 4))
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                setOnClickListener { showQrLarge(c, uri) }
                A11y.tag(this, Talk.totpQr(Account.displayName()))
            }
            qrCard.addView(qr)
        } else {
            qrCard.addView(line(
                c, "二维码生成失败，请用上方 Base32 密钥手动添加。",
                11f, Ui.ORANGE
            ))
        }
        b.addView(qrCard)

        val copySecret = action(c, "复制密钥") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("totp_secret", secret))
            Dialogs.toast(this, "密钥已复制")
        }
        // v1.0 3.7：无法扫码时手动输入入口，TalkBack 可读
        A11y.tag(copySecret, Talk.totpManual())
        b.addView(copySecret)
        b.addView(action(c, "复制 otpauth 链接") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("totp_uri", uri))
            Dialogs.toast(this, "otpauth 链接已复制")
        })
        b.addView(action(c, "重新生成密钥") {
            Prefs.setTotpSecret(Totp.newSecret())
            Prefs.setTotpEnabled(false)
            render()
        })
        b.addView(action(c, "去验证 6 位码") { page = 2; render() })
        b.addView(action(c, "返回总览") { page = 0; render() })
    }

    /** 放大二维码：新版弹窗样式（圆角卡片 + 4dp 色条标题 + 关闭按钮），不再用系统 AlertDialog。 */
    private fun showQrLarge(c: Context, uri: String) {
        val big = QrCode.bitmap(uri, Ui.dp(c, 260)) ?: return
        if (isFinishing || isDestroyed) return
        val host = findViewById<ViewGroup>(android.R.id.content) ?: return
        var overlayRef: FrameLayout? = null
        var closed = false
        fun dismiss() {
            if (closed) return
            closed = true
            val o = overlayRef ?: return
            o.isClickable = false
            o.isFocusable = false
            Ui.fadeOut(o, 150L) { try { (o.parent as? ViewGroup)?.removeView(o) } catch (_: Exception) { } }
        }
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) {
                    dismiss(); true
                } else false
            }
        }
        overlayRef = overlay
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.shape(this@TwoFactorActivity, Ui.surface, Ui.STROKE, 20, 1)
            setPadding(Ui.dp(c, 18), Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { setMargins(Ui.dp(c, 20), 0, Ui.dp(c, 20), 0) }
            isClickable = true
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(View(c).apply {
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 4), Ui.dp(c, 18)).apply {
                setMargins(0, 0, Ui.dp(c, 10), 0)
            }
            background = Ui.shape(c, Ui.ACCENT, 0, 2)
        })
        head.addView(Ui.text(c, "扫码绑定 · 双重认证", 17f, Ui.TEXT, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        card.addView(head)
        card.addView(ImageView(c).apply {
            setImageBitmap(big)
            setBackgroundColor(Color.WHITE)
            val p = Ui.dp(c, 10)
            setPadding(p, p, p, p)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "双重认证绑定二维码"
            layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 260), Ui.dp(c, 260)).apply {
                setMargins(0, Ui.dp(c, 14), 0, 0)
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        val close = V4.primaryButton(c, "关闭") { }
        close.setOnClickListener {
            ModeUi.confirmBuzz(this@TwoFactorActivity)
            dismiss()
        }
        close.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
        ).apply { setMargins(0, Ui.dp(c, 14), 0, 0) }
        card.addView(close)
        overlay.addView(card)
        host.addView(overlay)
        try { overlay.requestFocus() } catch (_: Exception) { }
        Ui.fadeIn(overlay, 180L)
        Ui.popIn(card, 14, 220L)
        A11y.announce(card, "扫码绑定二维码，已放大。点关闭按钮返回。")
    }

    private fun renderVerify(c: Context, b: LinearLayout) {
        val secret = Prefs.totpSecret()
        val box = card(c)
        box.addView(line(c, "输入验证器上的 6 位动态码", 15f,
            if (black) Ui.WHITE else Ui.TEXT, true))
        val codeView = line(c, "------", 34f,
            if (black) Ui.GREEN else Ui.BRAND_TEXT, true).apply {
            gravity = Gravity.CENTER
            A11y.tag(this, Talk.totpDigits("------", 30))
        }
        box.addView(codeView)
        val progress = View(c).apply {
            setBackgroundColor(if (black) Ui.GREEN else Ui.topBarBg)
            layoutParams = FrameLayout.LayoutParams(1, Ui.dp(c, 4))
        }
        val track = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 4)
            )
            setBackgroundColor(if (black) 0xFF222222.toInt() else Ui.DIVIDER)
            addView(progress)
        }
        box.addView(track)
        val remain = line(c, "剩余 30 秒", 11f,
            if (black) Ui.GREEN else Ui.SUB).apply { gravity = Gravity.CENTER }
        box.addView(remain)
        b.addView(box)

        val input = edit(c, "6 位数字")
        // 无法扫码时的手动输入入口，TalkBack 可读到输入框
        A11y.tag(input, "6 位验证码输入框。" + Talk.totpManual())
        b.addView(input)
        val result = card(c)
        result.addView(line(c, "--- 结果 ---", 11f,
            if (black) Ui.GREEN else Ui.SUB))
        b.addView(result)

        b.addView(action(c, "校验并启用") {
            val ok = secret.isNotBlank() && Totp.verify(secret, input.text.toString())
            if (result.childCount > 1) result.removeViewAt(1)
            result.addView(line(c, if (ok) "PASS · 校验通过，双重认证已启用" else "FAIL · 码不对或未绑定密钥",
                13f, if (ok) Ui.GREEN else Ui.ORANGE, true))
            if (ok) Prefs.setTotpEnabled(true)
        })
        b.addView(action(c, "填入当前码（演示用）") {
            input.setText(Totp.current(secret))
        })
        b.addView(action(c, "返回总览") { page = 0; render() })

        val tick = object : Runnable {
            override fun run() {
                if (!isFinishing && !isDestroyed) {
                    val digits = if (secret.isBlank()) "------" else Totp.current(secret)
                    codeView.text = digits
                    val left = Totp.remainingSeconds()
                    // 每一位单独可读 + 整体播报刷新时间
                    A11y.tag(codeView, Talk.totpDigits(digits, left))
                    remain.text = "剩余 $left 秒 · 30 秒后自动刷新"
                    val w = track.width
                    if (w > 0) {
                        progress.layoutParams = FrameLayout.LayoutParams(
                            (w * (1f - left / 30f)).toInt().coerceAtLeast(1), Ui.dp(c, 4)
                        )
                    }
                    main.postDelayed(this, 1000L)
                }
            }
        }
        clock = tick
        main.postDelayed(tick, 200L)
    }

    private fun renderRecovery(c: Context, b: LinearLayout) {
        val box = card(c)
        box.addView(line(c, "备用恢复码", 15f,
            if (black) Ui.WHITE else Ui.TEXT, true))
        box.addView(line(c, "每个只能用一次，请离线保存。", 11f,
            if (black) Ui.GREEN else Ui.SUB))
        b.addView(box)

        val listBox = card(c)
        val codes = try {
            val a = JSONArray(Prefs.totpRecovery())
            (0 until a.length()).map { a.optString(it) }
        } catch (_: Exception) { emptyList() }
        if (codes.isEmpty()) {
            listBox.addView(line(c, "尚未生成", 12f,
                if (black) 0xFFD1D5DB.toInt() else Ui.SUB))
        } else {
            codes.forEach { listBox.addView(line(c, it, 13f,
                if (black) Ui.GREEN else Ui.TEXT, true)) }
        }
        b.addView(listBox)

        b.addView(action(c, "生成 8 个新恢复码") {
            val arr = JSONArray()
            Totp.newRecoveryCodes().forEach { arr.put(it) }
            Prefs.setTotpRecovery(arr.toString())
            render()
        })
        b.addView(action(c, "复制全部") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("recovery_codes",
                codes.joinToString("\n")))
            Dialogs.toast(this, "恢复码已复制")
        })
        b.addView(action(c, "返回总览") { page = 0; render() })
    }

    private fun renderLoginStep(c: Context, b: LinearLayout) {
        val secret = Prefs.totpSecret()
        val box = card(c)
        box.addView(line(c, "登录时二次验证", 15f,
            if (black) Ui.WHITE else Ui.TEXT, true))
        box.addView(line(c, "账号密码通过后，再要求一次 6 位动态码。", 12f,
            if (black) 0xFFD1D5DB.toInt() else Ui.SUB))
        box.addView(line(c, "当前码（演示）  ${if (secret.isBlank()) "------" else Totp.current(secret)}",
            16f, if (black) Ui.GREEN else Ui.BRAND_TEXT, true))
        b.addView(box)
        val input = edit(c, "6 位动态码")
        b.addView(input)
        b.addView(action(c, "完成登录验证") {
            val ok = secret.isNotBlank() && Totp.verify(secret, input.text.toString())
            Dialogs.toast(this, if (ok) "二次验证通过" else "验证失败")
        })
        b.addView(action(c, "使用恢复码代替") {
            Dialogs.toast(this, "恢复码入口见「备用恢复码」页")
        })
        b.addView(action(c, "返回总览") { page = 0; render() })
    }

    private fun renderDisable(c: Context, b: LinearLayout) {
        val box = card(c)
        box.addView(line(c, "关闭与重绑", 15f,
            if (black) Ui.WHITE else Ui.TEXT, true))
        box.addView(line(c, "关闭后本地密钥与恢复码会一并清除；重绑会生成新密钥。", 12f,
            if (black) 0xFFD1D5DB.toInt() else Ui.SUB))
        b.addView(box)
        b.addView(action(c, "二次确认 · 关闭双重认证") {
            Prefs.setTotpEnabled(false)
            Prefs.setTotpSecret("")
            Prefs.setTotpRecovery("[]")
            Dialogs.toast(this, "已关闭并清除本地密钥")
            page = 0; render()
        })
        b.addView(action(c, "二次确认 · 重新绑定") {
            Prefs.setTotpEnabled(false)
            Prefs.setTotpSecret(Totp.newSecret())
            Prefs.setTotpRecovery("[]")
            page = 1; render()
        })
        b.addView(action(c, "返回总览") { page = 0; render() })
    }

    // ---------- 返回栈 ----------

    private fun goBack() {
        if (page > 0) { page = 0; render() } else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        goBack()
    }
}

/** 测试模式黑页版：同一套 TOTP 逻辑，纯黑等宽终端 UI，离线也能旁路进入。 */
class TwoFactorTestActivity : TwoFactorActivity() {
    override val black: Boolean get() = true
}

/**
 * 备用示意矩阵（v22 起绑定页不再使用，保留兼容旧调用）。
 * 按密钥 hash 画确定性黑白格，不是可扫描的二维码；真绑定请用 QrCode。
 */
class QrPreviewView(c: Context, secret: String) : View(c) {
    private val grid = Totp.qrPattern(secret, 25)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (Ui.night) 0xFFEDEFF7.toInt() else Color.BLACK
        style = Paint.Style.FILL
    }
    private val bg = Paint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        if (width <= 0 || height <= 0) return
        val n = grid.size
        val cell = minOf(width, height).toFloat() / n
        val ox = (width - cell * n) / 2f
        val oy = (height - cell * n) / 2f
        for (y in 0 until n) {
            for (x in 0 until n) {
                if (grid[y][x]) {
                    canvas.drawRect(ox + x * cell, oy + y * cell,
                        ox + (x + 1) * cell, oy + (y + 1) * cell, paint)
                }
            }
        }
    }
}
