package com.newspulse.classic

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.Xml
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 统一内容模型与数据源（v4.0 多源聚合版）。
 *
 * 4.0 改动：
 *  - 新闻源从「国内 1 个 + 国际 1 个」扩到 27 个公开 RSS/Atom：中新网 9 频道、
 *    人民网 12 频道、CGTN 3 频道、IT之家 / 爱范儿 / 少数派；
 *  - 全部并发抓取、按时间排序、按标题/链接去重，成功结果写入本地缓存离线可看；
 *  - 每条自动归类到 17 个分类之一，并按关键词 + 突发源标记「突发」；
 *    「最新」= 全部按时间倒序（排除已归入突发的），「突发」= 只保留突发；
 *  - 失败绝不编造新闻：无缓存才回退内置演示并明确标注。
 *
 * 合规边界：只请求公开 RSS/Atom 或公开网页，带可识别 UA；不绕过登录/付费墙/访问控制。
 */
data class Entry(
    val id: String,
    val title: String,
    val summary: String = "",
    val source: String = "",
    val date: String = "",
    val link: String = "",
    val imageUrl: String = "",
    val paragraphs: List<String> = emptyList(),
    val timestamp: Long = 0L,
    val category: String = "综合",
    val region: String = "domestic",
    val breaking: Boolean = false
) {
    fun put(b: Bundle, prefix: String = "") {
        b.putString(prefix + "id", id)
        b.putString(prefix + "title", title)
        b.putString(prefix + "summary", summary)
        b.putString(prefix + "source", source)
        b.putString(prefix + "date", date)
        b.putString(prefix + "link", link)
        b.putString(prefix + "imageUrl", imageUrl)
        b.putString(prefix + "paragraphs", paragraphs.joinToString("\u0001"))
        b.putLong(prefix + "timestamp", timestamp)
        b.putString(prefix + "category", category)
        b.putString(prefix + "region", region)
        b.putBoolean(prefix + "breaking", breaking)
    }

    companion object {
        fun get(b: Bundle?, prefix: String = ""): Entry? {
            b ?: return null
            val title = b.getString(prefix + "title") ?: return null
            val ps = b.getString(prefix + "paragraphs").orEmpty()
            return Entry(
                id = b.getString(prefix + "id").orEmpty(),
                title = title,
                summary = b.getString(prefix + "summary").orEmpty(),
                source = b.getString(prefix + "source").orEmpty(),
                date = b.getString(prefix + "date").orEmpty(),
                link = b.getString(prefix + "link").orEmpty(),
                imageUrl = b.getString(prefix + "imageUrl").orEmpty(),
                paragraphs = if (ps.isEmpty()) emptyList() else ps.split("\u0001"),
                timestamp = b.getLong(prefix + "timestamp", 0L),
                category = b.getString(prefix + "category") ?: "综合",
                region = b.getString(prefix + "region") ?: "domestic",
                breaking = b.getBoolean(prefix + "breaking", false)
            )
        }

        fun putInto(intent: Intent, e: Entry) {
            val b = Bundle()
            e.put(b)
            intent.putExtras(b)
        }
    }
}

object NewsSources {

    const val DOMESTIC_URL = "https://www.chinanews.com.cn/rss/scroll-news.xml"
    const val WORLD_URL = "https://www.cgtn.com/subscribe/rss/section/world.xml"
    const val UA = "NewsPulseClassic/4.0 (Android RSS reader; public feeds only)"

    /** 4.0 的 17 个分类（顺序即筛选条顺序）。 */
    val CATEGORIES = listOf(
        "时政", "经济", "社会", "科技", "体育", "文化", "健康", "教育",
        "军事", "法治", "交通", "气象", "能源", "汽车", "房产", "娱乐", "国际"
    )

    data class Feed(
        val id: String, val name: String, val url: String,
        val category: String, val region: String
    )

    private const val CN = "https://www.chinanews.com.cn/rss/"
    private const val PP = "http://www.people.com.cn/rss/"

