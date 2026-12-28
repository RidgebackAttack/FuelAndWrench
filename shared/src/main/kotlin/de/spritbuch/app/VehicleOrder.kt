package de.spritbuch.app

// Reihenfolge der Fahrzeuge: frei wählbar und auf allen Geräten gleich.

/** Archivierte zuletzt und nach Namen; nicht eingeordnete Fahrzeuge folgen ebenso auf die eingeordneten. */
private val listOrder: Comparator<Vehicle> =
    compareBy<Vehicle>({ it.archived }, { if (it.archived || it.position == 0) Int.MAX_VALUE else it.position })
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }

/** Fahrzeuge in der gewählten Reihenfolge. */
fun List<Vehicle>.inOrder(): List<Vehicle> = sortedWith(listOrder)

/**
 * Neue Reihenfolge [ids]: liefert alle fahrbereiten Fahrzeuge mit ihrem Platz. Wer nicht in [ids] steht (auf dem Gerät
 * ausgeblendet oder inzwischen dazugekommen), behält den seinen. Alle bekommen denselben Zeitstempel [t], damit bei
 * Änderungen auf zwei Geräten die spätere Reihenfolge als Ganzes gilt.
 */
fun List<Vehicle>.arranged(ids: List<String>, t: Long): List<Vehicle> {
    val active = filter { !it.deleted && !it.archived }.inOrder()
    val byId = active.associateBy { it.id }
    val moved = ids.distinct().mapNotNull(byId::get)
    val slots = moved.mapTo(HashSet()) { it.id }
    val next = moved.iterator()
    return active.map { if (it.id in slots) next.next() else it }
        .mapIndexed { i, v -> v.copy(position = i + 1, positionUpdatedAt = t) }
}
