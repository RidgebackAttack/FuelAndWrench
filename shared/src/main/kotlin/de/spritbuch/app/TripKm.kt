package de.spritbuch.app

import kotlin.math.roundToInt

/** Kilometer im Fahrtenbuch, die der Adapter nicht geliefert hat: aus der GPS-Strecke schätzen, später berichtigen, Lücken finden. */
object TripKm {
    /** Stand am Beginn und am Ende (km); [estimated]: teilweise aus der GPS-Strecke geschätzt. */
    data class Span(val first: Int, val last: Int, val estimated: Boolean)

    /** Kilometerstand und wann er gelesen wurde. */
    data class Reading(val km: Int, val at: Long)

    /**
     * Stände einer Fahrt aus erster und letzter Lesung. Was davor oder danach ohne Lesung gefahren wurde, ergänzt die
     * GPS-Strecke [track]; [known] ist der letzte Stand vor der Fahrt (0 = unbekannt). null = nicht bewegt oder nichts bekannt.
     */
    fun span(first: Reading?, last: Reading?, track: List<GeoPt>, known: Int): Span? {
        if (first == null || last == null) {
            val way = km(track)
            return if (way < 1 || known <= 0) null else Span(known, known + way.roundToInt(), true)
        }
        val before = unread(track.filter { it.t <= first.at })
        val after = unread(track.filter { it.t >= last.at })
        // Schließt der letzte bekannte Stand an, ist er genauer als die Schätzung
        val joins = before > 0 && known in 1..first.km && first.km - known <= before * TOLERANCE + 2
        val from = if (joins) known else start(first, track)
        return Span(from, last.km + after.roundToInt(), after > 0 || (before > 0 && !joins)).takeIf { it.last > it.first }
    }

    /** Stand bei Fahrtbeginn, wenn der Adapter erst unterwegs antwortet. */
    fun start(first: Reading, track: List<GeoPt>): Int = first.km - unread(track.filter { it.t <= first.at }).roundToInt()

    /** Gelesen wird alle 30 bis 90 s – ein kurzes Stück davor und danach fehlt immer und zählt nicht. */
    private fun unread(track: List<GeoPt>) = km(track).takeIf { it >= UNREAD_KM } ?: 0.0

    private fun km(track: List<GeoPt>) = track.zipWithNext().sumOf { (a, b) -> Route.meters(a, b) } / 1000

    /**
     * Die letzten, geschätzten Fahrten berichtigen, sobald wieder ein echter Stand [km] gelesen ist (in der Einheit des
     * Fahrzeugs). Ist er viel höher als geschätzt, fehlt dazwischen noch eine Fahrt; dann bleibt die Schätzung stehen.
     */
    fun settle(trips: List<Trip>, km: Int, now: Long): List<Trip> {
        val open = trips.filter { !it.deleted }.sortedBy { it.startTime }.takeLastWhile { it.estimated }
        val base = open.firstOrNull()?.startKm ?: return emptyList()
        val guess = open.last().endKm - base
        val real = km - base
        if (guess <= 0 || real <= 0 || real > guess * TOLERANCE + 2) return emptyList()
        fun fit(x: Int) = base + ((x - base) * real.toDouble() / guess).roundToInt()
        return open.map { it.copy(startKm = fit(it.startKm), endKm = fit(it.endKm), estimated = false, updatedAt = now) }
    }

    /** Zwischen diesen beiden Fahrten wurde das Fahrzeug bewegt, ohne dass etwas davon im Fahrtenbuch steht. */
    class Gap(val after: Trip, val before: Trip) {
        val distance get() = before.startKm - after.endKm
    }

    /** Lücken eines Fahrzeugs in zeitlicher Folge. */
    fun gaps(trips: List<Trip>): List<Gap> =
        trips.filter { !it.deleted }.sortedBy { it.startTime }.zipWithNext(::Gap).filter { it.distance >= MIN_GAP }

    /** So weit darf eine GPS-Strecke vom echten Weg abweichen. */
    private const val TOLERANCE = 1.2
    private const val UNREAD_KM = 2.0
    /** Rangieren und das Runden der Stände sind keine Lücke. */
    private const val MIN_GAP = 2
}