    /** 27 个公开新闻源。人民网部分频道更新较慢，按时间排序后自然沉底，不会占首页。 */
    val FEEDS: List<Feed> = listOf(
        Feed("cn_scroll", "中新网·即时", CN + "scroll-news.xml", "综合", "domestic"),
        Feed("cn_china", "中新网·国内", CN + "china.xml", "综合", "domestic"),
        Feed("cn_finance", "中新网·财经", CN + "finance.xml", "经济", "domestic"),
        Feed("cn_society", "中新网·社会", CN + "society.xml", "社会", "domestic"),
        Feed("cn_sports", "中新网·体育", CN + "sports.xml", "体育", "domestic"),
        Feed("cn_culture", "中新网·文化", CN + "culture.xml", "文化", "domestic"),
        Feed("cn_health", "中新网·健康", CN + "health.xml", "健康", "domestic"),
        Feed("cn_edu", "中新网·教育", CN + "edu.xml", "教育", "domestic"),
        Feed("cn_world", "中新网·国际", CN + "world.xml", "国际", "world"),
        Feed("pp_politics", "人民网·时政", PP + "politics.xml", "时政", "domestic"),
        Feed("pp_world", "人民网·国际", PP + "world.xml", "国际", "world"),
        Feed("pp_finance", "人民网·财经", PP + "finance.xml", "经济", "domestic"),
        Feed("pp_society", "人民网·社会", PP + "society.xml", "社会", "domestic"),
        Feed("pp_edu", "人民网·教育", PP + "edu.xml", "教育", "domestic"),
        Feed("pp_sports", "人民网·体育", PP + "sports.xml", "体育", "domestic"),
        Feed("pp_military", "人民网·军事", PP + "military.xml", "军事", "domestic"),
        Feed("pp_health", "人民网·健康", PP + "health.xml", "健康", "domestic"),
        Feed("pp_culture", "人民网·文化", PP + "culture.xml", "文化", "domestic"),
        Feed("pp_auto", "人民网·汽车", PP + "auto.xml", "汽车", "domestic"),
        Feed("pp_house", "人民网·房产", PP + "house.xml", "房产", "domestic"),
        Feed("pp_it", "人民网·IT", PP + "it.xml", "科技", "domestic"),
        Feed("cgtn_world", "CGTN·World", "https://www.cgtn.com/subscribe/rss/section/world.xml", "国际", "world"),
        Feed("cgtn_china", "CGTN·China", "https://www.cgtn.com/subscribe/rss/section/china.xml", "国际", "world"),
        Feed("cgtn_biz", "CGTN·Business", "https://www.cgtn.com/subscribe/rss/section/business.xml", "经济", "world"),
        Feed("ithome", "IT之家", "https://www.ithome.com/rss/", "科技", "domestic"),
        Feed("ifanr", "爱范儿", "https://www.ifanr.com/feed", "科技", "domestic"),
        Feed("sspai", "少数派", "https://sspai.com/feed", "科技", "domestic")
    )

    /** 突发强信号：只在确实属于突发/灾害/公共安全事件时归入「突发」。 */
    private val BREAK_STRONG = listOf(
        "突发", "快讯", "紧急", "地震", "震级", "爆炸", "坍塌", "溃坝",
        "遇难", "死亡", "伤亡", "失联", "救援", "山火", "洪水", "泥石流", "滑坡",
        "坠毁", "袭击", "枪击", "踩踏", "撤离", "疏散", "应急响应", "停运", "熔断"
    )
    /** 需要与事件强度词同时出现才判突发的弱信号，避免普通天气预报/行情稿被误归突发。 */
    private val BREAK_WEAK = listOf(
        "事故", "台风", "暴雨", "暴雪", "寒潮", "大风", "冰雹", "预警", "起火", "火灾",
        "失火", "车祸", "追尾", "坠楼", "中毒", "疫情", "暴跌", "暴涨", "关闭", "中断"
    )
    private val BREAK_INTENSITY = listOf(
        "突发", "紧急", "快讯", "红色预警", "橙色预警", "已致", "至少", "多人",
        "伤亡", "遇难", "死亡", "失联", "撤离", "转移", "停运", "封闭", "中断", "暂停"
    )
    val BREAK_SUBS = listOf("自然灾害", "事故灾难", "公共卫生", "社会安全", "交通出行", "气象预警", "市场异动", "其他")

