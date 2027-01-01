package de.spritbuch.app

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Context.repo: Repository get() = (applicationContext as App).repo

class Repository(
    private val ctx: Context,
    val db: AppDatabase,
    /** Lebt so lange wie die App; ein Fehler in einer Aufgabe beendet nicht die anderen. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    /** In der gewählten Reihenfolge, Archivierte zuletzt. */
    val vehicles: Flow<List<Vehicle>> = db.vehicles().observeAll().map { it.inOrder() }
    val allRefuels: Flow<List<Refuel>> = db.refuels().observeAll()
    val allReminders: Flow<List<Reminder>> = db.reminders().observeAll()

    fun vehicle(id: String) = db.vehicles().observe(id)
    fun refuels(vehicleId: String) = db.refuels().observeForVehicle(vehicleId)
    fun reminders(vehicleId: String) = db.reminders().observeForVehicle(vehicleId)
    fun services(vehicleId: String) = db.services().observeForVehicle(vehicleId)
    fun tireSets(vehicleId: String) = db.tireSets().observeForVehicle(vehicleId)
    fun expenses(vehicleId: String) = db.expenses().observeForVehicle(vehicleId)
    fun trips(vehicleId: String) = db.trips().observeForVehicle(vehicleId)

    suspend fun saveTrip(t: Trip) {
        db.trips().upsert(t.copy(updatedAt = now()))
        changed()
    }

    /**
     * Letzte Fahrt vor [start]. Ist mit [km] wieder ein echter Kilometerstand gelesen, werden zuvor geschätzte Fahrten
     * daran angepasst.
     */
    suspend fun tripBefore(vehicleId: String, start: Long, v: Vehicle?, km: Int?): Trip? {
        suspend fun earlier() = db.trips().forVehicle(vehicleId).filter { it.startTime < start }
        val fixed = if (km == null) emptyList() else TripKm.settle(earlier(), km.toUnitOf(v), now())
        fixed.forEach { db.trips().upsert(it) }
        if (fixed.isNotEmpty()) DebugLog.info("Fahrtenbuch: geschätzte Kilometer von ${fixed.size} Fahrt(en) berichtigt")
        return earlier().maxByOrNull { it.startTime }
    }

    /** Zeitlich vorige Fahrt desselben Fahrzeugs. */
    suspend fun previousTrip(t: Trip): Trip? =
        db.trips().forVehicle(t.vehicleId).filter { it.id != t.id && it.startTime < t.startTime }.maxByOrNull { it.startTime }

    /**
     * Zwei aufeinanderfolgende Fahrten zu einer vereinen: Beginn/Start von [a], Ende/Ziel von [b], Strecke
     * aneinandergesetzt, Lücke als Pause. Neue Kennung, damit andere Geräte die neue Strecke sicher abholen.
     */
    suspend fun mergeTrips(a: Trip, b: Trip): Trip {
        val (first, second) = if (a.startTime <= b.startTime) a to b else b to a
        val pts = (Route.load(ctx, first.id).orEmpty()) + (Route.load(ctx, second.id).orEmpty())
        val merged = mergedTrip(first, second, hasRoute = pts.size >= 2)
        if (merged.route) Route.save(ctx, merged.id, pts, Route.engine(ctx, first.id) + Route.engine(ctx, second.id))
        replaceTrips(listOf(first, second), listOf(merged))
        return merged
    }

    /** Fahrt [id] aufteilen ([TripSplit]); Strecke und Motorwerte gehen an die jeweilige neue Fahrt. */
    suspend fun splitTrip(id: String, parts: TripSplit.Parts) {
        val whole = db.trips().get(id)?.takeIf { !it.deleted } ?: return
        val engine = Route.engine(ctx, id)
        val new = listOf(parts.first, parts.second)
        new.forEach { Route.save(ctx, it.trip.id, it.track, it.engine(engine)) }
        replaceTrips(listOf(whole), new.map { it.trip })
    }

    /** Fahrten samt ihren Strecken durch andere ersetzen, deren Strecken schon gespeichert sind. */
    private suspend fun replaceTrips(old: List<Trip>, new: List<Trip>) {
        val t = now()
        db.withTransaction {
            new.forEach { db.trips().upsert(it.copy(updatedAt = t)) }
            old.forEach { db.trips().upsert(it.copy(deleted = true, updatedAt = t)) }
        }
        old.forEach { Route.delete(ctx, it.id); RouteThumbs.delete(ctx, it.id) }
        changed()
    }

    /** Neue Fahrt nach kurzer Pause an die vorige anhängen (Einstellung „Pausen gehören zur Fahrt bis …“). */
    suspend fun autoMergeTrip(t: Trip, maxPauseMin: Int): Trip {
        if (maxPauseMin <= 0) return t
        val prev = previousTrip(t) ?: return t
        val gap = t.startTime - prev.endTime
        // Nur echte Fortsetzung: kurze Pause und der Kilometerstand passt
        if (gap < 0 || gap > maxPauseMin * 60_000L || t.startKm + 1 < prev.endKm) return t
        DebugLog.info("Fahrtenbuch: an vorige Fahrt angehängt (${gap / 60_000} min Pause)")
        return mergeTrips(prev, t)
    }

    suspend fun deleteTrip(id: String) {
        db.trips().get(id)?.let { db.trips().upsert(it.copy(deleted = true, updatedAt = now())) }
        Route.delete(ctx, id)
        RouteThumbs.delete(ctx, id)
        changed()
    }
    /** Mehrere Fahrten auf einmal löschen (Auswahl im Fahrtenbuch). */
    suspend fun deleteTrips(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val t = now()
        db.withTransaction {
            ids.forEach { id -> db.trips().get(id)?.let { db.trips().upsert(it.copy(deleted = true, updatedAt = t)) } }
        }
        withContext(Dispatchers.IO) { ids.forEach { Route.delete(ctx, it); RouteThumbs.delete(ctx, it) } }
        changed()
    }
    suspend fun getExpense(id: String) = db.expenses().get(id)

    suspend fun saveExpense(e: Expense) {
        db.expenses().upsert(e.copy(updatedAt = now()))
        changed()
    }

    suspend fun deleteExpense(id: String) {
        db.expenses().get(id)?.let { db.expenses().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }
    suspend fun getTireSet(id: String) = db.tireSets().get(id)

    suspend fun saveTireSet(t: TireSet) {
        db.tireSets().upsert(t.copy(updatedAt = now()))
        changed()
    }

    suspend fun deleteTireSet(id: String) {
        db.tireSets().get(id)?.let { db.tireSets().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }

    /** Aktuell montierter Radsatz nach dem letzten Radwechsel. */
    suspend fun mountedTireSetId(vehicleId: String): String? = mountedSetId(db.services().forVehicle(vehicleId))
    suspend fun getService(id: String) = db.services().get(id)

    /**
     * Speichert einen Service-Eintrag samt allem, was er nach sich zieht ([ServiceRules]): erledigte Erinnerungen,
     * Kilometerstand, nächste HU. Liefert deren neue Fälligkeit oder null.
     */
    suspend fun saveService(s: ServiceEntry): Long? {
        val v = db.vehicles().get(s.vehicleId)
        val effects = ServiceRules.after(
            s, v, db.services().forVehicle(s.vehicleId), db.reminders().forVehicleRaw(s.vehicleId),
            v?.odometer(db.refuels().maxOdometer(s.vehicleId) ?: 0) ?: 0, str(R.string.hu_title), str(R.string.retorque_title),
        )
        db.withTransaction {
            db.services().upsert(s.copy(updatedAt = now()))
            effects.reminders.forEach { db.reminders().upsert(it) }
        }
        effects.odometer?.let { setManualOdometer(s.vehicleId, it) }
        ReminderChecker.check(ctx, s.vehicleId)
        changed()
        return effects.huDue
    }

    /**
     * TÜV-Berichte gehören seit 1.12 zum Service (Kategorie HU/TÜV): ältere Berichte aus den Dokumenten
     * werden zu Service-Einträgen. Feste Kennung je Bericht, damit mehrere Geräte keine Doppel anlegen;
     * läuft beim Start und nach dem Sync (Berichte von Geräten mit älterer Version).
     */
    suspend fun convertInspectionDocs() {
        var any = false
        db.withTransaction {
            for (v in db.vehicles().getAllRaw()) {
                if (v.deleted) continue
                val docs = VehicleDoc.parseList(v.documents)
                val reports = docs.filter { it.type == VehicleDoc.TYPE_INSPECTION }
                if (reports.isEmpty()) continue
                val t = now()
                for (d in reports) {
                    val id = "doc-" + d.id
                    if (db.services().get(id) != null) continue
                    db.services().upsert(
                        ServiceEntry(
                            id = id, vehicleId = v.id, timestamp = d.date ?: t, category = HU_CATEGORY,
                            title = str(R.string.hu_title), note = d.title, attachments = d.files.joinToString("|"), updatedAt = t,
                        ),
                    )
                }
                db.vehicles().upsert(v.copy(documents = VehicleDoc.encodeList(docs - reports.toSet()), docsUpdatedAt = t, updatedAt = t))
                any = true
            }
        }
        if (any) changed()
    }

    /** Kosten importieren; gleiche Kategorie, gleicher Tag und gleicher Betrag gilt als Duplikat. */
    suspend fun importExpenses(vehicleId: String, items: List<Expense>): Pair<Int, Int> {
        var added = 0
        var dups = 0
        val t = now()
        db.withTransaction {
            val existing = db.expenses().forVehicle(vehicleId).toMutableList()
            for (e in items) {
                if (existing.any { ImportRules.same(it, e) }) { dups++; continue }
                val n = e.copy(vehicleId = vehicleId, updatedAt = t)
                db.expenses().upsert(n)
                existing += n
                added++
            }
        }
        if (added > 0) changed()
        return added to dups
    }

    /**
     * Importiert Service-Einträge (Duplikate: gleicher km-Stand und Titel werden übersprungen).
     * Erinnerungen, deren Name im Titel oder in der Notiz vorkommt (z. B. „Ölwechsel“), werden
     * auf den höchsten passenden km-Stand als erledigt gesetzt.
     */
    suspend fun importServices(vehicleId: String, items: List<ServiceEntry>): Pair<Int, Int> {
        var added = 0
        var dups = 0
        val t = now()
        db.withTransaction {
            val existing = db.services().forVehicle(vehicleId)
            val imported = mutableListOf<ServiceEntry>()
            for (s in items) {
                if (existing.any { ImportRules.same(it, s) }) { dups++; continue }
                val e = s.copy(vehicleId = vehicleId, updatedAt = t)
                db.services().upsert(e)
                imported += e
                added++
            }
            ImportRules.completed(db.reminders().forVehicle(vehicleId), imported, t).forEach { db.reminders().upsert(it) }
        }
        if (added > 0) {
            db.vehicles().get(vehicleId)?.let { v -> raiseOdometer(v, items.maxOf { it.odometer }) }
            ReminderChecker.check(ctx, vehicleId)
            changed()
        }
        return added to dups
    }

    /**
     * Repariert einmalig Daten aus älteren Spritmonitor-Importen:
     * - Zahlencodes bei Kraftstoff, Reifen, Fahrweise, Strecke → Klartext
     * - als Gesamtbetrag eingetragene Literpreise (z. B. 2,17 € für 65 l) → Gesamtbetrag
     */
    suspend fun repairImportedData() {
        val prefs = ctx.applicationContext.getSharedPreferences("spritbuch", Context.MODE_PRIVATE)
        if (prefs.getBoolean("repair_v1_done", false)) return
        val t = now()
        db.withTransaction {
            val vehicles = db.vehicles().getAllRaw().associateBy { it.id }
            for (r in db.refuels().getAllRaw()) {
                if (r.deleted) continue
                val v = vehicles[r.vehicleId] ?: continue
                fun isCode(s: String) = s.isNotEmpty() && s.all { it.isDigit() }
                val fuel = if (isCode(r.fuelType)) {
                    if (r.fuelType in setOf("1", "4") && v.defaultFuelType.contains("Diesel")) "Diesel" else v.defaultFuelType
                } else r.fuelType
                val tires = if (isCode(r.tireType)) {
                    when (r.tireType) { "1" -> "Sommerreifen"; "2" -> "Winterreifen"; "3" -> "Ganzjahresreifen"; else -> "" }
                } else r.tireType
                val style = if (isCode(r.drivingStyle)) {
                    when (r.drivingStyle) { "1" -> "Sparsam"; "2" -> "Normal"; "3" -> "Sportlich"; else -> "" }
                } else r.drivingStyle
                val route = if (isCode(r.routeType)) CsvImport.routeFromBits(r.routeType.toInt()) else r.routeType
                val total = if (r.totalPrice > 0 && r.amount >= 5 && r.totalPrice / r.amount < 0.3 && r.totalPrice in 0.5..5.0) {
                    r.totalPrice * r.amount
                } else r.totalPrice
                val fixed = r.copy(fuelType = fuel, tireType = tires, drivingStyle = style, routeType = route, totalPrice = total)
                if (fixed != r) db.refuels().upsert(fixed.copy(updatedAt = t))
            }
        }
        prefs.edit { putBoolean("repair_v1_done", true) }
        changed()
    }

    suspend fun deleteService(id: String) {
        db.services().get(id)?.let { db.services().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }

    /** Erinnerung als erledigt markieren und dabei einen Service-Eintrag anlegen. */
    suspend fun completeReminder(r: Reminder, odometer: Int) {
        val (entry, done) = ServiceRules.complete(r, db.reminders().forVehicle(r.vehicleId), odometer)
        saveService(entry)
        db.reminders().upsert(done)
        changed()
    }

    suspend fun getVehicle(id: String) = db.vehicles().get(id)
    suspend fun getRefuel(id: String) = db.refuels().get(id)
    suspend fun getReminder(id: String) = db.reminders().get(id)
    suspend fun lastRefuel(vehicleId: String) = db.refuels().last(vehicleId)

    suspend fun currentOdometer(vehicleId: String): Int {
        val v = db.vehicles().get(vehicleId) ?: return 0
        return v.odometer(db.refuels().maxOdometer(vehicleId) ?: 0, obdOdometer(v))
    }

    /** Kilometerstand mit dem Zeitpunkt, zu dem er festgestellt wurde. */
    data class KnownOdometer(val km: Int, val at: Long) {
        /** Seitdem kann das Fahrzeug bewegt worden sein, ohne dass der Stand hier angekommen ist. */
        val old: Boolean get() = System.currentTimeMillis() - at > 3 * 60 * 60_000L
    }

    /**
     * Zuletzt festgestellter Stand: per OBD gelesen, abgeglichen oder von Hand eingetragen. Null, wenn die letzte
     * Betankung höher liegt – dann ist über die Strecke seitdem nichts bekannt.
     */
    suspend fun knownOdometer(vehicleId: String): KnownOdometer? {
        val v = db.vehicles().get(vehicleId) ?: return null
        return listOf(
            KnownOdometer(v.manualOdometer, if (v.odoUpdatedAt > 0) v.odoUpdatedAt else v.updatedAt),
            KnownOdometer(obdOdometer(v), ObdPrefs.lastAt(ctx, v.id)),
        ).filter { it.km > 0 && it.km >= (db.refuels().maxOdometer(vehicleId) ?: 0) }.maxWithOrNull(compareBy({ it.km }, { it.at }))
    }

    /**
     * Vorne und hinten eines Radsatzes tauschen (ohne neue Reifen): Service-Eintrag, Reifenangaben und DOT tauschen,
     * das bisherige Profil zieht mit (gleiche Seite).
     */
    suspend fun swapAxles(set: TireSet, odometer: Int) {
        val (entry, swapped) = TireWork.swap(set, db.services().forVehicle(set.vehicleId), odometer, str(R.string.tire_swap_title))
        saveService(entry)
        saveTireSet(swapped)
    }

    /** Während der Fahrt per OBD gelesener Stand (nur auf diesem Gerät, in der Einheit des Fahrzeugs). */
    fun obdOdometer(v: Vehicle): Int = obdOdometer(ctx, v)

    /**
     * Fahrtende: OBD-Stand als Kilometerstand des Fahrzeugs übernehmen (wird synchronisiert).
     * Nur nach oben – ein von Hand eingetragener höherer Stand bleibt.
     */
    suspend fun takeObdOdometer(vehicleId: String) {
        val v = db.vehicles().get(vehicleId) ?: return
        raiseOdometer(v, obdOdometer(v))
    }

    /**
     * Kilometerstand nach oben nachziehen, wenn ein Eintrag (OBD, Service) einen höheren Stand kennt.
     * Wird als eingetragener Stand gespeichert und synchronisiert; nach unten korrigieren geht weiter von Hand.
     */
    private suspend fun raiseOdometer(v: Vehicle, km: Int) {
        if (km > v.odometer(db.refuels().maxOdometer(v.id) ?: 0)) setManualOdometer(v.id, km)
    }

    /** Die HU/TÜV-Erinnerung eines Fahrzeugs (feste Kennung; ältere, von Hand angelegte werden am Titel erkannt). */
    suspend fun huReminder(vehicleId: String): Reminder? = ServiceRules.huReminder(vehicleId, db.reminders().forVehicle(vehicleId))

    /** HU-Fälligkeit setzen: legt die Erinnerung an bzw. passt sie an (Standard 24 Monate, nur nach Datum). */
    suspend fun setHuDue(vehicleId: String, due: Long) =
        saveReminder(ServiceRules.huDueOn(huReminder(vehicleId), vehicleId, due, str(R.string.hu_title)))

    /** Unbekannte Kraftstoffsorte (z. B. Zahlencode aus einem Import) in allen Einträgen eines Fahrzeugs ersetzen. */
    suspend fun replaceFuelType(vehicleId: String, from: String, to: String) {
        db.refuels().replaceFuelType(vehicleId, from, to, now())
        changed()
    }

    /**
     * Speichert ein Fahrzeug. Wurden Entfernungs- oder Volumeneinheit geändert, werden alle
     * vorhandenen Tankvorgänge, Erinnerungen und Kilometerstände umgerechnet.
     */
    suspend fun saveVehicle(v: Vehicle) {
        val t = now()
        Prefs(ctx).visibleVehicles?.let { if (v.id !in it) Prefs(ctx).visibleVehicles = it + v.id }
        db.withTransaction {
            val old = db.vehicles().get(v.id)
            var toSave = v
            val change = old?.let { UnitChange(it, v) }
            if (change?.needed == true) {
                db.refuels().forVehicle(v.id).forEach { db.refuels().upsert(change.refuel(it).copy(updatedAt = t)) }
                db.services().forVehicle(v.id).forEach { db.services().upsert(change.service(it).copy(updatedAt = t)) }
                db.trips().forVehicle(v.id).forEach { db.trips().upsert(change.trip(it).copy(updatedAt = t)) }
                db.reminders().forVehicle(v.id).forEach { db.reminders().upsert(change.reminder(it).copy(updatedAt = t)) }
                toSave = change.vehicle(v)
            }
            // Formulare mit veraltetem Stand (z. B. Fahrzeug bearbeiten, während der Sync einen neuen Steckbrief brachte)
            // überschreiben Steckbrief und Dokumente nicht
            toSave = stampVehicleParts(toSave, old, t)
            db.vehicles().upsert(toSave.copy(updatedAt = t))
        }
        ensureDefaultReminders(v.id)
        ReminderChecker.check(ctx, v.id)
        changed()
    }

    suspend fun setManualOdometer(vehicleId: String, km: Int) {
        val v = db.vehicles().get(vehicleId) ?: return
        saveVehicle(v.copy(manualOdometer = km))
    }

    /**
     * Neue Reihenfolge der Fahrzeuge [ids]. Nur der Platz bekommt einen neuen Zeitstempel: Sonst setzte sich beim
     * Abgleich auch der übrige, womöglich veraltete Stand dieses Geräts durch.
     */
    suspend fun arrangeVehicles(ids: List<String>) {
        db.withTransaction { db.vehicles().getAll().arranged(ids, now()).forEach { db.vehicles().upsert(it) } }
        changed()
    }

    suspend fun deleteVehicle(id: String) {
        val t = now()
        db.withTransaction {
            db.vehicles().get(id)?.let { db.vehicles().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.refuels().forVehicle(id).forEach { db.refuels().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.reminders().forVehicle(id).forEach { db.reminders().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.services().forVehicle(id).forEach { db.services().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.tireSets().forVehicle(id).forEach { db.tireSets().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.expenses().forVehicle(id).forEach { db.expenses().upsert(it.copy(deleted = true, updatedAt = t)) }
            db.trips().forVehicle(id).forEach { db.trips().upsert(it.copy(deleted = true, updatedAt = t)) }
        }
        changed()
    }

    /** Legt die Standard-Erinnerungen (Einstellungen) für ein Fahrzeug an ([defaultReminders]). */
    suspend fun ensureDefaultReminders(vehicleId: String) {
        val v = db.vehicles().get(vehicleId) ?: return
        val templates = Prefs(ctx).reminderTemplates.map { TemplateItem(it.title, it.km, it.months) }
        val new = defaultReminders(v, currentOdometer(vehicleId), db.reminders().forVehicleRaw(vehicleId), templates, str(R.string.default_oil_change))
        new.forEach { db.reminders().upsert(it) }
        if (new.isNotEmpty()) changed()
    }

    /** Nur Markierungen ändern (z. B. Datenprüfung): ohne Erinnerungs-Prüfung, aber synchronisiert. */
    suspend fun saveRefuelQuiet(r: Refuel) {
        db.refuels().upsert(r.copy(updatedAt = now()))
        changed()
    }

    suspend fun saveRefuel(r: Refuel) {
        db.refuels().upsert(r.copy(updatedAt = now()))
        ensureDefaultReminders(r.vehicleId)
        ReminderChecker.check(ctx, r.vehicleId)
        changed()
    }

    /** Importiert Tankvorgänge; Einträge mit gleichem Kilometerstand und gleicher Menge werden übersprungen. */
    suspend fun importRefuels(vehicleId: String, items: List<Refuel>): Pair<Int, Int> {
        var added = 0
        var duplicates = 0
        var filled = 0
        db.withTransaction {
            val existing = db.refuels().forVehicle(vehicleId)
            val t = now()
            for (r in items) {
                val dup = existing.firstOrNull { ImportRules.same(it, r) }
                if (dup != null) {
                    duplicates++
                    // Erneuter Import ergänzt fehlende Bordcomputer-Werte
                    if (dup.obcConsumption == null && r.obcConsumption != null) {
                        db.refuels().upsert(dup.copy(obcConsumption = r.obcConsumption, updatedAt = t))
                        filled++
                    }
                    continue
                }
                db.refuels().upsert(r.copy(vehicleId = vehicleId, updatedAt = t))
                added++
            }
        }
        if (added > 0) {
            ensureDefaultReminders(vehicleId)
            ReminderChecker.check(ctx, vehicleId)
        }
        if (added > 0 || filled > 0) changed()
        return added to duplicates
    }

    suspend fun deleteRefuel(id: String) {
        db.refuels().get(id)?.let { db.refuels().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }

    suspend fun saveReminder(r: Reminder) {
        db.reminders().upsert(r.copy(updatedAt = now()))
        ReminderChecker.check(ctx, r.vehicleId)
        changed()
    }

    suspend fun deleteReminder(id: String) {
        db.reminders().get(id)?.let { db.reminders().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }

    private var pending: Job? = null

    /**
     * Nach Änderungen synchronisieren und das App-Icon-Menü aktualisieren – gebündelt:
     * Bei vielen Änderungen am Stück (Import, Wiederherstellung) läuft das nur einmal am Ende.
     */
    @Synchronized
    private fun changed() {
        pending?.cancel()
        pending = scope.launch {
            delay(1500)
            SyncScheduler.syncSoon(ctx)
            Shortcuts.update(ctx)
            FuelWidget.refresh(ctx)
        }
    }

    /** Für Hintergrundarbeiten, die den Bildschirm überleben sollen. */
    fun launch(on: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> Unit): Job = scope.launch(on, block = block)
}
