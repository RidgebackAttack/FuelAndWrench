package de.spritbuch.app

import kotlin.math.roundToInt

/** Andere Entfernungs- oder Volumeneinheit am Fahrzeug: rechnet alle vorhandenen Einträge um. */
class UnitChange(old: Vehicle, new: Vehicle) {
    private val df = toKm(old.distanceUnit) / toKm(new.distanceUnit)
    private val vf = toLiters(old.volumeUnit) / toLiters(new.volumeUnit)
    val needed: Boolean = old.distanceUnit != new.distanceUnit || old.volumeUnit != new.volumeUnit

    private fun d(x: Int) = (x * df).roundToInt()

    fun refuel(r: Refuel): Refuel {
        val liquid = isLiquid(r.fuelType)
        return r.copy(
            odometer = d(r.odometer), amount = if (liquid) r.amount * vf else r.amount,
            obcConsumption = r.obcConsumption?.let { if (liquid) it * vf / df else it / df },
        )
    }
    fun service(s: ServiceEntry) = s.copy(odometer = d(s.odometer))
    fun trip(t: Trip) = t.copy(startKm = d(t.startKm), endKm = d(t.endKm))
    fun reminder(r: Reminder) = r.copy(intervalKm = d(r.intervalKm), lastDoneKm = d(r.lastDoneKm), warnBeforeKm = d(r.warnBeforeKm))
    fun vehicle(v: Vehicle) = v.copy(
        initialOdometer = d(v.initialOdometer), manualOdometer = d(v.manualOdometer),
        tankCapacity = if (isLiquid(v.defaultFuelType)) v.tankCapacity?.let { it * vf } else v.tankCapacity,
    )

    companion object {
        fun toKm(u: String) = if (u == "mi") 1.609344 else 1.0
        fun toLiters(u: String) = when (u) { "gal_us" -> 3.785411784; "gal_uk" -> 4.54609; else -> 1.0 }
        fun isLiquid(fuel: String) = fuel != ELECTRIC && fuel != "CNG"
    }
}

/** Platzhalter für die Standardvorlage „Ölwechsel“, damit sie in jeder Sprache dieselbe Erinnerung bleibt. */
const val OIL_TEMPLATE = "@oil"
const val OIL_TEMPLATE_KM = 10_000

/** Schlüssel für die feste Erinnerungs-ID (Ölwechsel behält die bisherige ID). */
fun templateIdKey(t: String): String = (if (t == OIL_TEMPLATE) "ölwechsel" else t).lowercase().filter { it.isLetterOrDigit() }

/**
 * Standard-Erinnerungen aus den Vorlagen, sobald ein Kilometerstand bekannt ist; „zuletzt erledigt“ = aktueller Stand.
 * Bereits vorhandene oder vom Nutzer gelöschte ([existing] mit Löschvermerken) werden nicht erneut angelegt. Feste
 * Kennungen verhindern Doppelte, wenn zwei Geräte gleichzeitig anlegen. Liefert neue und geänderte Erinnerungen.
 */
fun defaultReminders(v: Vehicle, odometer: Int, existing: List<Reminder>, templates: List<TemplateItem>, oilTitle: String, now: Long = now()): List<Reminder> {
    if (v.deleted || v.archived || odometer <= 0) return emptyList()
    return templates.mapNotNull { t ->
        val title = if (t.title == OIL_TEMPLATE) oilTitle else t.title
        val id = "${v.id}-auto-" + templateIdKey(t.title)
        when {
            // Elektroautos brauchen keinen Ölwechsel: automatisch angelegte Erinnerung wieder entfernen
            v.isElectric && templateIdKey(t.title) == templateIdKey(OIL_TEMPLATE) ->
                existing.firstOrNull { it.id == id && !it.deleted }?.copy(deleted = true, updatedAt = now)
            existing.any { it.id == id || it.title.equals(title, ignoreCase = true) } -> null
            else -> {
                val interval = (t.km / UnitChange.toKm(v.distanceUnit)).roundToInt()
                Reminder(
                    id = id, vehicleId = v.id, title = title, intervalKm = interval, lastDoneKm = odometer,
                    intervalMonths = t.months, lastDoneDate = now,
                    warnBeforeKm = (interval * 0.05).roundToInt().coerceAtLeast(100), updatedAt = now,
                )
            }
        }
    }
}

/**
 * Zwei aufeinanderfolgende Fahrten zu einer vereinen: Beginn und Start der ersten, Ende und Ziel der zweiten, Lücke als Pause.
 * Neue Kennung, damit andere Geräte die neue Strecke sicher abholen. [hasRoute]: Gibt es zusammen eine Strecke?
 */
fun mergedTrip(first: Trip, second: Trip, hasRoute: Boolean): Trip = Trip(
    vehicleId = first.vehicleId, startTime = first.startTime, endTime = maxOf(first.endTime, second.endTime),
    startKm = first.startKm, endKm = maxOf(first.endKm, second.endKm),
    startPlace = first.startPlace.ifBlank { second.startPlace }, endPlace = second.endPlace.ifBlank { first.endPlace },
    driver = first.driver.ifBlank { second.driver },
    pauseMs = first.pauseMs + second.pauseMs + (second.startTime - first.endTime).coerceAtLeast(0), route = hasRoute,
    estimated = first.estimated || second.estimated,
)