    private val CAT_WORDS: List<Pair<String, List<String>>> = listOf(
        "时政" to listOf("习近平", "李强", "赵乐际", "王沪宁", "国务院", "全国人大", "政协", "外交部", "国台办", "中央", "省委", "市委", "政策", "会议", "总书记", "白宫", "总统", "首相"),
        "经济" to listOf("经济", "金融", "股市", "A股", "基金", "银行", "汇率", "人民币", "消费", "投资", "贸易", "关税", "财报", "营收", "GDP", "CPI", "债", "楼市", "价格", "市场"),
        "科技" to listOf("AI", "人工智能", "大模型", "芯片", "手机", "电脑", "机器人", "航天", "卫星", "火箭", "5G", "6G", "量子", "算力", "互联网", "软件", "苹果", "华为", "小米", "特斯拉", "发布会", "开源", "算法"),
        "体育" to listOf("足球", "篮球", "NBA", "CBA", "世界杯", "奥运", "亚运", "冠军", "联赛", "比赛", "球员", "马拉松", "乒乓球", "羽毛球", "网球", "滑雪", "冰雪"),
        "文化" to listOf("文化", "文旅", "博物馆", "非遗", "文物", "电影", "电视剧", "演出", "展览", "读书", "文学", "诗歌", "艺术", "戏曲", "故宫", "考古"),
        "健康" to listOf("健康", "医院", "医生", "疾病", "医保", "药品", "疫苗", "流感", "病毒", "养生", "睡眠", "心理", "癌", "血压", "血糖", "减肥", "体检"),
        "教育" to listOf("教育", "学校", "学生", "高考", "考研", "大学", "教师", "校园", "幼儿园", "课程", "留学", "招生", "考试"),
        "军事" to listOf("军事", "军队", "国防", "导弹", "战机", "航母", "军舰", "演习", "部队", "士兵", "武器", "空军", "海军", "陆军", "军演"),
        "法治" to listOf("法院", "检察院", "判决", "警方", "公安", "犯罪", "违法", "诈骗", "起诉", "判刑", "执法", "立法", "条例", "司法", "通缉"),
        "交通" to listOf("交通", "铁路", "高铁", "地铁", "航班", "机场", "公路", "高速", "列车", "车站", "出行", "春运", "物流", "港口", "航线"),
        "气象" to listOf("天气", "气温", "降雨", "降雪", "气象", "冷空气", "高温", "降温", "台风", "霾", "雨雪", "冰冻"),
        "能源" to listOf("能源", "电力", "煤炭", "石油", "天然气", "核电", "风电", "光伏", "储能", "电网", "新能源", "充电桩", "锂电"),
        "汽车" to listOf("汽车", "车企", "新能源车", "电动车", "车型", "SUV", "轿车", "比亚迪", "蔚来", "理想", "小鹏", "丰田", "大众", "销量"),
        "房产" to listOf("房产", "房地产", "房价", "楼盘", "住房", "租房", "公积金", "开发商", "土地", "二手房", "物业"),
        "娱乐" to listOf("明星", "演员", "歌手", "综艺", "票房", "演唱会", "导演", "娱乐", "粉丝", "红毯", "剧集", "网剧"),
        "社会" to listOf("社区", "居民", "网友", "市民", "老人", "孩子", "救助", "志愿", "公益", "村", "镇", "暖心", "走失")
    )

    private val main = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile private var memory: List<Entry> = emptyList()
    @Volatile private var memoryAt: Long = 0L
    @Volatile private var loading = false
    private val waiters = ArrayList<(List<Entry>, String) -> Unit>()

    // ---------- 分类 / 突发判定 ----------

    fun classify(title: String, fallback: String): String {
        val fb = mapCategory(fallback)
        val t = title.lowercase()
        for ((cat, words) in CAT_WORDS) {
            if (words.any { t.contains(it.lowercase()) }) {
                // 源本身给了明确分类（非综合）时，以源分类优先，避免关键词把体育赛事误判成时政
                return if (fb != "综合") fb else cat
            }
        }
        return fb
    }

