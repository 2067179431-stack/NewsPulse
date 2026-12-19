package com.newspulse.classic

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import java.io.File

/**
 * v3.8.29 更新与在线账号的统一流程。文案按定稿逐字保留，不擅自改写。
 *
 * 检查更新：  正在连接至伺服器… → 版本信息卡（当前/最新/更新内容） → 更新 / 本地更新 / 暂不更新
 * 点更新后：下载条 → 下载完成，正在安装… / 正在跳转至安装APK…
 * 连不上：    报错弹窗（橙）
 * 失败三档：  未能下载正确文件 / 网络错误 请本地更新 / 未知错误
 * 本地资源包：下载成功，正在应用 / 下载失败，已清除新安装
 * 在线账号：  正在连接至伺服器… → 连上就注册或登录 → 没连上走本地登录或注册 + 报错弹窗
 */
object UpdateFlow {

    const val MSG_CONNECT = "正在连接至伺服器..."
    const val MSG_CHECKING = "正在检查更新中"
    const val TITLE_NEW_APK = "发现新版本"
    const val TITLE_NEW_RES = "发现资源更新"
    const val TITLE_NONE = "未发现新版本"
    const val MSG_NONE = "暂无更新版本"
    const val MSG_DOWNLOAD = "正在下载..."
    const val MSG_OK_RES = "下载完成，正在安装..."
    const val MSG_OK_APK = "下载完成，正在跳转至安装APK..."
    const val MSG_LOCAL_OK = "下载成功，正在应用"
    const val MSG_LOCAL_FAIL = "下载失败，已清除新安装"
    const val FAIL_BADFILE = "下载失败，未能下载正确文件"
    const val FAIL_NETWORK = "下载失败，网络错误 请本地更新"
    const val FAIL_UNKNOWN = "下载失败，未知错误"

    private const val E_CONNECT = "9086"
    private const val E_BADFILE = "9087"
    private const val E_NETWORK = "9088"
    private const val E_UNKNOWN = "9089"

