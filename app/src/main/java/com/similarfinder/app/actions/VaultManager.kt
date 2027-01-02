package com.similarfinder.app.actions

import android.content.Context
import android.media.MediaScannerConnection
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.scan.Hashing
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

data class VaultEntry(
    val id: String,
    val vaultFileName: String,
    val originalPath: String?,
    val originalName: String,
    val size: Long,
    val mime: String,
    val kind: FileKind,
    val movedAtMs: Long,
    val expiresAtMs: Long
) {
    fun daysRemaining(nowMs: Long = System.currentTimeMillis()): Int =
        (((expiresAtMs - nowMs).coerceAtLeast(0L)) / (24L * 60L * 60L * 1000L)).toInt() + 1
}

/**
 * الخزنة الآمنة (Safe Quarantine Vault): تحفظ الملفات والمستندات المحذوفة لمدة 14 يوماً داخل مساحة
 * التطبيق مع سجل مسارها الأصلي، وتتيح استعادتها لمكانها الأصلي بضغطة زر أو حذفها نهائياً تلقائياً.
 */
object VaultManager {
    private const val VAULT_DIR = "safe_vault"
    private const val MANIFEST = "manifest.json"
    private const val RETENTION_MS = 14L * 24L * 60L * 60L * 1000L

    private fun vaultDir(context: Context): File = File(context.filesDir, VAULT_DIR).apply { mkdirs() }
    private fun manifestFile(context: Context): File = File(vaultDir(context), MANIFEST)

    @Synchronized
    fun listEntries(context: Context): List<VaultEntry> {
        val dir = vaultDir(context)
        val raw = loadRaw(context)
        val now = System.currentTimeMillis()
        val kept = ArrayList<VaultEntry>()
        var changed = false
        for (e in raw) {
            val f = File(dir, e.vaultFileName)
            if (!f.exists() || now >= e.expiresAtMs) {
                try { f.delete() } catch (_: Throwable) { }
                changed = true
            } else {
                kept.add(e)
            }
        }
        if (changed) saveRaw(context, kept)
        return kept.sortedByDescending { it.movedAtMs }
    }

    class VaultMoveResult(val moved: List<FileItem>, val failed: List<FileItem>)

