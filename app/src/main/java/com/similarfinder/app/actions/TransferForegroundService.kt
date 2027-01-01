package com.similarfinder.app.actions

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.similarfinder.app.MainActivity
import com.similarfinder.app.R
import com.similarfinder.app.data.DuplicateGroup
import com.similarfinder.app.data.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

enum class TransferKind { COPY, MOVE, DRIVE_UPLOAD, APP_UPDATE }

sealed class TransferState {
    data object Idle : TransferState()
    data class Running(
        val id: Long,
        val label: String,
        val done: Int,
        val total: Int,
        val currentName: String
    ) : TransferState()
    data class Finished(
        val id: Long,
        val kind: TransferKind,
        val succeeded: List<FileItem>,
        val failedCount: Int,
        val error: String,
        val deleteAfter: Boolean,
        val downloadedApk: java.io.File? = null
    ) : TransferState()
}

internal sealed class TransferRequest(
    val id: Long,
    val kind: TransferKind,
    val pairs: List<Pair<DuplicateGroup, List<FileItem>>>,
    val deleteAfter: Boolean
) {
    class Folder(
        id: Long,
        kind: TransferKind,
        val treeUri: Uri,
        pairs: List<Pair<DuplicateGroup, List<FileItem>>>,
        val perGroup: Boolean,
        deleteAfter: Boolean
    ) : TransferRequest(id, kind, pairs, deleteAfter)

    class Drive(
        id: Long,
        val token: String,
        pairs: List<Pair<DuplicateGroup, List<FileItem>>>,
        deleteAfter: Boolean
    ) : TransferRequest(id, TransferKind.DRIVE_UPLOAD, pairs, deleteAfter)

    class AppUpdate(
        id: Long,
        val info: com.similarfinder.app.update.UpdateInfo
    ) : TransferRequest(id, TransferKind.APP_UPDATE, emptyList(), false)
}

object TransferController {
    private val idGen = AtomicLong(0L)
    private val _state = MutableStateFlow<TransferState>(TransferState.Idle)
    val state: StateFlow<TransferState> = _state.asStateFlow()

    @Volatile internal var pending: TransferRequest? = null

    fun startFolder(
        context: Context,
        treeUri: Uri,
        pairs: List<Pair<DuplicateGroup, List<FileItem>>>,
        perGroup: Boolean,
        move: Boolean
    ) {
        val id = idGen.incrementAndGet()
        val kind = if (move) TransferKind.MOVE else TransferKind.COPY
        pending = TransferRequest.Folder(id, kind, treeUri, pairs, perGroup, move)
        val total = pairs.sumOf { it.second.size }
        val label = context.getString(if (move) R.string.busy_moving else R.string.busy_copying)
        _state.value = TransferState.Running(id, label, 0, total, "")
        ContextCompat.startForegroundService(
            context,
            Intent(context, TransferForegroundService::class.java).setAction(TransferForegroundService.ACTION_START)
        )
    }

    fun startDrive(
        context: Context,
        token: String,
        pairs: List<Pair<DuplicateGroup, List<FileItem>>>,
        deleteAfter: Boolean
    ) {
        val id = idGen.incrementAndGet()
        pending = TransferRequest.Drive(id, token, pairs, deleteAfter)
        val total = pairs.sumOf { it.second.size }
        val label = context.getString(R.string.busy_uploading)
        _state.value = TransferState.Running(id, label, 0, total, "")
        ContextCompat.startForegroundService(
            context,
            Intent(context, TransferForegroundService::class.java).setAction(TransferForegroundService.ACTION_START)
        )
    }

    fun startAppUpdate(context: Context, info: com.similarfinder.app.update.UpdateInfo) {
        val id = idGen.incrementAndGet()
        pending = TransferRequest.AppUpdate(id, info)
        val label = context.getString(R.string.update_downloading_title, info.version)
        _state.value = TransferState.Running(id, label, 0, 100, info.version)
        ContextCompat.startForegroundService(
            context,
            Intent(context, TransferForegroundService::class.java).setAction(TransferForegroundService.ACTION_START)
        )
    }

    fun cancel(context: Context) {
        try {
            context.startService(
                Intent(context, TransferForegroundService::class.java).setAction(TransferForegroundService.ACTION_CANCEL)
            )
        } catch (_: Throwable) {
            _state.value = TransferState.Idle
        }
    }

    fun resetToIdle() {
        if (_state.value !is TransferState.Running) _state.value = TransferState.Idle
    }

    internal fun update(s: TransferState) { _state.value = s }
}

/**
 * خدمة أمامية لإكمال النسخ والنقل والرفع إلى Google Drive في الخلفية بأمان.
 */
class TransferForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.similarfinder.app.action.START_TRANSFER"
        const val ACTION_CANCEL = "com.similarfinder.app.action.CANCEL_TRANSFER"
        private const val CH_PROGRESS = "scan_progress"
        private const val CH_DONE = "scan_done"
        private const val NOTIF_PROGRESS_ID = 1003
        private const val NOTIF_DONE_ID = 1004
        private const val WAKE_TIMEOUT_MS = 2L * 60L * 60L * 1000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                job?.cancel()
                TransferController.update(TransferState.Idle)
                releaseWakeLock()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val req = TransferController.pending ?: run { stopSelf(); return START_NOT_STICKY }
                val label = labelFor(req)
                val total = if (req is TransferRequest.AppUpdate) 100 else req.pairs.sumOf { it.second.size }
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
                ServiceCompat.startForeground(this, NOTIF_PROGRESS_ID, buildProgress(label, 0, total, ""), type)
                runTransfer(req, label, total)
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun labelFor(req: TransferRequest): String = when (req) {
        is TransferRequest.AppUpdate -> getString(R.string.update_downloading_title, req.info.version)
        else -> getString(
            when (req.kind) {
                TransferKind.COPY -> R.string.busy_copying
                TransferKind.MOVE -> R.string.busy_moving
                TransferKind.DRIVE_UPLOAD -> R.string.busy_uploading
                TransferKind.APP_UPDATE -> R.string.update_check
            }
        )
    }

    private fun runTransfer(req: TransferRequest, label: String, total: Int) {
        job?.cancel()
        acquireWakeLock()
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_DONE_ID)

        job = scope.launch {
            try {
                val succeeded = ArrayList<FileItem>()
                var failed = 0
                var lastError = ""
                var downloadedApk: java.io.File? = null
                when (req) {
                    is TransferRequest.Folder -> {
                        val r = FileActions.copyToFolder(applicationContext, req.treeUri, req.pairs, req.perGroup) { d, t, name ->
                            ensureActive()
                            TransferController.update(TransferState.Running(req.id, label, d, t, name))
                            maybeNotifyProgress(label, d, t, name)
                        }
                        succeeded.addAll(r.copied)
                        failed = r.failed.size
                    }
                    is TransferRequest.Drive -> {
                        try {
                            val up = DriveUploader(applicationContext, req.token)
                            val root = up.ensureFolder(getString(R.string.drive_root_folder))
                            var done = 0
                            for ((g, items) in req.pairs) {
                                ensureActive()
                                val sub = up.ensureFolder("%s %03d".format(getString(R.string.drive_group_prefix), g.id + 1), root)
                                for (item in items) {
                                    ensureActive()
                                    TransferController.update(TransferState.Running(req.id, label, done, total, item.name))
                                    maybeNotifyProgress(label, done, total, item.name)
                                    try {
                                        up.upload(item, sub)
                                        succeeded.add(item)
                                    } catch (e: Throwable) {
                                        failed++
                                        lastError = e.message ?: ""
                                    }
                                    done++
                                }
                            }
                        } catch (e: Throwable) {
                            failed = total - succeeded.size
                            lastError = e.message ?: ""
                        }
                    }
                    is TransferRequest.AppUpdate -> {
                        try {
                            downloadedApk = com.similarfinder.app.update.AppUpdater.downloadApk(
                                applicationContext,
                                req.info
                            ) { doneBytes, totalBytes ->
                                val pct = if (totalBytes > 0L) ((doneBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                TransferController.update(TransferState.Running(req.id, label, pct, 100, "${pct}%"))
                                maybeNotifyProgress(label, pct, 100, "${pct}%")
                            }
                        } catch (e: Throwable) {
                            if (e is CancellationException) throw e
                            failed = 1
                            lastError = e.message ?: ""
                        }
                    }
                }
                TransferController.update(
                    TransferState.Finished(req.id, req.kind, succeeded, failed, lastError, req.deleteAfter, downloadedApk)
                )
                releaseWakeLock()
                ServiceCompat.stopForeground(this@TransferForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                notifySafe(NOTIF_DONE_ID, buildDone(req, succeeded.size, failed))
                stopSelf()
            } catch (_: CancellationException) {
                TransferController.update(TransferState.Idle)
                releaseWakeLock()
                ServiceCompat.stopForeground(this@TransferForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun maybeNotifyProgress(label: String, done: Int, total: Int, name: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyMs >= 450L || (total > 0 && done >= total)) {
            lastNotifyMs = now
            notifySafe(NOTIF_PROGRESS_ID, buildProgress(label, done, total, name))
        }
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SimilarFinder:TransferLock")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_TIMEOUT_MS)
            }
        } catch (_: Throwable) { }
    }

    private fun releaseWakeLock() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) { }
        wakeLock = null
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notifySafe(id: Int, n: Notification) {
        if (!canNotify()) return
        try { getSystemService(NotificationManager::class.java)?.notify(id, n) } catch (_: Throwable) { }
    }

    private fun openAppIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 10, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun cancelIntent(): PendingIntent {
        val i = Intent(this, TransferForegroundService::class.java).setAction(ACTION_CANCEL)
        return PendingIntent.getService(this, 11, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildProgress(label: String, done: Int, total: Int, name: String): Notification =
        NotificationCompat.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(label)
            .setContentText(if (total > 0) "$done / $total" else name)
            .setSubText(name.takeIf { it.isNotBlank() })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(total.coerceAtLeast(0), done.coerceAtLeast(0), total <= 0)
            .setContentIntent(openAppIntent())
            .addAction(0, getString(R.string.cancel), cancelIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    private fun buildDone(req: TransferRequest, ok: Int, failed: Int): Notification {
        val title = if (req is TransferRequest.AppUpdate && failed == 0) {
            getString(R.string.notif_update_ready_title)
        } else {
            getString(R.string.notif_transfer_done)
        }
        val body = when (req) {
            is TransferRequest.AppUpdate -> if (failed == 0) getString(R.string.notif_update_ready_body, req.info.version)
            else getString(R.string.msg_update_download_failed, "")
            is TransferRequest.Drive -> getString(R.string.msg_uploaded, ok, failed)
            else -> getString(R.string.msg_copied, ok, failed)
        }
        return NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
    }

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, getString(R.string.notif_channel_progress), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, getString(R.string.notif_channel_done), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }
}
