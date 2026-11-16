package com.newspulse.classic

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
    const val BRAND = 0xFF4F46E5.toInt()
    const val BRAND_DARK = 0xFF3730A3.toInt()
    const val PURPLE = 0xFF7C3AED.toInt()
    const val CYAN = 0xFF22D3EE.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()   // 恒白：品牌栏文字、测试模式黑页、弹窗标题
    const val BLACK = 0xFF000000.toInt()
    const val PANEL = 0xFF12141C.toInt()

    /** 纯深色模式开关。开启后所有程序化界面都是深色，不只是 XML 布局。 */
    var night: Boolean = false

    // 动态调色板：夜间 = 纯深色，日间 = 原来的 6~9 观感
    val TEXT: Int get() = if (night) 0xFFF3F4F6.toInt() else 0xFF20222B.toInt()
    val SUB: Int get() = if (night) 0xFF9CA3AF.toInt() else 0xFF6B7280.toInt()
    val DIVIDER: Int get() = if (night) 0xFF2A2F3A.toInt() else 0xFFE3E6EF.toInt()
    val WINDOW: Int get() = if (night) 0xFF08090C.toInt() else 0xFFF2F3F7.toInt()
    val surface: Int get() = if (night) 0xFF141821.toInt() else 0xFFFFFFFF.toInt()
    val chip: Int get() = if (night) 0xFF1C2333.toInt() else 0xFFEDEFFF.toInt()
    val shade: Int get() = if (night) 0xFF0D1017.toInt() else 0xFFF2F3F7.toInt()

    fun applyNight(c: Context) { night = Prefs.isNight() }

    fun dp(c: Context, v: Int): Int =
        (v * c.resources.displayMetrics.density + 0.5f).toInt()

    // ---------- 基础控件 ----------

    fun text(
        c: Context, s: String, size: Float = 14f, color: Int = TEXT,
        bold: Boolean = false, gravity: Int = Gravity.START
    ): TextView = TextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
        setGravity(gravity)
        if (bold) paint.isFakeBoldText = true
        setLineSpacing(dp(c, 3).toFloat(), 1f)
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
        background = rounded(surface, 0, 6)
        setPadding(dp(c, pad), dp(c, pad), dp(c, pad), dp(c, pad))
        elevation = dp(c, 1).toFloat()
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

    fun fadeIn(view: View, ms: Long = 320L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { view.alpha = 1f; end?.invoke(); return }
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(ms).withEndAction { end?.invoke() }.start()
    }

    /** 淡出 + 轻微缩小；用于所有提醒弹窗的自动渐出。 */
    fun fadeOut(view: View, ms: Long = 520L, end: (() -> Unit)? = null) {
        if (!Anim.enabled) { end?.invoke(); return }
        view.animate()
            .alpha(0f).scaleX(0.94f).scaleY(0.94f)
            .setDuration(ms)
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

    /** 列表逐条错峰淡入：所有资料刷新都走这个，不再硬切。 */
    fun stagger(container: LinearLayout, step: Long = 55L) {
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

    fun section(c: Context, title: String): LinearLayout = horizontal(c).apply {
        val bar = View(c).apply {
            setBackgroundColor(BRAND)
            layoutParams = LinearLayout.LayoutParams(dp(c, 3), dp(c, 18))
        }
        addView(bar)
        val t = text(c, title, 16f, TEXT, true)
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        lp.setMargins(dp(c, 8), 0, 0, 0)
        t.layoutParams = lp
        addView(t)
        val lp2 = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp2.setMargins(0, dp(c, 12), 0, dp(c, 6))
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
        text(c, label, 13f, BRAND, true, Gravity.CENTER).apply {
            background = rounded(chip, BRAND, 6, dp(c, 1))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** 一条新闻：左缩略图 + 右侧两行标题与来源，点击进入详情。 */
    fun newsRow(c: Context, e: Entry, onClick: (Entry) -> Unit): LinearLayout = horizontal(c).apply {
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.setMargins(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6))
        layoutParams = lp
        background = rounded(surface, 0, 6)
        setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10))
        elevation = dp(c, 1).toFloat()

        val thumb = ImageView(c).apply {
            layoutParams = LinearLayout.LayoutParams(dp(c, 62), dp(c, 52))
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = thumbPlaceholder(e.id)
            if (e.imageUrl.isNotBlank()) loadImage(e.imageUrl, this)
        }
        addView(thumb)

        val right = vertical(c).apply {
            val rlp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            rlp.setMargins(dp(c, 10), 0, 0, 0)
            layoutParams = rlp
            addView(text(c, e.title, 14f, TEXT, true))
            val meta = "${e.source}  ·  ${e.date}"
            val m = text(c, meta, 11f, SUB)
            val mlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            mlp.setMargins(0, dp(c, 4), 0, 0)
            m.layoutParams = mlp
            addView(m)
            if (e.summary.isNotBlank()) {
                val s = text(c, e.summary, 11f, SUB)
                s.maxLines = 2
                addView(s)
            }
        }
        addView(right)

        setOnClickListener { onClick(e) }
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
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 170)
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

        val shade = View(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(c, 74), Gravity.BOTTOM
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xCC000000.toInt(), 0x00000000)
            )
        }
        root.addView(shade)

        val caption = text(c, "", 15f, WHITE, true).apply {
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

    /** 加载内部 filesDir 里的自定义图片（头像 / 墙纸），失败保留默认渐变。 */
    fun loadLocal(path: String, target: ImageView): Boolean {
        if (path.isBlank()) return false
        val bmp = try { BitmapFactory.decodeFile(path) } catch (_: Exception) { null }
        if (bmp == null) return false
        target.setImageBitmap(bmp)
        return true
    }

    /** 头像圆图：优先自定义上传，否则用默认款。 */
    fun avatarView(c: Context, sizeDp: Int, preset: Int): ImageView = ImageView(c).apply {
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
        scaleType = ImageView.ScaleType.CENTER_CROP
        if (!loadLocal(Prefs.avatarPath(), this)) {
            setImageResource(Account.avatarRes(preset))
        }
        // 自定义上传由 loadLocal 直接 setImageBitmap，这里不能清掉它
        background = null
    }

    /** 墙纸横幅：优先自定义上传，否则用默认款。 */
    fun wallpaperView(c: Context, heightDp: Int, preset: Int): ImageView = ImageView(c).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(c, heightDp)
        )
        scaleType = ImageView.ScaleType.CENTER_CROP
        if (!loadLocal(Prefs.wallpaperPath(), this)) {
            background = Account.wallpaperDrawable(preset)
        }
    }

    /** 老设备动画降级开关：系统「减少动画」或 API<21 时关闭。 */
    object Anim {
        var enabled: Boolean = true
        fun detect(c: Context) {
            enabled = android.os.Build.VERSION.SDK_INT >= 21 &&
                android.provider.Settings.Global.getFloat(
                    c.contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
                ) > 0f
        }
    }
}
