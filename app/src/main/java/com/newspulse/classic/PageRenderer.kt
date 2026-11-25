package com.newspulse.classic

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import org.json.JSONObject

/**
 * v0.1 草案：页面渲染器（SDUI 最轻量一档）。
 *
 * 服务端下发组件树，客户端拿 type 查注册表渲染成真原生 View；不套 WebView、
 * 不引第三方框架。老 APK 遇到不认识的 type 直接跳过，绝不抛异常白屏。
 *
 * 无障碍 / 深浅 / 字号是协议字段，不是渲染完再补 —— 本项目有标准/长辈/视障/盲聋
 * 四套布局，动态组件最容易在这三处掉队，必须写进协议。
 *
 * 播放页与全屏不在本渲染器管辖范围，仍归 APK。
 * v3.8.26：已合入主工程。
 */
object PageRenderer {

    data class Env(
        val dark: Boolean,
        val textScale: Float,        // 长辈版 1.25f，标准 1.0f
        val a11y: Boolean,           // 视障/盲聋：完整朗读、不靠颜色单独表意
        val elder: Boolean
    )

    /** type → 渲染器。新增组件 = 注册一行，不用发 APK；新原生能力才需要发 APK。
     *  Kotlin 1.9 不允许嵌套 typealias，这里直接写函数类型。 */
    private val registry = HashMap<String, (Context, JSONObject, Env) -> View?>()

    init {
        registerBuiltIns()
    }

    fun register(type: String, block: (Context, JSONObject, Env) -> View?) {
        registry[type] = block
    }

    private fun registerBuiltIns() {
        register("column") { c, n, e -> column(c, n, e) }
        register("row") { c, n, e -> row(c, n, e) }
        register("text") { c, n, e -> text(c, n, e) }
        register("card") { c, n, e -> card(c, n, e) }
        register("spacer") { c, n, _ ->
            Space(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(c, n.optInt("h", 8))) }
        }
        register("divider") { c, _, e ->
            View(c).apply {
                setBackgroundColor(if (e.dark) Color.parseColor("#333A48") else Color.parseColor("#DEE2EB"))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            }
        }
    }

    /** 渲染一棵树。未知 type 返回 null，父容器跳过它。 */
    fun render(c: Context, root: JSONObject, e: Env): View? = node(c, root, e, 0)

    private fun node(c: Context, j: JSONObject, e: Env, depth: Int): View? {
        if (depth > PackLoader.MAX_DEPTH) return null
        val type = j.optString("type", "")
        val block = registry[type] ?: return null       // 老客户端降级，不白屏
        return try { block(c, j, e) } catch (ex: Exception) { null }
    }

    private fun children(c: Context, j: JSONObject, e: Env, depth: Int, into: LinearLayout) {
        val arr = j.optJSONArray("children") ?: return
        for (i in 0 until arr.length()) {
            val ch = arr.optJSONObject(i) ?: continue
            val v = node(c, ch, e, depth + 1) ?: continue
            into.addView(v)
            val lp = v.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                val w = ch.optInt("w", 0)
                if (w > 0) lp.width = dp(c, w)
                v.layoutParams = lp
            }
        }
        // 长列表合入时改走 RecyclerView 复用；草案先用 LinearLayout 保证可读性。
        // 闸门 MAX_NODES=200 已限制单页规模，不会一次性建出巨型 View 树。
    }

    private fun column(c: Context, j: JSONObject, e: Env) =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val p = j.optInt("pad", 12)
            setPadding(dp(c, p), dp(c, p), dp(c, p), dp(c, p))
            if (j.has("bg")) setBackgroundColor(parseColor(j.optString("bg"), e))
            children(c, j, e, 0, this)
        }

    private fun row(c: Context, j: JSONObject, e: Env) =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            children(c, j, e, 0, this)
        }

    private fun card(c: Context, j: JSONObject, e: Env): View {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10))
            setBackgroundColor(if (e.dark) Color.parseColor("#232A38") else Color.WHITE)
        }
        val title = j.optString("title", "")
        val badge = j.optString("badge", "")
        if (badge.isNotEmpty()) {
            val line = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            line.addView(label(c, title, e, 15f, true))
            val b = label(c, badge, e, 11f, true)
            b.setTextColor(Color.parseColor("#FF9800"))
            if (j.optBoolean("blink", false)) {
                val a = ObjectAnimator.ofFloat(b, "alpha", 1f, 0.15f)
                a.duration = j.optLong("blink_ms", 900L)
                a.repeatCount = ValueAnimator.INFINITE
                a.repeatMode = ValueAnimator.REVERSE
                a.start()
            }
            line.addView(b)
            box.addView(line)
        } else {
            label(c, title, e, 15f, true).let { box.addView(it) }
        }
        children(c, j, e, 0, box)
        return box
    }

    private fun text(c: Context, j: JSONObject, e: Env) =
        label(c, j.optString("text", ""), e, j.optDouble("size", 14.0).toFloat(), false)

    private fun label(c: Context, s: String, e: Env, sp: Float, bold: Boolean): TextView =
        TextView(c).apply {
            text = s
            textSize = sp * e.textScale
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (e.dark) Color.parseColor("#F2F4F8") else Color.parseColor("#1B2230"))
            // 协议里的 a11y 字段：视障/盲聋给完整朗读句，不只靠颜色表意
            val cd = if (e.a11y) s.ifEmpty { "空文本" } else null
            contentDescription = cd
            // 纯装饰块不抢无障碍焦点
            if (cd == null) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun parseColor(s: String, e: Env): Int = try {
        Color.parseColor(s)
    } catch (ex: Exception) {
        if (e.dark) Color.parseColor("#1A2030") else Color.parseColor("#F6F7FB")
    }

    private fun dp(c: Context, v: Int): Int =
        (v * c.resources.displayMetrics.density + 0.5f).toInt()
}
