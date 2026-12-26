package de.spritbuch.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        // Festeinbau: Hat das Gerät die App im Stand beendet, läuft die Fahrterkennung damit wieder an
        FixedInstall.ensure(applicationContext)
        val res = SyncManager.sync(applicationContext)
        return if (res.ok) Result.success() else if (runAttemptCount < 3) Result.retry() else Result.failure()
    }
}

object SyncScheduler {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Regelmäßiger Abgleich im Hintergrund (Android-Minimum: alle 15 Minuten). */
    fun schedulePeriodic(ctx: Context) {
        if (!Prefs(ctx).configured) return
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).run { cancelUniqueWork("sync-periodic"); cancelUniqueWork("sync-now") }
    }

    /** Abgleich direkt nach einer Änderung bzw. beim Öffnen der App. */
    fun syncSoon(ctx: Context, delaySeconds: Long = 2) {
        if (!Prefs(ctx).configured) return
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("sync-now", ExistingWorkPolicy.REPLACE, req)
    }
}
