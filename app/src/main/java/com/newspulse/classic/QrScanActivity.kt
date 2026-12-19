package com.newspulse.classic

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Camera
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * 4.0.12：QR 码反扫页（相机 + ZXing core，不引第三方扫码库）。
 * 只负责把二维码文本解出来并返回给 AccountActivity，由那边兑换继承码。
 */
class QrScanActivity : AppCompatActivity(), SurfaceHolder.Callback {

    companion object {
        const val REQ_CAMERA = 3101
        const val EXTRA_QR = "qr_text"
    }

    private val main = Handler(Looper.getMainLooper())
    private var camera: Camera? = null
    private var preview: SurfaceView? = null
    private var surfaceReady = false
    private var previewSize: Camera.Size? = null
    private var decoding = false
    private var done = false

    private val focusTick = object : Runnable {
        override fun run() {
            if (done) return
            try { camera?.autoFocus(null) } catch (_: Throwable) { }
            main.postDelayed(this, 1800L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            Dialogs.toast(this, "本机没有可用的相机，无法扫码")
            finish()
            return
        }
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        val bar = Ui.horizontal(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8))
        }
        bar.addView(Ui.text(c, "返回", 14f, Ui.WHITE, true, Gravity.CENTER).apply {
            background = Ui.shape(c, 0x22FFFFFF, 0x44FFFFFF, 10, 1)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8))
            isClickable = true; isFocusable = true
            contentDescription = "取消扫码并返回"
            setOnClickListener { finish() }
        })
        bar.addView(Ui.text(c, "扫描继承二维码", 17f, Ui.WHITE, true).apply {
            setPadding(Ui.dp(c, 14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        root.addView(bar)

        val frame = FrameLayout(c).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setBackgroundColor(Color.BLACK)
        }
        val sv = SurfaceView(c).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            holder.addCallback(this@QrScanActivity)
        }
        preview = sv
        frame.addView(sv)
        // 取景框提示（纯装饰，不拦触摸）
        frame.addView(View(c).apply {
            background = Ui.shape(c, 0x00000000, 0xCCFFFFFF.toInt(), 16, 2)
            layoutParams = FrameLayout.LayoutParams(Ui.dp(c, 230), Ui.dp(c, 230), Gravity.CENTER)
        })
        root.addView(frame)

        val tip = Ui.text(c, "将旧设备上「继承至另一部设备」弹出的二维码放入框内，自动识别。", 13f, 0xFFD1D5DB.toInt(), false, Gravity.CENTER).apply {
            setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 18))
        }
        root.addView(tip)
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            // 等 Surface 创建后再开预览
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        try { camera?.setPreviewCallback(null) } catch (_: Throwable) { }
        try { camera?.stopPreview() } catch (_: Throwable) { }
    }

    private fun openCamera() {
        if (camera != null || done) return
        val c = try {
            Camera.open()
        } catch (t: Throwable) {
            Dialogs.toast(this, "相机打开失败：" + (t.message ?: "未知错误"))
            finish()
            return
        }
        try {
            val p = c.parameters
            val size = pickPreview(p.supportedPreviewSizes)
            if (size != null) {
                p.setPreviewSize(size.width, size.height)
                previewSize = size
            }
            if (p.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true) {
                p.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            } else if (p.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_AUTO) == true) {
                p.focusMode = Camera.Parameters.FOCUS_MODE_AUTO
            }
            c.parameters = p
            val info = Camera.CameraInfo()
            Camera.getCameraInfo(Camera.CameraInfo.CAMERA_FACING_BACK, info)
            c.setDisplayOrientation(if (info.orientation == 0) 90 else info.orientation)
            camera = c
            val holder = preview?.holder ?: return
            c.setPreviewDisplay(holder)
            c.setPreviewCallback { data, _ ->
                if (done || decoding || data == null) return@setPreviewCallback
                val ps = previewSize ?: return@setPreviewCallback
                decoding = true
                val bytes = data.copyOf()
                val w = ps.width
                val h = ps.height
                Thread {
                    val text = decodeQr(bytes, w, h)
                    if (text != null) main.post { handleResult(text) }
                    else decoding = false
                }.start()
            }
            c.startPreview()
            main.postDelayed(focusTick, 1200L)
        } catch (t: Throwable) {
            Dialogs.toast(this, "相机预览失败：" + (t.message ?: "未知错误"))
            releaseCamera()
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun pickPreview(sizes: List<Camera.Size>?): Camera.Size? {
        if (sizes.isNullOrEmpty()) return null
        val target = 1280 * 720
        return sizes.minByOrNull { s ->
            val area = s.width * s.height
            kotlin.math.abs(area - target) + if (s.width > s.height) 0 else 10_000_000
        }
    }

    private fun decodeQr(data: ByteArray, w: Int, h: Int): String? {
        return try {
            val source = PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false)
            val bmp = BinaryBitmap(HybridBinarizer(source))
            val hints = mapOf<DecodeHintType, Any>(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true
            )
            val reader = MultiFormatReader()
            reader.setHints(hints)
            val result = reader.decodeWithState(bmp)
            result?.text
        } catch (_: Throwable) { null }
    }

    private fun handleResult(text: String) {
        if (done) return
        val code = DeviceInherit.extractCode(text)
        if (code == null) {
            decoding = false
            Dialogs.toast(this, "不是「拾闻」账号继承二维码")
            return
        }
        done = true
        try { camera?.setPreviewCallback(null) } catch (_: Throwable) { }
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_QR, code))
        finish()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (!ok) {
            Dialogs.toast(this, "需要相机权限才能扫描二维码")
            finish()
            return
        }
        if (surfaceReady) openCamera()
    }

    private fun releaseCamera() {
        main.removeCallbacks(focusTick)
        val c = camera
        camera = null
        try { c?.setPreviewCallback(null) } catch (_: Throwable) { }
        try { c?.stopPreview() } catch (_: Throwable) { }
        try { c?.release() } catch (_: Throwable) { }
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(focusTick)
        try { camera?.setPreviewCallback(null) } catch (_: Throwable) { }
        try { camera?.stopPreview() } catch (_: Throwable) { }
    }

    override fun onResume() {
        super.onResume()
        if (camera != null && surfaceReady) {
            try {
                camera?.setPreviewCallback { data, _ ->
                    if (done || decoding || data == null) return@setPreviewCallback
                    val ps = previewSize ?: return@setPreviewCallback
                    decoding = true
                    val bytes = data.copyOf(); val w = ps.width; val h = ps.height
                    Thread {
                        val text = decodeQr(bytes, w, h)
                        if (text != null) main.post { handleResult(text) } else decoding = false
                    }.start()
                }
                camera?.startPreview()
                main.postDelayed(focusTick, 1200L)
            } catch (_: Throwable) { }
        }
    }

    override fun onDestroy() {
        releaseCamera()
        super.onDestroy()
    }
}
