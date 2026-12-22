package de.spritbuch.garage.importing

import de.spritbuch.app.CodeField
import de.spritbuch.app.CostImport
import de.spritbuch.app.CsvImport
import de.spritbuch.app.Expense
import de.spritbuch.app.ImportRules
import de.spritbuch.app.Refuel
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.ServiceImport
import de.spritbuch.app.SyncData
import de.spritbuch.app.Vehicle
import de.spritbuch.app.odometer
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.TimeZone
import kotlin.math.abs

/** Art der Datei; [slug] geht zwischen Oberfläche und Server hin und her. */
enum class Kind(val slug: String) { REFUELS("betankungen"), COSTS("kosten"), SERVICES("service"), BANK("konto") }

@Serializable
data class ImportRequest(
    val vehicleId: String,
    /** Leer = selbst erkennen. */
    val kind: String = "",
    val zone: String = "",
    /** Dateiinhalt, Base64. */
    val data: String,
    /** Bedeutung der Spritmonitor-Nummern je [CodeField]. */
    val codes: Map<String, Map<String, String>> = emptyMap(),
    /** Fremdwährung → Betrag je 1 Einheit der Fahrzeugwährung. */
    val rates: Map<String, Double> = emptyMap(),
)

/** Zeile der Vorschau. [target] = „refuel“, „service:Kategorie“, „expense:Kategorie“ oder leer (nicht zugeordnet). */
@Serializable
data class ImportItem(
    val target: String,
    val vehicleId: String,
    val timestamp: Long,
    val title: String,
    val amount: Double,
    val odometer: Int = 0,
    val workshop: String = "",
    val note: String = "",
    /** Vollständige Betankung; bei Kontoauszügen fehlen Menge und Stand, dann null. */
    val refuel: Refuel? = null,
    /** Schon vorhandener Eintrag, in Worten. */
    val duplicate: String? = null,
)

@Serializable
data class CodeView(val raw: String, val count: Int, val value: String)

@Serializable
data class CodeGroup(val field: String, val title: String, val options: List<String>, val codes: List<CodeView>)

@Serializable
data class RateView(val currency: String, val count: Int, val rate: Double?)

@Serializable
data class ImportPreview(
    val kind: String,
    val items: List<ImportItem> = emptyList(),
    val hints: List<String> = emptyList(),
    val codes: List<CodeGroup> = emptyList(),
    val rates: List<RateView> = emptyList(),
    val error: String? = null,
)

/** Liest eine Datei und vergleicht sie mit dem Bestand; gespeichert wird hier nichts. */
class Imports(private val data: SyncData, private val request: ImportRequest) {
    private val zone: ZoneId = runCatching { ZoneId.of(request.zone) }.getOrDefault(ZoneId.systemDefault())
    private val timeZone = TimeZone.getTimeZone(zone)
    private val vehicles = data.vehicles.filter { !it.deleted }
    private val refuels = data.refuels.filter { !it.deleted }
    private val services = data.services.filter { !it.deleted }
    private val expenses = data.expenses.filter { !it.deleted }

    fun preview(): ImportPreview {
        val bytes = Base64.getDecoder().decode(request.data)
        val vehicle = requireNotNull(vehicles.firstOrNull { it.id == request.vehicleId }) { "Bitte zuerst ein Fahrzeug wählen." }
        unsupported(bytes)?.let { return ImportPreview(request.kind, error = it) }
        val text = CsvImport.decode(bytes)
        val kind = Kind.entries.firstOrNull { it.slug == request.kind } ?: detect(text)
            ?: return ImportPreview("", error = "Diese Datei erkenne ich nicht. Wählen Sie bitte die Art der Datei selbst aus.")
        return when (kind) {
            Kind.REFUELS -> refuels(text, vehicle)
            Kind.COSTS -> costs(text, vehicle)
            Kind.SERVICES -> services(text, vehicle)
            Kind.BANK -> bank(text, vehicle)
        }
    }

