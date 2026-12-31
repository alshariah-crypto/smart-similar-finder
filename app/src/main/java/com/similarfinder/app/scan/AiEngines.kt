package com.similarfinder.app.scan

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.text.textembedder.TextEmbedder
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder

/**
 * محركات الذكاء الاصطناعي المحلية (تعمل بدون إنترنت وبدون إرسال بياناتك لأي جهة):
 *  - MobileNetV3 لاستخراج "بصمة دلالية" للصور (Image Embeddings) — تكتشف الصور المتشابهة في المحتوى
 *    حتى لو اختلف الحجم/الضغط/القص/الفلتر.
 *  - Universal Sentence Encoder لاستخراج "بصمة معنى" للنصوص (Text Embeddings).
 */
class AiEngines(private val context: Context) {
    private var imageEmbedder: ImageEmbedder? = null
    private var textEmbedder: TextEmbedder? = null
    private var imgFailed = false
    private var txtFailed = false

    val imageAvailable: Boolean get() = ensureImage() != null
    val textAvailable: Boolean get() = ensureText() != null

    @Synchronized
    private fun ensureImage(): ImageEmbedder? {
        if (imageEmbedder != null || imgFailed) return imageEmbedder
        try {
            val opts = ImageEmbedder.ImageEmbedderOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("image_embedder.tflite").build())
                .setL2Normalize(true)
                .setRunningMode(RunningMode.IMAGE)
                .build()
            imageEmbedder = ImageEmbedder.createFromOptions(context, opts)
        } catch (_: Throwable) { imgFailed = true }
        return imageEmbedder
    }

    @Synchronized
    private fun ensureText(): TextEmbedder? {
        if (textEmbedder != null || txtFailed) return textEmbedder
        try {
            val opts = TextEmbedder.TextEmbedderOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("text_embedder.tflite").build())
                .setL2Normalize(true)
                .build()
            textEmbedder = TextEmbedder.createFromOptions(context, opts)
        } catch (_: Throwable) { txtFailed = true }
        return textEmbedder
    }

    @Synchronized
    fun embedImage(bmp: Bitmap): FloatArray? = try {
        ensureImage()?.embed(BitmapImageBuilder(bmp).build())
            ?.embeddingResult()?.embeddings()?.firstOrNull()?.floatEmbedding()
    } catch (_: Throwable) { null }

    @Synchronized
    fun embedText(text: String): FloatArray? = try {
        ensureText()?.embed(text)?.embeddingResult()?.embeddings()?.firstOrNull()?.floatEmbedding()
    } catch (_: Throwable) { null }

    fun close() {
        try { imageEmbedder?.close() } catch (_: Throwable) { }
        try { textEmbedder?.close() } catch (_: Throwable) { }
        imageEmbedder = null; textEmbedder = null
    }
}
