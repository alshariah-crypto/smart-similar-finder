package com.similarfinder.app.scan

import com.similarfinder.app.data.FaceTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AudioFingerprintTest {

    private fun synthMelody(
        sampleRate: Int,
        seconds: Int,
        freqs: DoubleArray,
        amps: DoubleArray,
        gain: Double = 1.0,
        noiseAmp: Double = 0.0
    ): ShortArray {
        val total = sampleRate * seconds
        val out = ShortArray(total)
        val rng = Random(42)
        val segLen = total / freqs.size
        for (i in 0 until total) {
            val seg = (i / segLen).coerceAtMost(freqs.lastIndex)
            val t = i.toDouble() / sampleRate
            // مزج نغمة أساسية وتوافقية لإعطاء طاقة متغيرة في النطاقين المنخفض والعالي
            val base = sin(2.0 * PI * freqs[seg] * t) * amps[seg]
            val harm = sin(2.0 * PI * freqs[seg] * 5.0 * t) * (amps[seg] * 0.35)
            val noise = if (noiseAmp > 0.0) (rng.nextDouble() * 2.0 - 1.0) * noiseAmp else 0.0
            val v = ((base + harm) * gain + noise) * 14000.0
            out[i] = v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    @Test
    fun silenceReturnsZero() {
        val silent = ShortArray(16000)
        assertEquals(0L, AudioFingerprint.hashFromPcm(silent, 8000))
    }

    @Test
    fun sameMelodyDifferentVolumeAndLightNoiseMatchesClosely() {
        val freqs = doubleArrayOf(220.0, 330.0, 260.0, 440.0, 196.0, 520.0, 310.0, 480.0, 240.0, 390.0)
        val amps = doubleArrayOf(0.4, 0.9, 0.3, 0.85, 0.5, 0.95, 0.25, 0.8, 0.45, 0.9)
        val a = synthMelody(8000, 10, freqs, amps, gain = 1.0, noiseAmp = 0.0)
        val b = synthMelody(8000, 10, freqs, amps, gain = 0.65, noiseAmp = 0.03)
        val ha = AudioFingerprint.hashFromPcm(a, 8000)
        val hb = AudioFingerprint.hashFromPcm(b, 8000)
        assertNotEquals(0L, ha)
        assertNotEquals(0L, hb)
        val dist = (ha xor hb).countOneBits()
        assertTrue("Expected close acoustic match, got hamming=$dist", dist <= 6)
    }

    @Test
    fun differentMelodyHasHigherHammingDistance() {
        val freqsA = doubleArrayOf(220.0, 330.0, 260.0, 440.0, 196.0, 520.0, 310.0, 480.0, 240.0, 390.0)
        val ampsA = doubleArrayOf(0.4, 0.9, 0.3, 0.85, 0.5, 0.95, 0.25, 0.8, 0.45, 0.9)
        val freqsB = doubleArrayOf(520.0, 180.0, 490.0, 210.0, 460.0, 230.0, 510.0, 190.0, 450.0, 220.0)
        val ampsB = doubleArrayOf(0.95, 0.25, 0.85, 0.35, 0.9, 0.2, 0.8, 0.3, 0.95, 0.25)
        val ha = AudioFingerprint.hashFromPcm(synthMelody(8000, 10, freqsA, ampsA), 8000)
        val hb = AudioFingerprint.hashFromPcm(synthMelody(8000, 10, freqsB, ampsB), 8000)
        val dist = (ha xor hb).countOneBits()
        assertTrue("Expected distant hashes for different melodies, got hamming=$dist", dist >= 14)
    }

    @Test
    fun faceQualityByteRoundTrip() {
        val q = FaceQuality(faceCount = 2, eyesOpenAvg = 0.92f, smileAvg = 0.81f, score = 4.54f, tag = FaceTag.EYES_SMILE)
        val decoded = FaceQuality.fromBytes(q.toBytes())
        assertEquals(q, decoded)
        assertEquals(FaceQuality.NONE, FaceQuality.fromBytes(FaceQuality.NONE.toBytes()))
    }
}