    private fun unsupported(b: ByteArray): String? = when {
        b.isEmpty() -> "Die Datei ist leer."
        b.size > 3 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() -> "Das ist eine Excel-, OpenDocument- oder ZIP-Datei. Speichern Sie die Tabelle bitte als CSV."
        b.size > 3 && String(b, 0, 4, Charsets.ISO_8859_1) == "%PDF" -> "Aus PDF-Dateien lassen sich die Daten nicht zuverlässig lesen. Ihre Bank bietet den Auszug meist auch als CSV oder CAMT an."
        else -> null
    }

    private fun detect(text: String): Kind? {
        if (Bank.parse(text, timeZone) != null) return Kind.BANK
        val head = text.lineSequence().take(30).map { it.lowercase() }.toList()
        fun any(vararg words: String) = head.any { l -> ("datum" in l || "date" in l || "buchung" in l) && words.any { it in l } }
        return when {
            any("menge", "quantity", "liter", "litres", "volume") -> Kind.REFUELS
            any("kostenart", "gesamtkosten") -> Kind.COSTS
            any("werkstatt", "titel", "arbeit", "workshop") -> Kind.SERVICES
            any("betrag", "kosten", "amount", "cost") -> Kind.COSTS
            else -> null
        }
    }

    // ---------------- Tabellen ----------------

    private fun refuels(text: String, v: Vehicle): ImportPreview {
        val r = CsvImport.parse(text, v, zone = timeZone)
        if (r.missingColumns.isNotEmpty()) return ImportPreview(Kind.REFUELS.slug, error = "In der Datei fehlt: " + r.missingColumns.joinToString(", ") + ".")
        val mapping = r.codes.mapValues { (field, list) -> list.associate { it.raw to (request.codes[field.name]?.get(it.raw) ?: it.suggestion) } }
        val rates = r.foreignCurrencies.keys.associateWith { request.rates[it] ?: CsvImport.suggestedRate(v.currency, it).replace(',', '.').toDoubleOrNull() }
        val items = r.finalize(mapping, rates, emptySet()).sortedByDescending { it.timestamp }.map { x ->
            val dup = refuels.firstOrNull { it.vehicleId == v.id && ImportRules.same(it, x) }
            ImportItem(BankRules.REFUEL, v.id, x.timestamp, listOf(x.stationBrand, x.stationAddress).filter { it.isNotBlank() }.joinToString(", "), x.totalPrice, x.odometer, note = x.note, refuel = x, duplicate = dup?.let(::describe))
        }
        fun n(count: Int, one: String, many: String) = if (count == 0) null else "$count " + if (count == 1) one else many
        return ImportPreview(
            Kind.REFUELS.slug, items,
            listOfNotNull(
                n(r.skipped, "Zeile ohne Tankdaten übersprungen", "Zeilen ohne Tankdaten übersprungen"),
                n(r.fileDuplicates, "doppelte Zeile in der Datei zählt nur einmal", "doppelte Zeilen in der Datei zählen nur einmal"),
                n(r.derivedOdometers, "fehlender Kilometerstand aus der Teilstrecke berechnet", "fehlende Kilometerstände aus der Teilstrecke berechnet"),
                n(r.correctedPrices, "Literpreis stand im Betrag und ist korrigiert", "Literpreise standen im Betrag und sind korrigiert"),
                n(r.missingPrices, "Betankung ohne Preis", "Betankungen ohne Preis"),
            ),
            r.codes.map { (field, list) -> CodeGroup(field.name, TITLES.getValue(field), field.options, list.map { CodeView(it.raw, it.count, mapping.getValue(field).getValue(it.raw)) }) },
            r.foreignCurrencies.map { (c, count) -> RateView(c, count, rates[c]) },
        )
    }

    private fun costs(text: String, v: Vehicle): ImportPreview {
        val r = CostImport.parse(text, v, zone = timeZone)
        val items = r.expenses.map(::item) + r.services.map(::item)
        return ImportPreview(Kind.COSTS.slug, items.sortedByDescending { it.timestamp }, skipped(r.skipped), error = r.error)
    }

