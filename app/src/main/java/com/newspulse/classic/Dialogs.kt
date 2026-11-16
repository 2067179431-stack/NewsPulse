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
     * 系统 Toast 在实机上会显示成底部黑色圆角条（带应用图标），例如
     * 「虚拟栏：200 · 抓到 0 篇，3 篇用快照补齐」。按需求全部禁用：
     * 状态变化用页面内容本身表达，关键校验用页面内文字反馈，不再弹任何黑色提示条。
     */
    fun toast(ctx: Context, msg: String) {
        // 故意不调用 Toast.makeText —— 不再显示系统提示
    }

    /** 登录或注册：离线可用，在线入口预留。 */
    fun login(ctx: Context, onDone: () -> Unit) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_login, null)
        val name = view.findViewById<EditText>(R.id.dlg_name)
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("登录或注册")
            .setView(view)
            .setNegativeButton("取消", null)
            .create()

        view.findViewById<Button>(R.id.btn_offline).setOnClickListener {
            val nick = name.text.toString().trim()
            if (nick.isEmpty()) {
                toast(ctx, "请输入昵称")
                return@setOnClickListener
            }
            Prefs.setNick(nick)
            dialog.dismiss()
            toast(ctx, "已使用离线登录（无服务器）")
            onDone()
        }
        view.findViewById<Button>(R.id.btn_online).setOnClickListener {
            toast(ctx, "在线登录已预留：待服务器接入后启用")
        }
        dialog.show()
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
        dialog.show()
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
        AlertDialog.Builder(ctx)
            .setView(view)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> onOk(edit.text.toString()) }
            .show()
    }

    /** 测试模式：添加订阅源。 */
    fun addSource(ctx: Context, onOk: (String, String) -> Unit) {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_add_source, null)
        val name = view.findViewById<EditText>(R.id.src_name)
        val url = view.findViewById<EditText>(R.id.src_url)
        AlertDialog.Builder(ctx)
            .setView(view)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                onOk(name.text.toString().trim(), url.text.toString().trim())
            }
            .show()
    }

    fun confirm(ctx: Context, title: String, msg: String, onOk: () -> Unit) {
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> onOk() }
            .show()
    }

    fun detail(ctx: Context, title: String, summary: String, onFav: () -> Unit) {
        val body = if (summary.isBlank()) "该条目没有摘要。" else summary
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage("$body\n\n版权归原作者及来源站所有，本应用仅展示标题与摘要。")
            .setNegativeButton("关闭", null)
            .setPositiveButton("加入收藏") { _, _ -> onFav() }
            .show()
    }
}
