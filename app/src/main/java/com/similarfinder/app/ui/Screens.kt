package com.similarfinder.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.similarfinder.app.FolderOp
import com.similarfinder.app.MainViewModel
import com.similarfinder.app.R
import com.similarfinder.app.Screen
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FaceTag
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.data.KeepRule
import com.similarfinder.app.data.MatchReason
import com.similarfinder.app.data.ScanMode
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private fun kindIcon(k: FileKind): ImageVector = when (k) {
    FileKind.IMAGE -> Icons.Rounded.Image
    FileKind.VIDEO -> Icons.Rounded.VideoLibrary
    FileKind.AUDIO -> Icons.Rounded.AudioFile
    FileKind.DOCUMENT -> Icons.Rounded.Description
    FileKind.OTHER -> Icons.Rounded.FolderZip
}

@Composable
private fun kindLabel(k: FileKind?): String = stringResource(
    when (k) {
        null -> R.string.kind_all
        FileKind.IMAGE -> R.string.kind_images
        FileKind.VIDEO -> R.string.kind_videos
        FileKind.AUDIO -> R.string.kind_audio
        FileKind.DOCUMENT -> R.string.kind_docs
        FileKind.OTHER -> R.string.kind_other
    }
)

@Composable
private fun reasonLabel(r: MatchReason): String = stringResource(
    when (r) {
        MatchReason.EXACT -> R.string.reason_exact
        MatchReason.SIMILAR_IMAGE -> R.string.reason_similar_image
        MatchReason.AI_IMAGE -> R.string.reason_ai_image
        MatchReason.SIMILAR_VIDEO -> R.string.reason_similar_video
        MatchReason.SIMILAR_AUDIO -> R.string.reason_similar_audio
        MatchReason.SIMILAR_AUDIO_ACOUSTIC -> R.string.reason_similar_audio_acoustic
        MatchReason.SIMILAR_TEXT -> R.string.reason_similar_text
        MatchReason.AI_TEXT -> R.string.reason_ai_text
        MatchReason.SCANNED_PDF -> R.string.reason_scanned_pdf
        MatchReason.SIMILAR_SIZE -> R.string.reason_similar_size
        MatchReason.BLURRY_PHOTOS -> R.string.reason_blurry
        MatchReason.LARGE_FILES -> R.string.reason_large
        MatchReason.WHATSAPP_SENT -> R.string.reason_whatsapp_sent
        MatchReason.OLD_SCREENSHOTS -> R.string.reason_old_screenshots
        MatchReason.SHARED_MATCH -> R.string.reason_shared_match
    }
)

@Composable
private fun size(b: Long): String = Formatter.formatShortFileSize(LocalContext.current, b)

// ====================================================================== الجذر
@Composable
fun AppRoot(vm: MainViewModel) {
    val st by vm.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(st.message) { st.message?.let { snack.showSnackbar(it); vm.consumeMessage() } }
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(st.screen == Screen.SCANNING || st.busy != null) {
        view.keepScreenOn = st.screen == Screen.SCANNING || st.busy != null
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = st.screen != Screen.HOME) {
        if (st.screen == Screen.SCANNING) vm.host?.moveToBackground() else vm.backToHome()
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (st.screen) {
                Screen.HOME -> HomeScreen(st, vm)
                Screen.SCANNING -> ScanningScreen(st, vm)
                Screen.RESULTS -> ResultsScreen(st, vm)
            }
        }
    }
    if (st.busy != null) BusyDialog(
        text = st.busy!!,
        fraction = st.busyFraction,
        name = st.progress.currentName,
        canBackground = st.transferRunning,
        onBackground = { vm.host?.moveToBackground() },
        onCancel = { vm.cancelTransfer() }
    )
    if (st.showSettings) SettingsDialog(st, vm)
    if (st.showVault) VaultDialog(st.vaultEntries, vm)
    if (st.showSwipeReview) SwipeReviewDialog(st.visibleGroups, st.selected, vm)
    if (st.showUpdateDialog && st.updateInfo != null) UpdateDialog(st, vm)
    st.compareGroup?.let { CompareDialog(it, st.selected, vm) }
    st.preview?.let { PreviewDialog(it) { vm.preview(null) } }
}

