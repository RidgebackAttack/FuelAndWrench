package de.spritbuch.app

import android.location.Location
import android.os.SystemClock

/**
 * Beginn einer Fahrt ohne brauchbares GPS (Parkhaus, Tiefgarage): Android liefert dann gern eine alte, gespeicherte
 * Position. Hier wird sie erkannt; der Start ist dann der Ort, an dem das Fahrzeug zuletzt abgestellt wurde.
 */
object TripStart {
    /** Älter darf eine Ortung nicht sein, um als aktuelle Position zu gelten. */
    const val FRESH_MS = 15_000L

    /** Wie alt die Ortung ist; 0, wenn das Gerät es nicht angibt. */
    fun ageMs(l: Location): Long =
        if (l.elapsedRealtimeNanos <= 0) 0 else (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    /** Kann das Fahrzeug [ms] nach dem Stand in [from] schon in [to] sein? 250 km/h und 1 km Spielraum für ungenaue Ortung. */
    fun reachable(from: GeoPt, to: GeoPt, ms: Long): Boolean = Route.meters(from, to) <= 1_000 + 70.0 * ms.coerceAtLeast(0) / 1_000

    /**
     * Strecke ab dem Abstellort [parked]: Unmögliche Punkte am Anfang entfallen, und die Linie beginnt dort, wo das
     * Fahrzeug stand – auch wenn das GPS erst unterwegs einsetzt. Passt gar kein Punkt, stimmt der Abstellort nicht.
     */
    fun track(points: List<GeoPt>, started: Long, parked: GeoPt): List<GeoPt> {
        val real = points.dropWhile { it.t > 0 && !reachable(parked, it, it.t - started) }
        val first = real.firstOrNull() ?: return points
        if (first.t <= 0 || Route.meters(parked, first) < 30) return real
        // Fehlt der Empfang lange, soll die Lücke nicht als Pause gelten
        return listOf(parked.copy(t = maxOf(minOf(started, first.t), first.t - Route.PAUSE_MS + 60_000))) + real
    }
}
