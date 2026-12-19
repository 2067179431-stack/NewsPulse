package com.newspulse.classic

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.nfc.NfcAdapter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * 4.0.4 账号页（与主壳一致的 V4 版式）：
 *  未登录 → 登录/注册入口 → 本地登录优先（离线也可用）→ 连上在线服务后自动上传本地资料
 *  已登录 → 账户信息（V4 卡片）+ 在线服务实时状态 + 头像 + 双重认证
 *  4.0.11：移除墙纸；在线状态统一读 ServiceStatus 实时快照，不再拿上次同步标记冒充已连接。
 */
class AccountActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var mode = "gate"
    private var entered = false
    private var firstResume = true
    private var savedScrollY = 0
    private var renderedMode = ""
    private var skipNextResumeRender = false
    private var syncing = false
    private var lastServiceKey: String = ""
    private var registering = false
    private var busyInherit = false

    private val svcListener: (ServiceStatus.Snapshot) -> Unit = { s ->
        if (mode == "info" && !isFinishing && !isDestroyed) {
            val key = s.checked.toString() + ":" + s.service.toString()
            if (key != lastServiceKey) render()
        }
    }

    companion object {
        private const val REQ_AVATAR = 2101
        private const val REQ_QR = 2102
        private const val REQ_NFC = 2103
        private const val REQ_NFC_WRITE = 2104
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        mode = if (Account.isLoggedIn()) "info" else "gate"
        render()
    }

    override fun onResume() {
        super.onResume()
        ServiceStatus.addListener(svcListener)
        if (skipNextResumeRender) {
            skipNextResumeRender = false
        } else if (!firstResume && mode == "info" && Account.isLoggedIn()) {
            render()
        }
        firstResume = false
        lastServiceKey = ServiceStatus.current.checked.toString() + ":" + ServiceStatus.current.service
    }

    override fun onPause() {
        ServiceStatus.removeListener(svcListener)
        super.onPause()
    }

    private fun render() {
        // 4.0.11：记住的是「已经真实布局过的滚动位置」；onActivityResult 和 onResume
        // 连续重绘时，后一次不会把前一次还没 post 的 0 当成当前位置，不再弹回最上面。
        if (entered && mode == renderedMode) {
            val cur = findScroll(findViewById(android.R.id.content))
            if (cur != null && cur.height > 0) savedScrollY = cur.scrollY
        } else if (mode != renderedMode) {
            savedScrollY = 0
        }
        renderedMode = mode
        val view = when (mode) {
            "info" -> infoPage()
            "login" -> loginPage()
            "register" -> registerPage()
            "qr" -> qrPage()
            "nfc" -> nfcPage()
            else -> gatePage()
        }
        setContentView(view)
        if (!entered) { entered = true; Ui.fadeIn(view, 240L) }
        else {
            view.animate().cancel(); view.alpha = 1f
            lastServiceKey = ServiceStatus.current.checked.toString() + ":" + ServiceStatus.current.service
            val y = savedScrollY
            if (y > 0) Ui.restoreScroll(view, y)
        }
    }

    /** 找到页面里最外层的 ScrollView，用于还原滚动位置。 */
    private fun findScroll(v: android.view.View?): android.widget.ScrollView? {
        if (v is android.widget.ScrollView) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val hit = findScroll(v.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    private fun shell(title: String, body: LinearLayout): ScrollView {
        val c = this as Context
        val root = Ui.vertical(c).apply { setBackgroundColor(Ui.pageBg) }
        root.addView(V4.topBar(c, title, { finish() }))
        body.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 28))
        root.addView(body)
        return Ui.scroll(c, root).apply { setBackgroundColor(Ui.pageBg) }
    }

    // ---------- 未登录：入口 ----------

    private fun gatePage(): View {
        val c = this as Context
        val body = Ui.vertical(c)

        val hero = V4.card(c, 16)
        hero.addView(Ui.text(c, "拾闻账号", 22f, Ui.TEXT, true))
        hero.addView(V4.badge(c, "本地登录优先", Ui.SURFACE2, Ui.ACCENT, 10.5f).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 8), 0, 0) }
        })
        hero.addView(Ui.text(c, SessionText.LOGIN_INTRO, 13f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 10), 0, 0)
        })
        body.addView(hero)

        val notice = V4.card(c, 14)
        notice.addView(Ui.text(c, "离线也能登录", 14.5f, Ui.TEXT, true))
        notice.addView(Ui.text(c, "没有连接在线服务时，直接使用本地账号登录或注册，听新闻、看视频、收藏等功能不受影响。连上在线服务后，会自动把本地账号资料上传到在线服务。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 8))
        })
        notice.addView(Ui.text(c, "登录标识支持：账号 / 用户名 / UUID", 12f, Ui.BRAND_TEXT))
        notice.addView(Ui.text(c, "账号密码 4~16 位；QR 码 / NFC 继承后的快捷登录密码为 4~6 位数字。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, 0)
        })
        body.addView(notice)

        body.addView(primary(c, "登录") { mode = "login"; render() })
        body.addView(outline(c, "注册本地账号") { mode = "register"; render() })
        body.addView(outline(c, "QR 码反扫 · 继承至新设备") {
            requireOnline("QR 码扫码登录", minBars = 3) { mode = "qr"; render() }
        })
        body.addView(outline(c, "NFC 读卡登录") {
            requireOnline("NFC 读卡登录", minBars = 3) { startNfcRead() }
        })
        body.addView(outline(c, "通行密钥登录（身份验证器）") {
            requireOnline("通行密钥登录", minBars = 3) { startPasskeyLogin() }
        })
        body.addView(outline(c, "返回") { finish() })
        body.addView(Ui.text(c, SessionText.LOGIN_SUB, 11f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), 0)
        })
        return shell("账号", body)
    }

    // ---------- 登录表单（本地优先，不依赖服务器） ----------

    private fun loginPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = V4.card(c, 16)
        card.addView(Ui.text(c, "登录", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c, "输入本机注册的账号 / 用户名 / UUID 和密码（4~16 位），离线也能登录。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6))
        })
        val account = edit(c, "账号 / 用户名 / UUID 三选一", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "密码（4~16 位）", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(account)
        card.addView(pass)
        card.addView(passwordToggle(c, pass))
        body.addView(card)
        val err = Ui.text(c, "", 12f, Ui.DANGER, true).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 2))
        }
        body.addView(err)

        body.addView(primary(c, "本地登录") {
            val acc = account.text.toString().trim()
            val pw = pass.text.toString()
            err.text = ""
            when {
                acc.isEmpty() -> err.text = "请输入账号 / 用户名 / UUID"
                pw.isEmpty() -> err.text = "请输入密码"
                !Account.passwordValid(pw) -> err.text = "密码请输入4~16位"
                Account.login(acc, pw) -> {
                    Prefs.setLoggedIn(true)
                    val n = Account.localName().ifBlank { acc }
                    PendingUpload.mark(this@AccountActivity, n)
                    mode = "info"
                    render()
                    // 本地登录已完成；在线服务若可达则后台自动上传资料
                    UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                        main.post {
                            if (ok) {
                                ServiceStatus.refresh(applicationContext, force = true)
                                Dialogs.toast(this@AccountActivity, "已同步到在线服务")
                                if (mode == "info") render()
                            } else if (!isFinishing) {
                                Dialogs.toast(this@AccountActivity, syncPendingToast(created = false))
                            }
                        }
                    }
                }
                Prefs.accName().isBlank() -> err.text = "本地还没有账号，请先点「注册本地账号」"
                else -> err.text = "账号或密码不对"
            }
        })
        body.addView(outline(c, "4~6 位数字登录密码") { pinLoginDialog() })
        body.addView(outline(c, "注册本地账号") { mode = "register"; render() })
        body.addView(outline(c, "QR 码反扫登录") {
            requireOnline("QR 码扫码登录", minBars = 3) { mode = "qr"; render() }
        })
        body.addView(outline(c, "NFC 读卡登录") {
            requireOnline("NFC 读卡登录", minBars = 3) { startNfcRead() }
        })
        body.addView(outline(c, "通行密钥登录（身份验证器）") {
            requireOnline("通行密钥登录", minBars = 3) { startPasskeyLogin() }
        })
        body.addView(outline(c, "返回") { mode = "gate"; render() })
        if (Prefs.accName().isBlank()) {
            body.addView(Ui.text(c, "本地还没有注册账号，第一次使用请先点「注册本地账号」设置用户名和密码。", 11f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 18), Ui.dp(c, 6), Ui.dp(c, 18), 0)
            })
        } else {
            body.addView(Ui.text(c, "退出登录后账号资料仍保留，可用账号 / 用户名 / UUID + 原密码再登录。", 11f, Ui.SUB, false, Gravity.CENTER).apply {
                setPadding(Ui.dp(c, 18), Ui.dp(c, 6), Ui.dp(c, 18), 0)
            })
        }
        return shell("登录", body)
    }

    // ---------- 注册表单 ----------

    private fun registerPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = V4.card(c, 16)
        card.addView(Ui.text(c, "注册本地账号", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c, "设置用户名与密码（4~16 位），注册完成后走旧版 UUID 发行提示；连上在线服务后自动上传为在线账号。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6))
        })
        val name = edit(c, "用户名", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "设置密码（4~16 位）", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(name)
        card.addView(pass)
        card.addView(passwordToggle(c, pass))
        body.addView(card)
        val err = Ui.text(c, "", 12f, Ui.DANGER, true).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 2))
        }
        body.addView(err)

        body.addView(primary(c, "注册并登录") {
            if (registering) return@primary
            val n = name.text.toString().trim()
            val p = pass.text.toString()
            err.text = ""
            when {
                n.isEmpty() || p.isEmpty() -> err.text = "用户名和密码都要填"
                !Account.passwordValid(p) -> err.text = "密码请输入4~16位"
                !Account.register(n, p) -> err.text = "注册失败，请检查用户名和密码"
                else -> {
                    registering = true
                    Prefs.setNick(n)
                    PendingUpload.mark(applicationContext, n)
                    // 4.0.12：恢复旧版注册流程弹窗（两步 UUID 发行提示，先「发行中」再「已发行完成」）
                    SelfCheck.notice(this@AccountActivity, SelfCheck.LEVEL_YELLOW,
                        "账户已注册成功，UUID 正在发行中",
                        listOf("正在为本地账号生成 UUID，请稍候。"),
                        SelfCheck.CODE_LOGIN) notice1@{
                        if (isFinishing || isDestroyed) { registering = false; return@notice1 }
                        Account.issueUuid()
                        SelfCheck.notice(this@AccountActivity, SelfCheck.LEVEL_YELLOW,
                            "UUID 已发行完成",
                            listOf("UUID 已写入本地账号，可在「我的」页面查看。"),
                            SelfCheck.CODE_LOGIN) notice2@{
                            if (isFinishing || isDestroyed) { registering = false; return@notice2 }
                            registering = false
                            mode = "info"
                            render()
                            UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                                main.post {
                                    if (isFinishing || isDestroyed) return@post
                                    if (ok) {
                                        ServiceStatus.refresh(applicationContext, force = true)
                                        Dialogs.toast(this@AccountActivity, "本地账号已创建并同步到在线服务")
                                        if (mode == "info") render()
                                    } else {
                                        Dialogs.toast(this@AccountActivity, syncPendingToast(created = true))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        })
        body.addView(outline(c, "已有账号，去登录") { mode = "login"; render() })
        body.addView(outline(c, "返回") { mode = "gate"; render() })
        return shell("注册", body)
    }

    /** 表单统一：密码可见切换，双击读屏描述跟着变。 */
    private fun passwordToggle(c: Context, pass: EditText): TextView {
        var visible = false
        return Ui.text(c, "显示密码", 12f, Ui.BRAND_TEXT).apply {
            gravity = Gravity.END
            setPadding(Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 4))
            contentDescription = "显示密码，双击切换密码是否可见"
            setOnClickListener {
                visible = !visible
                pass.inputType = if (visible)
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                try { pass.setSelection(pass.text.length) } catch (_: Exception) { }
                text = if (visible) "隐藏密码" else "显示密码"
                contentDescription = if (visible) "隐藏密码，双击切换密码是否可见"
                                     else "显示密码，双击切换密码是否可见"
            }
        }
    }

    // ---------- 已登录：账户信息（V4 卡片） ----------

    private fun infoPage(): View {
        val c = this as Context
        val page = Ui.vertical(c).apply { setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 24)) }

        // 账号 Hero 卡：在线状态只认实时 /health 快照，持久化标记只代表「上次已同步」
        val snap = ServiceStatus.current
        val live = snap.checked && snap.service
        val synced = Account.isOnline()
        val hero = V4.card(c, 16)
        hero.addView(Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.avatarView(c, 56, Prefs.avatarPreset()))
            val box = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(Ui.dp(c, 14), 0, 0, 0)
                }
            }
            box.addView(Ui.text(c, Account.displayName(), 19f, Ui.TEXT, true))
            val sub = when {
                live && synced -> "已登录 · 在线服务已连接"
                live -> "已登录 · 本地账号（可上传至在线服务）"
                synced -> "已登录 · 上次已同步，当前离线"
                else -> "已登录 · 本地登录"
            }
            box.addView(Ui.text(c, sub, 12f, if (live) Ui.OK else Ui.BRAND_TEXT).apply {
                setPadding(0, Ui.dp(c, 3), 0, 0)
            })
            addView(box)
        })
        val statusBg = if (live) 0x2234D399 else 0x226EA8FF
        val statusText = when {
            live && synced -> "在线服务已连接：本地账号资料已上传并同步。"
            live -> "在线服务已连接：本地账号尚未上传，点下方按钮即可同步。"
            synced -> "当前连不上在线服务：已保留上次同步的在线登录态，本地功能照常使用；连上后会自动同步。"
            else -> "本地登录模式：未连接在线服务也可正常使用；连接后会自动上传本地资料。"
        }
        hero.addView(Ui.text(c, statusText, 12f, if (live) Ui.OK else Ui.BRAND_TEXT).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
            background = Ui.shape(c, statusBg, 0, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 12), 0, 0) }
        })
        val serverNote = "在线服务器：${Prefs.serverUrl()} · " +
            if (live) ((if (snap.pingMs > 0) "往返 ${snap.pingMs} 毫秒 · " else "") +
                "信号 ${snap.bars} 格（${snap.tierLabel}）· ${snap.moduleSummary}")
            else (snap.serviceNote.ifBlank { "尚未检测" })
        hero.addView(Ui.text(c, serverNote, 11f, Ui.MUTED).apply {
            setPadding(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4), 0)
            setLineSpacing(0f, 1.25f)
        })
        val btnLabel = when {
            live && synced -> "重新同步本地资料至在线服务"
            live -> "立即上传本地资料至在线服务"
            else -> "重新检测在线服务并同步"
        }
        hero.addView(V4.outlineButton(c, btnLabel) { if (live && synced) syncOnline() else loginOnlineWithWelcome() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            ).apply { setMargins(0, Ui.dp(c, 10), 0, 0) }
        })
        page.addView(hero)

        // 资料
        page.addView(Ui.section(c, "资料"))
        val g1 = V4.card(c, 0, 12, 6)
        if (Prefs.accUuid().isBlank()) Account.issueUuid()
        val uuid = Prefs.accUuid()
        g1.addView(V4.row(c, "昵称", Account.displayName()) {
            Dialogs.input(this, "编辑昵称", "写点什么吧", Account.displayName()) { v ->
                val t = v.trim()
                if (t.isNotEmpty()) {
                    Account.setNickname(t)
                    render()
                    PendingUpload.mark(applicationContext, Account.localName().ifBlank { t })
                    UpdateFlow.syncLocalAccount(applicationContext) { }
                }
            }
        })
        g1.addView(V4.row(c, "账号编号", Prefs.accAccount().ifBlank { "未设置" }) { renameAccountNo() })
        g1.addView(V4.row(c, "UUID", uuid) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            if (uuid.isNotBlank()) cm.setPrimaryClip(ClipData.newPlainText("UUID", uuid))
            Dialogs.toast(this, "UUID 已复制")
        })
        g1.addView(V4.row(c, "个性签名", Prefs.signature().take(12)) {
            Dialogs.input(this, "编辑个性签名", "写点什么吧", Prefs.signature()) {
                Prefs.setSign(it.ifBlank { Prefs.DEFAULT_SIGN })
                render()
            }
        })
        val localAccName = Account.localName().ifBlank { "未注册" }
        g1.addView(V4.row(c, SessionText.LOCAL_ACCOUNT_ROW, localAccName) {
            if (localAccName == "未注册") {
                Dialogs.toast(this, "尚未设置本地账号")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("本地账号", localAccName))
                Dialogs.toast(this, "本地账号已复制")
            }
        })
        val onName = Account.onlineName()
        val onShown = when {
            onName.isBlank() -> "未登录在线服务"
            live -> onName
            else -> "$onName（上次在线账号，当前未连接）"
        }
        g1.addView(V4.row(c, SessionText.ONLINE_ACCOUNT_ROW, onShown) {
            if (onName.isBlank()) {
                Dialogs.toast(this, "未登录在线服务")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("在线账号", onName))
                Dialogs.toast(this, "在线账号已复制")
            }
        })
        page.addView(g1)

        // 外观（4.0.11：墙纸已移除，只保留头像）
        page.addView(Ui.section(c, "外观"))
        val look = V4.card(c, 12, 12, 6)
        look.addView(Ui.text(c, "头像 · 默认 4 款", 13f, Ui.TEXT, true))
        look.addView(presetRow(c))
        look.addView(Ui.divider(c))
        look.addView(V4.row(c, "查看头像大图", "默认与自定义都支持", symbol = "◉", onClick = { MediaPreview.show(c, "avatar") }))
        look.addView(V4.row(c, "上传头像", "从相册选择自定义图片", symbol = "＋", onClick = { pickAvatar() }))
        look.addView(V4.row(c, "恢复默认头像", "一键还原内置款", symbol = "↺", onClick = {
            Account.clearCustomAvatar(this)
            Prefs.setAvatarPreset(0)
            render()
            Dialogs.toast(this, "已恢复默认头像")
        }))
        page.addView(look)

        // 内容与安全
        page.addView(Ui.section(c, "内容与安全"))
        val g2 = V4.card(c, 0, 12, 6)
        g2.addView(V4.row(c, "我的收藏", "${RssHub.favorites().size} 条", symbol = "★", onClick = {
            startActivity(Intent(this, ListActivity::class.java)
                .putExtra("kind", "favorite").putExtra("title", "我的收藏"))
        }))
        g2.addView(V4.row(c, "消息", "未读通知与公告", symbol = "✉", onClick = {
            startActivity(Intent(this, ListActivity::class.java)
                .putExtra("kind", "message").putExtra("title", "消息"))
        }))
        val can2fa = AppState.twoFactorAvailable()
        val twoFaSub = when {
            can2fa -> if (Prefs.totpEnabled()) "在线可用 · 已启用" else "在线可用"
            AppState.online && ServiceStatus.current.service && AppState.signalBars() < 2 -> "当前信号受限（需两格及以上）"
            else -> "离线不可用"
        }
        g2.addView(V4.row(c, "双重认证（TOTP）", twoFaSub, symbol = "⚿", onClick = {
            if (can2fa) startActivity(Intent(this, TwoFactorActivity::class.java))
            else Dialogs.toast(this, AppState.gateBlocked("双重认证（TOTP）", 2)
                ?: "仅在在线模式可用；可从测试模式旁路预览")
        }))
        val onlineRowSub = when {
            live && synced -> "已连接在线服务 · ${Account.onlineName()}"
            live -> "在线服务可用 · 点此上传本地账号"
            synced -> "上次已登录（${Account.onlineName()}）· 当前未连接"
            else -> "未登录 · 连上后自动上传本地账号"
        }
        g2.addView(V4.row(c, "登录至在线服务", onlineRowSub, symbol = "☁", onClick = {
            if (live && synced) confirmDisconnectOnline() else loginOnlineWithWelcome()
        }))
        g2.addView(V4.row(c, "继承至另一部设备",
            "生成二维码或写入 NFC 卡，让新设备继承此账号", symbol = "⇄", onClick = { openInheritQr() }))
        g2.addView(V4.row(c, "通行密钥（身份验证器）",
            if (Prefs.passkeyBound()) "已绑定 · 点此重新绑定" else "未绑定 · 点此绑定通行密钥",
            symbol = "◎", onClick = {
                requireOnline("通行密钥绑定", minBars = 3) { startPasskeyRegister() }
            }))
        g2.addView(V4.row(c, "登录密码（4~6 位数字）",
            if (Account.hasPin()) "已设置 · 用于 QR / NFC 继承后的快捷登录"
            else "未设置 · 可设置 4~6 位数字快捷登录密码",
            symbol = "PIN", onClick = { editPinDialog() }))
        page.addView(g2)

        // 退出 / 注销
        if (Account.isLoggedIn()) {
            page.addView(Ui.section(c, "账号操作"))
            page.addView(V4.cardRow(c, "退出登录", "账号资料保留，可用原密码再登录", symbol = "↩", danger = true) {
                ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "退出登录",
                    listOf("退出后保留本地账号资料与收藏，下次可用原账号密码继续登录。"),
                    listOf("退出登录" to {
                        Account.logout()
                        mode = "gate"
                        render()
                    }, "取消" to { }))
            })
            if (!Account.isOnline()) {
                page.addView(V4.cardRow(c, "注销本地账号", "清除用户名、密码与 UUID，需重新注册", symbol = "✕", danger = true) {
                    ChoiceCard.show(this, SelfCheck.LEVEL_ORANGE, "注销本地账号",
                        listOf("会清除用户名、密码与 UUID，之后需重新注册。确定吗？"),
                        listOf("确定" to {
                            Account.erase()
                            mode = "gate"
                            render()
                        }, "取消" to { }))
                })
            }
        }
        page.addView(Ui.text(c, AppVer.LINE, 10.5f, Ui.MUTED, false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 18), Ui.dp(c, 16), 0)
        })
        return shell("账户信息", page)
    }

    // ---------- 4.0.12：新登录方式 / 账号继承 / 通行密钥 / 4~6 位登录密码 ----------

    private fun onlineNow(): Boolean = ServiceStatus.current.let { it.checked && it.service }

    /** 当前为本地登录/本地账号但在线同步被信号门禁挡住时的提示，避免误说成“连不上服务器”。 */
    private fun syncPendingToast(created: Boolean): String {
        val snap = ServiceStatus.current
        val bars = AppState.signalBars()
        val prefix = if (created) "本地账号已创建，" else "当前为本地登录，"
        return if (snap.service && bars in 1..2)
            prefix + "信号 ${bars} 格（${snap.tierLabel}），在线同步暂不可用，信号恢复后自动同步"
        else if (created) "本地账号已创建，连上在线服务后会自动上传"
        else "当前为本地登录，连上在线服务后会自动上传"
    }

    private fun showSignalBlocked(what: String, minBars: Int, action: () -> Unit) {
        val snap = ServiceStatus.current
        val blocked = AppState.gateBlocked(what, minBars) ?: snap.signalNote
        val need = if (minBars >= 3) "三格正常" else "两格及以上"
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "当前信号${snap.bars}格，${what}暂不可用",
            listOf(
                blocked,
                "需要${need}信号；信号按网络延迟与内容可用性双判定，可查看顶部状态行。",
                snap.serviceNote
            ),
            listOf(
                "关闭" to { },
                "重新检测" to {
                    Dialogs.toast(this@AccountActivity, "正在重新检测在线服务…")
                    ServiceStatus.refresh(applicationContext, force = true) { s ->
                        main.post {
                            if (isFinishing || isDestroyed) return@post
                            if (s.checked && s.service && s.bars >= minBars) {
                                Dialogs.toast(this@AccountActivity, "信号已满足，继续执行")
                                action()
                            } else {
                                Dialogs.toast(this@AccountActivity, "当前信号 ${s.bars} 格，仍不满足${need}条件")
                            }
                        }
                    }
                }
            )
        )
    }

    private fun requireOnline(what: String, minBars: Int = 2, action: () -> Unit) {
        val snap = ServiceStatus.current
        if (onlineNow()) {
            if (snap.bars >= minBars) { action(); return }
            showSignalBlocked(what, minBars, action)
            return
        }
        val note = snap.serviceNote.ifBlank { "尚未检测" }
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "需要先连接在线服务",
            listOf(
                "$what 需要使用在线服务。",
                "当前在线服务器：${Prefs.serverUrl()} · $note",
                "请确认网络能访问在线服务器，或到「显示与朗读设置 → 在线服务 → 服务器地址」修改地址。"
            ),
            listOf(
                "关闭" to { },
                "重新检测" to {
                    Dialogs.toast(this@AccountActivity, "正在重新检测在线服务…")
                    ServiceStatus.refresh(applicationContext, force = true) { s ->
                        main.post {
                            if (isFinishing || isDestroyed) return@post
                            if (s.checked && s.service && s.bars >= minBars) {
                                Dialogs.toast(this@AccountActivity, "在线服务已连接，信号 ${s.bars} 格")
                                action()
                            } else if (s.checked && s.service) {
                                Dialogs.toast(this@AccountActivity, "在线服务已连接，但当前信号 ${s.bars} 格，暂不满足条件")
                            } else {
                                Dialogs.toast(this@AccountActivity, "仍未连上在线服务，请检查网络或服务器地址")
                            }
                        }
                    }
                }
            )
        )
    }

    private fun qrPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = V4.card(c, 16)
        card.addView(Ui.text(c, "QR 码反扫登录", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c,
            "用本机相机扫描旧设备「账户信息 → 继承至另一部设备」弹出的二维码，即可把旧设备上的账号继承到本机。",
            12.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
            setLineSpacing(0f, 1.35f)
        })
        card.addView(Ui.text(c, "需要连接在线服务；继承成功后可为新设备设置 4~6 位数字登录密码。", 12f, Ui.BRAND_TEXT).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
        })
        card.addView(Ui.text(c, "当前在线服务器：${Prefs.serverUrl()}", 11f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 6), 0, 0)
        })
        body.addView(card)
        body.addView(primary(c, "打开相机扫描二维码") {
            requireOnline("QR 码扫码登录", minBars = 3) { startQrScan() }
        })
        body.addView(outline(c, "手动输入继承码") {
            requireOnline("QR 码扫码登录", minBars = 3) {
                Sheet.show(this@AccountActivity, "手动输入继承码",
                    listOf("输入旧设备二维码下方的继承码或完整链接。"),
                    input = true, inputHint = "继承码 / newspulse://inherit?code=…",
                    actions = listOf(
                        "验证并继承" to { text ->
                            val code = DeviceInherit.extractCode(text)
                            if (code == null) Dialogs.toast(this@AccountActivity, "继承码格式不对")
                            else redeemInherit(code)
                        },
                        "取消" to { }
                    ))
            }
        })
        body.addView(outline(c, "返回登录") { mode = "login"; render() })
        return shell("QR 码扫码登录", body)
    }

    private fun nfcPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = V4.card(c, 16)
        card.addView(Ui.text(c, "NFC 读卡登录", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c,
            "将旧设备写入过账号继承信息的 NFC 卡贴近手机背面 NFC 感应区，读卡成功后会把旧账号继承到本机。",
            12.5f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
            setLineSpacing(0f, 1.35f)
        })
        card.addView(Ui.text(c, "需要连接在线服务；读卡成功后设置 4~6 位数字登录密码。", 12f, Ui.BRAND_TEXT).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
        })
        card.addView(Ui.text(c, "当前在线服务器：${Prefs.serverUrl()}", 11f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 6), 0, 0)
        })
        body.addView(card)
        body.addView(primary(c, "开始读卡") {
            requireOnline("NFC 读卡登录", minBars = 3) { startNfcRead() }
        })
        body.addView(outline(c, "返回登录") { mode = "login"; render() })
        return shell("NFC 读卡登录", body)
    }

    private fun pinLoginDialog() {
        if (!Account.hasPin()) {
            ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "未设置 4~6 位登录密码",
                listOf("4~6 位数字登录密码用于 QR 码 / NFC 继承账号后的快捷登录，也可以登录后在账户信息页的「登录密码（4~6 位数字）」里设置。"),
                listOf("知道了" to { }))
            return
        }
        Sheet.show(this@AccountActivity, "4~6 位登录密码",
            listOf("输入 4~6 位数字登录密码，登录本机已继承的账号。"),
            input = true, inputHint = "4~6 位数字", mask = true, number = true,
            actions = listOf(
                "登录" to { text ->
                    val pin = text.trim()
                    if (!Account.pinValid(pin)) {
                        Dialogs.toast(this@AccountActivity, "请输入4~6位数字登录密码")
                    } else if (!Account.loginWithPin(pin)) {
                        Dialogs.toast(this@AccountActivity, "登录密码不对")
                    } else {
                        Prefs.setLoggedIn(true)
                        val n = Account.localName().ifBlank { Prefs.accName() }
                        PendingUpload.mark(applicationContext, n)
                        mode = "info"; renderedMode = ""; render()
                        UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                            main.post {
                                if (isFinishing || isDestroyed) return@post
                                if (ok) ServiceStatus.refresh(applicationContext, force = true)
                                if (mode == "info") render()
                            }
                        }
                    }
                },
                "取消" to { }
            ))
    }

    private fun startQrScan() {
        try {
            startActivityForResult(Intent(this, QrScanActivity::class.java), REQ_QR)
        } catch (t: Throwable) {
            Dialogs.toast(this, "无法打开扫码页：" + (t.message ?: "未知错误"))
        }
    }

    private fun startNfcRead() {
        val ad = try { NfcAdapter.getDefaultAdapter(this) } catch (_: Throwable) { null }
        if (ad == null) {
            Dialogs.toast(this, "本机没有 NFC 硬件，无法使用 NFC 读卡登录")
            return
        }
        try {
            startActivityForResult(Intent(this, NfcTransferActivity::class.java)
                .putExtra(NfcTransferActivity.EXTRA_ACTION, NfcTransferActivity.ACTION_READ), REQ_NFC)
        } catch (t: Throwable) {
            Dialogs.toast(this, "无法打开 NFC 读卡页：" + (t.message ?: "未知错误"))
        }
    }

    private fun startNfcWrite(uri: String) {
        val ad = try { NfcAdapter.getDefaultAdapter(this) } catch (_: Throwable) { null }
        if (ad == null) {
            Dialogs.toast(this, "本机没有 NFC 硬件，无法写入 NFC 卡")
            return
        }
        try {
            startActivityForResult(Intent(this, NfcTransferActivity::class.java)
                .putExtra(NfcTransferActivity.EXTRA_ACTION, NfcTransferActivity.ACTION_WRITE)
                .putExtra(NfcTransferActivity.EXTRA_PAYLOAD, uri), REQ_NFC_WRITE)
        } catch (t: Throwable) {
            Dialogs.toast(this, "无法打开 NFC 写卡页：" + (t.message ?: "未知错误"))
        }
    }

    private fun redeemInherit(code: String) {
        if (busyInherit) return
        busyInherit = true
        val h = ProgressCard.show(this, "正在验证继承信息…",
            listOf("正在向在线服务确认继承码，并读取旧账号资料。"))
        OnlineService.redeemInheritCode(applicationContext, code) { r ->
            main.post {
                busyInherit = false
                if (isFinishing || isDestroyed) { h.dismiss(); return@post }
                if (!r.ok) {
                    h.finish("账号继承失败", ErrorDialogs.E_LOGIN,
                        listOf(r.note.ifBlank { "继承码无效、已过期或已被使用。" },
                            "请在旧设备「账户信息 → 继承至另一部设备」重新生成。",
                            "两台设备需连接同一个在线服务：${Prefs.serverUrl()}"))
                    return@post
                }
                h.dismiss()
                DeviceInherit.applyProfile(applicationContext, r)
                ServiceStatus.refresh(applicationContext, force = true)
                DeviceInherit.promptSetPin(this@AccountActivity) {
                    mode = "info"
                    renderedMode = ""
                    render()
                }
            }
        }
    }

    private fun startPasskeyLogin() {
        val h = ProgressCard.show(this, "正在调用通行密钥…",
            listOf("请在系统凭据选择器中选择已绑定的通行密钥。", "通行密钥由 Google Play 服务 / 系统身份验证器保存。"))
        PasskeyHelper.login(this) { r ->
            main.post {
                if (isFinishing || isDestroyed) { h.dismiss(); return@post }
                if (!r.ok) {
                    h.finish("通行密钥登录失败", ErrorDialogs.E_LOGIN,
                        listOf(r.note.ifBlank { "当前设备没有可用的通行密钥或验证未通过。" },
                            "绑定时需在线服务可通过 HTTPS 域名访问，并配置 Digital Asset Links（assetlinks.json）。"))
                    return@post
                }
                h.dismiss()
                DeviceInherit.applyProfile(applicationContext, r)
                ServiceStatus.refresh(applicationContext, force = true)
                if (Account.hasPin()) {
                    mode = "info"; renderedMode = ""; render()
                } else {
                    DeviceInherit.promptSetPin(this@AccountActivity) {
                        mode = "info"; renderedMode = ""; render()
                    }
                }
            }
        }
    }

    private fun startPasskeyRegister() {
        val h = ProgressCard.show(this, "正在绑定通行密钥…",
            listOf("请在系统凭据管理器中按提示创建通行密钥。", "需要已连接在线服务，并由 Google Play 服务提供通行密钥支持。"))
        PasskeyHelper.register(this) { ok, msg ->
            main.post {
                if (isFinishing || isDestroyed) { h.dismiss(); return@post }
                if (!ok) {
                    h.finish("通行密钥绑定失败", ErrorDialogs.E_LOGIN,
                        listOf(msg,
                            "请确认在线服务通过 HTTPS 域名访问，并在该域名下提供 /.well-known/assetlinks.json。"))
                    return@post
                }
                h.dismiss()
                render()
                ChoiceCard.show(this, SelfCheck.LEVEL_GREEN, "已绑定通行密钥",
                    listOf("之后在登录页点「通行密钥登录（身份验证器）」即可使用。"),
                    listOf("知道了" to { }))
            }
        }
    }

    private fun openInheritQr() {
        requireOnline("继承至另一部设备", minBars = 3) {
            if (Prefs.onlineToken().isBlank()) {
                val h0 = ProgressCard.show(this, "正在同步在线账号…",
                    listOf("生成继承码前需要先取得在线账号令牌。"))
                UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                    main.post {
                        if (isFinishing || isDestroyed) { h0.dismiss(); return@post }
                        h0.dismiss()
                        if (ok && Prefs.onlineToken().isNotBlank()) createInheritQrNow()
                        else ChoiceCard.show(this@AccountActivity, SelfCheck.LEVEL_BLUE, "无法生成继承码",
                            listOf("在线服务未返回有效账号令牌，请先点「重新同步本地资料至在线服务」。"),
                            listOf("知道了" to { }))
                    }
                }
            } else {
                createInheritQrNow()
            }
        }
    }

    private fun createInheritQrNow() {
        val h = ProgressCard.show(this, "正在生成继承二维码…",
            listOf("正在向在线服务申请一次性继承码。"))
        OnlineService.createInheritCode(applicationContext) { uri, note ->
            main.post {
                if (isFinishing || isDestroyed) { h.dismiss(); return@post }
                h.dismiss()
                if (uri.isNullOrBlank()) {
                    ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "生成继承码失败",
                        listOf(note.ifBlank { "在线服务未返回继承码，请稍后重试。" }),
                        listOf("知道了" to { }))
                } else {
                    val code = DeviceInherit.extractCode(uri) ?: ""
                    InheritQrCard.show(this, uri, code,
                        onRefresh = { openInheritQr() },
                        onWriteNfc = { startNfcWrite(uri) })
                }
            }
        }
    }

    private fun editPinDialog() {
        Sheet.show(this@AccountActivity, "登录密码（4~6 位数字）",
            listOf("只支持 4~6 位数字，用于通过 QR 码 / NFC 继承账号后的快捷登录。",
                "留空并点「保存」可清除已设置的登录密码。"),
            input = true,
            inputHint = if (Account.hasPin()) "已设置，输入新密码可修改" else "4~6 位数字",
            mask = true, number = true,
            actions = listOf(
                "保存" to { text ->
                    val pin = text.trim()
                    if (pin.isNotEmpty() && !Account.pinValid(pin)) {
                        Dialogs.toast(this@AccountActivity, "登录密码只支持4~6位数字，请重新设置")
                    } else {
                        Account.setPin(pin)
                        render()
                        Dialogs.toast(this@AccountActivity, if (pin.isBlank()) "已清除登录密码" else "已设置 4~6 位登录密码")
                    }
                },
                "取消" to { }
            ))
    }

    override fun onBackPressed() {
        when (mode) {
            "login", "register" -> { mode = "gate"; render() }
            "qr", "nfc" -> { mode = "login"; render() }
            else -> super.onBackPressed()
        }
    }

    private fun renameAccountNo() {
        val c = this
        Dialogs.input(c, "修改账号编号", "一天可改 1 次，一个月可改 3 次", Prefs.accAccount()) { v ->
            val t = v.trim()
            if (t.isEmpty() || t == Prefs.accAccount()) return@input
            Account.setAccountNo(t)
            render()
            PendingSync.markRename(c, t)
            OnlineService.rename(c, t) { r ->
                if (r.ok) {
                    PendingSync.clearRename(c)
                    Dialogs.toast(c, "账号编号已同步，今日剩余 ${r.dayLeft} 次")
                } else {
                    PendingSync.markRename(c, t)
                    Dialogs.toast(c, "编号已在本机更新，联网后自动同步")
                }
            }
        }
    }

    private fun presetRow(c: Context): LinearLayout = Ui.horizontal(c).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(0, Ui.dp(c, 8), 0, Ui.dp(c, 4))
        layoutParams = lp
        for (i in 0 until Account.PRESET_COUNT) {
            val cell = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val preview = ImageView(c).apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(c, 46), Ui.dp(c, 46))
                setImageResource(Account.avatarRes(i))
                background = null
                contentDescription = "默认头像${i + 1}，双击更换"
                setOnClickListener {
                    Account.clearCustomAvatar(c)
                    Prefs.setAvatarPreset(i)
                    render()
                    Dialogs.toast(c, "已更换为默认头像${i + 1}")
                }
            }
            cell.addView(preview)
            cell.addView(Ui.text(c, "默认 ${i + 1}", 10f, Ui.SUB, false, Gravity.CENTER))
            addView(cell)
        }
    }

    private fun pickAvatar() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        skipNextResumeRender = true
        try {
            startActivityForResult(i, REQ_AVATAR)
        } catch (_: Exception) {
            skipNextResumeRender = false
            Dialogs.toast(this, "没有可用的文件选择器")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_QR) {
            if (resultCode == Activity.RESULT_OK) {
                val code = data?.getStringExtra(QrScanActivity.EXTRA_QR).orEmpty()
                if (code.isNotBlank()) redeemInherit(code)
            }
            return
        }
        if (requestCode == REQ_NFC) {
            if (resultCode == Activity.RESULT_OK) {
                val code = data?.getStringExtra(NfcTransferActivity.EXTRA_CODE).orEmpty()
                if (code.isNotBlank()) redeemInherit(code)
            }
            return
        }
        if (requestCode == REQ_NFC_WRITE) {
            if (resultCode == Activity.RESULT_OK) Dialogs.toast(this, "继承信息已写入 NFC 卡")
            return
        }
        if (requestCode != REQ_AVATAR || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ok = Account.saveAvatarFromUri(this, uri)
        Dialogs.toast(this, if (ok) "头像已更换，随时可以再换" else "图片读取失败")
        if (ok) render()
    }

    /** 已连接在线服务时点同一入口：先确认是否退出并切回本地账号。 */
    private fun confirmDisconnectOnline() {
        ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "当前已连接至在线服务",
            listOf("是否退出登录并切换至本地账号？", "退出后本地账号资料与收藏保留，可随时重新登录在线服务。"),
            listOf(
                "退出登录" to {
                    Prefs.setOnlineLoggedIn(false)
                    Prefs.setOnlineToken("")
                    Prefs.setOnlineAccount("")
                    Prefs.setLoggedIn(true)
                    Dialogs.toast(this, "已退出在线服务，当前使用本地账号")
                    ServiceStatus.refresh(applicationContext, force = true) {
                        main.post { if (!isFinishing && !isDestroyed) render() }
                    }
                },
                "暂不退出" to { }
            ))
    }

    /** 未连接时走旧版「欢迎使用在线服务」确认弹窗，确认后带加载条连接并登录。 */
    private fun loginOnlineWithWelcome() {
        if (syncing) return
        if (AppState.gateBlocked("登录至在线服务", 2) != null) {
            showSignalBlocked("登录至在线服务", 2) { loginOnlineWithWelcome() }
            return
        }
        UpdateFlow.loginEntry(this) { ok ->
            main.post {
                if (isFinishing || isDestroyed) return@post
                if (ok) {
                    Dialogs.toast(this@AccountActivity, "已登录至在线服务")
                    ServiceStatus.refresh(applicationContext, force = true) {
                        main.post { if (!isFinishing && !isDestroyed && mode == "info") render() }
                    }
                } else {
                    Dialogs.toast(this@AccountActivity, "当前无法连接至在线服务，已保留本地账号")
                    if (mode == "info") render()
                }
            }
        }
    }

    /** 在线同步：成功后马上强制重探 /health，再按实时状态重绘，不再出现「同步成功但状态行还是灰的」。 */
    private fun syncOnline() {
        if (syncing) return
        if (AppState.gateBlocked("在线资料同步", 2) != null) {
            showSignalBlocked("在线资料同步", 2) { syncOnline() }
            return
        }
        syncing = true
        Dialogs.toast(this@AccountActivity, "正在检测在线服务并同步…")
        UpdateFlow.syncLocalAccount(applicationContext) { ok ->
            main.post {
                syncing = false
                if (isFinishing || isDestroyed) return@post
                Dialogs.toast(this@AccountActivity,
                    if (ok) "已上传并同步至在线服务"
                    else syncPendingToast(created = false))
                ServiceStatus.refresh(applicationContext, force = true) {
                    main.post {
                        if (!isFinishing && !isDestroyed && mode == "info") render()
                    }
                }
            }
        }
    }

    // ---------- 小控件 ----------

    private fun edit(c: Context, hint: String, inputType: Int): EditText = EditText(c).apply {
        this.hint = hint
        this.inputType = inputType
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.MUTED)
        textSize = 14.5f
        background = Ui.shape(c, Ui.SURFACE2, Ui.STROKE, 12, 1)
        setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(0, Ui.dp(c, 10), 0, 0)
        layoutParams = lp
    }

    private fun primary(c: Context, label: String, onClick: () -> Unit): View =
        V4.primaryButton(c, label, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 5), Ui.dp(c, 12), Ui.dp(c, 5)) }
        }

    private fun outline(c: Context, label: String, onClick: () -> Unit): View =
        V4.outlineButton(c, label, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(Ui.dp(c, 12), Ui.dp(c, 5), Ui.dp(c, 12), Ui.dp(c, 5)) }
        }
}
