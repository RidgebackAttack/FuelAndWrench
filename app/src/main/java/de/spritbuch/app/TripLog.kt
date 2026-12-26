package de.spritbuch.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import org.json.JSONObject

/** Fahrtenbuch aus der OBD-Fahrterkennung. */
object TripLog {
    fun on(ctx: Context) = Prefs(ctx).tripLog

    /** „Immer zulassen“; bis Android 9 gibt es dafür keine eigene Freigabe. */
    fun hasBackgroundLocation(ctx: Context) = LocationHelper.hasPermission(ctx) && (
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        )

    /** Orte nur mit Fahrtenbuch, eingeschalteter Option und Standort „Immer zulassen“ (Dienst startet im Hintergrund). */
    fun placesOn(ctx: Context) = on(ctx) && Prefs(ctx).tripPlaces && hasBackgroundLocation(ctx)

    /** Streckenverlauf: wie Orte, eigener Schalter. */
    fun routeOn(ctx: Context) = on(ctx) && Prefs(ctx).tripRoute && hasBackgroundLocation(ctx)

    /** Ort als Adresse (mit Geocoder) oder sonst als Koordinaten. */
    suspend fun place(ctx: Context, loc: Location): String {
        // Wie beim Tanken: OpenStreetMap, sonst Android-Geocoder – je nach Einstellung unter „Standort“
        val p = Prefs(ctx)
        val addr = (if (p.useOverpass) LocationHelper.osmAddress(loc.latitude, loc.longitude) else null)
            ?: (if (p.useGeocoder) LocationHelper.address(ctx, loc.latitude, loc.longitude) else null)
        return addr ?: String.format(Locale.ROOT, "%.5f, %.5f", loc.latitude, loc.longitude)
    }

    /** Fahrt aus zwei Ständen (km); null, wenn sich nichts bewegt hat. */
    fun build(v: Vehicle?, start: Long, end: Long, km: TripKm.Span, from: String, to: String, driver: String): Trip? {
        if (v == null || km.last <= km.first || end <= start) return null
        return Trip(
            vehicleId = v.id, startTime = start, endTime = end,
            startKm = km.first.toUnitOf(v), endKm = km.last.toUnitOf(v),
            startPlace = from, endPlace = to, driver = driver, estimated = km.estimated,
        ).takeIf { it.distance > 0 }
    }
}

/** Sicherung der laufenden Fahrt, je Fahrt eine Datei: bleibt liegen, bis die Fahrt im Fahrtenbuch steht. */
object TripStore {
    /** [key] benennt die Datei und bleibt, auch wenn sich der Beginn [started] mit der Uhr noch verschiebt. */
    data class Saved(
        val key: Long, val vehicleId: String, val started: Long, val first: TripKm.Reading?, val last: TripKm.Reading?,
        val track: List<GeoPt>, val startPlace: String, val engine: EngineLog = EngineLog(),
    )

    private const val PREFIX = "running_trip_"
    private const val SUFFIX = ".json"
    private fun file(ctx: Context, key: Long) = File(ctx.filesDir, "$PREFIX$key$SUFFIX")

    fun save(ctx: Context, s: Saved) {
        runCatching {
            val route = Route.pack(s.track)
            val o = JSONObject()
                .put("v", s.vehicleId).put("start", s.started).put("from", s.startPlace)
                .put("poly", route.line).put("times", route.times).put("speeds", route.speeds).put("engine", s.engine.encode())
            s.first?.let { o.put("a", it.km).put("aAt", it.at) }
            s.last?.let { o.put("b", it.km).put("at", it.at) }
            file(ctx, s.key).writeSafely(o.toString().toByteArray())
        }
    }

    /** Alle Sicherungen, älteste zuerst; unlesbare werden entfernt. */
    fun all(ctx: Context): List<Saved> = ctx.filesDir.listFiles().orEmpty()
        .filter { it.name.startsWith(PREFIX) && it.name.endsWith(SUFFIX) }
        .mapNotNull { f -> read(f) ?: null.also { f.delete() } }
        .sortedBy { it.started }

    private fun read(f: File): Saved? = runCatching {
        val o = JSONObject(f.readText())
        val start = o.getLong("start")
        // Bis 1.34 ohne den Zeitpunkt der ersten Lesung
        fun reading(km: String, at: String) = if (o.has(km)) TripKm.Reading(o.getInt(km), o.optLong(at, start)) else null
        val track = Route.unpack(o.optString("poly"), o.optString("times"), o.optString("speeds"))
        Saved(
            f.name.removePrefix(PREFIX).removeSuffix(SUFFIX).toLong(), o.getString("v"), start, reading("a", "aAt"), reading("b", "at"),
            track, o.optString("from"), EngineLog.decode(o.optString("engine")),
        )
    }.getOrNull()

    fun clear(ctx: Context, key: Long) { file(ctx, key).delete() }

    /** Schon im Fahrtenbuch (auch zusammengeführt oder gelöscht) oder gar keine Fahrt (ohne Beginn gesichert). */
    fun isKnown(s: Saved, trips: List<Trip>) =
        s.started <= 0 || trips.any { it.vehicleId == s.vehicleId && s.started >= it.startTime && s.started < it.endTime }
}
