package de.spritbuch.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Verbrauchsverlauf (chronologisch): Fläche mit Farbverlauf unter der Linie, gestrichelte
 * Durchschnittslinie, Punkte grün (unter Ø), gelb (um Ø) oder rot (deutlich über Ø).
 */
@Composable
fun ConsumptionChart(values: List<Double>, title: String? = null, format: (Double) -> String) {
    if (values.size < 2) return
    val line = MaterialTheme.colorScheme.primary
    val avgColor = MaterialTheme.colorScheme.outline
    val good = Color(0xFF2E9E5B)
    val mid = Color(0xFFE0A100)
    val bad = Color(0xFFD64545)
    val avg = values.average()
    fun colorFor(v: Double) = when {
        v <= avg * 0.97 -> good
        v >= avg * 1.05 -> bad
        else -> mid
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title ?: str(R.string.chart_title, plural(R.plurals.pl_full_refuels, values.size)), style = MaterialTheme.typography.titleSmall)
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val min = values.min()
                val max = values.max()
                val range = (max - min).takeIf { it > 0 } ?: 1.0
                val padY = size.height * 0.1f
                fun y(v: Double) = (size.height - padY - ((v - min) / range) * (size.height - 2 * padY)).toFloat()
                val stepX = size.width / (values.size - 1)
                val pts = values.mapIndexed { i, v -> Offset(i * stepX, y(v)) }

                // Hintergrund-Bänder: unter Ø leicht grün, über Ø leicht rot
                val avgY = y(avg)
                drawRect(
                    Brush.verticalGradient(listOf(bad.copy(alpha = 0.10f), bad.copy(alpha = 0.02f)), 0f, avgY),
                    topLeft = Offset(0f, 0f), size = Size(size.width, avgY),
                )
                drawRect(
                    Brush.verticalGradient(listOf(good.copy(alpha = 0.02f), good.copy(alpha = 0.10f)), avgY, size.height),
                    topLeft = Offset(0f, avgY), size = Size(size.width, size.height - avgY),
                )

                // Fläche unter der Linie mit Farbverlauf
                val area = Path().apply {
                    moveTo(pts.first().x, size.height)
                    pts.forEach { lineTo(it.x, it.y) }
                    lineTo(pts.last().x, size.height)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(line.copy(alpha = 0.35f), line.copy(alpha = 0.02f))))

                drawLine(
                    avgColor, Offset(0f, avgY), Offset(size.width, avgY),
                    strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                )
                val path = Path()
                pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
                pts.forEachIndexed { i, p ->
                    drawCircle(Color.White, 4.5.dp.toPx(), p)
                    drawCircle(colorFor(values[i]), 3.5.dp.toPx(), p)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(str(R.string.chart_min, format(values.min())), style = MaterialTheme.typography.bodySmall, color = good)
                Text("Ø ${format(avg)}", style = MaterialTheme.typography.bodySmall)
                Text(str(R.string.chart_max, format(values.max())), style = MaterialTheme.typography.bodySmall, color = bad)
            }
        }
    }
}
