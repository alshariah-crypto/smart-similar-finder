package com.similarfinder.app.scan

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.similarfinder.app.MainActivity
import com.similarfinder.app.MainViewModel
import com.similarfinder.app.R
import com.similarfinder.app.data.ScanHistoryStore
import com.similarfinder.app.data.ScanMode
import com.similarfinder.app.data.ScanSettings
import java.util.concurrent.TimeUnit

/**
 * الحارس الذكي الأسبوعي (WorkManager): يفحص الهاتف في الخلفية أثناء الشحن فقط (بلا استنزاف بطارية)
 * ويُرسل إشعاراً لطيفاً عند تراكم ملفات مكررة أو متشابهة قابلة للتوفير (>= 10MB).
 * لا يحذف أي ملف تلقائياً أبداً.
 */
class StorageGuardWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val hasPerms = MainViewModel.requiredPermissions().all {
            ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!hasPerms) return Result.success()

        return try {
            val prefs = ctx.getSharedPreferences("prefs", 0)
            val settings = ScanSettings(
                visualSensitivity = prefs.getInt("sens", 35),
                useAi = false, // فحص خفيف موفّر للطاقة (SHA-256 + بصمات إدراكية)
                minFileSizeKb = prefs.getInt("minkb", 10),
                includeHidden = prefs.getBoolean("hidden", false),
                includedFolders = prefs.getStringSet("inc_folders", emptySet())?.toSet() ?: emptySet(),
                excludedFolders = prefs.getStringSet("exc_folders", emptySet())?.toSet() ?: emptySet()
            )
            val engine = ScanEngine(ctx)
            val res = engine.scan(ScanMode.ALL, settings) { }
            val reclaimable = res.groups.sumOf { it.reclaimable }
            if (res.groups.isNotEmpty() && reclaimable >= 10L * 1024L * 1024L) {
                ScanHistoryStore.save(ctx, ScanMode.ALL, res)
                notifyGuard(ctx, res.groups.size, reclaimable)
            }
            Result.success()
        } catch (_: Throwable) {
            Result.success()
        }
    }

    private fun notifyGuard(ctx: Context, groupCount: Int, reclaimable: Long) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val chId = "scan_done"
        nm.createNotificationChannel(
            NotificationChannel(chId, ctx.getString(R.string.notif_channel_done), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val pi = PendingIntent.getActivity(
            ctx,
            20,
            Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, chId)
            .setSmallIcon(R.drawable.ic_stat_scan)
            .setContentTitle(ctx.getString(R.string.guard_notif_title))
            .setContentText(ctx.getString(R.string.guard_notif_body, groupCount, Formatter.formatShortFileSize(ctx, reclaimable)))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try { nm.notify(1005, n) } catch (_: Throwable) { }
    }

    companion object {
        private const val WORK_NAME = "smart_storage_guard"

        fun syncSchedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .setRequiresBatteryNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<StorageGuardWorker>(7, TimeUnit.DAYS)
                .setConstraints(constraints)
                .setInitialDelay(7, TimeUnit.DAYS)
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
