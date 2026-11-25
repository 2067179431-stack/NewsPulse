package com.newspulse.classic

import android.content.Context
import android.view.View
import org.json.JSONObject

/**
 * v0.1 草案：管理后台「先预览再发布」的客户端预览态。
 *
 * 关键约束：draft 只进内存，绝不写 pages_current / pages_backup / 本地快照。
 * 退出预览即恢复当前生效包；点「发布」是服务端把 draft 提升为 active 指针，
 * 客户端下一轮正常拉取才会落盘。预览失败也不影响线上页。
 *
 * v3.8.26：已合入主工程。
 */
object AdminPreview {

    private var draftJson: JSONObject? = null
    private var savedView: View? = null
    private var inPreview = false

    val isPreviewing: Boolean get() = inPreview

    /** 进入预览：拿草稿树在内存里渲染，挂到预览容器上。 */
    fun enter(c: Context, container: android.widget.FrameLayout, draft: String,
              env: PageRenderer.Env): Boolean {
        if (inPreview) return false
        return try {
            val j = JSONObject(draft)
            val v = PageRenderer.render(c, j, env) ?: return false
            savedView = if (container.childCount > 0) container.getChildAt(0) else null
            container.removeAllViews()
            container.addView(v)
            draftJson = j
            inPreview = true
            true
        } catch (e: Exception) {
            draftJson = null
            false
        }
    }

    /** 退出预览：恢复原 View，草稿丢弃，磁盘零写入。 */
    fun exit(container: android.widget.FrameLayout) {
        if (!inPreview) return
        container.removeAllViews()
        savedView?.let { container.addView(it) }
        savedView = null
        draftJson = null
        inPreview = false
    }

    /** 预览态下只读草稿，供后台「静态校验结果」面板展示，不参与生效。 */
    fun draft(): JSONObject? = if (inPreview) draftJson else null

    /** 预览不做任何放行：发布永远由服务端切 active 指针完成。 */
    fun note(): String = if (inPreview)
        "预览中：草稿仅在内存，未发布、未写入本机正式目录"
    else "当前为线上生效包"
}
