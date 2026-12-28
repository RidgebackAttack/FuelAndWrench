package de.spritbuch.garage.export

import de.spritbuch.app.ELECTRIC
import de.spritbuch.app.Refuel
import de.spritbuch.app.SpecGroups
import de.spritbuch.app.Specs
import de.spritbuch.app.SyncData
import de.spritbuch.app.TireSet
import de.spritbuch.app.Vehicle
import de.spritbuch.app.computeStats
import de.spritbuch.app.inOrder
import de.spritbuch.app.odometer
import de.spritbuch.garage.Texts
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Was sich exportieren lässt; [slug] steht in der Adresse, [title] in Datei und Überschrift. */
enum class Content(val slug: String, val title: String) {
    DOSSIER("akte", "Fahrzeugakte"),
    ALL("alles", "Alle Daten"),
    SPECS("steckbrief", "Steckbrief"),
    REFUELS("betankungen", "Betankungen"),
    SERVICES("service", "Service"),
    TIRES("reifen", "Reifen"),
    TRIPS("fahrtenbuch", "Fahrtenbuch"),
    EXPENSES("kosten", "Kosten"),
    COSTS("auswertung", "Auswertung");

    companion object {
        fun of(slug: String): Content? = entries.firstOrNull { it.slug == slug }
    }
}

/** Stellt die Inhalte aus dem Bestand zusammen. [year] = nur dieses Jahr (Steckbrief und Reifen sind immer vollständig). */
class Reports(data: SyncData, private val zone: ZoneId, private val year: Int?, private val now: Long = System.currentTimeMillis()) {
    private val vehicles = data.vehicles.filter { !it.deleted }
    private val refuels = data.refuels.filter { !it.deleted }.sortedByDescending { it.timestamp }
    private val services = data.services.filter { !it.deleted }.sortedByDescending { it.timestamp }
    private val expenses = data.expenses.filter { !it.deleted }.sortedByDescending { it.timestamp }
    private val trips = data.trips.filter { !it.deleted }.sortedByDescending { it.startTime }
    private val tireSets = data.tireSets.filter { !it.deleted }

    fun vehicle(id: String): Vehicle? = vehicles.firstOrNull { it.id == id }

    fun report(content: Content, v: Vehicle, photo: File?): Report {
        val sections = when (content) {
            Content.DOSSIER -> listOfNotNull(basics(v)) + specs(v) + costs(v) + serviceList(v) + tires(v)
            Content.ALL -> listOfNotNull(basics(v)) + specs(v) + costs(v) + refuelList(v) + serviceList(v) + expenseList(v) + tripList(v) + tires(v)
            Content.SPECS -> listOf(basics(v)) + specs(v)
            Content.REFUELS -> listOf(refuelList(v))
            Content.SERVICES -> listOf(serviceList(v))
            Content.TIRES -> tires(v).ifEmpty { listOf(Section("Reifen", listOf(Note(NONE)))) }
            Content.TRIPS -> listOf(tripList(v))
            Content.EXPENSES -> listOf(expenseList(v))
            Content.COSTS -> listOf(costs(v))
        }
        return Report(content.title, v.name.ifBlank { "Fahrzeug" }, info(content, v.plate), sections, zone, photo)
    }

    /** Kosten aller Fahrzeuge je Jahr. */
    fun overview(): Report = Report(
        Content.COSTS.title, "Alle Fahrzeuge", info(Content.COSTS, ""),
        vehicles.inOrder().map { Section(it.name.ifBlank { "Fahrzeug" }, costs(it).blocks) }, zone,
    )

    /** Fahrten im Zeitraum, für die Strecken als GPX. */
    fun trips(v: Vehicle) = trips.filter { it.vehicleId == v.id && inPeriod(it.startTime) }

    private fun info(content: Content, plate: String): String {
        val period = if (content in TIMELESS) null else year?.toString() ?: "gesamter Zeitraum"
        val created = "erstellt am " + Report("", "", "", emptyList(), zone).text(Moment(now))
        return listOfNotNull(plate.ifBlank { null }, period, created).joinToString(" · ")
    }

