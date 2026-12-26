package de.spritbuch.app

import java.util.Calendar
import kotlinx.serialization.Serializable

/** Ölverbrauch aus Ölwechseln und Nachfüllungen. */
object OilStats {
    /** Mindeststrecke, ab der ein Verbrauch angezeigt wird (darunter ist er zu ungenau). */
    const val MIN_DISTANCE = 300

    class Summary(
        val lastChange: ServiceEntry?,
        val topUps: List<ServiceEntry>,
        /** Menge je 1000 Strecke (Fahrzeugeinheiten) oder null. */
        val per1000: Double?,
    ) {
        val amount: Double get() = topUps.sumOf { it.oilAmount ?: 0.0 }
        val isEmpty: Boolean get() = lastChange == null && topUps.isEmpty()
    }

    /**
     * Seit dem letzten Ölwechsel: Nachgefülltes geteilt durch die Strecke bis zur letzten Nachfüllung
     * (was danach verbraucht wurde, ist noch nicht nachgefüllt). Ohne Ölwechsel zählt die erste
     * Nachfüllung als Ausgangspunkt.
     */
    fun summary(services: List<ServiceEntry>): Summary {
        val change = services.filter { it.category != OIL_TOPUP && it.countsAsOilChange() }.maxByOrNull { it.timestamp }
        val topUps = services.filter { it.category == OIL_TOPUP && (change == null || it.timestamp > change.timestamp) }
            .sortedWith(compareBy({ it.timestamp }, { it.odometer }))
        val withKm = topUps.filter { it.odometer > 0 && (it.oilAmount ?: 0.0) > 0 }
        val per1000 = if (change != null && change.odometer > 0) {
            rate(withKm.sumOf { it.oilAmount ?: 0.0 }, (withKm.maxOfOrNull { it.odometer } ?: 0) - change.odometer)
        } else if (withKm.size >= 2) {
            rate(withKm.drop(1).sumOf { it.oilAmount ?: 0.0 }, withKm.last().odometer - withKm.first().odometer)
        } else null
        return Summary(change, topUps, per1000)
    }

    private fun rate(amount: Double, distance: Int): Double? =
        if (amount > 0 && distance >= MIN_DISTANCE) amount / distance * 1000 else null

    @Serializable
    data class Year(val year: Int, val amount: Double, val count: Int, val distance: Int, val per1000: Double?)

    /** Nachfüllungen je Jahr; die Jahresstrecke kommt aus den Kilometerständen aller Einträge. */
    fun perYear(services: List<ServiceEntry>, refuels: List<Refuel>): List<Year> {
        val tops = services.filter { it.category == OIL_TOPUP && (it.oilAmount ?: 0.0) > 0 }
        if (tops.isEmpty()) return emptyList()
        fun yearOf(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
        // Kilometerstände aus Betankungen und Service-Einträgen, chronologisch
        val odo = (refuels.map { it.timestamp to it.odometer } + services.map { it.timestamp to it.odometer })
            .filter { it.second > 0 }.sortedBy { it.first }
        val maxByYear = odo.groupBy { yearOf(it.first) }.mapValues { (_, l) -> l.maxOf { it.second } }
        val first = tops.minOf { yearOf(it.timestamp) }
        val last = maxOf(yearOf(now()), tops.maxOf { yearOf(it.timestamp) })
        return (first..last).mapNotNull { y ->
            val inYear = tops.filter { yearOf(it.timestamp) == y }
            val end = maxByYear[y] ?: return@mapNotNull null
            val start = maxByYear.filterKeys { it < y }.values.maxOrNull() ?: odo.first { yearOf(it.first) == y }.second
            val amount = inYear.sumOf { it.oilAmount ?: 0.0 }
            val distance = (end - start).coerceAtLeast(0)
            Year(y, amount, inYear.size, distance, rate(amount, distance))
        }.filter { it.count > 0 || it.distance > 0 }.reversed()
    }
}
