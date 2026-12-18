package com.newspulse.classic

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import java.lang.ref.WeakReference

/**
 * 无障碍总控 v2.9 —— 按《拾闻 NewsPulse 无障碍制作规范 v1.0》落地。
 *
 * 四套界面（主模式三选一 + 长辈可叠加）：
 *  - STANDARD  标准模式：默认，系统音效、普通震动
 *  - BLIND     盲人模式：TalkBack 开启 → **界面保留、读屏优先**（不换成简化页）
 *  - DEAFBLIND 盲聋触觉兜底：全黑屏、关语音、只靠手势 + 震动 + 摩斯；独占
 *  - ELDER     长辈模式：作为可叠加开关（大字号 + 大按钮 + 布局重做），
 *              可与 STANDARD / BLIND 叠加；DEAFBLIND 开启时强制关闭。
 *
 * 规范原文「四套互斥」与「长辈+盲人可叠加」并存，这里按后者落：
 * 主模式永远只有一个，长辈是叠加层；盲聋一旦开启立即压过一切，关语音、关画面。
 *
 * 落地方式：
 *  1) App 注册 ActivityLifecycleCallbacks → 每页 setContentView 后自动 attach()
 *  2) Ui.text() 统一走 styleText()：色板、字号倍率、真粗体、行距、不透明
 *  3) Talk.kt 把逐页逐控件播报文案「写死」，不再只靠通用 spoken()
 *  4) 状态变化 announceForAccessibility 主动播报
 *  5) TextToSpeech 主动朗读受「TTS 朗读」开关控制；盲聋模式一律静默
 *
 * 不新增三方依赖：androidx.core 的 ViewCompat 工程里本来就有。
 */
object A11y {

    enum class Mode { STANDARD, ELDER, BLIND, DEAFBLIND }

    const val CHOICE_AUTO = "auto"
    const val CHOICE_STANDARD = "normal"
    const val CHOICE_ELDER = "elder"
    const val CHOICE_BLIND = "blind"
    const val CHOICE_DEAFBLIND = "deafblind"
    // 兼容 v2.8 已落地的调用点，避免改名破坏编译
    const val CHOICE_NORMAL = CHOICE_STANDARD
    const val CHOICE_ACCESSIBLE = CHOICE_BLIND

    @Volatile var mode: Mode = Mode.STANDARD
        private set
    /** 长辈叠加层：大字号 + 大按钮 + 长辈版布局。可与 BLIND 同时为真。 */
    @Volatile var elderOverlay: Boolean = false
        private set
    @Volatile var talkBackOn: Boolean = false
        private set
    @Volatile var fontScale: Float = 1f
        private set

    private val main = Handler(Looper.getMainLooper())
    private var current: WeakReference<Activity>? = null
    private var am: AccessibilityManager? = null
    private var touchListener: AccessibilityManager.TouchExplorationStateChangeListener? = null
    private var stateListener: AccessibilityManager.AccessibilityStateChangeListener? = null
    private var lastSignature = ""
    private var switchedOnce = false

    // ================================================================
    // 一、文字：统一色板 + 不糊 + 三档字号
    // ================================================================

    /** 长辈模式（含叠加）1.38 倍；盲人单独 1.22 倍；盲聋黑屏无所谓。 */
    fun scale(): Float {
        val base = when {
            mode == Mode.DEAFBLIND -> 1f
            elderOverlay || mode == Mode.ELDER -> 1.38f
            mode == Mode.BLIND -> 1.22f
            else -> 1f
        }
        val user = try { Prefs.fontPercent() / 100f } catch (_: Exception) { 1f }
        return base * user
    }

    private fun minSp(): Float = when {
        mode == Mode.DEAFBLIND -> 12f
        elderOverlay || mode == Mode.ELDER -> 17f
        mode == Mode.BLIND -> 15f
        else -> 12f
    }

    /** V1.11 3.4：正文行距 ≥1.3 倍，段落间距大于行距。 */
    fun lineSpacing(): Float = when {
        elderOverlay || mode == Mode.ELDER -> 1.5f
        mode == Mode.BLIND -> 1.45f
        else -> 1.3f
    }