    private fun services(text: String, v: Vehicle): ImportPreview {
        val r = ServiceImport.parse(text, v, zone = timeZone)
        return ImportPreview(Kind.SERVICES.slug, r.entries.map(::item).sortedByDescending { it.timestamp }, skipped(r.skipped), error = r.error)
    }

    private fun skipped(n: Int) = if (n == 0) emptyList() else listOf(if (n == 1) "1 Zeile ohne Datum, Bezeichnung oder Betrag übersprungen" else "$n Zeilen ohne Datum, Bezeichnung oder Betrag übersprungen")

    private fun item(e: Expense) = ImportItem(
        "expense:" + e.category, e.vehicleId, e.timestamp, e.title, e.amount, note = e.note,
        duplicate = expenses.firstOrNull { it.vehicleId == e.vehicleId && ImportRules.same(it, e) }?.let(::describe),
    )

    private fun item(s: ServiceEntry) = ImportItem(
        "service:" + s.category, s.vehicleId, s.timestamp, s.title, s.cost, s.odometer, s.workshop, s.note,
        duplicate = services.firstOrNull { it.vehicleId == s.vehicleId && ImportRules.same(it, s) }?.let(::describe),
    )

    // ---------------- Kontoauszug ----------------

    private fun bank(text: String, default: Vehicle): ImportPreview {
        val all = Bank.parse(text, timeZone) ?: return ImportPreview(Kind.BANK.slug, error = "In der Datei fehlen Buchungstag, Betrag oder Verwendungszweck.")
        val debits = all.filter { it.amount < 0 }
        val taken = mutableSetOf<String>()
        // Älteste zuerst abgleichen, damit bei gleichen Beträgen die frühere Buchung den früheren Eintrag bekommt
        val items = debits.sortedBy { it.date }.map { b ->
            val target = BankRules.target(b)
            val v = byPlate(b) ?: default
            val title = when (target) {
                BankRules.REFUEL -> BankRules.brand(b).ifEmpty { b.payee }
                else -> b.payee.ifBlank { b.purpose.take(60) }
            }
            // Nur Buchungen mit Bezug zum Fahrzeug vergleichen – ein gleicher Betrag beim Bäcker sagt nichts
            ImportItem(target, v.id, b.date, title, -b.amount, note = b.purpose, duplicate = if (target.isEmpty()) null else recorded(b, target, taken))
        }.reversed()
        val credits = all.size - debits.size
        return ImportPreview(Kind.BANK.slug, items, listOfNotNull(if (credits == 0) null else if (credits == 1) "1 Gutschrift ausgelassen" else "$credits Gutschriften ausgelassen"), error = if (all.isEmpty()) "Keine Umsätze gefunden." else null)
    }