    private fun mapCategory(c: String): String = when (c) {
        "财经" -> "经济"
        "国内" -> "综合"
        "" -> "综合"
        else -> c
    }

    fun detectBreaking(title: String, summary: String = ""): Boolean {
        if (title.contains("演练") || title.contains("演习")) return false
        val text = title + " " + summary.take(80)
        if (BREAK_STRONG.any { text.contains(it) }) return true
        return BREAK_WEAK.any { text.contains(it) } && BREAK_INTENSITY.any { text.contains(it) }
    }

    /** 突发内部细分：自然灾害 / 事故灾难 / 公共卫生 / 社会安全 / 交通出行 / 气象预警 / 市场异动 / 其他。 */
    fun breakingSub(e: Entry): String {
        val t = e.title + " " + e.summary.take(80)
        return when {
            listOf("地震", "震级", "洪水", "洪涝", "山火", "泥石流", "滑坡", "溃坝", "海啸", "台风").any { t.contains(it) } -> "自然灾害"
            listOf("爆炸", "坍塌", "起火", "火灾", "失火", "坠毁", "坠楼", "中毒", "车祸", "追尾", "事故", "泄漏").any { t.contains(it) } -> "事故灾难"
            listOf("疫情", "病毒", "流感", "疫苗", "食物中毒", "公共卫生").any { t.contains(it) } -> "公共卫生"
            listOf("袭击", "枪击", "踩踏", "劫持", "暴力", "治安", "犯罪").any { t.contains(it) } -> "社会安全"
            listOf("停运", "列车", "高铁", "航班", "机场", "地铁", "公交", "高速", "交通", "航线").any { t.contains(it) } -> "交通出行"
            listOf("预警", "应急响应", "暴雨", "暴雪", "寒潮", "大风", "冰雹", "高温", "降温").any { t.contains(it) } -> "气象预警"
            listOf("熔断", "暴跌", "暴涨", "股市", "汇市", "债市", "停牌").any { t.contains(it) } -> "市场异动"
            else -> "其他"
        }
    }

    /** 最新内部细分：沿用 17 个新闻分类；综合类归「其他」。 */
    fun latestSub(e: Entry): String =
        if (e.category.isBlank() || e.category == "综合") "其他" else e.category

    fun subOf(e: Entry, filterId: String): String =
        if (filterId == "breaking") breakingSub(e) else latestSub(e)

    fun subCategories(filterId: String): List<String> =
        listOf("全部") + if (filterId == "breaking") BREAK_SUBS else (CATEGORIES + "其他")

    fun bySub(list: List<Entry>, filterId: String, sub: String): List<Entry> =
        if (sub == "全部" || sub.isBlank()) list else list.filter { subOf(it, filterId) == sub }

    /**
     * 4.0.17 今日热榜：把同一件事的多家来源合并计热度。
     * 规则：同一规范化标题被几家不同来源报道，来源数越多排越前；数量相同按发布时间排。
     * 只统计真实抓取条目，演示与占位一律不进榜。
     */
    fun hot(limit: Int = 20): List<Entry> {
        val real = cached().filter { it.source != "拾闻演示源" && it.source != "拾闻" }
        val groups = LinkedHashMap<String, MutableList<Entry>>()
        real.forEach { e ->
            val key = e.title.replace(Regex("[^\u4e00-\u9fa5a-zA-Z0-9]"), "").take(14)
            if (key.length >= 4) groups.getOrPut(key) { ArrayList() }.add(e)
        }
        return groups.values.map { g ->
            val best = g.maxByOrNull { it.timestamp }!!
            val sources = g.map { it.source }.toSet()
            Triple(best, sources.size, g.size)
        }.sortedWith(compareByDescending<Triple<Entry, Int, Int>> { it.second }
            .thenByDescending { it.first.timestamp }
            .thenByDescending { it.third })
            .take(limit)
            .mapIndexed { i, t ->
                val e = t.first
                val n = t.second
                val prefix = if (n > 1) "$n 家媒体报道" else "热门"
                val newSummary = if (e.summary.isBlank()) prefix else prefix + " · " + e.summary
                e.copy(summary = newSummary, title = "${i + 1}. " + e.title)
            }
    }

