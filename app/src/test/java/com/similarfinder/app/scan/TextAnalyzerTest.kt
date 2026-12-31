package com.similarfinder.app.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextAnalyzerTest {
    private val base = ("تقرير المبيعات السنوي للشركة يوضح نمو الإيرادات في الربع الأول مقارنة بالعام الماضي " +
        "مع زيادة ملحوظة في عدد العملاء الجدد وانخفاض في تكاليف التشغيل بفضل الأتمتة وتحسين سلاسل الإمداد " +
        "كما يتضمن التقرير خطة التوسع في الأسواق الجديدة وتوصيات الإدارة للعام القادم ").repeat(6)

    @Test fun normalizeRemovesDiacriticsAndUnifiesLetters() {
        assertEquals(listOf("اسلام", "مدرسه"), TextAnalyzer.normalize("إِسْلام مَدْرَسَة"))
    }

    @Test fun identicalAndNearDuplicateTextAreSimilar() {
        val a = TextAnalyzer.features(base)!!
        val b = TextAnalyzer.features(base + " ملحوظة إضافية قصيرة في النهاية")!!
        assertTrue("jaccard=${a.jaccard(b)}", a.jaccard(b) > 0.8f)
        assertEquals(1f, a.jaccard(a), 0.0001f)
        assertTrue(java.lang.Long.bitCount(a.simhash xor b.simhash) < 12)
    }

    @Test fun differentTextsAreDissimilar() {
        val a = TextAnalyzer.features(base)!!
        val other = "the quick brown fox jumps over the lazy dog while the cat sleeps on the warm sofa near the window ".repeat(8)
        val b = TextAnalyzer.features(other)!!
        assertTrue("jaccard=${a.jaccard(b)}", a.jaccard(b) < 0.1f)
    }

    @Test fun serializationRoundTrip() {
        val a = TextAnalyzer.features(base)!!
        val b = TextFeatures.fromBytes(a.toBytes())
        assertEquals(a.simhash, b.simhash); assertEquals(a.length, b.length)
        assertNotNull(b.sketch); assertEquals(a.sketch.toList(), b.sketch.toList())
    }

    @Test fun tooShortTextHasNoFeatures() {
        assertEquals(null, TextAnalyzer.features("نص قصير"))
    }
}
