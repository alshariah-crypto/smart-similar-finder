package com.similarfinder.app.actions

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.scan.FileLister
import com.similarfinder.app.scan.Hashing
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class DeleteResult(
    val deleted: List<FileItem>,
    /** نافذة تأكيد من النظام (حذف/سلة) تغطي [intentItems]. */
    val intent: IntentSender?,
    val intentItems: List<FileItem>,
    val failed: List<FileItem>
)

object FileActions {

    /**
     * حذف الملفات:
     *  - أندرويد 11+: طلب حذف/سلة من النظام (يتطلب موافقة المستخدم مرة واحدة لكل دفعة)، أو حذف مباشر عند منح "الوصول لكل الملفات".
     *  - أقدم: حذف مباشر عبر MediaStore.
     */
    fun delete(context: Context, items: List<FileItem>, useTrash: Boolean): DeleteResult {
        val deleted = ArrayList<FileItem>()
        val failed = ArrayList<FileItem>()
        var intent: IntentSender? = null
        val intentItems = ArrayList<FileItem>()
        val allFiles = FileLister.hasAllFilesAccess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        val media = items.filter { it.isMediaStore }
        val others = items.filter { !it.isMediaStore }

        // ملفات غير وسائط: حذف مباشر (يتطلب إذن الوصول لكل الملفات في أندرويد 11+)
        for (f in others) if (deleteFile(f)) deleted.add(f) else failed.add(f)

        if (media.isNotEmpty()) {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (useTrash || !allFiles) -> {
                    // تقسيم الدفعات لحد 200 ملف لتفادي TransactionTooLargeException مع المجموعات الضخمة
                    val batch = media.take(200)
                    val uris = batch.map { it.uri }
                    val pi = if (useTrash) MediaStore.createTrashRequest(context.contentResolver, uris, true)
                    else MediaStore.createDeleteRequest(context.contentResolver, uris)
                    intent = pi.intentSender
                    intentItems.addAll(batch)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    for (f in media) {
                        if (deleteFile(f)) {
                            // إزالة السجل من MediaStore فوراً حتى لا تبقى مصغّرة فارغة في المعرض
                            try { context.contentResolver.delete(f.uri, null, null) } catch (_: Throwable) { }
                            deleted.add(f)
                        } else {
                            failed.add(f)
                        }
                    }
                }
                else -> {
                    for (f in media) {
                        try {
                            val n = context.contentResolver.delete(f.uri, null, null)
                            if (n > 0) deleted.add(f) else if (deleteFile(f)) deleted.add(f) else failed.add(f)
                        } catch (e: RecoverableSecurityException) {
                            if (intent == null) {
                                intent = e.userAction.actionIntent.intentSender
                                intentItems.add(f)
                            } else failed.add(f)
                        } catch (_: Throwable) {
                            if (deleteFile(f)) deleted.add(f) else failed.add(f)
                        }
                    }
                }
            }
        }
        val paths = deleted.mapNotNull { it.path }.toTypedArray()
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths, null, null)
        return DeleteResult(deleted, intent, intentItems, failed)
    }

    private fun deleteFile(f: FileItem): Boolean = try {
        f.path?.let { File(it).delete() } ?: false
    } catch (_: Throwable) { false }

    class CopyResult(val copied: List<FileItem>, val failed: List<FileItem>, val bytes: Long)

    /** نسخ الملفات إلى مجلد يختاره المستخدم (SAF). عند [perGroup] يُنشأ مجلد فرعي لكل مجموعة. */
    fun copyToFolder(
        context: Context,
        treeUri: Uri,
        groups: List<Pair<DuplicateGroup, List<FileItem>>>,
        perGroup: Boolean,
        onProgress: (done: Int, total: Int, name: String) -> Unit
    ): CopyResult {
        val root = DocumentFile.fromTreeUri(context, treeUri)
        val copied = ArrayList<FileItem>(); val failed = ArrayList<FileItem>()
        var bytes = 0L
        val total = groups.sumOf { it.second.size }
        var done = 0
        if (root == null || !root.canWrite()) {
            groups.forEach { failed.addAll(it.second) }
            return CopyResult(copied, failed, 0)
        }
        for ((g, items) in groups) {
            val dir = if (perGroup) {
                val name = "مجموعة_%03d".format(g.id + 1)
                root.findFile(name)?.takeIf { it.isDirectory } ?: root.createDirectory(name)
            } else root
            for (item in items) {
                onProgress(done, total, item.name)
                var ok = false
                var target: DocumentFile? = null
                try {
                    if (dir != null) {
                        target = dir.createFile(item.mime.ifBlank { "application/octet-stream" }, uniqueName(dir, item.name))
                        if (target != null) {
                            var written = -1L
                            Hashing.openInput(context, item)?.use { ins ->
                                context.contentResolver.openOutputStream(target.uri)?.use { out ->
                                    written = ins.copyTo(out, 256 * 1024)
                                    out.flush()
                                }
                            }
                            ok = if (item.size > 0L) written == item.size else written == 0L
                            if (!ok) {
                                // حذف النسخة الناقصة حتى لا يظن المستخدم أنها مكتملة
                                try { target.delete() } catch (_: Throwable) { }
                            }
                        }
                    }
                } catch (_: Throwable) {
                    try { target?.delete() } catch (_: Throwable) { }
                }
                if (ok) { copied.add(item); bytes += item.size } else failed.add(item)
                done++
            }
        }
        onProgress(total, total, "")
        return CopyResult(copied, failed, bytes)
    }

    private fun uniqueName(dir: DocumentFile, name: String): String {
        if (dir.findFile(name) == null) return name
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (true) {
            val n = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
            if (dir.findFile(n) == null) return n
            i++
        }
    }
}

