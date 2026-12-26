package de.spritbuch.app

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat

/** Erkennt Fahrtbeginn und -ende an der Bluetooth-Verbindung zur Freisprecheinrichtung bzw. zum Helm-Headset. */
class ObdTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val ids = ObdPrefs.vehiclesForTrigger(ctx, dev.address)
        if (ids.isEmpty()) return
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            // Profil-Meldungen (Freisprechen, Audio): nur „verbunden“/„getrennt“, keine Zwischenstände
            else -> when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                BluetoothProfile.STATE_CONNECTED -> true
                BluetoothProfile.STATE_DISCONNECTED -> false
                else -> return
            }
        }
        val via = intent.action?.substringAfterLast('.') ?: ""
        DebugLog.info("OBD: Auslöser ${if (connected) "verbunden" else "getrennt"} ($via)")
        // Mehrere Meldungen je Verbinden schaden nicht: ein laufender Dienst ignoriert den zweiten Start.
        // Beendet wird nur, wenn die ganze Verbindung weg ist – Audio allein trennt sich auch während der Fahrt.
        when {
            connected -> ObdDriveService.start(ctx, ids.first())
            intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED -> ObdDriveService.stop(ctx)
        }
    }
}
