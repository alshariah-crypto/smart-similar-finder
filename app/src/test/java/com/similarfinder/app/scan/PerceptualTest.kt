package com.similarfinder.app.scan

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** اختبارات JVM خالصة (بدون Android) لدقة البصمات الإدراكية. */
class PerceptualTest {

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** مشهد اصطناعي: خلفية + مستطيلات ودوائر عشوائية (seed ثابت)، بأي دقة. */
    private fun scene(seed: Long, w: Int = 400, h: Int = 300): Px {
        val r = Random(seed)
        val data = IntArray(w * h)
        val bg = rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256))
        data.fill(bg)
        repeat(14) { k ->
            val c = rgb(r.nextInt(256), r.nextInt(256), r.nextInt(256))
            val x0 = r.nextInt(w - 80); val y0 = r.nextInt(h - 80)
            val rw = 40 + r.nextInt(120); val rh = 40 + r.nextInt(120); val rad = 20 + r.nextInt(60)
            for (y in 0 until h) for (x in 0 until w) {
                val inside = if (k % 2 == 0) x in x0 until x0 + rw && y in y0 until y0 + rh
                else (x - x0 - 40) * (x - x0 - 40) + (y - y0 - 40) * (y - y0 - 40) <= rad * rad
                if (inside) data[y * w + x] = c
            }
        }
        return Px(w, h, data)
    }

    /** تصغير بمتوسط المربعات (يحاكي إعادة ضغط/تصغير الصورة). */
    private fun downscale(p: Px, f: Int): Px {
        val nw = p.w / f; val nh = p.h / f
        val out = IntArray(nw * nh)
        for (y in 0 until nh) for (x in 0 until nw) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until f) for (dx in 0 until f) {
                val v = p.data[(y * f + dy) * p.w + x * f + dx]
                r += (v shr 16) and 0xFF; g += (v shr 8) and 0xFF; b += v and 0xFF
            }
            val n = f * f
            out[y * nw + x] = rgb(r / n, g / n, b / n)
        }
        return Px(nw, nh, out)
    }

    private fun brighten(p: Px, add: Int) = Px(p.w, p.h, IntArray(p.data.size) {
        val v = p.data[it]
        rgb(minOf(255, ((v shr 16) and 0xFF) + add), minOf(255, ((v shr 8) and 0xFF) + add), minOf(255, (v and 0xFF) + add))
    })

    private fun noise(p: Px, amp: Int, seed: Long): Px {
        val r = Random(seed)
        return Px(p.w, p.h, IntArray(p.data.size) {
            val v = p.data[it]
            fun c(x: Int) = (x + r.nextInt(2 * amp + 1) - amp).coerceIn(0, 255)
            rgb(c((v shr 16) and 0xFF), c((v shr 8) and 0xFF), c(v and 0xFF))
        })
    }

    private fun dist(a: Px, b: Px) =
        Hashing.hamming(Perceptual.pHash(a), Perceptual.pHash(b)) + Hashing.hamming(Perceptual.dHash(a), Perceptual.dHash(b))

    @Test fun resizedCopyIsVeryClose() {
        for (seed in 1L..8L) {
            val a = scene(seed)
            val d = dist(a, downscale(a, 2))
            assertTrue("seed=$seed dist=$d", d <= 10)
        }
    }

    @Test fun brightnessShiftAndNoiseStayClose() {
        for (seed in 1L..8L) {
            val a = scene(seed)
            val d1 = dist(a, brighten(a, 25))
            val d2 = dist(a, noise(a, 12, seed))
            assertTrue("seed=$seed bright=$d1 noise=$d2", d1 <= 14 && d2 <= 14)
        }
    }

    @Test fun differentScenesAreFar() {
        var minD = 999
        for (s in 10L..25L) for (t in (s + 1)..25L) minD = minOf(minD, dist(scene(s), scene(t)))
        assertTrue("minDist=$minD", minD >= 22)
    }

    @Test fun histogramAndSharpness() {
        val a = scene(3)
        val h = Perceptual.histogram(a)
        assertTrue(Perceptual.histIntersection(h, h) > 0.95f)
        val blurred = noise(downscale(a, 8), 0, 1)
        val up = Px(a.w, a.h, IntArray(a.w * a.h) { blurred.data[minOf(blurred.h - 1, (it / a.w) / 8) * blurred.w + minOf(blurred.w - 1, (it % a.w) / 8)] })
        assertTrue(Perceptual.sharpness(a) > 0f)
        val ha = Perceptual.histogram(up)
        assertTrue(Perceptual.histIntersection(h, ha) > 0.7f)
    }

    @Test fun horizontallyMirroredCopyIsDetected() {
        val a = scene(7)
        val flipped = Px(a.w, a.h, IntArray(a.data.size) { idx ->
            val y = idx / a.w
            val x = idx % a.w
            a.data[y * a.w + (a.w - 1 - x)]
        })
        val fa = Perceptual.features(a, a.w, a.h)
        val fb = Perceptual.features(flipped, flipped.w, flipped.h)
        val d = Similarity.imageDistance(fa, fb)
        assertTrue("flippedDist=$d", d <= 6)
    }

    @Test fun featuresSerializationRoundTrip() {
        val f = Perceptual.features(scene(4), 400, 300)
        val g = ImageFeatures.fromBytes(f.toBytes())
        assertTrue(f.phash == g.phash && f.dhash == g.dhash && f.phashFlip == g.phashFlip && f.dhashFlip == g.dhashFlip && g.width == 400)
    }
}
