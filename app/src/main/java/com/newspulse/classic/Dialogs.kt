package com.newspulse.classic

import android.content.Context
import android.widget.EditText
import android.widget.TextView

/**
 * 统一弹窗入口（4.0.5 起全部走底部卡片 Sheet，不再用系统 AlertDialog）。
 * 对外 API 保持原样，调用方不用改。
 */
object Dialogs {

    fun toast(ctx: Context, msg: String) {
        val a = ctx as? android.app.Activity ?: return
        NoteBar.show(a, msg)
        A11y.announce(null, msg)
    }

    /**
     * 登录弹窗：本地 / 在线二选一，都会先检测在线服务。
     */
    fun login(ctx: Context, onDone: () -> Unit) {
        val a = ctx as? android.app.Activity
        if (a == null) { onDone(); return }
        Sheet.show(
            a, "登录与注册",
            listOf("输入本地账号，先在本机登录；连上在线服务后会自动上传资料，不会丢。"),
            input = true, inputHint = "账号 / 用户名 / UUID",
            inputValue = Prefs.accName().ifBlank { Prefs.onlineAccount() },
            actions = listOf(
                "使用本地账号登录" to { text ->
                    val account = text.trim().ifBlank { Prefs.accName() }
                    if (account.isEmpty()) toast(ctx, "请输入账号")
                    else UpdateFlow.account(a, account, false) { onDone() }
                },
                "使用在线账号登录" to { text ->
                    val account = text.trim().ifBlank { Prefs.onlineAccount() }
                    if (account.isEmpty()) toast(ctx, "请先在账户页上传本地账号")
                    else UpdateFlow.account(a, account, false) { onDone() }
                },
                "取消" to { }
            )
        )
    }

    /** 测试模式密码闸门：校验通过才回调。 */
    fun password(ctx: Context, onOk: () -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        Sheet.show(
            a, "测试模式",
            listOf("输入测试模式密码后进入。默认密码可在设置里改。"),
            input = true, inputHint = "测试模式密码", mask = true,
            actions = listOf(
                "进入" to { text ->
                    if (text == Prefs.password()) onOk() else toast(ctx, "密码不对")
                },
                "取消" to { }
            )
        )
    }

    /** 通用单行输入。 */
    fun input(
        ctx: Context,
        label: String,
        hint: String,
        initial: String,
        onOk: (String) -> Unit
    ) {
        val a = ctx as? android.app.Activity ?: return
        Sheet.show(
            a, label, emptyList(), input = true, inputHint = hint, inputValue = initial,
            actions = listOf("确定" to { onOk(it) }, "取消" to { })
        )
    }

    /** 测试模式：添加订阅源（两行输入）。 */
    fun addSource(ctx: Context, onOk: (String, String) -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        val c = a
        var name = ""
        var url = ""
        Sheet.show(
            a, "添加订阅源",
            listOf("先填名称，再填 RSS 地址。两次确认都点「下一步」即可。"),
            input = true, inputHint = "名称，例如 我的科技源",
            actions = listOf(
                "下一步" to { text ->
                    name = text.trim()
                    if (name.isEmpty()) toast(ctx, "名称不能为空") else Sheet.show(
                        c, "添加订阅源",
                        listOf("给「$name」填 RSS / Atom 地址。"),
                        input = true, inputHint = "https://example.com/feed.xml",
                        actions = listOf(
                            "添加" to { t2 ->
                                url = t2.trim()
                                if (url.isEmpty()) toast(ctx, "地址不能为空") else onOk(name, url)
                            },
                            "取消" to { }
                        )
                    )
                },
                "取消" to { }
            )
        )
    }

    /** 确认弹窗。 */
    fun confirm(ctx: Context, title: String, msg: String, onOk: () -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        Sheet.show(
            a, title, listOf(msg),
            actions = listOf("确定" to { onOk() }, "取消" to { })
        )
    }

    /** 详情弹窗。 */
    fun detail(ctx: Context, title: String, summary: String, onFav: () -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        val body = if (summary.isBlank()) "该条目没有摘要。" else summary
        Sheet.show(
            a, title, listOf(body, "版权归原作者及来源站所有，本应用仅展示标题与摘要。"),
            actions = listOf("加入收藏" to { onFav() }, "关闭" to { })
        )
    }

    /** 兼容老调用：给一个带标题和正文、只有「知道了」的底部弹窗。 */
    fun note(ctx: Context, title: String, lines: List<String>) {
        val a = ctx as? android.app.Activity ?: return
        Sheet.show(a, title, lines, actions = listOf("知道了" to { }))
    }

    /** 老代码里直接拿控件用的地方保留：不再使用，但避免编译断链。 */
    @Suppress("unused")
    private fun unused(e: EditText, t: TextView) { }
}