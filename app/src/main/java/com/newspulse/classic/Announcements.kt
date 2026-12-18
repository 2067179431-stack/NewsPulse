package com.newspulse.classic

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import org.json.JSONArray
import org.json.JSONObject

/**
 * 4.0 顶部滚动公告。
 *
 * 默认没有任何公告 → 状态行只显示三个状态项。
 * 后续接入服务器时，调用 [applyServerPayload] 或把 JSON 写入 [Prefs.setAnnouncements]；
 * 支持数组、单个对象、以及 { "announcements": [...] } / { "items": [...] } / { "data": [...] } 包装。
 * 字段：id、kind、text（也兼容 content / message / body / title）、active。
 *
 * 预留四类文案模板见 [TEMPLATES]，占位符可用 [fill] 替换。
 */
object Announcements {

    const val KIND_SERVICE_END = "service_end"
    const val KIND_MAINTENANCE = "maintenance"
    const val KIND_UPDATE = "update"
    const val KIND_DEPRECATED = "deprecated"

    data class Item(val id: String, val kind: String, val text: String)

    /** 预留文案：后续服务器下发时替换 xxxx 占位即可。 */
    val TEMPLATES: List<Item> = listOf(
        Item(
            "tmpl_service_end", KIND_SERVICE_END,
            "<拾闻APP> 的在线服务将于xxxx.xx.xx正式终止,届时在线服务功能将不再可用, 感谢您一直以来热情支持！"
        ),
        Item(
            "tmpl_maintenance", KIND_MAINTENANCE,
            "<拾闻APP>将于xxxx.xx.xx进行技术维护 在此期间，在线模式将暂不可用，预计恢复时间xx:xx时间有可能会延长或缩短，请您留意最新通知！"
        ),
        Item(
            "tmpl_update", KIND_UPDATE,
            "<更新公告>拾闻APP新版本已上线，本次更新了xx xx xx xx xx 更多内容详情公告"
        ),
        Item(
            "tmpl_deprecated", KIND_DEPRECATED,
            "当前您所在的版本是拾闻APP即将停止维护的版本，该版本将会在xxxx.xx.xx xx:xx 停止在线服务 请您留意更新版本"
        )
    )

    fun kindLabel(kind: String): String = when (kind) {
        KIND_SERVICE_END -> "服务终止"
        KIND_MAINTENANCE -> "技术维护"
        KIND_UPDATE -> "版本更新"
        KIND_DEPRECATED -> "停止维护"
        else -> "通知"
    }

    /** 把模板占位符替换成真实值，供服务器/配置下发后直接生成文案。 */
    fun fill(index: Int, appName: String = "拾闻APP", date: String = "xxxx.xx.xx",
             time: String = "xx:xx", features: String = "xx xx xx xx xx"): Item {
        val base = TEMPLATES.getOrNull(index) ?: TEMPLATES[0]
        val text = base.text
            .replace("<拾闻APP>", if (appName.startsWith("<")) appName else "<$appName>")
            .replace("xxxx.xx.xx", date)
            .replace("xx:xx", time)
            .replace("xx xx xx xx xx", features)
        return base.copy(text = text)
    }

    fun load(): List<Item> = parseStored(Prefs.announcements())

    fun save(list: List<Item>) {
        val a = JSONArray()
        list.forEach { item ->
            a.put(JSONObject().apply {
                put("id", item.id)
                put("kind", item.kind)
                put("text", item.text)
                put("active", true)
            })
        }
        Prefs.setAnnouncements(a.toString())
    }

    fun clear() = Prefs.setAnnouncements("")

    /** 解析本地已保存的公告 JSON。 */
    fun parseStored(raw: String): List<Item> = parseAny(raw)

    /** 服务器下发 JSON → 解析并保存；返回生效列表。 */
    fun applyServerPayload(raw: String): List<Item> {
        val list = parseAny(raw)
        if (list.isNotEmpty()) save(list) else clear()
        return list
    }

