package de.spritbuch.app

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import kotlin.math.abs

/**
 * Geprüfte Uhr für Fahrten und Zeitstempel. Ein Headunit stellt seine Uhr nach dem Hochfahren manchmal erst spät richtig;
 * im Abgleich gewinnt aber der neuere Zeitstempel. GPS und Server kennen die Zeit: Geht die Geräteuhr falsch, zählt deren
 * Angabe, fortgeschrieben mit der Zeit seit dem Hochfahren.
 */
object TrueTime {
    /** Richtige Zeit minus Zeit seit dem Hochfahren; null = noch nicht bestätigt. */
    @Volatile private var offset: Long? = null
    @Volatile internal var system: () -> Long = System::currentTimeMillis

    fun now(): Long {
        val device = system()
        val right = SystemClock.elapsedRealtime() + (offset ?: return device)
        return if (abs(right - device) > TOLERANCE_MS) right else device
    }

    /** Uhrzeit eines Augenblicks, der als Zeit seit dem Hochfahren gemerkt ist. */
    fun at(elapsed: Long): Long = now() - (SystemClock.elapsedRealtime() - elapsed)

    /** Zeit aus einer Antwort des Servers. */
    fun server(time: Long) = confirm(time, "Server")

    /** Zeit aus einer frischen Ortung. */
    fun gps(l: Location) {
        val age = TripStart.ageMs(l)
        if (l.provider == LocationManager.GPS_PROVIDER && age in 0..TripStart.FRESH_MS) confirm(l.time + age, "GPS")
    }

    private fun confirm(time: Long, source: String) {
        // Ältere GPS-Empfänger zählen die Wochen falsch und liegen um Jahre daneben
        if (time < EARLIEST || (system() >= EARLIEST && abs(time - system()) > IMPLAUSIBLE_MS)) return
        val before = now()
        offset = time - SystemClock.elapsedRealtime()
        if (abs(before - time) > TOLERANCE_MS) DebugLog.info("Uhr: Gerät geht ${(system() - time) / 1000} s falsch – es gilt die Zeit vom $source")
    }

    internal fun reset() { offset = null; system = System::currentTimeMillis }

    /** Kleine Abweichungen sind üblich und schaden nicht. */
    private const val TOLERANCE_MS = 120_000L
    /** Vor diesem Tag (1.12.2026) gab es diese Prüfung nicht – eine frühere Zeit ist sicher falsch. */
    private const val EARLIEST = 1_796_083_200_000L
    private const val IMPLAUSIBLE_MS = 1000L * 24 * 3_600_000
}
