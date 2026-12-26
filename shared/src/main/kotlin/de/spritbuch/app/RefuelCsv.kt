package de.spritbuch.app

import de.spritbuch.app.CsvImport.isCode
import de.spritbuch.app.CsvImport.isTruthy
import de.spritbuch.app.CsvImport.normCurrency
import de.spritbuch.app.CsvImport.parseNum
import java.util.TimeZone
import kotlin.math.roundToInt

/** Liest Betankungen aus einer CSV-Datei in das Fahrzeug [vehicle] ein, siehe [CsvImport.parse]. */
internal class RefuelCsv(private val vehicle: Vehicle, private val texts: ImportTexts, private val zone: TimeZone) {
    /** Spalten nach der Kopfzeile, −1 = nicht vorhanden. */
    private class Columns(private val header: List<String>) {
        private fun col(vararg names: String, exclude: List<String> = emptyList()): Int = header.indexOfFirst { h ->
            exclude.none { h.contains(it) } && names.any { h == it || (it.length >= 5 && h.contains(it)) }
        }

        val date = col("datum", "date")
        val time = col("uhrzeit", "time", exclude = listOf("date"))
        val odometer = col("kilometerstand", "tachostand", "km-stand", "kmstand", "odometer", "mileage", "tacho")
        val trip = col("teil-km", "distanz", "tageskilometer", "trip", "distance", "gefahrene km", "km")
        val amount = col("menge", "quantity", "liter", "litres", "liters", "volume", "kwh", exclude = listOf("bc-", "bordcomputer", "/", "pro "))
        val perUnit = col("preis/l", "eur/l", "€/l", "preis pro", "price per", "literpreis", "price/l", "einzelpreis")
        val total = col(
            "gesamtpreis", "gesamtbetrag", "gesamtkosten", "kosten", "betrag", "eur", "€", "cost", "total", "price",
            exclude = listOf("/", "pro ", "per ", "währung", "currency"),
        )
        val type = col("tankart", "betankung", "tankung", "type", "fueling type", "voll", "partial", "teilbetankung")
        /** Die Spalte sagt „Teilbetankung ja/nein“ statt der Art. */
        val typeIsPartial = type >= 0 && (header[type].contains("partial") || header[type].contains("teilbetankung"))
        val fuel = col("kraftstoff", "sorte", "fuel", "fuel type", "fuelsort", exclude = listOf("verbrauch", "consumption", "art der", "tankart"))
        val tires = col("reifen", "tires", "tyres", "tire", "tyre")
        val route = col("strecken", "streckenart", "fahrstrecke", "route", "routes", "roads", "straßen")
        val style = col("fahrweise", "fahrstil", "driving style", "drivingstyle", "style")
        val note = col("bemerkung", "notiz", "note", "notes", "comment", "kommentar")
        val station = col("tankstelle", "station", "company", "marke", "betreiber", "brand", "anbieter")
        val address = col("ort", "location", "adresse", "address", "standort")
        val lat = col("latitude", "breitengrad", "lat")
        val lon = col("longitude", "längengrad", "lon", "lng")
        val obc = col("bc-verbrauch", "bordcomputer-verbrauch", "bordcomputer verbrauch", "obc consumption", "bc consumption")
        val currency = col("währung", "currency", "waehrung")
        val extras = col("extras", "verbraucher", "zusatz", "attributes")
        /** Verbraucher mit eigener Spalte. */
        val ownExtras = mapOf(
            AC to col("klimaanlage", "klima", "ac", "air condition"),
            TRAILER to col("anhänger", "trailer"),
            HEATER to col("standheizung", "heater", "aux heater"),
            ROOF to col("dachbox", "fahrradträger", "roof box"),
        ).filterValues { it >= 0 }

        fun missing(texts: ImportTexts) = buildList {
            if (date < 0) add(texts.date)
            if (odometer < 0 && trip < 0) add(texts.odometer)
            if (amount < 0) add(texts.amount)
        }
    }

