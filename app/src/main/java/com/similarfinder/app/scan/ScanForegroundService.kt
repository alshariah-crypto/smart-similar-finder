package com.similarfinder.app.scan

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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.similarfinder.app.MainActivity
import com.similarfinder.app.R
import com.similarfinder.app.data.ScanMode
import com.similarfinder.app.data.ScanProgress
import com.similarfinder.app.data.ScanSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

sealed class BackgroundScanState {
    data object Idle : BackgroundScanState()
    data class Running(val scanId: Long, val mode: ScanMode, val progress: ScanProgress) : BackgroundScanState()
    data class Finished(val scanId: Long, val mode: ScanMode, val result: ScanResult) : BackgroundScanState()
    data class Failed(val scanId: Long, val error: String) : BackgroundScanState()
}

/**
 * منسّق الفحص على مستوى التطبيق (يعيش خارج Activity/ViewModel) بحيث يكتمل الفحص في الخلفية
 * وتبقى النتائج محفوظة عند العودة للتطبيق.
 */
object ScanController {
    private val idGen = AtomicLong(0L)
    private val _state = MutableStateFlow<BackgroundScanState>(BackgroundScanState.Idle)
    val state: StateFlow<BackgroundScanState> = _state.asStateFlow()

    @Volatile internal var pendingScanId: Long = 0L
    @Volatile internal var pendingMode: ScanMode = ScanMode.ALL
    @Volatile internal var pendingSettings: ScanSettings = ScanSettings()
    @Volatile internal var pendingSharedUri: android.net.Uri? = null
    @Volatile internal var pendingSharedMime: String? = null

