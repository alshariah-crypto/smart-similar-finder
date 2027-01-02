package com.similarfinder.app.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.similarfinder.app.MainViewModel
import com.similarfinder.app.R
import com.similarfinder.app.actions.VaultEntry
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FaceTag
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.data.SavedScan
import com.similarfinder.app.scan.FileLister
import kotlin.math.abs

@Composable
private fun fmtSize(b: Long): String = Formatter.formatShortFileSize(LocalContext.current, b)

@Composable
fun FaceBadgeText(tag: FaceTag): String? = when (tag) {
    FaceTag.EYES_SMILE -> stringResource(R.string.face_eyes_smile)
    FaceTag.EYES_OPEN -> stringResource(R.string.face_eyes_open)
    FaceTag.EYES_CLOSED -> stringResource(R.string.face_eyes_closed)
    FaceTag.NONE -> null
}

/**
 * لوحة خريطة التكرار (Insights Dashboard): توضح بصرياً توزيع المساحة القابلة للتوفير حسب النوع
 * وأكثر مجلد مسبّب للتكرار على الهاتف.
 */
@Composable
fun InsightsCard(saved: SavedScan, onOpenResults: () -> Unit) {
    val groups = saved.result.groups
    if (groups.isEmpty()) return
    val totalReclaim = groups.sumOf { it.reclaimable }
    if (totalReclaim <= 0L) return

    val byKind = remember(groups) {
        val map = LinkedHashMap<FileKind, Long>()
        for (g in groups) map[g.kind] = (map[g.kind] ?: 0L) + g.reclaimable
        map.entries.sortedByDescending { it.value }
    }
    val topFolder = remember(groups) {
        val fMap = HashMap<String, Long>()
        for (g in groups) {
            val dups = if (g.keepId.isEmpty()) g.items else g.items.filter { it.id != g.keepId }
            for (item in dups) {
                if (item.folder.isNotBlank()) fMap[item.folder] = (fMap[item.folder] ?: 0L) + item.size
            }
        }
        fMap.maxByOrNull { it.value }
    }

    val kindColors = mapOf(
        FileKind.IMAGE to Color(0xFFFF7A1A),
        FileKind.VIDEO to Color(0xFFE53935),
        FileKind.DOCUMENT to Color(0xFF1E88E5),
        FileKind.AUDIO to Color(0xFF8E24AA),
        FileKind.OTHER to Color(0xFF43A047)
    )

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .7f))
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Insights, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.insights_title), fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text(fmtSize(totalReclaim), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            }

            // شريط توزيع مرئي حسب نوع الملف
            Row(
                Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(Color.Gray.copy(alpha = .2f))
            ) {
                for ((k, bytes) in byKind) {
                    val weight = (bytes.toFloat() / totalReclaim.toFloat()).coerceAtLeast(0.03f)
                    Box(Modifier.weight(weight).fillMaxHeight().background(kindColors[k] ?: Orange))
                }
            }

            // وسيلة الإيضاح
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                byKind.take(4).forEach { (k, bytes) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(kindColors[k] ?: Orange))
                        Spacer(Modifier.width(4.dp))
                        val label = stringResource(
                            when (k) {
                                FileKind.IMAGE -> R.string.kind_images
                                FileKind.VIDEO -> R.string.kind_videos
                                FileKind.DOCUMENT -> R.string.kind_docs
                                FileKind.AUDIO -> R.string.kind_audio
                                FileKind.OTHER -> R.string.kind_other
                            }
                        )
                        Text("$label ${fmtSize(bytes)}", fontSize = 11.sp)
                    }
                }
            }

            if (topFolder != null) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.insights_top_folder), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .65f))
                            Text(
                                "${FileLister.displayFolder(topFolder.key)} • ${fmtSize(topFolder.value)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onOpenResults) { Text(stringResource(R.string.review_now), fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

/**
 * وضع المراجعة السريعة بالسحب (Swipe-to-Clean): اسحب يميناً للاحتفاظ، يساراً للتحديد للحذف، مع تراجع فوري.
 */
@Composable
fun SwipeReviewDialog(groups: List<DuplicateGroup>, selected: Set<String>, vm: MainViewModel) {
    val deck = remember(groups) {
        groups.flatMap { g ->
            val orig = g.items.firstOrNull { it.id == g.keepId }
            val candidates = if (g.keepId.isEmpty()) g.items else g.items.filter { it.id != g.keepId }
            candidates.map { Triple(g, orig, it) }
        }
    }
    var index by remember { mutableIntStateOf(0) }
    var dragX by remember { mutableFloatStateOf(0f) }
    // سجل التراجع: (index, itemId, wasSelectedBefore)
    val history = remember { mutableStateListOf<Triple<Int, String, Boolean>>() }

    fun decide(markForDelete: Boolean) {
        if (index >= deck.size) return
        val item = deck[index].third
        val prevSel = item.id in selected
        history.add(Triple(index, item.id, prevSel))
        if (markForDelete && !prevSel) vm.toggle(item.id)
        if (!markForDelete && prevSel) vm.toggle(item.id)
        dragX = 0f
        index++
    }

    fun undo() {
        if (history.isEmpty()) return
        val (prevIdx, itemId, wasSel) = history.removeAt(history.lastIndex)
        val curSel = itemId in selected
        if (curSel != wasSel) vm.toggle(itemId)
        index = prevIdx
        dragX = 0f
    }

    Dialog(
        onDismissRequest = { vm.showSwipeReview(false) },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            Modifier.fillMaxWidth().padding(12.dp),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.swipe_title), fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Text(
                        "${index.coerceAtMost(deck.size)} / ${deck.size}",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f)
                    )
                    IconButton({ vm.showSwipeReview(false) }) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
                }

                if (deck.isEmpty() || index >= deck.size) {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.swipe_done_title), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(
                        stringResource(R.string.swipe_done_body, selected.size),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Button({ vm.showSwipeReview(false) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.done))
                    }
                } else {
                    val (group, orig, item) = deck[index]
                    if (orig != null) {
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.tertiary.copy(alpha = .12f)) {
                            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                    AsyncImage(orig.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.swipe_orig_ref), fontSize = 11.sp, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
                                    Text("${orig.name} • ${fmtSize(orig.size)}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton({ vm.showSwipeReview(false); vm.openCompare(group) }) {
                                    Icon(Icons.Rounded.Compare, stringResource(R.string.compare))
                                }
                            }
                        }
                    }

                    // البطاقة القابلة للسحب
                    Card(
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = dragX
                                rotationZ = (dragX / 35f).coerceIn(-12f, 12f)
                            }
                            .pointerInput(index) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        when {
                                            dragX < -140f -> decide(true)
                                            dragX > 140f -> decide(false)
                                            else -> dragX = 0f
                                        }
                                    },
                                    onDragCancel = { dragX = 0f }
                                ) { _, delta -> dragX += delta }
                            },
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                            if (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO) {
                                AsyncImage(item.uri, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            } else {
                                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(item.extension.uppercase(), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.height(6.dp))
                                    Text(item.name, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                            val alpha = (abs(dragX) / 180f).coerceIn(0f, 0.9f)
                            if (alpha > 0.08f) {
                                val isDeleteSwipe = dragX < 0f
                                Box(
                                    Modifier.fillMaxSize().background(
                                        (if (isDeleteSwipe) Color(0xFFD32F2F) else Color(0xFF1B7F5C)).copy(alpha = alpha * 0.45f)
                                    ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isDeleteSwipe) Color(0xFFD32F2F) else Color(0xFF1B7F5C)
                                    ) {
                                        Text(
                                            stringResource(if (isDeleteSwipe) R.string.swipe_mark_delete else R.string.swipe_keep),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp,
                                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Column(Modifier.padding(12.dp)) {
                            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            val dim = if (item.width > 0) " • ${item.width}×${item.height}" else ""
                            Text("${fmtSize(item.size)}$dim", fontSize = 12.sp)
                            FaceBadgeText(item.faceTag)?.let { fb ->
                                Text(fb, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                item.folder.removePrefix("/storage/emulated/0/"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
                            )
                        }
                    }

                    Text(stringResource(R.string.swipe_hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { decide(true) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.swipe_mark_delete))
                        }
                        OutlinedButton(onClick = { undo() }, enabled = history.isNotEmpty()) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, null, Modifier.size(18.dp))
                        }
                        Button(
                            onClick = { decide(false) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                        ) {
                            Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.swipe_keep))
                        }
                    }
                }
            }
        }
    }
}

