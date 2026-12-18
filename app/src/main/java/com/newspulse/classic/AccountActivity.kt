package com.newspulse.classic

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
 *  已登录 → 账户信息（V4 卡片）+ 在线同步状态 + 头像/墙纸 + 双重认证
 */
class AccountActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var mode = "gate"
    private var entered = false
    private var firstResume = true

    companion object {
        private const val REQ_AVATAR = 2101
        private const val REQ_WALLPAPER = 2102
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        mode = if (Account.isLoggedIn()) "info" else "gate"
        render()
    }

    override fun onResume() {
        super.onResume()
        if (!firstResume && mode == "info" && Account.isLoggedIn()) render()
        firstResume = false
    }

    private fun render() {
        // 4.0.5：点按钮重绘整页时记住原滚动位置，不再「一点就弹回最上面」
        val keepY = if (entered) findScroll(findViewById(android.R.id.content))?.scrollY ?: 0 else 0
        val view = when (mode) {
            "info" -> infoPage()
            "login" -> loginPage()
            "register" -> registerPage()
            else -> gatePage()
        }
        setContentView(view)
        if (!entered) { entered = true; Ui.fadeIn(view, 240L) }
        else {
            view.animate().cancel(); view.alpha = 1f
            if (keepY > 0) {
                val sv = findScroll(findViewById(android.R.id.content))
                sv?.post { sv.scrollTo(0, keepY) }
            }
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
        body.addView(notice)

        body.addView(primary(c, "登录") { mode = "login"; render() })
        body.addView(outline(c, "注册本地账号") { mode = "register"; render() })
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
        card.addView(Ui.text(c, "输入本机注册的账号 / 用户名 / UUID 和密码，离线也能登录。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6))
        })
        val account = edit(c, "账号 / 用户名 / UUID 三选一", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "密码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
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
                                Dialogs.toast(this@AccountActivity, "已同步到在线服务")
                                if (mode == "info") render()
                            } else if (!isFinishing) {
                                Dialogs.toast(this@AccountActivity, "当前为本地登录，连上在线服务后会自动上传")
                            }
                        }
                    }
                }
                Prefs.accName().isBlank() -> err.text = "本地还没有账号，请先点「注册本地账号」"
                else -> err.text = "账号或密码不对"
            }
        })
        body.addView(outline(c, "注册本地账号") { mode = "register"; render() })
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
        card.addView(Ui.text(c, "设置用户名与密码，立即在本机登录；连上在线服务后自动上传为在线账号。", 12f, Ui.SUB).apply {
            setPadding(0, Ui.dp(c, 4), 0, Ui.dp(c, 6))
        })
        val name = edit(c, "用户名", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "设置密码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(name)
        card.addView(pass)
        card.addView(passwordToggle(c, pass))
        body.addView(card)
        val err = Ui.text(c, "", 12f, Ui.DANGER, true).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 2))
        }
        body.addView(err)

        body.addView(primary(c, "注册并登录") {
            val n = name.text.toString().trim()
            val p = pass.text.toString()
            err.text = ""
            if (n.isEmpty() || p.isEmpty()) {
                err.text = "用户名和密码都要填"
            } else if (!Account.register(n, p)) {
                err.text = "注册失败，请检查用户名和密码"
            } else {
                Account.issueUuid()
                Prefs.setLoggedIn(true)
                Prefs.setNick(n)
                PendingUpload.mark(this@AccountActivity, n)
                mode = "info"
                render()
                UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                    main.post {
                        if (ok) {
                            Dialogs.toast(this@AccountActivity, "本地账号已创建并同步到在线服务")
                            if (mode == "info") render()
                        } else if (!isFinishing) {
                            Dialogs.toast(this@AccountActivity, "本地账号已创建，连上在线服务后会自动上传")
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

        // 账号 Hero 卡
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
            box.addView(Ui.text(c, Account.statusText() + if (Account.isOnline()) " · 在线服务已同步" else " · 本地登录", 12f,
                if (Account.isOnline()) Ui.OK else Ui.BRAND_TEXT).apply {
                setPadding(0, Ui.dp(c, 3), 0, 0)
            })
            addView(box)
        })
        val statusBg = if (Account.isOnline()) 0x2234D399 else 0x226EA8FF
        hero.addView(Ui.text(c,
            if (Account.isOnline()) "在线服务已连接：本地账号资料已上传并同步。"
            else "本地登录模式：未连接在线服务也可正常使用；连接后会自动上传本地资料。",
            12f, if (Account.isOnline()) Ui.OK else Ui.BRAND_TEXT).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8))
            background = Ui.shape(c, statusBg, 0, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, Ui.dp(c, 12), 0, 0) }
        })
        hero.addView(V4.outlineButton(c,
            if (Account.isOnline()) "重新同步本地资料至在线服务" else "立即上传本地资料至在线服务", {
            UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                main.post {
                    Dialogs.toast(this, if (ok) "已上传并同步至在线服务" else "在线服务暂不可用，保持本地登录，连上后会自动上传")
                    if (mode == "info") render()
                }
            }
        }).apply {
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
        g1.addView(V4.row(c, SessionText.LOCAL_ACCOUNT_ROW, Account.localName().ifBlank { "未注册" }))
        g1.addView(V4.row(c, SessionText.ONLINE_ACCOUNT_ROW, Account.onlineName().ifBlank { "未登录在线服务" }))
        page.addView(g1)

        // 外观
        page.addView(Ui.section(c, "外观"))
        val look = V4.card(c, 12, 12, 6)
        look.addView(Ui.text(c, "头像 · 默认 4 款", 13f, Ui.TEXT, true))
        look.addView(presetRow(c, true))
        look.addView(Ui.text(c, "墙纸 · 默认 4 款", 13f, Ui.TEXT, true).apply {
            setPadding(0, Ui.dp(c, 8), 0, 0)
        })
        look.addView(presetRow(c, false))
        look.addView(Ui.divider(c))
        look.addView(V4.row(c, "查看头像大图", "默认与自定义都支持", symbol = "◉", onClick = { MediaPreview.show(c, "avatar") }))
        look.addView(V4.row(c, "查看墙纸大图", "默认与自定义都支持", symbol = "▣", onClick = { MediaPreview.show(c, "wallpaper") }))
        look.addView(V4.row(c, "上传头像", "从相册选择自定义图片", symbol = "＋", onClick = { pick("avatar", REQ_AVATAR) }))
        look.addView(V4.row(c, "上传墙纸", "从相册选择自定义图片", symbol = "＋", onClick = { pick("wallpaper", REQ_WALLPAPER) }))
        look.addView(V4.row(c, "恢复默认头像与墙纸", "一键还原内置款", symbol = "↺", onClick = {
            Account.clearCustom(this, "avatar")
            Account.clearCustom(this, "wallpaper")
            Prefs.setAvatarPreset(0); Prefs.setWallpaperPreset(0)
            render()
            Dialogs.toast(this, "已恢复默认头像与墙纸")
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
        g2.addView(V4.row(c, "双重认证（TOTP）",
            if (can2fa) (if (Prefs.totpEnabled()) "在线可用 · 已启用" else "在线可用")
            else "离线不可用", symbol = "⚿", onClick = {
                if (can2fa) startActivity(Intent(this, TwoFactorActivity::class.java))
                else Dialogs.toast(this, "仅在在线模式可用；可从测试模式旁路预览")
            }))
        g2.addView(V4.row(c, "登录至在线服务",
            if (Account.isOnline()) "已登录在线服务 · ${Account.onlineName()}" else "未登录 · 连上后自动上传本地账号",
            symbol = "☁", onClick = {
                UpdateFlow.syncLocalAccount(applicationContext) { ok ->
                    main.post {
                        Dialogs.toast(this@AccountActivity, if (ok) "已同步到在线服务" else "在线服务暂不可用，保持本地登录")
                        if (mode == "info") render()
                    }
                }
            }))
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

    private fun presetRow(c: Context, avatar: Boolean): LinearLayout = Ui.horizontal(c).apply {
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
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(c, if (avatar) 46 else 58), Ui.dp(c, 46)
                )
                if (avatar) {
                    setImageResource(Account.avatarRes(i))
                    background = null
                } else {
                    background = Account.wallpaperDrawable(i)
                    setImageBitmap(null)
                }
                contentDescription = (if (avatar) "默认头像" else "默认墙纸") + "${i + 1}，双击更换"
                setOnClickListener {
                    if (avatar) {
                        Account.clearCustom(c, "avatar")
                        Prefs.setAvatarPreset(i)
                    } else {
                        Account.clearCustom(c, "wallpaper")
                        Prefs.setWallpaperPreset(i)
                    }
                    render()
                    Dialogs.toast(c, "已一键更换")
                }
            }
            cell.addView(preview)
            cell.addView(Ui.text(c, "默认 ${i + 1}", 10f, Ui.SUB, false, Gravity.CENTER))
            addView(cell)
        }
    }

    private fun pick(which: String, req: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(i, req)
        } catch (_: Exception) {
            Dialogs.toast(this, "没有可用的文件选择器")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val which = when (requestCode) {
            REQ_AVATAR -> "avatar"
            REQ_WALLPAPER -> "wallpaper"
            else -> return
        }
        val ok = Account.saveFromUri(this, uri, which)
        Dialogs.toast(this, if (ok) "已更换，随时可以再换" else "图片读取失败")
        if (ok) render()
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
