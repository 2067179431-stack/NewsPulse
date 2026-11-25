package com.newspulse.classic

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

/**
 * v3.8.26 远端更新自测页：装上新 APK 后不用连 adb，点开就能把整条链路跑一遍。
 *
 * 入口：关于本应用 → 远端更新自检。
 * 播放页 / 长辈 / 视障 / 盲聋不挂这个测试入口；状态行仍按 v3.8.21 规则由 A11y.attach 决定。
 */
class RemoteUpdateActivity : AppCompatActivity() {

    private lateinit var log: TextView
    private lateinit var preview: FrameLayout
    private lateinit var baseEdit: EditText
    private lateinit var tokenEdit: EditText
    private lateinit var keyEdit: EditText
    private var onlineView: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        val c = this as Context

        val root = Ui.vertical(c).apply {
            setBackgroundColor(if (Ui.night) Color.parseColor("#121722") else Color.parseColor("#F6F7FB"))
        }
        root.addView(Ui.text(c, "远端更新自检", 18f, Ui.WHITE, true, Gravity.CENTER).apply {
            setBackgroundColor(Ui.topBarBg)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14), Ui.dp(c, 14))
        })

        val form = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 6))
        }
        baseEdit = edit(c, "服务器引导地址", RemoteUpdate.base(this@RemoteUpdateActivity))
        tokenEdit = edit(c, "管理后台 Token（预览草稿用）", Prefs.raw("remote_admin_token"))
        keyEdit = edit(c, "验签密钥（与服务端 NP_HMAC_KEY 一致）", Prefs.raw("remote_hmac_key"))
        form.addView(baseEdit); form.addView(tokenEdit); form.addView(keyEdit)
        root.addView(form)

        val buttons = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 8))
        }
        buttons.addView(btn(c, "① 跑完整链路（配置 → 页面包 → 校验 → 预览）") { runAll() })
        buttons.addView(btn(c, "② 预览管理后台草稿（不发布、不落盘）") { previewDraft() })
        buttons.addView(btn(c, "③ 退出草稿预览 / 恢复生效包") { exitDraft() })
        buttons.addView(btn(c, "④ 回滚到上一版") {
            append(if (RemoteUpdate.rollback(this)) "回滚成功：已切回上一版" else "回滚失败：没有备份版本")
        })
        buttons.addView(btn(c, "⑤ 清空本地包（重测首装）") {
            RemoteUpdate.clear(this); preview.removeAllViews(); append("本地包已清空")
        })
        buttons.addView(btn(c, "保存地址与密钥") { save() })
        buttons.addView(btn(c, "返回") { finish() })
        root.addView(buttons)

        log = Ui.text(c, "等待操作…", 12f, Ui.TEXT).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
        }
        val logScroll = ScrollView(c).apply {
            addView(log)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 150))
            setBackgroundColor(if (Ui.night) Color.parseColor("#1A2030") else Color.WHITE)
        }
        root.addView(logScroll)

        root.addView(Ui.text(c, "下方为渲染结果", 12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 4))
        })
        preview = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 300))
        }
        root.addView(preview)

        val scroll = ScrollView(c).apply { addView(root) }
        setContentView(scroll)
        A11y.attach(this)
        append("APK ${AppVer.DISPLAY} · 渲染器已编译进本包。先填引导地址，再跑完整链路。")
        append("服务端还没起时，③④⑤ 仍可本地测；①② 会给出明确失败原因，不会崩。")
    }

    private fun edit(c: Context, hint: String, init: String) = EditText(c).apply {
        this.hint = hint
        setText(init)
        textSize = 13f
        setSingleLine(true)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun btn(c: Context, label: String, act: () -> Unit) =
        Ui.text(c, label, 14f, Ui.WHITE, true, Gravity.CENTER_VERTICAL).apply {
            background = Ui.rounded(Ui.accentFill, 0, 10)
            setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
            minimumHeight = Ui.dp(c, 48)
            isClickable = true; isFocusable = true
            contentDescription = "$label。双击激活。"
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, Ui.dp(c, 6))
            layoutParams = lp
            setOnClickListener { act() }
        }

    private fun append(s: String) {
        val old = log.text.toString()
        log.text = old + System.lineSeparator() + s
    }

    private fun env() = PageRenderer.Env(
        dark = Ui.night,
        textScale = if (ModeUi.elder()) 1.25f else 1.0f,
        a11y = ModeUi.blind(),
        elder = ModeUi.elder()
    )

    private fun save() {
        val b = baseEdit.text.toString().trim()
        val t = tokenEdit.text.toString().trim()
        val k = keyEdit.text.toString().trim()
        if (b.isNotBlank()) Prefs.setServerUrl(b)
        Prefs.putRaw("remote_admin_token", t)
        Prefs.putRaw("remote_hmac_key", k)
        append("已保存：地址 ${if (b.isBlank()) "(空)" else b}；Token ${if (t.isBlank()) "(空)" else "已填"}；密钥 ${if (k.isBlank()) "(空)" else "已填"}")
    }

    private fun runAll() {
        save()
        log.text = "开始完整链路…"
        preview.removeAllViews()
        RemoteUpdate.run(this, RemoteUpdate.base(this), keyEdit.text.toString().trim(),
            onStep = { append(it) },
            onDone = { r ->
                append(if (r.ok) "结果：成功" else "结果：未完整走通（见上方原因）")
                val tree = r.pageTree
                if (tree != null) {
                    val v = PageRenderer.render(this, tree, env())
                    if (v != null) {
                        preview.addView(v)
                        append("已渲染生效页面「${r.pageTitle}」")
                    } else append("页面树渲染返回空（未知 type 或结构不符）")
                }
            })
    }

    private fun previewDraft() {
        save()
        RemoteUpdate.draft(this, RemoteUpdate.base(this),
            tokenEdit.text.toString().trim()) { j ->
            val tree = if (j == null) null else draftTree(j)
            if (tree == null) {
                append("草稿预览：拉取失败或草稿没有可渲染的页面树（检查地址 / Token / 服务端）")
            } else {
                onlineView = if (preview.childCount > 0) preview.getChildAt(0) else null
                preview.removeAllViews()
                val okEnter = AdminPreview.enter(this, preview, tree.toString(), env())
                append(if (okEnter) AdminPreview.note() else "草稿预览：渲染失败，正式包未受影响")
            }
        }
    }

    private fun exitDraft() {
        AdminPreview.exit(preview)
        append(AdminPreview.note())
    }

    /** /admin/preview 返回的是整份草稿，取 pages[0].tree 做预览。 */
    private fun draftTree(j: JSONObject): JSONObject? = try {
        val ps = j.optJSONArray("pages")
        if (ps == null || ps.length() == 0) null
        else ps.optJSONObject(0)?.optJSONObject("tree")
    } catch (e: Exception) { null }
}
