package de.spritbuch.app

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Gewählter Ausschnitt in Bildkoordinaten 0…1. */
@Stable
private class Crop(initial: RectF) {
    enum class Grip { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE }

    var left by mutableFloatStateOf(initial.left)
        private set
    var top by mutableFloatStateOf(initial.top)
        private set
    var right by mutableFloatStateOf(initial.right)
        private set
    var bottom by mutableFloatStateOf(initial.bottom)
        private set
    val rect get() = RectF(left, top, right, bottom)

    fun all() { left = 0f; top = 0f; right = 1f; bottom = 1f }

    fun drag(grip: Grip, dx: Float, dy: Float) {
        if (grip == Grip.MOVE) {
            val x = dx.coerceIn(-left, 1f - right)
            val y = dy.coerceIn(-top, 1f - bottom)
            left += x; right += x; top += y; bottom += y
            return
        }
        if (grip == Grip.TOP_LEFT || grip == Grip.BOTTOM_LEFT) left = (left + dx).coerceIn(0f, right - MIN) else right = (right + dx).coerceIn(left + MIN, 1f)
        if (grip == Grip.TOP_LEFT || grip == Grip.TOP_RIGHT) top = (top + dy).coerceIn(0f, bottom - MIN) else bottom = (bottom + dy).coerceIn(top + MIN, 1f)
    }

    private companion object { const val MIN = 0.05f }
}

/**
 * Ausschnitt wählen: Rahmen an den Ecken ziehen oder in der Mitte verschieben.
 * Liefert den Ausschnitt in Bildkoordinaten 0…1.
 */
@Composable
fun CropDialog(bitmap: Bitmap, initial: RectF, hint: String, onCancel: () -> Unit, onDone: (RectF) -> Unit) {
    val crop = remember { Crop(initial) }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            // Knöpfe oben, damit sie nie hinter der Navigationsleiste verschwinden
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onCancel) { Text(str(R.string.cancel), color = Color.White) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = crop::all) { Text(str(R.string.crop_all), color = Color.White) }
                Button(onClick = { onDone(crop.rect) }) { Text(str(R.string.crop_recognize)) }
            }
            Text(hint, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            CropArea(bitmap, crop, Modifier.weight(1f).fillMaxWidth().padding(8.dp))
            Button(
                onClick = { onDone(crop.rect) },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) { Text(str(R.string.crop_recognize)) }
        }
    }
}

