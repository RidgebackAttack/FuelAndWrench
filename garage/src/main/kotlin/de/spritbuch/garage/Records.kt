package de.spritbuch.garage

import de.spritbuch.app.Expense
import de.spritbuch.app.Refuel
import de.spritbuch.app.Reminder
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.SyncResponse
import de.spritbuch.app.TemplateItem
import de.spritbuch.app.TireSet
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import de.spritbuch.app.filterRecords
import de.spritbuch.app.mergeRecords
import de.spritbuch.app.mergeVehicles
import de.spritbuch.app.withoutTombstonesBefore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.sql.Connection

/**
 * Datenbestand je Konto. Jeder Datensatz liegt als JSON in `records`; beim Speichern gelten genau
 * dieselben Regeln wie beim Nextcloud-Abgleich der App ([mergeRecords], [mergeVehicles] aus `shared`).
 */
class Records(private val db: Db) {

    /**
     * Übernimmt die Änderungen eines Geräts und liefert alles, was es noch nicht kennt: Neues seit seinem letzten
     * Stand und zu jedem gesendeten Eintrag die hiesige Fassung, falls sie eine andere ist.
     */
    fun sync(userId: String, req: SyncRequest): SyncResponse = db.tx { c ->
        val reset = req.since > currentSeq(c, userId)
        val seq = apply(c, userId, req.changes)
        val sent = HashMap<String, Any>()
        req.changes.filterRecords { key, record -> sent[key] = record; false }
        val newer = changesSince(c, userId, if (reset) 0 else req.since).filterRecords { key, record -> sent[key] != record }
        // Unterlegene Einträge, deren gültige Fassung das Gerät eigentlich schon haben müsste (z. B. nach einer alten Sicherung)
        val returned = HashSet<String>()
        newer.filterRecords { key, _ -> returned += key; false }
        val kept = if (sent.isEmpty()) SyncData() else
            changesSince(c, userId, 0).filterRecords { key, record -> key in sent && key !in returned && sent[key] != record }
        SyncResponse(
            seq,
            newer.copy(
                vehicles = newer.vehicles + kept.vehicles, refuels = newer.refuels + kept.refuels, reminders = newer.reminders + kept.reminders,
                services = newer.services + kept.services, tireSets = newer.tireSets + kept.tireSets,
                expenses = newer.expenses + kept.expenses, trips = newer.trips + kept.trips,
            ),
            userId, reset,
        )
    }

    /**
     * Für den Nextcloud-Abgleich: Stand aus der Datei übernehmen, alte Löschvermerke entfernen und den
     * vollständigen Bestand liefern, der danach wieder in die Datei geht.
     */
    fun mergeFull(userId: String, remote: SyncData, cutoff: Long): SyncData = db.tx { c ->
        apply(c, userId, remote)
        purge(c, userId, cutoff)
        changesSince(c, userId, 0)
    }

    /** Änderungen aus der Weboberfläche übernehmen (gleiche Regeln wie ein Gerät). */
    fun save(userId: String, changes: SyncData): Long = db.tx { c -> apply(c, userId, changes) }

    /** Löschvermerke entfernen, die älter als [cutoff] sind (wie in der App nach einem Jahr). */
    fun purge(userId: String, cutoff: Long): Int = db.tx { c -> purge(c, userId, cutoff) }

    private fun purge(c: Connection, userId: String, cutoff: Long): Int {
        val all = changesSince(c, userId, 0)
        val keep = all.withoutTombstonesBefore(cutoff)
        fun <T> drop(k: Kind<T>, before: List<T>, after: List<T>): Int {
            val gone = before.map(k.id).toSet() - after.map(k.id).toSet()
            gone.forEach { c.update("DELETE FROM records WHERE user_id = ? AND kind = ? AND id = ?", userId, k.name, it) }
            return gone.size
        }
        return drop(VEHICLES, all.vehicles, keep.vehicles) + drop(REFUELS, all.refuels, keep.refuels) +
            drop(REMINDERS, all.reminders, keep.reminders) + drop(SERVICES, all.services, keep.services) +
            drop(TIRE_SETS, all.tireSets, keep.tireSets) + drop(EXPENSES, all.expenses, keep.expenses) +
            drop(TRIPS, all.trips, keep.trips)
    }

