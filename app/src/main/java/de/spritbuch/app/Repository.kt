package de.spritbuch.app

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Context.repo: Repository get() = (applicationContext as App).repo

class Repository(
    private val ctx: Context,
    val db: AppDatabase,
    /** Lebt so lange wie die App; ein Fehler in einer Aufgabe beendet nicht die anderen. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    val vehicles: Flow<List<Vehicle>> = db.vehicles().observeAll()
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

    /** Zeitlich vorige Fahrt desselben Fahrzeugs. */
    suspend fun previousTrip(t: Trip): Trip? =
        db.trips().forVehicle(t.vehicleId).filter { it.id != t.id && it.startTime < t.startTime }.maxByOrNull { it.startTime }

    /**
     * Zwei aufeinanderfolgende Fahrten zu einer vereinen: Beginn/Start von [a], Ende/Ziel von [b], Strecke
     * aneinandergesetzt, Lücke als Pause. Neue Kennung, damit andere Geräte die neue Strecke sicher abholen.
     */
    suspend fun mergeTrips(a: Trip, b: Trip): Trip {
        val (first, second) = if (a.startTime <= b.startTime) a to b else b to a
        val gap = (second.startTime - first.endTime).coerceAtLeast(0)
        val pts = (Route.load(ctx, first.id).orEmpty()) + (Route.load(ctx, second.id).orEmpty())
        val merged = Trip(
            vehicleId = first.vehicleId, startTime = first.startTime, endTime = maxOf(first.endTime, second.endTime),
            startKm = first.startKm, endKm = maxOf(first.endKm, second.endKm),
            startPlace = first.startPlace.ifBlank { second.startPlace }, endPlace = second.endPlace.ifBlank { first.endPlace },
            driver = first.driver.ifBlank { second.driver }, pauseMs = first.pauseMs + second.pauseMs + gap,
            route = pts.size >= 2,
        )
        if (merged.route) Route.save(ctx, merged.id, pts)
        val t = now()
        db.withTransaction {
            db.trips().upsert(merged.copy(updatedAt = t))
            listOf(first, second).forEach { db.trips().upsert(it.copy(deleted = true, updatedAt = t)) }
        }
        listOf(first, second).forEach { Route.delete(ctx, it.id); RouteThumbs.delete(ctx, it.id) }
        changed()
        return merged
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
        kotlinx.coroutines.withContext(Dispatchers.IO) { ids.forEach { Route.delete(ctx, it); RouteThumbs.delete(ctx, it) } }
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

    /** Aktuell montierter Radsatz = montierter Satz des letzten Radwechsels. */
    suspend fun mountedTireSetId(vehicleId: String): String? = db.services().lastWheelChange(vehicleId)?.tireSetId
    suspend fun getService(id: String) = db.services().get(id)

    /**
     * Speichert einen Service-Eintrag. Gibt es eine Erinnerung mit gleichem Namen, wird deren
     * "zuletzt erledigt" auf den Kilometerstand des Eintrags gesetzt.
     */
    suspend fun saveService(s: ServiceEntry): Long? {
        val t = now()
        // Wechsel auf einen anderen Radsatz (nicht nur Profil am montierten Satz gemessen)?
        val before = db.services().lastWheelChange(s.vehicleId)?.takeIf { it.id != s.id }?.tireSetId
        val wheelChange = s.tireSetId.isNotBlank() && s.tireSetId != before
        db.withTransaction {
            db.services().upsert(s.copy(updatedAt = t))
            // HU mit erheblichen Mängeln zählt nicht als erledigt (keine Plakette)
            if (!(s.category == HU_CATEGORY && s.huResult == HU_MAJOR)) db.reminders().forVehicle(s.vehicleId)
                .filter { it.title.equals(s.title.trim(), ignoreCase = true) && (s.odometer > it.lastDoneKm || s.timestamp > it.lastDoneDate) }
                .forEach {
                    db.reminders().upsert(
                        it.copy(
                            lastDoneKm = maxOf(it.lastDoneKm, s.odometer),
                            lastDoneDate = maxOf(it.lastDoneDate, s.timestamp),
                            updatedAt = t,
                        )
                    )
                }
        }
        if (!s.deleted) {
            db.vehicles().get(s.vehicleId)?.let { raiseOdometer(it, s.odometer) }
            retorqueAfter(s, wheelChange)
        }
        ReminderChecker.check(ctx, s.vehicleId)
        changed()
        return if (s.category == HU_CATEGORY && s.huResult in setOf(HU_OK, HU_MINOR)) completeHu(s) else null
    }

    /**
     * Bestandene HU (auch mit geringen Mängeln): nächste HU = Prüfdatum + Intervall (Standard 24 Monate).
     * Nur wenn es die neueste HU ist, damit nachgetragene alte Berichte die Fälligkeit nicht zurücksetzen.
     * Liefert die neue Fälligkeit oder null.
     */
    suspend fun completeHu(s: ServiceEntry): Long? {
        val newer = db.services().forVehicle(s.vehicleId).any { it.id != s.id && it.category == HU_CATEGORY && it.timestamp > s.timestamp }
        if (newer) return null
        val months = huReminder(s.vehicleId)?.intervalMonths?.takeIf { it > 0 } ?: 24
        val due = java.util.Calendar.getInstance().apply { timeInMillis = s.timestamp; add(java.util.Calendar.MONTH, months) }.timeInMillis
        setHuDue(s.vehicleId, due)
        return due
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
                if (existing.any { it.category == e.category && kotlin.math.abs(it.amount - e.amount) < 0.005 &&
                        it.timestamp / 86_400_000 == e.timestamp / 86_400_000 }) { dups++; continue }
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
                if (existing.any { it.odometer == s.odometer && it.title.equals(s.title, true) && it.timestamp / 86_400_000 == s.timestamp / 86_400_000 }) {
                    dups++; continue
                }
                val e = s.copy(vehicleId = vehicleId, updatedAt = t)
                db.services().upsert(e)
                imported += e
                added++
            }
            for (r in db.reminders().forVehicle(vehicleId)) {
                val match = imported.filter { (it.title + " " + it.note).contains(r.title, ignoreCase = true) }
                val km = match.maxOfOrNull { it.odometer } ?: continue
                val date = match.maxOf { it.timestamp }
                if (km > r.lastDoneKm || date > r.lastDoneDate) {
                    db.reminders().upsert(r.copy(lastDoneKm = maxOf(km, r.lastDoneKm), lastDoneDate = maxOf(date, r.lastDoneDate), updatedAt = t))
                }
            }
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
        prefs.edit().putBoolean("repair_v1_done", true).apply()
        changed()
    }

    suspend fun deleteService(id: String) {
        db.services().get(id)?.let { db.services().upsert(it.copy(deleted = true, updatedAt = now())) }
        changed()
    }

    /** Erinnerung als erledigt markieren und dabei einen Service-Eintrag anlegen. */
    suspend fun completeReminder(r: Reminder, odometer: Int) {
        val hu = r.id == huReminder(r.vehicleId)?.id
        saveService(ServiceEntry(vehicleId = r.vehicleId, odometer = odometer, title = r.title, category = if (hu) HU_CATEGORY else "Wartung"))
        // „Radschrauben nachziehen“ ist einmalig: nach dem Erledigen verschwindet die Erinnerung
        val once = r.id.contains("-retorque-")
        db.reminders().get(r.id)?.let {
            db.reminders().upsert(
                if (once) it.copy(deleted = true, updatedAt = now()) else it.copy(lastDoneKm = odometer, lastDoneDate = now(), updatedAt = now()),
            )
        }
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

    /**
     * Vorne und hinten eines Radsatzes tauschen (ohne neue Reifen): Service-Eintrag, Reifenangaben und DOT tauschen,
     * das bisherige Profil zieht mit (gleiche Seite).
     */
    suspend fun swapAxles(set: TireSet, odometer: Int) {
        val hist = db.services().forVehicle(set.vehicleId)
        val tread = lastTreadOf(set, hist)?.values.orEmpty()
        saveService(
            ServiceEntry(
                vehicleId = set.vehicleId, odometer = odometer, title = str(R.string.tire_swap_title), category = "Reifen",
                tireSeason = set.season, renewedSetId = set.id, renewedAxles = AXLE_SWAP,
                treadDepth = TreadCodec.encode(tread.entries.associate { (k, mm) -> TireMileage.otherAxlePos(k) to Tread(null, mm) }),
            ),
        )
        saveTireSet(
            set.copy(
                brandFront = set.brandRear, modelFront = set.modelRear, sizeFront = set.sizeRear, dotFront = set.dotRear,
                brandRear = set.brandFront, modelRear = set.modelFront, sizeRear = set.sizeFront, dotRear = set.dotFront,
            ),
        )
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

    /**
     * Räder waren ab (Radwechsel, neue Reifen, Bremsen): Erinnerung „Radschrauben nachziehen“.
     * Nachziehen soll man nach 50–100 km: Meldung bei 75 km, überfällig ab 100 km.
     * Je Service-Eintrag höchstens einmal (auch nach dem Löschen nicht wieder), nur für frische Einträge.
     */
    private suspend fun retorqueAfter(s: ServiceEntry, wheelChange: Boolean) {
        val v = db.vehicles().get(s.vehicleId) ?: return
        if (v.vehicleType == "Motorrad" || s.odometer <= 0) return
        if (now() - s.timestamp > 7 * 86_400_000L) return
        val text = (s.title + " " + s.note).lowercase()
        val brakes = BRAKES.containsMatchIn(text) && !FLUID.containsMatchIn(text)
        val wheelOff = WHEEL_OFF.containsMatchIn(text)
        if (!wheelChange && s.renewedSetId.isBlank() && !brakes && !wheelOff) return
        val id = "${s.vehicleId}-retorque-${s.id}"
        if (db.reminders().forVehicleRaw(s.vehicleId).any { it.id == id }) return
        val km = (100 / Units.distFactorToKm(v.distanceUnit)).roundToInt()
        db.reminders().upsert(
            Reminder(
                id = id, vehicleId = s.vehicleId, title = str(R.string.retorque_title), intervalKm = km,
                lastDoneKm = s.odometer, warnBeforeKm = km / 4, lastDoneDate = s.timestamp, updatedAt = now(),
            ),
        )
    }

    /** Die HU/TÜV-Erinnerung eines Fahrzeugs (feste Kennung; ältere, von Hand angelegte werden am Titel erkannt). */
    suspend fun huReminder(vehicleId: String): Reminder? {
        val all = db.reminders().forVehicle(vehicleId)
        return all.firstOrNull { it.id == "$vehicleId-hu" } ?: all.firstOrNull { it.isHu }
    }

    /** HU-Fälligkeit setzen: legt die Erinnerung an bzw. passt sie an (Standard 24 Monate, nur nach Datum). */
    suspend fun setHuDue(vehicleId: String, due: Long) {
        val r = huReminder(vehicleId)
        val months = r?.intervalMonths?.takeIf { it > 0 } ?: 24
        val last = java.util.Calendar.getInstance().apply { timeInMillis = due; add(java.util.Calendar.MONTH, -months) }.timeInMillis
        saveReminder(
            (r ?: Reminder(id = "$vehicleId-hu", vehicleId = vehicleId, title = str(R.string.hu_title))).copy(
                intervalKm = 0, warnBeforeKm = 0, intervalMonths = months, lastDoneDate = last,
            ),
        )
    }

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
            if (old != null && (old.distanceUnit != v.distanceUnit || old.volumeUnit != v.volumeUnit)) {
                val df = Units.distFactorToKm(old.distanceUnit) / Units.distFactorToKm(v.distanceUnit)
                val vf = Units.volFactorToL(old.volumeUnit) / Units.volFactorToL(v.volumeUnit)
                fun d(x: Int) = (x * df).roundToInt()
                db.refuels().forVehicle(v.id).forEach { r ->
                    db.refuels().upsert(
                        r.copy(
                            odometer = d(r.odometer),
                            amount = if (Units.isLiquid(r.fuelType)) r.amount * vf else r.amount,
                            obcConsumption = r.obcConsumption?.let { if (Units.isLiquid(r.fuelType)) it * vf / df else it / df },
                            updatedAt = t,
                        )
                    )
                }
                db.services().forVehicle(v.id).forEach { s ->
                    db.services().upsert(s.copy(odometer = d(s.odometer), updatedAt = t))
                }
                db.trips().forVehicle(v.id).forEach { tr ->
                    db.trips().upsert(tr.copy(startKm = d(tr.startKm), endKm = d(tr.endKm), updatedAt = t))
                }
                db.reminders().forVehicle(v.id).forEach { r ->
                    db.reminders().upsert(
                        r.copy(intervalKm = d(r.intervalKm), lastDoneKm = d(r.lastDoneKm), warnBeforeKm = d(r.warnBeforeKm), updatedAt = t)
                    )
                }
                toSave = v.copy(
                    initialOdometer = d(v.initialOdometer),
                    manualOdometer = d(v.manualOdometer),
                    tankCapacity = if (Units.isLiquid(v.defaultFuelType)) v.tankCapacity?.let { it * vf } else v.tankCapacity,
                )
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

    /**
     * Legt die Standard-Erinnerungen (Einstellungen) für ein Fahrzeug an, sobald ein Kilometerstand bekannt ist.
     * Erledigt-Stand = aktueller Kilometerstand. Bereits vorhandene oder vom Nutzer gelöschte werden nicht erneut angelegt.
     * Feste IDs verhindern Doppelte, wenn zwei Geräte gleichzeitig anlegen.
     */
    suspend fun ensureDefaultReminders(vehicleId: String) {
        val v = db.vehicles().get(vehicleId) ?: return
        if (v.deleted || v.archived) return
        val odo = currentOdometer(vehicleId)
        if (odo <= 0) return
        val existing = db.reminders().forVehicleRaw(vehicleId)
        var created = false
        for ((tpl, km, months) in Prefs(ctx).reminderTemplates) {
            val title = templateTitle(tpl)
            val id = "$vehicleId-auto-" + templateIdKey(tpl)
            // Elektroautos brauchen keinen Ölwechsel: Vorlage überspringen, automatisch angelegte Erinnerung entfernen
            if (v.isElectric && templateIdKey(tpl) == templateIdKey(OIL_TEMPLATE)) {
                existing.firstOrNull { it.id == id && !it.deleted }?.let {
                    db.reminders().upsert(it.copy(deleted = true, updatedAt = now()))
                    created = true
                }
                continue
            }
            if (existing.any { it.id == id || it.title.equals(title, ignoreCase = true) }) continue
            val interval = (km / Units.distFactorToKm(v.distanceUnit)).roundToInt()
            db.reminders().upsert(
                Reminder(
                    id = id, vehicleId = vehicleId, title = title, intervalKm = interval, lastDoneKm = odo,
                    intervalMonths = months, lastDoneDate = now(),
                    warnBeforeKm = (interval * 0.05).roundToInt().coerceAtLeast(100), updatedAt = now(),
                )
            )
            created = true
        }
        if (created) changed()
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
                val dup = existing.firstOrNull { it.odometer == r.odometer && kotlin.math.abs(it.amount - r.amount) < 0.01 }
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

    private companion object {
        val BRAKES = Regex("brems|brake|bremse")
        val FLUID = Regex("flüssig|fluid|væske|vaeske")
        /** Weitere Arbeiten, bei denen die Räder abkommen (Fahrwerk, Radlager …). */
        val WHEEL_OFF = Regex(
            "radlager|stoßdämpfer|stossdämpfer|dämpfer|federbein|feder |querlenker|fahrwerk|spurstange|antriebswelle|achsmanschette|" +
                "wheel bearing|shock|strut|control arm|suspension|tie rod|drive shaft|cv boot|" +
                "hjulleje|støddæmper|bærearm|undervogn|styrestag|drivaksel",
        )
    }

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
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)
}
