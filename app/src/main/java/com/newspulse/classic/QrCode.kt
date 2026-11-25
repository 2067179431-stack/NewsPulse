package com.newspulse.classic

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 真·二维码生成（v22 修「二维码无法使用」）。
 *
 * 旧版 Totp.qrPattern() 只是按密钥 hash 画的黑白格示意，任何验证器都扫不出来，
 * 所以绑定页等于没有二维码。这里用 ZXing core 把 otpauth:// URI 编成标准 QR 码：
 * 纯 Java、无相机权限、无 UI 依赖，minSdk 23 可用；二维码永远白底黑块，保证可扫。
 *
 * 生成失败（内容过长等极端情况）返回 null，界面退回转而用 Base32 密钥手动添加。
 */
object QrCode {

    fun bitmap(content: String, sizePx: Int): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf<EncodeHintType, Any>(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1
            )
            val matrix = QRCodeWriter().encode(
                content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints
            )
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val row = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            bmp.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
            bmp
        } catch (_: Exception) {
            null
        }
    }
}
