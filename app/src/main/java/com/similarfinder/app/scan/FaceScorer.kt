package com.similarfinder.app.scan

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.similarfinder.app.data.FaceTag
import com.similarfinder.app.data.FileItem
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

data class FaceQuality(
    val faceCount: Int,
    val eyesOpenAvg: Float,
    val smileAvg: Float,
    val score: Float,
    val tag: FaceTag
) {
    fun toBytes(): ByteArray {
        val bb = ByteBuffer.allocate(4 + 4 + 4 + 4 + 4)
        bb.putInt(faceCount)
        bb.putFloat(eyesOpenAvg)
        bb.putFloat(smileAvg)
        bb.putFloat(score)
        bb.putInt(tag.ordinal)
        return bb.array()
    }

    companion object {
        val NONE = FaceQuality(0, -1f, -1f, 0f, FaceTag.NONE)

        fun fromBytes(b: ByteArray): FaceQuality {
            val bb = ByteBuffer.wrap(b)
            val fc = bb.int
            val eyes = bb.float
            val smile = bb.float
            val sc = bb.float
            val ord = bb.int
            val tag = FaceTag.entries.getOrElse(ord) { FaceTag.NONE }
            return FaceQuality(fc, eyes, smile, sc, tag)
        }
    }
}

/**
 * محرك ذكاء الوجوه المحلي (ML Kit Face Detection): يقيّم الصور المتشابهة لاختيار اللقطة الأفضل
 * (عيون مفتوحة + ابتسامة + وجه واضح) دون إرسال أي صورة للإنترنت.
 */
class FaceScorer {
    private var detector: FaceDetector? = null
    private var failed = false

    @Synchronized
    private fun ensure(): FaceDetector? {
        if (detector != null || failed) return detector
        try {
            val opts = FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.10f)
                .build()
            detector = FaceDetection.getClient(opts)
        } catch (_: Throwable) {
            failed = true
        }
        return detector
    }

    @Synchronized
    fun scoreBitmap(bmp: Bitmap): FaceQuality {
        val det = ensure() ?: return FaceQuality.NONE
        return try {
            val faces = Tasks.await(det.process(InputImage.fromBitmap(bmp, 0)), 4, TimeUnit.SECONDS)
            if (faces.isNullOrEmpty()) return FaceQuality.NONE
            var eyeSum = 0f
            var eyeCnt = 0
            var smileSum = 0f
            var smileCnt = 0
            var anyClosed = false
            for (f in faces) {
                val l = f.leftEyeOpenProbability
                val r = f.rightEyeOpenProbability
                if (l != null && r != null) {
                    val avg = (l + r) / 2f
                    eyeSum += avg
                    eyeCnt++
                    if (l < 0.35f || r < 0.35f) anyClosed = true
                }
                f.smilingProbability?.let { s ->
                    smileSum += s
                    smileCnt++
                }
            }
            val eyesAvg = if (eyeCnt > 0) eyeSum / eyeCnt else -1f
            val smileAvg = if (smileCnt > 0) smileSum / smileCnt else -1f

            val tag = when {
                anyClosed || (eyesAvg in 0f..0.45f) -> FaceTag.EYES_CLOSED
                eyesAvg >= 0.70f && smileAvg >= 0.55f -> FaceTag.EYES_SMILE
                eyesAvg >= 0.70f -> FaceTag.EYES_OPEN
                else -> FaceTag.NONE
            }
            var sc = 0f
            if (eyesAvg >= 0f) {
                sc += if (anyClosed) -3.5f else (eyesAvg - 0.5f) * 6.0f
            }
            if (smileAvg >= 0f) {
                sc += smileAvg * 2.5f
            }
            FaceQuality(faces.size, eyesAvg, smileAvg, sc, tag)
        } catch (_: Throwable) {
            FaceQuality.NONE
        }
    }

    fun scoreItem(context: Context, item: FileItem, cache: FeatureCache): FaceQuality {
        val k = "face1:" + item.cacheKey
        cache.get(k)?.let { b -> return FaceQuality.fromBytes(b) }
        val loaded = BitmapLoader.load(context, item, 480) ?: return FaceQuality.NONE
        return try {
            val q = scoreBitmap(loaded.bitmap)
            cache.put(k, q.toBytes())
            q
        } finally {
            loaded.bitmap.recycle()
        }
    }

    fun close() {
        try { detector?.close() } catch (_: Throwable) { }
        detector = null
    }
}
