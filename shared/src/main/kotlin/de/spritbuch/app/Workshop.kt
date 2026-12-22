package de.spritbuch.app

import java.util.Calendar
import kotlin.math.roundToInt

/** Was ein Service-Eintrag nach sich zieht – gleich in App und Garage. Bezeichnungen kommen vom Aufrufer (Sprache). */
object ServiceRules {
    /** [reminders]: geänderte und neue Erinnerungen; [odometer]: neuer Kilometerstand; [huDue]: nächste Hauptuntersuchung. */
    data class Effects(val reminders: List<Reminder>, val odometer: Int?, val huDue: Long?)

    private const val DAY = 86_400_000L
    private val BRAKES = Regex("brems|brake|bremse")
    private val FLUID = Regex("flüssig|fluid|væske|vaeske")
    /** Weitere Arbeiten, bei denen die Räder abkommen (Fahrwerk, Radlager …). */
    private val WHEEL_OFF = Regex(
        "radlager|stoßdämpfer|stossdämpfer|dämpfer|federbein|feder |querlenker|fahrwerk|spurstange|antriebswelle|achsmanschette|" +
            "wheel bearing|shock|strut|control arm|suspension|tie rod|drive shaft|cv boot|" +
            "hjulleje|støddæmper|bærearm|undervogn|styrestag|drivaksel",
    )

    /**
     * [services] und [reminders] sind die des Fahrzeugs (Erinnerungen auch gelöschte), [odometer] der Kilometerstand
     * vor dem Eintrag. Ohne [vehicle] bleiben Kilometerstand und „Radschrauben nachziehen“ aus.
     */
    fun after(
        s: ServiceEntry, vehicle: Vehicle?, services: List<ServiceEntry>, reminders: List<Reminder>, odometer: Int,
        huTitle: String, retorqueTitle: String, now: Long = now(),
    ): Effects {
        val others = services.filter { it.id != s.id && !it.deleted }
        val changed = linkedMapOf<String, Reminder>()
        val live = reminders.filter { !it.deleted }
        // Gleichnamige Erinnerung erledigt; HU mit erheblichen Mängeln zählt nicht (keine Plakette)
        if (!(s.category == HU_CATEGORY && s.huResult == HU_MAJOR)) live
            .filter { it.title.equals(s.title.trim(), ignoreCase = true) && (s.odometer > it.lastDoneKm || s.timestamp > it.lastDoneDate) }
            .forEach {
                changed[it.id] = it.copy(
                    lastDoneKm = maxOf(it.lastDoneKm, s.odometer), lastDoneDate = maxOf(it.lastDoneDate, s.timestamp), updatedAt = now,
                )
            }
        if (vehicle != null) retorque(s, vehicle, others, reminders, retorqueTitle, now)?.let { changed[it.id] = it }
        // Bestandene HU: nächste nach dem Intervall – nur die neueste, damit nachgetragene Berichte nichts zurücksetzen
        var huDue: Long? = null
        if (s.category == HU_CATEGORY && s.huResult in setOf(HU_OK, HU_MINOR) && others.none { it.category == HU_CATEGORY && it.timestamp > s.timestamp }) {
            val r = huReminder(s.vehicleId, live)?.let { changed[it.id] ?: it }
            huDue = addMonths(s.timestamp, huMonths(r))
            huDueOn(r, s.vehicleId, huDue, huTitle, now).let { changed[it.id] = it }
        }
        return Effects(changed.values.toList(), s.odometer.takeIf { vehicle != null && it > odometer }, huDue)
    }

