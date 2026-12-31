package com.similarfinder.app.data

import android.net.Uri

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, OTHER }

/** نوع التطابق الذي وُجدت به المجموعة. */
enum class MatchReason {
    EXACT,          // محتوى مطابق 100% (SHA-256)
    SIMILAR_IMAGE,  // تشابه بصري (pHash + dHash + ألوان)
    AI_IMAGE,       // تشابه دلالي بالذكاء الاصطناعي (Embeddings)
    SIMILAR_VIDEO,  // تشابه فيديو (إطارات مفتاحية + مدة)
    SIMILAR_AUDIO,  // تشابه صوت (العنوان/الفنان + المدة)
    SIMILAR_TEXT,   // تشابه مستندات (MinHash/SimHash)
    AI_TEXT,        // تشابه معنوي للنص بالذكاء الاصطناعي
    SIMILAR_SIZE    // حجم متقارب (احتمال أقل)
}

data class FileItem(
    val id: String,                 // مفتاح فريد (المسار أو معرف MediaStore)
    val uri: Uri,
    val path: String?,
    val name: String,
    val size: Long,
    val modified: Long,             // بالمللي ثانية
    val mime: String,
    val kind: FileKind,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val isMediaStore: Boolean = false
) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    val folder: String get() = path?.substringBeforeLast('/', "") ?: ""
    val cacheKey: String get() = "${path ?: uri}|$size|$modified"
}

data class DuplicateGroup(
    val id: Int,
    val kind: FileKind,
    val reason: MatchReason,
    /** نسبة التشابه 0..100 (الحد الأدنى داخل المجموعة) */
    val similarity: Int,
    val items: List<FileItem>,
    /** العناصر التي يقترح الذكاء الاصطناعي الاحتفاظ بها (الأفضل جودة) */
    val keepId: String,
    /** أفضل نسخة حسب تحليل الذكاء الاصطناعي (ثابتة حتى لو غيّر المستخدم الأصل) */
    val bestId: String = keepId
) {
    val reclaimable: Long get() = items.filter { it.id != keepId }.sumOf { it.size }
}

enum class KeepRule { BEST, OLDEST, NEWEST, LARGEST }

enum class ScanMode(val kinds: Set<FileKind>) {
    ALL(setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO, FileKind.DOCUMENT, FileKind.OTHER)),
    IMAGES(setOf(FileKind.IMAGE)),
    VIDEOS(setOf(FileKind.VIDEO)),
    DOCUMENTS(setOf(FileKind.DOCUMENT)),
    AUDIO(setOf(FileKind.AUDIO)),
    OTHER(setOf(FileKind.OTHER)),
    SIZE(setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO, FileKind.DOCUMENT, FileKind.OTHER))
}

data class ScanSettings(
    /** حساسية التشابه البصري: 0 = صارم جداً ... 100 = متساهل */
    val visualSensitivity: Int = 35,
    val useAi: Boolean = true,
    val aiThreshold: Float = 0.92f,
    val textThreshold: Float = 0.80f,
    val sizeTolerancePercent: Float = 1.0f,
    val minFileSizeKb: Int = 10,
    val includeHidden: Boolean = false
)

data class ScanProgress(
    val stage: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val currentName: String = ""
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}
