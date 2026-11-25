package com.newspulse.classic

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * v3.8.34：头像 / 墙纸大图预览。
 *
 * 以前只有 58dp 头像和 116dp 横幅，没有任何看大图的入口。这里用一张全屏黑色
 * 卡片显示：自定义上传的图走 BitmapFactory 结果，默认预设头像走资源 id，
 * 默认预设墙纸是渐变 drawable，直接铺满。点任意位置关闭。
 *
 * 不注册 Activity、不加权限、不改深浅主题；视障模式给完整朗读词。
 */
object MediaPreview {

    fun show(c: Context, which: String) {
        val title = if (which == "avatar") "头像大图" else "墙纸大图"
        val root = FrameLayout(c).apply {
            setBackgroundColor(Color.parseColor("#CC000000"))
        }
        val iv = ImageView(c).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val bmp = try {
                Account.customBitmap(which)
            } catch (ex: Exception) {
                null
            }
            if (bmp != null) {
                setImageBitmap(bmp)
            } else if (which == "avatar") {
                setImageResource(Account.avatarRes(Prefs.avatarPreset()))
            } else {
                background = Account.wallpaperDrawable(Prefs.wallpaperPreset())
            }
            contentDescription = title
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(iv)

        val bar = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#99000000"))
            val p = (14 * c.resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        bar.addView(TextView(c).apply {
            text = title
            textSize = 16f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(TextView(c).apply {
            text = "点击关闭"
            textSize = 12f
            setTextColor(Color.parseColor("#C3CAD8"))
        })
        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )
        root.addView(bar, lp)

        val dialog = AlertDialog.Builder(c)
            .setView(root)
            .setCancelable(true)
            .create()
        dialog.window?.setLayout(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        root.setOnClickListener {
            try {
                dialog.dismiss()
            } catch (ex: Exception) {
            }
        }
        dialog.show()
    }
}
