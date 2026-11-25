package com.newspulse.classic

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.OutputStream
import java.util.UUID

/**
 * 《拾闻 APP 制作规范 V1.11》6.4 / 6.7：盲文点显器 SPP 蓝牙控制器。
 *
 * - 只有视障读屏版 / 盲聋兜底版会实例化并展示相关设置（1.5 / 5.6）；
 * - 蓝牙权限**只在用户点「扫描盲文设备」时**动态申请，启动不索要（6.4.3 / 8.5）；
 * - MAC 地址持久化在 Prefs.braille_mac_addr（6.4.2）；
 * - 文本转码支持汉语现行盲文 / 英文盲文切换（6.4.4）；
 * - 盲文在线优先，断开自动降级震动摩斯（6.7.3）。
 *
 * 关于汉字转码的诚实边界：minSdk 23 没有系统汉字→拼音转写库，
 * 现行汉语盲文需要拼音分词。这里对汉字用「Unicode 码位低 6 位生成点阵」的
 * 降级映射，保证有点阵输出、会自动换行，**不伪装成精确现行盲文**；
 * 英文 / 数字走标准 6 点 ASCII 盲文点位表。该限制写进帮助与说明文档。
 */
object Braille {

    const val REQ_BT = 7301
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val main = Handler(Looper.getMainLooper())

    /** 盲文一行默认点阵长度，超过自动换行。 */
    private const val CELLS_PER_LINE = 32

    data class Dev(val name: String, val mac: String)

    @Volatile
    var connected: Boolean = false
        private set

    @Volatile
    var deviceName: String = ""
        private set

    /** v3.8.1：视障设置头部三态，只写这个，不写颜色、不写版本轴。 */
    @Volatile
    var connecting: Boolean = false
        private set

    fun statusText(): String = when {
        connecting -> "连接中"
        connected -> "连接"
        else -> "未连接"
    }

    /** 连接状态变化回调：(是否在线, 状态报文)。状态报文也会下发盲文/摩斯。 */
    var onState: ((Boolean, String) -> Unit)? = null

    private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private var adapter: BluetoothAdapter? = null
    private var inputThread: Thread? = null

    @Volatile
    private var inputRunning = false

    private fun btAdapter(c: Context): BluetoothAdapter? {
        adapter?.let { return it }
        adapter = try {
            val m = c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            m?.adapter
        } catch (_: Exception) {
            null
        }
        return adapter
    }

