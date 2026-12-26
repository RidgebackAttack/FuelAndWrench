package de.spritbuch.app

import androidx.room.withTransaction

/** Der Bestand dieses Geräts aus Sicht des Abgleichs: Datenbank und Vorlagen für Erinnerungen. */
class SyncStore(private val db: AppDatabase, private val prefs: Prefs) {
    /** So viele Einträge kamen vom Server dazu. */
    var taken = 0
        private set
    /** So viele alte Löschvermerke sind endgültig entfernt. */
    var purged = 0
        private set

    /** Alles, was auf dem Gerät gespeichert ist, auch Gelöschtes. */
    suspend fun all() = SyncData(
        vehicles = db.vehicles().getAllRaw(),
        refuels = db.refuels().getAllRaw(),
        reminders = db.reminders().getAllRaw(),
        services = db.services().getAllRaw(),
        tireSets = db.tireSets().getAllRaw(),
        expenses = db.expenses().getAllRaw(),
        trips = db.trips().getAllRaw(),
        reminderTemplates = templates(),
        templatesUpdatedAt = prefs.templatesUpdatedAt,
    )

    /** Löschvermerke von vor [cutoff] endgültig entfernen. */
    suspend fun purge(cutoff: Long) { purged = db.withTransaction { Purge.local(db, cutoff) } }

    /**
     * Einträge vom Server übernehmen; liefert den Bestand danach. Löschvermerke von vor [cutoff] fallen in derselben Transaktion weg.
     * [remoteWinsTies]: Garage entscheidet bei gleichem Zeitstempel, sonst würde das Gerät den Eintrag immer wieder senden.
     */
    suspend fun take(r: SyncData, cutoff: Long? = null, remoteWinsTies: Boolean = false): SyncData {
        takeTemplates(r)
        val templates = templates()
        val templatesUpdatedAt = prefs.templatesUpdatedAt
        return db.withTransaction {
            cutoff?.let { purged = Purge.local(db, it) }
            merge(r, remoteWinsTies)
        }.copy(reminderTemplates = templates, templatesUpdatedAt = templatesUpdatedAt)
    }

    private suspend fun merge(r: SyncData, remoteWinsTies: Boolean) = SyncData(
        vehicles = mergeVehicles(db.vehicles().getAllRaw(), r.vehicles) { db.vehicles().upsert(it); taken++ },
        refuels = mergeInto(db.refuels().getAllRaw(), r.refuels, { it.id }, { it.updatedAt }, remoteWinsTies) { db.refuels().upsert(it) },
        reminders = mergeInto(db.reminders().getAllRaw(), r.reminders, { it.id }, { it.updatedAt }, remoteWinsTies) { db.reminders().upsert(it) },
        services = mergeInto(db.services().getAllRaw(), r.services, { it.id }, { it.updatedAt }, remoteWinsTies) { db.services().upsert(it) },
        tireSets = mergeInto(db.tireSets().getAllRaw(), r.tireSets, { it.id }, { it.updatedAt }, remoteWinsTies) { db.tireSets().upsert(it) },
        expenses = mergeInto(db.expenses().getAllRaw(), r.expenses, { it.id }, { it.updatedAt }, remoteWinsTies) { db.expenses().upsert(it) },
        trips = mergeInto(db.trips().getAllRaw(), r.trips, { it.id }, { it.updatedAt }, remoteWinsTies) { db.trips().upsert(it) },
    )

    private fun templates() = prefs.reminderTemplates.map { TemplateItem(it.title, it.km, it.months) }

    /** Vorlagen für Standard-Erinnerungen: die zuletzt geänderte Liste gewinnt. */
    private fun takeTemplates(r: SyncData) {
        if (r.templatesUpdatedAt > prefs.templatesUpdatedAt) {
            prefs.setTemplatesFromSync(r.reminderTemplates.map { ReminderTemplate(it.title, it.km, it.months) }, r.templatesUpdatedAt)
        }
    }

    private suspend fun <T> mergeInto(
        local: List<T>, remote: List<T>,
        id: (T) -> String, ts: (T) -> Long, remoteWinsTies: Boolean,
        write: suspend (T) -> Unit,
    ): List<T> {
        val (merged, changed) = mergeRecords(local, remote, id, ts, remoteWinsTies)
        for (item in changed) write(item)
        taken += changed.size
        return merged
    }
}