    private fun parseAny(raw: String): List<Item> {
        val s = raw.trim()
        if (s.isEmpty()) return emptyList()
        val arr: JSONArray? = try {
            JSONArray(s)
        } catch (_: Exception) {
            try {
                val o = JSONObject(s)
                val wrapped = o.optJSONArray("announcements")
                    ?: o.optJSONArray("items")
                    ?: o.optJSONArray("data")
                if (wrapped != null) wrapped
                else {
                    // 单个公告对象或纯文本
                    val t = firstText(o)
                    if (t.isNotBlank()) return listOf(
                        Item(o.optString("id", "server-1"), kindOr(o.optString("kind", "")), t)
                    )
                    if (!s.startsWith("{") && !s.startsWith("[")) {
                        return listOf(Item("server-1", KIND_UPDATE, s))
                    }
                    null
                }
            } catch (_: Exception) {
                if (!s.startsWith("{") && !s.startsWith("[")) {
                    return listOf(Item("server-1", KIND_UPDATE, s))
                }
                null
            }
        }
        if (arr == null) return emptyList()
        val out = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.has("active") && !o.optBoolean("active", true)) continue
            val t = firstText(o)
            if (t.isBlank()) continue
            out.add(Item(
                o.optString("id", "a-$i"),
                kindOr(o.optString("kind", "")),
                t
            ))
        }
        return out
    }

    private fun firstText(o: JSONObject): String {
        for (k in listOf("text", "content", "message", "body", "title")) {
            val v = o.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun kindOr(raw: String): String {
        val k = raw.trim().lowercase()
        return when {
            k == KIND_SERVICE_END || k.contains("end") || k.contains("终止") -> KIND_SERVICE_END
            k == KIND_MAINTENANCE || k.contains("maint") || k.contains("维护") -> KIND_MAINTENANCE
            k == KIND_DEPRECATED || k.contains("deprec") || k.contains("停止维护") -> KIND_DEPRECATED
            k == KIND_UPDATE || k.contains("update") || k.contains("更新") -> KIND_UPDATE
            else -> KIND_UPDATE
        }
    }

    private fun purple(): Int = if (Ui.night) 0xFFC084FC.toInt() else 0xFF7C3AED.toInt()

    fun primary(kind: String): Int = when (kind) {
        KIND_SERVICE_END -> Ui.DANGER
        KIND_MAINTENANCE -> Ui.WARN
        KIND_UPDATE -> Ui.BRAND_TEXT
        KIND_DEPRECATED -> purple()
        else -> Ui.BRAND_TEXT
    }

    fun secondary(kind: String): Int = when (kind) {
        KIND_SERVICE_END -> Ui.WARN
        KIND_MAINTENANCE -> Ui.BRAND_TEXT
        KIND_UPDATE -> Ui.OK
        KIND_DEPRECATED -> Ui.WARN
        else -> Ui.OK
    }

    /**
     * 彩色公告文字：标签/日期/时间/关键动作/感谢语分别上色。
     * 颜色都取语义色，深色浅色都有足够对比度。
     */
    fun colored(item: Item): CharSequence {
        val text = item.text
        val sb = SpannableStringBuilder(text)
        val base = Ui.TEXT
        sb.setSpan(ForegroundColorSpan(base), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val p = primary(item.kind)
        val s = secondary(item.kind)
        fun paint(re: Regex, color: Int, bold: Boolean = false) {
            re.findAll(text).forEach { m ->
                val st = m.range.first
                val en = m.range.last + 1
                if (st in 0 until en && en <= sb.length) {
                    sb.setSpan(ForegroundColorSpan(color), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        // 标签：<拾闻APP> / <更新公告> / 【...】
        paint(Regex("""<[^>]{1,16}>|【[^】]{1,20}】"""), p, true)
        // 日期与时间
        paint(Regex("""(?:xxxx|\d{4})\.(?:xx|\d{1,2})\.(?:xx|\d{1,2})"""), Ui.WARN, true)
        paint(Regex("""(?:xx|\d{1,2}):(?:xx|\d{2})"""), Ui.BRAND_TEXT, true)
        // 关键动作
        paint(Regex("""正式终止|不再可用|技术维护|暂不可用|恢复时间|即将停止维护|停止在线服务|停止维护|新版本已上线|更多内容"""), p, true)
        // 提醒与感谢语
        paint(Regex("""热情支持|请您留意|最新通知|详情公告|更新版本|有可能会延长或缩短"""), s, true)
        // 更新清单占位 xx xx xx
        paint(Regex("""(?:xx\s+){2,}xx"""), purple(), true)
        return sb
    }
}
