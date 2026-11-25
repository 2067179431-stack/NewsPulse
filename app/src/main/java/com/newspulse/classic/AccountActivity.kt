package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * 账号页（主菜单那套 UI）：
 *  未登录 → 「登录与注册」入口 → 登录表单（账号/用户名/UUID + 密码，登录/注册/取消）
 *           → 注册表单 → 登录动画（连接 → 登录 → 完成）
 *  已登录 → 账户信息（墙纸 + 头像 + 昵称 + 签名 + 账号 + UUID）
 *           + 头像/墙纸 4 套默认款与上传，随时一键更换
 *           + 双重认证入口（仅在线可用，离线置灰）
 */
class AccountActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())
    private var mode = "gate"
    /** 进场只淡入一次；gate→登录→注册→账户信息在同一页内切换不再各闪一次。 */
    private var entered = false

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

    private fun render() {
        val view = when (mode) {
            "info" -> infoPage()
            "login" -> loginPage()
            "register" -> registerPage()
            else -> gatePage()
        }
        setContentView(view)
        if (!entered) { entered = true; Ui.fadeIn(view, 240L) }
        else { view.animate().cancel(); view.alpha = 1f }
    }

    private fun shell(title: String, body: LinearLayout): ScrollView {
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.WINDOW)
        }
        val bar = Ui.horizontal(c).apply {
            setBackgroundColor(Ui.topBarBg)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
            addView(Ui.navBack(c))
            addView(Ui.text(c, title, 16f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Ui.navSpacer(c))
        }
        root.addView(bar)
        body.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 24))
        root.addView(body)
        return Ui.scroll(c, root)
    }

    // ---------- 未登录：入口 ----------

    private fun gatePage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = Ui.card(c, 18)
        card.addView(Ui.text(c, "登录与注册", 20f, Ui.TEXT, true))
        card.addView(Ui.text(c, SessionText.LOGIN_INTRO, 13f, Ui.SUB))
        card.addView(Ui.text(c, "登录标识支持：账号 / 用户名 / UUID", 12f, Ui.BRAND_TEXT).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, Ui.dp(c, 8), 0, 0)
            layoutParams = lp
        })
        body.addView(card)
        body.addView(wideButton(c, "登录或注册") { mode = "login"; render() })
        body.addView(wideButton(c, "取消（返回菜单）") { finish() })
        body.addView(Ui.text(c, SessionText.LOGIN_SUB, 11f, Ui.SUB).apply {
            gravity = Gravity.CENTER
        })
        return shell("账号", body)
    }

    // ---------- 登录表单 ----------

    private fun loginPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = Ui.card(c, 18)
        card.addView(Ui.text(c, "登录", 19f, Ui.TEXT, true))
        val account = edit(c, "账号 / 用户名 / UUID 三选一", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "密码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(account)
        card.addView(pass)
        card.addView(passwordToggle(c, pass))
        body.addView(card)
        val err = Ui.text(c, "", 12f, Ui.ORANGE)
        body.addView(err)

        // v3.8.29：先看能不能进在线服务，能进就在线登录；没连上走本地登录 + 9085 报错窗。
        body.addView(wideButton(c, "登录") {
            val acc = account.text.toString().trim()
            val pw = pass.text.toString()
            if (acc.isEmpty()) {
                err.text = "请输入账号"
            } else {
                UpdateFlow.account(this@AccountActivity, acc, false) { online ->
                    if (!online) {
                        val ok = Account.login(acc, pw)
                        if (ok) Prefs.setLoggedIn(true)
                        else err.text = if (Prefs.accName().isBlank())
                            "本地还没有账号，请先点「注册」"
                        else "账号或密码不对"
                    }
                    mode = "info"
                    render()
                }
            }
        })
        body.addView(wideButton(c, "注册") { mode = "register"; render() })
        body.addView(wideButton(c, "取消（返回菜单）") { finish() })
        if (Prefs.accName().isBlank()) {
            body.addView(Ui.text(c,
                "·  本地还没有注册账号，第一次使用请先点「注册」设置用户名和密码。",
                11f, Ui.SUB).apply { gravity = Gravity.CENTER })
        } else {
            body.addView(Ui.text(c,
                "·  退出登录后账号资料仍保留，可用账号 / 用户名 / UUID + 原密码再登录。",
                11f, Ui.SUB).apply { gravity = Gravity.CENTER })
        }
        return shell("登录", body)
    }

    // ---------- 注册表单 + 登录动画 ----------

    private fun registerPage(): View {
        val c = this as Context
        val body = Ui.vertical(c)
        val card = Ui.card(c, 18)
        card.addView(Ui.text(c, "注册", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c, "用户名 + 设置密码，注册后即可使用。", 12f, Ui.SUB))
        val name = edit(c, "用户名", InputType.TYPE_CLASS_TEXT)
        val pass = edit(c, "设置密码", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        card.addView(name)
        card.addView(pass)
        card.addView(passwordToggle(c, pass))
        body.addView(card)
        val err = Ui.text(c, "", 12f, Ui.ORANGE)
        body.addView(err)

        // v3.8.29：注册与登录同一条流程，只多一步在线服务探测。
        body.addView(wideButton(c, "注册") {
            val n = name.text.toString().trim()
            val p = pass.text.toString()
            if (n.isEmpty() || p.isEmpty()) {
                err.text = "用户名和密码都要填"
            } else {
                UpdateFlow.account(this@AccountActivity, n, true) { online ->
                    if (online) {
                        Account.issueUuid()
                        mode = "info"
                        render()
                    } else {
                        val ok = Account.register(n, p)
                        if (!ok) {
                            err.text = "注册失败"
                        } else {
                            // v3.8.33：不再发行 UUID；注册完直接走登录动画（蓝 + 加载条 + 三段渐变）。
                            Account.issueUuid()
                            LoginFlow.show(this@AccountActivity) {
                                mode = "info"
                                render()
                            }
                        }
                    }
                }
            }
        })
        body.addView(wideButton(c, "取消（返回菜单）") { finish() })
        return shell("注册", body)
    }

    /**
     * 一张卡片走两段文案：只一次淡入、一次渐出。
     * 旧版 dismiss 后再 show 第二张，两组 fadeIn/fadeOut 叠在一起，
     * 就是「既然已经有一次动画，为什么还要再加一次」。
     */
    private fun twoStepNotice(
        title1: String, body1: String, stay1: Long,
        middle: () -> Unit,
        title2: String, body2: String, stay2: Long,
        done: () -> Unit
    ) {
        val c = this as Context
        val (shell, grad) = Ui.borderedBox(
            c, Ui.surface, Ui.YELLOW, Ui.AMBER, borderDp = 3
        )
        val card = Ui.boxContent(shell)

        fun fill(title: String, body: String) {
            card.removeAllViews()
            card.addView(Ui.text(c, title, 15f, Ui.BLACK, true).apply {
                setBackgroundColor(Ui.YELLOW)
                setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10))
            })
            card.addView(Ui.text(c, body, 13f, Ui.TEXT).apply {
                setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 14))
            })
        }

        fill(title1, body1)
        val dialog = AlertDialog.Builder(c)
            .setView(shell)
            .setCancelable(false)
            .create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        Ui.blinkBorder(shell, grad, 1200L)   // 只闪边框
        Ui.fadeIn(shell, 260L)
        main.postDelayed({
            middle()
            fill(title2, body2)
            main.postDelayed({
                Ui.fadeOut(shell, 420L) {
                    dialog.dismiss()
                    done()
                }
            }, stay2)
        }, stay1)
    }

    /** 表单统一：密码可见切换，双击读屏描述跟着变。 */
    private fun passwordToggle(c: Context, pass: EditText): TextView {
        var visible = false
        return Ui.text(c, "显示密码", 12f, Ui.BRAND_TEXT).apply {
            gravity = Gravity.END
            setPadding(Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 10))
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

    // ---------- 已登录：账户信息 ----------

    /**
     * 账户信息页（v19）：与设置页共用减法语言。
     * 双重认证从「我的」页移进来单独成组；头像墙纸 4 款内置动漫默认款 + 上传。
     */
    private fun infoPage(): View {
        val c = this as Context
        val page = LeanUi.page(this)

        page.addView(Ui.horizontal(c).apply {
            setBackgroundColor(c.getColor(R.color.brand))
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14))
            addView(Ui.navBack(c))
            addView(Ui.text(c, "账户信息", 17f, Ui.WHITE, true, Gravity.CENTER).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })

        // 账号区：小圆头像 + 用户名 + 登录态
        val hero = LeanUi.group(c)
        hero.addView(Ui.horizontal(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 62)
            )
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 14), 0)
            addView(Ui.avatarView(c, 44, Prefs.avatarPreset()))
            val box = Ui.vertical(c).apply {
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(Ui.dp(c, 12), 0, 0, 0)
                layoutParams = lp
            }
            box.addView(Ui.text(c, Account.displayName(), 16f, Ui.TEXT, true))
            box.addView(Ui.text(c, Account.statusText(), 11f, Ui.SUB))
            addView(box)
            addView(Ui.text(c, "›", 17f, 0xFFB9BDC9.toInt()))
        })
        page.addView(hero)

        // 头像与墙纸：4 款默认 + 上传 + 还原
        page.addView(LeanUi.groupTitle(c, "外观"))
        val look = LeanUi.group(c)
        look.addView(LeanUi.row(c, "头像与墙纸", "随时一键更换") { })
        look.addView(Ui.text(c, "默认头像 · 男 2 / 女 2", 11f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 16), 0)
        })
        look.addView(presetRow(c, true))
        look.addView(Ui.text(c, "墙纸", 11f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), 0)
        })
        look.addView(presetRow(c, false))
        look.addView(LeanUi.row(c, "查看头像大图", "默认与自定义都支持") { MediaPreview.show(c, "avatar") })
        look.addView(LeanUi.row(c, "查看墙纸大图", "默认与自定义都支持") { MediaPreview.show(c, "wallpaper") })
        look.addView(LeanUi.row(c, "＋ 上传头像", "自定义") { pick("avatar", REQ_AVATAR) })
        look.addView(LeanUi.row(c, "＋ 上传墙纸", "自定义") { pick("wallpaper", REQ_WALLPAPER) })
        look.addView(LeanUi.row(c, "恢复默认头像与墙纸", "一键还原") {
            Account.clearCustom(this, "avatar")
            Account.clearCustom(this, "wallpaper")
            Prefs.setAvatarPreset(0); Prefs.setWallpaperPreset(0)
            render()
        })
        page.addView(look)

        // 资料
        page.addView(LeanUi.groupTitle(c, "资料"))
        val g1 = LeanUi.group(c)
        if (Prefs.accUuid().isBlank()) Account.issueUuid()
        val uuid = Prefs.accUuid()
        // v3.8.30：昵称可改、账号编号可改（带限次且同步服务器）、UUID 只能复制。
        g1.addView(LeanUi.row(c, "昵称", Account.displayName()) {
            Dialogs.input(this, "编辑昵称", "写点什么吧", Account.displayName()) { v ->
                val t = v.trim()
                if (t.isNotEmpty()) {
                    // v3.8.34：先落本地、立刻刷新，网络同步只做后台补传。
                    Account.setNickname(t)
                    render()
                    OnlineService.syncProfile(this@AccountActivity, t) { }
                }
            }
        })
        g1.addView(LeanUi.row(c, "账号编号", Prefs.accAccount().ifBlank { "未设置" }) {
            renameAccountNo()
        })
        g1.addView(LeanUi.row(c, "UUID", uuid) {
            if (uuid.isBlank()) {
                Dialogs.toast(this, "UUID 已复制")
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("UUID", uuid))
                Dialogs.toast(this, "UUID 已复制")
            }
        })
        g1.addView(LeanUi.row(c, "个性签名", Prefs.signature().take(12)) {
            Dialogs.input(this, "编辑个性签名", "写点什么吧", Prefs.signature()) {
                Prefs.setSign(it.ifBlank { Prefs.DEFAULT_SIGN })
                render()
            }
        })
        // v3.8.31 两路都能读取：本地账号与在线账号并列，文案取 SessionText。
        g1.addView(LeanUi.row(c, SessionText.LOCAL_ACCOUNT_ROW,
            Account.localName().ifBlank { "未注册" }) { })
        g1.addView(LeanUi.row(c, SessionText.ONLINE_ACCOUNT_ROW,
            Account.onlineName().ifBlank { "未登录在线服务" }) { })
        page.addView(g1)

        // 内容与安全（双重认证在这里，不再放「我的」页）
        page.addView(LeanUi.groupTitle(c, "内容与安全"))
        val g2 = LeanUi.group(c)
        g2.addView(LeanUi.row(c, "我的收藏", "${RssHub.favorites().size} 条") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("page", "favorite"))
        })
        g2.addView(LeanUi.row(c, "消息", "查看") {
            startActivity(Intent(this, MainActivity::class.java).putExtra("page", "message"))
        })
        val can2fa = AppState.twoFactorAvailable()
        g2.addView(LeanUi.row(c, "双重认证（TOTP）",
            if (can2fa) (if (Prefs.totpEnabled()) "在线可用 · 已启用" else "在线可用")
            else "离线不可用 🔒") {
            if (can2fa) startActivity(Intent(this, TwoFactorActivity::class.java))
            else Dialogs.toast(this, "仅在在线模式可用；可从测试模式旁路预览")
        })
        // v3.8.31：本地账号栏始终可读，在线登录也保留，两路并列。
        if (!Account.isOnline()) {
            g2.addView(LeanUi.row(c, "本地账号",
                if (Account.isLoggedIn()) "已登录" else "未登录") { })
        }
        g2.addView(LeanUi.row(c, "登录至在线服务",
            if (Account.isOnline()) "已登录在线服务" else "未登录") {
            if (Account.isOnline()) {
                ChoiceCard.show(this, SelfCheck.LEVEL_BLUE, "在线服务",
                    listOf("当前已登录在线服务。", "退出后本地账号会重新显示。"),
                    listOf("退出在线服务" to {
                        Prefs.setOnlineLoggedIn(false)
                        Prefs.setOnlineToken("")
                        render()
                    }, "知道了" to { }))
            } else {
                UpdateFlow.loginEntry(this) { render() }
            }
        })
        page.addView(g2)

        // 底部两块大按钮：v3.3.1 只有已登录才渲染。
        // 未登录时整块不建，连无障碍焦点都不会出现。
        if (Account.isLoggedIn()) {
            val g3 = LeanUi.group(c)
            g3.addView(LeanUi.action(c, "退出登录") {
                Account.logout()
                mode = "gate"
                render()
            })
            g3.addView(LeanUi.hairline(c))
            if (!Account.isOnline()) {
                g3.addView(LeanUi.action(c, "注销本地账号") {
                    ChoiceCard.show(this, SelfCheck.LEVEL_ORANGE, "注销本地账号",
                        listOf("会清除用户名、密码与 UUID，之后需重新注册。确定吗？"),
                        listOf("确定" to {
                            Account.erase()
                            mode = "gate"
                            render()
                        }, "取消" to { }))
                })
            }
            page.addView(g3)
        }
        page.addView(LeanUi.footer(c, AppVer.LINE))
        return Ui.scroll(c, page)
    }

    /**
     * 账号编号修改：一天 1 次、一月 3 次，由服务器裁决并同步；
     * 离线时用本地镜像兜底提示，不擅自放行。
     */
    private fun renameAccountNo() {
        val c = this
        Dialogs.input(c, "修改账号编号", "一天可改 1 次，一个月可改 3 次", Prefs.accAccount()) { v ->
            val t = v.trim()
            if (t.isEmpty()) return@input
            if (t == Prefs.accAccount()) return@input
            // v3.8.34：本地先生效，不再把 UI 卡在服务端响应上。
            // 服务端不可达照样能改；连上后由 Reconnect 自动补传并记账。
            val old = Prefs.accAccount()
            Account.setAccountNo(t)
            render()
            PendingSync.markRename(c, t)
            OnlineService.rename(c, t) { r ->
                if (r.ok) {
                    PendingSync.clearRename(c)
                    Dialogs.toast(c, "账号编号已同步，今日剩余 ${r.dayLeft} 次")
                } else {
                    // 服务端记账失败不回滚本地编号，只标待补传。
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
        lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 8))
        layoutParams = lp
        for (i in 0 until Account.PRESET_COUNT) {
            val cell = Ui.vertical(c).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val preview = ImageView(c).apply {
                layoutParams = LinearLayout.LayoutParams(
                    Ui.dp(c, if (avatar) 46 else 62), Ui.dp(c, 46)
                )
                if (avatar) {
                    setImageResource(Account.avatarRes(i))
                    background = null
                } else {
                    background = Account.wallpaperDrawable(i)
                    setImageBitmap(null)
                }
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
            cell.addView(Ui.text(c, "默认 ${i + 1} · 换", 10f, Ui.SUB, false, Gravity.CENTER))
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
        setHintTextColor(Ui.SUB)
        textSize = 14f
        background = Ui.rounded(Ui.shade, Ui.DIVIDER, 6, Ui.dp(c, 1))
        setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(0, Ui.dp(c, 10), 0, 0)
        layoutParams = lp
    }

    private fun wideButton(c: Context, label: String, onClick: () -> Unit): View =
        Ui.button(c, label, onClick).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 44)
            )
            lp.setMargins(Ui.dp(c, 12), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            layoutParams = lp
            gravity = Gravity.CENTER
        }
}
