package de.spritbuch.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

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
                        Intent.ACTION_SCREEN_ON -> { DebugLog.info("Festeinbau: Gerät an"); ObdDriveService.start(c, v) }
                        Intent.ACTION_SCREEN_OFF, Intent.ACTION_SHUTDOWN -> { DebugLog.info("Festeinbau: Gerät aus"); ObdDriveService.stop(c, now = true) }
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
        // Gerät gerade an (Start beim Hochfahren oder aus der App): Fahrt-Erkennung gleich starten
        if (getSystemService(PowerManager::class.java)?.isInteractive != false) ObdDriveService.start(this, id)
        return START_STICKY
    }

    override fun onDestroy() {
        receiver?.let { runCatching { unregisterReceiver(it) } }
        receiver = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "fixed"
        private const val NOTIF_ID = 4813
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