/** رفع إلى Google Drive عبر REST API بنظام الأجزاء القابل للاستئناف (Chunked Resumable). */
class DriveUploader(private val context: Context, private val token: String) {

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        private const val API = "https://www.googleapis.com/drive/v3/files"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable"
        private const val CHUNK_SIZE = 8 * 1024 * 1024 // مضاعف 256KB وفق متطلبات Google Drive
    }

    private fun open(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000; readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $token")
        }

    private fun readBody(c: HttpURLConnection): String =
        (if (c.responseCode in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""

    fun ensureFolder(name: String, parentId: String? = null): String {
        val esc = name.replace("\\", "\\\\").replace("'", "\\'")
        var q = "mimeType='application/vnd.google-apps.folder' and name='$esc' and trashed=false"
        if (parentId != null) q += " and '$parentId' in parents"
        val c = open("$API?q=${URLEncoder.encode(q, "UTF-8")}&fields=files(id)&pageSize=1", "GET")
        val body = readBody(c)
        if (c.responseCode in 200..299) {
            val arr = JSONObject(body).optJSONArray("files")
            if (arr != null && arr.length() > 0) return arr.getJSONObject(0).getString("id")
        } else throw IllegalStateException("Drive ${c.responseCode}: $body")
        val meta = JSONObject().put("name", name).put("mimeType", "application/vnd.google-apps.folder")
        if (parentId != null) meta.put("parents", JSONArray().put(parentId))
        val p = open("$API?fields=id", "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        p.outputStream.use { it.write(meta.toString().toByteArray()) }
        val resp = readBody(p)
        if (p.responseCode !in 200..299) throw IllegalStateException("Drive ${p.responseCode}: $resp")
        return JSONObject(resp).getString("id")
    }

    /** رفع ملف واحد بأجزاء 8MB مع إعادة محاولة تلقائية (مناسب للفيديوهات الكبيرة). */
    fun upload(item: FileItem, parentId: String): String {
        val mime = item.mime.ifBlank { "application/octet-stream" }
        val meta = JSONObject().put("name", item.name).put("parents", JSONArray().put(parentId))
        val init = open(UPLOAD, "POST").apply {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("X-Upload-Content-Type", mime)
            setRequestProperty("X-Upload-Content-Length", item.size.toString())
        }
        init.outputStream.use { it.write(meta.toString().toByteArray()) }
        if (init.responseCode !in 200..299) throw IllegalStateException("Drive ${init.responseCode}: ${readBody(init)}")
        val loc = init.getHeaderField("Location") ?: throw IllegalStateException("No upload location")

        if (item.size <= CHUNK_SIZE) {
            return uploadSinglePut(loc, item, mime)
        }

        val buf = ByteArray(CHUNK_SIZE)
        var offset = 0L
        Hashing.openInput(context, item)?.use { ins ->
            while (offset < item.size) {
                var readTotal = 0
                while (readTotal < buf.size && offset + readTotal < item.size) {
                    val n = ins.read(buf, readTotal, minOf(buf.size - readTotal, (item.size - offset - readTotal).toInt()))
                    if (n < 0) break
                    readTotal += n
                }
                if (readTotal <= 0) break
                val end = offset + readTotal - 1
                var attempt = 0
                while (true) {
                    attempt++
                    val put = (URL(loc).openConnection() as HttpURLConnection).apply {
                        requestMethod = "PUT"; doOutput = true
                        connectTimeout = 20_000; readTimeout = 120_000
                        setRequestProperty("Content-Type", mime)
                        setRequestProperty("Content-Range", "bytes $offset-$end/${item.size}")
                        setFixedLengthStreamingMode(readTotal)
                    }
                    try {
                        put.outputStream.use { it.write(buf, 0, readTotal) }
                        val code = put.responseCode
                        when {
                            code in 200..299 -> return JSONObject(readBody(put)).optString("id")
                            code == 308 -> { offset += readTotal; break }
                            code in setOf(408, 429, 500, 502, 503, 504) && attempt < 3 -> {
                                Thread.sleep(1500L * attempt)
                            }
                            else -> throw IllegalStateException("Drive $code: ${readBody(put)}")
                        }
                    } catch (e: java.io.IOException) {
                        if (attempt >= 3) throw e
                        Thread.sleep(1500L * attempt)
                    } finally {
                        put.disconnect()
                    }
                }
            }
        } ?: throw IllegalStateException("Cannot read ${item.name}")
        throw IllegalStateException("Upload ended without completion")
    }

    private fun uploadSinglePut(loc: String, item: FileItem, mime: String): String {
        var attempt = 0
        while (true) {
            attempt++
            val put = (URL(loc).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"; doOutput = true
                connectTimeout = 20_000; readTimeout = 120_000
                setRequestProperty("Content-Type", mime)
                setFixedLengthStreamingMode(item.size)
            }
            try {
                Hashing.openInput(context, item)?.use { ins -> put.outputStream.use { out -> ins.copyTo(out, 256 * 1024) } }
                    ?: throw IllegalStateException("Cannot read ${item.name}")
                val code = put.responseCode
                val body = readBody(put)
                if (code in 200..299) return JSONObject(body).optString("id")
                if (code in setOf(408, 429, 500, 502, 503, 504) && attempt < 3) {
                    Thread.sleep(1500L * attempt)
                } else throw IllegalStateException("Drive $code: $body")
            } catch (e: java.io.IOException) {
                if (attempt >= 3) throw e
                Thread.sleep(1500L * attempt)
            } finally {
                put.disconnect()
            }
        }
    }
}
