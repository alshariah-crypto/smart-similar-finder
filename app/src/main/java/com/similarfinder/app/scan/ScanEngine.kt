package com.similarfinder.app.scan

import android.content.Context
import com.similarfinder.app.R
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.data.MatchReason
import com.similarfinder.app.data.ScanMode
import com.similarfinder.app.data.ScanProgress
import com.similarfinder.app.data.ScanSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ScanResult(
    val groups: List<DuplicateGroup>,
    val scannedFiles: Int,
    val aiImageUsed: Boolean,
    val aiTextUsed: Boolean,
    val elapsedMs: Long
)

/** رابط بين عنصرين مشابهين (فهارس داخل قائمة الممثلين). */
internal class Edge(val a: Int, val b: Int, val sim: Int, val aiOnly: Boolean)

internal data class RawCluster(val indices: List<Int>, val minSim: Int, val allAi: Boolean)

/**
 * تجميع محكم يمنع تأثير السلسلة (Chaining): لا ينضم عنصر لمجموعة إلا إذا كان متشابهاً
 * مباشرةً مع العناصر القائمة فيها (كلها للمجموعات الصغيرة، أو >= 60% للكبرى)، مع سقف منطقي.
 */
internal object Clustering {
    const val MAX_CLUSTER_SIZE = 50

    fun group(nodeCount: Int, edges: Collection<Edge>, maxSize: Int = MAX_CLUSTER_SIZE): List<RawCluster> {
        if (edges.isEmpty() || nodeCount <= 1) return emptyList()
        val sorted = edges.sortedByDescending { it.sim }
        val adj = HashMap<Int, HashMap<Int, Edge>>()
        for (e in sorted) {
            adj.getOrPut(e.a) { HashMap() }[e.b] = e
            adj.getOrPut(e.b) { HashMap() }[e.a] = e
        }
        val assigned = BooleanArray(nodeCount)
        val result = ArrayList<RawCluster>()

        for (seed in sorted) {
            if (assigned[seed.a] || assigned[seed.b]) continue
            val members = ArrayList<Int>().apply { add(seed.a); add(seed.b) }
            assigned[seed.a] = true
            assigned[seed.b] = true
            var minSim = seed.sim
            var allAi = seed.aiOnly

            // مرشحون: الجيران المباشرون لنواة المجموعة مرتبون حسب أعلى تشابه
            val candidates = LinkedHashMap<Int, Int>()
            for (u in members) {
                adj[u]?.forEach { (v, e) ->
                    if (!assigned[v]) {
                        val prev = candidates[v]
                        if (prev == null || e.sim > prev) candidates[v] = e.sim
                    }
                }
            }
            val orderedCands = candidates.entries.sortedByDescending { it.value }.map { it.key }
            for (cand in orderedCands) {
                if (members.size >= maxSize) break
                if (assigned[cand]) continue
                val nbrs = adj[cand] ?: continue
                var links = 0
                var candMin = 100
                var candAllAi = true
                for (m in members) {
                    val e = nbrs[m]
                    if (e != null) {
                        links++
                        candMin = min(candMin, e.sim)
                        candAllAi = candAllAi && e.aiOnly
                    }
                }
                val required = if (members.size <= 3) members.size else ((members.size * 6 + 9) / 10)
                if (links >= required) {
                    members.add(cand)
                    assigned[cand] = true
                    minSim = min(minSim, candMin)
                    allAi = allAi && candAllAi
                }
            }
            result.add(RawCluster(members.sorted(), minSim, allAi))
        }
        return result
    }
}

private class Cluster(val reps: List<FileItem>, val reason: MatchReason, val sim: Int)

/**
 * محرك الفحص الرئيسي. المراحل:
 *  1) جمع الملفات   2) تطابق تام (حجم ← بصمة سريعة ← SHA-256)
 *  3) تشابه المحتوى حسب النوع (صور/فيديو/صوت/مستندات) بالبصمات الإدراكية + الذكاء الاصطناعي
 *  4) اقتراح "الأفضل للاحتفاظ" داخل كل مجموعة.
 */
class ScanEngine(private val context: Context) {
    private val cache = FeatureCache(context)
    private val ai = AiEngines(context)
    private val faceScorer = FaceScorer()
    private fun s(id: Int) = context.getString(id)

