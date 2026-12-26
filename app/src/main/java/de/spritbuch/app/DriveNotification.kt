package de.spritbuch.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/** Mitteilung der Fahrterkennung: Fahrzeug und Kilometerstand oder warum der Adapter nicht erreichbar ist. */
class DriveNotification(private val ctx: Context) {
    private val manager = ctx.getSystemService(NotificationManager::class.java)
    /** Name des Fahrzeugs. */
    var name = ""
    /** Bluetooth-Problem, das die Mitteilung anzeigt (null = alles in Ordnung). */
    @Volatile private var problem: String? = null

    fun createChannel() = manager.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.obd_channel), NotificationManager.IMPORTANCE_LOW))

    /** [km]: Kilometerstand mit Einheit. */
    fun show(vehicleId: String, km: String? = null) { runCatching { manager.notify(ID, build(vehicleId, km)) } }

    /** Bluetooth prüfen; ändert sich der Zustand, ins Protokoll und in die Mitteilung. true = Adapter erreichbar. */
    fun bluetoothOk(vehicleId: String): Boolean {
        val p = bluetoothProblem(vehicleId)
        if (p != problem) {
            DebugLog.info(if (p != null) "OBD: $p" else "OBD: Bluetooth wieder bereit – verbinde neu")
            problem = p
            show(vehicleId)
        }
        return p == null
    }

    /** Warum der Adapter gerade nicht erreichbar ist – oder null. */
    @SuppressLint("MissingPermission")
    private fun bluetoothProblem(vehicleId: String): String? {
        val bt = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return ctx.getString(R.string.obd_bt_none)
        if (!bt.isEnabled) return ctx.getString(R.string.obd_bt_off)
        val dev = ObdReader.device(ctx, vehicleId) ?: return ctx.getString(R.string.obd_bt_unassigned)
        if (runCatching { dev.bondState }.getOrNull() != BluetoothDevice.BOND_BONDED) return ctx.getString(R.string.obd_bt_unpaired)
        return null
    }

    fun build(vehicleId: String, km: String? = null, name: String = this.name): Notification {
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { PendingIntent.getActivity(ctx, 7, it, PendingIntent.FLAG_IMMUTABLE) }
        val text = when {
            problem != null -> ctx.getString(R.string.obd_notif_problem, problem)
            km != null -> listOf(name, km).filter { it.isNotBlank() }.joinToString(" · ")
            name.isEmpty() -> ctx.getString(R.string.obd_notif_plain)
            else -> ctx.getString(R.string.obd_notif_text, name)
        }
        val builder = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Fuel & Wrench").setContentText(text)
            .setOngoing(true).setSilent(true).setContentIntent(open)
        if (LiveTile.possible(ctx, vehicleId) && LiveTile.allowed(ctx)) {
            val toggle = Intent(ctx, ObdDriveService::class.java).setAction(ObdDriveService.ACTION_LIVE)
            builder.addAction(0, ctx.getString(R.string.live_title), PendingIntent.getService(ctx, 8, toggle, PendingIntent.FLAG_IMMUTABLE))
        }
        return builder.build()
    }

    companion object {
        const val ID = 4812
        private const val CHANNEL = "obd"
    }
}
