package com.similarfinder.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val title: String,
    val notes: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val releaseUrl: String
)

object AppUpdater {
    private const val LATEST_API = "https://api.github.com/repos/alshariah-crypto/smart-similar-finder/releases/latest"

    /** مقارنة دلالية بين رقمي إصدار (مثل v1.2.0 مقابل 1.1.0). */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val r = parseParts(remoteTag)
        val c = parseParts(currentVersion)
        if (r.isEmpty() || c.isEmpty()) return false
        val len = maxOf(r.size, c.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parseParts(v: String): List<Int> {
        val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (clean.isEmpty()) return emptyList()
        return clean.split('.').mapNotNull { it.trim().toIntOrNull() }
    }

    fun checkLatest(currentVersion: String): UpdateInfo? {
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "SimilarFinder-Android/$currentVersion")
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IllegalStateException("HTTP $code")

        val json = JSONObject(body)
        val tag = json.optString("tag_name", "").trim()
        if (!isNewerVersion(tag, currentVersion)) return null

        val assets = json.optJSONArray("assets") ?: return null
        val prefersArm64 = try {
            android.os.Build.SUPPORTED_ABIS?.firstOrNull()?.equals("arm64-v8a", ignoreCase = true) == true
        } catch (_: Throwable) { false }

        var chosenUrl = ""
        var chosenSize = 0L
        var bestScore = -1
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val name = a.optString("name", "")
            val url = a.optString("browser_download_url", "")
            if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
            val isArm64 = name.contains("arm64", ignoreCase = true)
            val isRelease = name.contains("release", ignoreCase = true)
            val score = when {
                prefersArm64 && isArm64 -> 3
                !isArm64 && isRelease -> 2
                !isArm64 -> 1
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                chosenUrl = url
                chosenSize = a.optLong("size", 0L)
            }
        }
        if (chosenUrl.isBlank()) return null

        return UpdateInfo(
            version = tag,
            title = json.optString("name", tag).ifBlank { tag },
            notes = json.optString("body", "").trim(),
            downloadUrl = chosenUrl,
            sizeBytes = chosenSize,
            releaseUrl = json.optString("html_url", "")
        )
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (done: Long, total: Long) -> Unit
    ): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { try { it.delete() } catch (_: Throwable) { } }
        val safeVer = info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val part = File(dir, "SimilarFinder-$safeVer.apk.part")
        val target = File(dir, "SimilarFinder-$safeVer.apk")

        // اتّبع التحويلات يدوياً لأن HttpURLConnection قد لا يتبع بعض تحويلات CDN عبر بروتوكولات/مضيفين مختلفين
        var urlStr = info.downloadUrl
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "SimilarFinder-Android")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("Redirect without location")
                conn.disconnect()
                urlStr = loc
                if (++redirects > 8) throw IllegalStateException("Too many redirects")
            } else if (code in 200..299) {
                break
            } else {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
        }

        val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
        var done = 0L
        var lastEmit = 0L
        try {
            conn.inputStream.use { ins ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 150L || (total > 0 && done >= total)) {
                            lastEmit = now
                            onProgress(done, total)
                        }
                    }
                    out.flush()
                }
            }
        } catch (t: Throwable) {
            try { part.delete() } catch (_: Throwable) { }
            throw t
        } finally {
            conn.disconnect()
        }

        if (done <= 0L || (total > 0L && done != total)) {
            try { part.delete() } catch (_: Throwable) { }
            throw IllegalStateException("Incomplete download ($done / $total)")
        }
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        return target
    }

    /** يعيد true إذا فُتح المثبّت، وfalse إذا احتاج المستخدم منح إذن تثبيت التطبيقات أولاً. */
    fun installApk(context: Context, apk: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }
}
