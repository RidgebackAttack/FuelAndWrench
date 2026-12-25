package de.spritbuch.app.garage

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.spritbuch.app.BuildConfig
import de.spritbuch.app.DeviceInfo
import de.spritbuch.app.DeviceStatus
import de.spritbuch.app.ExitReasons
import de.spritbuch.app.FixedInstall
import de.spritbuch.app.ObdPrefs
import de.spritbuch.app.PowerHelp
import de.spritbuch.app.Prefs
import de.spritbuch.app.R
import de.spritbuch.app.dateTime
import de.spritbuch.app.repo
import de.spritbuch.app.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Zustand dieses Geräts, geht mit jedem Abgleich an Garage. */
suspend fun deviceStatus(ctx: Context): DeviceStatus {
    val fixed = FixedInstall.vehicle(ctx).orEmpty()
    val exit = ExitReasons.last(ctx)
    return DeviceStatus(
        app = BuildConfig.VERSION_NAME, android = Build.VERSION.RELEASE, model = "${Build.MANUFACTURER} ${Build.MODEL}", fixedVehicle = fixed,
        odometerAt = ctx.repo.db.vehicles().getAllRaw().maxOfOrNull { ObdPrefs.lastAt(ctx, it.id) } ?: 0, tripAt = Prefs(ctx).lastTripAt,
        exitAt = exit?.at ?: 0, exit = exit?.text.orEmpty(), exitFailed = exit?.failed == true, batteryLimited = fixed.isNotEmpty() && !PowerHelp.exempt(ctx),
    )
}

/** Woher die Geräteliste kommt (für das Handbuch durch Beispiele ersetzbar). */
@Volatile internal var deviceSource: (Prefs) -> List<DeviceInfo> = { GarageClient.of(it).devices() }

/** Geräte des Kontos mit dem, was sie zuletzt gemeldet haben; leer, solange Garage nicht erreichbar oder zu alt ist. */
@Composable
fun DevicesCard() {
    val ctx = LocalContext.current
    val devices by produceState(emptyList<DeviceInfo>()) {
        value = withContext(Dispatchers.IO) { runCatching { deviceSource(Prefs(ctx)) }.getOrDefault(emptyList()) }
    }
    val names by produceState(emptyMap<String, String>()) { value = ctx.repo.db.vehicles().getAllRaw().associate { it.id to it.name } }
    if (devices.isNotEmpty()) DevicesCard(devices, names)
}

@Composable
fun DevicesCard(devices: List<DeviceInfo>, vehicles: Map<String, String>) {
    val colors = MaterialTheme.colorScheme
    // Dieselben Gelbtöne wie in der Weboberfläche; Rot bleibt den Fehlern
    val warning = Color(if (colors.surface.luminance() < 0.5f) 0xFFF2B544 else 0xFF8A5800)
    @Composable fun line(text: String, color: Color = colors.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(str(R.string.garage_devices), style = MaterialTheme.typography.titleMedium)
            for (d in devices) Column {
                Text(if (d.self) str(R.string.garage_device_self, d.name) else d.name, style = MaterialTheme.typography.bodyLarge)
                line(if (d.lastSeen > 0) str(R.string.garage_device_seen, d.lastSeen.dateTime()) else str(R.string.garage_device_never))
                val s = d.status ?: return@Column
                line(listOfNotNull("App ${s.app}", "Android ${s.android}", vehicles[s.fixedVehicle]?.let { str(R.string.garage_device_fixed, it) }).joinToString(" · "))
                if (s.odometerAt > 0) line(str(R.string.garage_device_odometer, s.odometerAt.dateTime()))
                if (s.tripAt > 0) line(str(R.string.garage_device_trip, s.tripAt.dateTime()))
                if (s.batteryLimited) line(str(R.string.garage_device_battery), warning)
                if (s.exitAt > 0) line(str(R.string.garage_device_exit, s.exitAt.dateTime(), s.exit), if (s.exitFailed) colors.error else warning)
            }
        }
    }
}
