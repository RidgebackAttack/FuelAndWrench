package de.spritbuch.app

import kotlin.math.abs

/** Wann ein importierter Eintrag schon da ist und was er nach sich zieht – gleich in App und Garage. */
object ImportRules {
    private fun day(ts: Long) = ts / 86_400_000

    fun same(a: Refuel, b: Refuel) = a.odometer == b.odometer && abs(a.amount - b.amount) < 0.01
    fun same(a: ServiceEntry, b: ServiceEntry) = a.odometer == b.odometer && a.title.equals(b.title, true) && day(a.timestamp) == day(b.timestamp)
    fun same(a: Expense, b: Expense) = a.category == b.category && abs(a.amount - b.amount) < 0.005 && day(a.timestamp) == day(b.timestamp)

    /**
     * Erinnerungen, deren Name im Titel oder in der Notiz eines importierten Eintrags vorkommt (z. B. „Ölwechsel“),
     * gelten mit dessen Stand als erledigt. Liefert nur die geänderten.
     */
    fun completed(reminders: List<Reminder>, imported: List<ServiceEntry>, now: Long): List<Reminder> = reminders.mapNotNull { r ->
        val match = imported.filter { r.title.isNotBlank() && (it.title + " " + it.note).contains(r.title, ignoreCase = true) }
        val km = match.maxOfOrNull { it.odometer } ?: return@mapNotNull null
        val date = match.maxOf { it.timestamp }
        if (km > r.lastDoneKm || date > r.lastDoneDate) r.copy(lastDoneKm = maxOf(km, r.lastDoneKm), lastDoneDate = maxOf(date, r.lastDoneDate), updatedAt = now)
        else null
    }
}
