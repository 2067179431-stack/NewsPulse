package com.newspulse.classic

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 本地资源包更新 —— v3.3 真实现，不再是「选完弹一句未接入」。
 *
 * 能改（装完 APK 后仍可热更）：新闻源 / 直播源 / 视频源 / 在线服务器地址 /
 * EPG 节目单 / 文案覆盖 / 皮肤色覆盖。这些全部走 SharedPreferences。
 * 不能改：原生代码、权限、四大组件 —— Android 不允许，涉及这些必须走安装包更新。
 *
 * 包结构（zip）：
 *   manifest.json         必填：package / res_version / min_app / files{名→sha256}
 *   news_sources.json     可选：数组，每项 name + url
 *   live_sources.json     可选：数组，每项 name + url + kind(audio|video)
 *   video_sources.json    可选：数组，每项 name + url
 *   epg.json              可选：{ now, next,全天:[{time,title}] }
 *   strings.json          可选：{ key: 新文案 }
 *   theme.json            可选：{ brand, accent, pageBg } → #AARRGGBB
 *   server.json           可选：{ url }
 *
 * 校验：包名、最低应用版本、主应用禁止降级、逐文件 SHA-256 完整性、JSON 结构。
 * 版本规则（v3.8.4）：升级任意放行；降级只允许回到「历史三个版本」或
 * 「已标记的重要稳定版本」；主应用程序（APK）永不降级。
 * 说明：这是**完整性校验**不是证书签名。证书签名需要在线服务下发公钥，未接入。
 * 应用前整份备份，失败不落盘；已应用可一键回滚或回退到历史版本。
 */
object ResPack {

    const val REQ_PICK = 7102
    const val REQ_APK = 7103
    private const val PKG = "com.newspulse.classic"

    /** 资源包版本自己的序列从 1 开始；>=3 的是 v3.3 示例包误写进来的旧标记。 */
    private const val HISTORY_KEEP = 3     // 只保留历史三个版本
    private const val STABLE_KEEP = 6      // 重要稳定版本多留几份
    private const val BASELINE_VER = "0.0.0"

    private val ALLOWED = setOf(
        "manifest.json", "news_sources.json", "live_sources.json",
        "video_sources.json", "epg.json", "strings.json", "theme.json", "server.json"
    )

    data class Report(
        val ok: Boolean,
        val title: String,
        val lines: List<String>,
        val version: String = ""
    )

    // ================================================================
    // 一、入口
    // ================================================================

    fun pick(a: Activity) {
        try {
            // v3.8.6：以前把 MIME 限死成 application/zip，
            // 很多国产 ROM 的 DocumentsUI 把 .zip 识别成别的 MIME 或直接不给，
            // 结果「系统根本扫描不出来这个压缩包」。现在完全不过滤，
            // 选错文件由 installBytes 给明确回执，不靠系统 MIME 猜。
            val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            a.startActivityForResult(i, REQ_PICK)
        } catch (_: Exception) {
            NoteBar.show(a, "本机没有可用的文件选择器，请用「从下载目录直接选包」")
        }
    }

    // ================================================================
    // 一·B、应用内下载目录直选（v3.8.6）
    // 系统文件选择器扫不出来、或第三方上传工具不给传时，走这条路：
    // 应用自己读目录、自己列文件、自己解包，不经过任何系统扫描。
    // ================================================================

    data class LocalPack(val name: String, val path: String, val size: Long)

    private fun packDirs(a: Activity): List<File> {
        val out = mutableListOf<File>()
        // 应用私有外部下载目录：无需任何存储权限，示例包就生成在这里
        a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { out.add(it) }
        // 手机公共「下载」目录：能读就一起列，读不到不算错误
        try {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?.let { out.add(it) }
        } catch (_: Exception) { }
        return out
    }

    fun packDirText(a: Activity): List<String> = packDirs(a).map {
        "可放包目录：" + it.absolutePath
    }

    /** 只列 .zip 资源包；.apk 仍走系统选择器（避免 file:// 暴露问题）。 */
    fun localPacks(a: Activity): List<LocalPack> {
        val seen = HashSet<String>()
        val out = mutableListOf<LocalPack>()
        for (d in packDirs(a)) {
            val fs = try { d.listFiles() } catch (_: Exception) { null } ?: continue
            for (f in fs) {
                if (!f.isFile) continue
                if (!f.name.lowercase().endsWith(".zip")) continue
                val key = f.absolutePath
                if (!seen.add(key)) continue
                out.add(LocalPack(f.name, key, f.length()))
            }
        }
        out.sortByDescending { p -> try { File(p.path).lastModified() } catch (_: Exception) { 0L } }
        return out.take(12)
    }