    /** ينقل الملفات للخزنة (نسخ متطابق البايتات + حذف الأصل بأمان). */
    @Synchronized
    fun moveToVault(context: Context, items: List<FileItem>): VaultMoveResult {
        val dir = vaultDir(context)
        val entries = listEntries(context).toMutableList()
        val moved = ArrayList<FileItem>()
        val failed = ArrayList<FileItem>()
        val now = System.currentTimeMillis()

        for (item in items) {
            val id = UUID.randomUUID().toString().take(12)
            val safeName = item.name.replace(Regex("[^A-Za-z0-9._\\-\\u0600-\\u06FF]"), "_").take(80)
            val vName = "${id}_$safeName"
            val dest = File(dir, vName)
            var ok = false
            try {
                var written = -1L
                Hashing.openInput(context, item)?.use { ins ->
                    FileOutputStream(dest).use { out ->
                        written = ins.copyTo(out, 256 * 1024)
                        out.flush()
                    }
                }
                val copiedOk = if (item.size > 0L) written == item.size else written == 0L
                if (copiedOk) {
                    val deletedOriginal = deleteOriginal(context, item)
                    if (deletedOriginal) {
                        entries.add(
                            VaultEntry(
                                id = id,
                                vaultFileName = vName,
                                originalPath = item.path,
                                originalName = item.name,
                                size = item.size,
                                mime = item.mime,
                                kind = item.kind,
                                movedAtMs = now,
                                expiresAtMs = now + RETENTION_MS
                            )
                        )
                        ok = true
                    } else {
                        try { dest.delete() } catch (_: Throwable) { }
                    }
                } else {
                    try { dest.delete() } catch (_: Throwable) { }
                }
            } catch (_: Throwable) {
                try { dest.delete() } catch (_: Throwable) { }
            }
            if (ok) moved.add(item) else failed.add(item)
        }
        saveRaw(context, entries)
        val paths = moved.mapNotNull { it.path }.toTypedArray()
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths, null, null)
        return VaultMoveResult(moved, failed)
    }

    private fun deleteOriginal(context: Context, item: FileItem): Boolean {
        val byFile = try { item.path?.let { File(it).delete() } ?: false } catch (_: Throwable) { false }
        if (byFile) {
            if (item.isMediaStore) {
                try { context.contentResolver.delete(item.uri, null, null) } catch (_: Throwable) { }
            }
            return true
        }
        return try {
            context.contentResolver.delete(item.uri, null, null) > 0
        } catch (_: Throwable) { false }
    }

    /** يستعيد الملف إلى مساره الأصلي (أو مجلد التنزيلات إن لم يكن المسار متاحاً). */
    @Synchronized
    fun restore(context: Context, entry: VaultEntry): Boolean {
        val dir = vaultDir(context)
        val src = File(dir, entry.vaultFileName)
        if (!src.exists()) {
            removeEntry(context, entry.id)
            return false
        }
        val target = resolveRestoreTarget(entry) ?: return false
        return try {
            target.parentFile?.mkdirs()
            var written = -1L
            FileInputStream(src).use { ins ->
                FileOutputStream(target).use { out ->
                    written = ins.copyTo(out, 256 * 1024)
                    out.flush()
                }
            }
            if (written == src.length()) {
                src.delete()
                removeEntry(context, entry.id)
                MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
                true
            } else {
                try { target.delete() } catch (_: Throwable) { }
                false
            }
        } catch (_: Throwable) {
            try { target.delete() } catch (_: Throwable) { }
            false
        }
    }

    private fun resolveRestoreTarget(entry: VaultEntry): File? {
        val base = entry.originalPath?.let { File(it) }
            ?: File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), entry.originalName)
        if (!base.exists()) return base
        val parent = base.parentFile ?: return null
        val stem = base.nameWithoutExtension
        val ext = base.extension
        var i = 1
        while (true) {
            val cand = File(parent, if (ext.isEmpty()) "$stem ($i)" else "$stem ($i).$ext")
            if (!cand.exists()) return cand
            i++
        }
    }

    @Synchronized
    fun deletePermanently(context: Context, entry: VaultEntry) {
        val f = File(vaultDir(context), entry.vaultFileName)
        try { f.delete() } catch (_: Throwable) { }
        removeEntry(context, entry.id)
    }

    @Synchronized
    fun emptyVault(context: Context) {
        val dir = vaultDir(context)
        dir.listFiles()?.forEach { try { it.delete() } catch (_: Throwable) { } }
        saveRaw(context, emptyList())
    }

    private fun removeEntry(context: Context, id: String) {
        val updated = loadRaw(context).filter { it.id != id }
        saveRaw(context, updated)
    }

    private fun loadRaw(context: Context): List<VaultEntry> = try {
        val f = manifestFile(context)
        if (!f.exists()) emptyList()
        else {
            val arr = JSONArray(f.readText())
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                VaultEntry(
                    id = o.getString("id"),
                    vaultFileName = o.getString("vaultFileName"),
                    originalPath = if (o.isNull("originalPath")) null else o.optString("originalPath", "").ifEmpty { null },
                    originalName = o.getString("originalName"),
                    size = o.getLong("size"),
                    mime = o.optString("mime", ""),
                    kind = try { FileKind.valueOf(o.getString("kind")) } catch (_: Throwable) { FileKind.OTHER },
                    movedAtMs = o.getLong("movedAtMs"),
                    expiresAtMs = o.getLong("expiresAtMs")
                )
            }
        }
    } catch (_: Throwable) { emptyList() }

    private fun saveRaw(context: Context, entries: List<VaultEntry>) {
        try {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("vaultFileName", e.vaultFileName)
                        .put("originalPath", e.originalPath ?: JSONObject.NULL)
                        .put("originalName", e.originalName)
                        .put("size", e.size)
                        .put("mime", e.mime)
                        .put("kind", e.kind.name)
                        .put("movedAtMs", e.movedAtMs)
                        .put("expiresAtMs", e.expiresAtMs)
                )
            }
            val tmp = File(vaultDir(context), "$MANIFEST.tmp")
            val target = manifestFile(context)
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) { }
    }
}
