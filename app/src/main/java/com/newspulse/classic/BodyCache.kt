package com.newspulse.classic

import java.util.Collections

/**
 * 首页正文预取缓存（v22 修「首页抓不到正文」）。
 *
 * 旧流程：RSS 只给标题 + 摘要，正文要等用户点进详情页才现抓一次，
 * 站点拒绝 / 结构变化 / 超时就只剩一句摘要，看起来像「首页没正文」。
 *
 * 新流程：首页拿到列表后立刻在后台并发补抓前几条（限 4 条、不阻塞渲染），
 * 结果按链接缓存；详情页打开时先读缓存，命中就直接渲染完整段落，
 * 没命中再走原来的 FullText.fetch 补抓。抓不到仍保留摘要与「查看原文」，不编造内容。
 */
object BodyCache {

    private const val MAX = 60

    private val map = Collections.synchronizedMap(LinkedHashMap<String, FullText.Body>())
    private val flying = Collections.synchronizedSet(HashSet<String>())

    fun get(url: String): FullText.Body? = if (url.isBlank()) null else map[url]

    fun put(url: String, body: FullText.Body) {
        if (url.isBlank() || !body.ok) return
        synchronized(map) {
            if (map.size >= MAX) {
                val oldest = map.keys.firstOrNull()
                if (oldest != null) map.remove(oldest)
            }
            map[url] = body
        }
    }

    /** 后台预取；回调由 FullText.fetch 保证回到主线程，这里不再切线程。 */
    fun prefetch(entries: List<Entry>, limit: Int = 4) {
        val targets = entries
            .asSequence()
            .filter { it.link.startsWith("http") && it.paragraphs.size <= 1 && get(it.link) == null }
            .take(limit)
            .toList()
        targets.forEach { e ->
            if (!flying.add(e.link)) return@forEach
            FullText.fetch(e.link) { b ->
                flying.remove(e.link)
                if (b.ok) put(e.link, b)
            }
        }
    }

    fun clear() {
        synchronized(map) { map.clear() }
    }

    fun size(): Int = synchronized(map) { map.size }
}
