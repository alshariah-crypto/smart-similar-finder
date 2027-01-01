package com.similarfinder.app.scan

import android.content.Context
import com.similarfinder.app.data.FileItem
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream
import kotlin.math.min

class TextFeatures(
    val length: Int,          // عدد الكلمات
    val simhash: Long,
    val sketch: LongArray     // أصغر 128 بصمة shingle (MinHash)
) {
    fun toBytes(): ByteArray {
        val bb = ByteBuffer.allocate(4 + 8 + 4 + sketch.size * 8)
        bb.putInt(length); bb.putLong(simhash); bb.putInt(sketch.size)
        sketch.forEach { bb.putLong(it) }
        return bb.array()
    }

    companion object {
        const val K = 128
        fun fromBytes(b: ByteArray): TextFeatures {
            val bb = ByteBuffer.wrap(b)
            val len = bb.int; val sh = bb.long; val n = bb.int
            return TextFeatures(len, sh, LongArray(n) { bb.long })
        }
    }

    /** تقدير معامل Jaccard بين مستندين. */
    fun jaccard(o: TextFeatures): Float {
        if (sketch.isEmpty() || o.sketch.isEmpty()) return 0f
        var i = 0; var j = 0; var taken = 0; var both = 0
        while (taken < K && (i < sketch.size || j < o.sketch.size)) {
            val a = if (i < sketch.size) sketch[i] else Long.MAX_VALUE
            val b = if (j < o.sketch.size) o.sketch[j] else Long.MAX_VALUE
            if (a == b) { both++; i++; j++ } else if (a < b) i++ else j++
            taken++
        }
        return if (taken == 0) 0f else both.toFloat() / taken
    }
}

object TextAnalyzer {
    private var pdfInit = false
    private val tagRegex = Regex("<[^>]+>")
    private val xmlEntity = Regex("&[a-zA-Z#0-9]+;")

    private val textExt = setOf("txt", "md", "csv", "json", "xml", "log", "tex", "rtf", "html", "htm", "srt", "ini", "yml", "yaml")
    private val zipDocExt = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub")

    fun canExtract(item: FileItem): Boolean {
        val e = item.extension
        return e in textExt || e in zipDocExt || e == "pdf"
    }

    fun extract(context: Context, item: FileItem, maxChars: Int = 80_000): String? = try {
        val e = item.extension
        val raw = when {
            e == "pdf" -> extractPdf(context, item)
            e in zipDocExt -> extractZipDoc(context, item, e, maxChars)
            e in textExt -> Hashing.openInput(context, item)?.use { readLimited(it, 400_000) }
            else -> null
        }
        raw?.let { if (e in setOf("html", "htm", "xml")) stripTags(it) else it }?.take(maxChars)
    } catch (_: Throwable) { null }

    private val pdfLock = Any()

    private fun extractPdf(context: Context, item: FileItem): String? {
        if (!pdfInit) {
            synchronized(pdfLock) {
                if (!pdfInit) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfInit = true
                }
            }
        }
        if (item.size > 80L * 1024 * 1024) return null
        return Hashing.openInput(context, item)?.use { ins ->
            PDDocument.load(ins).use { doc ->
                val st = PDFTextStripper()
                st.startPage = 1
                st.endPage = min(doc.numberOfPages, 12)
                st.getText(doc)
            }
        }
    }

    private fun extractZipDoc(context: Context, item: FileItem, ext: String, maxChars: Int): String? {
        val sb = StringBuilder()
        Hashing.openInput(context, item)?.use { raw ->
            ZipInputStream(raw.buffered()).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && sb.length < maxChars) {
                    val n = entry.name
                    val wanted = when (ext) {
                        "docx" -> n == "word/document.xml"
                        "xlsx" -> n == "xl/sharedStrings.xml"
                        "pptx" -> n.startsWith("ppt/slides/slide") && n.endsWith(".xml")
                        "odt", "ods", "odp" -> n == "content.xml"
                        "epub" -> n.endsWith(".xhtml") || n.endsWith(".html")
                        else -> false
                    }
                    if (wanted) sb.append(stripTags(readLimited(zip, 2_000_000))).append(' ')
                    entry = zip.nextEntry
                }
            }
        }
        return sb.toString().ifBlank { null }
    }

    private fun readLimited(ins: InputStream, limit: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < limit) {
            val n = ins.read(buf, 0, min(buf.size, limit - total))
            if (n < 0) break
            out.write(buf, 0, n); total += n
        }
        return out.toString("UTF-8")
    }

    private fun stripTags(s: String) = s.replace(tagRegex, " ").replace(xmlEntity, " ")

    /** تطبيع: أحرف صغيرة، حذف التشكيل والتطويل، توحيد الهمزات والياء/التاء المربوطة. */
    fun normalize(text: String): List<String> {
        val sb = StringBuilder(text.length)
        for (ch0 in text) {
            var ch = ch0.lowercaseChar()
            if (ch in '\u064B'..'\u0652' || ch == '\u0640') continue
            ch = when (ch) {
                'أ', 'إ', 'آ' -> 'ا'
                'ى' -> 'ي'
                'ة' -> 'ه'
                else -> ch
            }
            sb.append(if (ch.isLetterOrDigit()) ch else ' ')
        }
        return sb.split(' ').filter { it.isNotEmpty() }
    }

    private fun hash64(s: String): Long {
        var h = -3750763034362895579L
        for (c in s) { h = (h xor c.code.toLong()) * 1099511628211L }
        h = h xor (h ushr 33); h *= -49064778989728563L; h = h xor (h ushr 33)
        return h
    }

    fun features(text: String): TextFeatures? {
        val words = normalize(text)
        if (words.size < 8) return null
        val wh = LongArray(words.size) { hash64(words[it]) }
        // SimHash
        val acc = IntArray(64)
        for (h in wh) for (b in 0 until 64) acc[b] += if ((h shr b) and 1L == 1L) 1 else -1
        var sim = 0L
        for (b in 0 until 64) if (acc[b] > 0) sim = sim or (1L shl b)
        // MinHash (bottom-k) على shingles من 3 كلمات
        val set = HashSet<Long>()
        val n = 3
        if (words.size < n) wh.forEach { set.add(it) }
        else for (i in 0..words.size - n) set.add(hash64(words[i] + " " + words[i + 1] + " " + words[i + 2]))
        val sketch = set.sorted().take(TextFeatures.K).toLongArray()
        return TextFeatures(words.size, sim, sketch)
    }
}
