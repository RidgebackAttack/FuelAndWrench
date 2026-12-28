package de.spritbuch.app

import kotlinx.serialization.Serializable

// Abgleich: Datenformat der gemeinsamen Datei und die Regeln zum Zusammenführen.
// App (Nextcloud-Abgleich) und Garage-Server nutzen genau diesen Code.

@Serializable
data class SyncData(
    val format: Int = 1,
    val vehicles: List<Vehicle> = emptyList(),
    val refuels: List<Refuel> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val services: List<ServiceEntry> = emptyList(),
    val tireSets: List<TireSet> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val trips: List<Trip> = emptyList(),
    val reminderTemplates: List<TemplateItem> = emptyList(),
    val templatesUpdatedAt: Long = 0,
)

@Serializable
data class TemplateItem(val title: String, val km: Int, val months: Int = 0)

// ---------------------------------------------------------------------------------------------
// Fahrzeug in Teilen zusammenführen
// ---------------------------------------------------------------------------------------------

/** Ein Teil des Fahrzeugs mit eigenem Zeitstempel (Steckbrief, Dokumente, Fotos …). */
private class VehiclePart(
    val ts: (Vehicle) -> Long,
    val content: (Vehicle) -> Any,
    /** Inhalt samt Zeitstempel aus `from` übernehmen. */
    val take: (Vehicle, Vehicle) -> Vehicle,
    val stamp: (Vehicle, Long) -> Vehicle,
)

private val vehicleParts = listOf(
    VehiclePart(
        { it.specsUpdatedAt }, { it.specs },
        { v, f -> v.copy(specs = f.specs, specsUpdatedAt = f.specsUpdatedAt) }, { v, t -> v.copy(specsUpdatedAt = t) },
    ),
    VehiclePart(
        { it.docsUpdatedAt }, { it.documents },
        { v, f -> v.copy(documents = f.documents, docsUpdatedAt = f.docsUpdatedAt) }, { v, t -> v.copy(docsUpdatedAt = t) },
    ),
    VehiclePart(
        { it.photosUpdatedAt }, { listOf(it.photoVersion, it.photoThumbPos, it.photoLargePos, it.extraPhotos, it.photoOrder) },
        { v, f ->
            v.copy(
                photoVersion = f.photoVersion, photoThumbPos = f.photoThumbPos, photoLargePos = f.photoLargePos,
                extraPhotos = f.extraPhotos, photoOrder = f.photoOrder, photosUpdatedAt = f.photosUpdatedAt,
            )
        },
        { v, t -> v.copy(photosUpdatedAt = t) },
    ),
    VehiclePart(
        { it.odoUpdatedAt }, { it.manualOdometer },
        { v, f -> v.copy(manualOdometer = f.manualOdometer, odoUpdatedAt = f.odoUpdatedAt) }, { v, t -> v.copy(odoUpdatedAt = t) },
    ),
    VehiclePart(
        { it.tireDoneUpdatedAt }, { it.tireSeasonDone },
        { v, f -> v.copy(tireSeasonDone = f.tireSeasonDone, tireDoneUpdatedAt = f.tireDoneUpdatedAt) }, { v, t -> v.copy(tireDoneUpdatedAt = t) },
    ),
    VehiclePart(
        { it.positionUpdatedAt }, { it.position },
        { v, f -> v.copy(position = f.position, positionUpdatedAt = f.positionUpdatedAt) }, { v, t -> v.copy(positionUpdatedAt = t) },
    ),
)

/**
 * Teile (Steckbrief, Dokumente, Fotos, Kilometerstand, Reifen erledigt, Platz in der Liste) aus der Fassung mit dem jeweils
 * neueren eigenen Zeitstempel übernehmen, alles andere aus [base]. Bei Gleichstand bleibt [base].
 */
fun mergeVehicleParts(base: Vehicle, other: Vehicle): Vehicle =
    vehicleParts.fold(base) { v, p -> if (p.ts(other) > p.ts(v)) p.take(v, other) else v }

/**
 * Beim Speichern: geänderte Teile bekommen den Zeitstempel [t]. Kommt [v] aus einem Formular mit
 * veraltetem Stand (der Sync hat den Teil inzwischen geändert), bleibt der neuere Stand aus [old].
 */
fun stampVehicleParts(v: Vehicle, old: Vehicle?, t: Long): Vehicle {
    val empty = Vehicle(id = v.id)
    return vehicleParts.fold(v) { x, p ->
        when {
            old == null -> if (p.content(x) != p.content(empty)) p.stamp(x, t) else x
            p.ts(x) < p.ts(old) -> p.take(x, old)
            p.content(x) != p.content(old) -> p.stamp(x, t)
            else -> x
        }
    }
}

/**
 * Einen früheren Stand zurückholen: Einträge aus [stand], die in [current] fehlen, gelöscht oder anders sind, bekommen
 * den Zeitstempel [t] und setzen sich damit auf allen Geräten durch. Seitdem Dazugekommenes bleibt unberührt.
 */