/** Bild mit dem Rahmen; außerhalb des Ausschnitts dunkler. */
@Composable
private fun CropArea(bitmap: Bitmap, crop: Crop, modifier: Modifier) = BoxWithConstraints(modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val handle = with(LocalDensity.current) { 28.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary
    val scale = minOf(constraints.maxWidth.toFloat() / bitmap.width, constraints.maxHeight.toFloat() / bitmap.height)
    val shown = Size(bitmap.width * scale, bitmap.height * scale)
    val origin = Offset((constraints.maxWidth - shown.width) / 2, (constraints.maxHeight - shown.height) / 2)
    fun frame() = Rect(origin.x + crop.left * shown.width, origin.y + crop.top * shown.height, origin.x + crop.right * shown.width, origin.y + crop.bottom * shown.height)
    fun gripAt(p: Offset): Crop.Grip? {
        val f = frame()
        val corners = mapOf(
            Crop.Grip.TOP_LEFT to f.topLeft, Crop.Grip.TOP_RIGHT to f.topRight, Crop.Grip.BOTTOM_LEFT to f.bottomLeft, Crop.Grip.BOTTOM_RIGHT to f.bottomRight,
        )
        val (grip, corner) = corners.minBy { (_, c) -> (c - p).getDistance() }
        return if ((corner - p).getDistance() <= handle * 1.6f) grip else if (f.contains(p)) Crop.Grip.MOVE else null
    }
    Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    Canvas(
        Modifier.fillMaxSize().pointerInput(bitmap, shown) {
            var grip: Crop.Grip? = null
            detectDragGestures(onDragStart = { grip = gripAt(it) }) { change, d ->
                change.consume()
                grip?.let { crop.drag(it, d.x / shown.width, d.y / shown.height) }
            }
        },
    ) {
        val f = frame()
        val end = Offset(origin.x + shown.width, origin.y + shown.height)
        val shade = Color.Black.copy(alpha = 0.55f)
        val stroke = Stroke(width = 3.dp.toPx())
        drawRect(shade, origin, Size(shown.width, f.top - origin.y))
        drawRect(shade, Offset(origin.x, f.bottom), Size(shown.width, end.y - f.bottom))
        drawRect(shade, Offset(origin.x, f.top), Size(f.left - origin.x, f.height))
        drawRect(shade, Offset(f.right, f.top), Size(end.x - f.right, f.height))
        drawRect(accent, f.topLeft, f.size, style = stroke)
        for (c in listOf(f.topLeft, f.topRight, f.bottomLeft, f.bottomRight)) {
            drawCircle(Color.White, radius = handle / 2.2f, center = c)
            drawCircle(accent, radius = handle / 2.2f, center = c, style = stroke)
        }
    }
}

enum class ScanTarget { AMOUNT, PRICE, TOTAL }

data class ScanReview(
    val values: Map<ScanTarget, Double>,
    val fuelType: String?,
    val date: Triple<Int, Int, Int>?,
    val numbers: List<Pair<String, Double>>,
)

/**
 * „Stimmt das?“ nach der Erkennung. Bei „Korrigieren“ werden alle gefundenen Zahlen angezeigt;
 * Antippen und Feld wählen ordnet sie zu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScanReviewDialog(
    review: ScanReview,
    label: (ScanTarget) -> String,
    format: (ScanTarget, Double) -> String,
    extras: String?,
    onDismiss: () -> Unit,
    onCrop: (() -> Unit)? = null,
    onApply: (Map<ScanTarget, Double>) -> Unit,
) {
    val targets = listOf(ScanTarget.AMOUNT, ScanTarget.PRICE, ScanTarget.TOTAL)
    val values = remember { mutableStateMapOf<ScanTarget, Double>().apply { putAll(review.values) } }
    var correcting by remember { mutableStateOf(review.values.isEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(str(if (correcting) R.string.scan_correct_title else R.string.scan_review_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                targets.forEach { tgt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label(tgt), modifier = Modifier.weight(1f))
                        Text(values[tgt]?.let { format(tgt, it) } ?: "–", fontWeight = FontWeight.SemiBold)
                        if (correcting && values[tgt] != null) {
                            IconButton(onClick = { values.remove(tgt) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Close, contentDescription = str(R.string.remove), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                if (!correcting && extras != null) Text(extras, style = MaterialTheme.typography.bodySmall)
                if (onCrop != null) {
                    // Nicht richtig erkannt? Bereich eingrenzen und neu erkennen
                    OutlinedButton(onClick = onCrop, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.scan_crop_retry)) }
                }
                if (correcting) {
                    if (review.numbers.isEmpty()) {
                        Text(str(R.string.scan_nothing), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(str(R.string.scan_correct_info), style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            review.numbers.forEach { (text, value) ->
                                var menu by remember { mutableStateOf(false) }
                                Box {
                                    AssistChip(onClick = {
                                        if (targets.size == 1) values[targets.first()] = value else menu = true
                                    }, label = { Text(text) })
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        targets.forEach { tgt ->
                                            DropdownMenuItem(text = { Text(label(tgt)) }, onClick = { values[tgt] = value; menu = false })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(values.toMap()) }, enabled = values.isNotEmpty()) {
                Text(str(if (correcting) R.string.scan_apply else R.string.scan_correct_yes))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) }
                if (!correcting) TextButton(onClick = { correcting = true }) { Text(str(R.string.scan_correct)) }
            }
        },
    )
}