    suspend fun scan(
        mode: ScanMode,
        settings: ScanSettings,
        onProgress: (ScanProgress) -> Unit
    ): ScanResult = withContext(Dispatchers.Default) {
        try {
            val t0 = System.currentTimeMillis()
            onProgress(ScanProgress(s(R.string.stage_listing)))
            val allListed = FileLister.listAll(context, settings) { n -> onProgress(ScanProgress(s(R.string.stage_listing), n, 0)) }
            val all = allListed.filter { it.kind in mode.kinds }
            ensureActive()

            val groups = ArrayList<DuplicateGroup>()
            var gid = 0
            val sharp = ConcurrentHashMap<String, Float>()
            val dims = ConcurrentHashMap<String, Pair<Int, Int>>()
            val faces = ConcurrentHashMap<String, FaceQuality>()

            if (mode == ScanMode.SIZE) {
                groups += sizeGroups(all, settings, gid).also { gid += it.size }
                return@withContext finish(groups, all.size, false, false, t0)
            }
            if (mode == ScanMode.BLURRY) {
                groups += blurryGroups(all, settings, onProgress)
                return@withContext finish(groups, all.size, false, false, t0)
            }
            if (mode == ScanMode.LARGE) {
                groups += largeGroups(all, settings)
                return@withContext finish(groups, all.size, false, false, t0)
            }
            if (mode == ScanMode.WHATSAPP_SENT) {
                groups += whatsappSentGroups(all)
                return@withContext finish(groups, all.size, false, false, t0)
            }
            if (mode == ScanMode.OLD_SCREENSHOTS) {
                groups += oldScreenshotGroups(all)
                return@withContext finish(groups, all.size, false, false, t0)
            }

            // ---- تطابق تام ----
            val exactGroups = findExact(all, onProgress)
            val exactMembers = HashMap<String, List<FileItem>>()   // rep.id -> أعضاء المجموعة التامة
            val inExact = HashSet<String>()
            for (g in exactGroups) {
                exactMembers[g.first().id] = g
                g.forEach { inExact.add(it.id) }
            }
            val reps = all.filter { !inExact.contains(it.id) || exactMembers.containsKey(it.id) }
            ensureActive()

            val clusters = ArrayList<Cluster>()
            var aiImg = false
            var aiTxt = false

            val imgReps = reps.filter { it.kind == FileKind.IMAGE }
            if (imgReps.size > 1) {
                val (cl, used) = imageClusters(imgReps, settings, onProgress, sharp, dims)
                clusters += cl; aiImg = used
            }
            val vidReps = reps.filter { it.kind == FileKind.VIDEO }
            if (vidReps.size > 1) clusters += videoClusters(vidReps, settings, onProgress)
            val audReps = reps.filter { it.kind == FileKind.AUDIO }
            if (audReps.size > 1) clusters += audioClusters(audReps, onProgress)
            val docReps = reps.filter { it.kind == FileKind.DOCUMENT }
            if (docReps.size > 1) {
                val (cl, used) = documentClusters(docReps, settings, onProgress)
                clusters += cl; aiTxt = used
            }

            // ---- ذكاء الوجوه (Best-Shot Face AI): يُشغّل فقط على الصور المتشابهة لاختيار أفضل لقطة ----
            val faceCandidates = clusters
                .filter { it.reps.first().kind == FileKind.IMAGE && (it.reason == MatchReason.SIMILAR_IMAGE || it.reason == MatchReason.AI_IMAGE) }
                .flatMap { c -> c.reps }
                .distinctBy { it.id }
            if (faceCandidates.isNotEmpty() && settings.useAi) {
                val fc = Counter(s(R.string.stage_faces), faceCandidates.size, onProgress)
                parallel(faceCandidates, 2) { item ->
                    val q = faceScorer.scoreItem(context, item, cache)
                    if (q.faceCount > 0) faces[item.id] = q
                    fc.tick(item.name)
                }
            }

            onProgress(ScanProgress(s(R.string.stage_compare)))
            val used = HashSet<String>()
            for (c in clusters) {
                val members = c.reps.flatMap { exactMembers[it.id] ?: listOf(it) }
                members.forEach { used.add(it.id) }
                groups += makeGroup(gid++, c.reps.first().kind, c.reason, c.sim, members, sharp, dims, faces)
            }
            for (g in exactGroups) {
                if (g.any { used.contains(it.id) }) continue
                groups += makeGroup(gid++, g.first().kind, MatchReason.EXACT, 100, g, sharp, dims, faces)
            }
            if (mode == ScanMode.ALL && allListed.isNotEmpty()) {
                try { cache.pruneStale(allListed.mapTo(HashSet(allListed.size)) { it.cacheKey }) } catch (_: Throwable) { }
            }
            finish(groups, all.size, aiImg, aiTxt, t0)
        } finally {
            ai.close()
            faceScorer.close()
            try { cache.close() } catch (_: Throwable) { }
        }
    }