    /** 彩色标题条 / 彩色按钮上的文字按亮度自动选黑或白，杜绝显示错误。 */
    fun onColor(bg: Int): Int {
        val r = Color.red(bg); val g = Color.green(bg); val b = Color.blue(bg)
        return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.62) Ui.BLACK else Ui.WHITE
    }

    fun normalizeTextColor(color: Int): Int {
        if (Color.alpha(color) < 250) return Ui.TEXT
        val known = listOf(Ui.TEXT, Ui.SUB, Ui.MUTED, Ui.ACCENT, Ui.OK, Ui.WARN, Ui.DANGER,
            Ui.WHITE, Ui.BLACK, Ui.GREEN, Ui.ORANGE, Ui.AMBER, Ui.YELLOW, Ui.RED, Ui.CYAN)
        if (known.any { it == color }) return color
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.55) Ui.SUB else Ui.TEXT
    }

    /** 由 Ui.text() 调用：全部 UI 的唯一文字收口点。 */
    fun styleText(tv: TextView, rawSize: Float, bold: Boolean) {
        tv.textSize = (rawSize * scale()).coerceAtLeast(minSp())
        tv.setLineSpacing(0f, lineSpacing())
        if (bold || elderOverlay || mode == Mode.ELDER || mode == Mode.BLIND) {
            tv.setTypeface(android.graphics.Typeface.defaultFromStyle(android.graphics.Typeface.BOLD))
        }
        tv.paint.isAntiAlias = true
        tv.paint.isSubpixelText = true
        tv.alpha = 1f
        tv.setTextColor(normalizeTextColor(tv.currentTextColor))
        if (tv.contentDescription.isNullOrBlank()) {
            tv.contentDescription = spoken(tv.text?.toString().orEmpty())
        }
    }

    /** 给已有控件覆盖「写死」的完整朗读文案（Talk.kt 用）。 */
    fun tag(v: View, full: String) {
        if (full.isBlank()) return
        v.contentDescription = full
        v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    // ================================================================
    // 二、通用短文案展开（Talk.kt 的兜底）
    // ================================================================

    private val SHORT = mapOf(
        "‹" to "返回上一页", "›" to "展开更多", "⋮" to "更多操作", "✕" to "关闭",
        "❚❚" to "暂停播放", "▶" to "开始播放", "⏸" to "暂停",
        "♫" to "音频直播", "▣" to "视频直播", "⛶" to "切换画面大小",
        "ℹ" to "查看详细信息", "↗" to "用其他应用打开",
        "ON AIR" to "当前状态：直播中，节目正在播出", "LIVE" to "当前状态：直播中",
        "○○○" to "缓冲中"
    )

    private val CODES = mapOf(
        "8081" to "提示编号 8081，重要级别，进入离线模式",
        "8082" to "提示编号 8082，不重要级别，进入本地账号",
        "8083" to "提示编号 8083，非常重要级别，调试通知",
        "8084" to "提示编号 8084，重要级别，未能连接至内网",
        "8085" to "提示编号 8085，恢复正常，已恢复内网连接",
        "8086" to "提示编号 8086，不重要级别，节目单暂未获取",
        "8091" to "提示编号 8091，特别重要级别，网络不允许播放",
        "8092" to "提示编号 8092，输入有误", "8093" to "提示编号 8093，配置未保存",
        "8094" to "提示编号 8094，服务器不可达", "8095" to "提示编号 8095，资源包校验失败",
        "9085" to "提示编号 9085，特别重要级别，无法登录至在线服务",
        "9086" to "提示编号 9086，特别重要级别，无法连接至在线服务",
        "9087" to "提示编号 9087，特别重要级别，未能下载正确文件",
        "9088" to "提示编号 9088，特别重要级别，网络错误，请本地更新",
        "9089" to "提示编号 9089，特别重要级别，未知错误"
    )

    fun spoken(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return ""
        CODES[s]?.let { return it }
        SHORT[s]?.let { return it }
        if (s.length <= 5 && s.all { it.isDigit() }) return "提示编号 $s"
        return s.replace("·", "，").replace("/", "，").replace("ms", "毫秒")
            .replace("M3U8", "直播流").replace("VPN", "V P N")
            .replace("WAPI", "W A P I").replace("WiFi", "无线局域网")
            .replace("TOTP", "动态验证码").replace("EPG", "节目单")
            .replace("ON AIR", "正在直播").replace("LIVE", "直播中")
            .replace("OFF AIR", "未开播").replace("›", "，进入")
            .replace("○○○", "占位符")
    }

    /**
     * V1.11 7 章：状态变化主动播报只走系统读屏 announceForAccessibility。
     *  - 视障版：全部朗读交 TalkBack，APP 不再实例化任何 TextToSpeech（6.3 / 7.1）；
     *  - 长辈版：朗读由 ElderTts 卡片按钮独立控制，这里不自动出声（7.3 防重叠）；
     *  - 标准版：只补标签，交 TalkBack 兜底（4.2）；
     *  - 盲聋版：语音链路全冻结（6.7.8）。
     * view 为 null 时退到当前页 content 根，保证主动播报不丢。
     */
    fun announce(view: View?, text: String) {
        if (mode == Mode.DEAFBLIND || text.isBlank()) return
        val full = spoken(text)
        if (full.isBlank()) return
        main.post {
            val v = view ?: try {
                current?.get()?.findViewById<View>(android.R.id.content)
            } catch (_: Exception) {
                null
            }
            try { v?.announceForAccessibility(full) } catch (_: Exception) { }
        }
    }

    // ================================================================
    // 三、朗读路由（两套体系严格隔离，禁止同时实例化）
    // ================================================================

    /**
     * 兼容旧调用点：只有长辈路由才会真正出声，且受 ElderTts 全局开关锁。
     * 视障版「朗读本页」已改走 announce()，不再经这里。
     */
    fun speak(text: String) {
        // v3.9：全模式可用。盲聋兜底按规范仍冻结全部语音输出。
        if (mode == Mode.DEAFBLIND || text.isBlank()) return
        ElderTts.speak(text)
    }

    /** 切走长辈路由 / 进盲聋时彻底释放内置 TTS（5.4.4 / 6.7.6）。 */
    fun shutdownTts() {
        ElderTts.release()
    }

    // ================================================================
    // 四、View 树装饰：全部页面自动覆盖
    // ================================================================

    private val DECOR_HINT = setOf("缓冲中", "○○○")

    fun attach(activity: Activity) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        // 盲聋页自己把整棵子树关掉，这里不要再补描述
        if (activity is DeafBlindActivity) return
        // v3.8.20 状态行：内部 / 服务 / 信号，仅标准版与长辈版创建，
        // 视障读屏与盲聋兜底一律不建视图、不注册监听、不发起探测。
        StatusStrip.attach(activity)
        // V1.11 7.1：APP 不再全局实例化 TTS。长辈内置 TTS 由 ElderHubActivity
        // 自己 attach，只在该路由存活；视障版完全不加载内置 TTS。
        decorate(root)
    }

    private fun decorate(v: View) {
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) decorate(v.getChildAt(i))
            // v3.2：每个 ViewGroup 都挂，异步加载 / 动态插入的子控件也补描述。
            // 以前只挂 root 一层，二级容器里后加的 View 全部漏掉。
            try {
                v.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View, child: View) { decorate(child) }
                    override fun onChildViewRemoved(parent: View, child: View) { }
                })
            } catch (_: Exception) { }
        }
        val desc = v.contentDescription?.toString().orEmpty()
        val text = (v as? TextView)?.text?.toString().orEmpty()
        val isLeaf = v !is ViewGroup

        // 纯装饰 View 不占焦点；容器一律保留，否则整页读不到
        val isDecor = isLeaf && (
            (v is ImageView && desc.isBlank()) ||
            (text.isBlank() && desc.isBlank() && !v.isClickable && !v.isFocusable &&
                v !is Button && v.tag == null)
        )
        if (isDecor) {
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            return
        }

        if (desc.isBlank() && text.isNotBlank()) v.contentDescription = spoken(text)
        else if (desc.isNotBlank() && desc == text) v.contentDescription = spoken(desc)

        // V1.11 12.3 / 3.3：Role 语义、标题语义、点击区统一走一个 delegate。
        // 之前 replaceAccessibilityAction 与 setAccessibilityHeading 各装各的
        // delegate，后装的会覆盖先装的 —— 这里合并成一份，避免语义丢失。
        if (v.isClickable || v.isFocusable) {
            val label = when {
                text.contains("返回") -> "返回上一页"
                text.contains("播放") || text.contains("暂停") -> "切换播放状态"
                text.contains("其他应用") -> "用其他应用打开"
                text.contains("重新检测") || text.contains("重试") -> "重新检测"
                text.contains("设置") -> "打开设置"
                text.contains("节目单") -> "查看节目单"
                text.contains("原文") || text.contains("全文") -> "用其他应用查看原文"
                text.contains("更多") -> "打开更多操作"
                text.contains("全屏") -> "切换横竖屏全屏"
                text.contains("朗读") || text.contains("播放本页") -> "朗读本页"
                text.contains("字号") || text.contains("文字大小") -> "调整文字大小"
                else -> v.contentDescription?.toString().orEmpty().ifBlank { "激活" }
            }
            val heading = v is TextView && v.textSize >= 22f * scale()
            // v3.8：标准/长辈页以前只把屏幕上那行字原样念一遍（ON AIR、
            // 35ms、8081、›、LIVE 全是裸字）。现在凡是没专门配描述的控件，
            // 一律补成「是什么 + 按钮 + 双击会怎样」，不让人滑到空白。
            val raw = v.contentDescription?.toString().orEmpty()
            if (raw.isNotBlank() && raw == text && label.isNotBlank()) {
                v.contentDescription = "$raw，按钮。双击$label。"
            }
            ViewCompat.setAccessibilityDelegate(v, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View, info: AccessibilityNodeInfoCompat
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                    if (heading) info.setHeading(true)
                    info.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            AccessibilityNodeInfoCompat.ACTION_CLICK, label
                        )
                    )
                }

                override fun performAccessibilityAction(
                    host: View, action: Int, args: Bundle?
                ): Boolean {
                    if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) {
                        return host.performClick()
                    }
                    return super.performAccessibilityAction(host, action, args)
                }
            })
            val min = Ui.dp(v.context, if (elderOverlay || mode == Mode.ELDER) 60 else 44)
            if (v.minimumHeight < min) v.minimumHeight = min
            if (v.minimumWidth < min) v.minimumWidth = min
        } else if (v is TextView && v.textSize >= 22f * scale()) {
            ViewCompat.setAccessibilityHeading(v, true)
        }

        if (isLeaf && DECOR_HINT.any { text.contains(it) } && !v.isClickable) {
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    // ================================================================
    // 五、模式检测与自动切换
    // ================================================================

    fun watch(app: Application) {
        Prefs.init(app)
        am = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        readSystemState(app)
        recompute(app, force = true, activity = null)
        // V1.11 7.1：启动不初始化任何 TTS，两套朗读体系严格隔离。

        val m = am
        if (m != null) {
            touchListener = object : AccessibilityManager.TouchExplorationStateChangeListener {
                override fun onTouchExplorationStateChanged(enabled: Boolean) {
                    val was = talkBackOn
                    talkBackOn = enabled
                    recompute(app, force = false, activity = current?.get())
                    // v3.8：App 开着时用户打开 TalkBack，第一脚必须踩到实地：
                    // 直接换栈进视障版，不弹确认、不点「是」、不进设置。
                    if (enabled && !was) maybeAutoEnterBlind(app)
                }
            }
            stateListener = object : AccessibilityManager.AccessibilityStateChangeListener {
                override fun onAccessibilityStateChanged(enabled: Boolean) {
                    val was = talkBackOn
                    talkBackOn = enabled
                    recompute(app, force = false, activity = current?.get())
                    if (enabled && !was) maybeAutoEnterBlind(app)
                }
            }
            try {
                m.addTouchExplorationStateChangeListener(touchListener!!)
                m.addAccessibilityStateChangeListener(stateListener!!)
            } catch (_: Exception) { }
        }

        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                current = WeakReference(a)
                readSystemState(a)
                recompute(a, force = false, activity = a)
                attach(a)
                // v3.4.2：过渡动画落在重建后的新页面上，不碰销毁中的旧窗口
                Theme.fadeInIfSwitched(a)
            }
            override fun onActivityStarted(a: Activity) { }
            override fun onActivityResumed(a: Activity) {
                current = WeakReference(a)
                // v3.4.2：这里绝不再 recreate。
                // setDefaultNightMode 已统一重建所有 AppCompat 页面；
                // 之前在 onResume 里再 recreate 一次会和它叠加成死循环 / 闪崩。
                // 只同步静态色板即可（Theme.apply 里也已立即同步）。
                if (a !is SplashActivity && a !is DeafBlindActivity &&
                    Ui.night != Prefs.isNight()) {
                    Ui.applyNight(a)
                }
                attach(a)
                // v3.8：每进一页，第一句话先说清「在哪、什么模式、第一项是什么」。
                announceEnter(a)
            }
            override fun onActivityPaused(a: Activity) { }
            override fun onActivityStopped(a: Activity) { }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) { }
            override fun onActivityDestroyed(a: Activity) { }
        })
    }

    private fun readSystemState(ctx: Context) {
        try {
            fontScale = ctx.resources.configuration.fontScale
            val m = am ?: (ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)
            talkBackOn = m?.isTouchExplorationEnabled == true || hasTalkBackService(m)
        } catch (_: Exception) { }
    }

    private fun hasTalkBackService(m: AccessibilityManager?): Boolean = try {
        val list = m?.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_SPOKEN
        ) ?: emptyList()
        list.any { info ->
            val id = info.id?.lowercase().orEmpty()
            val pkg = info.resolveInfo?.serviceInfo?.packageName?.lowercase().orEmpty()
            id.contains("talkback") || pkg.contains("talkback") ||
                id.contains("screenreader") || pkg.contains("screenreader") ||
                id.contains("无障碍") || id.contains("朗读")
        }
    } catch (_: Exception) { false }

    /** 手动选择优先；AUTO：盲聋手动 > TalkBack > 大字体 > 标准。 */
    private fun effective(): Pair<Mode, Boolean> {
        // v3.4.1：只认用户选的 choice。独立 deafblind flag 不再覆盖，
        // 否则 flag 残留一次就再也无法从设置里切回标准 / 长辈 / 盲人。
        val choice = Prefs.uiMode()
        return when (choice) {
            CHOICE_STANDARD -> Pair(Mode.STANDARD, false)
            CHOICE_ELDER -> Pair(Mode.ELDER, false)
            CHOICE_BLIND -> Pair(Mode.BLIND, fontScale >= 1.3f)
            CHOICE_DEAFBLIND -> Pair(Mode.DEAFBLIND, false)
            else -> when {
                talkBackOn -> Pair(Mode.BLIND, fontScale >= 1.3f)
                fontScale >= 1.3f -> Pair(Mode.STANDARD, true)
                else -> Pair(Mode.STANDARD, false)
            }
        }
    }

    fun recompute(ctx: Context, force: Boolean, activity: Activity?) {
        readSystemState(ctx)
        val (next, elder) = effective()
        val sig = "${next.name}|$elder|${Ui.night}"
        if (!force && sig == lastSignature) return
        val changed = lastSignature.isNotBlank() && sig != lastSignature
        val first = !switchedOnce && activity != null
        lastSignature = sig
        mode = next
        elderOverlay = elder
        Prefs.setDetectedMode(next.name.lowercase())
        // 6.7.8：盲聋模式冻结全部音频链路，长辈 TTS 实例也一并释放
        if (next == Mode.DEAFBLIND) {
            ElderTts.release()
        }
        if (changed || force || first) {
            if (activity != null) {
                switchedOnce = true
                autoSwitch(activity, next)
            }
        }
    }

    /**
     * v3.1：运行时不再偷偷跳页。所有落页统一由两个入口负责：
     *   - 冷启动：SplashActivity 自检结束后按 Prefs 路由
     *   - 用户手动切换：applyChoice 立刻换栈
     * 这样「选完存住、重启直接落那个菜单」才成立，也不会和启动页打架重复跳。
     */
    private fun autoSwitch(activity: Activity?, next: Mode) {
        val a = activity ?: return
        if (a is DeafBlindActivity && next != Mode.DEAFBLIND) a.finish()
    }

    /**
     * v3.8：运行中打开系统读屏 —— 立刻把人放到视障读屏版首页。
     * 只有「从未手动锁定模式」(AUTO) 才抢；用户手动选过的尊重其选择（9.2）。
     * 盲聋模式绝不被自动闯入（6.7.6）。
     */
    private fun maybeAutoEnterBlind(app: Application) {
        if (Prefs.uiMode() != CHOICE_AUTO) return
        if (AppState.sessionRejectAuto) return
        if (mode == Mode.DEAFBLIND) return
        main.post {
            val cur = current?.get()
            if (cur is SplashActivity) return@post
            val n = cur?.javaClass?.simpleName.orEmpty()
            if (n.contains("Blind")) return@post
            try {
                val i = Intent(app, BlindHubActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                app.startActivity(i)
                pendingSwitchNotice = "检测到系统读屏已开启，已为你切换到视障读屏版。" +
                    "现在在视障读屏版首页，向下滑动逐项收听，双击打开。"
            } catch (_: Exception) { }
        }
    }

    /**
     * v3.8：所有页面都支持。用类名字符串判定，不引新符号、不依赖具体类型。
     * 视障用户被切到长辈/普通、或自动没切成、或过渡那几帧，落进去照样
     * 先听到「我在哪」——不逗人、不让人自己蹭半天猜。
     */
    fun announceEnter(a: Activity) {
        if (mode == Mode.DEAFBLIND) return
        if (a is SplashActivity || a is DeafBlindActivity) return
        val n = a.javaClass.simpleName
        if (n.contains("ModeHub")) return  // Hub 内部切页已有更细的 announceEnter
        val page = when {
            n.contains("Main") -> "首页。顶部是菜单、搜索与夜间模式，中间是新闻列表，底部四个按钮：首页、直播、爆料、我的。第一项是顶栏菜单。"
            n.contains("LiveDetail") -> "直播详情页。第一项是频道名，向下是状态与操作按钮。"
            n.contains("Detail") -> "新闻正文页。第一项是标题，向下是来源、正文段落，底部有查看原文与分享。"
            n.contains("Player") -> "播放页。第一项是频道名与状态，中间是节目单，底部是播放控制。"
            n.contains("Search") -> "搜索页。第一项是输入框，输入后下方出现结果。"
            n.contains("Account") -> "账户信息页。第一项是头像与昵称。"
            n.contains("About") -> "关于本应用页。第一项是版本号。"
            n.contains("ModeSwitch") -> "版本切换页。第一项是自适应版，下面是手动模式。"
            n.contains("TestMode") -> "测试模式页。向下逐类收听。"
            n.contains("List") -> "列表页。向下逐条收听新闻。"
            n.contains("TwoFactor") -> "身份验证器页。"
            n.contains("SelfCheck") -> "自检页。"
            else -> "本页。向下滑动逐项收听。"
        }
        announce(null, "你现在在${modeLabel()}，${page}")
    }


    /** 让调用方在路由前显式刷新一次系统态，避免冷启动时 talkBackOn 还没读到。 */
    fun syncSystemState(ctx: Context) { readSystemState(ctx) }

    /**
     * 冷启动 / 手动切换统一落点。
     * v3.4.2：AUTO 分支不再读可变的 mode（它可能还没被 recompute 更新），
     * 直接按刚刷新的系统态算，结果确定、不会被运行时状态覆盖。
     */
    fun homeFor(choice: String): Class<*> = when (choice) {
        CHOICE_ELDER -> ElderHubActivity::class.java
        CHOICE_BLIND -> BlindHubActivity::class.java
        CHOICE_DEAFBLIND -> DeafBlindActivity::class.java
        CHOICE_STANDARD -> MainActivity::class.java
        else -> when {
            talkBackOn -> BlindHubActivity::class.java
            fontScale >= 1.3f -> ElderHubActivity::class.java
            else -> MainActivity::class.java
        }
    }

    /** 设置页 / 菜单页选完模式：写死 → 立刻换到对应菜单 → 以后冷启动都落这里。 */
    fun applyChoice(activity: Activity, choice: String) {
        Prefs.setUiMode(choice)
        Prefs.setDeafBlind(choice == CHOICE_DEAFBLIND)
        // 不再在这里 force recompute：它会改 mode / 触发 autoSwitch，
        // 和紧接着的 startActivity 抢同一帧，是「点了像没切」的一个来源。
        // 新页面 onActivityCreated 会自己 recompute(force=false)，那里不会跳页。
        lastSignature = ""
        switchedOnce = true
        syncSystemState(activity)
        // 6.7.6 / 7.1：离开长辈路由立刻 stop+shutdown；进盲聋冻结全部语音。
        // 长辈 TTS 由 ElderHubActivity.onResume 单独初始化，避免这里重复建实例。
        // v3.9：TTS 全模式可用；盲聋兜底释放语音，切回其它模式立即重建引擎。
        if (choice == CHOICE_DEAFBLIND) {
            ElderTts.release()
        } else {
            val app = activity.application as? android.app.Application
            if (app != null) ElderTts.ensureGlobal(app)
        }
        val target = homeFor(choice)
        try {
            val i = Intent(activity, target)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            activity.startActivity(i)
            activity.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            activity.finish()
            pendingSwitchNotice = when (choice) {
                CHOICE_ELDER -> "已切换到长辈适老模式，以后每次启动都直接进这里。"
                CHOICE_BLIND -> "已切换到视障读屏模式，以后每次启动都直接进这里。"
                CHOICE_DEAFBLIND -> "已切换到盲聋兜底模式，语音与画面已关闭。"
                CHOICE_STANDARD -> "已切换到普通模式（标准版）。"
                else -> "已切换到自适应版，界面将跟随系统设置。"
            }
        } catch (_: Exception) {
            // 兜底：起不来也要让用户看得见结果，而不是静默失败；不重建窗口
            announce(null, "模式已保存为${modeLabel()}。")
            try { NoteBar.show(activity, "模式已保存，重新进入即可生效。") }
            catch (_: Exception) { }
        }
    }

    /** 切完模式后由新首页消费一次，给用户明确反馈。 */
    @Volatile
    var pendingSwitchNotice: String? = null

    fun showSwitchNoticeIfAny(a: Activity) {
        val msg = pendingSwitchNotice ?: return
        pendingSwitchNotice = null
        try { NoteBar.show(a, msg) } catch (_: Exception) { }
        // v3.8：以前只给视觉，视障用户切完模式听不到「换到哪了」。
        announce(null, msg)
    }

    fun modeLabel(): String = when (mode) {
        Mode.STANDARD -> if (elderOverlay) "长辈模式" else "标准模式"
        Mode.ELDER -> "长辈模式"
        Mode.BLIND -> if (elderOverlay) "盲人模式（长辈叠加）" else "盲人模式"
        Mode.DEAFBLIND -> "盲聋触觉模式"
    }

    fun elderLayout(): Boolean = elderOverlay || mode == Mode.ELDER
}
