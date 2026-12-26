package de.spritbuch.app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit

/**
 * Totmannschaltung im Festeinbau: Solange die App lebt, schiebt sie einen Wecker vor sich her ([push], alle [PUSH_MS]).
 * Beendet das Gerät sie – etwa beim Einschlafen –, schiebt ihn niemand mehr weiter; er löst aus und startet sie neu.
 * Er weckt das Gerät nicht auf: Im Standby fällig geworden, kommt er mit dem Aufwachen.
 */
class FixedWatch(private val ctx: Context) {
    private val alarms = ctx.getSystemService(AlarmManager::class.java)
    private val prefs = ctx.getSharedPreferences("fixedwatch", Context.MODE_PRIVATE)
    private val target = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, FixedWatchReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    /** Auf die Sekunde nur, wenn die Akku-Optimierung für die App aus ist; sonst kommt der Wecker etwas später. */
    private val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    private var restarts: List<Long>
        get() = prefs.getString("restarts", "").orEmpty().split(' ').mapNotNull { it.toLongOrNull() }
        set(v) = prefs.edit { putString("restarts", v.joinToString(" ")) }

    @SuppressLint("MissingPermission")   // [exact] sieht vorher nach, ob Android einen genauen Wecker erlaubt
    fun push() {
        val now = SystemClock.elapsedRealtime()
        val at = now + waitMs(restarts, now)
        runCatching {
            if (exact) alarms.setExact(AlarmManager.ELAPSED_REALTIME, at, target) else alarms.set(AlarmManager.ELAPSED_REALTIME, at, target)
        }.onFailure { DebugLog.error("Festeinbau: Wecker nicht gestellt", it) }
    }

    fun cancel() = alarms.cancel(target)

    /** Neustart durch den Wecker merken. */
    fun restarted() { restarts = (restarts + SystemClock.elapsedRealtime()).takeLast(MAX_RESTARTS) }

    companion object {
        const val PUSH_MS = 3_000L
        private const val LATE_MS = 10_000L
        private const val MAX_RESTARTS = 5
        private const val WINDOW_MS = 10 * 60_000L
        private const val CALM_MS = 5 * 60_000L

        /** Wird die App immer wieder beendet, nicht pausenlos dagegen anstarten: nach fünf Neustarts in zehn Minuten langsamer. */
        fun waitMs(restarts: List<Long>, now: Long): Long =
            if (restarts.count { now - it in 0 until WINDOW_MS } >= MAX_RESTARTS) CALM_MS else LATE_MS
    }
}

/** Der Wecker hat ausgelöst: Läuft die App noch (Gerät war nur kurz überlastet oder im Standby), ist nichts zu tun. */
class FixedWatchReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (FixedInstallService.alive || FixedInstall.vehicle(ctx) == null) return
        DebugLog.info("Festeinbau: App war beendet – startet neu")
        FixedWatch(ctx).apply { restarted(); push() }
        FixedInstall.ensure(ctx)
    }
}