    private fun byPlate(b: Booking): Vehicle? {
        fun plain(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        val text = plain(b.purpose)
        return vehicles.firstOrNull { v -> plain(v.plate).let { it.length >= 5 && it in text } }
    }

    /**
     * Ist die Buchung schon erfasst? Gleicher Betrag, wenige Tage auseinander – Karten werden erst später abgebucht.
     * Jeder Eintrag deckt nur eine Buchung ([taken]), sonst verschwände die zweite gleich teure Autowäsche.
     */
    private fun recorded(b: Booking, target: String, taken: MutableSet<String>): String? {
        val x = -b.amount
        fun near(ts: Long, amount: Double) = abs(amount - x) < 0.005 && b.date - ts in -2 * DAY..8 * DAY
        fun <T> find(list: List<T>, id: (T) -> String, ts: (T) -> Long, amount: (T) -> Double) =
            list.filter { id(it) !in taken && near(ts(it), amount(it)) }.minByOrNull { abs(b.date - ts(it)) }?.also { taken += id(it) }
        if (target == BankRules.REFUEL) return find(refuels, { it.id }, { it.timestamp }, { it.totalPrice })?.let(::describe)
        return find(expenses, { it.id }, { it.timestamp }, { it.amount })?.let(::describe) ?: find(services, { it.id }, { it.timestamp }, { it.cost })?.let(::describe)
    }

    private fun day(ts: Long) = Instant.ofEpochMilli(ts).atZone(zone).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    private fun describe(r: Refuel) = "Betankung " + day(r.timestamp)
    private fun describe(s: ServiceEntry) = s.title.ifBlank { s.category } + " " + day(s.timestamp)
    private fun describe(e: Expense) = e.title.ifBlank { e.category } + " " + day(e.timestamp)

    companion object {
        private const val DAY = 86_400_000L
        private val TITLES = mapOf(CodeField.FUEL to "Kraftstoff", CodeField.TIRES to "Reifen", CodeField.STYLE to "Fahrweise", CodeField.ROUTE to "Strecke")

        /**
         * Einträge zu den ausgewählten Zeilen, samt Folgen wie in der App: passende Erinnerungen gelten als erledigt,
         * ein höherer Kilometerstand aus dem Service wird übernommen.
         */
        fun build(items: List<ImportItem>, data: SyncData, now: Long): SyncData {
            val own = data.vehicles.filter { !it.deleted }.associateBy { it.id }
            require(items.all { it.vehicleId in own }) { "Unbekanntes Fahrzeug." }
            fun category(i: ImportItem) = i.target.substringAfter(':')
            val refuels = items.filter { it.target == BankRules.REFUEL }.map { requireNotNull(it.refuel) { "Betankungen aus dem Kontoauszug brauchen Menge und Kilometerstand." }.copy(vehicleId = it.vehicleId, updatedAt = now) }
            val services = items.filter { it.target.startsWith("service:") }.map {
                ServiceEntry(vehicleId = it.vehicleId, timestamp = it.timestamp, odometer = it.odometer, title = it.title.ifBlank { category(it) }, category = category(it), cost = it.amount, workshop = it.workshop, note = it.note, updatedAt = now)
            }
            val expenses = items.filter { it.target.startsWith("expense:") }.map {
                Expense(vehicleId = it.vehicleId, timestamp = it.timestamp, category = category(it), title = it.title, amount = it.amount, note = it.note, updatedAt = now)
            }
            require(refuels.size + services.size + expenses.size == items.size) { "Bei einer Zeile fehlt die Zuordnung." }
            val byVehicle = services.groupBy { it.vehicleId }
            return SyncData(
                refuels = refuels, services = services, expenses = expenses,
                reminders = byVehicle.flatMap { (id, list) -> ImportRules.completed(data.reminders.filter { it.vehicleId == id && !it.deleted }, list, now) },
                vehicles = byVehicle.mapNotNull { (id, list) ->
                    val v = own.getValue(id)
                    val top = list.maxOf { it.odometer }
                    val known = v.odometer(data.refuels.filter { it.vehicleId == id && !it.deleted }.maxOfOrNull { it.odometer } ?: 0)
                    if (top > known) v.copy(manualOdometer = top, odoUpdatedAt = now) else null
                },
            )
        }

        /** Macht [saved] ungeschehen: neue Einträge gelöscht, geänderte wieder wie in [before]. */
        fun undo(saved: SyncData, before: SyncData, now: Long): SyncData {
            val vehicles = before.vehicles.associateBy { it.id }
            val reminders = before.reminders.associateBy { it.id }
            return SyncData(
                refuels = saved.refuels.map { it.copy(deleted = true, updatedAt = now) },
                services = saved.services.map { it.copy(deleted = true, updatedAt = now) },
                expenses = saved.expenses.map { it.copy(deleted = true, updatedAt = now) },
                reminders = saved.reminders.mapNotNull { reminders[it.id]?.copy(updatedAt = now) },
                vehicles = saved.vehicles.mapNotNull { s -> vehicles[s.id]?.let { s.copy(manualOdometer = it.manualOdometer, odoUpdatedAt = now) } },
            )
        }
    }
}
