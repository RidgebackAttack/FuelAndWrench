package de.spritbuch.app

import java.util.Calendar

/** Zulassung mit Saisonkennzeichen ([Vehicle.registration]). */
object Registration {
    /** „03-10“ → (3, 10); leer oder ungültig → null (ganzjährig). */
    fun parse(s: String): Pair<Int, Int>? {
        val p = s.split("-").mapNotNull { it.trim().toIntOrNull() }
        return if (p.size == 2 && p.all { it in 1..12 }) p[0] to p[1] else null
    }

    fun format(from: Int, to: Int) = "%02d-%02d".format(from, to)

    /** Ist das Fahrzeug im Monat von [ts] zugelassen? Zeiträume über den Jahreswechsel (z. B. 10-03) gehen auch. */
    fun isActive(v: Vehicle, ts: Long = now()): Boolean {
        val (from, to) = parse(v.registration) ?: return true
        val m = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.MONTH) + 1
        return if (from <= to) m in from..to else m >= from || m <= to
    }
}
