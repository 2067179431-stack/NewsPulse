package com.newspulse.classic

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import java.nio.charset.Charset

/**
 * 4.0.12：NFC 读卡 / 写卡页。
 *  - action=read：读入写入过 `newspulse://inherit?code=...` 的 NFC 卡并返回继承码
 *  - action=write：把旧设备的一次性继承 URI 写入空白 NDEF 卡 / 标签
 */
class NfcTransferActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ACTION = "nfc_action"
        const val ACTION_READ = "read"
        const val ACTION_WRITE = "write"
        const val EXTRA_PAYLOAD = "nfc_payload"
        const val EXTRA_CODE = "nfc_code"
    }

    private val main = Handler(Looper.getMainLooper())
    private var adapter: NfcAdapter? = null
    private var mode = ACTION_READ
    private var payload = ""
    private var handled = false
    private var statusView: android.widget.TextView? = null
    private var pendingIntent: PendingIntent? = null
    private var nfcSettingsOpened = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.applyNight(this)
        mode = intent.getStringExtra(EXTRA_ACTION).orEmpty().ifBlank { ACTION_READ }
        payload = intent.getStringExtra(EXTRA_PAYLOAD).orEmpty()
        val c = this as Context
        val root = Ui.vertical(c).apply {
            setBackgroundColor(Ui.pageBg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(V4.topBar(c, if (mode == ACTION_WRITE) "写入 NFC 卡" else "NFC 读卡登录", { finish() }))
        val body = Ui.vertical(c).apply {
            setPadding(Ui.dp(c, 18), Ui.dp(c, 22), Ui.dp(c, 18), Ui.dp(c, 18))
        }
        val card = V4.card(c, 16)
        card.addView(Ui.text(c, if (mode == ACTION_WRITE) "写入继承信息" else "读取 NFC 卡", 19f, Ui.TEXT, true))
        card.addView(Ui.text(c,
            if (mode == ACTION_WRITE)
                "请将空白或可重写的 NFC 卡 / 标签贴近手机背面 NFC 感应区。写入后，新设备用「NFC 读卡登录」即可继承此账号。"
            else
                "请将旧设备写入过账号继承信息的 NFC 卡贴近手机背面 NFC 感应区。需要先连接在线服务；读卡成功后可为新设备设置 4~6 位数字登录密码。",
            13f, Ui.SUB).apply { setPadding(0, Ui.dp(c, 8), 0, 0); setLineSpacing(0f, 1.35f) })
        val st = Ui.text(c, "等待 NFC 卡片…", 13f, Ui.BRAND_TEXT, true, Gravity.CENTER).apply {
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 10))
        }
        statusView = st
        card.addView(st)
        body.addView(card)
        body.addView(V4.outlineButton(c, "取消") { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 46)
            ).apply { setMargins(0, Ui.dp(c, 14), 0, 0) }
        })
        root.addView(body)
        setContentView(root)

        adapter = try { NfcAdapter.getDefaultAdapter(this) } catch (_: Throwable) { null }
        if (adapter == null) {
            statusView?.text = "本机没有 NFC 硬件，无法使用 NFC 读卡 / 写卡。"
            statusView?.setTextColor(Ui.DANGER)
            return
        }
        pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, NfcTransferActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            // 4.0.13：Android 12+ 的 NFC 前台调度要求 PendingIntent 可被系统写入 Tag 数据，
            // 用 FLAG_IMMUTABLE 会在 enableForegroundDispatch 抛异常导致贴卡完全没反应。
            when {
                Build.VERSION.SDK_INT >= 31 ->
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                Build.VERSION.SDK_INT >= 23 ->
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                else -> PendingIntent.FLAG_UPDATE_CURRENT
            }
        )
    }

    override fun onResume() {
        super.onResume()
        val ad = adapter ?: return
        if (!ad.isEnabled) {
            statusView?.text = "NFC 未开启，请先在系统设置中开启 NFC。"
            statusView?.setTextColor(Ui.WARN)
            if (!nfcSettingsOpened) {
                nfcSettingsOpened = true
                try {
                    startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                } catch (_: Exception) { }
            }
            return
        }
        statusView?.text = "等待 NFC 卡片…"
        statusView?.setTextColor(Ui.BRAND_TEXT)
        try {
            val filters = arrayOf(
                IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED),
                IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED),
                IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED)
            )
            val techLists = arrayOf(
                arrayOf(Ndef::class.java.name),
                arrayOf(NdefFormatable::class.java.name)
            )
            ad.enableForegroundDispatch(this, pendingIntent, filters, techLists)
        } catch (_: Throwable) { }
    }

    override fun onPause() {
        try { adapter?.disableForegroundDispatch(this) } catch (_: Throwable) { }
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (handled) return
        handleTag(intent)
    }

    @Suppress("DEPRECATION")
    private fun handleTag(intent: Intent) {
        val tag: Tag? = try { intent.getParcelableExtra(NfcAdapter.EXTRA_TAG) } catch (_: Throwable) { null }
        if (tag == null) {
            setStatus("未检测到 NFC 卡片，请重新贴近感应区。", Ui.WARN)
            return
        }
        if (mode == ACTION_WRITE) writeTag(tag) else readTag(tag)
    }

    private fun setStatus(text: String, color: Int) {
        main.post {
            statusView?.text = text
            statusView?.setTextColor(color)
        }
    }

    private fun fail(text: String) {
        handled = false
        setStatus(text, Ui.DANGER)
        Dialogs.toast(this, text)
    }

    private fun readTag(tag: Tag) {
        val code = try {
            val ndef = Ndef.get(tag)
            val msg: NdefMessage? = if (ndef != null) {
                ndef.connect()
                try { ndef.ndefMessage ?: ndef.cachedNdefMessage } finally { try { ndef.close() } catch (_: Throwable) { } }
            } else {
                null
            }
            if (msg == null) null else {
                var found: String? = null
                for (rec in msg.records) {
                    val candidates = ArrayList<String>()
                    try { rec.toUri()?.toString()?.let { candidates.add(it) } } catch (_: Throwable) { }
                    try {
                        if (rec.tnf == NdefRecord.TNF_WELL_KNOWN && rec.type.contentEquals(NdefRecord.RTD_TEXT)) {
                            val p = rec.payload
                            if (p != null && p.isNotEmpty()) {
                                val status = p[0].toInt() and 0xFF
                                val langLen = status and 0x3F
                                if (1 + langLen <= p.size) {
                                    val enc = if ((status and 0x80) != 0) "UTF-8" else "UTF-16"
                                    candidates.add(String(p, 1 + langLen, p.size - 1 - langLen, Charset.forName(enc)))
                                }
                            }
                        }
                    } catch (_: Throwable) { }
                    try { candidates.add(String(rec.payload ?: ByteArray(0), Charsets.UTF_8)) } catch (_: Throwable) { }
                    for (t in candidates) {
                        val c = DeviceInherit.extractCode(t)
                        if (c != null) { found = c; break }
                    }
                    if (found != null) break
                }
                found
            }
        } catch (t: Throwable) {
            fail("读取 NFC 卡失败：" + (t.message ?: "卡片不可读"))
            return
        }
        if (code.isNullOrBlank()) {
            fail("这张 NFC 卡里没有「拾闻」账号继承信息")
            return
        }
        handled = true
        setStatus("已读到继承信息，正在验证…", Ui.OK)
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_CODE, code))
        finish()
    }

    private fun writeTag(tag: Tag) {
        val data = payload.trim()
        if (data.isEmpty()) {
            fail("没有可写入的继承信息，请先在账户页生成二维码")
            return
        }
        try {
            val msg = NdefMessage(NdefRecord.createUri(data))
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                try {
                    if (!ndef.isWritable) {
                        fail("这张 NFC 卡是只读的，无法写入")
                        return
                    }
                    if (ndef.maxSize > 0 && ndef.maxSize < msg.toByteArray().size) {
                        fail("这张 NFC 卡容量不足，无法写入")
                        return
                    }
                    ndef.writeNdefMessage(msg)
                } finally { try { ndef.close() } catch (_: Throwable) { } }
            } else {
                val fmt = NdefFormatable.get(tag)
                if (fmt == null) {
                    fail("这张 NFC 卡不支持 NDEF，无法写入")
                    return
                }
                fmt.connect()
                try { fmt.format(msg) } finally { try { fmt.close() } catch (_: Throwable) { } }
            }
            handled = true
            setStatus("已写入 NFC 卡，可用于新设备继承此账号。", Ui.OK)
            Dialogs.toast(this, "已写入 NFC 卡")
            setResult(Activity.RESULT_OK)
            finish()
        } catch (t: Throwable) {
            fail("写入 NFC 卡失败：" + (t.message ?: "卡片不可写"))
        }
    }
}