    /** Änderungen nach den Regeln aus `shared` übernehmen; liefert den neuen Stand des Änderungszählers. */
    private fun apply(c: Connection, userId: String, ch: SyncData): Long {
        // Konto sperren: Abgleiche desselben Kontos laufen nacheinander, der Zähler bleibt eindeutig
        var seq = c.query("SELECT seq FROM users WHERE id = ? FOR UPDATE", userId) { it.next(); it.getLong(1) }
        val start = seq
        fun save(kind: String, id: String, updatedAt: Long, data: String) {
            seq++
            val n = c.update("UPDATE records SET updated_at = ?, seq = ?, data = ? WHERE user_id = ? AND kind = ? AND id = ?", updatedAt, seq, data, userId, kind, id)
            if (n == 0) c.update("INSERT INTO records (user_id, kind, id, updated_at, seq, data) VALUES (?, ?, ?, ?, ?, ?)", userId, kind, id, updatedAt, seq, data)
        }
        fun <T> merge(k: Kind<T>, incoming: List<T>) {
            if (incoming.isEmpty()) return
            val (_, changed) = mergeRecords(load(c, userId, k), incoming, k.id, k.ts)
            changed.forEach { save(k.name, k.id(it), k.ts(it), json.encodeToString(k.serializer, it)) }
        }
        if (ch.vehicles.isNotEmpty()) {
            // Fahrzeuge in Teilen (Steckbrief, Dokumente, Fotos …) zusammenführen – wie in der App
            runBlocking {
                mergeVehicles(load(c, userId, VEHICLES), ch.vehicles) { v ->
                    save(VEHICLES.name, v.id, v.updatedAt, json.encodeToString(Vehicle.serializer(), v))
                }
            }
        }
        merge(REFUELS, ch.refuels)
        merge(REMINDERS, ch.reminders)
        merge(SERVICES, ch.services)
        merge(TIRE_SETS, ch.tireSets)
        merge(EXPENSES, ch.expenses)
        merge(TRIPS, ch.trips)
        // Auch die unveränderten Standard-Vorlagen (Zeitstempel 0) aufheben, sonst weicht der Bestand dauerhaft vom Gerät ab
        if (ch.templatesUpdatedAt > 0 || ch.reminderTemplates.isNotEmpty()) {
            val storedTs = c.query("SELECT updated_at FROM records WHERE user_id = ? AND kind = ? AND id = ?", userId, TEMPLATES, TEMPLATES) {
                if (it.next()) it.getLong(1) else -1L
            }
            if (ch.templatesUpdatedAt > storedTs) save(TEMPLATES, TEMPLATES, ch.templatesUpdatedAt, json.encodeToString(templateList, ch.reminderTemplates))
        }
        if (seq != start) c.update("UPDATE users SET seq = ? WHERE id = ?", seq, userId)
        return seq
    }

    /** Änderungszähler des Kontos: steigt mit jedem gespeicherten Datensatz. */
    fun seq(userId: String): Long = db.tx { c -> currentSeq(c, userId) }

    private fun currentSeq(c: Connection, userId: String): Long =
        c.query("SELECT seq FROM users WHERE id = ?", userId) { it.next(); it.getLong(1) }

    /** Gesamter Bestand eines Kontos (z. B. für die Weboberfläche). */
    fun all(userId: String): SyncData = db.tx { c -> changesSince(c, userId, 0) }

    private fun changesSince(c: Connection, userId: String, since: Long): SyncData {
        val rows = c.list("SELECT kind, data, updated_at FROM records WHERE user_id = ? AND seq > ?", userId, since) {
            Triple(it.getString(1), it.getString(2), it.getLong(3))
        }
        fun <T> of(k: Kind<T>) = rows.filter { it.first == k.name }.map { json.decodeFromString(k.serializer, it.second) }
        val tpl = rows.firstOrNull { it.first == TEMPLATES }
        return SyncData(
            vehicles = of(VEHICLES),
            refuels = of(REFUELS),
            reminders = of(REMINDERS),
            services = of(SERVICES),
            tireSets = of(TIRE_SETS),
            expenses = of(EXPENSES),
            trips = of(TRIPS),
            reminderTemplates = tpl?.let { json.decodeFromString(templateList, it.second) } ?: emptyList(),
            templatesUpdatedAt = tpl?.third ?: 0,
        )
    }

    private fun <T> load(c: Connection, userId: String, k: Kind<T>): List<T> =
        c.list("SELECT data FROM records WHERE user_id = ? AND kind = ?", userId, k.name) { json.decodeFromString(k.serializer, it.getString(1)) }

    /** Eine Art von Datensatz: Name in der Tabelle, Kennung, Änderungszeit, JSON-Form. */
    private class Kind<T>(val name: String, val serializer: KSerializer<T>, val id: (T) -> String, val ts: (T) -> Long)

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val templateList = ListSerializer(TemplateItem.serializer())
        private const val TEMPLATES = "templates"
        private val VEHICLES = Kind("vehicle", Vehicle.serializer(), { it.id }, { it.updatedAt })
        private val REFUELS = Kind("refuel", Refuel.serializer(), { it.id }, { it.updatedAt })
        private val REMINDERS = Kind("reminder", Reminder.serializer(), { it.id }, { it.updatedAt })
        private val SERVICES = Kind("service", ServiceEntry.serializer(), { it.id }, { it.updatedAt })
        private val TIRE_SETS = Kind("tireSet", TireSet.serializer(), { it.id }, { it.updatedAt })
        private val EXPENSES = Kind("expense", Expense.serializer(), { it.id }, { it.updatedAt })
        private val TRIPS = Kind("trip", Trip.serializer(), { it.id }, { it.updatedAt })
    }
}
