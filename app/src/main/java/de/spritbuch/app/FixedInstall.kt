package de.spritbuch.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Festeinbau (z. B. Headunit im Auto): Das Gerät ist nur an, wenn die Zündung an ist, und verbindet sich
 * mit nichts außer dem OBD2-Adapter. Statt einer Bluetooth-Verbindung als Auslöser gilt deshalb:
 * Gerät an bzw. aufgewacht = Fahrt beginnt, Gerät aus bzw. schläft ein = Fahrt endet (sofort gespeichert).
 * Fahrten ohne gefahrene Kilometer (Zündung an, nur Radio) verwirft das Fahrtenbuch ohnehin.
 */
object FixedInstall {
    fun vehicle(ctx: Context) = Prefs(ctx).fixedVehicle.takeIf { it.isNotEmpty() && ObdPrefs.adapter(ctx, it).isNotEmpty() }

    /** Bereitschaftsdienst starten bzw. beenden – nach Einstellung. */
    fun ensure(ctx: Context) {
        val i = Intent(ctx, FixedInstallService::class.java)
        if (vehicle(ctx) == null) { runCatching { ctx.stopService(i) }; return }
        runCatching { ContextCompat.startForegroundService(ctx, i) }
            .onFailure { DebugLog.info("Festeinbau: Dienst nicht gestartet: ${it.javaClass.simpleName}") }
    }
}

/** Hält im Festeinbau die Augen offen: Bildschirm an = Fahrt beginnt, Bildschirm aus/Herunterfahren = Fahrt endet. */
class FixedInstallService : Service() {
    private var receiver: BroadcastReceiver? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pulse: Job? = null
    /** Zeitpunkt der letzten Meldung „Gerät aus“ (ohne Schlafzeit gerechnet); 0 = Gerät an. */
    @Volatile private var offAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = FixedInstall.vehicle(this) ?: run { stopSelf(); return START_NOT_STICKY }
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.fixed_channel), NotificationManager.IMPORTANCE_MIN))
            val n = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Fuel & Wrench")
                .setContentText(getString(R.string.fixed_notif))
                .setOngoing(true).setSilent(true)
                .build()
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            ServiceCompat.startForeground(this, NOTIF_ID, n, type)
        } catch (e: Exception) {
            DebugLog.info("Festeinbau: Vordergrund-Dienst abgelehnt: ${e.javaClass.simpleName} ${e.message}")
            stopSelf(); return START_NOT_STICKY
        }
        if (receiver == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val v = FixedInstall.vehicle(c) ?: return
                    when (i.action) {
                        Intent.ACTION_SCREEN_ON -> { offAt = 0L; DebugLog.info("Festeinbau: Gerät an"); ObdDriveService.start(c, v) }
                        Intent.ACTION_SCREEN_OFF, Intent.ACTION_SHUTDOWN -> {
                            offAt = SystemClock.uptimeMillis()
                            DebugLog.info("Festeinbau: Gerät aus")
                            ObdDriveService.stop(c, now = true)
                        }
                    }
                }
            }
            val f = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SHUTDOWN)
            }
            // Systemmeldungen – kommen auch bei RECEIVER_NOT_EXPORTED an
            ContextCompat.registerReceiver(this, r, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiver = r
        }
        alive = true
        if (pulse == null) pulse = scope.launch { watchOver() }
        // Gerät gerade an (Start beim Hochfahren oder aus der App): Fahrt-Erkennung gleich starten
        if (getSystemService(PowerManager::class.java)?.isInteractive != false) ObdDriveService.start(this, id)
        return START_STICKY
    }

    private suspend fun watchOver() {
        val watch = FixedWatch(this)
        while (true) {
            watch.push()
            // Nur der Bildschirm war aus, oder die Meldung „Gerät an“ blieb nach dem Standby aus. Nicht im Akkubetrieb
            // (Telefon als Navi, Zündung aus): Die Suche nach dem Adapter hielte es wach und leerte den Akku.
            if (offAt > 0 && SystemClock.uptimeMillis() - offAt > STILL_ON_MS && getSystemService(BatteryManager::class.java).isCharging) {
                offAt = 0L
                DebugLog.info("Festeinbau: Gerät läuft weiter – Fahrterkennung wieder an")
                FixedInstall.vehicle(this)?.let { ObdDriveService.start(this, it) }
            }
            delay(FixedWatch.PUSH_MS)
        }
    }

    override fun onDestroy() {
        alive = false
        scope.cancel()
        // Ausgeschaltet; hat dagegen Android den Dienst beendet, holt der Wecker ihn zurück
        if (FixedInstall.vehicle(this) == null) FixedWatch(this).cancel()
        receiver?.let { runCatching { unregisterReceiver(it) } }
        receiver = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "fixed"
        private const val NOTIF_ID = 4813
        /** So lange nach „Gerät aus“ noch wach: Es war nur der Bildschirm. */
        private const val STILL_ON_MS = 30_000L

        /** Bereitschaftsdienst läuft in diesem Prozess. */
        @Volatile var alive = false
            private set
    }
}

/** Nach dem Hochfahren bzw. einem App-Update: im Festeinbau den Bereitschaftsdienst starten. */
class FixedBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (Prefs(ctx).fixedVehicle.isEmpty()) return
        DebugLog.info("Festeinbau: ${intent.action?.substringAfterLast('.')}")
        FixedInstall.ensure(ctx)
    }
}