/** نافذة الخزنة الآمنة (Safe Quarantine Vault): استعادة الملفات لموقعها الأصلي أو تفريغها نهائياً. */
@Composable
fun VaultDialog(entries: List<VaultEntry>, vm: MainViewModel) {
    val totalBytes = entries.sumOf { it.size }
    AlertDialog(
        onDismissRequest = { vm.showVault(false) },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.vault_title))
            }
        },
        text = {
            if (entries.isEmpty()) {
                Text(stringResource(R.string.vault_empty_desc), fontSize = 13.sp)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.vault_summary, entries.size, fmtSize(totalBytes)),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    LazyColumn(Modifier.height(300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(entries, key = { it.id }) { e ->
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(e.originalName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            "${fmtSize(e.size)} • ${stringResource(R.string.vault_days_left, e.daysRemaining())}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f)
                                        )
                                        e.originalPath?.let { p ->
                                            Text(
                                                p.substringBeforeLast('/').removePrefix("/storage/emulated/0/"),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f)
                                            )
                                        }
                                    }
                                    IconButton({ vm.restoreVaultEntry(e) }) {
                                        Icon(Icons.Rounded.Restore, stringResource(R.string.vault_restore), tint = MaterialTheme.colorScheme.tertiary)
                                    }
                                    IconButton({ vm.deleteVaultEntry(e) }) {
                                        Icon(Icons.Rounded.DeleteForever, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton({ vm.emptyVault() }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.vault_empty_action), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = { TextButton({ vm.showVault(false) }) { Text(stringResource(R.string.close)) } }
    )
}
