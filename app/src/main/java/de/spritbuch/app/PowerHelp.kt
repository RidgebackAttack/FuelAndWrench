package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.net.toUri

/** Akku-Optimierung: Im Festeinbau soll Android die App nicht im Standby beenden. */
object PowerHelp {
    /** Hängt das Gerät am Strom (Ladekabel oder Bordnetz ohne eigenen Akku)? */
    fun powered(ctx: Context): Boolean = runCatching {
        val battery = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ctx.getSystemService(BatteryManager::class.java).isCharging ||
            (battery != null && (battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 || !battery.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)))
    }.getOrDefault(false)

    fun exempt(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) ?: true

    /** Öffnet die Android-Abfrage „Akku-Optimierung ignorieren?“ für diese App. */
    @SuppressLint("BatteryLife")
    fun requestIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${ctx.packageName}".toUri())
}