    /** v3.8.34：先「正在检查更新中」→ 看后台发没发新包 → 比对已装版本 → 才弹窗。 */
    fun check(a: Activity) {
        val h = ProgressCard.show(a, MSG_CHECKING,
            listOf("正在检查更新中，请稍候。",
                   "先看服务器后台有没有发新包，再比对当前已装版本。"))
        ServiceStatus.refresh(a, force = true) { snap ->
            if (!snap.checked || !snap.service) {
                h.finish("无法连接至在线服务", E_CONNECT,
                    listOf("请检查在线服务是否开启或被 DNS 拦截。", "也可以改用「本地更新」。"))
                return@refresh
            }
            val blocked = AppState.gateBlocked("在线检查更新", 3)
            if (blocked != null) {
                h.dismiss()
                ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "当前信号受限，检查更新暂不可用",
                    listOf(blocked, snap.signalNote, snap.serviceNote),
                    listOf("知道了" to { }))
                return@refresh
            }
            flushPending(a)
            OnlineService.checkUpdate(a) check@{ info ->
                if (info == null) {
                    h.finish("检查更新失败", E_UNKNOWN,
                        listOf("在线服务返回的内容无法识别。", "请稍后重试，或改用「本地更新」。"))
                    return@check
                }
                h.dismiss()
                when (info.state) {
                    "none" -> ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, TITLE_NONE,
                        listOf(MSG_NONE,
                               "当前版本：" + AppVer.DISPLAY,
                               "服务器最新版本：" +
                                   info.latest.ifBlank { AppVer.NAME }),
                        listOf("知道了" to { }))
                    "apk", "res" -> {
                        val title = if (info.state == "apk") TITLE_NEW_APK else TITLE_NEW_RES
                        UpdateDialogs.version(a, info,
                            onUpdate = { downloadAndInstall(a, info) },
                            onLocal = { local(a) }, title = title)
                    }
                    else -> ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, TITLE_NONE,
                        listOf(MSG_NONE, "当前版本：" + AppVer.DISPLAY),
                        listOf("知道了" to { }))
                }
            }
        }
    }

    /** 信息卡里点「更新」之后才走这里：下载条 → 安装 / 应用。 */
    private fun downloadAndInstall(a: Activity, info: OnlineService.UpdateInfo) {
        val h = ProgressCard.show(a, MSG_DOWNLOAD,
            listOf(
                if (info.kind == "apk") "本次为安装包更新。" else "本次为资源包更新。",
                "版本 ${info.ver}　大小 ${info.size} 字节",
                info.notes
            ), determinate = true)
        OnlineService.download(a, info, { p -> h.progress(p) }) dl@{ file, why ->
            if (file == null) {
                val msg = when (why) {
                    "badfile" -> FAIL_BADFILE
                    "network" -> FAIL_NETWORK
                    else -> FAIL_UNKNOWN
                }
                val code = when (why) {
                    "badfile" -> E_BADFILE
                    "network" -> E_NETWORK
                    else -> E_UNKNOWN
                }
                h.finish(msg, code, listOf("本次下载没有应用，原有配置保持不变。", "可以改用「本地更新」。"))
                return@dl
            }
            if (info.kind == "apk") {
                h.message(MSG_OK_APK)
                h.lines(listOf("安装包已下载完成，即将跳转系统安装界面。"))
                installApk(a, file)
            } else {
                h.message(MSG_OK_RES)
                h.lines(listOf("资源包已下载完成，正在校验并应用。"))
                val rep = ResPack.installBytes(a, file.readBytes())
                ResPack.present(a, rep)
            }
            h.dismiss()
        }
    }

    /** 「本地更新 / 本地资源包」：不连服务器，只从本机下载目录取包。 */
    fun local(a: Activity) {
        val h = ProgressCard.show(a, "正在读取本地资源包...",
            listOf("从本机下载目录查找 .zip 资源包，不连接在线服务。"))
        val packs = try { ResPack.localPacks(a) } catch (e: Exception) { emptyList() }
        if (packs.isEmpty()) {
            h.finish(MSG_LOCAL_FAIL, E_BADFILE,
                listOf("下载目录里没有可用的资源包。", "已清除本次新安装的临时文件。"))
            return
        }
        h.message(MSG_LOCAL_OK)
        h.lines(listOf("找到 ${packs.size} 个资源包，正在应用最新一个。"))
        val rep = try { ResPack.installLocal(a, packs.last()) } catch (e: Exception) {
            ResPack.Report(false, "应用失败", listOf(e.javaClass.simpleName))
        }
        if (!rep.ok) {
            clearTemp(a)
            h.finish(MSG_LOCAL_FAIL, E_BADFILE, rep.lines.take(3))
            return
        }
        ResPack.present(a, rep)
        h.dismiss()
    }

    private fun clearTemp(a: Activity) {
        try {
            File(a.cacheDir, "online_update.zip").delete()
            File(a.cacheDir, "update_check.apk").delete()
        } catch (e: Exception) { }
    }

    private fun installApk(a: Activity, f: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 &&
                !a.packageManager.canRequestPackageInstalls()) {
                val s = Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.packageName))
                s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                a.startActivity(s)
                ErrorDialogs.show(a, E_UNKNOWN, "需要开启安装权限",
                    "请在「安装未知应用」里允许本应用，然后重新点「更新」。")
                return
            }
            val uri: Uri = if (Build.VERSION.SDK_INT >= 24) {
                androidx.core.content.FileProvider.getUriForFile(
                    a, a.packageName + ".fileprovider", f)
            } else {
                Uri.fromFile(f)
            }
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            a.startActivity(i)
        } catch (e: Exception) {
            ErrorDialogs.show(a, E_UNKNOWN, "无法打开安装包",
                "请到下载目录手动安装已下载的 APK。")
        }
    }

    /**
     * 登录 / 注册：先看能不能进在线服务，能进就在线注册或登录；
     * 没连上走本地登录或注册，并出 9085 报错弹窗。
     * onDone(true) 表示已经写好了登录态，调用方只管刷页面。
     */
    fun account(a: Activity, account: String, register: Boolean,
                onDone: (online: Boolean) -> Unit) {
        val h = ProgressCard.show(a, MSG_CONNECT,
            listOf("正在检测在线服务是否可用。", "连上后会自动优先使用在线登录或注册。"))
        ServiceStatus.refresh(a, force = true) { snap ->
            if (!snap.checked || !snap.service) {
                h.finish("无法登录至在线服务", ErrorDialogs.E_LOGIN,
                    listOf("请检查在线服务是否开启或被 DNS 拦截。",
                        "本次已改用本地账号，功能不受影响。"))
                PendingUpload.mark(a, account)
                onDone(false)
                return@refresh
            }
            val blocked = AppState.gateBlocked(
                if (register) "在线账号注册" else "在线账号登录", 2)
            if (blocked != null) {
                h.dismiss()
                ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "当前信号受限，在线账号暂不可用",
                    listOf(blocked, snap.signalNote, "本次可先使用本地账号，信号恢复后会自动同步。"),
                    listOf("知道了" to { }))
                PendingUpload.mark(a, account)
                onDone(false)
                return@refresh
            }
            h.message("正在登录至在线服务")
            flushPending(a)
            OnlineService.auth(a, register, account) auth@{ r ->
                if (!r.ok) {
                    if (r.note.isNotBlank() && (r.note.contains("信号") || r.note.contains("在线服务"))) {
                        h.dismiss()
                        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "在线账号登录受限",
                            listOf(r.note, snap.signalNote),
                            listOf("知道了" to { }))
                    } else {
                        h.finish("无法登录至在线服务", ErrorDialogs.E_LOGIN,
                            listOf("请检查在线服务是否开启或被 DNS 拦截。",
                                "本次已改用本地账号，功能不受影响。"))
                    }
                    onDone(false)
                    return@auth
                }
                Prefs.setOnlineLoggedIn(true)
                Prefs.setOnlineToken(r.token)
                val shownAccount = r.account.trim().takeUnless { it.equals("user", true) }.orEmpty().ifBlank { account }
                Prefs.setOnlineAccount(shownAccount)
                if (Prefs.displayNick().isBlank()) Prefs.setDisplayNick(shownAccount)
                Prefs.setNick(account.ifBlank { shownAccount })
                if (Prefs.accName().isBlank()) Prefs.setAccName(account)
                if (Prefs.accAccount().isBlank()) Prefs.setAccAccount(
                    "NP" + (100000 + (account.hashCode() and 0x7FFFFFFF) % 900000).toString()
                )
                Prefs.setLoggedIn(true)
                h.dismiss()
                onDone(true)
            }
        }
    }

    /** 账号信息页「登录至在线服务」入口：先确认，再走同一条连接流程。 */
    fun loginEntry(a: Activity, onDone: (Boolean) -> Unit) {
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, SessionText.UPLOAD_TITLE,
            listOf(
                SessionText.UPLOAD_BODY,
                SessionText.UPLOAD_NOTE1,
                SessionText.UPLOAD_NOTE2
            ),
            listOf(SessionText.UPLOAD_OK to {
                val nick = Prefs.accName().ifBlank { Account.displayName() }
                account(a, nick, false) { ok ->
                    if (!ok) localAccount(a, nick)
                    onDone(ok)
                }
            }, SessionText.UPLOAD_CANCEL to { }))
    }

    /** 「仅使用本地账号」入口：跳过在线探测，直接在本机写登录态。 */
    fun localOnly(a: Activity?, account: String) {
        localAccount(a, account)
    }

    private fun localAccount(a: Activity?, account: String) {
        if (a != null) PendingUpload.mark(a, account)
        Prefs.setOnlineLoggedIn(false)
        Prefs.setOnlineToken("")
        Prefs.setOnlineAccount("")
        Prefs.setNick(account)
        if (Prefs.accName().isBlank()) Prefs.setAccName(account)
        if (Prefs.accAccount().isBlank()) Prefs.setAccAccount(
            "NP" + (100000 + (account.hashCode() and 0x7FFFFFFF) % 900000).toString()
        )
        Prefs.setLoggedIn(true)
    }

    /** 本地账号在下一次连上服务器时自动上传为在线账号（服务端按账号幂等建档）。 */
    private fun flushPending(a: Activity) {
        flushPendingAny(a)
    }

    /**
     * 4.0.4：本地账号已登录，若在线服务可达就把本地资料自动上传为在线账号。
     * 失败不丢待办，重新 mark，下次重连继续补传。
     */
    fun syncLocalAccount(c: android.content.Context, onDone: (Boolean) -> Unit = {}) {
        // 已主动退出登录时不再自动上传或顶回在线态
        if (!Prefs.isLoggedIn()) { onDone(false); return }
        val pending = PendingUpload.take(c)
        val n = (pending ?: Prefs.accName().ifBlank { Prefs.nickname() }).trim()
        if (n.isEmpty()) { onDone(false); return }
        if (AppState.gateBlocked("在线资料同步", 2) != null) {
            PendingUpload.mark(c, n)
            onDone(false)
            return
        }
        OnlineService.auth(c, true, n) { r ->
            if (r.ok) {
                Prefs.setOnlineLoggedIn(true)
                Prefs.setOnlineToken(r.token)
                val shown = r.account.trim().takeUnless { it.equals("user", true) }.orEmpty().ifBlank { n }
                Prefs.setOnlineAccount(shown)
                Prefs.setLoggedIn(true)
                val nick = Prefs.displayNick().ifBlank { Prefs.nickname() }.ifBlank { shown }
                OnlineService.syncProfile(c, nick) { _ -> onDone(true) }
            } else {
                PendingUpload.mark(c, n)
                onDone(false)
            }
        }
    }

    /** 掉线重连恢复时调用：补传本地账号、补传未同步的编号修改。 */
    fun flushPendingAny(c: android.content.Context) {
        syncLocalAccount(c) { }
        val no = PendingSync.takeRename(c)
        if (no != null) {
            OnlineService.rename(c, no) { r ->
                if (r.ok) PendingSync.clearRename(c) else PendingSync.markRename(c, no)
            }
        }
    }
}