    private fun yearOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).year
    private fun inPeriod(ms: Long) = year == null || yearOf(ms) == year
    private fun refuels(v: Vehicle) = refuels.filter { it.vehicleId == v.id }
    private fun odometer(v: Vehicle) = v.odometer(refuels(v).maxOfOrNull { it.odometer } ?: 0)
    private fun distance(v: Vehicle) = v.distanceUnit

    private fun amountUnit(v: Vehicle, fuel: String) = when {
        fuel == ELECTRIC -> "kWh"
        fuel == "CNG" -> "kg"
        v.volumeUnit.startsWith("gal") -> "gal"
        else -> "l"
    }

    /** Verbrauch in der am Fahrzeug eingestellten Schreibweise; [per100] = Menge je 100 Strecke. */
    private fun consumption(v: Vehicle, fuel: String, per100: Double?): Num {
        val a = amountUnit(v, fuel)
        val d = distance(v)
        val x = per100?.takeIf { it > 0 }
        return if (v.consumptionFormat == "perUnit") Num(x?.let { 100 / it }, 1, if (d == "mi" && a == "gal") "mpg" else "$d/$a")
        else Num(x, 2, "$a/100 $d")
    }

    private fun basics(v: Vehicle) = Section("Fahrzeug", listOf(Pairs(listOfNotNull(
        "Kennzeichen" to v.plate, "Fahrzeugart" to v.vehicleType, "Antrieb" to v.driveType, "Kraftstoff" to v.defaultFuelType,
        v.tankCapacity?.let { "Tankinhalt" to Report.number(it, 0) + " " + amountUnit(v, v.defaultFuelType) },
        v.batteryCapacity?.let { "Batterie" to Report.number(it, 1) + " kWh" },
        "Kilometerstand" to Report.number(odometer(v).toDouble(), 0) + " " + distance(v),
    ).filter { it.second.isNotBlank() })))

    private fun specs(v: Vehicle): List<Section> {
        val blocks = mutableListOf<Block>()
        SpecGroups.of(Specs.of(v)).forEach { g ->
            g.title?.takeIf { it.isNotBlank() }?.let { blocks += Sub(it) }
            var items = mutableListOf<Pair<String, String>>()
            g.fields.forEach { f ->
                if (f.isSub) {
                    if (items.isNotEmpty()) blocks += Pairs(items)
                    items = mutableListOf()
                    blocks += Sub(f.v)
                } else items += (if (f.k == Specs.CUSTOM) f.label else Texts.german("spec_" + f.k) ?: f.k) to f.v
            }
            if (items.isNotEmpty()) blocks += Pairs(items)
        }
        return if (blocks.isEmpty()) emptyList() else listOf(Section("Steckbrief", blocks))
    }

    private fun refuelList(v: Vehicle): Section {
        val all = refuels(v)
        // Verbrauch aus dem ganzen Bestand, sonst fehlte der ersten Betankung des Zeitraums ihr Vorgänger
        val per = computeStats(all, v.batteryCapacity).perRefuel
        val list = all.filter { inPeriod(it.timestamp) }
        fun row(r: Refuel) = listOf(
            Moment(r.timestamp), Num(r.odometer.toDouble()),
            Num(r.amount, 2, amountUnit(v, r.fuelType)), Num(r.pricePerUnit.takeIf { it > 0 }, 3, v.currency), Num(r.totalPrice, 2, v.currency),
            consumption(v, r.fuelType, per[r.id]), Txt(r.fuelType), Txt(r.stationBrand, listOf(r.stationAddress, r.note.trim()).filter { it.isNotBlank() }.joinToString("\n")),
            Txt(r.stationAddress), Txt(if (r.fullTank) "ja" else "nein"), Txt(r.note),
        )
        val total = listOf(
            Txt("Summe"), Txt(""), total(list.map { Num(it.amount, 2, amountUnit(v, it.fuelType)) }), Txt(""),
            Num(list.sumOf { it.totalPrice }, 2, v.currency), Txt(""), Txt(""), Txt(""), Txt(""), Txt(""), Txt(""),
        )
        return table("Betankungen", listOf(
            Column("Datum", 1.1f), Column(distance(v), .95f, right = true), Column("Menge", 1f, right = true), Column("Preis je Einheit", 1f, right = true),
            Column("Betrag", 1.15f, right = true), Column("Verbrauch", 1.4f, right = true), Column("Kraftstoff", 1.2f), Column("Tankstelle", 3f),
            Column("Adresse", detail = true), Column("Vollgetankt", detail = true), Column("Notiz", detail = true),
        ), list.map(::row), total)
    }

    private fun serviceList(v: Vehicle): Section {
        val list = services.filter { it.vehicleId == v.id && inPeriod(it.timestamp) }
        return table("Service-Historie", listOf(
            Column("Datum", 1f), Column(distance(v), .8f, right = true), Column("Arbeit", 3.2f), Column("Kategorie", 1.1f), Column("Werkstatt", 1.5f),
            Column("Kosten", 1.1f, right = true), Column("Ergebnis HU/TÜV", detail = true), Column("Notiz", detail = true),
        ), list.map { s ->
            val sub = listOf(s.huResult, s.note.trim()).filter { it.isNotBlank() }.joinToString("\n")
            listOf(
                Moment(s.timestamp), Num(s.odometer.takeIf { it > 0 }?.toDouble()), Txt(s.title.ifBlank { s.category }, sub), Txt(s.category), Txt(s.workshop),
                Num(s.cost.takeIf { it > 0 }, 2, v.currency), Txt(s.huResult), Txt(s.note.trim()),
            )
        }, listOf(Txt("Summe"), Txt(""), Txt(""), Txt(""), Txt(""), Num(list.sumOf { it.cost }, 2, v.currency), Txt(""), Txt("")))
    }

    private fun expenseList(v: Vehicle): Section {
        val list = expenses.filter { it.vehicleId == v.id && inPeriod(it.timestamp) }
        return table("Kosten", listOf(
            Column("Datum", 1f), Column("Kategorie", 1.4f), Column("Bezeichnung", 3.4f), Column("Betrag", 1.2f, right = true), Column("Notiz", detail = true),
        ), list.map { Moment(it.timestamp).let { d -> listOf(d, Txt(it.category), Txt(it.title, it.note.trim()), Num(it.amount, 2, v.currency), Txt(it.note.trim())) } },
            listOf(Txt("Summe"), Txt(""), Txt(""), Num(list.sumOf { it.amount }, 2, v.currency), Txt("")))
    }

    private fun tripList(v: Vehicle): Section {
        val list = trips(v)
        return table("Fahrtenbuch", listOf(
            Column("Beginn", 1.35f), Column("Ende", 1.35f), Column("Start-${distance(v)}", .9f, right = true), Column("End-${distance(v)}", .9f, right = true),
            Column("Von", 2.4f), Column("Nach", 2.4f), Column("Strecke", .85f, right = true), Column("Fahrzeit", .85f, right = true), Column("Fahrer", 1f),
        ), list.map {
            listOf(
                Moment(it.startTime, time = true), Moment(it.endTime.takeIf { e -> e > 0 }, time = true), Num(it.startKm.toDouble()), Num(it.endKm.toDouble()),
                Txt(it.startPlace), Txt(it.endPlace), Num(it.distance.toDouble(), 0, distance(v)), Num(it.driveMinutes.toDouble(), 0, "min"), Txt(it.driver),
            )
        }, listOf(
            Txt("Summe"), Txt(""), Txt(""), Txt(""), Txt(""), Txt(""), Num(list.sumOf { it.distance }.toDouble(), 0, distance(v)),
            Num(list.sumOf { it.driveMinutes }.toDouble(), 0, "min"), Txt(""),
        ))
    }

    private fun costs(v: Vehicle): Section {
        val parts = listOf(
            refuels(v).map { it.timestamp to it.totalPrice },
            services.filter { it.vehicleId == v.id }.map { it.timestamp to it.cost },
            expenses.filter { it.vehicleId == v.id }.map { it.timestamp to it.amount },
        ).map { list -> list.filter { inPeriod(it.first) } }
        fun row(first: Cell, sums: List<Double>) = listOf(first) + (sums + sums.sum()).map { Num(it, 2, v.currency) }
        val years = parts.flatten().map { yearOf(it.first) }.distinct().sortedDescending()
        val section = table("Kosten je Jahr", listOf("Jahr", "Kraftstoff", "Service", "Fixkosten", "Summe").mapIndexed { i, t -> Column(t, right = i > 0) },
            years.map { y -> row(Txt(y.toString()), parts.map { p -> p.filter { yearOf(it.first) == y }.sumOf { it.second } }) },
            row(Txt("Summe"), parts.map { p -> p.sumOf { it.second } }))
        val stats = computeStats(refuels(v), v.batteryCapacity)
        val avg = consumption(v, v.defaultFuelType, stats.avg)
        return if (year != null || avg.value == null) section
        else Section(section.title, section.blocks + Note("Durchschnittsverbrauch: " + Report.number(avg.value, avg.decimals) + " " + avg.unit))
    }

    private fun tires(v: Vehicle): List<Section> {
        val sets = tireSets.filter { it.vehicleId == v.id }
        if (sets.isEmpty()) return emptyList()
        val bike = v.vehicleType == "Motorrad"
        fun axle(t: String, size: String, dot: String) = listOf(t, size, if (dot.isBlank()) "" else "DOT $dot").filter { it.isNotBlank() }.joinToString(" · ")
        fun pairs(s: TireSet): List<Pair<String, String>> {
            val front = axle(s.frontTire, s.sizeFront, s.dotFront)
            val rear = axle(s.rearTire, s.sizeRear, s.dotRear)
            val axles = if (front == rear) listOf("Reifen" to front) else listOf((if (bike) "Vorderrad" else "Vorne") to front, (if (bike) "Hinterrad" else "Hinten") to rear)
            return (axles + ("Notiz" to s.note.trim())).filter { it.second.isNotBlank() }
        }
        return listOf(Section("Reifen", sets.flatMap { listOf(Sub(it.season.ifBlank { "Radsatz" }), Pairs(pairs(it))) }))
    }

    private fun table(title: String, columns: List<Column>, rows: List<List<Cell>>, total: List<Cell>) =
        Section(title, listOf(if (rows.isEmpty()) Note(NONE) else Table(columns, rows, total)))

    /** Summe nur, wenn alle Zeilen dieselbe Einheit haben (nicht Liter und kWh zusammenzählen). */
    private fun total(list: List<Num>): Cell =
        if (list.map { it.unit }.distinct().size == 1) list[0].copy(value = list.sumOf { it.value ?: 0.0 }) else Txt("")

    private companion object {
        const val NONE = "Keine Einträge."
        val TIMELESS = setOf(Content.SPECS, Content.TIRES)
    }
}
