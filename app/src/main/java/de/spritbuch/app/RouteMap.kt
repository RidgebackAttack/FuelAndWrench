package de.spritbuch.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/** Strecke einer Fahrt (aus der lokalen Datei); null, solange keine da ist. */
@Composable
fun rememberRoute(t: Trip): List<GeoPt>? {
    val ctx = LocalContext.current
    val pts by produceState<List<GeoPt>?>(null, t.id, t.route, t.updatedAt) {
        value = if (t.route) withContext(Dispatchers.IO) { Route.load(ctx, t.id) } else null
    }
    return pts
}

@Composable
internal fun MiniMap(tripId: String, pts: List<GeoPt>) {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { 56.dp.roundToPx() }
    val color = ROUTE_COLORS[0].toArgb()
    val img by produceState<ImageBitmap?>(RouteThumbs.cached(ctx, tripId, px)?.asImageBitmap(), tripId, pts) {
        if (value == null) value = withContext(Dispatchers.IO) { RouteThumbs.build(ctx, tripId, pts, px, color) }?.asImageBitmap()
    }
    val i = img
    if (i != null) Image(i, contentDescription = null, modifier = Modifier.fillMaxSize())
    else RouteThumb(pts, Modifier.fillMaxSize().padding(6.dp))
}

/** Form der Strecke, eingepasst; Start grün, Ziel rot. */
@Composable
fun RouteThumb(pts: List<GeoPt>, modifier: Modifier = Modifier) {
    val line = ROUTE_COLORS[0]
    Canvas(modifier) {
        val k = cos(pts.first().lat * Math.PI / 180)
        val xs = pts.map { it.lon * k }
        val ys = pts.map { it.lat }
        val w = (xs.max() - xs.min()).coerceAtLeast(1e-6)
        val h = (ys.max() - ys.min()).coerceAtLeast(1e-6)
        val scale = minOf(size.width / w, size.height / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(i: Int) = Offset((ox + (xs[i] - xs.min()) * scale).toFloat(), (oy + (ys.max() - ys[i]) * scale).toFloat())
        val path = Path().apply { moveTo(p(0).x, p(0).y); for (i in 1 until pts.size) lineTo(p(i).x, p(i).y) }
        drawPath(path, Color.White, style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(ROUTE_START, 3.dp.toPx(), p(0))
        drawCircle(ROUTE_END, 3.dp.toPx(), p(pts.lastIndex))
    }
}

val ROUTE_START = Color(0xFF1D9E75)
val ROUTE_END = Color(0xFFD85A30)
val ROUTE_PAUSE = Color(0xFFBA7517)

/** Streckenfarben je Abschnitt (nach jeder Pause die nächste): kräftig, nicht Grün/Gelb/Orange (Pins) und nicht Hellblau (Wasser). */
val ROUTE_COLORS = listOf(0xFF1A3FB8, 0xFF8E24AA, 0xFFC2185B, 0xFF00838F, 0xFF455A64).map { Color(it) }

/** Beschriftete Markierung: Schild mit Text über einem Punkt in der Farbe der Art. */
private fun pinBitmap(label: String, color: Int, bg: Int, fg: Int, density: Float, below: Boolean = false): Bitmap {
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * density; this.color = fg; typeface = Typeface.DEFAULT_BOLD }
    val pad = 6f * density
    val dotR = 6f * density
    val bar = 4f * density
    val tw = text.measureText(label)
    val boxH = text.textSize + 2 * pad
    val w = (tw + 2 * pad + bar).toInt() + 2
    val h = (boxH + 4 * density + 2 * dotR).toInt() + 2
    val bmp = createBitmap(maxOf(w, (2 * dotR).toInt() + 2), h)
    val c = android.graphics.Canvas(bmp)
    // Schild über dem Punkt, beim Ziel darunter
    val top = if (below) h - boxH else 0f
    c.save(); c.translate(0f, top)
    val box = RectF(0f, 0f, w - 1f, boxH)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.color = bg; c.drawRoundRect(box, 6f * density, 6f * density, fill)
    fill.color = color; c.drawRoundRect(RectF(0f, 0f, bar + 6f * density, boxH), 6f * density, 6f * density, fill)
    fill.color = bg; c.drawRect(bar, 0f, bar + 6f * density, boxH, fill)
    c.drawText(label, bar + pad, pad - text.ascent() - (text.descent() + text.ascent() + text.textSize) / 2 + text.textSize / 2 - text.descent() / 2, text)
    c.restore()
    val cx = bmp.width / 2f
    val cy = if (below) dotR + 1 else h - dotR - 1
    fill.color = android.graphics.Color.WHITE; c.drawCircle(cx, cy, dotR, fill)
    fill.color = color; c.drawCircle(cx, cy, dotR - 1.5f * density, fill)
    return bmp
}

/**
 * OSM-Karte mit der Strecke; [interactive] = verschieben/zoomen erlaubt. [segments] = mehrere Fahrten
 * (Tagesansicht), [pins] = beschriftete Markierungen für Start, Pausen und Ziel, [speed] = Linie nach Geschwindigkeit
 * gefärbt, [cursor] = im Verlauf gewählter Punkt, [section] = dort vergrößerter Ausschnitt.
 */
@Composable
fun RouteMap(
    pts: List<GeoPt>, interactive: Boolean, modifier: Modifier = Modifier,
    segments: List<List<GeoPt>> = listOf(pts), pins: List<TripPin> = emptyList(),
    speed: RouteSpeed? = null, cursor: GeoPt? = null, section: TimeWindow? = null, onStop: (RouteSpeed.Stop) -> Unit = {},
) {
    val pinBg = MaterialTheme.colorScheme.surface.toArgb()
    val pinText = MaterialTheme.colorScheme.onSurface.toArgb()
    val ctx = LocalContext.current
    val mapView = rememberMapView(interactive)
    val shownSection = rememberUpdatedState(section)
    val cursorDot = remember { routeDot(mapView, android.graphics.Color.WHITE, 0xFF1B1B1F.toInt()) }
    AndroidView(
        factory = { mapView },
        modifier = modifier.clipToBounds(),
        update = { mv ->
            if (mv.overlays.isEmpty()) {
                val geo = pts.map { GeoPoint(it.lat, it.lon) }
                // Jede Fahrt und jeder Abschnitt nach einer Pause in der nächsten Farbe, mit weißem Rand darunter
                val parts = segments.flatMap { Route.splitAtPauses(it) }.filter { it.size >= 2 }
                for (seg in parts) mv.overlays.add(mv.line(seg, android.graphics.Color.WHITE, 7f))
                if (speed != null) mv.overlays.addAll(speedOverlays(mv, speed, pinBg, pinText, mv::line, shownSection::value, onStop))
                else for ((i, seg) in parts.withIndex()) mv.overlays.add(mv.line(seg, ROUTE_COLORS[i % ROUTE_COLORS.size].toArgb(), 4f))
                if (pins.isEmpty()) mv.overlays.addAll(mv.ends(geo))
                else for (pin in pins) {
                    val color = when (pin.kind) {
                        TripPin.Kind.START -> ROUTE_START
                        TripPin.Kind.PAUSE -> ROUTE_PAUSE
                        TripPin.Kind.END -> ROUTE_END
                    }.toArgb()
                    val label = when (pin.kind) {
                        TripPin.Kind.START -> str(R.string.pin_start, pin.time.time())
                        TripPin.Kind.PAUSE -> str(R.string.pin_pause, durText(pin.pauseMs / 60_000L))
                        TripPin.Kind.END -> str(R.string.pin_end, pin.time.time())
                    }
                    // Ziel-Schild unter dem Punkt, damit es bei Rundfahrten den Start nicht verdeckt
                    mv.overlays.add(mapPin(mv, pin.at, label, color, pinBg, pinText, below = pin.kind == TripPin.Kind.END))
                }
                // Pflichthinweis der OpenStreetMap-Lizenz
                mv.overlays.add(CopyrightOverlay(ctx).apply { setTextSize(10) })
                mv.fitRoute(BoundingBox.fromGeoPointsSafe(geo))
            }
            // Gewählter Punkt: liegt immer obenauf
            mv.overlays.remove(cursorDot)
            if (cursor != null) {
                cursorDot.position = GeoPoint(cursor.lat, cursor.lon)
                mv.overlays.add(cursorDot)
            }
            mv.invalidate()
        },
    )
}

/** Farben der beiden Fahrten beim Aufteilen. */
internal val SPLIT_COLORS = listOf(ROUTE_COLORS[0], ROUTE_COLORS[2])

/** Kleine Karte beim Aufteilen einer Fahrt: beide Teile in ihrer Farbe, dazwischen die Trennstelle; sie darf wandern. */
@Composable
fun SplitMap(first: List<GeoPt>, second: List<GeoPt>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val mapView = rememberMapView(interactive = false)
    val white = android.graphics.Color.WHITE
    val lines = remember { (listOf(white to 7f) + SPLIT_COLORS.map { it.toArgb() to 4f }).map { (color, width) -> mapView.line(emptyList(), color, width) } }
    val cut = remember { routeDot(mapView, 0xFF1B1B1F.toInt(), white) }
    AndroidView(
        factory = { mapView },
        modifier = modifier.clipToBounds(),
        update = { mv ->
            val whole = first + second
            if (mv.overlays.isEmpty()) {
                val geo = whole.map { GeoPoint(it.lat, it.lon) }
                mv.overlays.addAll(lines + mv.ends(geo) + cut + CopyrightOverlay(ctx).apply { setTextSize(10) })
                mv.fitRoute(BoundingBox.fromGeoPointsSafe(geo))
            }
            lines.zip(listOf(whole, first, second)) { line, pts -> line.setPoints(pts.map { GeoPoint(it.lat, it.lon) }) }
            cut.position = first.last().let { GeoPoint(it.lat, it.lon) }
            mv.invalidate()
        },
    )
}

/** Streckenlinie; [width] in dp. */
private fun MapView.line(pts: List<GeoPt>, color: Int, width: Float) = Polyline(this).apply {
    setPoints(pts.map { GeoPoint(it.lat, it.lon) })
    outlinePaint.color = color
    outlinePaint.strokeWidth = width * resources.displayMetrics.density
    outlinePaint.strokeCap = Paint.Cap.ROUND
    outlinePaint.strokeJoin = Paint.Join.ROUND
}

/** Punkte für Start und Ziel. */
private fun MapView.ends(geo: List<GeoPoint>) = listOf(geo.first() to ROUTE_START, geo.last() to ROUTE_END)
    .map { (at, color) -> routeDot(this, color.toArgb(), android.graphics.Color.WHITE).apply { position = at } }

/** Ganze Strecke zeigen, auch nachdem die Karte ihre Größe geändert hat – solange niemand selbst gezoomt hat. */
private fun MapView.fitRoute(box: BoundingBox) {
    var fitted = 0.0
    fun fit() {
        // Rand für die Schilder von Start und Ziel und den Kartenhinweis am unteren Rand
        val border = minOf(58 * resources.displayMetrics.density, minOf(width, height) * 0.2f).toInt()
        zoomToBoundingBox(box, false, border)
        fitted = zoomLevelDouble
    }
    if (width > 0 && height > 0) fit() else addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
    addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        val resized = oldR > oldL && (r - l != oldR - oldL || b - t != oldB - oldT)
        if (resized && zoomLevelDouble == fitted) post { fit() }
    }
}

/** Runder Punkt auf der Karte; [size] in Pixeln. */
fun routeDot(mv: MapView, fill: Int, rim: Int, size: Int = 36) = Marker(mv).apply {
    icon = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill); setStroke(4, rim); setSize(size, size)
    }
    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
    setInfoWindow(null)
}

/** Punkt mit Schild auf der Karte; der Punkt (unten bzw. oben im Bild) liegt auf der Strecke. */
fun mapPin(mv: MapView, at: GeoPt, label: String, color: Int, bg: Int, fg: Int, below: Boolean = false) = Marker(mv).apply {
    val density = mv.resources.displayMetrics.density
    val bmp = pinBitmap(label, color, bg, fg, density, below)
    val dotR = 6f * density
    position = GeoPoint(at.lat, at.lon)
    icon = bmp.toDrawable(mv.resources)
    setAnchor(0.5f, (if (below) dotR + 1 else bmp.height - dotR - 1) / bmp.height)
    setInfoWindow(null)
    title = label
}