// ====================================================================== الرئيسية
@Composable
private fun HomeScreen(st: com.similarfinder.app.UiState, vm: MainViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(OrangeDark, Orange)))
                .statusBarsPadding().padding(20.dp)
        ) {
            Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ vm.showVault(true) }) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = stringResource(R.string.vault_title),
                            tint = Color.White
                        )
                        if (st.vaultEntries.isNotEmpty()) {
                            Box(
                                Modifier
                                    .size(9.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(Color(0xFF69F0AE))
                            )
                        }
                    }
                }
                IconButton({ vm.onUpdateIconClick() }) {
                    Box(contentAlignment = Alignment.Center) {
                        if (st.checkingUpdate || st.updateDownloadFraction >= 0f) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = stringResource(R.string.update_check),
                                tint = Color.White
                            )
                            if (st.updateInfo != null) {
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(Color(0xFFFFEA00))
                                )
                            }
                        }
                    }
                }
                IconButton({ vm.showSettings(true) }) {
                    Icon(Icons.Rounded.Settings, contentDescription = stringResource(R.string.settings), tint = Color.White)
                }
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.size(84.dp).clip(CircleShape).background(Color.White.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Shield, null, tint = Color.White, modifier = Modifier.size(52.dp))
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.app_name), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.app_tagline), color = Color.White.copy(alpha = .9f), fontSize = 13.sp, textAlign = TextAlign.Center)
                if (st.totalFreedBytes > 0L) {
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(50), color = Color.White.copy(alpha = .20f)) {
                        Text(
                            stringResource(R.string.total_freed_stat, size(st.totalFreedBytes), st.totalDeletedCount),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { vm.startScan(ScanMode.ALL) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = OrangeDark),
                    modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scan_all), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
        }

        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            st.updateInfo?.let { info ->
                NoticeCard(
                    stringResource(R.string.update_available_title, info.version),
                    stringResource(R.string.update_available_body, com.similarfinder.app.BuildConfig.VERSION_NAME, info.version),
                    stringResource(if (st.downloadedUpdateApk?.exists() == true) R.string.update_install_now else R.string.update_now)
                ) { vm.showUpdateDialog(true) }
            }
            st.savedScan?.let { saved ->
                InsightsCard(saved) { vm.openSavedScan() }
                val reclaim = saved.result.groups.sumOf { it.reclaimable }
                Card(
                    Modifier.fillMaxWidth().clickable { vm.openSavedScan() },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.resume_last_scan), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                stringResource(R.string.results_summary, saved.result.groups.size, size(reclaim)),
                                fontSize = 12.sp
                            )
                        }
                        TextButton({ vm.openSavedScan() }) { Text(stringResource(R.string.open)) }
                    }
                }
            }
            if (st.vaultEntries.isNotEmpty()) {
                Card(
                    Modifier.fillMaxWidth().clickable { vm.showVault(true) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.vault_title), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(stringResource(R.string.vault_summary, st.vaultEntries.size, size(st.vaultTotalBytes)), fontSize = 11.sp)
                        }
                        TextButton({ vm.showVault(true) }) { Text(stringResource(R.string.open)) }
                    }
                }
            }
            val filterCount = st.settings.includedFolders.size + st.settings.excludedFolders.size
            if (filterCount > 0) {
                Card(
                    Modifier.fillMaxWidth().clickable { vm.showSettings(true) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Text(
                        stringResource(R.string.folder_filters_active, st.settings.includedFolders.size, st.settings.excludedFolders.size),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            if (!st.permissionsOk) {
                NoticeCard(stringResource(R.string.perm_media_title), stringResource(R.string.perm_media_body),
                    stringResource(R.string.perm_grant)) { vm.host?.requestPermissions() }
            }
            if (Build.VERSION.SDK_INT >= 30 && !st.allFilesOk) {
                NoticeCard(stringResource(R.string.perm_all_title), stringResource(R.string.perm_all_body),
                    stringResource(R.string.perm_enable)) { vm.host?.openAllFilesSettings() }
            }
            if (!st.batteryUnrestricted) {
                NoticeCard(stringResource(R.string.perm_bg_title), stringResource(R.string.perm_bg_body),
                    stringResource(R.string.perm_enable)) { vm.host?.openBatterySettings() }
            }
            if (Build.VERSION.SDK_INT >= 33 && !st.notificationsOk) {
                NoticeCard(stringResource(R.string.perm_notif_title), stringResource(R.string.perm_notif_body),
                    stringResource(R.string.perm_grant)) { vm.host?.requestNotificationPermission() }
            }

            // ---- اختصارات التنظيف الذكية ----
            Text(stringResource(R.string.quick_presets), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton({ vm.startScan(ScanMode.WHATSAPP_SENT) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Send, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.mode_whatsapp_sent), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton({ vm.startScan(ScanMode.OLD_SCREENSHOTS) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Screenshot, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.mode_old_screenshots), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Text(stringResource(R.string.choose_type), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            val modes = listOf(
                Triple(ScanMode.IMAGES, Icons.Rounded.Image, R.string.mode_images),
                Triple(ScanMode.VIDEOS, Icons.Rounded.VideoLibrary, R.string.mode_videos),
                Triple(ScanMode.DOCUMENTS, Icons.Rounded.Description, R.string.mode_docs),
                Triple(ScanMode.AUDIO, Icons.Rounded.AudioFile, R.string.mode_audio),
                Triple(ScanMode.BLURRY, Icons.Rounded.BlurOn, R.string.mode_blurry),
                Triple(ScanMode.LARGE, Icons.Rounded.Storage, R.string.mode_large),
                Triple(ScanMode.OTHER, Icons.Rounded.FolderZip, R.string.mode_other),
                Triple(ScanMode.SIZE, Icons.Rounded.Scale, R.string.mode_size)
            )
            modes.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (m, icon, label) ->
                        ModeCard(icon, stringResource(label), Modifier.weight(1f)) { vm.startScan(m) }
                    }
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.how_title), fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.how_body), fontSize = 13.sp)
                    Text(stringResource(R.string.privacy_note), fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .8f))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun NoticeCard(title: String, body: String, action: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(body, fontSize = 13.sp)
            Button(onClick) { Text(action) }
        }
    }
}

@Composable
private fun ModeCard(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Card(
        modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White)
            }
            Spacer(Modifier.height(8.dp))
            Text(label, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, fontSize = 14.sp)
        }
    }
}