    fun start(context: Context, mode: ScanMode, settings: ScanSettings) {
        val id = idGen.incrementAndGet()
        pendingScanId = id
        pendingMode = mode
        pendingSettings = settings
        pendingSharedUri = null
        pendingSharedMime = null
        _state.value = BackgroundScanState.Running(
            id,
            mode,
            ScanProgress(context.getString(R.string.stage_listing))
        )
        val intent = Intent(context, ScanForegroundService::class.java)
            .setAction(ScanForegroundService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
    }

    fun startFindSimilar(context: Context, uri: android.net.Uri, mime: String?, settings: ScanSettings) {
        val id = idGen.incrementAndGet()
        pendingScanId = id
        pendingMode = ScanMode.ALL
        pendingSettings = settings
        pendingSharedUri = uri
        pendingSharedMime = mime
        _state.value = BackgroundScanState.Running(
            id,
            ScanMode.ALL,
            ScanProgress(context.getString(R.string.stage_shared_search))
        )
        val intent = Intent(context, ScanForegroundService::class.java)
            .setAction(ScanForegroundService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
    }

    fun cancel(context: Context) {
        val intent = Intent(context, ScanForegroundService::class.java)
            .setAction(ScanForegroundService.ACTION_CANCEL)
        try {
            context.startService(intent)
        } catch (_: Throwable) {
            _state.value = BackgroundScanState.Idle
        }
    }

    fun resetToIdle() {
        if (_state.value !is BackgroundScanState.Running) {
            _state.value = BackgroundScanState.Idle
        }
    }

    internal fun update(newState: BackgroundScanState) {
        _state.value = newState
    }
}

/**
 * خدمة أمامية (Foreground Service) تضمن استمرار الفحص عند الخروج من التطبيق أو إطفاء الشاشة،
 * مع إشعار حيّ بالتقدّم وإشعار عند الاكتمال.
 */
class ScanForegroundService : Service() {

    companion object {
        const val ACTION_START = "com.similarfinder.app.action.START_SCAN"
        const val ACTION_CANCEL = "com.similarfinder.app.action.CANCEL_SCAN"
        private const val CH_PROGRESS = "scan_progress"
        private const val CH_DONE = "scan_done"
        private const val NOTIF_PROGRESS_ID = 1001
        private const val NOTIF_DONE_ID = 1002
        private const val WAKE_TIMEOUT_MS = 2L * 60L * 60L * 1000L // ساعتان كحد أقصى
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scanJob: Job? = null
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
                stopScanAndSelf(resetIdle = true)
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val scanId = ScanController.pendingScanId
                val mode = ScanController.pendingMode
                val settings = ScanController.pendingSettings
                val sharedUri = ScanController.pendingSharedUri
                val sharedMime = ScanController.pendingSharedMime
                val initial = ScanProgress(getString(if (sharedUri != null) R.string.stage_shared_search else R.string.stage_listing))
                startAsForeground(buildProgressNotification(initial))
                beginScan(scanId, mode, settings, sharedUri, sharedMime)
                return START_NOT_STICKY
            }
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopScanAndSelf(resetIdle = false)
    }

    private fun startAsForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_PROGRESS_ID, notification, type)
    }

    private fun beginScan(
        scanId: Long,
        mode: ScanMode,
        settings: ScanSettings,
        sharedUri: android.net.Uri?,
        sharedMime: String?
    ) {
        scanJob?.cancel()
        acquireWakeLock()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.cancel(NOTIF_DONE_ID)

        scanJob = scope.launch {
            try {
                val engine = ScanEngine(applicationContext)
                val progressCb: (ScanProgress) -> Unit = { p ->
                    ScanController.update(BackgroundScanState.Running(scanId, mode, p))
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyMs >= 450L || (p.total > 0 && p.done >= p.total)) {
                        lastNotifyMs = now
                        notifySafe(NOTIF_PROGRESS_ID, buildProgressNotification(p))
                    }
                }
                val result = if (sharedUri != null) {
                    engine.findSimilarTo(sharedUri, sharedMime, settings, progressCb)
                } else {
                    engine.scan(mode, settings, progressCb)
                }
                if (sharedUri == null) {
                    com.similarfinder.app.data.ScanHistoryStore.save(applicationContext, mode, result)
                }
                ScanController.update(BackgroundScanState.Finished(scanId, mode, result))
                releaseWakeLock()
                ServiceCompat.stopForeground(this@ScanForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                notifySafe(NOTIF_DONE_ID, buildDoneNotification(result))
                stopSelf()
            } catch (_: CancellationException) {
                if (ScanController.pendingScanId == scanId) {
                    ScanController.update(BackgroundScanState.Idle)
                }
                releaseWakeLock()
                ServiceCompat.stopForeground(this@ScanForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            } catch (e: Throwable) {
                ScanController.update(BackgroundScanState.Failed(scanId, e.message ?: ""))
                releaseWakeLock()
                ServiceCompat.stopForeground(this@ScanForegroundService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun stopScanAndSelf(resetIdle: Boolean) {
        scanJob?.cancel()
        scanJob = null
        if (resetIdle) ScanController.update(BackgroundScanState.Idle)
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        releaseWakeLock()
        try {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SimilarFinder:ScanLock")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_TIMEOUT_MS)
            }
        } catch (_: Throwable) { }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Throwable) { }
        wakeLock = null
    }

    private fun canPostNotifications(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notifySafe(id: Int, n: Notification) {
        if (!canPostNotifications()) return
        try {
            getSystemService(NotificationManager::class.java)?.notify(id, n)
        } catch (_: Throwable) { }
    }

    private fun openAppIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun cancelIntent(): PendingIntent {
        val i = Intent(this, ScanForegroundService::class.java).setAction(ACTION_CANCEL)
        return PendingIntent.getService(this, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildProgressNotification(p: ScanProgress): Notification {
        val text = when {
            p.total > 0 -> "${p.stage} (${p.done} / ${p.total})"
            p.done > 0 -> "${p.stage} (${p.done})"
            else -> p.stage.ifBlank { getString(R.string.stage_listing) }
        }
        return NotificationCompat.Builder(this, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(getString(R.string.notif_scanning_title))
            .setContentText(text)
            .setSubText(p.currentName.takeIf { it.isNotBlank() })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(p.total.coerceAtLeast(0), p.done.coerceAtLeast(0), p.total <= 0)
            .setContentIntent(openAppIntent())
            .addAction(0, getString(R.string.cancel), cancelIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun buildDoneNotification(r: ScanResult): Notification {
        val reclaimable = r.groups.sumOf { it.reclaimable }
        val body = if (r.groups.isEmpty()) {
            getString(R.string.no_results)
        } else {
            getString(R.string.results_summary, r.groups.size, Formatter.formatShortFileSize(this, reclaimable))
        }
        return NotificationCompat.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(getString(R.string.notif_done_title))
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
    }

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val progress = NotificationChannel(
            CH_PROGRESS,
            getString(R.string.notif_channel_progress),
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        val done = NotificationChannel(
            CH_DONE,
            getString(R.string.notif_channel_done),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(progress)
        nm.createNotificationChannel(done)
    }

    override fun onDestroy() {
        scanJob?.cancel()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }
}
