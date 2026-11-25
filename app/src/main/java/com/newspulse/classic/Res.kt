package com.newspulse.classic

import org.json.JSONObject

/**
 * 资源包文案覆盖：strings.json 里写 { key: 新文案 }，页面用 Res.s(key, 默认) 取。
 * 只覆盖标注过的几处高频可见文案，不整篇换掉，避免朗读与排版错乱。
 * 没有资源包时原样返回 fallback，行为与旧版完全一致。
 */
object Res {

    private var cache: JSONObject? = null
    private var loaded = false

    fun reload() { cache = null; loaded = false }

    fun s(key: String, fallback: String): String {
        if (!loaded) {
            cache = try { JSONObject(Prefs.stringsOverride()) }
                    catch (_: Exception) { JSONObject() }
            loaded = true
        }
        val v = cache?.optString(key, "").orEmpty()
        return v.ifBlank { fallback }
    }
}