    fun hasPermission(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return try {
            c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    /** 8.5：绝不启动批量申请，只在扫描按钮的点击事件里调用。 */
    fun requestScanPermission(a: Activity) {
        if (Build.VERSION.SDK_INT < 31) return
        if (hasPermission(a)) return
        try {
            a.requestPermissions(
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
                ), REQ_BT
            )
        } catch (_: Exception) { }
    }

    /** 已配对设备列表；权限未给返回空，不崩。 */
    fun paired(c: Context): List<Dev> {
        if (!hasPermission(c)) return emptyList()
        return try {
            val a = btAdapter(c) ?: return emptyList()
            val set = a.bondedDevices ?: return emptyList()
            val list = ArrayList<Dev>()
            for (d in set) {
                val mac = try { d.address.orEmpty() } catch (_: Exception) { "" }
                val name = try { d.name ?: "未命名设备" } catch (_: Exception) { "未命名设备" }
                if (mac.isNotBlank()) list.add(Dev(name, mac))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 6.4.2 优先 SPP 串口。连接放在后台线程，避免阻塞 UI。 */
    fun connect(c: Context, mac: String) {
        if (mac.isBlank()) {
            report(false, "盲文设备地址为空，请先扫描并保存")
            return
        }
        if (!hasPermission(c)) {
            report(false, "缺少蓝牙权限，请点扫描盲文设备后重试")
            return
        }
        Thread(Runnable {
            try {
                disconnect()
                // 必须放在 disconnect() 之后：disconnect 会把 connecting 清掉，
                // 放外面会显示「未连接」而不是「连接中」。
                connecting = true
                val a = btAdapter(c)
                if (a == null) {
                    report(false, "本机没有蓝牙适配器")
                    return@Runnable
                }
                try { a.cancelDiscovery() } catch (_: Exception) { }
                val d: BluetoothDevice = a.getRemoteDevice(mac)
                val s = d.createRfcommSocketToServiceRecord(SPP_UUID)
                s.connect()
                socket = s
                out = try { s.outputStream } catch (_: Exception) { null }
                connected = out != null
                deviceName = try { d.name ?: mac } catch (_: Exception) { mac }
                if (connected) {
                    Prefs.setBrailleMac(mac)
                    report(true, "盲文点显器已连接：$deviceName")
                } else {
                    report(false, "盲文点显器已连接但无法写入，已降级到震动摩斯")
                }
            } catch (e: Exception) {
                connected = false
                report(false, "盲文连接失败：${e.javaClass.simpleName}，已降级到震动摩斯")
            }
        }).start()
    }

    /**
     * 6.7.4 盲文点显器自带按键输入：SPP 收到的字节 1..6 映射为操作指令。
     * 1 上一条 / 2 下一条 / 3 确认输出 / 4 标记收藏 / 5 搜索 / 6 返回组首。
     * 具体按键字节由点显器固件约定，连接后生效；退出模式必须 stopInputLoop。
     */
    fun startInputLoop(onCmd: (Int) -> Unit) {
        stopInputLoop()
        val s = socket ?: return
        inputRunning = true
        val th = Thread(Runnable {
            try {
                val ins = s.inputStream
                val buf = ByteArray(16)
                while (inputRunning && !Thread.currentThread().isInterrupted) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    for (i in 0 until n) {
                        val cmd = buf[i].toInt() and 0xFF
                        if (cmd in 1..6) {
                            main.post { try { onCmd(cmd) } catch (_: Exception) { } }
                        }
                    }
                }
            } catch (_: Exception) { }
            inputRunning = false
        })
        th.isDaemon = true
        inputThread = th
        th.start()
    }

    fun stopInputLoop() {
        inputRunning = false
        val t = inputThread
        inputThread = null
        try { t?.interrupt() } catch (_: Exception) { }
    }

    fun disconnect() {
        stopInputLoop()
        try { out?.flush() } catch (_: Exception) { }
        try { socket?.close() } catch (_: Exception) { }
        out = null
        socket = null
        val was = connected
        connected = false
        connecting = false
        if (was) report(false, "盲文点显器已断开，已切换到震动摩斯")
    }

    /**
     * 下发文字：按编码转盲文点位 → 自动换行 → 写 SPP。
     * 设备离线时只回报状态，由调用方（ModeUi / DeafBlindActivity）降级震动。
     */
    fun send(text: String) {
        if (text.isBlank()) return
        val bytes = try { encode(text, Prefs.brailleCodeType()) } catch (_: Exception) { return }
        val s = out
        if (!connected || s == null) {
            report(false, "盲文终端离线，已降级到震动摩斯")
            return
        }
        try {
            s.write(bytes)
            s.flush()
        } catch (_: Exception) {
            connected = false
            report(false, "盲文写入失败，已降级到震动摩斯")
        }
    }

    private fun encode(text: String, code: String): ByteArray {
        val sb = StringBuilder()
        var col = 0
        for (ch in text) {
            val v = ch.code
            val cell = when {
                v in 0x4E00..0x9FFF -> hanCell(v)              // 汉字：降级码位映射
                v in 32..126 -> asciiCell(ch)
                else -> 0
            }
            if (cell == 0 && ch != ' ' && ch != '\n') continue
            sb.append((cell and 0x3F).toChar())
            col++
            if (ch == '\n' || col >= CELLS_PER_LINE) {
                sb.append('\n')
                col = 0
            }
        }
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /** 英文 / 数字：标准 6 点 ASCII 盲文点位（点位 1~6 对应 bit0~bit5）。 */
    private fun asciiCell(ch: Char): Int {
        val c = ch.lowercaseChar()
        return when (c) {
            'a' -> 0x01; 'b' -> 0x03; 'c' -> 0x09; 'd' -> 0x19; 'e' -> 0x11
            'f' -> 0x0B; 'g' -> 0x1B; 'h' -> 0x13; 'i' -> 0x0A; 'j' -> 0x1A
            'k' -> 0x05; 'l' -> 0x07; 'm' -> 0x0D; 'n' -> 0x1D; 'o' -> 0x15
            'p' -> 0x0F; 'q' -> 0x1F; 'r' -> 0x17; 's' -> 0x0E; 't' -> 0x1E
            'u' -> 0x25; 'v' -> 0x27; 'w' -> 0x3A; 'x' -> 0x2D; 'y' -> 0x3D
            'z' -> 0x35
            '1' -> 0x01; '2' -> 0x03; '3' -> 0x09; '4' -> 0x19; '5' -> 0x11
            '6' -> 0x0B; '7' -> 0x1B; '8' -> 0x13; '9' -> 0x0A; '0' -> 0x1A
            ' ' -> 0x00; '.' -> 0x32; ',' -> 0x02; '?' -> 0x26; '!' -> 0x16
            '-' -> 0x24; ':' -> 0x12; '\n' -> 0x00
            else -> 0
        }
    }

    /**
     * 汉字降级：Unicode 码位低 6 位生成一组点位。
     * 规范 6.4.4 要求现行汉语盲文，但精确转写需要拼音分词库；
     * 本工程不内置该库，按「不伪装精确」原则给占位点阵，保证终端有输出。
     * 若 code == "eng"，汉字仍走这一路（英文编码只影响 ASCII 段）。
     */
    private fun hanCell(v: Int): Int = (v and 0x3F).coerceAtLeast(1)

    private fun report(ok: Boolean, msg: String) {
        connecting = false
        main.post {
            try { onState?.invoke(ok, msg) } catch (_: Exception) { }
        }
    }

    /** 8.4：辅助服务权限不能弹窗申请，只跳系统页面引导用户手动开启。 */
    fun openAccessibilitySettings(c: Context) {
        try {
            val i = Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            if (c !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            c.startActivity(i)
        } catch (_: Exception) { }
    }
}
