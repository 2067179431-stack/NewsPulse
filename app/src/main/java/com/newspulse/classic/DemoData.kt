package com.newspulse.classic

/** 全离线演示数据：不联网、不指向真实文章，保证主界面装上就能看。 */
object DemoData {

    fun defaultSources(): List<Src> = listOf(
        Src("阮一峰的网络日志", "https://www.ruanyifeng.com/blog/atom.xml"),
        Src("Kotlin 官方博客", "https://blog.jetbrains.com/kotlin/feed/"),
        Src(
            "Android 开发者博客",
            "https://android-developers.googleblog.com/feeds/posts/default?alt=rss"
        )
    )

    fun news(): List<NewsItem> {
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        val raw = listOf(
            Triple("移动端资讯阅读，正在从「刷」转向「读」",
                "信息流产品把刷新做得越来越轻，但真正稀缺的是可控的阅读节奏。以订阅源为核心的小工具重新回到视野。", 0L),
            Triple("Kotlin 2.x 之后，Android 工程该怎么组织",
                "编译器插件、Compose 与协程版本对齐，是升级时最容易踩坑的三处。这里给出一份可复现的最小依赖清单。", 2L),
            Triple("一个阅读器的合规清单",
                "聚合不等于搬运。标题、摘要与原文链接的边界在哪里，条件请求与限频为什么必须做，逐条说明。", 5L),
            Triple("城市里的慢新闻：社区公告栏又回来了",
                "线下公告栏在几个社区被重新启用，物业通知与活动预告重新贴回墙上，信息重新有了地理坐标。", 9L),
            Triple("把缓存做对：离线优先的三种取舍",
                "本地快照、增量合并与过期策略，决定了断网时用户看到的是空白还是昨天的内容。", 14L),
            Triple("公开数据接口的授权方式正在变细",
                "从简单的 API Key 到按用途分级授权，内容方对二次分发、商用与全文抓取的界定越来越明确。", 20L),
            Triple("摘要生成与原文权益：一条清晰的分界线",
                "自动生成摘要降低了阅读成本，但摘要长度、是否替代原文、是否保留跳转，都会影响授权意愿。", 26L),
            Triple("周末读什么：关于注意力的五本小书",
                "不谈效率，只谈注意力如何被设计、被切分，以及我们怎样把它拿回来。", 33L),
            Triple("一个轻量 App 的信息架构该怎么画",
                "四个主 Tab、一条详情路径、一个可配置的源管理页，足够覆盖大多数内容型应用。", 41L)
        )
        return raw.mapIndexed { index, t ->
            NewsItem(
                id = "demo:$index",
                title = t.first,
                link = "https://example.com/",
                summary = t.second,
                source = "拾闻演示源",
                time = now - t.third * hour
            )
        }
    }
}