fun bringBack(stand: SyncData, current: SyncData, t: Long): SyncData {
    fun <T> pick(old: List<T>, now: List<T>, id: (T) -> String, deleted: (T) -> Boolean, stamp: (T, Long) -> T): List<T> {
        val have = now.associateBy(id)
        return old.filter { x -> !deleted(x) && have[id(x)]?.let { stamp(it, 0) == stamp(x, 0) } != true }.map { stamp(it, t) }
    }
    fun stamp(v: Vehicle, at: Long) = vehicleParts.fold(v.copy(updatedAt = at)) { x, p -> p.stamp(x, at) }
    // Der Kilometerstand geht nie zurück
    val odometer = current.vehicles.associate { it.id to it.manualOdometer }
    val vehicles = stand.vehicles.map { it.copy(manualOdometer = maxOf(it.manualOdometer, odometer[it.id] ?: 0)) }
    return SyncData(
        vehicles = pick(vehicles, current.vehicles, { it.id }, { it.deleted }, ::stamp),
        refuels = pick(stand.refuels, current.refuels, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
        reminders = pick(stand.reminders, current.reminders, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
        services = pick(stand.services, current.services, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
        tireSets = pick(stand.tireSets, current.tireSets, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
        expenses = pick(stand.expenses, current.expenses, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
        trips = pick(stand.trips, current.trips, { it.id }, { it.deleted }) { x, at -> x.copy(updatedAt = at) },
    )
}

/**
 * Fahrzeuge zusammenführen: das Fahrzeug selbst nach updatedAt (Gleichstand: Server), Steckbrief und
 * Dokumente getrennt nach ihren eigenen Zeitstempeln. Liefert den zusammengeführten Stand; geänderte
 * lokale Datensätze werden über [write] gespeichert.
 */
suspend fun mergeVehicles(local: List<Vehicle>, remote: List<Vehicle>, write: suspend (Vehicle) -> Unit): List<Vehicle> {
    val result = local.associateBy { it.id }.toMutableMap()
    for (r in remote) {
        val l = result[r.id]
        val m = if (l == null) r else if (l.updatedAt > r.updatedAt) mergeVehicleParts(l, r) else mergeVehicleParts(r, l)
        if (m != l) {
            result[r.id] = m
            write(m)
        }
    }
    return result.values.toList()
}

/**
 * Führt zwei Datenstände zusammen: je Datensatz gewinnt die neuere Änderung (updatedAt).
 * Gelöschte Einträge sind nur markiert und setzen sich so ebenfalls durch.
 * Liefert den zusammengeführten Stand und die Einträge, die lokal übernommen werden müssen.
 * [remoteWinsTies]: Bei gleichem Zeitstempel und anderem Inhalt gilt die Gegenseite (sonst die eigene Fassung).
 */
fun <T> mergeRecords(
    local: List<T>, remote: List<T>, id: (T) -> String, ts: (T) -> Long, remoteWinsTies: Boolean = false,
): Pair<List<T>, List<T>> {
    val result = local.associateBy(id).toMutableMap()
    val changed = mutableListOf<T>()
    for (item in remote) {
        val l = result[id(item)]
        if (l == null || ts(item) > ts(l) || (remoteWinsTies && ts(item) == ts(l) && item != l)) {
            result[id(item)] = item
            changed += item
        }
    }
    return result.values.toList() to changed
}

/** So lange bleiben gelöschte Einträge als Löschvermerk erhalten, damit alle Geräte die Löschung mitbekommen. */
const val TOMBSTONE_KEEP_MS = 365L * 24 * 60 * 60 * 1000

/** Löschvermerke entfernen, die älter als [cutoff] sind. */
fun SyncData.withoutTombstonesBefore(cutoff: Long): SyncData = copy(
    vehicles = vehicles.filterNot { it.deleted && it.updatedAt < cutoff },
    refuels = refuels.filterNot { it.deleted && it.updatedAt < cutoff },
    reminders = reminders.filterNot { it.deleted && it.updatedAt < cutoff },
    services = services.filterNot { it.deleted && it.updatedAt < cutoff },
    tireSets = tireSets.filterNot { it.deleted && it.updatedAt < cutoff },
    expenses = expenses.filterNot { it.deleted && it.updatedAt < cutoff },
    trips = trips.filterNot { it.deleted && it.updatedAt < cutoff },
)

/** Keine Datensätze und keine Vorlagen – z. B. eine Abfrage ohne eigene Änderungen. */
fun SyncData.isEmpty(): Boolean =
    vehicles.isEmpty() && refuels.isEmpty() && reminders.isEmpty() && services.isEmpty() &&
        tireSets.isEmpty() && expenses.isEmpty() && trips.isEmpty() && templatesUpdatedAt == 0L
