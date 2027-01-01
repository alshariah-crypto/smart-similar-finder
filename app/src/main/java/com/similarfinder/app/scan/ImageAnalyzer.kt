package com.similarfinder.app.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import com.similarfinder.app.data.FileItem
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ImageFeatures(
    val phash: Long,
    val dhash: Long,
    val phashFlip: Long,
    val dhashFlip: Long,
    val hist: ByteArray,   // 64 خانة لونية مُطبَّعة (0..255)
    val sharpness: Float,
    val width: Int,
    val height: Int
) {
    fun toBytes(): ByteArray {
        val bb = ByteBuffer.allocate(8 * 4 + 64 + 4 + 4 + 4)
        bb.putLong(phash); bb.putLong(dhash)
        bb.putLong(phashFlip); bb.putLong(dhashFlip)
        bb.put(hist)
        bb.putFloat(sharpness); bb.putInt(width); bb.putInt(height)
        return bb.array()
    }

    companion object {
        fun fromBytes(b: ByteArray): ImageFeatures {
            val bb = ByteBuffer.wrap(b)
            val p = bb.long; val d = bb.long
            val pf = bb.long; val df = bb.long
            val h = ByteArray(64); bb.get(h)
            return ImageFeatures(p, d, pf, df, h, bb.float, bb.int, bb.int)
        }
    }
}

/** مصفوفة بكسلات ARGB مستقلة عن Android (تسهّل الاختبار على JVM). */
class Px(val w: Int, val h: Int, val data: IntArray) {
    companion object {
        fun of(b: Bitmap): Px {
            val px = IntArray(b.width * b.height)
            b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
            return Px(b.width, b.height, px)
        }
    }
}

/** خوارزميات البصمة الإدراكية (Perceptual Hashing) والتحليل البصري مع دعم الانعكاس الأفقي. */
object Perceptual {

    // جدول جيب التمام لتحويل DCT بحجم 32
    private val cosTable = Array(8) { u -> DoubleArray(32) { x -> cos((2 * x + 1) * u * PI / 64.0) } }

    /** تصغير بمتوسط المساحة إلى رمادي tw×th (أدق من التصغير الخطي). */
    fun grayResize(src: Px, tw: Int, th: Int): FloatArray {
        val w = src.w; val h = src.h; val px = src.data
        val out = FloatArray(tw * th)
        for (ty in 0 until th) {
            val y0 = ty * h / th; val y1 = max(y0 + 1, (ty + 1) * h / th)
            for (tx in 0 until tw) {
                val x0 = tx * w / tw; val x1 = max(x0 + 1, (tx + 1) * w / tw)
                var sum = 0f; var cnt = 0
                for (y in y0 until min(y1, h)) {
                    val row = y * w
                    for (x in x0 until min(x1, w)) {
                        val p = px[row + x]
                        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
                        sum += 0.299f * r + 0.587f * g + 0.114f * b
                        cnt++
                    }
                }
                out[ty * tw + tx] = if (cnt > 0) sum / cnt else 0f
            }
        }
        return out
    }

