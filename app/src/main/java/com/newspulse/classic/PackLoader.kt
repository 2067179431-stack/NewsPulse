package com.newspulse.classic

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * v0.1 草案：页面数据包加载器。
 *
 * 复用主工程既有资源包链路的语义：zip → manifest.json → SHA-256 → 版本回退
 * → 主应用禁止降级；本草案补上 HMAC 验签与上一版备份。
 * SHA-256 只防损坏，防不了别人改 server_url 劫持流量，所以签名必须做。
 *
 * v3.8.26：已合入主工程。
 */
object PackLoader {

    /** 六道闸门，任一超限即拒载、沿用上一版。 */
    const val MAX_PACK_BYTES = 512 * 1024
    const val MAX_NODES = 200
    const val MAX_DEPTH = 8
    const val MAX_HISTORY = 3

    data class Manifest(
        val ver: Int,
        val minApp: Int,
        val pages: List<PageEntry>,
        val sha256: String,
        val sig: String
    )
    data class PageEntry(val id: String, val title: String, val file: String)

    sealed class Result {
        data class Ok(val dir: File, val m: Manifest) : Result()
        data class Fail(val why: String, val fallback: File?) : Result()
    }

    private const val CUR = "pages_current"
    private const val BAK = "pages_backup"

    /** 当前生效目录；无包时返回 null，由调用方渲染 APK 内置页。 */
    fun current(ctx: Context): File? {
        val d = File(ctx.filesDir, CUR)
        return if (File(d, "manifest.json").exists()) d else null
    }

    /**
     * 校验并安装一个下载好的 zip。全程先解到临时目录，任一环节失败都不碰正式目录。
     * 成功后：旧 current → backup，临时目录 → current，并清理超量历史。
     */
    fun install(ctx: Context, zip: File, hmacKey: String): Result {
        val bak = File(ctx.filesDir, BAK)
        val fallback: File? = if (File(bak, "manifest.json").exists()) bak else current(ctx)
        try {
            if (!zip.exists()) return Result.Fail("包不存在", fallback)
            if (zip.length() > MAX_PACK_BYTES) return Result.Fail("包超限 ${zip.length()}B", fallback)

            val tmp = File(ctx.filesDir, "pages_tmp").apply { deleteRecursively(); mkdirs() }
            ZipFile(zip).use { z ->
                val entries = z.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    // 防 zip slip
                    val name = e.name.replace('\\', '/')
                    if (name.startsWith("/") || name.contains("..")) return Result.Fail("非法路径 $name", fallback)
                    val out = File(tmp, name)
                    // 不用 continue：break/continue 在 inline lambda（use{}）里不被允许
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                        // 图片只允许走 URL，不进包
                        if (name.lowercase().endsWith(".png") || name.lowercase().endsWith(".jpg") ||
                            name.lowercase().endsWith(".webp") || name.lowercase().endsWith(".gif")) {
                            return Result.Fail("图片不得进包：$name", fallback)
                        }
                    }
                }
            }

            val mf = File(tmp, "manifest.json")
            if (!mf.exists()) return Result.Fail("缺 manifest.json", fallback)
            val m = parseManifest(mf.readText())

            val cur = current(ctx)
            if (cur != null) {
                val old = File(cur, "manifest.json")
                val oldVer = if (old.exists()) parseManifest(old.readText()).ver else 0
                if (m.ver <= oldVer) return Result.Fail("禁止降级 ${m.ver}<=${oldVer}", fallback)
            }
            if (m.minApp > AppVer.CODE) return Result.Fail("min_app ${m.minApp} 高于本 APK", fallback)

            // 摘要口径与服务端一致：按 manifest.pages 顺序拼接页面载荷，
            // 不对 zip 二进制求摘要（manifest 在包内，否则会自指）。
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0
            for (p in m.pages) {
                val f = File(tmp, p.file)
                if (!f.exists()) return Result.Fail("缺页面 ${p.file}", fallback)
                val bytes = f.readBytes()
                md.update(bytes)
                val root = JSONObject(String(bytes))
                val n = countNodes(root, 0)
                if (n.depth > MAX_DEPTH) return Result.Fail("嵌套超 ${n.depth}", fallback)
                total += n.count
            }
            if (total > MAX_NODES) return Result.Fail("节点超 $total", fallback)
            val digest = md.digest().joinToString("") { "%02x".format(it) }
            if (!digest.equals(m.sha256, ignoreCase = true)) return Result.Fail("SHA-256 不符", fallback)
            if (!hmacOk(digest, m.sig, hmacKey)) return Result.Fail("签名不符", fallback)

            // 原子切换：旧 → backup，tmp → current
            File(ctx.filesDir, CUR).let { c ->
                if (c.exists()) {
                    bak.deleteRecursively()
                    c.renameTo(bak)
                }
            }
            if (!tmp.renameTo(File(ctx.filesDir, CUR))) return Result.Fail("切换失败", bak)
            trimHistory(ctx)
            return Result.Ok(File(ctx.filesDir, CUR), m)
        } catch (e: Exception) {
            return Result.Fail("异常 ${e.javaClass.simpleName}", fallback)
        }
    }

    /** 回滚：backup → current。回滚也是一次指针切换，不是手改字段改回去。 */
    fun rollback(ctx: Context): Boolean {
        val bak = File(ctx.filesDir, BAK)
        if (!File(bak, "manifest.json").exists()) return false
        File(ctx.filesDir, CUR).deleteRecursively()
        return bak.renameTo(File(ctx.filesDir, CUR))
    }

    private data class NodeStat(val count: Int, val depth: Int)
    private fun countNodes(j: JSONObject, d: Int): NodeStat {
        var c = 1
        var max = d
        val arr = j.optJSONArray("children")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val ch = arr.optJSONObject(i) ?: continue
                val s = countNodes(ch, d + 1)
                c += s.count
                if (s.depth > max) max = s.depth
            }
        }
        return NodeStat(c, max)
    }

    private fun parseManifest(s: String): Manifest {
        val j = JSONObject(s)
        val ps = ArrayList<PageEntry>()
        val arr = j.optJSONArray("pages")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                ps.add(PageEntry(p.optString("id"), p.optString("title"), p.optString("file")))
            }
        }
        return Manifest(j.optInt("ver"), j.optInt("min_app", 0), ps,
            j.optString("sha256"), j.optString("sig"))
    }

    private fun hmacOk(digest: String, sig: String, key: String): Boolean {
        if (key.isEmpty() || sig.isEmpty()) return false
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        val want = mac.doFinal(digest.toByteArray()).joinToString("") { "%02x".format(it) }
        return want.equals(sig, ignoreCase = true)
    }

    private fun trimHistory(ctx: Context) {
        val h = File(ctx.filesDir, "history")
        if (!h.exists()) return
        val fs = h.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        for (i in MAX_HISTORY until fs.size) fs[i].deleteRecursively()
    }
}