    /** 首页「最新」每次从不同分类轮流取，避免前 8 条全挤在同一类。 */
    fun diverseLatest(list: List<Entry>, limit: Int = 8): List<Entry> {
        val buckets = LinkedHashMap<String, ArrayDeque<Entry>>()
        list.filter { !it.breaking }.forEach { e ->
            val k = latestSub(e)
            buckets.getOrPut(k) { ArrayDeque() }.addLast(e)
        }
        val out = ArrayList<Entry>()
        while (out.size < limit) {
            var added = false
            for (q in buckets.values) {
                if (q.isNotEmpty() && out.size < limit) {
                    out.add(q.removeFirst()); added = true
                }
            }
            if (!added) break
        }
        return out
    }

    // ---------- 聚合抓取 ----------

    fun cached(): List<Entry> {
        if (memory.isNotEmpty()) return memory
        val c = readCache()
        if (c.isNotEmpty()) memory = c
        return memory
    }

    /**
     * 并发抓取所有公开源并合并。
     * @param force false 时若 2 分钟内有结果直接复用；网络失败回退内存/本地缓存。
     */
    fun all(force: Boolean = false, onDone: (List<Entry>, String) -> Unit) {
        val now = System.currentTimeMillis()
        if (!force && memory.isNotEmpty() && now - memoryAt in 0..120_000L) {
            onDone(memory, "最近抓取 · ${memory.size} 条")
            return
        }
        synchronized(waiters) {
            waiters.add(onDone)
            if (loading) return
            loading = true
        }
        val merged = java.util.Collections.synchronizedList(ArrayList<Entry>())
        val okFeeds = AtomicInteger(0)
        val remaining = AtomicInteger(FEEDS.size)
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)

        fun finish(note: String) {
            if (!finished.compareAndSet(false, true)) return
            loading = false
            val list = mergeSorted(merged)
            val noteFinal: String
            if (list.isNotEmpty()) {
                memory = list
                memoryAt = System.currentTimeMillis()
                writeCache(list)
                BodyCache.prefetch(list, 6)
                noteFinal = if (note.isBlank()) "已聚合 ${okFeeds.get()}/${FEEDS.size} 源 · ${list.size} 条" else note
            } else {
                val old = memory.ifEmpty { readCache() }
                if (old.isNotEmpty()) {
                    memory = old
                    noteFinal = (if (note.isBlank()) "网络不可达" else note) + " · 显示上次缓存 ${old.size} 条"
                } else {
                    noteFinal = (if (note.isBlank()) "网络不可达" else note) + " · 暂无缓存"
                }
            }
            DebugLog.i("SRC", "聚合完成 okFeeds=" + okFeeds.get() + "/" + FEEDS.size +
                " 条数=" + list.size + " note=" + noteFinal)
            val finalList = list.ifEmpty { memory.ifEmpty { readCache() } }
            main.post {
                val copy: List<(List<Entry>, String) -> Unit>
                synchronized(waiters) { copy = ArrayList(waiters); waiters.clear() }
                copy.forEach { try { it(finalList, noteFinal) } catch (_: Exception) { } }
            }
        }

