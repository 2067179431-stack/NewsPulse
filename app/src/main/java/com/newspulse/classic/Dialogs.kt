package com.newspulse.classic

import android.content.Context
import android.content.DialogInterface
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog

object Dialogs {

    /**
     * 不用系统 Toast 黑条。v3.2：改成页面内轻提示 —— 之前这里完全是空实现，
     * 导致「已保存 / TTS 已开启 / 已刷新」全部看不见，用户以为开关坏了。
     */
    fun toast(ctx: Context, msg: String) {
        val a = ctx as? android.app.Activity ?: return
        NoteBar.show(a, msg)
        // v3.8：以前只有视觉轻条，读屏用户完全收不到「成了没有」。
        A11y.announce(null, msg)
    }

    /**
     * v3.8.31 修真 bug：两颗按钮以前接反了 ——
     * 「自动优先在线服务」实际调纯本地，「仅使用本地账号」反而去探测在线，
     * 结果怎么点都只落在本地、检测形同虚设。
     * 现在两颗都先检测：本地账号 / 在线账号二选，没连上回落本地，
     * 连上走在线并补传待上传的本地账号。
     */
    fun login(ctx: Context, onDone: () -> Unit) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_login, null)
        val name = view.findViewById<EditText>(R.id.dlg_name)
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("登录与注册")
            .setView(view)
            .setNegativeButton("取消", null)
            .create()
        A11y.announce(null,
            "弹窗：登录与注册。第一项是账号输入框，下面两个按钮分别是使用本地账号登录、使用在线账号登录，都会先检测在线服务，最下面是取消。")

        view.findViewById<Button>(R.id.btn_offline).setOnClickListener {
            val account = name.text.toString().trim().ifBlank { Prefs.accName() }
            if (account.isEmpty()) {
                toast(ctx, "请输入账号")
                return@setOnClickListener
            }
            dialog.dismiss()
            val a = ctx as? android.app.Activity
            if (a == null) {
                UpdateFlow.localOnly(null, account)
                onDone()
            } else {
                UpdateFlow.account(a, account, false) { onDone() }
            }
        }
        view.findViewById<Button>(R.id.btn_online).setOnClickListener {
            val account = name.text.toString().trim().ifBlank { Prefs.onlineAccount() }
            if (account.isEmpty()) {
                toast(ctx, "请先在「账户信息 → 登录至在线服务」上传本地账号")
                return@setOnClickListener
            }
            dialog.dismiss()
            val a = ctx as? android.app.Activity
            if (a == null) {
                UpdateFlow.localOnly(null, account)
                onDone()
            } else {
                UpdateFlow.account(a, account, false) { onDone() }
            }
        }
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(false)
        dialog.show()
        dialog.window?.setWindowAnimations(android.R.style.Animation_Dialog)
    }

    /** 测试模式密码闸门：校验通过才回调，不自动关闭。 */
    fun password(ctx: Context, onOk: () -> Unit) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_password, null)
        val input = view.findViewById<EditText>(R.id.dlg_pwd)
        val dialog = AlertDialog.Builder(ctx)
            .setView(view)
            .setNegativeButton("取消", null)
            .setPositiveButton("进入", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (input.text.toString() == Prefs.password()) {
                    dialog.dismiss()
                    onOk()
                } else {
                    input.error = "密码不对"
                }
            }
        }
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(false)
        dialog.show()
        dialog.window?.setWindowAnimations(android.R.style.Animation_Dialog)
    }

    /** 通用单行输入：搜索 / 编辑签名 / 修改密码等。 */
    fun input(
        ctx: Context,
        label: String,
        hint: String,
        initial: String,
        onOk: (String) -> Unit
    ) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_input, null)
        view.findViewById<TextView>(R.id.dlg_label).text = label
        val edit = view.findViewById<EditText>(R.id.dlg_value)
        edit.hint = hint
        edit.setText(initial)
        val dialog = AlertDialog.Builder(ctx)
            .setView(view)
            .setCancelable(false)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> onOk(edit.text.toString()) }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setWindowAnimations(android.R.style.Animation_Dialog)
    }

    /** 测试模式：添加订阅源。 */
    fun addSource(ctx: Context, onOk: (String, String) -> Unit) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_add_source, null)
        val name = view.findViewById<EditText>(R.id.src_name)
        val url = view.findViewById<EditText>(R.id.src_url)
        val dialog = AlertDialog.Builder(ctx)
            .setView(view)
            .setCancelable(false)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                onOk(name.text.toString().trim(), url.text.toString().trim())
            }
            .create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setWindowAnimations(android.R.style.Animation_Dialog)
    }

    /** v3.5：确认弹窗也按模式分发，不再游离在标准系统框里。 */
    fun confirm(ctx: Context, title: String, msg: String, onOk: () -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        ChoiceCard.show(a, SelfCheck.LEVEL_ORANGE, title,
            listOf(msg), listOf("取消" to { }, "确定" to onOk))
    }

    /** v3.5：详情弹窗同样按模式分发。 */
    fun detail(ctx: Context, title: String, summary: String, onFav: () -> Unit) {
        val a = ctx as? android.app.Activity ?: return
        val body = if (summary.isBlank()) "该条目没有摘要。" else summary
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, title,
            listOf(body, "版权归原作者及来源站所有，本应用仅展示标题与摘要。"),
            listOf("关闭" to { }, "加入收藏" to onFav))
    }
}