    fun installLocal(a: Activity, p: LocalPack): Report = try {
        installBytes(a, File(p.path).readBytes())
    } catch (e: Exception) {
        Report(false, "读取资源包失败",
            listOf(e.javaClass.simpleName, "请确认文件完整，且是未解压的 .zip 整包。"))
    }

    /** 自绘列表：列目录里的 .zip，点一个直接装，不弹系统选择器。 */
    fun showLocalPicker(a: Activity) {
        val packs = localPacks(a)
        val lines = packDirText(a) + listOf(
            "不要解压，直接把 .zip 整包放进上面任一目录即可。",
            "也可以点测试模式「生成示例资源包到下载目录」先造一个。")
        if (packs.isEmpty()) {
            ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "从下载目录直接选包",
                lines + listOf("当前目录里还没有 .zip 资源包。"),
                listOf("知道了" to { }))
            return
        }
        val acts: List<Pair<String, () -> Unit>> = packs.map { p ->
            val label = p.name + "（" + (p.size / 1024L).coerceAtLeast(1L) + " KB）"
            label to {
                val rep = installLocal(a, p)
                present(a, rep)
            }
        }
        ChoiceCard.show(a, SelfCheck.LEVEL_BLUE, "从下载目录直接选包",
            lines + listOf("共找到 " + packs.size + " 个 .zip，点一个立即校验并应用。"),
            acts + listOf("取消" to { }))
    }

    /** 供 Activity.onActivityResult 调用，返回 true 表示已消费。 */
    fun onResult(a: Activity, req: Int, result: Int, data: android.content.Intent?): Boolean {
        if (req == REQ_APK) {
            if (result == Activity.RESULT_OK) {
                val uri = data?.data ?: return true
                present(a, installApk(a, uri))
            }
            return true
        }
        if (req != REQ_PICK) return false
        if (result != Activity.RESULT_OK) return true
        val uri = data?.data ?: return true
        val rep = install(a, uri)
        present(a, rep)
        return true
    }

    /** v3.8.4：安装包更新真动作 —— 读 APK 版本，低于当前主应用一律拒绝。 */
    fun pickApk(a: Activity) {
        try {
            val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = "*/*"   // 不过滤，安装包由 installApk 读版本自行判定
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            a.startActivityForResult(i, REQ_APK)
        } catch (_: Exception) {
            NoteBar.show(a, "本机没有可用的文件选择器")
        }
    }

    private fun installApk(a: Activity, uri: Uri): Report {
        return try {
            val tmp = File(a.cacheDir, "update_check.apk")
            val input = a.contentResolver.openInputStream(uri)
            if (input == null) return Report(false, "读取安装包失败",
                listOf("无法打开所选文件，请重新选择 APK。"))
            input.use { src -> FileOutputStream(tmp).use { dst -> src.copyTo(dst) } }
            val pi = a.packageManager.getPackageArchiveInfo(tmp.absolutePath, 0)
            val apkVer = pi?.versionName.orEmpty()
            if (apkVer.isBlank()) return Report(false, "无法识别安装包版本",
                listOf("所选文件不是有效的 APK，或版本信息缺失。"))
            // 主应用程序不允许降级：只允许装等于或高于当前版本的新 APK。
            if (cmp(apkVer, AppVer.NAME) < 0) return Report(false, "主应用程序不允许降级",
                listOf("当前 ${AppVer.NAME}，所选安装包 $apkVer",
                    "主应用程序只能升级，不能回退。",
                    "配置回退请使用「回退到历史版本」，那只动资源包配置，不动 APK。"))
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            a.startActivity(i)
            Report(true, "已转系统安装", listOf(
                "安装包 $apkVer 不低于当前 ${AppVer.NAME}，允许安装",
                "请在系统安装界面确认；安装完成前本应用不会关闭。"))
        } catch (e: Exception) {
            Report(false, "安装包更新失败", listOf(e.javaClass.simpleName))
        }
    }

    fun install(a: Activity, uri: Uri): Report {
        // 必须是 block body：表达式体（= try {...}）里不允许 return。
        // v3.4 编译报的 "Returns are not allowed for functions with expression body" 就是这里。
        return try {
            val bytes = a.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null) Report(false, "读取失败",
                listOf("无法打开所选文件，请重新选择。"))
            else installBytes(a, bytes)
        } catch (e: Exception) {
            Report(false, "读取失败",
                listOf("资源包读取异常：${e.javaClass.simpleName}",
                    "请选原始 .zip 整包，不要解压后选里面的散文件。"))
        }
    }

    // ================================================================
    // 二、解包 + 校验
    // ================================================================

    fun installBytes(a: Activity, zip: ByteArray): Report {
        val files = HashMap<String, ByteArray>()
        try {
            ZipInputStream(zip.inputStream()).use { z ->
                while (true) {
                    val e: ZipEntry = z.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    if (name.contains("..") || e.name.contains("..")) {
                        return Report(false, "校验未通过", listOf("包名含非法路径，已拒绝。"))
                    }
                    if (name.isBlank() || e.isDirectory) continue
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = z.read(tmp)
                        if (n < 0) break
                        total += n
                        if (total > 4 * 1024 * 1024) {
                            return Report(false, "校验未通过", listOf("单个文件超过 4MB，已拒绝。"))
                        }
                        buf.write(tmp, 0, n)
                    }
                    if (ALLOWED.contains(name)) files[name] = buf.toByteArray()
                }
            }
        } catch (e: Exception) {
            return Report(false, "不是有效的资源包", listOf(
                "zip 解压失败：${e.javaClass.simpleName}",
                "请选原始 .zip 整包，不要解压后选里面的 manifest.json 等散文件。",
                "安装包 APK 请用「选择安装包更新」，不要走资源包入口。"))
        }

        val manifestBytes = files["manifest.json"]
            ?: return Report(false, "缺少 manifest.json", listOf("资源包根目录必须有 manifest.json。"))
        val mf = try {
            JSONObject(String(manifestBytes, Charsets.UTF_8))
        } catch (_: Exception) {
            return Report(false, "manifest 解析失败", listOf("manifest.json 不是合法 JSON。"))
        }

        val lines = mutableListOf<String>()
        val pkg = mf.optString("package", "")
        if (pkg != PKG) return Report(false, "包名不匹配",
            listOf("期望 $PKG，实际 ${pkg.ifBlank { "（空）" }}", "这个包不是给拾闻用的，已拒绝。"))
        lines.add("包名：$PKG ✓")

        val minApp = mf.optString("min_app", "")
        if (minApp.isNotBlank() && cmp(minApp, AppVer.NAME) > 0)
            return Report(false, "应用版本过低",
                listOf("资源包要求应用 ≥ $minApp，当前 ${AppVer.NAME}", "请先安装新版本 APK。"))

        // v3.8.4：主应用程序永不降级。资源包不得指定更低的主应用版本，
        // 也不得携带降级指令；资源包本来就只能改配置，改不了 APK。
        val wantApp = mf.optString("app_version", "")
        if (wantApp.isNotBlank() && cmp(wantApp, AppVer.NAME) < 0)
            return Report(false, "资源包不能降级主应用程序",
                listOf("包内指定主应用 $wantApp，当前 ${AppVer.NAME}",
                    "主应用程序不允许降级，只允许回退资源包配置。"))
        if (mf.optBoolean("downgrade_app", false))
            return Report(false, "资源包不能降级主应用程序",
                listOf("包内带有 downgrade_app 指令，已拒绝。",
                    "主应用程序不允许降级，只允许回退资源包配置。"))

        val ver = mf.optString("res_version", "")
        if (ver.isBlank()) return Report(false, "缺少 res_version", listOf("manifest.json 必须写 res_version。"))

        // v3.8.4 根因修复：旧版示例包把 res_version 误写成 3.3.1（和 App 版本
        // 混在一个数字空间），导致之后所有 1.x 资源包都被当成「版本回退」拒掉。
        // 这里一次性清掉旧标记，已生效的配置一律保留。
        var oldVer = Prefs.resVersion()
        if (isLegacyResVer(oldVer)) {
            Prefs.setResVersion("")
            lines.add("已清理旧版资源版本标记 $oldVer（配置保持不变）")
            oldVer = ""
        }

        if (oldVer.isNotBlank() && cmp(ver, oldVer) < 0) {
            // 降级：只准回到「历史三个版本」或「已标记的重要稳定版本」。
            if (!canDowngrade(ver)) {
                return Report(false, "不允许降级到这个版本",
                    listOf("当前 $oldVer，所选 $ver",
                        "仅允许回退到历史三个版本，或已标记的重要稳定版本。") +
                        downgradeOptions() +
                        listOf("在测试模式点「回退到历史版本」即可一键恢复，不需要重新找包。"))
            }
            lines.add("资源版本：$ver（从 $oldVer 回退到历史版本）✓")
        } else {
            lines.add("资源版本：$ver${if (oldVer.isBlank()) "" else "（原 $oldVer）"} ✓")
        }

        // 逐文件 SHA-256 完整性校验
        val hashes = mf.optJSONObject("files")
            ?: return Report(false, "缺少 files 清单", listOf("manifest.json 必须列出 files 及每个文件的 sha256。"))
        val keys = hashes.keys()
        var checked = 0
        while (keys.hasNext()) {
            val name = keys.next()
            val want = hashes.optString(name, "").lowercase()
            val actual = files[name]?.let { sha256(it) }
            if (actual == null || want.isBlank() || actual != want) {
                return Report(false, "完整性校验失败",
                    listOf("文件：$name", "清单值：${want.take(12).ifBlank { "（空）" }}",
                        "实际值：${actual?.take(12) ?: "（缺失）"}", "包被改动或清单不对，已拒绝，未写入任何配置。"))
            }
            checked++
        }
        if (checked == 0) return Report(false, "files 清单为空", listOf("没有校验到任何文件。"))
        lines.add("完整性：$checked 个文件 SHA-256 全部匹配 ✓")

        // 结构校验
        for (name in files.keys) {
            if (name == "manifest.json") continue
            val err = structureCheck(name, files[name]!!)
            if (err != null) return Report(false, "结构校验失败", listOf("文件：$name", err, "未写入任何配置。"))
        }
        lines.add("结构：$checked 个文件 JSON 结构合法 ✓")

        // ============================================================
        // 三、备份 → 写入 → 生效（全部校验通过后才动 Prefs）
        // ============================================================
        val backup = snapshot()
        try {
            var applied = 0
            files["news_sources.json"]?.let { Prefs.setSources(String(it, Charsets.UTF_8)); applied++ }
            files["live_sources.json"]?.let { Prefs.setLiveSources(String(it, Charsets.UTF_8)); applied++ }
            files["video_sources.json"]?.let { Prefs.setVideoSources(String(it, Charsets.UTF_8)); applied++ }
            files["epg.json"]?.let { Prefs.setEpg(String(it, Charsets.UTF_8)); applied++ }
            files["strings.json"]?.let { Prefs.setStringsOverride(String(it, Charsets.UTF_8)); applied++ }
            files["theme.json"]?.let { Prefs.setThemeOverride(String(it, Charsets.UTF_8)); applied++ }
            files["server.json"]?.let {
                val u = JSONObject(String(it, Charsets.UTF_8)).optString("url", "")
                if (u.isNotBlank()) { Prefs.setServerUrl(u); applied++ }
            }
            if (applied == 0) return Report(false, "没有可应用的内容",
                listOf("包里只有 manifest.json，没有可热更的配置文件。"))

            Prefs.setResBackup(backup)
            Prefs.setResVersion(ver)
            Prefs.setResName(mf.optString("name", "资源包 $ver"))
            Prefs.bumpConfigRevision()
            Ui.reloadOverrides()          // 皮肤即时生效
            Res.reload()                  // 文案覆盖即时生效
            lines.add("已写入 $applied 项配置 ✓")
            lines.add("配置版本：#${Prefs.configRevision()}，就地生效，无需重装 APK")
            lines.add("已备份旧配置，可在测试模式一键回滚")
            // v3.8.4：把「应用后的这份配置」记进历史，供以后按规则回退。
            recordHistory(ver, mf.optString("name", "资源包 $ver"))
        } catch (e: Exception) {
            restore(backup)
            return Report(false, "应用失败，已回滚",
                listOf("写入时异常：${e.javaClass.simpleName}", "旧配置已原样恢复，未留下半成品。"))
        }

        recheck(a)
        return Report(true, "资源包已应用", lines, ver)
    }

    // ================================================================
    // 四、应用后：重跑一次轻量自检（不弹初始化框、不跳页）
    // ================================================================

    private fun recheck(a: Activity) {
        try {
            SelfCheck.check(a) { r ->
                AppState.applyResult(r)
                val msg = "自检已重跑：网络 ${if (r.networkOk) "OK" else "离线"}" +
                    " · 内网端点 ${if (r.intranetOk) "可达" else "不可达"}"
                // check 的回调可能在工作线程，View 操作必须回主线程
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (!a.isFinishing && !a.isDestroyed) {
                        NoteBar.show(a, msg)
                        A11y.announce(null, msg)
                    }
                }
            }
        } catch (_: Exception) { /* 自检失败不影响已写入的配置 */ }
    }

    fun present(a: Activity, rep: Report) {
        val msg = rep.lines.joinToString(" · ")
        NoteBar.show(a, "${rep.title}：$msg")
        A11y.announce(null, "${rep.title}。$msg")
        // 卡片反馈：成功绿、失败橙，沿用五档模板
        NoticeCard.show(a,
            if (rep.ok) SelfCheck.LEVEL_GREEN else SelfCheck.LEVEL_ORANGE,
            rep.title, rep.lines.take(5),
            if (rep.ok) "RES-OK" else "RES-FAIL") { }
    }

    // ================================================================
    // 五、备份 / 回滚
    // ================================================================

    private val KEYS = listOf(
        "sources", "live_sources", "video_sources", "epg",
        "res_strings", "res_theme", "server_url"
    )

    private fun snapshot(): String = JSONObject().apply {
        KEYS.forEach { put(it, raw(it)) }
    }.toString()

    private fun raw(key: String): String = try {
        Prefs.raw(key)
    } catch (_: Exception) { "" }

    private fun restore(backup: String) {
        try {
            // 空串代表「出厂稳定基线」：把资源包能改的配置全部清空。
            val o = if (backup.isBlank()) JSONObject() else JSONObject(backup)
            KEYS.forEach { k -> Prefs.putRaw(k, o.optString(k, "")) }
            Prefs.setResVersion("")
            Prefs.setResName("未应用资源包")
            Prefs.bumpConfigRevision()
            Ui.reloadOverrides()
            Res.reload()
        } catch (_: Exception) { }
    }

    fun rollback(a: Activity): Report {
        val b = Prefs.resBackup()
        if (b.isBlank()) return Report(false, "没有可回滚的备份",
            listOf("还没有应用过本地资源包。"))
        return try {
            restore(b)
            Prefs.setResBackup("")
            // 由调用方统一 present，避免弹两次
            Report(true, "已回滚资源包", listOf(
                "已恢复到应用资源包之前的配置",
                "资源包版本已清空",
                "配置版本：#${Prefs.configRevision()}"
            ))
        } catch (e: Exception) {
            Report(false, "回滚失败", listOf(e.javaClass.simpleName))
        }
    }

    // ================================================================
    // 六、生成示例包：手机上直接造一个合规 zip，点一下就能验真流程
    // ================================================================

    fun makeSample(a: Activity): File? = try {
        val payload = LinkedHashMap<String, String>()
        payload["epg.json"] = JSONObject()
            .put("now", "午间新闻 · 富士广电音乐之声")
            .put("next", "14:00 静听年华 · 音乐时间")
            .put("全天", JSONArray()
                .put(JSONObject().put("time", "12:00").put("title", "午间新闻"))
                .put(JSONObject().put("time", "14:00").put("title", "静听年华 · 音乐时间"))
                .put(JSONObject().put("time", "19:00").put("title", "晚间要闻")))
            .toString()
        payload["strings.json"] = JSONObject()
            .put("epg_title", "节目单 · 现在（资源包已生效）")
            .put("epg_next", "接下来 · 由资源包下发")
            .toString()
        payload["live_sources.json"] = JSONArray()
            .put(JSONObject().put("name", "示例 · 富士广电音乐之声")
                .put("url", "http://10.31.3.10:8099/audio.m3u8").put("kind", "audio"))
            .toString()

        val filesObj = JSONObject()
        payload.forEach { (name, body) ->
            filesObj.put(name, sha256(body.toByteArray(Charsets.UTF_8)))
        }
        // 注意：files 清单不列 manifest.json 自己（自引用无法自校验），
        // 只列实际下发的数据文件。
        val manifest = JSONObject()
            .put("package", PKG)
            .put("name", "拾闻示例资源包")
            .put("res_version", nextSampleVersion())
            .put("min_app", "3.0.0")
            .put("files", filesObj)
            .toString()

        val dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(a.filesDir, "downloads").apply { mkdirs() }
        val out = File(dir, "NewsPulse-示例资源包.zip")
        ZipOutputStream(FileOutputStream(out)).use { z ->
            payload.forEach { (name, body) -> z.write(name, body) }
            z.write("manifest.json", manifest)
        }
        out
    } catch (_: Exception) { null }

    private fun nextSampleVersion(): String {
        val cur = Prefs.resVersion()
        if (cur.isBlank() || isLegacyResVer(cur)) return "1.0.0"
        val parts = cur.split('.').toMutableList()
        val last = parts.lastOrNull()?.toIntOrNull() ?: 0
        parts[parts.lastIndex] = (last + 1).toString()
        return parts.joinToString(".")
    }

    fun installSample(a: Activity): Report {
        val f = makeSample(a) ?: return Report(false, "示例包生成失败",
            listOf("无法写入应用下载目录。"))
        return installBytes(a, f.readBytes())
    }

    // ================================================================
    // 七、工具
    // ================================================================

    private fun ZipOutputStream.write(name: String, body: String) {
        putNextEntry(ZipEntry(name))
        write(body.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun sha256(b: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(b)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    // ================================================================
    // 八、可回退版本：历史三个 + 重要稳定版本（v3.8.4）
    // ================================================================

    private data class Hist(
        val ver: String, val name: String, val appVer: String,
        val config: String, val stable: Boolean, val time: Long
    )

    /** 出厂稳定基线永远在清单里：当前版本出问题时可以回到最稳的状态。 */
    private fun history(): MutableList<Hist> {
        val out = mutableListOf<Hist>()
        val s = Prefs.resHistory()
        if (s.isNotBlank()) {
            try {
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.add(Hist(o.optString("ver"), o.optString("name"),
                        o.optString("app_ver"), o.optString("config"),
                        o.optBoolean("stable", false), o.optLong("time", 0L)))
                }
            } catch (_: Exception) { }
        }
        if (out.none { it.ver == BASELINE_VER }) {
            out.add(Hist(BASELINE_VER, "出厂稳定基线（未应用资源包）",
                AppVer.NAME, "", true, 0L))
        }
        return out
    }

    private fun saveHistory(list: List<Hist>) {
        val arr = JSONArray()
        list.forEach { h -> arr.put(JSONObject()
            .put("ver", h.ver).put("name", h.name)
            .put("app_ver", h.appVer).put("config", h.config)
            .put("stable", h.stable).put("time", h.time)) }
        Prefs.setResHistory(arr.toString())
    }

    /** 列表本身已裁剪成「最近三个普通版本 + 全部稳定版本」，命中即可降级。 */
    private fun canDowngrade(ver: String): Boolean = history().any { it.ver == ver }

    private fun downgradeOptions(): List<String> = history().map {
        "可回退：${it.ver} · ${it.name}${if (it.stable) "（重要稳定版本）" else "（历史版本）"}"
    }

    private fun isLegacyResVer(v: String): Boolean {
        if (v.isBlank()) return false
        val first = v.split('.').firstOrNull()?.toIntOrNull() ?: return false
        return first >= 3   // 资源包版本从 1 开始；3.x 是旧示例包误写的 App 版本号
    }

    /** 成功应用后记录：同一版本重复应用时保留它的稳定标记。 */
    private fun recordHistory(ver: String, name: String) {
        val prior = history()
        val wasStable = prior.firstOrNull { it.ver == ver }?.stable ?: false
        val list = prior.filter { it.ver != ver }.toMutableList()
        list.add(Hist(ver, name, AppVer.NAME, snapshot(), wasStable,
            System.currentTimeMillis()))
        val stable = list.filter { it.stable }.takeLast(STABLE_KEEP)
        val normal = list.filter { !it.stable }.takeLast(HISTORY_KEEP)
        saveHistory((stable + normal).sortedBy { it.time })
    }

    /** 给 UI 列可回退项：版本号 / 显示名 / 说明。 */
    fun historyEntries(): List<Triple<String, String, String>> = history().map {
        Triple(it.ver, it.ver + " " + it.name,
            if (it.stable) "重要稳定版本，可随时回退" else "历史三个版本之一，可回退")
    }

    /** 从快照恢复，只动资源包配置，主应用程序版本不变。 */
    fun restoreHistory(a: Activity, ver: String): Report {
        val h = history().firstOrNull { it.ver == ver }
            ?: return Report(false, "历史版本不存在",
                listOf("该版本不在可回退清单里。", "仅允许历史三个版本或已标记的稳定版本。"))
        return try {
            restore(h.config)
            Prefs.setResVersion(if (ver == BASELINE_VER) "" else ver)
            Prefs.setResName(h.name)
            Report(true, "已回退到 $ver", listOf(
                "已恢复：${h.name}",
                "主应用程序仍是 ${AppVer.NAME}，没有降级",
                "配置版本：#${Prefs.configRevision()}，就地生效"))
        } catch (e: Exception) {
            Report(false, "回退失败", listOf(e.javaClass.simpleName, "原配置保持不变。"))
        }
    }

    /** 把某个历史版本标成「修过大问题的重要稳定版本」，长期保留。 */
    fun markStable(ver: String): Report {
        val list = history().toMutableList()
        var hit = false
        for (i in list.indices) {
            if (list[i].ver == ver) { list[i] = list[i].copy(stable = true); hit = true }
        }
        if (!hit) return Report(false, "找不到该版本", listOf("请先应用过该资源包。"))
        saveHistory(list)
        return Report(true, "已标记为重要稳定版本", listOf(
            "$ver 将长期保留在可回退清单里",
            "主应用程序版本不受影响。"))
    }

    fun historySummary(): List<String> = listOf(
        "当前资源版本：${Prefs.resVersion().ifBlank { "（未应用）" }}",
        "主应用版本：${AppVer.NAME}（不允许降级）",
        "可回退：历史三个版本 + 重要稳定版本"
    ) + downgradeOptions()

    /** x.y.z 逐段比；非数字段按 0。 */
    private fun cmp(x: String, y: String): Int {
        val a = x.split('.').map { it.toIntOrNull() ?: 0 }
        val b = y.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val p = a.getOrElse(i) { 0 }; val q = b.getOrElse(i) { 0 }
            if (p != q) return p.compareTo(q)
        }
        return 0
    }

    private fun structureCheck(name: String, b: ByteArray): String? {
        val s = String(b, Charsets.UTF_8)
        return try {
            when (name) {
                "news_sources.json", "live_sources.json", "video_sources.json" -> {
                    val a = JSONArray(s)
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i)
                            ?: return "第 ${i + 1} 项不是对象"
                        if (o.optString("name").isBlank()) return "第 ${i + 1} 项缺 name"
                        if (o.optString("url").isBlank()) return "第 ${i + 1} 项缺 url"
                        val u = o.optString("url")
                        if (!u.startsWith("http://") && !u.startsWith("https://"))
                            return "第 ${i + 1} 项 url 必须以 http:// 或 https:// 开头"
                    }
                    null
                }
                "epg.json" -> {
                    val o = JSONObject(s)
                    if (o.optString("now").isBlank()) return "缺 now（当前节目）"
                    null
                }
                "strings.json" -> {
                    val o = JSONObject(s)
                    val k = o.keys()
                    while (k.hasNext()) if (o.opt(k.next()) !is String) return "value 必须都是字符串"
                    null
                }
                "theme.json" -> {
                    val o = JSONObject(s)
                    val k = o.keys()
                    while (k.hasNext()) {
                        val v = o.optString(k.next(), "")
                        if (!Regex("""^#[0-9a-fA-F]{6,8}$""").matches(v))
                            return "色值须为 #RRGGBB 或 #AARRGGBB：$v"
                    }
                    null
                }
                "server.json" -> {
                    JSONObject(s); null
                }
                else -> null
            }
        } catch (e: Exception) {
            "JSON 解析失败：${e.javaClass.simpleName}"
        }
    }

    fun summary(): List<String> = listOf(
        "当前资源包：${Prefs.resName()}",
        "资源版本：${Prefs.resVersion().ifBlank { "（未应用）" }}",
        "应用版本：${AppVer.DISPLAY}",
        "配置版本：#${Prefs.configRevision()}",
        "EPG：${if (Epg.has()) "已由资源包下发" else "未下发（用占位文案）"}",
        "备份：${if (Prefs.hasResBackup()) "有，可回滚" else "无"}",
        "版本规则：升级放行；降级仅限历史三个版本或重要稳定版本",
        "主应用：${AppVer.NAME}，不允许降级",
        "校验方式：manifest + 逐文件 SHA-256 完整性（证书签名待在线服务接入）"
    )
}
