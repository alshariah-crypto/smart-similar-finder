package com.similarfinder.app.scan

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.data.ScanSettings
import java.io.File

object FileLister {

    private val docExt = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp",
        "csv", "md", "json", "xml", "html", "htm", "epub", "log", "tex"
    )
    private val imgExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    private val vidExt = setOf("mp4", "mkv", "avi", "mov", "3gp", "webm", "flv", "wmv", "m4v", "ts")
    private val audExt = setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "amr", "wma", "mid")

    fun kindOf(name: String, mime: String?): FileKind {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: ""
        return when {
            m.startsWith("image/") || ext in imgExt -> FileKind.IMAGE
            m.startsWith("video/") || ext in vidExt -> FileKind.VIDEO
            m.startsWith("audio/") || ext in audExt -> FileKind.AUDIO
            ext in docExt || m.startsWith("text/") || m == "application/pdf" ||
                m.contains("word") || m.contains("excel") || m.contains("powerpoint") ||
                m.contains("officedocument") || m.contains("opendocument") -> FileKind.DOCUMENT
            else -> FileKind.OTHER
        }
    }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    /** يحوّل URI المجلد المختار من النظام (SAF) إلى مسار فعلي على التخزين الداخلي أو بطاقة SD. */
    fun treeUriToPath(uri: Uri): String? = try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val parts = docId.split(':')
        if (parts.isEmpty()) null
        else {
            val vol = parts[0]
            val rel = parts.getOrNull(1)?.trim('/') ?: ""
            val base = if (vol.equals("primary", ignoreCase = true)) {
                Environment.getExternalStorageDirectory().absolutePath
            } else {
                "/storage/$vol"
            }
            if (rel.isEmpty()) base else "$base/$rel"
        }
    } catch (_: Throwable) { null }

    fun displayFolder(path: String): String {
        val primary = Environment.getExternalStorageDirectory().absolutePath
        return when {
            path == primary -> "التخزين الداخلي"
            path.startsWith("$primary/") -> path.removePrefix("$primary/")
            path.startsWith("/storage/") -> "SD: " + path.removePrefix("/storage/")
            else -> path
        }
    }

    /** يعيد كل جذور التخزين المتاحة (الذاكرة الداخلية + بطاقة SD الخارجية إن وُجدت). */
    fun storageRoots(context: Context): List<File> {
        val roots = LinkedHashMap<String, File>()
        val primary = Environment.getExternalStorageDirectory()
        if (primary.exists() && primary.canRead()) roots[primary.absolutePath] = primary
        try {
            context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                val p = appDir.absolutePath
                val idx = p.indexOf("/Android/")
                if (idx > 0) {
                    val vol = File(p.substring(0, idx))
                    if (vol.exists() && vol.canRead()) roots[vol.absolutePath] = vol
                }
            }
        } catch (_: Throwable) { }
        return roots.values.toList()
    }

    fun isPathUnder(path: String, folder: String): Boolean {
        val f = folder.trimEnd('/')
        return path == f || path.startsWith("$f/")
    }

    fun matchesFolderFilters(path: String?, settings: ScanSettings): Boolean {
        if (settings.includedFolders.isEmpty() && settings.excludedFolders.isEmpty()) return true
        if (path == null) return settings.includedFolders.isEmpty()
        if (settings.excludedFolders.any { isPathUnder(path, it) }) return false
        if (settings.includedFolders.isNotEmpty() && settings.includedFolders.none { isPathUnder(path, it) }) return false
        return true
    }

    /** يجمع كل الملفات عبر MediaStore ثم (إن مُنح الإذن) عبر المسح المباشر للذاكرة الداخلية وبطاقة SD. */
    fun listAll(
        context: Context,
        settings: ScanSettings,
        onProgress: (Int) -> Unit = {}
    ): List<FileItem> {
        val result = LinkedHashMap<String, FileItem>() // key = path أو uri
        val minBytes = settings.minFileSizeKb * 1024L

        // ---- 1) MediaStore (صور/فيديو/صوت/ملفات) ----
        try {
            queryMediaStore(context, minBytes, settings) { item ->
                result[item.path ?: item.uri.toString()] = item
                if (result.size % 200 == 0) onProgress(result.size)
            }
        } catch (_: Throwable) { }

        // ---- 2) مسح مباشر (يتطلب إذن "الوصول لكل الملفات") ----
        if (hasAllFilesAccess()) {
            val walkRoots = if (settings.includedFolders.isNotEmpty()) {
                settings.includedFolders.map { File(it) }.filter { it.exists() && it.canRead() }
            } else {
                storageRoots(context)
            }
            for (root in walkRoots) {
                walk(root, root, settings) { f ->
                    val p = f.absolutePath
                    if (!result.containsKey(p) && f.length() >= minBytes && matchesFolderFilters(p, settings)) {
                        val mime = MimeTypeMap.getSingleton()
                            .getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
                        result[p] = FileItem(
                            id = p, uri = Uri.fromFile(f), path = p, name = f.name, size = f.length(),
                            modified = f.lastModified(), mime = mime, kind = kindOf(f.name, mime)
                        )
                        if (result.size % 200 == 0) onProgress(result.size)
                    }
                }
            }
        }
        onProgress(result.size)
        return result.values.filter { it.size >= minBytes }
    }

    private fun queryMediaStore(
        context: Context, minBytes: Long, settings: ScanSettings, emit: (FileItem) -> Unit
    ) {
        val collection = MediaStore.Files.getContentUri("external")
        val proj = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.WIDTH,
            MediaStore.Files.FileColumns.HEIGHT
        )
        val sel = "${MediaStore.Files.FileColumns.SIZE} >= ? AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} != ${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}"
        context.contentResolver.query(collection, proj, sel, arrayOf(minBytes.toString()), null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val iMod = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
            val iData = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
            val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val iW = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.HEIGHT)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val path = c.getString(iData)
                if (path != null && !settings.includeHidden && isHiddenPath(path)) continue
                if (name.startsWith(".") && !settings.includeHidden) continue
                if (!matchesFolderFilters(path, settings)) continue
                val mime = c.getString(iMime) ?: ""
                val mType = c.getInt(iType)
                val kind = when (mType) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> FileKind.IMAGE
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> FileKind.VIDEO
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> FileKind.AUDIO
                    else -> kindOf(name, mime)
                }
                val id = c.getLong(iId)
                val base = when (kind) {
                    FileKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    FileKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    FileKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    else -> collection
                }
                val isMedia = kind == FileKind.IMAGE || kind == FileKind.VIDEO || kind == FileKind.AUDIO
                emit(
                    FileItem(
                        id = path ?: "ms:$id",
                        uri = ContentUris.withAppendedId(base, id),
                        path = path,
                        name = name,
                        size = c.getLong(iSize),
                        modified = c.getLong(iMod) * 1000L,
                        mime = mime,
                        kind = kind,
                        width = c.getInt(iW),
                        height = c.getInt(iH),
                        isMediaStore = isMedia
                    )
                )
            }
        }
    }

    private fun isHiddenPath(p: String) = p.contains("/.") || p.contains("/Android/data") || p.contains("/Android/obb")

    private fun walk(root: File, dir: File, settings: ScanSettings, onFile: (File) -> Unit) {
        val dirPath = dir.absolutePath
        if (settings.excludedFolders.any { isPathUnder(dirPath, it) }) return
        val children = dir.listFiles() ?: return
        for (f in children) {
            val n = f.name
            if (!settings.includeHidden && n.startsWith(".")) continue
            if (f.isDirectory) {
                if (n == "Android" && dir == root) continue
                walk(root, f, settings, onFile)
            } else onFile(f)
        }
    }
}