        FEEDS.forEach { feed ->
            val req = Request.Builder().url(feed.url)
                .header("User-Agent", UA)
                .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
                .build()
            client.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (remaining.decrementAndGet() == 0) finish("")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        try {
                            if (r.isSuccessful) {
                                val xml = r.body?.string().orEmpty().take(1_500_000)
                                val parsed = parseRss(xml, feed.name, feed.category, feed.region)
                                if (parsed.isNotEmpty()) {
                                    okFeeds.incrementAndGet()
                                    merged.addAll(parsed)
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            if (remaining.decrementAndGet() == 0) finish("")
                        }
                    }
                }
            })
        }
        // 双保险：即使某些回调迟迟不来，20 秒后也把已拿到的结果交出去
        main.postDelayed({
            if (remaining.get() > 0 && merged.isNotEmpty()) finish("部分源超时 · 已返回 ${merged.size} 条")
            else if (remaining.get() > 0 && merged.isEmpty() && !finished.get()) finish("全部源超时")
        }, 20_000L)
    }

    private fun mergeSorted(raw: List<Entry>): List<Entry> {
        val list = synchronized(raw) { ArrayList(raw) }
        val seenTitle = HashSet<String>()
        val seenLink = HashSet<String>()
        val out = ArrayList<Entry>()
        list.sortedWith(compareByDescending<Entry> { it.timestamp }.thenByDescending { it.date })
            .forEach { e ->
                val tkey = e.title.replace(Regex("[\\s\\p{Punct}，。！？、：；“”‘’（）《》【】]"), "").take(28)
                if (tkey.length >= 4 && seenTitle.add(tkey)) {
                    if (e.link.isBlank() || seenLink.add(e.link)) out.add(e)
                }
            }
        return out.take(500)
    }

    fun latest(force: Boolean = false, onDone: (List<Entry>, String) -> Unit) =
        all(force) { l, s -> onDone(l.filter { !it.breaking }, s) }

    fun breaking(force: Boolean = false, onDone: (List<Entry>, String) -> Unit) =
        all(force) { l, s -> onDone(l.filter { it.breaking }, s) }

    fun domestic(onDone: (List<Entry>, String) -> Unit) =
        all(false) { l, s ->
            val f = l.filter { it.region == "domestic" && it.source != "拾闻演示源" && it.source != "拾闻" }
            // 4.0.16：不再塞预载演示新闻；离线/无服务器时只保留上次真实缓存，没有就明确为空
            onDone(f, if (f.isEmpty()) "当前无法连接在线服务，且没有本地缓存" else s)
        }

    fun world(onDone: (List<Entry>, String) -> Unit) =
        all(false) { l, s ->
            val f = l.filter { it.region == "world" && it.source != "拾闻演示源" && it.source != "拾闻" }
            // 4.0.16：同上，不预载演示内容
            onDone(f, if (f.isEmpty()) "当前无法连接在线服务，且没有本地缓存" else s)
        }

    fun byCategory(list: List<Entry>, cat: String): List<Entry> =
        if (cat == "全部" || cat.isBlank()) list else list.filter { it.category == cat }

    fun search(list: List<Entry>, q: String): List<Entry> {
        val k = q.trim().lowercase()
        if (k.isBlank()) return emptyList()
        return list.filter {
            it.title.lowercase().contains(k) || it.summary.lowercase().contains(k) || it.source.lowercase().contains(k)
        }
    }

    /** 虚拟栏（v17）：富士开发平台 + 静听年华（内网/DDNS 选路），两源合并、每条标来源。 */
    fun virtual(context: Context, onDone: (List<Entry>, String) -> Unit) {
        HubSources.refresh(context) { hubs, note ->
            val list = hubs.map { a ->
                Entry(
                    id = "hub:${a.link}",
                    title = a.title,
                    summary = a.summary(),
                    source = a.sourceName,
                    date = a.date,
                    link = a.link,
                    imageUrl = a.imageUrl,
                    paragraphs = a.paragraphs,
                    category = "虚拟",
                    region = "virtual"
                )
            }
            if (list.isEmpty()) {
                onDone(listOf(Entry(
                    id = "hub:empty",
                    title = "虚拟栏暂时没有内容",
                    summary = note,
                    source = "拾闻",
                    date = "",
                    paragraphs = listOf(note, "连上内网或配置 DDNS 端口映射后再下拉刷新。"),
                    region = "virtual"
                )), note)
            } else {
                BodyCache.prefetch(list)
                onDone(list, note)
            }
        }
    }

    /** 宽容解析 RSS 2.0 / Atom：标题、链接、时间、摘要、可选配图、分类与突发标记。 */
    @JvmOverloads
    fun parseRss(xml: String, source: String, feedCategory: String = "综合", region: String = "domestic"): List<Entry> {
        val out = mutableListOf<Entry>()
        try {
            val p = Xml.newPullParser()
            p.setInput(StringReader(xml))
            var event = p.eventType
            var inItem = false
            var title = ""
            var link = ""
            var date = ""
            var desc = ""
            var image = ""
            var tag = ""
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    tag = p.name ?: ""
                    when {
                        tag.equals("item", true) || tag.equals("entry", true) -> {
                            inItem = true
                            title = ""; link = ""; date = ""; desc = ""; image = ""
                        }
                        inItem && (tag.equals("media:content", true) ||
                            tag.equals("media:thumbnail", true) ||
                            tag.equals("enclosure", true) ||
                            tag.equals("image", true)) -> {
                            val u = p.getAttributeValue(null, "url").orEmpty()
                                .ifBlank { p.getAttributeValue(null, "src").orEmpty() }
                            if (image.isBlank() && u.isNotBlank()) image = absUrl(u, link)
                        }
                        inItem && tag.equals("link", true) -> {
                            val href = p.getAttributeValue(null, "href").orEmpty()
                            if (href.isNotBlank()) link = href
                        }
                    }
                } else if (event == XmlPullParser.TEXT && inItem) {
                    val t = p.text.orEmpty()
                    when {
                        tag.equals("title", true) -> title += t
                        tag.equals("link", true) && link.isBlank() -> link += t
                        tag.equals("pubDate", true) || tag.equals("published", true) ||
                            tag.equals("updated", true) -> date += t
                        tag.equals("description", true) || tag.equals("summary", true) ||
                            tag.equals("content", true) ||
                            tag.equals("content:encoded", true) -> desc += t
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    val end = p.name ?: ""
                    if (end.equals("item", true) || end.equals("entry", true)) {
                        if (title.isNotBlank()) {
                            val finalImage = image.ifBlank { firstImage(desc, link) }
                            val cleanDesc = plain(desc).trim()
                            val inline = if (desc.contains("<p", true) || desc.contains("<br", true)) {
                                FullText.parse(desc, link).paragraphs
                            } else emptyList()
                            val paragraphs = when {
                                inline.size >= 2 -> inline
                                cleanDesc.isBlank() -> emptyList()
                                else -> listOf(cleanDesc)
                            }
                            val cleanTitle = plain(title).trim()
                            val ts = parseTimestamp(date.trim())
                            out.add(
                                Entry(
                                    id = link.ifBlank { "$source:$cleanTitle" },
                                    title = cleanTitle,
                                    summary = cleanDesc.take(300),
                                    source = source,
                                    date = formatDate(date.trim(), ts),
                                    link = link.trim(),
                                    imageUrl = finalImage,
                                    paragraphs = paragraphs,
                                    timestamp = ts,
                                    category = classify(cleanTitle, feedCategory),
                                    region = region,
                                    breaking = detectBreaking(cleanTitle, cleanDesc)
                                )
                            )
                        }
                        inItem = false
                    }
                    tag = ""
                }
                event = p.next()
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return out.distinctBy { it.id }
    }

    fun absUrl(raw: String, base: String = ""): String = FullText.absUrl(raw, base)

    /** 从 HTML 描述里抽第一张可用图片地址。 */
    fun firstImage(html: String, base: String = ""): String {
        val re = Regex("""<img[^>]+?(?:data-original|data-src|src)\s*=\s*["']([^"']+)["']""",
            RegexOption.IGNORE_CASE)
        for (m in re.findAll(html)) {
            val u = absUrl(m.groupValues[1], base)
            if (u.isNotBlank()) return u
        }
        val direct = Regex("""https?://[^\s"'<>]+\.(?:jpg|jpeg|png|webp)""",
            RegexOption.IGNORE_CASE).find(html)?.value
        return direct?.let { absUrl(it, base) }.orEmpty()
    }

    private fun parseTimestamp(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (pat in patterns) {
            try {
                val d = SimpleDateFormat(pat, Locale.US).parse(raw)
                if (d != null) return d.time
            } catch (_: Exception) { }
        }
        return 0L
    }

    private fun formatDate(raw: String, ts: Long): String {
        if (ts > 0L) {
            val hasTime = raw.contains(":") || raw.contains("T")
            val pat = if (hasTime) "MM-dd HH:mm" else "yyyy-MM-dd"
            return SimpleDateFormat(pat, Locale.CHINA).format(java.util.Date(ts))
        }
        if (raw.isBlank()) return ""
        val m = Regex("""\d{4}-\d{2}-\d{2}""").find(raw)
        return m?.value ?: raw.take(10)
    }

    @Suppress("DEPRECATION")
    private fun plain(s: String): String = try {
        Html.fromHtml(s).toString().replace(Regex("\\s+"), " ")
    } catch (_: Exception) {
        s.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ")
    }

    // ---------- 本地缓存 ----------

    private fun writeCache(list: List<Entry>) {
        try {
            val arr = JSONArray()
            list.take(300).forEach { e ->
                arr.put(JSONObject().apply {
                    put("id", e.id); put("title", e.title); put("summary", e.summary)
                    put("source", e.source); put("date", e.date); put("link", e.link)
                    put("imageUrl", e.imageUrl)
                    put("paragraphs", JSONArray(e.paragraphs.take(30)))
                    put("timestamp", e.timestamp); put("category", e.category)
                    put("region", e.region); put("breaking", e.breaking)
                })
            }
            Prefs.setFeedCache(arr.toString())
            Prefs.setFeedCacheAt(SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(java.util.Date()))
        } catch (_: Exception) { }
    }

    fun readCache(): List<Entry> = try {
        val raw = Prefs.feedCache()
        if (raw.isBlank()) emptyList() else {
            val arr = JSONArray(raw)
            val out = ArrayList<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ps = o.optJSONArray("paragraphs")
                val paragraphs = ArrayList<String>()
                if (ps != null) for (k in 0 until ps.length()) paragraphs.add(ps.optString(k))
                out.add(Entry(
                    id = o.optString("id"), title = o.optString("title"),
                    summary = o.optString("summary"), source = o.optString("source"),
                    date = o.optString("date"), link = o.optString("link"),
                    imageUrl = o.optString("imageUrl"), paragraphs = paragraphs,
                    timestamp = o.optLong("timestamp"), category = o.optString("category", "综合"),
                    region = o.optString("region", "domestic"), breaking = o.optBoolean("breaking", false)
                ))
            }
            out
        }
    } catch (_: Exception) { emptyList() }

    // ---------- 占位内容（明确标注为演示，不冒充真实新闻） ----------

    private fun fallbackDemo(kind: String): List<Entry> =
        DemoData.news().take(5).mapIndexed { i, n ->
            Entry(
                id = "demo:$kind:$i",
                title = n.title,
                summary = n.summary,
                source = "拾闻演示源 · 待联网刷新",
                date = "—",
                link = "",
                paragraphs = listOf(n.summary, "联网后点「刷新」即可获取该栏目的公开 RSS 内容。"),
                region = if (kind == "国际") "world" else "domestic"
            )
        }

    fun placeholder(): Entry = Entry(
        id = "placeholder",
        title = "暂无更多内容",
        summary = "该栏目目前只有以上条目，联网刷新后会自动补充。",
        source = "拾闻",
        date = ""
    )

    // ---------- 其它栏目 ----------

    fun live(): List<Entry> = LiveSources.all().map { c ->
        Entry(
            id = "live:${c.id}", title = c.name,
            summary = if (c.kind == LiveSources.Kind.AUDIO) "广播流" else "视频直播",
            source = "拾闻直播", date = "—", link = c.id, category = "直播", region = "live"
        )
    }

    fun tip(): List<Entry> = listOf(
        Entry("tip:1", "爆料入口", "写下你身边的新鲜事，支持匿名提交与本地草稿。", "拾闻爆料", "—"),
        Entry("tip:2", "我的爆料", "查看已提交的内容与处理进度。", "拾闻爆料", "—"),
        Entry("tip:3", "提交规范", "不收集手机号、位置与通讯录；请勿发布侵权与不实信息。", "拾闻爆料", "—")
    )

    fun history(): List<Entry> = (1..9).map { i ->
        Entry(
            id = "video:$i",
            title = "历史节目 · 第 $i 期",
            summary = "视频源预留位，接入公开节目单后替换",
            source = "拾闻演示源",
            date = "—"
        )
    }
}