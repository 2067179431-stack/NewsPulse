package com.newspulse.classic

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 4.0.5：本地运行日志 + 崩溃记录。
 *
 * 目的很实在：闪退到底出在哪，光靠用户描述定位不了。
 *  - 所有关键动作（播放、切源、登录、抓取）写一行中文日志，测试模式可直接看；
 *  - 未捕获异常在崩溃前落盘，带上当时正在播放的地址、当前页面；
 *  - 日志超过 512KB 自动滚一份，不会把用户存储写爆；
 *  - 支持导出到「下载」目录，方便把原版日志发出来排查。
 *
 * 日志只存本机，不上传；里面不写密码、不写 token。
 */
object DebugLog {

    private const val MAX_BYTES = 512 * 1024L
    private const val FILE_NAME = "shiwen.log"

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.CHINA)
    private val lock = Any()

    @Volatile private var dir: File? = null
    @Volatile var lastContext: String = ""

    fun install(app: Context) {
        dir = File(app.filesDir, "logs").apply { if (!exists()) mkdirs() }
        // 上次进程如果是「正在播放」时没的，基本就是播放崩了：记下是哪个源、哪个内核
        try {
            val playing = Prefs.raw("np_playing")
            if (playing.isNotBlank()) {
                raw("LAST_PLAY " + playing)
                if (playing.startsWith("vlc|")) {
                    Prefs.putRaw("np_vlc_bad", playing.removePrefix("vlc|"))
                    raw("MARK_VLC_BAD " + playing.removePrefix("vlc|"))
                }
                Prefs.putRaw("np_playing", "")
            }
        } catch (_: Throwable) { }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                e(t.name + " 未捕获异常", "页面/上下文：" + lastContext.ifBlank { "未知" }, e)
                raw("CRASH thread=" + t.name + " msg=" + (e.message ?: e.javaClass.name))
            } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
        i("APP", "启动 " + AppVer.LINE + " · Android " + Build.VERSION.RELEASE +
            " · " + Build.MANUFACTURER + " " + Build.MODEL)
    }

    /** 记录「现在在干什么」，崩溃时一起带出去。 */
    fun context(what: String) {
        lastContext = what
        raw("CTX " + what)
    }

    fun i(tag: String, msg: String) = raw("I/$tag $msg")

    fun w(tag: String, msg: String) = raw("W/$tag $msg")

    fun e(tag: String, msg: String, t: Throwable? = null) {
        raw("E/$tag $msg" + (t?.let { " :: " + it.javaClass.simpleName + ": " + it.message } ?: ""))
        t?.stackTraceToString()?.lineSequence()?.take(40)?.forEach { raw("    at " + it.trim()) }
    }

    @Synchronized
    fun raw(line: String) {
        val d = dir ?: return
        try {
            val f = File(d, FILE_NAME)
            if (f.exists() && f.length() > MAX_BYTES) {
                val old = File(d, "shiwen.prev.log")
                if (old.exists()) old.delete()
                f.renameTo(old)
            }
            f.appendText(fmt.format(Date()) + " " + line + "\n")
        } catch (_: Throwable) { }
    }

    fun read(): String {
        val d = dir ?: return ""
        val sb = StringBuilder()
        val prev = File(d, "shiwen.prev.log")
        if (prev.exists()) sb.append(prev.readText())
        val cur = File(d, FILE_NAME)
        if (cur.exists()) sb.append(cur.readText())
        return if (sb.isEmpty()) "还没有日志。" else sb.toString()
    }

    /**
     * 中文摘要版：只保留人能看懂的「做了什么 / 出了什么错」，
     * 把堆栈和内部标记折叠掉，给普通用户看这一份。
     */
    fun readChinese(): String {
        val all = read()
        if (all.isBlank()) return "还没有日志。"
        val out = StringBuilder()
        all.lineSequence().forEach { line ->
            when {
                line.contains("I/APP") || line.contains("I/PLAY") || line.contains("I/NET") ||
                    line.contains("I/SRC") || line.contains("I/ACC") || line.contains("W/") ||
                    line.contains("E/") || line.contains("CRASH") || line.contains("CTX") -> {
                    val body = line.substringAfter(" ", line).trim()
                    if (!body.startsWith("at ") && !body.startsWith("    at")) out.append(body).append('\n')
                }
            }
        }
        return if (out.isEmpty()) "最近没有需要关注的事件。" else out.toString()
    }

    fun sizeText(): String {
        val d = dir ?: return "—"
        val a = File(d, FILE_NAME).let { if (it.exists()) it.length() else 0L }
        val b = File(d, "shiwen.prev.log").let { if (it.exists()) it.length() else 0L }
        return ((a + b) / 1024).toString() + " KB"
    }

    fun clear() {
        val d = dir ?: return
        File(d, FILE_NAME).delete()
        File(d, "shiwen.prev.log").delete()
        i("APP", "日志已清空")
    }

    /** 导出到「下载/拾闻日志」目录，返回给人看的路径或 null。 */
    fun export(c: Context, rawVersion: Boolean): String? {
        val text = if (rawVersion) read() else readChinese()
        val name = "拾闻日志_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date()) +
            if (rawVersion) "_原版.txt" else "_中文.txt"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/拾闻日志")
                }
                val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                c.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                "下载/拾闻日志/$name"
            } else {
                val d = File(c.getExternalFilesDir(null) ?: c.filesDir, "拾闻日志")
                if (!d.exists()) d.mkdirs()
                val f = File(d, name)
                f.writeText(text)
                f.absolutePath
            }
        } catch (t: Throwable) {
            e("LOG", "导出日志失败", t)
            null
        }
    }
}