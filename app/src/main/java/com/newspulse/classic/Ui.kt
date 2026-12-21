package com.newspulse.classic

import android.app.Activity
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 程序化 UI 工具层。整套新界面不新增任何依赖、不新增布局 XML：
 * 用代码搭 View，避免引入 RecyclerView / ViewPager2 / Material / 图片库，
 * 让 minSdk 23 的老设备和 Termux 增量编译都更轻。
 */
object Ui {

    const val GREEN = 0xFF39FF14.toInt()
    const val ORANGE = 0xFFFF9800.toInt()
    const val AMBER = 0xFFFFC107.toInt()
    const val YELLOW = 0xFFFFD54F.toInt()
    const val RED = 0xFFE53935.toInt()
    const val BRAND = 0xFF3B82F6.toInt()
    const val BRAND_DARK = 0xFF1D4ED8.toInt()
    const val PURPLE = 0xFF7C3AED.toInt()
    const val CYAN = 0xFF22D3EE.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()   // 恒白：品牌栏文字、测试模式黑页、弹窗标题
    const val BLACK = 0xFF000000.toInt()
    const val PANEL = 0xFF12141C.toInt()

    /**
     * 顶栏底色：浅色用品牌紫，深色必须跟着深色底走，不再是一整条亮紫。
     * 之前深色下顶栏仍是亮紫，和下面的深底完全不搭 —— 这条就是修它。
     */
    val topBarBg: Int get() = themeColor("brand") ?: pageBg
    val topBarDark: Int get() = if (night) 0xFF0A0E15.toInt() else 0xFF1E40AF.toInt()
    /** 品牌色用作文字 / 图标 / 边框时，深色必须提亮，否则深底深字看不见。 */
    val BRAND_TEXT: Int get() = if (night) 0xFF6EA8FF.toInt() else 0xFF2563EB.toInt()
    /** 字幕条「最新 / 突发」标签底色：两套都保证白字可读。 */
    val tickerLabelBg: Int get() = 0xFFE5484D.toInt()

    /** 深色模式开关。开启后所有程序化界面都是深色，不只是 XML 布局。 */
    var night: Boolean = false

    // ================================================================
    // v3.3 资源包皮肤覆盖：只有这三个主色允许热更，其余色板保持统一口径。
    // 覆盖值来自 res_theme（JSON），装完 APK 后由本地资源包写入，无需重装。
    // ================================================================
    private var themeCache: org.json.JSONObject? = null
    private var themeLoaded = false

    fun reloadOverrides() { themeCache = null; themeLoaded = false }

    private fun themeColor(key: String): Int? {
        if (!themeLoaded) {
            themeCache = try {
                org.json.JSONObject(Prefs.themeOverride())
            } catch (_: Exception) { org.json.JSONObject() }
            themeLoaded = true
        }
        val v = themeCache?.optString(key, "").orEmpty()
        if (!Regex("""^#[0-9a-fA-F]{6,8}$""").matches(v)) return null
        return try { android.graphics.Color.parseColor(v) } catch (_: Exception) { null }
    }