    /**
     * Räder waren ab (Radwechsel, neue Reifen, Bremsen): Erinnerung „Radschrauben nachziehen“.
     * Nachziehen soll man nach 50–100 km: Meldung bei 75 km, überfällig ab 100 km.
     * Je Service-Eintrag höchstens einmal (auch nach dem Löschen nicht wieder), nur für frische Einträge.
     */
    private fun retorque(s: ServiceEntry, v: Vehicle, others: List<ServiceEntry>, reminders: List<Reminder>, title: String, now: Long): Reminder? {
        if (v.vehicleType == "Motorrad" || s.odometer <= 0 || now - s.timestamp > 7 * DAY) return null
        val text = (s.title + " " + s.note).lowercase()
        val brakes = BRAKES.containsMatchIn(text) && !FLUID.containsMatchIn(text)
        // Wechsel auf einen anderen Radsatz (nicht nur Profil am montierten Satz gemessen)?
        val wheelChange = s.tireSetId.isNotBlank() && s.tireSetId != mountedSetId(others)
        if (!wheelChange && s.renewedAxles.isBlank() && !brakes && !WHEEL_OFF.containsMatchIn(text)) return null
        val id = "${s.vehicleId}-retorque-${s.id}"
        if (reminders.any { it.id == id }) return null
        val km = if (v.distanceUnit == "mi") (100 / 1.609344).roundToInt() else 100
        return Reminder(
            id = id, vehicleId = s.vehicleId, title = title, intervalKm = km,
            lastDoneKm = s.odometer, warnBeforeKm = km / 4, lastDoneDate = s.timestamp, updatedAt = now,
        )
    }

    /** Die HU/TÜV-Erinnerung eines Fahrzeugs (feste Kennung; ältere, von Hand angelegte werden am Titel erkannt). */
    fun huReminder(vehicleId: String, reminders: List<Reminder>): Reminder? =
        reminders.firstOrNull { it.id == "$vehicleId-hu" } ?: reminders.firstOrNull { it.isHu }

    private fun huMonths(r: Reminder?) = r?.intervalMonths?.takeIf { it > 0 } ?: 24

    /** HU-Fälligkeit: legt die Erinnerung an bzw. passt sie an (Standard 24 Monate, nur nach Datum). */
    fun huDueOn(r: Reminder?, vehicleId: String, due: Long, title: String, now: Long = now()): Reminder =
        (r ?: Reminder(id = "$vehicleId-hu", vehicleId = vehicleId, title = title)).copy(
            intervalKm = 0, warnBeforeKm = 0, intervalMonths = huMonths(r), lastDoneDate = addMonths(due, -huMonths(r)), updatedAt = now,
        )

    /** Erinnerung erledigt: der passende Service-Eintrag und die Erinnerung danach („Radschrauben nachziehen“ ist einmalig). */
    fun complete(r: Reminder, reminders: List<Reminder>, odometer: Int, now: Long = now()): Pair<ServiceEntry, Reminder> {
        val hu = r.id == huReminder(r.vehicleId, reminders)?.id
        val entry = ServiceEntry(
            vehicleId = r.vehicleId, timestamp = now, odometer = odometer, title = r.title,
            category = if (hu) HU_CATEGORY else "Wartung", updatedAt = now,
        )
        val done = if (r.id.contains("-retorque-")) r.copy(deleted = true, updatedAt = now)
        else r.copy(lastDoneKm = odometer, lastDoneDate = now, updatedAt = now)
        return entry to done
    }

    private fun addMonths(ts: Long, n: Int) = Calendar.getInstance().apply { timeInMillis = ts; add(Calendar.MONTH, n) }.timeInMillis
}

/** Arbeiten an einem Radsatz: Service-Eintrag und die danach gültigen Angaben des Satzes. */
object TireWork {
    /** Neue Reifen auf einer oder beiden Achsen; [move]: bisherige Reifen der erneuerten Achse auf die andere umsetzen. */
    data class Renewal(
        val front: Boolean, val rear: Boolean, val move: Boolean, val timestamp: Long, val odometer: Int,
        val cost: Double, val workshop: String, val brand: String, val model: String, val size: String, val dot: String,
        val tread: Map<String, Double>,
    )