    /** البحث العكسي (Share-to-Find): يبحث في كامل الهاتف عن كل النسخ والمشابهات لملف واحد مُشارك. */
    suspend fun findSimilarTo(
        targetUri: android.net.Uri,
        targetMime: String?,
        settings: ScanSettings,
        onProgress: (ScanProgress) -> Unit
    ): ScanResult = withContext(Dispatchers.Default) {
        try {
            val t0 = System.currentTimeMillis()
            onProgress(ScanProgress(s(R.string.stage_listing)))
            val target = resolveSharedTarget(targetUri, targetMime) ?: return@withContext finish(emptyList(), 0, false, false, t0)
            val all = FileLister.listAll(context, settings.copy(minFileSizeKb = 1)) { n ->
                onProgress(ScanProgress(s(R.string.stage_listing), n, 0))
            }.filter { it.kind == target.kind }
            ensureActive()

            val targetFullHash = Hashing.fullHash(context, target)
            val matched = java.util.Collections.synchronizedList(ArrayList<Pair<FileItem, Int>>())

            when (target.kind) {
                FileKind.IMAGE -> {
                    val loaded = BitmapLoader.load(context, target, 256)
                    val tf = loaded?.let { Perceptual.features(it.bitmap, it.origW, it.origH) }
                    val useAi = settings.useAi && ai.imageAvailable
                    val te = if (useAi && loaded != null) ai.embedImage(loaded.bitmap) else null
                    loaded?.bitmap?.recycle()

                    val sens = settings.visualSensitivity.coerceIn(0, 100)
                    val maxSum = 8 + (sens * 0.42).toInt()
                    val histMin = 0.65f - sens * 0.004f
                    val counter = Counter(s(R.string.stage_shared_search), all.size, onProgress)
                    parallel(all, 4) { cand ->
                        var bestSim = 0
                        if (targetFullHash != null && cand.size == target.size) {
                            val ch = cache.get("fh1:" + cand.cacheKey)?.let { String(it) }
                                ?: Hashing.fullHash(context, cand)?.also { cache.put("fh1:" + cand.cacheKey, it.toByteArray()) }
                            if (ch == targetFullHash) bestSim = 100
                        }
                        if (bestSim < 100 && tf != null) {
                            val fk = "img2:" + cand.cacheKey
                            val ek = "emb1:" + cand.cacheKey
                            var f = cache.get(fk)?.let { ImageFeatures.fromBytes(it) }
                            var e = if (useAi) cache.get(ek)?.let { Codec.toFloats(it) } else null
                            if (f == null || (useAi && e == null)) {
                                val cl = BitmapLoader.load(context, cand, 256)
                                if (cl != null) {
                                    if (f == null) { f = Perceptual.features(cl.bitmap, cl.origW, cl.origH); cache.put(fk, f.toBytes()) }
                                    if (useAi && e == null) { e = ai.embedImage(cl.bitmap); if (e != null) cache.put(ek, Codec.floats(e)) }
                                    cl.bitmap.recycle()
                                }
                            }
                            if (f != null) {
                                val dist = Similarity.imageDistance(tf, f)
                                if (dist <= maxSum && Similarity.aspectClose(tf, f) && Perceptual.histIntersection(tf.hist, f.hist) >= histMin) {
                                    bestSim = max(bestSim, (100 * (1 - dist / 64f)).toInt().coerceIn(0, 99))
                                }
                            }
                            if (te != null && e != null) {
                                val c = Similarity.cosine(te, e)
                                if (c >= settings.aiThreshold) {
                                    bestSim = max(bestSim, (c * 100).toInt().coerceIn(0, 99))
                                }
                            }
                        }
                        if (bestSim > 0) matched.add(cand to bestSim)
                        counter.tick(cand.name)
                    }
                }
                FileKind.AUDIO -> {
                    val tfp = AudioFingerprint.extract(context, target)
                    val counter = Counter(s(R.string.stage_shared_search), all.size, onProgress)
                    parallel(all, 3) { cand ->
                        var sim = 0
                        if (targetFullHash != null && cand.size == target.size && Hashing.fullHash(context, cand) == targetFullHash) {
                            sim = 100
                        } else if (tfp != 0L) {
                            val k = "afp1:" + cand.cacheKey
                            val cfp = cache.get(k)?.let { Codec.toLongs(it).firstOrNull() ?: 0L }
                                ?: AudioFingerprint.extract(context, cand).also { cache.put(k, Codec.longs(it)) }
                            if (cfp != 0L) {
                                val dist = Hashing.hamming(tfp, cfp)
                                if (dist <= 10) sim = (100 * (1 - dist / 64f)).toInt().coerceIn(75, 99)
                            }
                        }
                        if (sim > 0) matched.add(cand to sim)
                        counter.tick(cand.name)
                    }
                }
                else -> {
                    val tTxt = if (target.kind == FileKind.DOCUMENT && TextAnalyzer.canExtract(target))
                        TextAnalyzer.extract(context, target)?.let { TextAnalyzer.features(it) } else null
                    val counter = Counter(s(R.string.stage_shared_search), all.size, onProgress)
                    parallel(all, 4) { cand ->
                        var sim = 0
                        if (targetFullHash != null && cand.size == target.size) {
                            val ch = cache.get("fh1:" + cand.cacheKey)?.let { String(it) }
                                ?: Hashing.fullHash(context, cand)?.also { cache.put("fh1:" + cand.cacheKey, it.toByteArray()) }
                            if (ch == targetFullHash) sim = 100
                        }
                        if (sim == 0 && tTxt != null && TextAnalyzer.canExtract(cand)) {
                            val fk = "txt1:" + cand.cacheKey
                            val cf = cache.get(fk)?.let { TextFeatures.fromBytes(it) }
                                ?: TextAnalyzer.extract(context, cand)?.let { TextAnalyzer.features(it) }?.also { cache.put(fk, it.toBytes()) }
                            if (cf != null) {
                                val jac = tTxt.jaccard(cf)
                                if (jac >= settings.textThreshold) sim = (jac * 100).toInt().coerceIn(0, 99)
                            }
                        }
                        if (sim > 0) matched.add(cand to sim)
                        counter.tick(cand.name)
                    }
                }
            }

            val sorted = matched.sortedByDescending { it.second }.map { it.first }
            val groups = if (sorted.size >= 2) {
                listOf(makeGroup(0, target.kind, MatchReason.SHARED_MATCH, matched.minOf { it.second }, sorted, emptyMap(), emptyMap(), emptyMap()))
            } else if (sorted.size == 1) {
                listOf(DuplicateGroup(0, target.kind, MatchReason.SHARED_MATCH, matched.first().second, sorted, keepId = "", bestId = ""))
            } else emptyList()
            finish(groups, all.size, settings.useAi && target.kind == FileKind.IMAGE, false, t0)
        } finally {
            ai.close()
            faceScorer.close()
            try { cache.close() } catch (_: Throwable) { }
        }
    }