    // ================================================================
    // 统一文字 / 语义色板（v2.8 定稿，全工程只允许从这里取色）
    //
    //            浅色模式              深色模式              对比度（WCAG AA）
    //  TEXT       #20222B              #F3F4F6               15:1 / 16:1
    //  SUB        #5B6376              #C3CAD8                6.4:1 / 10:1
    //  MUTED      #6B7280              #A9B2C3                4.8:1 /  7.4:1
    //  ACCENT     #4338CA              #A5B4FC                7.0:1 /  8.3:1
    //  OK         #15803D              #4ADE80                5.1:1 / 10:1
    //  WARN       #B45309              #FFB74D                5.0:1 /  9.6:1
    //  DANGER     #B91C1C              #FF8A80                6.5:1 /  8.1:1
    //
    // 规则：
    //  1) 正文一律 TEXT，次要说明一律 SUB，时间戳/装饰字才用 MUTED；
    //  2) 可点击文字一律 ACCENT，禁止再用品牌紫 #7C5CFF 当浅底文字（仅 3.9:1）；
    //  3) 语义色（OK/WARN/DANGER）昼夜必须是不同色值，不能一套值两头用；
    //  4) 彩色标题条上的文字由 A11y.onColor(bg) 按亮度自动选黑或白；
    //  5) 视频画面 / 封面渐变属图片内容，不跟色板翻。
    // ================================================================
    val TEXT: Int get() = if (night) 0xFFF2F5FA.toInt() else 0xFF10151F.toInt()
    val SUB: Int get() = if (night) 0xFF97A4BA.toInt() else 0xFF5C697D.toInt()
    val MUTED: Int get() = if (night) 0xFF7E8CA4.toInt() else 0xFF7A879B.toInt()
    val ACCENT: Int get() = themeColor("accent")
        ?: if (night) 0xFF6EA8FF.toInt() else 0xFF2563EB.toInt()
    val OK: Int get() = if (night) 0xFF34D399.toInt() else 0xFF0F8A5F.toInt()
    val WARN: Int get() = if (night) 0xFFFBBF24.toInt() else 0xFFB45309.toInt()
    val DANGER: Int get() = if (night) 0xFFF87171.toInt() else 0xFFC62828.toInt()
    /** 4.0 卡片描边色：深色一圈微亮边，浅色一圈冷灰边。 */
    val STROKE: Int get() = if (night) 0xFF222B3B.toInt() else 0xFFDCE4EF.toInt()
    val SURFACE2: Int get() = if (night) 0xFF182030.toInt() else 0xFFF1F5FB.toInt()

    val DIVIDER: Int get() = if (night) 0xFF212A39.toInt() else 0xFFE3E9F2.toInt()
    val WINDOW: Int get() = if (night) 0xFF0B0E14.toInt() else 0xFFF4F6FA.toInt()
    val surface: Int get() = if (night) 0xFF121722.toInt() else 0xFFFFFFFF.toInt()
    val chip: Int get() = if (night) 0xFF1A2232.toInt() else 0xFFEAF0F8.toInt()
    val shade: Int get() = if (night) 0xFF0E131C.toInt() else 0xFFF0F4FA.toInt()
    val cardAlt: Int get() = if (night) 0xFF161D2B.toInt() else 0xFFEEF2F8.toInt()
    val hintBg: Int get() = if (night) 0xFF3A2B10.toInt() else 0xFFFFF3D6.toInt()
    val pageBg: Int get() = themeColor("pageBg")
        ?: if (night) 0xFF0B0E14.toInt() else 0xFFF4F6FA.toInt()
    val coverFrame: Int get() = if (night) 0xFF16233A.toInt() else 0xFFDCE6F7.toInt()
    val coverCore: Int get() = if (night) 0xFF1E3A66.toInt() else 0xFFB9CDF0.toInt()
    /** 按钮底色：白字可读的 4.0 品牌蓝。 */
    val accentFill: Int get() = if (night) 0xFF3B7BF0.toInt() else 0xFF2F6FEB.toInt()

fun applyNight(c: Context) { night = Prefs.isNight() }

    fun dp(c: Context, v: Int): Int =
        (v * c.resources.displayMetrics.density + 0.5f).toInt()

    /**
     * v3.4.3：所有「退出」统一走这里，页面关闭有转场动画。
     * 之前各页都是裸 finish()，新版 UI 退出时直接硬切、没有任何动画。
     */
    fun exit(a: Activity) {
        try {
            a.finish()
            a.overridePendingTransition(
                android.R.anim.slide_in_left, android.R.anim.slide_out_right
            )
        } catch (_: Exception) { }
    }

    /** 只传 Context 的重载：自动 finish + 转场，调用点不必再写 { finish() }。 */
    fun navBack(c: Context): TextView = navBack(c) {
        val a = c as? Activity
        if (a != null) exit(a)
    }

