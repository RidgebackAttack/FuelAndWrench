package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Calendar

/**
 * Hochrechnung der Jahreskosten. Sprit und Strecke laufen gleichmäßig mit der Zeit, Werkstatt und sonstige Kosten
 * kommen in Schüben – die werden nicht hochgerechnet, sondern für den Rest des Jahres mit dem Vorjahr ergänzt.
 * Bei Saisonkennzeichen zählt nur die Zeit, in der das Fahrzeug zugelassen ist.
 */
object CostForecast {
    data class Year(val fuel: Double, val service: Double, val other: Double, val distance: Int) {
        val total get() = fuel + service + other
    }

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

@Composable
fun ForecastCard(v: Vehicle, current: CostForecast.Year, previous: CostForecast.Year?, year: Int) {
    if (current.total <= 0 && previous == null) return
    val r = CostForecast.compute(current, previous, CostForecast.elapsedFraction(now(), Registration.parse(v.registration)))
    val cur = v.currency
    val du = v.distanceUnit
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(str(R.string.forecast_title, year.toString()), style = MaterialTheme.typography.titleSmall)
            Text(str(R.string.forecast_so_far, r.soFar.fmt(0) + " " + cur), style = MaterialTheme.typography.bodyMedium)
            r.projected?.let { p ->
                Text(str(R.string.forecast_projected, p.fmt(0) + " " + cur), style = MaterialTheme.typography.headlineSmall)
                r.previousTotal?.let { prev ->
                    val diff = (p - prev) / prev * 100
                    Text(
                        str(R.string.forecast_vs_previous, prev.fmt(0) + " " + cur, (if (diff >= 0) "+" else "−") + kotlin.math.abs(diff).fmt(0) + " %"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            } ?: Text(str(R.string.forecast_too_early), style = MaterialTheme.typography.bodySmall)
            if (r.perKm != null || r.previousPerKm != null) {
                Text(
                    listOfNotNull(
                        r.perKm?.let { str(R.string.forecast_per_km_now, du, it.fmt(3) + " " + cur) },
                        r.previousPerKm?.let { str(R.string.forecast_per_km_prev, it.fmt(3) + " " + cur) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(str(R.string.forecast_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
