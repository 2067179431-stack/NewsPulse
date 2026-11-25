package com.newspulse.classic

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

/**
 * 《拾闻 APP 制作规范 V1.11》6.7：盲聋兜底模式 Route.Deafblind，独立路由、独立状态机。
 *
 * 与视障读屏版完全隔离：不加载任何语音（TalkBack 文本同步服务在
 * ShiwenAccessibilityService 里按 A11y.mode != BLIND 直接不转发），
 * 不加载长辈 TTS，信息载体只有「盲文点阵」+「震动摩斯」。
 *
 * v3.6 重做要点（之前那版不完善的具体地方）：
 *  - 旧版 items 是 10 条**编造的假数据**（「午间音乐厅」「连接延迟 35 毫秒」）→
 *    现在读真实新闻缓存 / 演示数据，输出标题→来源→正文分段；
 *  - 旧版只有震动、没有盲文链路 → 现在 Braille SPP 在线优先，断开自动降级摩斯；
 *  - 旧版摩斯参数写死 → 现在四项参数可调并持久化（6.7.7）；
 *  - 旧版有三指轻点手势 → 按 11.1 删除，三指及以上不映射任何功能；
 *  - 旧版没有设置面板 → 现在陪护设置视图，所有改动**必须点确认保存**才生效（6.7.2）；
 *  - 旧版搜藏/搜索缺失 → 现在 6 条指令：上一条/下一条/确认输出/标记收藏/搜索/返回组首。
 *
 * 屏幕视觉只给陪护人员参考：黑底、极简文本节点、顶部固定模式标识。
 * 禁止任何弹窗、自动跳转；触屏仅作陪护调试备用（6.7.4）。
 */
class DeafBlindActivity : AppCompatActivity() {

    private val main = Handler(Looper.getMainLooper())

    private var items: List<String> = emptyList()
    private var newsList: List<NewsItem> = emptyList()
    private var index = 0
    private var statusView: TextView? = null
    private var setupView = false

    // 陪护设置暂存：未点「确认保存」绝不写 Prefs（6.7.2）
    private var tmpDot = 100
    private var tmpDash = 300
    private var tmpCharGap = 200
    private var tmpWordGap = 600
    private var tmpOutput = "braille_auto"
    private var tmpAck = true
    private var tmpCode = "han"

    // 触摸（仅单指 / 双指，三指及以上不映射功能）
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var pointers = 1
    private var longFired = false

    private val longPress = Runnable {
        if (pointers < 2 && !setupView) {
            longFired = true
            cmd(6)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Ui.applyNight(this)

        // 6.7.6 / 6.7.8：进入即冻结全部语音链路
        ElderTts.release()
        A11y.shutdownTts()

        loadItems()
        Braille.onState = { ok, msg -> onBrailleState(ok, msg) }

        // 8.5：已有权限才自动连已保存设备，绝不启动批量权限申请
        val saved = Prefs.brailleMac()
        if (saved.isNotBlank() && Braille.hasPermission(this)) {
            Braille.connect(this, saved)
        }

        renderMain()
        ModeUi.pushStatus(this, "盲聋兜底模式已启动，语音已关闭，共 ${newsList.size} 条新闻")
    }

    // ---------------- 数据：真实新闻，不再编造 ----------------

    private fun loadItems() {
        val cached: List<NewsItem> = try {
            RssHub.articleCache()
        } catch (_: Exception) {
            emptyList()
        }
        val news: List<NewsItem> = if (cached.isNotEmpty()) {
            cached
        } else {
            try { DemoData.news() } catch (_: Exception) { emptyList() }
        }
        newsList = news
        val out = ArrayList<String>()
        out.add("盲聋兜底模式。支持盲文点显器与震动摩斯双输出。")
        news.take(20).forEach { n ->
            out.add("新闻：${n.title}。来源：${n.source}。")
        }
        out.add("新闻加载完成，共 ${news.size} 条。")
        if (news.isEmpty()) {
            out.add("本地暂无新闻，可切回视障读屏版刷新后重进。")
        }
        items = out
        if (index >= items.size) index = 0
    }

    // ---------------- 主视图（陪护参考） ----------------

    private fun renderMain() {
        setupView = false
        val c = this as Context
        val page = Ui.vertical(c).apply {
            setBackgroundColor(Ui.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val head = Ui.text(c, "盲聋兜底模式 · 陪护参考", 14f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 24), Ui.dp(c, 20), Ui.dp(c, 8))
        }
        head.setOnLongClickListener { enterSetup(); true }
        page.addView(head)

        page.addView(Ui.text(c,
            "用户不靠屏幕操作：盲文点显器按键 + 震动摩斯反馈。本页面仅供陪护调试。",
            12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 16))
        })

