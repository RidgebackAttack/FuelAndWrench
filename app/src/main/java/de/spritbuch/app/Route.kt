package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToLong

/** Punkt einer Streckenaufzeichnung (Grad). */
data class GeoPt(val lat: Double, val lon: Double)

/**
 * Streckenverlauf einer Fahrt: wird während der OBD-Fahrt alle ~100 m aufgezeichnet, vereinfacht und als
 * eigene kleine Datei je Fahrt gespeichert (Google-Polyline-Format) – nicht in der großen Datendatei.
 */
object Route {
    const val DIR = "routes"
    /** Toleranz der Vereinfachung in Metern (gerade Abschnitte brauchen kaum Punkte). */
    private const val SIMPLIFY_M = 15.0

    fun dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }
    fun name(tripId: String) = SafeName.part(tripId) + ".poly"
    fun file(ctx: Context, tripId: String) = File(dir(ctx), name(tripId))

    fun save(ctx: Context, tripId: String, points: List<GeoPt>) {
        file(ctx, tripId).writeText(encode(simplify(points)))
        cache.remove(tripId)
    }

    private val cache = android.util.LruCache<String, List<GeoPt>>(64)

    /** Gespeicherte Strecke; null = keine. */
    fun load(ctx: Context, tripId: String): List<GeoPt>? {
        cache.get(tripId)?.let { return it }
        val f = file(ctx, tripId)
        if (!f.isFile) return null
        return runCatching { decode(f.readText()) }.getOrNull()?.takeIf { it.size >= 2 }?.also { cache.put(tripId, it) }
    }

    fun delete(ctx: Context, tripId: String) {
        file(ctx, tripId).delete()
        cache.remove(tripId)
    }

    // --- Google-Polyline (5 Nachkommastellen ≈ 1 m) ---

    fun encode(points: List<GeoPt>): String {
        val sb = StringBuilder()
        var pLat = 0L
        var pLon = 0L
        fun put(v: Long) {
            var x = if (v < 0) (v shl 1).inv() else v shl 1
            while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
            sb.append((x + 63).toInt().toChar())
        }
        for (p in points) {
            val lat = (p.lat * 1e5).roundToLong()
            val lon = (p.lon * 1e5).roundToLong()
            put(lat - pLat); put(lon - pLon)
            pLat = lat; pLon = lon
        }
        return sb.toString()
    }

    fun decode(s: String): List<GeoPt> {
        val out = ArrayList<GeoPt>()
        var i = 0
        var lat = 0L
        var lon = 0L
        fun next(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                val b = s[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            return if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        while (i < s.length) {
            lat += next(); lon += next()
            out += GeoPt(lat / 1e5, lon / 1e5)
        }
        return out
    }

    // --- Vereinfachung (Douglas-Peucker in einer lokalen Ebene, Meter) ---

    fun simplify(points: List<GeoPt>, tol: Double = SIMPLIFY_M): List<GeoPt> {
        if (points.size <= 2) return points
        val lat0 = points.first().lat * PI / 180
        val mx = 111_320.0 * cos(lat0)
        val my = 110_540.0
        fun x(p: GeoPt) = p.lon * mx
        fun y(p: GeoPt) = p.lat * my
        val keep = BooleanArray(points.size)
        keep[0] = true; keep[points.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>().apply { add(0 to points.lastIndex) }
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (b - a < 2) continue
            val ax = x(points[a]); val ay = y(points[a]); val bx = x(points[b]); val by = y(points[b])
            val dx = bx - ax; val dy = by - ay
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            var best = -1.0
            var idx = -1
            for (k in a + 1 until b) {
                val px = x(points[k]); val py = y(points[k])
                val d = if (len < 1e-6) kotlin.math.hypot(px - ax, py - ay) else abs(dy * px - dx * py + bx * ay - by * ax) / len
                if (d > best) { best = d; idx = k }
            }
            if (best > tol) { keep[idx] = true; stack.add(a to idx); stack.add(idx to b) }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }
}

/** Stufen der Streckenaufzeichnung: Punktabstand (m) und Ortungsintervall (s). */
enum class GpsPreset(val distM: Int, val sec: Int) {
    EXACT(50, 1), BALANCED(100, 5), SAVE(100, 30);

    companion object {
        const val DIST_MIN = 25
        const val DIST_MAX = 500
        const val SEC_MIN = 1
        const val SEC_MAX = 60
        /** Passende Stufe zu den Werten, sonst null („Eigene“). */
        fun of(distM: Int, sec: Int) = entries.firstOrNull { it.distM == distM && it.sec == sec }
        /** Wirksame Werte: am Ladekabel ggf. „Genau“, sonst die eingestellten. */
        fun effective(distM: Int, sec: Int, charging: Boolean, chargeExact: Boolean): Pair<Int, Int> =
            if (charging && chargeExact) EXACT.distM to EXACT.sec else distM to sec
    }
}

/** Zeichnet während einer Fahrt GPS-Punkte auf (nur mit Standort „Immer zulassen“), Abstand/Intervall laut Einstellung. */
class RouteRecorder(private val ctx: Context) : LocationListener {
    private val points = ArrayList<GeoPt>()
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val prefs = Prefs(ctx)
    private var provider = LocationManager.GPS_PROVIDER
    private var current: Pair<Int, Int>? = null
    private var powerReceiver: android.content.BroadcastReceiver? = null

    private fun charging(): Boolean = runCatching {
        ctx.getSystemService(android.os.BatteryManager::class.java).isCharging
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun request(charging: Boolean) {
        val want = GpsPreset.effective(prefs.tripGpsDist, prefs.tripGpsSec, charging, prefs.tripGpsChargeExact)
        if (want == current) return
        runCatching { lm.removeUpdates(this) }
        lm.requestLocationUpdates(provider, want.second * 1000L, want.first.toFloat(), this, Looper.getMainLooper())
        current = want
        DebugLog.info("Strecke: alle ${want.first} m / ${want.second} s" + if (charging) " (Ladekabel)" else "")
    }

    fun start(): Boolean = runCatching {
        provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
        request(charging())
        if (prefs.tripGpsChargeExact) {
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) {
                    runCatching { request(i.action == android.content.Intent.ACTION_POWER_CONNECTED) }
                }
            }
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_POWER_CONNECTED)
                addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            }
            androidx.core.content.ContextCompat.registerReceiver(ctx, r, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            powerReceiver = r
        }
        true
    }.getOrElse { DebugLog.info("Strecke: Aufzeichnung nicht gestartet: ${it.javaClass.simpleName}"); false }

    override fun onLocationChanged(l: Location) {
        // Ungenaue Ortungen (z. B. nur Funkzelle) verwerfen
        if (l.hasAccuracy() && l.accuracy > 60f) return
        synchronized(points) { points += GeoPt(l.latitude, l.longitude) }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    /** Aufzeichnung beenden; liefert die gesammelten Punkte. */
    fun stop(): List<GeoPt> {
        runCatching { lm.removeUpdates(this) }
        powerReceiver?.let { r -> runCatching { ctx.unregisterReceiver(r) } }
        powerReceiver = null
        return synchronized(points) { points.toList() }
    }
}

/**
 * Kleine Kartenansicht einer Strecke für die Liste: wenige OSM-Kacheln, einmal geladen und mit der
 * eingezeichneten Strecke als Bild zwischengespeichert (je Fahrt nur einmal Datenverbrauch).
 */
object RouteThumbs {
    private fun dir(ctx: Context) = File(ctx.cacheDir, "routethumbs").apply { mkdirs() }
    private fun file(ctx: Context, tripId: String, px: Int) = File(dir(ctx), Route.name(tripId) + "_$px.png")

    fun cached(ctx: Context, tripId: String, px: Int): android.graphics.Bitmap? =
        file(ctx, tripId, px).takeIf { it.isFile }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }

    fun delete(ctx: Context, tripId: String) {
        dir(ctx).listFiles()?.filter { it.name.startsWith(Route.name(tripId) + "_") }?.forEach { it.delete() }
    }

    private fun wx(lon: Double, z: Int) = (lon + 180.0) / 360.0 * (256.0 * (1 shl z))
    private fun wy(lat: Double, z: Int): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return (1.0 - kotlin.math.ln(kotlin.math.tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * (256.0 * (1 shl z))
    }

    /** Bild bauen (Netz); null, wenn Kacheln nicht ladbar – dann zeigt die Liste die reine Streckenform. */
    fun build(ctx: Context, tripId: String, pts: List<GeoPt>, px: Int, lineColor: Int): android.graphics.Bitmap? {
        if (pts.size < 2) return null
        var z = 17
        while (z > 3) {
            val w = wx(pts.maxOf { it.lon }, z) - wx(pts.minOf { it.lon }, z)
            val h = wy(pts.minOf { it.lat }, z) - wy(pts.maxOf { it.lat }, z)
            if (maxOf(w, h) <= px * 0.72) break
            z--
        }
        val cx = (wx(pts.maxOf { it.lon }, z) + wx(pts.minOf { it.lon }, z)) / 2
        val cy = (wy(pts.minOf { it.lat }, z) + wy(pts.maxOf { it.lat }, z)) / 2
        val ox = cx - px / 2.0
        val oy = cy - px / 2.0
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val n = 1 shl z
        for (tx in kotlin.math.floor(ox / 256).toInt()..kotlin.math.floor((ox + px) / 256).toInt()) {
            for (ty in kotlin.math.floor(oy / 256).toInt()..kotlin.math.floor((oy + px) / 256).toInt()) {
                if (ty < 0 || ty >= n) continue
                val tile = tile(z, ((tx % n) + n) % n, ty) ?: return null
                c.drawBitmap(tile, (tx * 256 - ox).toFloat(), (ty * 256 - oy).toFloat(), null)
            }
        }
        val d = ctx.resources.displayMetrics.density
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f * d; color = lineColor
            strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val path = android.graphics.Path()
        pts.forEachIndexed { i, p ->
            val x = (wx(p.lon, z) - ox).toFloat(); val y = (wy(p.lat, z) - oy).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, paint)
        val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        fun mark(p: GeoPt, color: Int) {
            val x = (wx(p.lon, z) - ox).toFloat(); val y = (wy(p.lat, z) - oy).toFloat()
            dot.color = android.graphics.Color.WHITE; c.drawCircle(x, y, 4.5f * d, dot)
            dot.color = color; c.drawCircle(x, y, 3.2f * d, dot)
        }
        mark(pts.first(), 0xFF1D9E75.toInt()); mark(pts.last(), 0xFFD85A30.toInt())
        runCatching { file(ctx, tripId, px).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        return bmp
    }

    private fun tile(z: Int, x: Int, y: Int): android.graphics.Bitmap? = runCatching {
        val req = okhttp3.Request.Builder().url("https://tile.openstreetmap.org/$z/$x/$y.png")
            .header("User-Agent", "FuelAndWrench/${BuildConfig.VERSION_NAME} (Android; github.com/RidgebackAttack/FuelAndWrench)").build()
        Http.short.newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.bytes()?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
        }
    }.getOrNull()
}
