package com.lnstin.sitevisa.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

data class ReleaseInfo(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val htmlUrl: String,
)

/**
 * 基于 GitHub Releases 的应用内自动检查更新与覆盖安装工具。
 */
object AppUpdater {
    private const val LATEST_API = "https://api.github.com/repos/darcychiu/SiteVisa/releases/latest"
    private const val APK_MIME = "application/vnd.android.package-archive"

    @Volatile
    var autoCheckedThisSession: Boolean = false

    fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0.0"
    } catch (e: Exception) {
        "1.0.0"
    }

    fun compareVersion(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    /** 检查 GitHub 最新 Release，若存在更高版本返回 ReleaseInfo，否则返回 null（需在 IO 线程调用） */
    fun checkLatest(ctx: Context): ReleaseInfo? {
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "SiteVisa-Android")
        }
        val body = try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP $code")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        val obj = JsonParser.parseString(body).asJsonObject
        val tagName = obj.get("tag_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val remoteVer = tagName.trim().removePrefix("v").removePrefix("V")
        if (remoteVer.isEmpty() || compareVersion(remoteVer, currentVersion(ctx)) <= 0) {
            return null
        }

        val assets = obj.getAsJsonArray("assets") ?: return null
        val apkAsset = assets.firstOrNull { el ->
            val name = el.asJsonObject.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            name.endsWith(".apk", ignoreCase = true)
        }?.asJsonObject ?: return null

        val apkName = apkAsset.get("name").asString
        val apkUrl = apkAsset.get("browser_download_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        if (apkUrl.isEmpty()) return null
        val apkSize = apkAsset.get("size")?.takeIf { !it.isJsonNull }?.asLong ?: 0L

        val title = obj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().ifBlank { tagName }
        val notes = obj.get("body")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val htmlUrl = obj.get("html_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

        return ReleaseInfo(
            tagName = tagName,
            version = remoteVer,
            title = title,
            notes = notes,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSize = apkSize,
            htmlUrl = htmlUrl,
        )
    }

    /** 下载 APK 到缓存 updates 目录（支持重定向与取消，需在 IO 线程调用） */
    fun downloadApk(
        ctx: Context,
        info: ReleaseInfo,
        cancelled: AtomicBoolean,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File {
        val dir = File(ctx.cacheDir, "updates").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val safeName = info.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, safeName)
        val tmp = File(dir, "$safeName.tmp")

        var urlStr = info.apkUrl
        var conn: HttpURLConnection? = null
        var ok = false
        try {
            for (hop in 0..5) {
                if (cancelled.get()) throw CancellationException("已取消下载")
                val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "SiteVisa-Android")
                }
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    if (loc.isNullOrBlank()) throw IOException("重定向地址为空")
                    urlStr = URL(URL(urlStr), loc).toString()
                    if (hop == 5) throw IOException("重定向次数过多")
                    continue
                }
                conn = c
                break
            }

            val active = conn ?: throw IOException("无法建立下载连接")
            val code = active.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                throw IOException("下载失败（HTTP $code）")
            }
            val total = active.contentLengthLong.let { if (it > 0L) it else info.apkSize }
            var downloaded = 0L
            var lastNotify = 0L
            val buf = ByteArray(16 * 1024)

            active.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        if (cancelled.get()) throw CancellationException("已取消下载")
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotify >= 100L) {
                            lastNotify = now
                            onProgress(downloaded, total)
                        }
                    }
                    out.flush()
                }
            }
            onProgress(downloaded, total)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            ok = true
            return target
        } finally {
            conn?.disconnect()
            if (!ok) tmp.delete()
        }
    }

    fun canInstallPackages(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(ctx: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${ctx.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }

    fun installApk(ctx: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }

    fun openInBrowser(ctx: Context, url: String) {
        if (url.isBlank()) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }
}