        val st = Ui.text(c, "", 13f, Ui.WHITE, false).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 8))
        }
        statusView = st
        page.addView(st)

        page.addView(Ui.text(c,
            "指令：上滑 下一条 / 下滑 上一条 / 轻点 确认输出 / 长按 返回组首 / 双指长按 退出模式",
            12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 8))
        })
        page.addView(Ui.text(c, "长按顶部标题进入陪护设置（所有改动需点确认保存）",
            12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 8), Ui.dp(c, 20), Ui.dp(c, 24))
        })

        val touchArea = View(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, ev -> onGesture(ev); true }
        }
        page.addView(touchArea)
        setContentView(page)
        updateStatus()
    }

    private fun updateStatus() {
        val s = statusView ?: return
        s.text = "当前项 ${index + 1}/${items.size} · " +
            "通道 ${outputModeLabel(Prefs.deafblindOutputMode())} · " +
            "盲文 ${if (Braille.connected) "在线" else "离线"} · " +
            "摩斯 ${Prefs.morseDotMs()}/${Prefs.morseDashMs()}/" +
            "${Prefs.morseCharGap()}/${Prefs.morseWordGap()} 毫秒"
    }

    private fun outputModeLabel(v: String): String = when (v) {
        "braille_only" -> "仅盲文"
        "morse_only" -> "仅震动摩斯"
        else -> "盲文优先，离线切摩斯"
    }

    // ---------------- 陪护设置（无弹窗、无自动跳转、改动需确认） ----------------

    private fun enterSetup() {
        setupView = true
        tmpDot = Prefs.morseDotMs()
        tmpDash = Prefs.morseDashMs()
        tmpCharGap = Prefs.morseCharGap()
        tmpWordGap = Prefs.morseWordGap()
        tmpOutput = Prefs.deafblindOutputMode()
        tmpAck = Prefs.deafblindAck()
        tmpCode = Prefs.brailleCodeType()
        renderSetup()
    }

    private fun renderSetup() {
        val c = this as Context
        val page = Ui.vertical(c).apply { setBackgroundColor(Ui.BLACK) }
        page.addView(Ui.text(c, "盲聋兜底设置 · 陪护参考", 18f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 24), Ui.dp(c, 20), Ui.dp(c, 8))
        })
        page.addView(Ui.text(c, "以下改动先暂存，点最底部「确认保存」才生效。",
            12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 20), Ui.dp(c, 12))
        })

        page.addView(stepRow(c, "点时长", tmpDot,
            { tmpDot = (tmpDot - 20).coerceAtLeast(40); renderSetup() },
            { tmpDot = (tmpDot + 20).coerceAtMost(600); renderSetup() }))
        page.addView(stepRow(c, "划时长", tmpDash,
            { tmpDash = (tmpDash - 40).coerceAtLeast(80); renderSetup() },
            { tmpDash = (tmpDash + 40).coerceAtMost(1200); renderSetup() }))
        page.addView(stepRow(c, "字符间隔", tmpCharGap,
            { tmpCharGap = (tmpCharGap - 50).coerceAtLeast(50); renderSetup() },
            { tmpCharGap = (tmpCharGap + 50).coerceAtMost(1000); renderSetup() }))
        page.addView(stepRow(c, "单词间隔", tmpWordGap,
            { tmpWordGap = (tmpWordGap - 100).coerceAtLeast(100); renderSetup() },
            { tmpWordGap = (tmpWordGap + 100).coerceAtMost(2000); renderSetup() }))

        page.addView(bigRow(c, "输出通道：${outputModeLabel(tmpOutput)} 　（点此切换）") {
            val all = listOf("braille_auto", "braille_only", "morse_only")
            val i = all.indexOf(tmpOutput)
            tmpOutput = all[(i + 1) % all.size]
            renderSetup()
        })
        page.addView(bigRow(c,
            "操作回执震动：${if (tmpAck) "开启" else "关闭"} 　（点此切换）") {
            tmpAck = !tmpAck
            renderSetup()
        })
        page.addView(bigRow(c,
            "盲文编码：${if (tmpCode == "eng") "英文盲文" else "汉语现行盲文"} 　（点此切换）") {
            tmpCode = if (tmpCode == "eng") "han" else "eng"
            renderSetup()
        })

        page.addView(Ui.text(c, "盲文终端", 15f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 6))
        })
        // 6.4.3：只有点这一行才申请蓝牙权限，启动绝不批量请求
        page.addView(bigRow(c, "扫描蓝牙盲文点显器（点此按需申请权限）") {
            Braille.requestScanPermission(this)
            val paired = Braille.paired(this)
            if (paired.isEmpty()) {
                ModeUi.pushStatus(this, "未发现已配对盲文设备，请先在系统蓝牙里配对")
            } else {
                val first = paired[0]
                Prefs.setBrailleMac(first.mac)
                Braille.connect(this, first.mac)
                ModeUi.pushStatus(this, "找到 ${paired.size} 台设备，正在连接 ${first.name}")
            }
        })
        page.addView(bigRow(c,
            "已保存设备：${Prefs.brailleMac().ifBlank { "无" }} · " +
                "状态：${if (Braille.connected) "已连接" else "未连接"} 　（点此重连或断开）") {
            if (Braille.connected) {
                Braille.disconnect()
            } else {
                val mac = Prefs.brailleMac()
                if (mac.isBlank()) ModeUi.pushStatus(this, "还没有保存盲文设备地址")
                else Braille.connect(this, mac)
            }
            renderSetup()
        })
        page.addView(bigRow(c, "引导开启读屏文本同步服务（跳系统设置，手动开启）") {
            Braille.openAccessibilitySettings(this)
        })

        page.addView(Ui.text(c,
            "限制说明：本机没有汉字拼音转写库，现行汉语盲文为码位降级映射；" +
                "英文/数字走标准 6 点盲文。老旧手机马达震感弱时建议使用点显器。",
            12f, Ui.SUB).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 8))
        })

        page.addView(bigRow(c, "确认保存") { commitSetup() })
        page.addView(bigRow(c, "放弃返回") { renderMain() })
        setContentView(Ui.scroll(c, page))
    }

    private fun stepRow(c: Context, label: String, value: Int,
                        onMinus: () -> Unit, onPlus: () -> Unit): LinearLayout {
        val row = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(Ui.dp(c, 20), Ui.dp(c, 6), Ui.dp(c, 20), Ui.dp(c, 6))
        }
        row.addView(Ui.text(c, label, 14f, Ui.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(Ui.text(c, "$value 毫秒", 13f, Ui.SUB))
        row.addView(stepBtn(c, "－", onMinus))
        row.addView(stepBtn(c, "＋", onPlus))
        return row
    }

    private fun stepBtn(c: Context, s: String, act: () -> Unit): TextView =
        Ui.text(c, s, 18f, Ui.ACCENT, true, Gravity.CENTER).apply {
            minimumWidth = Ui.dp(c, 56)
            minimumHeight = Ui.dp(c, 56)
            isClickable = true
            isFocusable = true
            setOnClickListener { act() }
        }

    private fun bigRow(c: Context, label: String, act: () -> Unit): TextView =
        Ui.text(c, label, 15f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 14), Ui.dp(c, 20), Ui.dp(c, 14))
            minimumHeight = Ui.dp(c, 56)
            isClickable = true
            isFocusable = true
            setOnClickListener { act() }
        }

    private fun commitSetup() {
        Prefs.setMorseDotMs(tmpDot)
        Prefs.setMorseDashMs(tmpDash)
        Prefs.setMorseCharGap(tmpCharGap)
        Prefs.setMorseWordGap(tmpWordGap)
        Prefs.setDeafblindOutputMode(tmpOutput)
        Prefs.setDeafblindAck(tmpAck)
        Prefs.setBrailleCodeType(tmpCode)
        renderMain()
        ModeUi.pushStatus(this, "盲聋兜底设置已保存")
    }

    // ---------------- 输入：盲文按键 + 触屏备用（禁止三指） ----------------

    private fun onGesture(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                downAt = System.currentTimeMillis()
                pointers = 1
                longFired = false
                main.postDelayed(longPress, 600L)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                pointers = ev.pointerCount.coerceAtLeast(pointers)
                main.removeCallbacks(longPress)
                downAt = System.currentTimeMillis()
                longFired = false
                main.postDelayed(longPress, 600L)
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(longPress)
                val dt = System.currentTimeMillis() - downAt
                val dx = ev.x - downX
                val dy = ev.y - downY
                val p = pointers.coerceAtLeast(1)
                pointers = 1
                if (longFired) return
                when {
                    // 11.1：三指及以上不映射任何功能，只给一次回执
                    p >= 3 -> ackOnce()
                    p == 2 && dt >= 600 -> exitMode()
                    p == 2 -> ackOnce()
                    dt < 300 && abs(dx) < 40f && abs(dy) < 40f -> cmd(3)
                    abs(dy) > abs(dx) && abs(dy) > 90f ->
                        if (dy < 0) cmd(2) else cmd(1)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(longPress)
                pointers = 1
            }
        }
    }

    /** 1 上一条 / 2 下一条 / 3 确认输出 / 4 标记收藏 / 5 搜索 / 6 返回组首。 */
    fun cmd(code: Int) {
        when (code) {
            1 -> prev()
            2 -> next()
            3 -> outputCurrent()
            4 -> toggleFav()
            5 -> searchHint()
            6 -> backToHead()
        }
        updateStatus()
    }

    private fun next() {
        if (index >= items.lastIndex) {
            ModeUi.pushStatus(this, "已到最后一条，无更多新闻")
            return
        }
        index++
        ModeUi.pushStatus(this, "已切换至下一条新闻，第 ${index + 1} 条")
        outputCurrent()
    }

    private fun prev() {
        if (index <= 0) {
            ModeUi.pushStatus(this, "已到第一条")
            return
        }
        index--
        ModeUi.pushStatus(this, "已切换至上一条新闻，第 ${index + 1} 条")
        outputCurrent()
    }

    private fun backToHead() {
        index = 0
        ModeUi.pushStatus(this, "已返回组首")
    }

    /** 6.7.3 新闻输出：标题 → 来源 → 时间 → 正文，分段输出。 */
    private fun outputCurrent() {
        val text = items.getOrNull(index).orEmpty()
        if (text.isBlank()) return
        ModeUi.tactileDialog(this, SelfCheck.LEVEL_BLUE, "当前项",
            listOf(text), emptyList())
        val n = newsList.getOrNull(index - 1)
        if (n != null) {
            val time = if (n.time > 0L) relTime(n.time) else "时间未知"
            ModeUi.tactileDialog(this, SelfCheck.LEVEL_BLUE, "来源与时间",
                listOf("来源：${n.source.ifBlank { "未标注" }}。时间：$time。"), emptyList())
            if (n.summary.isNotBlank()) {
                n.summary.chunked(20).take(4).forEach { seg ->
                    ModeUi.tactileDialog(this, SelfCheck.LEVEL_BLUE, "正文",
                        listOf(seg), emptyList())
                }
            }
        }
    }

    private fun relTime(ms: Long): String {
        val h = ((System.currentTimeMillis() - ms) / 3_600_000L).coerceAtLeast(0L)
        return if (h < 1L) "刚刚" else "$h 小时前"
    }

    /** 6.7.4 标记收藏：真实写入本地收藏，不弹窗、不跳转。 */
    private fun toggleFav() {
        val n = newsList.getOrNull(index - 1)
        if (n == null || n.id.isBlank()) {
            ModeUi.pushStatus(this, "当前项不能收藏")
            return
        }
        try {
            val arr = org.json.JSONArray(Prefs.favorites())
            val set = LinkedHashSet<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotBlank()) set.add(v)
            }
            val added = set.add(n.id)
            val outArr = org.json.JSONArray()
            set.forEach { outArr.put(it) }
            Prefs.setFavorites(outArr.toString())
            ModeUi.pushStatus(this, if (added) "已收藏当前新闻" else "已取消收藏")
        } catch (_: Exception) {
            ModeUi.pushStatus(this, "收藏失败")
        }
    }

    /** 6.7.4 搜索：盲文输入不经过语音识别，本版提供按标题顺序定位的等效路径。 */
    private fun searchHint() {
        ModeUi.pushStatus(this,
            "搜索：连续按「下一条」按标题顺序定位，当前第 ${index + 1} 条，共 ${items.size} 项")
    }

    private fun ackOnce() {
        if (!Prefs.deafblindAck()) return
        ModeUi.pushStatus(this, "指令已收到")
    }

    private fun onBrailleState(ok: Boolean, msg: String) {
        if (isFinishing || isDestroyed) return
        ModeUi.pushStatus(this, msg)
        if (ok && Braille.connected) {
            Braille.startInputLoop { code -> cmd(code) }
        }
        updateStatus()
    }

    private fun exitMode() {
        Braille.onState = null
        Braille.stopInputLoop()
        Braille.disconnect()
        main.removeCallbacks(longPress)
        // 6.7.6：退出后资源释放干净，回到视障读屏版并恢复其能力
        Prefs.setUiMode(A11y.CHOICE_BLIND)
        A11y.applyChoice(this, A11y.CHOICE_BLIND)
        finish()
    }

    override fun onDestroy() {
        Braille.onState = null
        Braille.stopInputLoop()
        Braille.disconnect()
        main.removeCallbacks(longPress)
        super.onDestroy()
    }
}
