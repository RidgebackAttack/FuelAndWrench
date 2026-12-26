package de.spritbuch.app

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** Kosten, Strecke und Einträge eines Kalenderjahres. */
class YearRow(
    val year: Int, val distance: Int, val refuels: List<Refuel>, val services: List<ServiceEntry>, val expenses: List<Expense>,
) {
    val fuel = refuels.sumOf { it.totalPrice }
    val service = services.sumOf { it.cost }
    val other = expenses.sumOf { it.amount }
    val total get() = fuel + service + other

    fun forecast() = CostForecast.Year(fuel, service, other, distance)
}

/** Kosten eines Monats für das Balkendiagramm. */
class MonthBar(val label: String, val fuel: Double, val service: Double, val other: Double) {
    val total get() = fuel + service + other
}

/** Ladeort mit seinem Anteil an der geladenen Energie und dem Preis je kWh. */
class ChargeShare(val location: String, val share: Double, val price: Double)

/** Durchschnittsverbrauch einer Gruppe von Betankungen, z. B. mit Winterreifen. */
class GroupAverage(val key: String, val average: Double, val count: Int)

/** Einträge eines Fahrzeugs, für die Auswertung zusammengefasst. */
class StatsData(val vehicle: Vehicle, private val refuels: List<Refuel>, private val services: List<ServiceEntry>, private val expenses: List<Expense>) {
    val stats = computeStats(refuels, vehicle.batteryCapacity)
    /** Gefahrene Strecke seit der jeweils vorherigen Betankung (zählt auch über den Jahreswechsel). */
    val distances = distancesSincePrevious(refuels)

    /** Jahre mit Einträgen, das neueste zuerst. */
    val years: List<YearRow> = run {
        fun year(ts: Long) = calendar(ts).get(Calendar.YEAR)
        val rs = refuels.groupBy { year(it.timestamp) }
        val svs = services.groupBy { year(it.timestamp) }
        val exs = expenses.groupBy { year(it.timestamp) }
        (rs.keys + svs.keys + exs.keys).sortedDescending().map { y ->
            YearRow(y, rs[y].orEmpty().sumOf { distances[it.id] ?: 0 }, rs[y].orEmpty(), svs[y].orEmpty(), exs[y].orEmpty())
        }
    }

    /** Die letzten zwölf Monate. */
    val months: List<MonthBar> = run {
        fun month(ts: Long) = calendar(ts).let { it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH) }
        val format = SimpleDateFormat("MMM", appLocale())
        val rs = refuels.groupBy { month(it.timestamp) }
        val svs = services.groupBy { month(it.timestamp) }
        val exs = expenses.groupBy { month(it.timestamp) }
        val current = month(now())
        (current - 11..current).map { m ->
            MonthBar(
                format.format(startOfMonth(m / 12, m % 12)).take(3),
                rs[m].orEmpty().sumOf { it.totalPrice }, svs[m].orEmpty().sumOf { it.cost }, exs[m].orEmpty().sumOf { it.amount },
            )
        }
    }

    val firstEntry: Long? = (refuels.map { it.timestamp } + services.map { it.timestamp } + expenses.map { it.timestamp }).minOrNull()

    /** Anteil der geladenen Energie je Ladeort, der größte zuerst. */
    val chargeShares: List<ChargeShare> = run {
        val charges = refuels.filter { it.isCharge && it.amount > 0 }
        val sum = charges.sumOf { it.amount }
        charges.groupBy { it.chargeLocation.trim() }
            .map { (location, l) -> ChargeShare(location, l.sumOf { it.amount } / sum, l.sumOf { it.totalPrice } / l.sumOf { it.amount }) }
            .sortedByDescending { it.share }
    }

    val byTires = averages { it.tireType }
    val byRoute = averages { it.routeType }
    val byStyle = averages { it.drivingStyle }

    /** Verbrauch je Gruppe, der niedrigste zuerst. */
    private fun averages(key: (Refuel) -> String): List<GroupAverage> =
        refuels.filter { it.isCharge == (vehicle.defaultFuelType == ELECTRIC) && key(it).isNotBlank() }
            .mapNotNull { r -> stats.perRefuel[r.id]?.let { key(r) to it } }
            .groupBy({ it.first }, { it.second })
            .map { (k, list) -> GroupAverage(k, list.average(), list.size) }
            .sortedBy { it.average }

    /** Ölnachfüllungen je Jahr mit Verbrauch pro 1000 km. */
    val oilYears = OilStats.perYear(services, refuels)

    /** Verbrauchsverlauf mit Kraftstoff oder Strom ([charge]), nach Kilometerstand. */
    fun consumption(charge: Boolean, range: ChartRange): List<Double> =
        range.apply(
            refuels.filter { it.isCharge == charge && stats.perRefuel[it.id] != null }.sortedWith(compareBy({ it.odometer }, { it.timestamp })),
        ) { it.timestamp }.mapNotNull { stats.perRefuel[it.id] }

    fun fuelPrices(range: ChartRange) = prices(range) { Units.isLiquid(it.fuelType) }
    fun chargePrices(range: ChartRange) = prices(range) { it.isCharge }

    private fun prices(range: ChartRange, which: (Refuel) -> Boolean): List<Double> =
        range.apply(refuels.filter { it.amount > 0 && it.totalPrice > 0 && which(it) }.sortedBy { it.timestamp }) { it.timestamp }.map { it.pricePerUnit }

    companion object {
        fun calendar(ts: Long): Calendar = Calendar.getInstance().apply { timeInMillis = ts }
        fun startOfMonth(year: Int, month: Int): Date = Calendar.getInstance().apply { clear(); set(year, month, 1) }.time
    }
}