    fun renew(set: TireSet, r: Renewal, services: List<ServiceEntry>, title: String): Pair<ServiceEntry, TireSet> {
        val moving = r.move && r.front != r.rear
        val axles = listOfNotNull(
            AXLE_FRONT.takeIf { r.front }, AXLE_REAR.takeIf { r.rear },
            (if (r.rear) MOVE_REAR_TO_FRONT else MOVE_FRONT_TO_REAR).takeIf { moving },
        )
        val b = r.brand.trim(); val m = r.model.trim(); val sz = r.size.trim(); val d = r.dot.filter { it.isDigit() }
        // Umsetzen: Profil der bisherigen Reifen zieht auf die andere Achse (gleiche Seite)
        val source = if (r.rear) AXLE_REAR else AXLE_FRONT
        val moved = if (!moving) emptyMap() else lastTreadOf(set, services)?.values.orEmpty()
            .filterKeys { TireMileage.axleOf(it) == source }.entries.associate { (k, mm) -> TireMileage.otherAxlePos(k) to Tread(null, mm) }
        val new = r.tread.filterKeys { TireMileage.axleOf(it) in axles }.mapValues { Tread(null, it.value) }
        val entry = ServiceEntry(
            vehicleId = set.vehicleId, timestamp = r.timestamp, odometer = r.odometer, title = title, category = "Reifen",
            cost = r.cost, workshop = r.workshop.trim(), tireSeason = set.season,
            tireBrand = listOf(b, m).filter { it.isNotBlank() }.joinToString(" "), tireSize = sz,
            renewedSetId = set.id, renewedAxles = axles.joinToString(","), treadDepth = TreadCodec.encode(moved + new),
        )
        val base = when {
            moving && r.rear -> set.copy(brandFront = set.brandRear, modelFront = set.modelRear, sizeFront = set.sizeRear, dotFront = set.dotRear)
            moving -> set.copy(brandRear = set.brandFront, modelRear = set.modelFront, sizeRear = set.sizeFront, dotRear = set.dotFront)
            else -> set
        }
        return entry to base
            .let { if (r.front) it.copy(brandFront = b, modelFront = m, sizeFront = sz, dotFront = d) else it }
            .let { if (r.rear) it.copy(brandRear = b, modelRear = m, sizeRear = sz, dotRear = d) else it }
    }

    /** Vorne und hinten tauschen (ohne neue Reifen): Angaben, DOT und Profil wechseln die Achse, links bleibt links. */
    fun swap(set: TireSet, services: List<ServiceEntry>, odometer: Int, title: String): Pair<ServiceEntry, TireSet> {
        val tread = lastTreadOf(set, services)?.values.orEmpty()
        return ServiceEntry(
            vehicleId = set.vehicleId, odometer = odometer, title = title, category = "Reifen",
            tireSeason = set.season, renewedSetId = set.id, renewedAxles = AXLE_SWAP,
            treadDepth = TreadCodec.encode(tread.entries.associate { (k, mm) -> TireMileage.otherAxlePos(k) to Tread(null, mm) }),
        ) to set.copy(
            brandFront = set.brandRear, modelFront = set.modelRear, sizeFront = set.sizeRear, dotFront = set.dotRear,
            brandRear = set.brandFront, modelRear = set.modelFront, sizeRear = set.sizeFront, dotRear = set.dotFront,
        )
    }

    /**
     * Profil gemessen, ohne die Räder zu wechseln. Am montierten Satz als Eintrag mit demselben Satz (so auch in der App
     * von Hand möglich), am eingelagerten über [ServiceEntry.renewedSetId] ohne Achse – sonst gälte er als montiert.
     */
    fun measure(set: TireSet, mounted: Boolean, tread: Map<String, Double>, timestamp: Long, odometer: Int, title: String, sizes: String): ServiceEntry {
        val e = ServiceEntry(
            vehicleId = set.vehicleId, timestamp = timestamp, odometer = odometer, title = title, category = "Reifen",
            treadDepth = TreadCodec.encode(tread.mapValues { Tread(null, it.value) }),
        ).wearing(set, sizes)
        return if (mounted) e.copy(tireSetId = set.id) else e.copy(renewedSetId = set.id)
    }
}

/** Reifenangaben des Satzes im Eintrag festhalten, damit er auch nach späteren Änderungen am Satz stimmt. */
fun ServiceEntry.wearing(set: TireSet, sizes: String): ServiceEntry = copy(
    tireSeason = set.season, tireModel = "", tireSize = sizes,
    tireBrand = if (set.sameAxles || set.rearTire.isBlank()) set.frontTire else "${set.frontTire} / ${set.rearTire}",
)
