package de.spritbuch.app

import java.util.Calendar
import kotlinx.serialization.Serializable

/**
 * Hochrechnung der Jahreskosten. Sprit und Strecke laufen gleichmäßig mit der Zeit, Werkstatt und sonstige Kosten
 * kommen in Schüben – die werden nicht hochgerechnet, sondern für den Rest des Jahres mit dem Vorjahr ergänzt.
 * Bei Saisonkennzeichen zählt nur die Zeit, in der das Fahrzeug zugelassen ist.
 */
object CostForecast {
    data class Year(val fuel: Double, val service: Double, val other: Double, val distance: Int) {
        val total get() = fuel + service + other
    }

    @Serializable
    data class Result(
        val soFar: Double,
        /** null, solange zu wenig vom Jahr vorbei ist. */
        val projected: Double?,
        val previousTotal: Double?,
        val perKm: Double?,
        val previousPerKm: Double?,
    )

    /** Anteil der (zugelassenen) Tage des Jahres, die bis [at] vergangen sind: 0…1. */
    fun elapsedFraction(at: Long, registration: Pair<Int, Int>?): Double {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        val year = c.get(Calendar.YEAR)
        val today = c.get(Calendar.DAY_OF_YEAR)
        val d = Calendar.getInstance().apply { clear(); set(year, Calendar.JANUARY, 1) }
        val days = d.getActualMaximum(Calendar.DAY_OF_YEAR)
        var active = 0
        var passed = 0
        for (day in 1..days) {
            d.set(Calendar.DAY_OF_YEAR, day)
            val m = d.get(Calendar.MONTH) + 1
            val on = registration?.let { (f, t) -> if (f <= t) m in f..t else m >= f || m <= t } ?: true
            if (!on) continue
            active++
            if (day <= today) passed++
        }
        return if (active == 0) 1.0 else passed.toDouble() / active
    }

    fun compute(current: Year, previous: Year?, fraction: Double): Result {
        val projected = if (fraction < 0.08) null else {
            val oneOff = current.service + current.other
            val rest = previous?.let { (it.service + it.other) * (1 - fraction) } ?: 0.0
            current.fuel / fraction + oneOff + rest
        }
        return Result(
            soFar = current.total,
            projected = projected,
            previousTotal = previous?.total?.takeIf { it > 0 },
            perKm = if (current.distance > 0) current.total / current.distance else null,
            previousPerKm = previous?.takeIf { it.distance > 0 }?.let { it.total / it.distance },
        )
    }
}