    private class Row(private val fields: List<String>) {
        fun text(column: Int) = fields.getOrNull(column)?.trim().orEmpty()
        fun number(column: Int, dotIsThousands: Boolean = false) = parseNum(text(column), dotIsThousands)
        fun positive(column: Int, dotIsThousands: Boolean = false) = number(column, dotIsThousands)?.takeIf { it > 0 }
    }

    private lateinit var col: Columns
    private val refuels = mutableListOf<Refuel>()
    /** Gefahrene Kilometer der Betankungen ohne Kilometerstand. */
    private val trips = mutableMapOf<String, Double>()
    private val currencies = mutableMapOf<String, String>()
    private var skipped = 0
    private var correctedPrices = 0
    private var missingPrices = 0

    fun read(text: String): ImportResult {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return ImportResult(emptyList(), 0, listOf(texts.empty))
        val start = lines.indexOfFirst(::isHeader).coerceAtLeast(0)
        val separator = CsvImport.separator(lines[start])
        fun fields(line: String) = CsvImport.rows(line, separator).firstOrNull().orEmpty()
        col = Columns(fields(lines[start]).map { it.trim().lowercase() })
        val rows = lines.drop(start + 1)
        col.missing(texts).let { if (it.isNotEmpty()) return ImportResult(emptyList(), rows.size, it) }

        for (line in rows) {
            val row = Row(fields(line))
            val refuel = refuel(row)
            if (refuel == null) { skipped++; continue }
            val currency = normCurrency(row.text(col.currency))
            if (currency.isNotEmpty() && currency != normCurrency(vehicle.currency)) currencies[refuel.id] = currency
            refuels += refuel
        }
        val ordered = withOdometers()
        // Doppelte Zeilen in der Datei entfernen
        val unique = ordered.distinctBy { it.odometer to (it.amount * 100).roundToInt() }
        return ImportResult(
            refuels = unique,
            skipped = skipped,
            missingColumns = emptyList(),
            codes = codes(unique),
            rowCurrency = currencies.filterKeys { id -> unique.any { it.id == id } },
            correctedPrices = correctedPrices,
            missingPrices = missingPrices,
            derivedOdometers = trips.size,
            fileDuplicates = ordered.size - unique.size,
        )
    }

    private fun isHeader(line: String): Boolean {
        val l = line.lowercase()
        return listOf("datum", "date").any { it in l } && listOf("menge", "quantity", "liter", "volume").any { it in l }
    }

    /** Betankung einer Zeile; null, wenn Datum, Menge oder Kilometer fehlen. */
    private fun refuel(row: Row): Refuel? {
        val date = CsvImport.parseDate(row.text(col.date), row.text(col.time), zone)
        val amount = row.positive(col.amount)
        val trip = row.positive(col.trip)
        val odometer = row.positive(col.odometer, dotIsThousands = true)
        if (date == null || amount == null || (odometer == null && trip == null)) return null
        // Manche tragen den Betrag als Notiz ein
        val noteTotal = row.text(col.note).takeIf(PRICE::matches)?.let { parseNum(it, false) }
        val total = total(row, amount, noteTotal)
        val type = row.text(col.type).lowercase()
        return Refuel(
            vehicleId = vehicle.id,
            timestamp = date,
            odometer = odometer?.roundToInt() ?: 0,
            amount = amount,
            totalPrice = total,
            fullTank = !isPartial(type),
            missedPrevious = type == "3" || type == "4" || MISSED.any { it in type },
            fuelType = row.text(col.fuel).let { if (isCode(it)) it else CsvImport.mapFuel(it) ?: vehicle.defaultFuelType },
            stationBrand = CsvImport.mapBrand(row.text(col.station)),
            stationAddress = row.text(col.address),
            latitude = row.number(col.lat)?.takeIf { it != 0.0 },
            longitude = row.number(col.lon)?.takeIf { it != 0.0 },
            extras = extras(row).let { found -> Options.extras.filter { it in found }.joinToString("|") },
            drivingStyle = row.text(col.style).let { if (isCode(it)) it else CsvImport.mapStyle(it) },
            routeType = row.text(col.route).let { if (isCode(it)) it else CsvImport.mapRoute(it) },
            tireType = row.text(col.tires).let { if (isCode(it)) it else CsvImport.mapTires(it) },
            note = if (noteTotal != null && total == noteTotal) "" else row.text(col.note),
            obcConsumption = row.positive(col.obc)?.let { if (vehicle.consumptionFormat == "perUnit") 100.0 / it else it },
        ).also { if (odometer == null && trip != null) trips[it.id] = trip }
    }

