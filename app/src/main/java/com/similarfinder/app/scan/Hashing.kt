package com.similarfinder.app.scan

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.similarfinder.app.data.FileItem
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** ذاكرة تخزين مؤقت للبصمات: تجعل الفحص الثاني أسرع بعشرات المرات. */
class FeatureCache(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "features.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS c (k TEXT PRIMARY KEY, v BLOB)")
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        db.execSQL("DROP TABLE IF EXISTS c"); onCreate(db)
    }

    @Synchronized
    fun get(key: String): ByteArray? {
        readableDatabase.rawQuery("SELECT v FROM c WHERE k=?", arrayOf(key)).use {
            return if (it.moveToFirst()) it.getBlob(0) else null
        }
    }

    @Synchronized
    fun put(key: String, value: ByteArray) {
        val cv = ContentValues().apply { put("k", key); put("v", value) }
        writableDatabase.insertWithOnConflict("c", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    @Synchronized
    fun clear() {
        writableDatabase.execSQL("DELETE FROM c")
    }

    /** يحذف البصمات القديمة لملفات لم تعد موجودة على الجهاز. */
    @Synchronized
    fun pruneStale(activeCacheKeys: Set<String>) {
        if (activeCacheKeys.isEmpty()) return
        val db = writableDatabase
        val toDelete = ArrayList<String>()
        db.rawQuery("SELECT k FROM c", null).use { cur ->
            while (cur.moveToNext()) {
                val k = cur.getString(0) ?: continue
                val fileKey = k.substringAfter(':', "")
                if (fileKey.isNotEmpty() && fileKey !in activeCacheKeys) {
                    toDelete.add(k)
                }
            }
        }
        if (toDelete.isEmpty()) return
        db.beginTransaction()
        try {
            for (k in toDelete) {
                db.delete("c", "k=?", arrayOf(k))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

object Hashing {

    fun openInput(context: Context, item: FileItem): InputStream? {
        item.path?.let { p ->
            val f = File(p)
            if (f.canRead()) return FileInputStream(f)
        }
        return context.contentResolver.openInputStream(item.uri)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** بصمة سريعة: أول 64KB + آخر 64KB + الحجم. */
    fun partialHash(context: Context, item: FileItem): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        val chunk = 64 * 1024
        val head = ByteArray(chunk)
        openInput(context, item)?.use { ins ->
            var n = readFully(ins, head)
            md.update(head, 0, n)
            if (item.size > chunk * 2L) {
                // الذيل: نتخطى حتى آخر 64KB
                var toSkip = item.size - chunk - chunk.toLong()
                while (toSkip > 0) {
                    val s = ins.skip(toSkip)
                    if (s <= 0) break
                    toSkip -= s
                }
                n = readFully(ins, head)
                md.update(head, 0, n)
            }
        } ?: throw IllegalStateException("no stream")
        md.update(ByteBuffer.allocate(8).putLong(item.size).array())
        hex(md.digest())
    } catch (_: Throwable) { null }

    /** SHA-256 كامل للمحتوى = دليل قاطع على التطابق. */
    fun fullHash(context: Context, item: FileItem): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(256 * 1024)
        openInput(context, item)?.use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        } ?: throw IllegalStateException("no stream")
        hex(md.digest())
    } catch (_: Throwable) { null }

    private fun readFully(ins: InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) break
            off += n
        }
        return off
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}

/** دوال ترميز بسيطة للتخزين المؤقت. */
object Codec {
    fun longs(vararg v: Long): ByteArray {
        val bb = ByteBuffer.allocate(v.size * 8); v.forEach { bb.putLong(it) }; return bb.array()
    }

    fun toLongs(b: ByteArray): LongArray {
        val bb = ByteBuffer.wrap(b); return LongArray(b.size / 8) { bb.long }
    }

    fun floats(v: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(v.size * 4); v.forEach { bb.putFloat(it) }; return bb.array()
    }

    fun toFloats(b: ByteArray): FloatArray {
        val bb = ByteBuffer.wrap(b); return FloatArray(b.size / 4) { bb.float }
    }
}
