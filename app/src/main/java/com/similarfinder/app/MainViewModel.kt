package com.similarfinder.app

import android.Manifest
import android.app.Application
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.similarfinder.app.actions.DriveUploader
import com.similarfinder.app.actions.FileActions
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FileItem
import com.similarfinder.app.data.FileKind
import com.similarfinder.app.data.KeepRule
import com.similarfinder.app.data.ScanMode
import com.similarfinder.app.data.ScanProgress
import com.similarfinder.app.data.ScanSettings
import com.similarfinder.app.scan.BackgroundScanState
import com.similarfinder.app.scan.FeatureCache
import com.similarfinder.app.scan.FileLister
import com.similarfinder.app.scan.ScanController
import com.similarfinder.app.scan.ScanResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { HOME, SCANNING, RESULTS }
enum class FolderOp { MOVE, COPY }

data class UiState(
    val screen: Screen = Screen.HOME,
    val mode: ScanMode = ScanMode.ALL,
    val progress: ScanProgress = ScanProgress(),
    val result: ScanResult? = null,
    val groups: List<DuplicateGroup> = emptyList(),
    val selected: Set<String> = emptySet(),
    val kindFilter: FileKind? = null,
    val settings: ScanSettings = ScanSettings(),
    val useTrash: Boolean = true,
    val perGroupFolders: Boolean = true,
    val busy: String? = null,
    val busyFraction: Float = -1f,
    val message: String? = null,
    val permissionsOk: Boolean = false,
    val allFilesOk: Boolean = false,
    val notificationsOk: Boolean = true,
    val batteryUnrestricted: Boolean = true,
    val showSettings: Boolean = false,
    val preview: FileItem? = null,
    val freedBytes: Long = 0
) {
    val selectedItems: List<FileItem>
        get() = groups.flatMap { it.items }.filter { it.id in selected }
    val selectedBytes: Long get() = selectedItems.sumOf { it.size }
    val visibleGroups: List<DuplicateGroup>
        get() = kindFilter?.let { k -> groups.filter { it.kind == k } } ?: groups
}