    private fun total(row: Row, amount: Double, noteTotal: Double?): Double {
        val total = row.positive(col.total) ?: row.number(col.perUnit)?.let { it * amount } ?: noteTotal ?: 0.0
        if (total <= 0.0) missingPrices++
        // Plausibilität: Literpreis versehentlich als Gesamtbetrag eingetragen (z. B. 2,17 für 65 l)
        if (amount < 5 || total / amount >= 0.3 || total !in 0.5..5.0) return total
        correctedPrices++
        return total * amount
    }

    /** Spritmonitor: 1 = Volltankung, 2 = Teilbetankung, 3 = Erstbetankung, 4 = ungültig */
    private fun isPartial(type: String) = if (col.typeIsPartial) isTruthy(type) else type == "2" || PARTIAL.any { it in type }

    private fun extras(row: Row): Set<String> {
        val text = row.text(col.extras).lowercase() + " " + row.text(col.note).lowercase()
        return col.ownExtras.filterValues { isTruthy(row.text(it)) }.keys + EXTRA_WORDS.filterValues { words -> words.any { it in text } }.keys
    }

    /** Betankungen in zeitlicher Folge; fehlende Kilometerstände ergeben sich aus der Teilstrecke. */
    private fun withOdometers(): List<Refuel> {
        var before = vehicle.initialOdometer
        return refuels.sortedWith(compareBy({ it.timestamp }, { if (it.odometer > 0) it.odometer else Int.MAX_VALUE })).map { r ->
            (trips[r.id]?.let { r.copy(odometer = before + it.roundToInt()) } ?: r).also { before = maxOf(before, it.odometer) }
        }
    }

    /** Zahlencodes mit Vorschlägen; Bedeutungen abgeglichen mit der Spritmonitor-Detailansicht (Symbole je Eintrag). */
    private fun codes(refuels: List<Refuel>): Map<CodeField, List<CodeInfo>> {
        fun of(get: (Refuel) -> String, suggest: (String) -> String) = refuels.map(get).filter(::isCode).groupingBy { it }.eachCount()
            .toSortedMap(compareBy { it.toIntOrNull() ?: 0 })
            .map { (raw, n) -> CodeInfo(raw, n, suggest(raw)) }
        return mapOf(
            CodeField.FUEL to of({ it.fuelType }) { if (it == "1" || it == "4") "Diesel" else vehicle.defaultFuelType },
            CodeField.TIRES to of({ it.tireType }) { TIRES[it].orEmpty() },
            CodeField.STYLE to of({ it.drivingStyle }) { STYLES[it].orEmpty() },
            CodeField.ROUTE to of({ it.routeType }) { CsvImport.routeFromBits(it.toIntOrNull() ?: 0) },
        ).filterValues { it.isNotEmpty() }
    }

    private companion object {
        const val AC = "Klimaanlage"
        const val TRAILER = "Anhänger"
        const val HEATER = "Standheizung"
        const val ROOF = "Dachbox/Fahrradträger"
        /** Wörter in Notiz oder Sammelspalte, die für einen Verbraucher stehen. */
        val EXTRA_WORDS = mapOf(
            AC to listOf("klima", "air con"), TRAILER to listOf("anhänger", "trailer"), HEATER to listOf("standheizung"), ROOF to listOf("dachbox", "fahrradträger"),
        )
        val PARTIAL = listOf("teil", "partial", "notfull")
        val MISSED = listOf("erst", "first", "ungültig", "invalid", "missed")
        val TIRES = mapOf("1" to "Sommerreifen", "2" to "Winterreifen", "3" to "Ganzjahresreifen")
        val STYLES = mapOf("1" to "Sparsam", "2" to "Normal", "3" to "Sportlich")
        val PRICE = Regex("""\d+([.,]\d{1,2})?""")
    }
}
