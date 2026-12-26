package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper

/**
 * Merkt im Festeinbau am GPS, dass das Fahrzeug fährt, solange der Adapter schweigt – sonst fehlte die ganze Fahrt.
 * Läuft nur dann und nur mit Strom vom Fahrzeug, damit ein Telefon als Festeinbau nicht seinen Akku leert.
 */
class MotionWatch(private val ctx: Context) : LocationListener {
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val points = ArrayList<GeoPt>()
    private var on = false

    /** Ortung ein- oder ausschalten; ausgeschaltet beginnt die Beobachtung von vorn. */
    @SuppressLint("MissingPermission")
    fun set(want: Boolean) {
        if (want == on) return
        on = want
        if (want) runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, this, Looper.getMainLooper()) }
            .onSuccess { DebugLog.info("Festeinbau: Adapter antwortet nicht – das GPS achtet auf den Fahrtbeginn") }
        else { runCatching { lm.removeUpdates(this) }; take() }
    }

    val driving: Boolean get() = synchronized(points) { drives(points) }

    /** Bisherige Punkte ab dem Losfahren abholen. */
    fun take(): List<GeoPt> = synchronized(points) { points.dropWhile { (it.kmh ?: 0) < DRIVING_KMH }.also { points.clear() } }

    override fun onLocationChanged(l: Location) {
        if (!l.hasSpeed() || (l.hasAccuracy() && l.accuracy > 30f) || TripStart.ageMs(l) > TripStart.FRESH_MS) return
        TrueTime.gps(l)
        synchronized(points) {
            // Stand das Fahrzeug, zählt nur, was danach kommt
            if ((l.speed * 3.6f) < DRIVING_KMH) points.clear()
            points += l.toPoint()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    companion object {
        private const val INTERVAL_MS = 2_000L
        private const val DRIVING_KMH = 12

        /** Fährt: drei Ortungen hintereinander mit Fahrtempo, die sich auch wirklich voneinander entfernen. */
        fun drives(points: List<GeoPt>): Boolean {
            val last = points.takeLast(3)
            return last.size == 3 && last.all { (it.kmh ?: 0) >= DRIVING_KMH } && Route.meters(last.first(), last.last()) >= 10
        }
    }
}