/** عمليات تحتاج واجهة النظام (نوافذ/أذونات) ينفذها النشاط. */
interface Host {
    fun requestPermissions()
    fun requestNotificationPermission()
    fun openAllFilesSettings()
    fun openBatterySettings()
    fun moveToBackground()
    fun launchSender(sender: IntentSender)
    fun pickFolder()
    fun authorizeDrive()
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    private val prefs = ctx.getSharedPreferences("prefs", 0)
    private val _state = MutableStateFlow(UiState(settings = loadSettings(), useTrash = prefs.getBoolean("trash", true),
        perGroupFolders = prefs.getBoolean("pergroup", true)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    var host: Host? = null
    private var appliedScanId: Long = -1L

    private var pendingFolderOp = FolderOp.MOVE
    private var pendingDriveDelete = false
    private var deleteQueue: List<FileItem> = emptyList()
    private var pendingIntentItems: List<FileItem> = emptyList()

    init {
        refreshPermissions()
        observeBackgroundScan()
    }

    private fun observeBackgroundScan() {
        viewModelScope.launch {
            ScanController.state.collect { bg ->
                when (bg) {
                    is BackgroundScanState.Idle -> {
                        if (_state.value.screen == Screen.SCANNING) {
                            _state.update { it.copy(screen = Screen.HOME) }
                        }
                    }
                    is BackgroundScanState.Running -> {
                        _state.update {
                            it.copy(screen = Screen.SCANNING, mode = bg.mode, progress = bg.progress)
                        }
                    }
                    is BackgroundScanState.Finished -> {
                        if (appliedScanId != bg.scanId) {
                            appliedScanId = bg.scanId
                            _state.update {
                                it.copy(
                                    screen = Screen.RESULTS,
                                    mode = bg.mode,
                                    result = bg.result,
                                    groups = bg.result.groups,
                                    selected = emptySet(),
                                    kindFilter = null,
                                    freedBytes = 0
                                )
                            }
                        }
                    }
                    is BackgroundScanState.Failed -> {
                        if (appliedScanId != bg.scanId) {
                            appliedScanId = bg.scanId
                            _state.update {
                                it.copy(
                                    screen = Screen.HOME,
                                    message = ctx.getString(R.string.msg_scan_failed, bg.error)
                                )
                            }
                            ScanController.resetToIdle()
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- أذونات
    fun refreshPermissions() {
        val perms = requiredPermissions()
        val ok = perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
        val notifOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val pm = ctx.getSystemService(PowerManager::class.java)
        val batteryOk = pm?.isIgnoringBatteryOptimizations(ctx.packageName) ?: true
        _state.update {
            it.copy(
                permissionsOk = ok,
                allFilesOk = FileLister.hasAllFilesAccess(),
                notificationsOk = notifOk,
                batteryUnrestricted = batteryOk
            )
        }
    }

    companion object {
        fun requiredPermissions(): Array<String> =
            if (Build.VERSION.SDK_INT >= 33) arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO
            ) else if (Build.VERSION.SDK_INT >= 29) arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    // ---------------------------------------------------------------- إعدادات
    private fun loadSettings() = ScanSettings(
        visualSensitivity = prefs.getInt("sens", 35),
        useAi = prefs.getBoolean("ai", true),
        aiThreshold = prefs.getFloat("aithr", 0.92f),
        textThreshold = prefs.getFloat("txtthr", 0.80f),
        sizeTolerancePercent = prefs.getFloat("sizetol", 1f),
        minFileSizeKb = prefs.getInt("minkb", 10),
        includeHidden = prefs.getBoolean("hidden", false)
    )

    fun updateSettings(s: ScanSettings) {
        prefs.edit().putInt("sens", s.visualSensitivity).putBoolean("ai", s.useAi).putFloat("aithr", s.aiThreshold)
            .putFloat("txtthr", s.textThreshold).putFloat("sizetol", s.sizeTolerancePercent)
            .putInt("minkb", s.minFileSizeKb).putBoolean("hidden", s.includeHidden).apply()
        _state.update { it.copy(settings = s) }
    }

    fun setUseTrash(v: Boolean) { prefs.edit().putBoolean("trash", v).apply(); _state.update { it.copy(useTrash = v) } }
    fun setPerGroup(v: Boolean) { prefs.edit().putBoolean("pergroup", v).apply(); _state.update { it.copy(perGroupFolders = v) } }
    fun showSettings(v: Boolean) = _state.update { it.copy(showSettings = v) }
    fun clearCache() = viewModelScope.launch(Dispatchers.IO) {
        FeatureCache(ctx).clear(); _state.update { it.copy(message = ctx.getString(R.string.msg_cache_cleared)) }
    }
    fun consumeMessage() = _state.update { it.copy(message = null) }
    fun preview(item: FileItem?) = _state.update { it.copy(preview = item) }
    fun setFilter(k: FileKind?) = _state.update { it.copy(kindFilter = k) }

    // ---------------------------------------------------------------- الفحص
    fun startScan(mode: ScanMode) {
        if (!_state.value.permissionsOk) { host?.requestPermissions(); return }
        _state.update {
            it.copy(
                screen = Screen.SCANNING,
                mode = mode,
                progress = ScanProgress(ctx.getString(R.string.stage_listing)),
                selected = emptySet(),
                kindFilter = null,
                freedBytes = 0
            )
        }
        ScanController.start(ctx, mode, _state.value.settings)
    }

    fun cancelScan() {
        ScanController.cancel(ctx)
        _state.update { it.copy(screen = Screen.HOME) }
    }

    fun backToHome() {
        ScanController.resetToIdle()
        _state.update { it.copy(screen = Screen.HOME, selected = emptySet()) }
    }

    // ---------------------------------------------------------------- التحديد
    fun toggle(id: String) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }

    fun selectGroupDuplicates(g: DuplicateGroup) = _state.update {
        it.copy(selected = it.selected - g.items.map { f -> f.id }.toSet() + g.items.filter { f -> f.id != g.keepId }.map { f -> f.id })
    }

    fun clearGroup(g: DuplicateGroup) = _state.update { it.copy(selected = it.selected - g.items.map { f -> f.id }.toSet()) }

    /** تحديد ذكي: كل المكرر في كل المجموعات الظاهرة عدا "الأفضل". */
    fun autoSelectAll() = _state.update { st ->
        val ids = st.visibleGroups.flatMap { g -> g.items.filter { it.id != g.keepId }.map { it.id } }
        st.copy(selected = st.selected + ids)
    }

    /** يطبّق قاعدة اختيار "الأصل" على المجموعات الظاهرة ثم يحدد كل ما عداه. */
    fun applyKeepRule(rule: KeepRule) = _state.update { st ->
        val visible = st.visibleGroups.map { it.id }.toSet()
        val newGroups = st.groups.map { g ->
            if (g.id !in visible) g else {
                val keep = when (rule) {
                    KeepRule.BEST -> g.items.firstOrNull { it.id == g.bestId } ?: g.items.first()
                    KeepRule.OLDEST -> g.items.minBy { it.modified }
                    KeepRule.NEWEST -> g.items.maxBy { it.modified }
                    KeepRule.LARGEST -> g.items.maxBy { it.size }
                }
                g.copy(keepId = keep.id, items = listOf(keep) + g.items.filter { it.id != keep.id })
            }
        }
        val ids = newGroups.filter { it.id in visible }.flatMap { g -> g.items.filter { it.id != g.keepId }.map { it.id } }
        st.copy(groups = newGroups, selected = st.selected + ids)
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun setKeep(g: DuplicateGroup, id: String) = _state.update { st ->
        st.copy(groups = st.groups.map { if (it.id == g.id) it.copy(keepId = id, items = listOf(it.items.first { f -> f.id == id }) + it.items.filter { f -> f.id != id }) else it },
            selected = st.selected - id)
    }

    // ---------------------------------------------------------------- حذف
    fun deleteSelected() = deleteItems(_state.value.selectedItems)

    fun deleteItems(items: List<FileItem>) {
        if (items.isEmpty()) return
        deleteQueue = items
        viewModelScope.launch {
            _state.update { it.copy(busy = ctx.getString(R.string.busy_deleting), busyFraction = -1f) }
            val r = withContext(Dispatchers.IO) { FileActions.delete(ctx, items, _state.value.useTrash) }
            if (r.deleted.isNotEmpty()) removeItems(r.deleted)
            pendingIntentItems = r.intentItems
            deleteQueue = items.filter { f -> r.deleted.none { it.id == f.id } && r.failed.none { it.id == f.id } }
            _state.update { it.copy(busy = null) }
            if (r.intent != null) host?.launchSender(r.intent)
            else if (r.failed.isNotEmpty()) _state.update { it.copy(message = ctx.getString(R.string.msg_delete_failed, r.failed.size)) }
            else _state.update { it.copy(message = ctx.getString(R.string.msg_deleted, r.deleted.size)) }
        }
    }

    fun onDeleteResult(ok: Boolean) {
        if (!ok) { _state.update { it.copy(message = ctx.getString(R.string.msg_delete_cancelled)) }; return }
        if (Build.VERSION.SDK_INT >= 30) {
            removeItems(pendingIntentItems)
            _state.update { it.copy(message = ctx.getString(R.string.msg_deleted, pendingIntentItems.size)) }
            pendingIntentItems = emptyList()
        } else {
            // أندرويد 10: بعد الإذن نكرر الحذف للعنصر ثم نتابع الباقي
            val again = pendingIntentItems + deleteQueue
            pendingIntentItems = emptyList()
            deleteItems(again.distinctBy { it.id })
        }
    }

    private fun removeItems(removed: List<FileItem>) {
        val ids = removed.map { it.id }.toSet()
        val bytes = removed.sumOf { it.size }
        _state.update { st ->
            val ng = st.groups.mapNotNull { g ->
                val left = g.items.filter { it.id !in ids }
                if (left.size < 2) null
                else g.copy(items = left, keepId = if (left.any { it.id == g.keepId }) g.keepId else left.first().id,
                    bestId = if (left.any { it.id == g.bestId }) g.bestId else left.first().id)
            }
            st.copy(groups = ng, selected = st.selected - ids, freedBytes = st.freedBytes + bytes)
        }
    }

    // ---------------------------------------------------------------- نقل / نسخ إلى مجلد
    fun requestFolderOp(op: FolderOp) {
        if (_state.value.selected.isEmpty()) return
        pendingFolderOp = op
        host?.pickFolder()
    }

    fun onFolderPicked(uri: Uri?) {
        if (uri == null) return
        val st = _state.value
        val pairs = st.groups.map { g -> g to g.items.filter { it.id in st.selected } }.filter { it.second.isNotEmpty() }
        val op = pendingFolderOp
        viewModelScope.launch {
            _state.update { it.copy(busy = ctx.getString(if (op == FolderOp.MOVE) R.string.busy_moving else R.string.busy_copying)) }
            val r = withContext(Dispatchers.IO) {
                FileActions.copyToFolder(ctx, uri, pairs, st.perGroupFolders) { d, t, n ->
                    _state.update { s -> s.copy(busyFraction = if (t == 0) -1f else d.toFloat() / t, progress = s.progress.copy(currentName = n)) }
                }
            }
            _state.update { it.copy(busy = null, busyFraction = -1f) }
            if (op == FolderOp.MOVE && r.copied.isNotEmpty()) {
                _state.update { it.copy(message = ctx.getString(R.string.msg_copied_now_delete, r.copied.size)) }
                deleteItems(r.copied)
            } else {
                _state.update { it.copy(message = ctx.getString(R.string.msg_copied, r.copied.size, r.failed.size)) }
            }
        }
    }

    // ---------------------------------------------------------------- Google Drive
    fun requestDrive(deleteAfter: Boolean) {
        if (_state.value.selected.isEmpty()) return
        pendingDriveDelete = deleteAfter
        host?.authorizeDrive()
    }

    fun onDriveToken(token: String?, error: String? = null) {
        if (token == null) {
            _state.update { it.copy(message = ctx.getString(R.string.msg_drive_auth_failed, error ?: "")) }
            return
        }
        val st = _state.value
        val pairs = st.groups.map { g -> g to g.items.filter { it.id in st.selected } }.filter { it.second.isNotEmpty() }
        val total = pairs.sumOf { it.second.size }
        val deleteAfter = pendingDriveDelete
        viewModelScope.launch {
            _state.update { it.copy(busy = ctx.getString(R.string.busy_uploading), busyFraction = 0f) }
            val uploaded = ArrayList<FileItem>()
            var failed = 0
            var lastError = ""
            withContext(Dispatchers.IO) {
                try {
                    val up = DriveUploader(ctx, token)
                    val root = up.ensureFolder(ctx.getString(R.string.drive_root_folder))
                    var done = 0
                    for ((g, items) in pairs) {
                        val sub = up.ensureFolder("%s %03d".format(ctx.getString(R.string.drive_group_prefix), g.id + 1), root)
                        for (item in items) {
                            _state.update { s -> s.copy(busyFraction = done.toFloat() / total, progress = s.progress.copy(currentName = item.name)) }
                            try { up.upload(item, sub); uploaded.add(item) } catch (e: Throwable) { failed++; lastError = e.message ?: "" }
                            done++
                        }
                    }
                } catch (e: Throwable) {
                    failed = total - uploaded.size; lastError = e.message ?: ""
                }
            }
            _state.update { it.copy(busy = null, busyFraction = -1f,
                message = ctx.getString(R.string.msg_uploaded, uploaded.size, failed) + if (lastError.isNotEmpty() && failed > 0) "\n$lastError" else "") }
            if (deleteAfter && uploaded.isNotEmpty()) deleteItems(uploaded)
        }
    }

}