    private fun flipGray(g: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(g.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) out[row + (w - 1 - x)] = g[row + x]
        }
        return out
    }

    private fun dHashFromGray(g: FloatArray): Long {
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            if (g[y * 9 + x] > g[y * 9 + x + 1] + 1.0f) hash = hash or (1L shl bit)
            bit++
        }
        return hash
    }

    private fun pHashFromGray(g: FloatArray): Long {
        val n = 32
        val tmp = Array(n) { DoubleArray(8) }
        for (y in 0 until n) for (u in 0 until 8) {
            var s = 0.0
            for (x in 0 until n) s += g[y * n + x] * cosTable[u][x]
            tmp[y][u] = s
        }
        val dct = DoubleArray(64)
        for (u in 0 until 8) for (v in 0 until 8) {
            var s = 0.0
            for (y in 0 until n) s += tmp[y][u] * cosTable[v][y]
            dct[v * 8 + u] = s
        }
        val sorted = dct.copyOfRange(1, 64).sorted()
        val median = (sorted[31] + sorted[32]) / 2.0
        var hash = 0L
        for (i in 0 until 64) if (dct[i] > median) hash = hash or (1L shl i)
        return hash
    }

    fun dHash(src: Px): Long = dHashFromGray(grayResize(src, 9, 8))
    fun pHash(src: Px): Long = pHashFromGray(grayResize(src, 32, 32))

    /** مدرج لوني 4×4×4 من عيّنة 48×48. */
    fun histogram(src: Px): ByteArray {
        val s = 48
        val bins = IntArray(64)
        var total = 0
        for (ty in 0 until s) {
            val y = min(src.h - 1, (ty * src.h + src.h / 2) / s)
            for (tx in 0 until s) {
                val x = min(src.w - 1, (tx * src.w + src.w / 2) / s)
                val p = src.data[y * src.w + x]
                val r = ((p shr 16) and 0xFF) shr 6
                val g = ((p shr 8) and 0xFF) shr 6
                val b = (p and 0xFF) shr 6
                bins[(r shl 4) or (g shl 2) or b]++
                total++
            }
        }
        return ByteArray(64) { ((bins[it] * 255L) / total).coerceAtMost(255).toByte() }
    }

    fun histIntersection(a: ByteArray, b: ByteArray): Float {
        var s = 0
        for (i in 0 until 64) s += min(a[i].toInt() and 0xFF, b[i].toInt() and 0xFF)
        return s / 255f
    }

    /** تباين لابلاس: كلما زاد كانت الصورة أحدّ (أقل ضبابية). */
    fun sharpness(src: Px): Float {
        val n = 96
        val g = grayResize(src, n, n)
        var sum = 0.0; var sumSq = 0.0; var cnt = 0
        for (y in 1 until n - 1) for (x in 1 until n - 1) {
            val l = 4 * g[y * n + x] - g[y * n + x - 1] - g[y * n + x + 1] - g[(y - 1) * n + x] - g[(y + 1) * n + x]
            sum += l; sumSq += l * l; cnt++
        }
        val mean = sum / cnt
        return (sumSq / cnt - mean * mean).toFloat()
    }

    fun features(px: Px, w: Int, h: Int): ImageFeatures {
        val g32 = grayResize(px, 32, 32)
        val g9 = grayResize(px, 9, 8)
        return ImageFeatures(
            phash = pHashFromGray(g32),
            dhash = dHashFromGray(g9),
            phashFlip = pHashFromGray(flipGray(g32, 32, 32)),
            dhashFlip = dHashFromGray(flipGray(g9, 9, 8)),
            hist = histogram(px),
            sharpness = sharpness(px),
            width = w,
            height = h
        )
    }

    fun features(bmp: Bitmap, w: Int, h: Int) = features(Px.of(bmp), w, h)
    fun pHash(b: Bitmap) = pHash(Px.of(b))
    fun dHash(b: Bitmap) = dHash(Px.of(b))
}

object BitmapLoader {
    class Loaded(val bitmap: Bitmap, val origW: Int, val origH: Int)

