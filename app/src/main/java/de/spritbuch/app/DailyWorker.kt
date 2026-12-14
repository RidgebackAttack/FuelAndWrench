package de.spritbuch.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Neueste Version auf GitHub; [size] = Größe der passenden APK in Bytes (0 = unbekannt). */
data class UpdateInfo(val version: String, val pageUrl: String, val apkUrl: String?, val size: Long = 0)

/** Tägliche Aufgaben: Erinnerungen nach Datum prüfen, nach Updates schauen. */
class DailyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { ReminderChecker.checkAll(applicationContext) }
        runCatching { UpdateChecker.check(applicationContext) }
        runCatching { FuelWidget.refresh(applicationContext) } // Monatswechsel, Fälligkeiten nach Datum
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<DailyWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
