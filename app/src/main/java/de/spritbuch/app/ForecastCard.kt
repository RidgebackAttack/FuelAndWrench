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
import kotlin.math.abs

/** Hochrechnung fürs laufende Jahr ([CostForecast]) mit Vergleich zum Vorjahr. */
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
                        str(R.string.forecast_vs_previous, prev.fmt(0) + " " + cur, (if (diff >= 0) "+" else "−") + abs(diff).fmt(0) + " %"),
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