    fun load(context: Context, item: FileItem, maxDim: Int): Loaded? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) loadModern(context, item, maxDim)
        else loadLegacy(context, item, maxDim)
    } catch (_: Throwable) { null }

    private fun loadModern(context: Context, item: FileItem, maxDim: Int): Loaded? {
        val file = item.path?.let { File(it) }?.takeIf { it.canRead() }
        val src = if (file != null) ImageDecoder.createSource(file)
        else ImageDecoder.createSource(context.contentResolver, item.uri)
        var ow = 0; var oh = 0
        val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            ow = info.size.width; oh = info.size.height
            val big = max(ow, oh)
            if (big > maxDim) {
                val f = maxDim.toFloat() / big
                decoder.setTargetSize(max(1, (ow * f).toInt()), max(1, (oh * f).toInt()))
            }
        }
        return Loaded(ensureArgb(bmp), ow, oh)
    }

    private fun loadLegacy(context: Context, item: FileItem, maxDim: Int): Loaded? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        Hashing.openInput(context, item)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var ow = opts.outWidth; var oh = opts.outHeight
        if (ow <= 0 || oh <= 0) return null
        var sample = 1
        while (max(ow, oh) / (sample * 2) >= maxDim) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = Hashing.openInput(context, item)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val deg = try {
            val exif = Hashing.openInput(context, item)?.use { androidx.exifinterface.media.ExifInterface(it) }
            when (exif?.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (_: Throwable) { 0f }
        if (deg != 0f) {
            val m = android.graphics.Matrix().apply { postRotate(deg) }
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
            if (deg == 90f || deg == 270f) { val t = ow; ow = oh; oh = t }
        }
        return Loaded(bmp, ow, oh)
    }

    fun ensureArgb(b: Bitmap): Bitmap =
        if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false) ?: b

    /** تحويل الصفحات الأولى من PDF ممسوح ضوئياً إلى صور للمقارنة البصرية (يدعم العربية وكل اللغات). */
    fun renderPdfPages(context: Context, item: FileItem, maxPages: Int = 2, maxDim: Int = 256): List<Bitmap> {
        if (item.size > 80L * 1024 * 1024) return emptyList()
        val out = ArrayList<Bitmap>()
        var pfd: ParcelFileDescriptor? = null
        try {
            val file = item.path?.let { File(it) }?.takeIf { it.canRead() }
            pfd = if (file != null) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            else context.contentResolver.openFileDescriptor(item.uri, "r")
            if (pfd != null) {
                PdfRenderer(pfd).use { renderer ->
                    val count = min(renderer.pageCount, maxPages)
                    for (idx in 0 until count) {
                        renderer.openPage(idx).use { page ->
                            val pw = page.width.coerceAtLeast(1)
                            val ph = page.height.coerceAtLeast(1)
                            val scale = maxDim.toFloat() / max(pw, ph)
                            val tw = max(1, (pw * scale).toInt())
                            val th = max(1, (ph * scale).toInt())
                            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            out.add(bmp)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            out.forEach { it.recycle() }
            out.clear()
        } finally {
            try { pfd?.close() } catch (_: Throwable) { }
        }
        return out
    }

    /** إطارات الفيديو للمقارنة (نسب مئوية من مدة الفيديو). */
    fun videoFrames(context: Context, item: FileItem, fractions: FloatArray): Pair<List<Bitmap>, Long> {
        val mmr = MediaMetadataRetriever()
        val frames = ArrayList<Bitmap>()
        var dur = 0L
        try {
            val file = item.path?.let { File(it) }?.takeIf { it.canRead() }
            if (file != null) mmr.setDataSource(file.absolutePath) else mmr.setDataSource(context, item.uri)
            dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            for (f in fractions) {
                val t = (dur * f * 1000).toLong()
                val fr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
                    mmr.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 192)
                else mmr.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (fr != null) frames.add(ensureArgb(fr))
            }
        } catch (_: Throwable) {
        } finally {
            try { mmr.release() } catch (_: Throwable) { }
        }
        return frames to dur
    }

    fun audioMeta(context: Context, item: FileItem): Triple<Long, String, String> {
        val mmr = MediaMetadataRetriever()
        try {
            val file = item.path?.let { File(it) }?.takeIf { it.canRead() }
            if (file != null) mmr.setDataSource(file.absolutePath) else mmr.setDataSource(context, item.uri)
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            return Triple(dur, title, artist)
        } catch (_: Throwable) {
            return Triple(0L, "", "")
        } finally {
            try { mmr.release() } catch (_: Throwable) { }
        }
    }
}

object Similarity {
    /** مسافة مركّبة بين صورتين (0..128 بت) مع اختبار الانعكاس الأفقي — أقل = أشبه. */
    fun imageDistance(a: ImageFeatures, b: ImageFeatures): Int {
        val direct = Hashing.hamming(a.phash, b.phash) + Hashing.hamming(a.dhash, b.dhash)
        val flipped = Hashing.hamming(a.phash, b.phashFlip) + Hashing.hamming(a.dhash, b.dhashFlip)
        return min(direct, flipped)
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var s = 0f; var na = 0f; var nb = 0f
        val n = min(a.size, b.size)
        for (i in 0 until n) { s += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        val d = sqrt(na) * sqrt(nb)
        return if (d == 0f) 0f else s / d
    }

    fun aspectClose(a: ImageFeatures, b: ImageFeatures, tol: Float = 0.12f): Boolean {
        if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return true
        val ra = a.width.toFloat() / a.height; val rb = b.width.toFloat() / b.height
        // نسمح بالتدوير 90° أيضاً
        return abs(ra - rb) / max(ra, rb) <= tol || abs(ra - 1f / rb) / max(ra, rb) <= tol
    }
}
