package com.similarfinder.app.scan

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.similarfinder.app.data.FileItem
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * استخراج بصمة صوتية حقيقية (64 بت) من محتوى الصوت الفعلي عبر MediaExtractor + MediaCodec،
 * لاكتشاف نفس الأغنية أو التلاوة أو رسالة واتساب الصوتية حتى مع اختلاف الاسم والصيغة والضغط.
 */
object AudioFingerprint {

    /**
     * يبني بصمة 64-بت من عينات PCM أحادية (16-bit signed):
     * يقسم المقطع إلى 33 نافذة زمنية ويقيس لكل نافذة:
     *  - طاقة التردد المنخفض (متوسط متحرك)
     *  - طاقة التردد العالي (الفروق المتتالية)
     * ثم يشفّر الفروق الزمنية بين كل نافذتين متجاورتين (32 × 2 = 64 بت)، مما يجعل البصمة مقاومة لتغير الصوت والضغط.
     */
    fun hashFromPcm(samples: ShortArray, sampleRate: Int): Long {
        if (samples.size < 2048 || sampleRate <= 0) return 0L
        val frames = 33
        val frameLen = samples.size / frames
        if (frameLen < 32) return 0L

        val lowE = DoubleArray(frames)
        val highE = DoubleArray(frames)
        for (f in 0 until frames) {
            val start = f * frameLen
            val end = start + frameLen
            var lowAcc = 0.0
            var highAcc = 0.0
            var prev = samples[start].toDouble()
            var smooth = prev
            for (i in start + 1 until end) {
                val cur = samples[i].toDouble()
                // مرشح تمرير منخفض بسيط + مرشح تمرير عالٍ
                smooth = 0.85 * smooth + 0.15 * cur
                val diff = cur - prev
                lowAcc += smooth * smooth
                highAcc += diff * diff
                prev = cur
            }
            lowE[f] = sqrt(lowAcc / frameLen)
            highE[f] = sqrt(highAcc / frameLen)
        }

        // تجاهل المقاطع الصامتة تماماً
        if (lowE.max() < 25.0 && highE.max() < 25.0) return 0L

        var hash = 0L
        var bit = 0
        for (f in 0 until 32) {
            if (lowE[f + 1] > lowE[f] * 1.01) hash = hash or (1L shl bit)
            bit++
            if (highE[f + 1] > highE[f] * 1.01) hash = hash or (1L shl bit)
            bit++
        }
        return hash
    }

    /** يفك أول ~14 ثانية صوتية من الملف ويحسب بصمته الصوتية (يعيد 0 عند التعذر). */
    fun extract(context: Context, item: FileItem): Long {
        if (item.size > 150L * 1024 * 1024) return 0L
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            val file = item.path?.let { File(it) }?.takeIf { it.canRead() }
            if (file != null) extractor.setDataSource(file.absolutePath)
            else extractor.setDataSource(context, item.uri, null)

            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    trackIdx = i; format = f; break
                }
            }
            if (trackIdx < 0 || format == null) return 0L
            extractor.selectTrack(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0L
            val durUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val sr = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1) else 1

            // تخطي أول ثانيتين إن كان الملف أطول من 18 ثانية لتجنب الصمت البدائي
            if (durUs > 18_000_000L) {
                extractor.seekTo(2_000_000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            // نجمع ~12 ثانية بدقة مخفضة (downsampled ~8kHz mono) لتقليل استهلاك الذاكرة والوقت
            val step = (sr / 8000).coerceAtLeast(1)
            val targetSamples = 8000 * 12
            val pcm = ShortArray(targetSamples)
            var count = 0
            var sampleCounter = 0

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadline = System.currentTimeMillis() + 3500L

            while (!outputDone && count < targetSamples && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        if (buf != null) {
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val totalShorts = sb.remaining()
                        var i = 0
                        while (i + ch <= totalShorts && count < targetSamples) {
                            var mono = 0
                            for (c in 0 until ch) mono += sb.get(i + c).toInt()
                            if (sampleCounter % step == 0) {
                                pcm[count++] = (mono / ch).toShort()
                            }
                            sampleCounter++
                            i += ch
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
            if (count < 2048) return 0L
            val trimmed = if (count == pcm.size) pcm else pcm.copyOf(count)
            return hashFromPcm(trimmed, sr / step)
        } catch (_: Throwable) {
            return 0L
        } finally {
            try { codec?.stop() } catch (_: Throwable) { }
            try { codec?.release() } catch (_: Throwable) { }
            try { extractor.release() } catch (_: Throwable) { }
        }
    }
}