    private fun resolveSharedTarget(uri: android.net.Uri, mimeHint: String?): FileItem? {
        var name = "shared_file"
        var size = 0L
        try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    size = c.getLong(1)
                }
            }
        } catch (_: Throwable) { }
        val mime = mimeHint ?: context.contentResolver.getType(uri) ?: ""
        val kind = FileLister.kindOf(name, mime)
        return FileItem(
            id = "shared:$uri",
            uri = uri,
            path = null,
            name = name,
            size = size,
            modified = System.currentTimeMillis(),
            mime = mime,
            kind = kind
        )
    }

    private fun finish(
        groups: List<DuplicateGroup>, n: Int, ai1: Boolean, ai2: Boolean, t0: Long
    ): ScanResult {
        val sorted = groups.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimable }.thenByDescending { it.similarity }
        )
        return ScanResult(sorted, n, ai1, ai2, System.currentTimeMillis() - t0)
    }

    // ------------------------------------------------------------------ أدوات عامة
    /** مسبح عمال ثابت العدد (par coroutines فقط مهما كبر عدد الملفات لتفادي استهلاك الذاكرة). */
    private suspend fun <T> parallel(items: List<T>, par: Int = 4, block: suspend (T) -> Unit) = coroutineScope {
        if (items.isEmpty()) return@coroutineScope
        val cursor = AtomicInteger(0)
        val workers = min(par, items.size)
        (0 until workers).map {
            async(Dispatchers.IO) {
                while (true) {
                    val i = cursor.getAndIncrement()
                    if (i >= items.size) break
                    ensureActive()
                    block(items[i])
                }
            }
        }.awaitAll()
    }

    private class Counter(val stage: String, val total: Int, val cb: (ScanProgress) -> Unit) {
        private val n = AtomicInteger()
        fun tick(name: String = "") {
            val v = n.incrementAndGet()
            if (v % 6 == 0 || v == total) cb(ScanProgress(stage, v, total, name))
        }
    }

    // ------------------------------------------------------------------ التطابق التام
    private suspend fun findExact(items: List<FileItem>, onProgress: (ScanProgress) -> Unit): List<List<FileItem>> {
        val bySize = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }
        val cand = bySize.flatten()
        if (cand.isEmpty()) return emptyList()

        val partial = ConcurrentHashMap<String, String>()
        val c1 = Counter(s(R.string.stage_exact_quick), cand.size, onProgress)
        parallel(cand, 6) { it ->
            val k = "ph1:" + it.cacheKey
            val v = cache.get(k)?.let { b -> String(b) }
                ?: Hashing.partialHash(context, it)?.also { h -> cache.put(k, h.toByteArray()) }
            if (v != null) partial[it.id] = v
            c1.tick(it.name)
        }
        val stage2 = cand.filter { partial.containsKey(it.id) }
            .groupBy { "${it.size}:${partial[it.id]}" }.values.filter { it.size > 1 }
        val flat2 = stage2.flatten()
        if (flat2.isEmpty()) return emptyList()

        val full = ConcurrentHashMap<String, String>()
        val c2 = Counter(s(R.string.stage_exact_full), flat2.size, onProgress)
        parallel(flat2, 4) { it ->
            val k = "fh1:" + it.cacheKey
            val v = cache.get(k)?.let { b -> String(b) }
                ?: Hashing.fullHash(context, it)?.also { h -> cache.put(k, h.toByteArray()) }
            if (v != null) full[it.id] = v
            c2.tick(it.name)
        }
        return flat2.filter { full.containsKey(it.id) }
            .groupBy { "${it.size}:${full[it.id]}" }.values.filter { it.size > 1 }
            .map { g -> g.sortedBy { it.modified } }
    }

    // ------------------------------------------------------------------ الصور
    private suspend fun imageClusters(
        reps: List<FileItem>,
        st: ScanSettings,
        onProgress: (ScanProgress) -> Unit,
        sharp: MutableMap<String, Float>,
        dims: MutableMap<String, Pair<Int, Int>>
    ): Pair<List<Cluster>, Boolean> {
        val useAi = st.useAi && ai.imageAvailable
        val feats = arrayOfNulls<ImageFeatures>(reps.size)
        val embs = arrayOfNulls<FloatArray>(reps.size)
        val counter = Counter(s(if (useAi) R.string.stage_images_ai else R.string.stage_images), reps.size, onProgress)
        val indexed = reps.withIndex().toList()
        parallel(indexed, 4) { (i, it) ->
            val fk = "img2:" + it.cacheKey
            val ek = "emb1:" + it.cacheKey
            var f = cache.get(fk)?.let { b -> ImageFeatures.fromBytes(b) }
            var e = if (useAi) cache.get(ek)?.let { b -> Codec.toFloats(b) } else null
            if (f == null || (useAi && e == null)) {
                val loaded = BitmapLoader.load(context, it, 256)
                if (loaded != null) {
                    if (f == null) {
                        f = Perceptual.features(loaded.bitmap, loaded.origW, loaded.origH)
                        cache.put(fk, f.toBytes())
                    }
                    if (useAi && e == null) {
                        e = ai.embedImage(loaded.bitmap)
                        if (e != null) cache.put(ek, Codec.floats(e))
                    }
                    loaded.bitmap.recycle()
                }
            }
            feats[i] = f; embs[i] = e
            if (f != null) { sharp[it.id] = f.sharpness; dims[it.id] = f.width to f.height }
            counter.tick(it.name)
        }

        val edges = HashMap<Long, Edge>()
        fun key(a: Int, b: Int) = a.toLong() * reps.size + b

        // --- 1) بصمات إدراكية (مع دعم الانعكاس الأفقي) ---
        val sens = st.visualSensitivity.coerceIn(0, 100)
        val maxSum = 6 + (sens * 0.4).toInt()
        val histMin = 0.70f - sens * 0.004f
        val n = reps.size
        val ph = LongArray(n) { feats[it]?.phash ?: 0L }
        val phf = LongArray(n) { feats[it]?.phashFlip ?: 0L }
        val ok = BooleanArray(n) { feats[it] != null }
        onProgress(ScanProgress(s(R.string.stage_compare), 0, 0))
        for (i in 0 until n) {
            if (!ok[i]) continue
            val fi = feats[i]!!
            for (j in i + 1 until n) {
                if (!ok[j]) continue
                val hpDirect = java.lang.Long.bitCount(ph[i] xor ph[j])
                val hpFlip = java.lang.Long.bitCount(ph[i] xor phf[j])
                if (hpDirect > maxSum && hpFlip > maxSum) continue
                val fj = feats[j]!!
                val distDirect = hpDirect + java.lang.Long.bitCount(fi.dhash xor fj.dhash)
                val distFlip = hpFlip + java.lang.Long.bitCount(fi.dhash xor fj.dhashFlip)
                val dist = min(distDirect, distFlip)
                if (dist > maxSum) continue
                if (!Similarity.aspectClose(fi, fj)) continue
                if (Perceptual.histIntersection(fi.hist, fj.hist) < histMin) continue
                val sim = (100 * (1 - dist / 64f)).toInt().coerceIn(0, 100)
                edges[key(i, j)] = Edge(i, j, sim, false)
            }
            if (i % 256 == 0) currentCoroutineContext().ensureActive()
        }

        // --- 2) الذكاء الاصطناعي: تشابه دلالي ---
        if (useAi) {
            val idx = (0 until n).filter { embs[it] != null }
            val thr = st.aiThreshold
            fun consider(i: Int, j: Int) {
                val a = min(i, j); val b = max(i, j)
                if (edges.containsKey(key(a, b))) return
                val c = Similarity.cosine(embs[a]!!, embs[b]!!)
                if (c >= thr) edges[key(a, b)] = Edge(a, b, (c * 100).toInt().coerceAtMost(99), true)
            }
            if (idx.size <= 1500) {
                for (x in idx.indices) {
                    if (x % 64 == 0) currentCoroutineContext().ensureActive()
                    for (y in x + 1 until idx.size) consider(idx[x], idx[y])
                }
            } else {
                val dim = embs[idx[0]]!!.size
                val tables = 16; val bits = 12
                val rnd = Random(42)
                val planes = Array(tables * bits) { FloatArray(dim) { rnd.nextGaussian().toFloat() } }
                for (t in 0 until tables) {
                    currentCoroutineContext().ensureActive()
                    val buckets = HashMap<Int, MutableList<Int>>()
                    for (i in idx) {
                        var h = 0
                        val e = embs[i]!!
                        for (b in 0 until bits) {
                            val p = planes[t * bits + b]
                            var d = 0f
                            for (k in 0 until dim) d += e[k] * p[k]
                            if (d > 0) h = h or (1 shl b)
                        }
                        buckets.getOrPut(h) { ArrayList() }.add(i)
                    }
                    for (bk in buckets.values) {
                        if (bk.size < 2) continue
                        val lim = min(bk.size, 250)
                        for (x in 0 until lim) for (y in x + 1 until lim) consider(bk[x], bk[y])
                    }
                }
            }
        }

        return clustersFromEdges(reps, edges.values, MatchReason.SIMILAR_IMAGE, MatchReason.AI_IMAGE) to useAi
    }

    // ------------------------------------------------------------------ الفيديو
    private suspend fun videoClusters(
        reps: List<FileItem>, st: ScanSettings, onProgress: (ScanProgress) -> Unit
    ): List<Cluster> {
        val fractions = floatArrayOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)
        val feats = arrayOfNulls<LongArray>(reps.size)   // [dur, p0, d0, p1, d1, ...]
        val counter = Counter(s(R.string.stage_videos), reps.size, onProgress)
        parallel(reps.withIndex().toList(), 3) { (i, it) ->
            val k = "vid1:" + it.cacheKey
            var f = cache.get(k)?.let { b -> Codec.toLongs(b) }
            if (f == null) {
                val (frames, dur) = BitmapLoader.videoFrames(context, it, fractions)
                if (frames.size >= 3) {
                    val arr = LongArray(1 + frames.size * 2)
                    arr[0] = dur
                    frames.forEachIndexed { j, bmp ->
                        arr[1 + j * 2] = Perceptual.pHash(bmp); arr[2 + j * 2] = Perceptual.dHash(bmp); bmp.recycle()
                    }
                    f = arr; cache.put(k, Codec.longs(*arr))
                }
            }
            feats[i] = f
            counter.tick(it.name)
        }
        val sens = st.visualSensitivity.coerceIn(0, 100)
        val maxAvg = 6 + sens * 0.35
        val n = reps.size
        val order = (0 until n).filter { feats[it] != null }.sortedBy { feats[it]!![0] }
        val edges = ArrayList<Edge>()
        for (x in order.indices) {
            if (x % 64 == 0) currentCoroutineContext().ensureActive()
            val i = order[x]; val fi = feats[i]!!
            for (y in x + 1 until order.size) {
                val j = order[y]; val fj = feats[j]!!
                val d1 = fi[0].toDouble(); val d2 = fj[0].toDouble()
                if (d1 <= 0 || d2 <= 0) continue
                if (d1 / d2 < 0.93) break   // مرتبة تصاعدياً: لا فائدة من المتابعة
                val frames = min((fi.size - 1) / 2, (fj.size - 1) / 2)
                var tot = 0
                for (f in 0 until frames) {
                    tot += java.lang.Long.bitCount(fi[1 + f * 2] xor fj[1 + f * 2]) +
                        java.lang.Long.bitCount(fi[2 + f * 2] xor fj[2 + f * 2])
                }
                val avg = tot.toDouble() / frames
                if (avg <= maxAvg) edges.add(Edge(i, j, (100 * (1 - avg / 64)).toInt().coerceIn(0, 100), false))
            }
        }
        return clustersFromEdges(reps, edges, MatchReason.SIMILAR_VIDEO, MatchReason.SIMILAR_VIDEO)
    }

    // ------------------------------------------------------------------ الصوت
    private val copyRegex = Regex("""\(\d+\)|\bcopy\b|\bنسخه\b|\bنسخة\b|[-_ ]\d{1,3}$""")

    private fun normName(name: String): String =
        TextAnalyzer.normalize(copyRegex.replace(name.substringBeforeLast('.').lowercase(), " ")).joinToString(" ")

    private suspend fun audioClusters(reps: List<FileItem>, onProgress: (ScanProgress) -> Unit): List<Cluster> {
        val meta = arrayOfNulls<Triple<Long, String, String>>(reps.size)
        val fp = LongArray(reps.size)
        val counter = Counter(s(R.string.stage_audio), reps.size, onProgress)
        parallel(reps.withIndex().toList(), 3) { (i, it) ->
            val mk = "aud1:" + it.cacheKey
            val m = cache.get(mk)?.let { b ->
                val p = String(b).split('\t'); Triple(p[0].toLong(), p.getOrElse(1) { "" }, p.getOrElse(2) { "" })
            } ?: BitmapLoader.audioMeta(context, it).also { m ->
                cache.put(mk, "${m.first}\t${m.second}\t${m.third}".toByteArray())
            }
            meta[i] = m
            val ak = "afp1:" + it.cacheKey
            val h = cache.get(ak)?.let { b -> Codec.toLongs(b).firstOrNull() ?: 0L }
                ?: AudioFingerprint.extract(context, it).also { h -> cache.put(ak, Codec.longs(h)) }
            fp[i] = h
            counter.tick(it.name)
        }

        // ---- 1) مطابقة بالبصمة الصوتية الحقيقية (حتى مع اختلاف الاسم والصيغة والضغط) ----
        val acousticEdges = ArrayList<Edge>()
        val order = (reps.indices).filter { fp[it] != 0L && (meta[it]?.first ?: 0L) > 0L }.sortedBy { meta[it]!!.first }
        for (x in order.indices) {
            if (x % 64 == 0) currentCoroutineContext().ensureActive()
            val i = order[x]
            val d1 = meta[i]!!.first.toDouble()
            for (y in x + 1 until order.size) {
                val j = order[y]
                val d2 = meta[j]!!.first.toDouble()
                if (d1 / d2 < 0.96) break
                val dist = Hashing.hamming(fp[i], fp[j])
                if (dist <= 10) {
                    val sim = (100 * (1 - dist / 64f)).toInt().coerceIn(78, 99)
                    acousticEdges.add(Edge(i, j, sim, false))
                }
            }
        }
        val acousticClusters = clustersFromEdges(reps, acousticEdges, MatchReason.SIMILAR_AUDIO_ACOUSTIC, MatchReason.SIMILAR_AUDIO_ACOUSTIC)
        val matchedIds = acousticClusters.flatMap { it.reps }.map { it.id }.toSet()

        // ---- 2) مطابقة احتياطية بالوسوم والاسم والمدة لبقية الملفات ----
        val buckets = HashMap<String, MutableList<Int>>()
        for (i in reps.indices) {
            if (reps[i].id in matchedIds) continue
            val m = meta[i] ?: continue
            val t = TextAnalyzer.normalize(m.second).joinToString(" ")
            val a = TextAnalyzer.normalize(m.third).joinToString(" ")
            val key = if (t.isNotEmpty()) "t:$t|$a" else "n:" + normName(reps[i].name)
            if (key.length > 3) buckets.getOrPut(key) { ArrayList() }.add(i)
        }
        val out = ArrayList<Cluster>(acousticClusters)
        for (b in buckets.values) {
            if (b.size < 2) continue
            val sorted = b.sortedBy { meta[it]!!.first }
            var cur = ArrayList<Int>()
            for (i in sorted) {
                if (cur.isEmpty()) { cur.add(i); continue }
                val last = meta[cur.last()]!!.first
                val d = meta[i]!!.first
                val tol = max(1500L, (last * 0.015).toLong())
                if (d > 0 && abs(d - last) <= tol) cur.add(i)
                else { if (cur.size > 1) out += Cluster(cur.map { reps[it] }, MatchReason.SIMILAR_AUDIO, 90); cur = arrayListOf(i) }
            }
            if (cur.size > 1) out += Cluster(cur.map { reps[it] }, MatchReason.SIMILAR_AUDIO, 90)
        }
        return out
    }

    // ------------------------------------------------------------------ المستندات
    private suspend fun documentClusters(
        reps: List<FileItem>, st: ScanSettings, onProgress: (ScanProgress) -> Unit
    ): Pair<List<Cluster>, Boolean> {
        val useAi = st.useAi && ai.textAvailable
        val feats = arrayOfNulls<TextFeatures>(reps.size)
        val embs = arrayOfNulls<FloatArray>(reps.size)
        val counter = Counter(s(R.string.stage_docs), reps.size, onProgress)
        parallel(reps.withIndex().toList(), 3) { (i, it) ->
            if (TextAnalyzer.canExtract(it)) {
                val fk = "txt1:" + it.cacheKey
                val ek = "temb1:" + it.cacheKey
                val cachedMissing = cache.get("txtn:" + it.cacheKey) != null
                var f = cache.get(fk)?.let { b -> TextFeatures.fromBytes(b) }
                var e = if (useAi) cache.get(ek)?.let { b -> Codec.toFloats(b) } else null
                if (!cachedMissing && (f == null || (useAi && e == null))) {
                    val text = TextAnalyzer.extract(context, it)
                    if (text != null) {
                        if (f == null) {
                            f = TextAnalyzer.features(text)
                            if (f != null) cache.put(fk, f.toBytes()) else cache.put("txtn:" + it.cacheKey, byteArrayOf(1))
                        }
                        if (useAi && e == null && f != null) {
                            val norm = TextAnalyzer.normalize(text).take(400).joinToString(" ")
                            e = ai.embedText(norm)
                            if (e != null) cache.put(ek, Codec.floats(e))
                        }
                    } else cache.put("txtn:" + it.cacheKey, byteArrayOf(1))
                }
                feats[i] = f; embs[i] = e
            }
            counter.tick(it.name)
        }
        val n = reps.size
        val idx = (0 until n).filter { feats[it] != null }.sortedBy { feats[it]!!.length }
        val edges = ArrayList<Edge>()
        for (x in idx.indices) {
            if (x % 64 == 0) currentCoroutineContext().ensureActive()
            val i = idx[x]; val fi = feats[i]!!
            for (y in x + 1 until idx.size) {
                val j = idx[y]; val fj = feats[j]!!
                if (fi.length.toFloat() / fj.length < 0.5f) break
                if (java.lang.Long.bitCount(fi.simhash xor fj.simhash) <= 26) {
                    val jac = fi.jaccard(fj)
                    if (jac >= st.textThreshold) {
                        edges.add(Edge(i, j, (jac * 100).toInt().coerceAtMost(100), false))
                        continue
                    }
                }
                if (useAi) {
                    val ei = embs[i]; val ej = embs[j]
                    if (ei != null && ej != null) {
                        val c = Similarity.cosine(ei, ej)
                        if (c >= max(st.aiThreshold, 0.94f)) edges.add(Edge(i, j, (c * 100).toInt().coerceAtMost(99), true))
                    }
                }
            }
        }
        val textClusters = clustersFromEdges(reps, edges, MatchReason.SIMILAR_TEXT, MatchReason.AI_TEXT)

        // ---- PDF ممسوحة ضوئياً (بلا نص قابل للاستخراج): مقارنة بصرية عبر PdfRenderer ----
        val scannedPdfIndices = (0 until n).filter { feats[it] == null && reps[it].extension == "pdf" }
        val pdfClusters = if (scannedPdfIndices.size > 1) {
            val pdfHashes = arrayOfNulls<LongArray>(reps.size) // [p0, d0, p1, d1]
            val pdfEmbs = arrayOfNulls<FloatArray>(reps.size)
            val useImgAi = st.useAi && ai.imageAvailable
            parallel(scannedPdfIndices, 2) { idxPos ->
                val item = reps[idxPos]
                val hk = "pdfv1:" + item.cacheKey
                val ek = "pdfe1:" + item.cacheKey
                var h = cache.get(hk)?.let { b -> Codec.toLongs(b) }
                var e = if (useImgAi) cache.get(ek)?.let { b -> Codec.toFloats(b) } else null
                if (h == null || (useImgAi && e == null)) {
                    val pages = BitmapLoader.renderPdfPages(context, item, maxPages = 2, maxDim = 256)
                    if (pages.isNotEmpty()) {
                        if (h == null) {
                            val arr = LongArray(pages.size * 2)
                            pages.forEachIndexed { j, bmp ->
                                arr[j * 2] = Perceptual.pHash(bmp)
                                arr[j * 2 + 1] = Perceptual.dHash(bmp)
                            }
                            h = arr
                            cache.put(hk, Codec.longs(*arr))
                        }
                        if (useImgAi && e == null) {
                            e = ai.embedImage(pages.first())
                            if (e != null) cache.put(ek, Codec.floats(e))
                        }
                        pages.forEach { it.recycle() }
                    }
                }
                pdfHashes[idxPos] = h
                pdfEmbs[idxPos] = e
            }
            val sens = st.visualSensitivity.coerceIn(0, 100)
            val maxAvg = 6 + sens * 0.30
            val pdfEdges = ArrayList<Edge>()
            for (x in scannedPdfIndices.indices) {
                if (x % 32 == 0) currentCoroutineContext().ensureActive()
                val i = scannedPdfIndices[x]
                val hi = pdfHashes[i] ?: continue
                for (y in x + 1 until scannedPdfIndices.size) {
                    val j = scannedPdfIndices[y]
                    val hj = pdfHashes[j] ?: continue
                    val pages = min(hi.size / 2, hj.size / 2)
                    if (pages <= 0) continue
                    var tot = 0
                    for (p in 0 until pages) {
                        tot += java.lang.Long.bitCount(hi[p * 2] xor hj[p * 2]) +
                            java.lang.Long.bitCount(hi[p * 2 + 1] xor hj[p * 2 + 1])
                    }
                    val avg = tot.toDouble() / pages
                    if (avg <= maxAvg) {
                        pdfEdges.add(Edge(i, j, (100 * (1 - avg / 64)).toInt().coerceIn(0, 100), false))
                    } else if (useImgAi) {
                        val ei = pdfEmbs[i]; val ej = pdfEmbs[j]
                        if (ei != null && ej != null) {
                            val c = Similarity.cosine(ei, ej)
                            if (c >= max(st.aiThreshold, 0.94f)) {
                                pdfEdges.add(Edge(i, j, (c * 100).toInt().coerceAtMost(99), true))
                            }
                        }
                    }
                }
            }
            clustersFromEdges(reps, pdfEdges, MatchReason.SCANNED_PDF, MatchReason.SCANNED_PDF)
        } else emptyList()

        return (textClusters + pdfClusters) to useAi
    }

    // ------------------------------------------------------------------ صور ضبابية ومهزوزة
    private suspend fun blurryGroups(
        items: List<FileItem>, st: ScanSettings, onProgress: (ScanProgress) -> Unit
    ): List<DuplicateGroup> {
        val imgs = items.filter { it.kind == FileKind.IMAGE }
        if (imgs.isEmpty()) return emptyList()
        val blurry = java.util.Collections.synchronizedList(ArrayList<FileItem>())
        val counter = Counter(s(R.string.stage_blurry), imgs.size, onProgress)
        parallel(imgs, 4) { it ->
            val fk = "img2:" + it.cacheKey
            var f = cache.get(fk)?.let { b -> ImageFeatures.fromBytes(b) }
            if (f == null) {
                val loaded = BitmapLoader.load(context, it, 256)
                if (loaded != null) {
                    f = Perceptual.features(loaded.bitmap, loaded.origW, loaded.origH)
                    cache.put(fk, f.toBytes())
                    loaded.bitmap.recycle()
                }
            }
            if (f != null && f.width >= 320 && f.height >= 320 && f.sharpness >= 1.5f && f.sharpness <= st.blurThreshold) {
                blurry.add(
                    it.copy(
                        width = if (it.width > 0) it.width else f.width,
                        height = if (it.height > 0) it.height else f.height,
                        sharpness = f.sharpness
                    )
                )
            }
            counter.tick(it.name)
        }
        val top = blurry.sortedBy { it.sharpness }.take(250)
        if (top.isEmpty()) return emptyList()
        var gid = 0
        return top.groupBy { it.folder }.values.map { folderItems ->
            val ordered = folderItems.sortedBy { it.sharpness }
            DuplicateGroup(
                id = gid++,
                kind = FileKind.IMAGE,
                reason = MatchReason.BLURRY_PHOTOS,
                similarity = 0,
                items = ordered,
                keepId = "",
                bestId = ""
            )
        }
    }

    // ------------------------------------------------------------------ ملفات ضخمة
    private fun largeGroups(items: List<FileItem>, st: ScanSettings): List<DuplicateGroup> {
        val minBytes = st.largeFileMinMb.coerceAtLeast(5) * 1024L * 1024L
        val big = items.filter { it.size >= minBytes }.sortedByDescending { it.size }.take(300)
        if (big.isEmpty()) return emptyList()
        var gid = 0
        return big.groupBy { it.kind }.map { (kind, list) ->
            DuplicateGroup(
                id = gid++,
                kind = kind,
                reason = MatchReason.LARGE_FILES,
                similarity = 0,
                items = list.sortedByDescending { it.size },
                keepId = "",
                bestId = ""
            )
        }
    }

    // ------------------------------------------------------------------ وسائط واتساب/تيليجرام المرسلة
    private fun whatsappSentGroups(items: List<FileItem>): List<DuplicateGroup> {
        val sent = items.filter { f ->
            val p = (f.path ?: "").lowercase()
            (p.contains("/whatsapp") || p.contains("/telegram")) && p.contains("/sent")
        }.sortedByDescending { it.size }
        if (sent.isEmpty()) return emptyList()
        var gid = 0
        return sent.groupBy { it.kind }.map { (kind, list) ->
            DuplicateGroup(gid++, kind, MatchReason.WHATSAPP_SENT, 0, list, keepId = "", bestId = "")
        }
    }

    // ------------------------------------------------------------------ لقطات الشاشة القديمة (+30 يوماً)
    private fun oldScreenshotGroups(items: List<FileItem>): List<DuplicateGroup> {
        val cutoff = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
        val old = items.filter { f ->
            val p = (f.path ?: "").lowercase()
            val n = f.name.lowercase()
            val isShot = p.contains("/screenshots") || n.startsWith("screenshot") || n.startsWith("لقطة")
            isShot && f.modified in 1L..cutoff
        }.sortedBy { it.modified }
        if (old.isEmpty()) return emptyList()
        var gid = 0
        return old.groupBy { it.folder }.values.map { list ->
            DuplicateGroup(gid++, FileKind.IMAGE, MatchReason.OLD_SCREENSHOTS, 0, list, keepId = "", bestId = "")
        }
    }

    // ------------------------------------------------------------------ حجم متقارب
    private fun sizeGroups(items: List<FileItem>, st: ScanSettings, startId: Int): List<DuplicateGroup> {
        val out = ArrayList<DuplicateGroup>()
        var gid = startId
        val minSize = max(st.minFileSizeKb * 1024L, 100 * 1024L)
        val byType = items.filter { it.size >= minSize }.groupBy { it.kind to it.extension }
        val tol = st.sizeTolerancePercent / 100.0
        for ((_, list) in byType) {
            val sorted = list.sortedBy { it.size }
            var cur = ArrayList<FileItem>()
            fun flush() {
                if (cur.size in 2..40) {
                    val diff = (cur.last().size - cur.first().size).toDouble() / cur.first().size
                    out += makeGroup(gid++, cur.first().kind, MatchReason.SIMILAR_SIZE,
                        (100 - diff * 100 * 5).toInt().coerceIn(40, 99), cur, emptyMap(), emptyMap(), emptyMap())
                }
                cur = ArrayList()
            }
            for (it in sorted) {
                if (cur.isEmpty() || it.size <= cur.first().size * (1 + tol)) cur.add(it)
                else { flush(); cur.add(it) }
            }
            flush()
        }
        return out
    }

    // ------------------------------------------------------------------ تجميع
    private fun clustersFromEdges(
        reps: List<FileItem>, edges: Collection<Edge>, reason: MatchReason, aiReason: MatchReason
    ): List<Cluster> = Clustering.group(reps.size, edges).map { c ->
        Cluster(c.indices.map { reps[it] }, if (c.allAi) aiReason else reason, c.minSim)
    }

    // ------------------------------------------------------------------ اختيار الأفضل
    private val badPath = listOf("/whatsapp", "/telegram", "/download", "/screenshots", "/.thumbnails", "/cache", "/messenger", "/snapchat", "/instagram")
    private val copyName = Regex("""\(\d+\)|copy|نسخة|_\d$|-\d$""", RegexOption.IGNORE_CASE)

    private fun makeGroup(
        id: Int, kind: FileKind, reason: MatchReason, sim: Int, items: List<FileItem>,
        sharp: Map<String, Float>, dims: Map<String, Pair<Int, Int>>, faces: Map<String, FaceQuality>
    ): DuplicateGroup {
        val enriched = items.map { f ->
            val d = dims[f.id]
            val sh = sharp[f.id]
            val fq = faces[f.id]
            if (d != null || sh != null || fq != null) {
                f.copy(
                    width = if (f.width > 0) f.width else (d?.first ?: 0),
                    height = if (f.height > 0) f.height else (d?.second ?: 0),
                    sharpness = sh ?: f.sharpness,
                    faceTag = fq?.tag ?: f.faceTag
                )
            } else f
        }
        val oldest = enriched.minOf { it.modified }
        fun score(f: FileItem): Double {
            var sc = 0.0
            sc += (f.width.toDouble() * f.height) / 1_000_000.0 * 2.0
            sc += Math.log10(max(1.0, f.size.toDouble()))
            if (f.sharpness >= 0f) sc += (f.sharpness / (f.sharpness + 150f)) * 4.0
            faces[f.id]?.let { sc += it.score.toDouble() }
            val p = (f.path ?: "").lowercase()
            if (p.contains("/dcim/camera") || p.contains("/pictures/") && !p.contains("screenshots")) sc += 3.0
            if (badPath.any { p.contains(it) }) sc -= 2.0
            if (copyName.containsMatchIn(f.name)) sc -= 2.5
            if (f.modified == oldest) sc += 1.0
            return sc
        }
        val keep = enriched.maxByOrNull { score(it) } ?: enriched.first()
        val ordered = listOf(keep) + enriched.filter { it.id != keep.id }.sortedBy { it.modified }
        return DuplicateGroup(id, kind, reason, sim, ordered, keep.id)
    }
}
