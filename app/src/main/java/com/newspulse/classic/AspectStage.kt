package com.newspulse.classic

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * 视频舞台 —— 按 VLC / Media3 的结构，职责只留一件：
 * **父容器永远 MATCH_PARENT、尺寸/边距一律不动，只改视频 View 的 LayoutParams。**
 *
 * 对照：
 *  - VLC「Set dimensions according to surface size」commit：不拿 window/decor
 *    尺寸做参考，删掉「改父容器 frame 尺寸」的代码，surface stub 加
 *    android:layout_gravity="center"。
 *  - VLC VideoHelper：onNewVideoLayout 回调驱动 updateVideoSurfaces()，
 *    BEST_FIT 算 dw/dh 后 videoView.setLayoutParams(lp)。
 *  - Media3 AspectRatioFrameLayout：RESIZE_MODE_FIT 缩小一边，容器自己管比例。
 *  - Android 官方：video surface 铺满容器，只有控制条吃 insets，画面层不碰。
 *
 * 因此本类：
 *  - 不重写 onMeasure/onLayout 去算居中（Gravity.CENTER 是唯一居中点）
 *  - 不加 translation、不猜 decor/content padding、不消费 WindowInsets
 *  - 用容器自己的实测 width/height（含 padding）算 FIT 尺寸，偶数化
 *  - 尺寸变化（转屏 / 权重变化 / onSizeChanged）自动重算一次
 *  - 左右安全边若启用，只加在本容器上且左右同值；Center 保证两侧剩余相等
 */
class AspectStage(c: Context) : FrameLayout(c) {

    private var videoRatio = 16f / 9f
    private var safeInset = 0
    var onRatioChanged: ((Float) -> Unit)? = null

    fun setAspectRatio(r: Float) {
        if (r <= 0f) return
        if (abs(videoRatio - r) < 0.001f) {
            relayout()
            return
        }
        videoRatio = r
        try { onRatioChanged?.invoke(r) } catch (_: Exception) { }
        relayout()
    }

    /** 左右各留同样宽度；0 表示取消。只作用于本容器，不动任何上级 View。 */
    fun setSafeInset(px: Int) {
        val v = maxOf(0, px)
        if (safeInset == v) return
        safeInset = v
        setPadding(v, 0, v, 0)   // 左 == 右，严格相等
        relayout()
    }

    fun safeInsetPx(): Int = safeInset

    /** 容器尺寸落定后（含转屏）自动重算，不依赖 post 时序碰运气。 */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) relayout()
    }

    /**
     * 唯一改尺寸的地方：给 tag="video_stage" 的视频 View 设
     * LayoutParams(vw, vh, Gravity.CENTER)。父容器自身尺寸永远不动。
     */
    fun relayout() {
        val tv = findViewWithTag<View>("video_stage") ?: return
        val availW = width - paddingLeft - paddingRight
        val availH = height - paddingTop - paddingBottom
        if (availW <= 0 || availH <= 0) return

        // FIT 优先按高度铺满（上下不留黑带）；超宽源才回退按宽度
        var vh = availH
        var vw = (availH * videoRatio).toInt()
        if (vw > availW) {
            vw = availW
            vh = (availW / videoRatio).toInt()
        }
        vw = (vw / 2) * 2
        vh = (vh / 2) * 2
        if (vw <= 0 || vh <= 0) return

        val cur = tv.layoutParams as? LayoutParams
        if (cur == null || cur.width != vw || cur.height != vh ||
            cur.gravity != Gravity.CENTER) {
            tv.layoutParams = LayoutParams(vw, vh, Gravity.CENTER)
        }
    }
}