    fun navBack(c: Context, onClick: () -> Unit): TextView =
        text(c, "‹  返回", 15f, WHITE, true).apply {
            minimumWidth = dp(c, 88)
            minimumHeight = dp(c, 48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 6))
            isClickable = true
            isFocusable = true
            contentDescription = "返回上一页，双击返回。"
            setOnClickListener { onClick() }
        }

    /** 顶栏右侧占位：与返回键等宽，让 weight=1 的标题真正居中。 */
    fun navSpacer(c: Context): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(dp(c, 88), 1)
    }

    // ---------- 基础控件 ----------

    fun text(
        c: Context, s: String, size: Float = 14f, color: Int = TEXT,
        bold: Boolean = false, gravity: Int = Gravity.START
    ): TextView = TextView(c).apply {
        text = s
        setTextColor(color)
        setGravity(gravity)
        // 固定高度胶囊/按钮里去掉字体上下留白，文字垂直居中，不再整体偏上
        includeFontPadding = false
        // 全部文字统一过这一层：字号倍率 / 最小字号 / 真粗体 / 行距 /
        // 强制不透明高对比 / 自动补完整朗读描述。三种界面形态一次覆盖。
        A11y.styleText(this, size, bold)
    }

    /** 骨架占位：异步数据回来前显示「正在加载…」，别让用户以为没数据。 */
    fun loadingRow(c: Context, label: String = "正在加载…"): TextView =
        text(c, label, 12f, SUB, false, Gravity.CENTER).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, dp(c, 16), 0, dp(c, 16))
            layoutParams = lp
        }

    fun divider(c: Context): View = View(c).apply {
        setBackgroundColor(DIVIDER)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1)
        )
    }

    fun space(c: Context, h: Int): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(c, h)
        )
    }

    fun vertical(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun horizontal(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    fun scroll(c: Context, child: View): ScrollView = ScrollView(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        isFillViewport = true
        addView(child)
    }

    fun card(c: Context, pad: Int = 12): LinearLayout = vertical(c).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6))
        layoutParams = lp
        background = shape(c, surface, STROKE, 14, 1)
        setPadding(dp(c, pad), dp(c, pad), dp(c, pad), dp(c, pad))
        elevation = 0f
    }

    /** 4.0：真正按 dp 取圆角的圆角矩形（card / chip / input 共用）。 */
    fun shape(c: Context, fill: Int, stroke: Int = 0, radiusDp: Int = 14, strokeDp: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(c, strokeDp), stroke)
        }

    fun rounded(fill: Int, stroke: Int = 0, radiusDp: Int = 6, strokePx: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusDp * 3f
            if (strokePx > 0) setStroke(strokePx, stroke)
        }

    /** 渐变填充当作「渐变边框」：外层渐变 + 内层实色留出边框厚度。 */
    fun gradientFrame(c: Context, vararg colors: Int, inner: Int = surface, borderDp: Int = 3): LayerDrawable {
        val outer = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, colors
        ).apply { cornerRadius = dp(c, 8).toFloat() }
        val b = dp(c, borderDp)
        val innerD = GradientDrawable().apply {
            setColor(inner)
            cornerRadius = Math.max(0f, dp(c, 8) - b.toFloat())
        }
        return LayerDrawable(arrayOf(outer, innerD)).apply {
            setLayerInset(1, b, b, b, b)
        }
    }

    // ---------- 动画（老设备自动降级为静态） ----------

    private val main = Handler(Looper.getMainLooper())

    /** 整个 View 的 alpha 呼吸（仅用于独立的小控件，不要用在弹窗上）。 */
    fun blink(view: View, duration: Long = 1100L): ObjectAnimator? {
        if (!Anim.enabled) return null
        return ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.35f, 1f).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    /**
     * 「只有边框会闪」的弹窗骨架（v16 修正）：
     *   root = FrameLayout，背景 = 一整块渐变 drawable（唯一会呼吸的东西）
     *     └─ content = 不透明纯色 LinearLayout，四边留 borderDp 内边距
     *        → 把渐变中间完全遮住，只露外圈 = 边框
     *
     * 关键：root 高度是 WRAP_CONTENT，里面**没有任何 MATCH_PARENT 高的子 View**，
     * 所以卡片尺寸 = 内容 + 边框，不会撑满屏幕、不会贴顶。
     * 返回 Pair(root, 渐变 drawable)；闪烁对 drawable 改 alpha，root 与子 View 的 alpha 永远不变。
     */
    fun borderedBox(
        c: Context, innerColor: Int, vararg colors: Int, borderDp: Int = 3
    ): Pair<FrameLayout, GradientDrawable> {
        val radius = dp(c, 8).toFloat()
        val grad = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            cornerRadius = radius
        }
        val root = FrameLayout(c).apply {
            background = grad
        }
        val b = dp(c, borderDp)
        val content = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(innerColor)
                cornerRadius = Math.max(0f, radius - b.toFloat())
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(b, b, b, b) }
        }
        root.addView(content)
        root.tag = content
        return Pair(root, grad)
    }

    /** 弹窗骨架里的内容容器（往这里 addView）。 */
    fun boxContent(root: FrameLayout): LinearLayout = root.tag as LinearLayout

    /**
     * 只让「渐变边框」呼吸：定时改背景 drawable 的 alpha。
     * 不碰 root.alpha，也不碰任何子 View —— 标题、正文、加载条、代号全程常亮。
     * 用主线程定时而非 ValueAnimator，避免系统「动画缩放 0」把动画瞬间跑完。
     */
    fun blinkBorder(root: View, grad: GradientDrawable, duration: Long = 1300L): Handler? {
        val h = Handler(Looper.getMainLooper())
        val t0 = android.os.SystemClock.elapsedRealtime()
        var alive = true
        val tick = object : Runnable {
            override fun run() {
                if (!alive || !root.isAttachedToWindow) {
                    grad.alpha = 255
                    root.invalidate()
                    return
                }
                val t = (android.os.SystemClock.elapsedRealtime() - t0) % duration
                val phase = (t.toFloat() / duration.toFloat()) * 2.0 * Math.PI
                val wave = ((Math.sin(phase) + 1.0) / 2.0).toFloat()
                grad.alpha = (70 + 185 * wave).toInt()
                root.invalidate()
                h.postDelayed(this, 60L)
            }
        }
        h.post(tick)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                alive = false
                h.removeCallbacks(tick)
                grad.alpha = 255
                v.invalidate()
                v.removeOnAttachStateChangeListener(this)
            }
        })
        return h
    }

    /** v22：页面整体入场（淡入 + 轻微上移）。同一页 400ms 内重复调用只算一次。 */
    fun enterPage(root: View, ms: Long = 300L, token: String = "page") {
        if (!Anim.enabled || !Anim.shouldAnimate(root, token)) {
            root.alpha = 1f
            root.translationY = 0f
            return
        }
        root.alpha = 0f
        root.translationY = dp(root.context, 12).toFloat()
        root.animate().alpha(1f).translationY(0f).setDuration(ms)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    fun fadeIn(view: View, ms: Long = 320L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { view.alpha = 1f; end?.invoke(); return }
        view.animate().cancel()
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(ms)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction { end?.invoke() }.start()
    }

    /** 淡出 + 轻微缩小；用于所有提醒弹窗的自动渐出。 */
    fun fadeOut(view: View, ms: Long = 520L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { end?.invoke(); return }
        view.animate().cancel()
        view.animate()
            .alpha(0f).scaleX(0.94f).scaleY(0.94f)
            .setDuration(ms)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction { end?.invoke() }
            .start()
    }

    /** 新弹窗入场：轻微上移 + 由小到大 + 淡入，比整块从屏幕上方掉下来稳。 */
    fun popIn(view: View, fromDp: Int = 14, ms: Long = 220L) {
        if (!Anim.enabled) {
            view.alpha = 1f; view.translationY = 0f
            view.scaleX = 1f; view.scaleY = 1f
            return
        }
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = dp(view.context, fromDp).toFloat()
        view.scaleX = 0.96f; view.scaleY = 0.96f
        view.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(ms)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
            .withLayer()
            .start()
    }

    /** 底部面板入场：从下方滑上来并淡入（方向不能反）。 */
    fun slideUpIn(view: View, fromDp: Int = 48, ms: Long = 220L) {
        if (!Anim.enabled) { view.alpha = 1f; view.translationY = 0f; return }
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = dp(view.context, fromDp).toFloat()
        view.animate().alpha(1f).translationY(0f)
            .setDuration(ms)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.8f))
            .withLayer()
            .start()
    }

    /** 底部面板退场：向下滑出并淡出。 */
    fun slideDownOut(view: View, toDp: Int = 48, ms: Long = 150L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { end?.invoke(); return }
        view.animate().cancel()
        view.animate().alpha(0f).translationY(dp(view.context, toDp).toFloat())
            .setDuration(ms)
            .setInterpolator(android.view.animation.AccelerateInterpolator())
            .withEndAction { end?.invoke() }
            .start()
    }

    fun pop(view: View, delayMs: Long = 0L) {
        if (!Anim.enabled) { view.alpha = 1f; return }
        view.alpha = 0f
        view.translationY = dp(view.context, 14).toFloat()
        main.postDelayed({
            if (view.parent == null) { view.alpha = 1f; return@postDelayed }
            view.animate().alpha(1f).translationY(0f).setDuration(260L).start()
        }, delayMs)
    }

    /** 列表逐条错峰淡入：只在容器首次出现时播；之后内容刷新静态替换，不再闪一遍。 */
    fun stagger(container: LinearLayout, step: Long = 55L) {
        if (!Anim.enabled || !Anim.firstStagger(container)) {
            for (i in 0 until container.childCount) {
                val v = container.getChildAt(i)
                v.animate().cancel()
                v.alpha = 1f
                v.translationY = 0f
            }
            return
        }
        for (i in 0 until container.childCount) {
            pop(container.getChildAt(i), i.toLong() * step)
        }
    }

    /** 状态条：从上滑入并淡入。 */
    fun slideDownIn(view: View, ms: Long = 320L) {
        if (!Anim.enabled) { view.visibility = View.VISIBLE; view.alpha = 1f; return }
        view.visibility = View.VISIBLE
        view.alpha = 0f
        view.translationY = -dp(view.context, 24).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(ms).start()
    }

    /** 状态条：向上收起并渐出，结束后 GONE。 */
    fun collapseOut(view: View, ms: Long = 380L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { view.visibility = View.GONE; end?.invoke(); return }
        view.animate().alpha(0f).translationY(-dp(view.context, 24).toFloat())
            .setDuration(ms)
            .withEndAction {
                view.visibility = View.GONE
                view.alpha = 1f
                view.translationY = 0f
                end?.invoke()
            }.start()
    }

    /** 两帧交叉淡入淡出，用于轮播平滑换页。 */
    fun crossFade(from: View, to: View, ms: Long = 380L) {
        if (!Anim.enabled) { from.alpha = 0f; to.alpha = 1f; return }
        to.alpha = 0f
        from.animate().alpha(0f).setDuration(ms).start()
        to.animate().alpha(1f).setDuration(ms).start()
    }

    // ---------- 栏目通用组件 ----------

    fun section(c: Context, title: String): LinearLayout = sectionMore(c, title, "", null)

    /** 4.0 栏目标题：左侧蓝色竖条 + 18 号粗体 + 右侧「查看更多 ›」。 */
    fun sectionMore(c: Context, title: String, more: String = "", onMore: (() -> Unit)? = null): LinearLayout = horizontal(c).apply {
        val bar = View(c).apply {
            background = shape(c, accentFill, 0, 3)
            layoutParams = LinearLayout.LayoutParams(dp(c, 4), dp(c, 19))
        }
        addView(bar)
        val t = text(c, title, 18f, TEXT, true, Gravity.CENTER_VERTICAL)
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.setMargins(dp(c, 9), 0, 0, 0)
        t.layoutParams = lp
        addView(t)
        if (more.isNotBlank() && onMore != null) {
            addView(text(c, "$more ›", 12.5f, ACCENT, false, Gravity.CENTER_VERTICAL).apply {
                setPadding(dp(c, 8), dp(c, 6), 0, dp(c, 6))
                isClickable = true; isFocusable = true
                setOnClickListener { Motion.pop(this); onMore() }
                A11y.tag(this, "$more，双击展开")
            })
        }
        val lp2 = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp2.setMargins(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 8))
        layoutParams = lp2
    }

    fun actionRow(
        c: Context, onRefresh: () -> Unit, onMore: () -> Unit
    ): LinearLayout = horizontal(c).apply {
        val l = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        l.setMargins(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 10))

        val refresh = button(c, "↻  刷新") { onRefresh() }
        refresh.layoutParams = LinearLayout.LayoutParams(
            0, dp(c, 34), 1f
        ).apply { setMargins(0, 0, dp(c, 6), 0) }

        val more = button(c, "查看更多  ›") { onMore() }
        more.layoutParams = LinearLayout.LayoutParams(
            0, dp(c, 34), 1f
        ).apply { setMargins(dp(c, 6), 0, 0, 0) }

        val wrap = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = l
            addView(refresh)
            addView(more)
        }
        addView(wrap)
    }

    fun button(c: Context, label: String, onClick: () -> Unit): TextView =
        text(c, label, 13.5f, WHITE, true, Gravity.CENTER).apply {
            background = shape(c, accentFill, 0, 10)
            setPadding(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9))
            minHeight = dp(c, 38)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            // v22：全站按钮统一带回弹，点击反馈不再硬跳
            setOnClickListener { Motion.pop(this); onClick() }
        }

    /** 4.0 次级按钮：透明底 + 描边 + 主文字色。 */
    fun outlineButton(c: Context, label: String, onClick: () -> Unit): TextView =
        text(c, label, 13.5f, TEXT, false, Gravity.CENTER).apply {
            background = shape(c, 0x00000000, STROKE, 10, 1)
            setPadding(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9))
            minHeight = dp(c, 38)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { Motion.pop(this); onClick() }
        }

    /** 一条新闻：4.0 圆角描边卡片，左缩略图 + 右侧标题与来源，点击进入详情。 */
    fun newsRow(c: Context, e: Entry, onClick: (Entry) -> Unit): LinearLayout = horizontal(c).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(dp(c, 12), dp(c, 5), dp(c, 12), dp(c, 5))
        layoutParams = lp
        background = shape(c, surface, STROKE, 14, 1)
        setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12))
        A11y.tag(this, Talk.newsItem(0, 0, e.title, e.source, e.date))

        val thumb = ImageView(c).apply {
            layoutParams = LinearLayout.LayoutParams(dp(c, 58), dp(c, 58)).apply {
                setMargins(0, 0, dp(c, 12), 0)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = thumbPlaceholder(e.id)
            if (e.imageUrl.isNotBlank()) loadImage(e.imageUrl, this)
        }
        addView(thumb)

        val right = vertical(c).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(text(c, e.title, 15.5f, TEXT, true).apply { maxLines = 2 })
            val meta = if (e.breaking)
                "突发 · " + NewsSources.breakingSub(e) + " · " + e.source + "  ·  " + e.date
            else
                NewsSources.latestSub(e) + " · " + e.source + "  ·  " + e.date
            val m = text(c, meta, 11.5f, if (e.breaking) DANGER else SUB)
            val mlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            mlp.setMargins(0, dp(c, 6), 0, 0)
            m.layoutParams = mlp
            addView(m)
        }
        addView(right)

        setOnClickListener { Motion.clickOnce(this) { onClick(e) } }
    }

    fun thumbPlaceholder(seed: String): GradientDrawable {
        val n = (seed.hashCode() and 0x7FFFFFFF) % 4
        val pairs = arrayOf(
            intArrayOf(BRAND_DARK, PURPLE),
            intArrayOf(0xFF0F766E.toInt(), CYAN),
            intArrayOf(0xFFB45309.toInt(), AMBER),
            intArrayOf(0xFF334155.toInt(), 0xFF64748B.toInt())
        )
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, pairs[n]).apply {
            cornerRadius = 12f
        }
    }

    /** 轮播：两帧交叉淡入淡出 + 手指左右滑动；不引入 ViewPager2 / 图片库。 */
    fun carousel(c: Context, items: List<Entry>, onClick: (Entry) -> Unit): FrameLayout {
        val root = FrameLayout(c).apply {
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 192)
            )
            lp.setMargins(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8))
            layoutParams = lp
        }

        fun layer() = ImageView(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val layerA = layer()
        val layerB = layer()
        root.addView(layerA)
        root.addView(layerB)
        // v1.0 3.2：轮播图焦点文案写死
        if (items.isNotEmpty()) A11y.tag(root, Talk.carousel(1, items.size, items[0].title))

        val shade = View(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 118), Gravity.BOTTOM
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xCC000000.toInt(), 0x00000000)
            )
        }
        root.addView(shade)

        val caption = text(c, "", 19f, WHITE, true).apply {
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            lp.setMargins(dp(c, 12), 0, dp(c, 12), dp(c, 26))
            layoutParams = lp
            maxLines = 2
        }
        root.addView(caption)

        val dots = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            lp.setMargins(0, 0, 0, dp(c, 8))
            layoutParams = lp
        }
        root.addView(dots)

        if (items.isEmpty()) {
            caption.text = "暂无内容"
            layerA.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(BRAND_DARK, PURPLE)
            )
            return root
        }

        var index = 0
        var showingA = true

        fun paint(target: ImageView, i: Int) {
            val e = items[i]
            target.tag = ""
            target.setImageBitmap(null)
            target.background = thumbPlaceholder(e.id + i)
            if (e.imageUrl.isNotBlank()) loadImage(e.imageUrl, target)
        }

        fun paintDots(i: Int) {
            dots.removeAllViews()
            for (k in items.indices) {
                dots.addView(View(c).apply {
                    val lp = LinearLayout.LayoutParams(dp(c, 6), dp(c, 6))
                    lp.setMargins(dp(c, 3), 0, dp(c, 3), 0)
                    layoutParams = lp
                    background = rounded(if (k == i) WHITE else 0x66FFFFFF, 0, 3)
                })
            }
        }

        fun go(dir: Int) {
            if (items.size < 2) return
            val nextIdx = (index + dir + items.size) % items.size
            val from = if (showingA) layerA else layerB
            val to = if (showingA) layerB else layerA
            paint(to, nextIdx)
            caption.text = items[nextIdx].title
            paintDots(nextIdx)
            crossFade(from, to, 420L)
            showingA = !showingA
            index = nextIdx
        }

        paint(layerA, 0)
        layerA.alpha = 1f
        layerB.alpha = 0f
        caption.text = items[0].title
        paintDots(0)

        var tick: Runnable? = null
        fun restart() {
            tick?.let { main.removeCallbacks(it); main.postDelayed(it, 4200L) }
        }
        tick = object : Runnable {
            override fun run() {
                if (!root.isAttachedToWindow) return
                go(1)
                main.postDelayed(this, 4200L)
            }
        }
        if (Anim.enabled && items.size > 1) {
            tick?.let { main.postDelayed(it, 4200L) }
        }

        root.setOnClickListener { onClick(items[index]) }

        // 手动左右滑：横向位移超过 36dp 翻页，纵向仍交给 SwipeRefreshLayout 下拉
        var downX = 0f
        root.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.x; true }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX
                    if (Math.abs(dx) > dp(c, 36).toFloat()) {
                        go(if (dx < 0) 1 else -1)
                        restart()
                    } else {
                        v.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        return root
    }

    // ---------- 轻量图片加载（公开 https 图片；失败保留渐变占位） ----------

    private val imgClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
    private val imgCache = HashMap<String, Bitmap>()

    fun loadImage(url: String, target: ImageView) {
        if (!url.startsWith("https://", ignoreCase = true)) return
        imgCache[url]?.let { target.setImageBitmap(it); return }
        target.tag = url
        imgClient.newCall(Request.Builder().url(url).build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {}
            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) return
                    val stream = r.body?.byteStream() ?: return
                    val bmp = try { BitmapFactory.decodeStream(stream) } catch (_: Exception) { null }
                    if (bmp != null) {
                        imgCache[url] = bmp
                        val tag = url
                        main.post {
                            if (target.tag == tag) target.setImageBitmap(bmp)
                        }
                    }
                }
            }
        })
    }

    /** 加载内部 filesDir 里的自定义头像，失败交给默认款。 */
    fun loadLocal(path: String, target: ImageView): Boolean {
        if (path.isBlank()) return false
        val bmp = try { BitmapFactory.decodeFile(path) } catch (_: Exception) { null }
        if (bmp == null) return false
        target.setImageBitmap(bmp)
        return true
    }

    /** 把统一头像（自定义优先，否则内置动漫款）绑定到已有 ImageView，供抽屉等原地刷新。 */
    fun bindAvatar(v: ImageView, preset: Int) {
        if (!loadLocal(Prefs.avatarPath(), v)) {
            v.setImageBitmap(null)
            v.setImageResource(Account.avatarRes(preset))
        }
        v.background = null
    }

    /** 头像：优先自定义上传，否则用默认动漫款。账户页 / 我的 / 抽屉全部用这一套。 */
    fun avatarView(c: Context, sizeDp: Int, preset: Int): ImageView = ImageView(c).apply {
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
        scaleType = ImageView.ScaleType.CENTER_CROP
        bindAvatar(this, preset)
    }

    /** 找页面里第一个纵向 ScrollView（SwipeRefreshLayout 内的也算）。 */
    fun findScrollView(v: View?): ScrollView? {
        if (v == null) return null
        if (v is ScrollView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val hit = findScrollView(v.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }

    /**
     * 4.0.13：重建页面后恢复滚动位置。
     * 旧写法只在 post 里 scrollTo 一次，此时 setContentView 还没完成测量，scrollTo 会被
     * ScrollView 夹回 0，表现出来就是点按钮/改设置后页面跳回最上面。
     * 这里等宽高有效后再滚，并在布局稳定后补两次，防止子视图异步刷新把位置顶掉。
     */
    fun restoreScroll(root: View?, y: Int) {
        if (root == null || y <= 0) return
        val sv = findScrollView(root) ?: return
        fun canScroll(): Boolean {
            if (sv.height <= 0 || sv.childCount <= 0) return false
            val child = sv.getChildAt(0) ?: return false
            return child.height > 0
        }
        fun apply() {
            if (!canScroll()) return
            try { sv.scrollTo(0, y) } catch (_: Exception) { }
        }
        val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (!canScroll()) return
                apply()
                try { sv.viewTreeObserver.removeOnGlobalLayoutListener(this) } catch (_: Exception) { }
            }
        }
        sv.post {
            if (canScroll()) apply()
            else {
                try { sv.viewTreeObserver.addOnGlobalLayoutListener(listener) } catch (_: Exception) { }
            }
        }
        // 兼容测量/异步子项晚到：补两次，但仅在用户还没主动滚动时兜底。
        sv.postDelayed({ if (canScroll()) { try { sv.scrollTo(0, y) } catch (_: Exception) { } } }, 80L)
        sv.postDelayed({
            if (canScroll()) {
                val max = (sv.getChildAt(0).height - sv.height).coerceAtLeast(0)
                val target = y.coerceAtMost(max)
                // 只有仍停在顶部/明显偏离时才补，避免盖掉用户刚做的滚动
                if (sv.scrollY == 0 && target > 0) {
                    try { sv.scrollTo(0, target) } catch (_: Exception) { }
                }
            }
        }, 240L)
    }

    /** 老设备动画降级开关：系统「减少动画」或 API<21 时关闭。 */
    object Anim {
        var enabled: Boolean = true

        /** 同一 View、同一 token 400ms 内只播一次入场；重复调用直接静态落终态。 */
        private val lastEnter = java.util.WeakHashMap<View, Pair<String, Long>>()
        /** 列表容器首播过逐条动画后，内容刷新只静态显示，不再重放一遍。 */
        private val staggered = java.util.WeakHashMap<View, Long>()

        fun shouldAnimate(view: View, token: String): Boolean {
            val now = android.os.SystemClock.elapsedRealtime()
            val prev = lastEnter[view]
            lastEnter[view] = token to now
            if (prev != null && prev.first == token && now - prev.second < 400L) {
                view.animate().cancel()
                view.alpha = 1f
                view.translationY = 0f
                return false
            }
            return true
        }

        fun firstStagger(container: View): Boolean = synchronized(staggered) {
            if (staggered.containsKey(container)) false
            else { staggered[container] = android.os.SystemClock.elapsedRealtime(); true }
        }

        fun detect(c: Context) {
            enabled = android.os.Build.VERSION.SDK_INT >= 21 &&
                android.provider.Settings.Global.getFloat(
                    c.contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                ) > 0f && Prefs.animEnabled()
        }
    }
}
