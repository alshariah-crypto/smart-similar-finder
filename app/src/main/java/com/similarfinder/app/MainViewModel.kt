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
import com.similarfinder.app.actions.FileActions
import com.similarfinder.app.actions.TransferController
import com.similarfinder.app.actions.TransferKind
import com.similarfinder.app.actions.TransferState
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
import com.similarfinder.app.update.AppUpdater
import com.similarfinder.app.update.UpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    val autoCheckUpdates: Boolean = true,
    val busy: String? = null,
    val busyFraction: Float = -1f,
    val transferRunning: Boolean = false,
    val message: String? = null,
    val permissionsOk: Boolean = false,
    val allFilesOk: Boolean = false,
    val notificationsOk: Boolean = true,
    val batteryUnrestricted: Boolean = true,
    val checkingUpdate: Boolean = false,
    val updateInfo: UpdateInfo? = null,
    val showUpdateDialog: Boolean = false,
    val updateDownloadFraction: Float = -1f,
    val downloadedUpdateApk: File? = null,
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
    private val _state = MutableStateFlow(
        UiState(
            settings = loadSettings(),
            useTrash = prefs.getBoolean("trash", true),
            perGroupFolders = prefs.getBoolean("pergroup", true),
            autoCheckUpdates = prefs.getBoolean("autoupdate", true)
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    var host: Host? = null
    private var appliedScanId: Long = -1L
    private var appliedTransferId: Long = -1L
    private var updateDownloadJob: Job? = null
    private var pendingInstallOnResume = false

    private var pendingFolderOp = FolderOp.MOVE
    private var pendingDriveDelete = false
    private var deleteQueue: List<FileItem> = emptyList()
    private var pendingIntentItems: List<FileItem> = emptyList()

    init {
        refreshPermissions()
        observeBackgroundScan()
        observeBackgroundTransfer()
        if (_state.value.autoCheckUpdates) {
            checkForUpdates(manual = false)
        }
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

    private fun observeBackgroundTransfer() {
        viewModelScope.launch {
            TransferController.state.collect { tr ->
                when (tr) {
                    is TransferState.Idle -> {
                        if (_state.value.transferRunning) {
                            _state.update { it.copy(busy = null, busyFraction = -1f, transferRunning = false) }
                        }
                    }
                    is TransferState.Running -> {
                        val frac = if (tr.total > 0) tr.done.toFloat() / tr.total else -1f
                        _state.update {
                            it.copy(
                                busy = tr.label,
                                busyFraction = frac,
                                transferRunning = true,
                                progress = it.progress.copy(currentName = tr.currentName)
                            )
                        }
                    }
                    is TransferState.Finished -> {
                        if (appliedTransferId != tr.id) {
                            appliedTransferId = tr.id
                            val msg = when (tr.kind) {
                                TransferKind.DRIVE_UPLOAD -> ctx.getString(R.string.msg_uploaded, tr.succeeded.size, tr.failedCount) +
                                    if (tr.error.isNotEmpty() && tr.failedCount > 0) "\n${tr.error}" else ""
                                TransferKind.MOVE -> if (tr.succeeded.isNotEmpty())
                                    ctx.getString(R.string.msg_copied_now_delete, tr.succeeded.size)
                                else ctx.getString(R.string.msg_copied, tr.succeeded.size, tr.failedCount)
                                TransferKind.COPY -> ctx.getString(R.string.msg_copied, tr.succeeded.size, tr.failedCount)
                            }
                            _state.update { it.copy(busy = null, busyFraction = -1f, transferRunning = false, message = msg) }
                            TransferController.resetToIdle()
                            if (tr.deleteAfter && tr.succeeded.isNotEmpty()) {
                                deleteItems(tr.succeeded)
                            }
                        }
                    }
                }
            }
        }
    }

    fun cancelTransfer() {
        TransferController.cancel(ctx)
        _state.update { it.copy(busy = null, busyFraction = -1f, transferRunning = false) }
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
        if (pairs.isEmpty()) return
        TransferController.startFolder(ctx, uri, pairs, st.perGroupFolders, move = pendingFolderOp == FolderOp.MOVE)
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
        if (pairs.isEmpty()) return
        TransferController.startDrive(ctx, token, pairs, pendingDriveDelete)
    }

    // ---------------------------------------------------------------- التحديث التلقائي
    fun setAutoCheckUpdates(v: Boolean) {
        prefs.edit().putBoolean("autoupdate", v).apply()
        _state.update { it.copy(autoCheckUpdates = v) }
    }

    fun showUpdateDialog(v: Boolean) = _state.update { it.copy(showUpdateDialog = v) }

    fun onUpdateIconClick() {
        if (_state.value.updateInfo != null) {
            _state.update { it.copy(showUpdateDialog = true) }
        } else {
            checkForUpdates(manual = true)
        }
    }

    fun checkForUpdates(manual: Boolean) {
        if (_state.value.checkingUpdate) return
        viewModelScope.launch {
            _state.update { it.copy(checkingUpdate = true) }
            try {
                val info = withContext(Dispatchers.IO) { AppUpdater.checkLatest(BuildConfig.VERSION_NAME) }
                if (info != null) {
                    _state.update {
                        it.copy(
                            checkingUpdate = false,
                            updateInfo = info,
                            showUpdateDialog = manual || it.showUpdateDialog
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            checkingUpdate = false,
                            updateInfo = null,
                            message = if (manual) ctx.getString(R.string.msg_up_to_date, BuildConfig.VERSION_NAME) else it.message
                        )
                    }
                }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        checkingUpdate = false,
                        message = if (manual) ctx.getString(R.string.msg_update_check_failed, e.message ?: "") else it.message
                    )
                }
            }
        }
    }

    fun startUpdateDownload() {
        val info = _state.value.updateInfo ?: return
        val existing = _state.value.downloadedUpdateApk
        if (existing != null && existing.exists()) {
            installDownloadedUpdate(existing)
            return
        }
        if (updateDownloadJob?.isActive == true) return
        updateDownloadJob = viewModelScope.launch {
            _state.update { it.copy(updateDownloadFraction = 0f) }
            try {
                val apk = withContext(Dispatchers.IO) {
                    AppUpdater.downloadApk(ctx, info) { done, total ->
                        val f = if (total > 0L) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                        _state.update { it.copy(updateDownloadFraction = f) }
                    }
                }
                _state.update { it.copy(updateDownloadFraction = -1f, downloadedUpdateApk = apk) }
                installDownloadedUpdate(apk)
            } catch (_: CancellationException) {
                _state.update { it.copy(updateDownloadFraction = -1f) }
            } catch (e: Throwable) {
                _state.update {
                    it.copy(
                        updateDownloadFraction = -1f,
                        message = ctx.getString(R.string.msg_update_download_failed, e.message ?: "")
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        _state.update { it.copy(updateDownloadFraction = -1f) }
    }

    private fun installDownloadedUpdate(apk: File) {
        val started = AppUpdater.installApk(ctx, apk)
        if (!started) {
            pendingInstallOnResume = true
            _state.update { it.copy(message = ctx.getString(R.string.msg_allow_install_unknown)) }
        } else {
            pendingInstallOnResume = false
        }
    }

    fun onAppResumed() {
        refreshPermissions()
        val apk = _state.value.downloadedUpdateApk
        if (pendingInstallOnResume && apk != null && apk.exists() && ctx.packageManager.canRequestPackageInstalls()) {
            installDownloadedUpdate(apk)
        }
    }
}
