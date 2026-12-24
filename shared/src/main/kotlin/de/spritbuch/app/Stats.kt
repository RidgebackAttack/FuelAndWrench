package de.spritbuch.app

import kotlinx.serialization.Serializable

// Verbrauch und Kosten – gemeinsam für App und Garage.

@Serializable
data class Stats(
    val avg: Double?,
    val last: Double?,
    val totalCost: Double,
    val totalAmount: Double,
    val costPer100: Double?,
    val distance: Int,
    val perRefuel: Map<String, Double>,
    /** Mittlere Abweichung Bordcomputer gegenüber berechnetem Verbrauch (0,05 = BC zeigt 5 % mehr). */
    val obcDeviation: Double? = null,
    val obcCount: Int = 0,
    /** Plug-in-Hybrid: Stromverbrauch zusätzlich zum Kraftstoff (kWh je 100 Strecke). */
    val avgElectric: Double? = null,
    val lastElectric: Double? = null,
    /** Geladene Energie gesamt (kWh). */
    val totalElectric: Double = 0.0,
    /** Verbrauch ab Akku (aus Akkustand und Kapazität), ohne Ladeverluste. */
    val batteryAvg: Double? = null,
)

/**
 * Kennzahlen eines Fahrzeugs. Kraftstoff und Strom werden getrennt nach der Voll-zu-voll-Methode
 * berechnet (beim Laden: „bis zum Ladeziel geladen“); bei Plug-in-Hybriden ergeben sich so
 * z. B. 3,1 l/100 km plus 9,8 kWh/100 km bezogen auf die gesamte Strecke.
 */
fun computeStats(refuels: List<Refuel>, batteryCapacity: Double? = null): Stats {
    val fuel = refuels.filter { !it.isCharge }
    val elec = refuels.filter { it.isCharge }
    val f = computeGroup(fuel)
    val e = computeGroup(elec)
    val primary = if (fuel.isEmpty()) e else f
    val sorted = refuels.sortedWith(compareBy({ it.odometer }, { it.timestamp }))
    val costParts = listOfNotNull(f.costPer100, e.costPer100)
    // Verbrauch ab Akku: aus Akkustand nach dem letzten und vor diesem Laden
    val battery = if (batteryCapacity != null && batteryCapacity > 0) {
        val s = elec.sortedWith(compareBy({ it.odometer }, { it.timestamp }))
        var used = 0.0
        var dist = 0
        for (i in 1 until s.size) {
            val prev = s[i - 1]
            val cur = s[i]
            val a = prev.socEnd ?: continue
            val b = cur.socStart ?: continue
            val d = cur.odometer - prev.odometer
            if (d > 0 && a >= b && !cur.missedPrevious) {
                used += (a - b) / 100.0 * batteryCapacity
                dist += d
            }
        }
        if (dist > 0) used / dist * 100.0 else null
    } else null
    return primary.copy(
        totalCost = refuels.sumOf { it.totalPrice },
        costPer100 = if (costParts.isEmpty()) null else costParts.sum(),
        distance = if (sorted.size >= 2) sorted.last().odometer - sorted.first().odometer else 0,
        perRefuel = f.perRefuel + e.perRefuel,
        avgElectric = if (fuel.isNotEmpty()) e.avg else null,
        lastElectric = if (fuel.isNotEmpty()) e.last else null,
        totalElectric = elec.sumOf { it.amount },
        batteryAvg = battery,
    )
}

/**
 * Verbrauch nach der Voll-zu-Voll-Methode: Die Menge aller Tankvorgänge seit der letzten
 * Volltankung wird auf die gefahrene Strecke umgelegt. "Tankvorgang vergessen" startet neu.
 */
private fun computeGroup(refuels: List<Refuel>): Stats {
    val sorted = refuels.sortedWith(compareBy({ it.odometer }, { it.timestamp }))
    val per = mutableMapOf<String, Double>()
    var lastFull: Refuel? = null
    var acc = 0.0
    var accCost = 0.0
    var spanAmount = 0.0
    var spanDist = 0
    var spanCost = 0.0
    for (r in sorted) {
        if (r.missedPrevious) {
            lastFull = if (r.fullTank) r else null
            acc = 0.0; accCost = 0.0
            continue
        }
        acc += r.amount
        accCost += r.totalPrice
        if (r.fullTank) {
            val prev = lastFull
            if (prev != null) {
                val dist = r.odometer - prev.odometer
                if (dist > 0) {
                    per[r.id] = acc / dist * 100.0
                    spanAmount += acc; spanDist += dist; spanCost += accCost
                }
            }
            lastFull = r
            acc = 0.0; accCost = 0.0
        }
    }
    val lastValue = sorted.asReversed().firstNotNullOfOrNull { per[it.id] }
    val dev = sorted.mapNotNull { r ->
        val real = per[r.id]
        val obc = r.obcConsumption
        if (real != null && real > 0 && obc != null && obc > 0) obc / real - 1.0 else null
    }
    val distance = if (sorted.size >= 2) sorted.last().odometer - sorted.first().odometer else 0
    return Stats(
        avg = if (spanDist > 0) spanAmount / spanDist * 100.0 else null,
        last = lastValue,
        totalCost = refuels.sumOf { it.totalPrice },
        totalAmount = refuels.sumOf { it.amount },
        costPer100 = if (spanDist > 0) spanCost / spanDist * 100.0 else null,
        distance = distance,
        perRefuel = per,
        obcDeviation = dev.takeIf { it.isNotEmpty() }?.average(),
        obcCount = dev.size,
    )
}

/**
 * Gefahrene Strecke seit der vorherigen Betankung bzw. Ladung (nach Kilometerstand sortiert).
 * Die erste Betankung hat keinen Vorgänger und fehlt in der Liste.
 */
fun distancesSincePrevious(refuels: List<Refuel>): Map<String, Int> {
    val sorted = refuels.filter { !it.deleted }.sortedWith(compareBy({ it.odometer }, { it.timestamp }))
    return sorted.zipWithNext().mapNotNull { (a, b) -> (b.odometer - a.odometer).takeIf { it > 0 }?.let { b.id to it } }.toMap()
}
