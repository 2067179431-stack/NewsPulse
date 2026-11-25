package com.newspulse.classic

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 标准 TOTP（RFC 6238）：SHA1 / 6 位 / 30 秒一步。
 * 只用 Android 与 Java 标准库，不引 zxing / commons-codec / BouncyCastle，
 * minSdk 23 也能跑（Base64 用 android.util.Base64，不用 java.util.Base64）。
 */
object Totp {

    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val STEP_SECONDS = 30L
    private const val DIGITS = 6

    fun newSecret(): String {
        val bytes = ByteArray(20)
        SecureRandom().nextBytes(bytes)
        return base32Encode(bytes)
    }

    fun base32Encode(bytes: ByteArray): String {
        val sb = StringBuilder()
        var buffer = 0
        var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun base32Decode(s: String): ByteArray {
        val clean = s.uppercase().replace(" ", "").replace("=", "")
        val out = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            val idx = ALPHABET.indexOf(ch)
            if (idx < 0) continue
            buffer = (buffer shl 5) or idx
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    fun codeAt(secret: String, timeMillis: Long): String {
        val key = try { base32Decode(secret) } catch (_: Exception) { return "------" }
        if (key.isEmpty()) return "------"
        val counter = timeMillis / 1000L / STEP_SECONDS
        val msg = ByteBuffer.allocate(8).putLong(counter).array()
        val hash = try {
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(key, "HmacSHA1"))
            mac.doFinal(msg)
        } catch (_: Exception) { return "------" }
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val n = binary % 1_000_000
        return n.toString().padStart(DIGITS, '0')
    }

    fun current(secret: String): String = codeAt(secret, System.currentTimeMillis())

    /** 剩余秒数：配合 30 秒倒计时环。 */
    fun remainingSeconds(): Int {
        val sec = System.currentTimeMillis() / 1000L
        return (STEP_SECONDS - (sec % STEP_SECONDS)).toInt()
    }

    fun progress(): Float = 1f - remainingSeconds().toFloat() / STEP_SECONDS.toFloat()

    /** 允许前后各一步的时钟漂移。 */
    fun verify(secret: String, input: String): Boolean {
        val code = input.trim()
        if (code.length != DIGITS || !code.all { it.isDigit() }) return false
        val now = System.currentTimeMillis()
        for (delta in longArrayOf(-(STEP_SECONDS * 1000L), 0L, STEP_SECONDS * 1000L)) {
            if (codeAt(secret, now + delta) == code) return true
        }
        return false
    }

    fun otpauthUri(secret: String, name: String): String {
        // v22：昵称可能是中文 / 带空格，URI 里的 label 必须转义，
        // 否则部分验证器（Google / Microsoft Authenticator）解析失败，扫码等于白扫。
        val n = try {
            java.net.URLEncoder.encode(name.ifBlank { "Guest" }, "UTF-8")
        } catch (_: Exception) {
            "Guest"
        }
        val issuer = "NewsPulseClassic"
        return "otpauth://totp/$issuer:$n" +
            "?secret=$secret&issuer=$issuer&algorithm=SHA1&digits=6&period=30"
    }

    fun newRecoveryCodes(): List<String> {
        val rnd = SecureRandom()
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (0 until 8).map {
            val half = { (0 until 4).map { chars[rnd.nextInt(chars.length)] }.joinToString("") }
            "${half()}-${half()}"
        }
    }

    /**
     * 二维码示意矩阵：按密钥 hash 生成确定性黑白格 + 三个定位角。
     * 说明：这是**界面示意**，不是可扫描的真二维码；真绑定请用上方 Base32 密钥
     * 或 otpauth:// 链接在验证器里手动添加。不引第三方二维码库，保证老设备可编译。
     */
    fun qrPattern(secret: String, size: Int = 25): Array<BooleanArray> {
        val seed = try {
            MessageDigest.getInstance("SHA-256").digest(secret.toByteArray())
        } catch (_: Exception) { ByteArray(32) }
        val grid = Array(size) { BooleanArray(size) }
        for (y in 0 until size) {
            for (x in 0 until size) {
                val b = seed[(y * size + x) % seed.size].toInt() and 0xFF
                grid[y][x] = ((b xor (x * 7 + y * 13)) and 1) == 1
            }
        }
        fun finder(ox: Int, oy: Int) {
            for (y in 0 until 7) for (x in 0 until 7) {
                if (ox + x >= size || oy + y >= size) continue
                val edge = x == 0 || y == 0 || x == 6 || y == 6
                val core = x in 2..4 && y in 2..4
                grid[oy + y][ox + x] = edge || core
            }
            // 定位角外侧留一圈空白
            for (y in -1..7) for (x in -1..7) {
                val px = ox + x; val py = oy + y
                if (px in 0 until size && py in 0 until size && (x == -1 || y == -1 || x == 7 || y == 7))
                    grid[py][px] = false
            }
        }
        finder(0, 0); finder(size - 7, 0); finder(0, size - 7)
        return grid
    }
}
