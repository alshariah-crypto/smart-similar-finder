package com.similarfinder.app.data

import android.content.Context
import android.net.Uri
import com.similarfinder.app.scan.ScanResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedScan(
    val mode: ScanMode,
    val savedAtMs: Long,
    val result: ScanResult
)

/**
 * يحفظ آخر نتيجة فحص في ملف JSON داخلي (تنجو من إغلاق التطبيق أو إعادة التشغيل)
 * مع إحصائيات المساحة المحرّرة الإجمالية.
 */
object ScanHistoryStore {
    private const val FILE_NAME = "last_scan.json"
    private const val PREF_TOTAL_FREED = "total_freed_bytes"
    private const val PREF_TOTAL_DELETED = "total_deleted_count"

    fun recordCleaned(context: Context, deletedCount: Int, freedBytes: Long) {
        if (deletedCount <= 0 && freedBytes <= 0L) return
        val prefs = context.getSharedPreferences("prefs", 0)
        prefs.edit()
            .putLong(PREF_TOTAL_FREED, prefs.getLong(PREF_TOTAL_FREED, 0L) + freedBytes)
            .putInt(PREF_TOTAL_DELETED, prefs.getInt(PREF_TOTAL_DELETED, 0) + deletedCount)
            .apply()
    }

    fun totalFreedBytes(context: Context): Long =
        context.getSharedPreferences("prefs", 0).getLong(PREF_TOTAL_FREED, 0L)

    fun totalDeletedCount(context: Context): Int =
        context.getSharedPreferences("prefs", 0).getInt(PREF_TOTAL_DELETED, 0)

    fun save(context: Context, mode: ScanMode, result: ScanResult) {
        try {
            val root = JSONObject()
                .put("mode", mode.name)
                .put("savedAt", System.currentTimeMillis())
                .put("scannedFiles", result.scannedFiles)
                .put("aiImageUsed", result.aiImageUsed)
                .put("aiTextUsed", result.aiTextUsed)
                .put("elapsedMs", result.elapsedMs)

            val gArr = JSONArray()
            for (g in result.groups) {
                val iArr = JSONArray()
                for (f in g.items) {
                    iArr.put(
                        JSONObject()
                            .put("id", f.id)
                            .put("uri", f.uri.toString())
                            .put("path", f.path ?: JSONObject.NULL)
                            .put("name", f.name)
                            .put("size", f.size)
                            .put("modified", f.modified)
                            .put("mime", f.mime)
                            .put("kind", f.kind.name)
                            .put("width", f.width)
                            .put("height", f.height)
                            .put("durationMs", f.durationMs)
                            .put("isMediaStore", f.isMediaStore)
                            .put("sharpness", f.sharpness.toDouble())
                            .put("faceTag", f.faceTag.name)
                    )
                }
                gArr.put(
                    JSONObject()
                        .put("id", g.id)
                        .put("kind", g.kind.name)
                        .put("reason", g.reason.name)
                        .put("similarity", g.similarity)
                        .put("keepId", g.keepId)
                        .put("bestId", g.bestId)
                        .put("items", iArr)
                )
            }
            root.put("groups", gArr)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            val target = File(context.filesDir, FILE_NAME)
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) { }
    }

    fun load(context: Context): SavedScan? = try {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) null
        else {
            val root = JSONObject(file.readText())
            val mode = ScanMode.valueOf(root.getString("mode"))
            val savedAt = root.optLong("savedAt", 0L)
            val gArr = root.getJSONArray("groups")
            val groups = ArrayList<DuplicateGroup>()
            for (i in 0 until gArr.length()) {
                val go = gArr.getJSONObject(i)
                val reason = MatchReason.valueOf(go.getString("reason"))
                val isCleaner = reason == MatchReason.BLURRY_PHOTOS ||
                    reason == MatchReason.LARGE_FILES ||
                    reason == MatchReason.WHATSAPP_SENT ||
                    reason == MatchReason.OLD_SCREENSHOTS
                val iArr = go.getJSONArray("items")
                val items = ArrayList<FileItem>()
                for (j in 0 until iArr.length()) {
                    val io = iArr.getJSONObject(j)
                    val path = if (io.isNull("path")) null else io.optString("path", null)
                    // استبعاد الملفات التي حُذفت خارج التطبيق منذ آخر فحص
                    if (path != null && !File(path).exists()) continue
                    items.add(
                        FileItem(
                            id = io.getString("id"),
                            uri = Uri.parse(io.getString("uri")),
                            path = path,
                            name = io.getString("name"),
                            size = io.getLong("size"),
                            modified = io.getLong("modified"),
                            mime = io.optString("mime", ""),
                            kind = FileKind.valueOf(io.getString("kind")),
                            width = io.optInt("width", 0),
                            height = io.optInt("height", 0),
                            durationMs = io.optLong("durationMs", 0L),
                            isMediaStore = io.optBoolean("isMediaStore", false),
                            sharpness = io.optDouble("sharpness", -1.0).toFloat(),
                            faceTag = try { FaceTag.valueOf(io.optString("faceTag", "NONE")) } catch (_: Throwable) { FaceTag.NONE }
                        )
                    )
                }
                val minKeep = if (isCleaner) 1 else 2
                if (items.size < minKeep) continue
                val keepRaw = go.optString("keepId", "")
                val bestRaw = go.optString("bestId", keepRaw)
                val keepId = if (keepRaw.isEmpty()) "" else if (items.any { it.id == keepRaw }) keepRaw else items.first().id
                val bestId = if (bestRaw.isEmpty()) "" else if (items.any { it.id == bestRaw }) bestRaw else items.first().id
                groups.add(
                    DuplicateGroup(
                        id = go.getInt("id"),
                        kind = FileKind.valueOf(go.getString("kind")),
                        reason = reason,
                        similarity = go.getInt("similarity"),
                        items = items,
                        keepId = keepId,
                        bestId = bestId
                    )
                )
            }
            val result = ScanResult(
                groups = groups,
                scannedFiles = root.optInt("scannedFiles", 0),
                aiImageUsed = root.optBoolean("aiImageUsed", false),
                aiTextUsed = root.optBoolean("aiTextUsed", false),
                elapsedMs = root.optLong("elapsedMs", 0L)
            )
            SavedScan(mode, savedAt, result)
        }
    } catch (_: Throwable) { null }

    fun clear(context: Context) {
        try { File(context.filesDir, FILE_NAME).delete() } catch (_: Throwable) { }
    }
}