// ====================================================================== الفحص
@Composable
private fun ScanningScreen(st: com.similarfinder.app.UiState, vm: MainViewModel) {
    val p = st.progress
    Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(contentAlignment = Alignment.Center) {
            if (p.total > 0) CircularProgressIndicator(progress = { p.fraction }, modifier = Modifier.size(150.dp), strokeWidth = 10.dp)
            else CircularProgressIndicator(modifier = Modifier.size(150.dp), strokeWidth = 10.dp)
            Text(if (p.total > 0) "${(p.fraction * 100).roundToInt()}%" else "…", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
        Text(p.stage, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (p.total > 0) Text("${p.done} / ${p.total}", color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
        else if (p.done > 0) Text(stringResource(R.string.files_found, p.done))
        Spacer(Modifier.height(8.dp))
        Text(p.currentName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
        Spacer(Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onClick = { vm.host?.moveToBackground() }) { Text(stringResource(R.string.run_in_bg)) }
            OutlinedButton(onClick = { vm.cancelScan() }) { Text(stringResource(R.string.cancel)) }
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.scan_bg_hint), fontSize = 12.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.scan_tip), fontSize = 12.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
    }
}

// ====================================================================== النتائج
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResultsScreen(st: com.similarfinder.app.UiState, vm: MainViewModel) {
    var confirmDelete by remember { mutableStateOf(false) }
    val groups = st.visibleGroups
    val reclaimable = groups.sumOf { it.reclaimable }

    Column(Modifier.fillMaxSize()) {
        // الشريط العلوي
        Surface(color = MaterialTheme.colorScheme.primary, contentColor = Color.White) {
            Column(Modifier.statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ vm.backToHome() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.results_title), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(stringResource(R.string.results_summary, groups.size, size(reclaimable)), fontSize = 12.sp)
                    }
                    if (groups.isNotEmpty()) {
                        IconButton({ vm.showSwipeReview(true) }) {
                            Icon(Icons.Rounded.Swipe, stringResource(R.string.swipe_btn), tint = Color.White)
                        }
                    }
                    var keepMenu by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ keepMenu = true }, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                            Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.smart_select))
                        }
                        DropdownMenu(keepMenu, { keepMenu = false }) {
                            listOf(
                                KeepRule.BEST to R.string.keep_best, KeepRule.OLDEST to R.string.keep_oldest,
                                KeepRule.NEWEST to R.string.keep_newest, KeepRule.LARGEST to R.string.keep_largest
                            ).forEach { (rule, label) ->
                                DropdownMenuItem({ Text(stringResource(label)) }, { keepMenu = false; vm.applyKeepRule(rule) })
                            }
                        }
                    }
                }
                val kinds = st.groups.map { it.kind }.distinct()
                if (kinds.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
                        item { KindChip(null, st.kindFilter == null) { vm.setFilter(null) } }
                        items(kinds) { k -> KindChip(k, st.kindFilter == k) { vm.setFilter(k) } }
                    }
                }
                st.result?.let { r ->
                    if (r.aiImageUsed || r.aiTextUsed)
                        Text(stringResource(R.string.ai_used), fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, top = 4.dp), color = Color.White.copy(alpha = .9f))
                }
            }
        }

        if (groups.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Rounded.Search, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.no_results), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (st.freedBytes > 0) Text(stringResource(R.string.freed, size(st.freedBytes)), color = MaterialTheme.colorScheme.tertiary)
                Text(stringResource(R.string.no_results_hint), textAlign = TextAlign.Center, fontSize = 13.sp)
            }
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(groups, key = { it.id }) { g -> GroupCard(g, st.selected, vm) }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }

        if (st.selected.isNotEmpty()) ActionBar(st, vm) { confirmDelete = true }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(if (st.useTrash) R.string.confirm_delete_trash else R.string.confirm_delete_perm,
                        st.selected.size, size(st.selectedBytes)))
                    FilledTonalButton(
                        onClick = { confirmDelete = false; vm.moveSelectedToVault() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.vault_move_action), fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton({ confirmDelete = false; vm.deleteSelected() }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KindChip(k: FileKind?, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected, onClick, label = { Text(kindLabel(k)) },
        leadingIcon = k?.let { { Icon(kindIcon(it), null, Modifier.size(16.dp)) } })
}

@Composable
private fun GroupCard(g: DuplicateGroup, selected: Set<String>, vm: MainViewModel) {
    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(kindIcon(g.kind), null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(reasonLabel(g.reason), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(stringResource(R.string.group_info, g.items.size, size(g.reclaimable)), fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
                }
                if (!g.isCleanerGroup) {
                    Surface(shape = RoundedCornerShape(50), color = if (g.similarity >= 95) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary) {
                        Text("${g.similarity}%", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                    }
                } else {
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondary) {
                        Text(size(g.reclaimable), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                    }
                }
            }
            g.items.forEach { item ->
                ItemRow(
                    item = item,
                    isKeep = g.keepId.isNotEmpty() && item.id == g.keepId,
                    showStar = !g.isCleanerGroup,
                    checked = item.id in selected,
                    onToggle = { vm.toggle(item.id) },
                    onKeep = { vm.setKeep(g, item.id) },
                    onOpen = { vm.preview(item) }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton({ vm.selectGroupDuplicates(g) }) {
                    Text(stringResource(if (g.isCleanerGroup) R.string.select_all_group else R.string.select_dups), fontSize = 12.sp)
                }
                TextButton({ vm.clearGroup(g) }) { Text(stringResource(R.string.deselect), fontSize = 12.sp) }
                if (g.items.size >= 2) {
                    Spacer(Modifier.weight(1f))
                    TextButton({ vm.openCompare(g) }) {
                        Icon(Icons.Rounded.Compare, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.compare), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemRow(
    item: FileItem,
    isKeep: Boolean,
    showStar: Boolean,
    checked: Boolean,
    onToggle: () -> Unit,
    onKeep: () -> Unit,
    onOpen: () -> Unit
) {
    val date = remember(item.modified) { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.modified)) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (isKeep) MaterialTheme.colorScheme.tertiary.copy(alpha = .10f) else Color.Transparent)
            .clickable(onClick = onOpen).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked, { onToggle() })
        Thumb(item, Modifier.size(64.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            val dim = if (item.width > 0) " • ${item.width}×${item.height}" else ""
            val sharpTxt = if (item.sharpness >= 0f) " • ${stringResource(R.string.sharpness_short, item.sharpness.roundToInt())}" else ""
            Text("${size(item.size)}$dim$sharpTxt • $date", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f))
            Text(item.folder.removePrefix("/storage/emulated/0/"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f))
            FaceBadgeText(item.faceTag)?.let { fb ->
                Text(
                    fb,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.faceTag == FaceTag.EYES_CLOSED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                )
            }
            if (isKeep) Text(stringResource(R.string.best_keep), fontSize = 11.sp, color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
        }
        if (showStar) {
            IconButton(onKeep) {
                Icon(if (isKeep) Icons.Rounded.Star else Icons.Rounded.StarBorder, stringResource(R.string.make_original),
                    tint = if (isKeep) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
            }
        }
    }
}

@Composable
private fun Thumb(item: FileItem, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO) {
            AsyncImage(item.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (item.kind == FileKind.VIDEO) Icon(Icons.Rounded.PlayCircle, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size(26.dp))
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(kindIcon(item.kind), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                Text(item.extension.uppercase().take(5), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ActionBar(st: com.similarfinder.app.UiState, vm: MainViewModel, onDelete: () -> Unit) {
    var driveMenu by remember { mutableStateOf(false) }
    Surface(shadowElevation = 12.dp, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.selected_info, st.selected.size, size(st.selectedBytes)), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton({ vm.clearSelection() }) { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.deselect_all)) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionBtn(Icons.Rounded.Delete, R.string.delete, Modifier.weight(1f), MaterialTheme.colorScheme.error, onDelete)
                ActionBtn(Icons.Rounded.DriveFileMove, R.string.move, Modifier.weight(1f)) { vm.requestFolderOp(FolderOp.MOVE) }
                ActionBtn(Icons.Rounded.ContentCopy, R.string.save_copy, Modifier.weight(1f)) { vm.requestFolderOp(FolderOp.COPY) }
                Box(Modifier.weight(1f)) {
                    ActionBtn(Icons.Rounded.CloudUpload, R.string.drive, Modifier.fillMaxWidth()) { driveMenu = true }
                    DropdownMenu(driveMenu, { driveMenu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.drive_upload)) }, { driveMenu = false; vm.requestDrive(false) })
                        DropdownMenuItem({ Text(stringResource(R.string.drive_upload_delete)) }, { driveMenu = false; vm.requestDrive(true) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionBtn(icon: ImageVector, label: Int, modifier: Modifier, tint: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier, contentPadding = PaddingValues(vertical = 8.dp, horizontal = 2.dp), shape = RoundedCornerShape(14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = tint)
            Text(stringResource(label), fontSize = 11.sp, maxLines = 1, color = tint)
        }
    }
}

// ====================================================================== نوافذ
@Composable
private fun BusyDialog(
    text: String,
    fraction: Float,
    name: String,
    canBackground: Boolean,
    onBackground: () -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {
            if (canBackground) {
                TextButton(onBackground) { Text(stringResource(R.string.run_in_bg)) }
            }
        },
        dismissButton = {
            if (canBackground) {
                TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
            }
        },
        title = { Text(text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fraction in 0f..1f) LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
        }
    )
}

@Composable
private fun UpdateDialog(st: com.similarfinder.app.UiState, vm: MainViewModel) {
    val info = st.updateInfo ?: return
    val downloading = st.updateDownloadFraction >= 0f
    val ready = st.downloadedUpdateApk?.exists() == true
    AlertDialog(
        onDismissRequest = { vm.showUpdateDialog(false) },
        title = { Text(stringResource(R.string.update_available_title, info.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.update_available_body, com.similarfinder.app.BuildConfig.VERSION_NAME, info.version),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (info.sizeBytes > 0L) {
                    Text(
                        stringResource(R.string.update_size, size(info.sizeBytes)),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f)
                    )
                }
                if (info.notes.isNotBlank()) {
                    Text(info.notes, fontSize = 12.sp)
                }
                if (downloading) {
                    val pct = (st.updateDownloadFraction * 100).roundToInt().coerceIn(0, 100)
                    LinearProgressIndicator(progress = { st.updateDownloadFraction }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.update_downloading, pct), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (downloading) {
                TextButton({ vm.showUpdateDialog(false) }) { Text(stringResource(R.string.run_in_bg)) }
            } else {
                Button(onClick = { vm.startUpdateDownload() }) {
                    Text(stringResource(if (ready) R.string.update_install_now else R.string.update_now))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (downloading) vm.cancelUpdateDownload() else vm.showUpdateDialog(false)
            }) {
                Text(stringResource(if (downloading) R.string.cancel else R.string.update_later))
            }
        }
    )
}

/** نافذة مقارنة عنصرين جنباً إلى جنب مع تكبير متزامن باللمس (Pinch-to-Zoom). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompareDialog(g: DuplicateGroup, selected: Set<String>, vm: MainViewModel) {
    if (g.items.size < 2) return
    var rightIdx by remember(g.id, g.items.size) { mutableIntStateOf(1) }
    val safeRight = rightIdx.coerceIn(1, g.items.lastIndex)
    val left = g.items[0]
    val right = g.items[safeRight]
    var scale by remember(g.id, safeRight) { mutableFloatStateOf(1f) }
    var offset by remember(g.id, safeRight) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = { vm.openCompare(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            Modifier.fillMaxWidth().padding(12.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(14.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.compare_title), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    if (scale > 1.05f) {
                        TextButton({ scale = 1f; offset = Offset.Zero }) { Text("1x") }
                    }
                    IconButton({ vm.openCompare(null) }) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
                }

                if (g.items.size > 2) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items((1 until g.items.size).toList()) { idx ->
                            FilterChip(
                                selected = safeRight == idx,
                                onClick = { rightIdx = idx },
                                label = { Text("#${idx + 1}") }
                            )
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().pointerInput(g.id, safeRight) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            offset = if (newScale <= 1.02f) Offset.Zero else offset + pan
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ComparePane(
                        item = left,
                        isKeep = g.keepId.isNotEmpty() && left.id == g.keepId,
                        showStar = !g.isCleanerGroup,
                        checked = left.id in selected,
                        scale = scale,
                        offset = offset,
                        modifier = Modifier.weight(1f),
                        onKeep = { vm.setKeep(g, left.id) },
                        onToggle = { vm.toggle(left.id) }
                    )
                    ComparePane(
                        item = right,
                        isKeep = g.keepId.isNotEmpty() && right.id == g.keepId,
                        showStar = !g.isCleanerGroup,
                        checked = right.id in selected,
                        scale = scale,
                        offset = offset,
                        modifier = Modifier.weight(1f),
                        onKeep = { vm.setKeep(g, right.id) },
                        onToggle = { vm.toggle(right.id) }
                    )
                }

                Text(
                    stringResource(R.string.compare_zoom_hint),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun ComparePane(
    item: FileItem,
    isKeep: Boolean,
    showStar: Boolean,
    checked: Boolean,
    scale: Float,
    offset: Offset,
    modifier: Modifier,
    onKeep: () -> Unit,
    onToggle: () -> Unit
) {
    val date = remember(item.modified) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(item.modified)) }
    Card(
        modifier,
        shape = RoundedCornerShape(14.dp),
        border = if (isKeep) BorderStroke(2.dp, MaterialTheme.colorScheme.tertiary) else null,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .5f))
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(0.85f).clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = .12f)),
                contentAlignment = Alignment.Center
            ) {
                if (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO) {
                    AsyncImage(
                        model = item.uri,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y
                        )
                    )
                } else {
                    Thumb(item, Modifier.size(72.dp))
                }
            }
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(size(item.size), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            if (item.width > 0) Text("${item.width}×${item.height}", fontSize = 11.sp)
            if (item.sharpness >= 0f) Text(stringResource(R.string.sharpness_short, item.sharpness.roundToInt()), fontSize = 11.sp)
            FaceBadgeText(item.faceTag)?.let { fb ->
                Text(
                    fb,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.faceTag == FaceTag.EYES_CLOSED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary
                )
            }
            Text(date, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .65f))
            Text(
                item.folder.removePrefix("/storage/emulated/0/"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = .55f)
            )
            if (showStar && !isKeep) {
                OutlinedButton(onKeep, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                    Icon(Icons.Rounded.StarBorder, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.make_original), fontSize = 11.sp, maxLines = 1)
                }
            } else if (isKeep) {
                Text(
                    stringResource(R.string.best_keep),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.Bold
                )
            }
            FilledTonalButton(onToggle, Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                Text(stringResource(if (checked) R.string.deselect else R.string.select_for_action), fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PreviewDialog(item: FileItem, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 15.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Thumb(item, Modifier.fillMaxWidth().aspectRatio(1.2f))
                Text("${size(item.size)}  •  ${item.mime}", fontSize = 12.sp)
                if (item.width > 0) Text("${item.width}×${item.height}", fontSize = 12.sp)
                if (item.sharpness >= 0f) Text(stringResource(R.string.sharpness_short, item.sharpness.roundToInt()), fontSize = 12.sp)
                Text(item.path ?: item.uri.toString(), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
            }
        },
        confirmButton = {
            TextButton({
                try {
                    val uri: Uri = if (item.uri.scheme == "file" && item.path != null)
                        FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(item.path))
                    else item.uri
                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime.ifBlank { "*/*" })
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) { }
            }) { Icon(Icons.Rounded.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.open)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(st: com.similarfinder.app.UiState, vm: MainViewModel) {
    val s = st.settings
    AlertDialog(
        onDismissRequest = { vm.showSettings(false) },
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // ---- اللغة ----
                Text(stringResource(R.string.set_language), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("sys" to R.string.lang_sys, "ar" to R.string.lang_ar, "en" to R.string.lang_en).forEach { (code, label) ->
                        FilterChip(
                            selected = st.language == code,
                            onClick = { vm.setLanguage(code) },
                            label = { Text(stringResource(label), fontSize = 12.sp) }
                        )
                    }
                }
                HorizontalDivider()

                // ---- تصفية المجلدات ----
                Text(stringResource(R.string.set_inc_folders), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(stringResource(R.string.set_inc_folders_hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
                s.includedFolders.forEach { p ->
                    FolderChipRow(com.similarfinder.app.scan.FileLister.displayFolder(p)) { vm.removeIncludedFolder(p) }
                }
                OutlinedButton({ vm.requestFolderOp(FolderOp.ADD_INCLUDE) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add_inc_folder), fontSize = 12.sp)
                }

                Text(stringResource(R.string.set_exc_folders), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                s.excludedFolders.forEach { p ->
                    FolderChipRow(com.similarfinder.app.scan.FileLister.displayFolder(p)) { vm.removeExcludedFolder(p) }
                }
                OutlinedButton({ vm.requestFolderOp(FolderOp.ADD_EXCLUDE) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add_exc_folder), fontSize = 12.sp)
                }
                HorizontalDivider()

                // ---- معايير الدقة ----
                LabeledSlider(stringResource(R.string.set_visual, s.visualSensitivity), s.visualSensitivity.toFloat(), 0f..100f,
                    stringResource(R.string.set_visual_hint)) { vm.updateSettings(s.copy(visualSensitivity = it.roundToInt())) }
                SwitchRow(stringResource(R.string.set_ai), stringResource(R.string.set_ai_hint), s.useAi) { vm.updateSettings(s.copy(useAi = it)) }
                if (s.useAi) LabeledSlider(stringResource(R.string.set_ai_thr, (s.aiThreshold * 100).roundToInt()), s.aiThreshold, 0.80f..0.99f,
                    stringResource(R.string.set_ai_thr_hint)) { vm.updateSettings(s.copy(aiThreshold = (it * 100).roundToInt() / 100f)) }
                LabeledSlider(stringResource(R.string.set_text_thr, (s.textThreshold * 100).roundToInt()), s.textThreshold, 0.5f..1f,
                    null) { vm.updateSettings(s.copy(textThreshold = (it * 100).roundToInt() / 100f)) }
                LabeledSlider(stringResource(R.string.set_blur_thr, s.blurThreshold.roundToInt()), s.blurThreshold, 25f..200f,
                    stringResource(R.string.set_blur_thr_hint)) { vm.updateSettings(s.copy(blurThreshold = it.roundToInt().toFloat())) }
                LabeledSlider(stringResource(R.string.set_large_mb, s.largeFileMinMb), s.largeFileMinMb.toFloat(), 10f..500f,
                    null) { vm.updateSettings(s.copy(largeFileMinMb = it.roundToInt())) }
                LabeledSlider(stringResource(R.string.set_size_tol, s.sizeTolerancePercent), s.sizeTolerancePercent, 0f..10f,
                    null) { vm.updateSettings(s.copy(sizeTolerancePercent = (it * 10).roundToInt() / 10f)) }
                LabeledSlider(stringResource(R.string.set_min_size, s.minFileSizeKb), s.minFileSizeKb.toFloat(), 1f..2048f,
                    null) { vm.updateSettings(s.copy(minFileSizeKb = it.roundToInt())) }
                SwitchRow(stringResource(R.string.set_hidden), null, s.includeHidden) { vm.updateSettings(s.copy(includeHidden = it)) }
                SwitchRow(stringResource(R.string.set_trash), stringResource(R.string.set_trash_hint), st.useTrash) { vm.setUseTrash(it) }
                SwitchRow(stringResource(R.string.set_pergroup), stringResource(R.string.set_pergroup_hint), st.perGroupFolders) { vm.setPerGroup(it) }
                SwitchRow(stringResource(R.string.set_guard), stringResource(R.string.set_guard_hint), st.storageGuardEnabled) { vm.setStorageGuard(it) }
                SwitchRow(stringResource(R.string.set_auto_update), stringResource(R.string.set_auto_update_hint), st.autoCheckUpdates) { vm.setAutoCheckUpdates(it) }
                OutlinedButton({ vm.showSettings(false); vm.showVault(true) }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.vault_title))
                }
                if (!st.batteryUnrestricted) {
                    OutlinedButton({ vm.host?.openBatterySettings() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.perm_bg_title)) }
                }
                OutlinedButton({ vm.showSettings(false); vm.checkForUpdates(manual = true) }, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.update_check))
                }
                OutlinedButton({ vm.clearCache() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.clear_cache)) }
                Text(
                    stringResource(R.string.app_version_label, com.similarfinder.app.BuildConfig.VERSION_NAME),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
        },
        confirmButton = { TextButton({ vm.showSettings(false) }) { Text(stringResource(R.string.done)) } }
    )
}

@Composable
private fun FolderChipRow(label: String, onRemove: () -> Unit) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onRemove, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, null, Modifier.size(16.dp)) }
        }
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, hint: String?, onChange: (Float) -> Unit) {
    Column {
        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Slider(value, onChange, valueRange = range)
        if (hint != null) Text(hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            if (hint != null) Text(hint, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f))
        }
        Switch(checked, onChange)
    }
}
