package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import java.io.File
import kotlin.math.PI
import kotlin.math.roundToInt

// Streckendateien auf dem Gerät; Format und Rechnung stehen in [Route] (gemeinsam mit Garage).

fun Route.dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }
/** Linie, Uhrzeiten, Geschwindigkeiten und Motorwerte einer Fahrt; bis auf die Linie darf alles fehlen. */
fun Route.files(ctx: Context, tripId: String) = SyncFiles.routeNames(tripId).map { File(dir(ctx), it) }

fun Route.save(ctx: Context, tripId: String, points: List<GeoPt>, engine: EngineLog = EngineLog()) {
    val text = pack(simplify(points))
    files(ctx, tripId).zip(listOf(text.line, text.times, text.speeds, engine.encode())).forEach { (f, s) -> if (s != null) f.writeSafely(s.toByteArray()) else f.delete() }
    routeCache.remove(tripId)
}

/** Motorwerte der Fahrt; leer, wenn keine gelesen wurden. */
fun Route.engine(ctx: Context, tripId: String): EngineLog =
    EngineLog.decode(File(dir(ctx), SyncFiles.routeEngineName(tripId)).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })

private val routeCache = android.util.LruCache<String, List<GeoPt>>(64)

/** Gespeicherte Strecke; null = keine. */
fun Route.load(ctx: Context, tripId: String): List<GeoPt>? {
    routeCache.get(tripId)?.let { return it }
    val (line, times, speeds) = files(ctx, tripId).map { f -> f.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() } }
    val pts = line?.let { runCatching { unpack(it, times, speeds) }.getOrNull() }?.takeIf { it.size >= 2 } ?: return null
    return pts.also { routeCache.put(tripId, it) }
}

/** Zwischenspeicher verwerfen (z. B. nachdem der Abgleich Zeiten und Geschwindigkeiten nachgeliefert hat). */
fun Route.forget(tripId: String) { routeCache.remove(tripId) }

fun Route.delete(ctx: Context, tripId: String) {
    files(ctx, tripId).forEach { it.delete() }
    routeCache.remove(tripId)
}

/** Zeitpunkt der Ortung nach der geprüften Uhr – die eigene Zeitangabe der Ortung stimmt nicht auf jedem Gerät. */
fun Location.takenAt(): Long = now() - (TripStart.ageMs(this).takeIf { it in 0..TripStart.FRESH_MS } ?: 0)

/** Ortung als Streckenpunkt; die Geschwindigkeit misst das GPS selbst (genauer als aus dem Abstand der Punkte). */
fun Location.toPoint(at: Long = takenAt()) = GeoPt(latitude, longitude, at, if (hasSpeed()) (speed * 3.6f).roundToInt() else null)

/** Stufen der Streckenaufzeichnung: Punktabstand (m) und Ortungsintervall (s). */
enum class GpsPreset(val distM: Int, val sec: Int) {
    VERY_EXACT(25, 1), EXACT(50, 1), BALANCED(100, 5), SAVE(100, 30);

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
class RouteRecorder(
    private val ctx: Context,
    /** Letzter Punkt vor einer Unterbrechung derselben Fahrt. */
    private val before: GeoPt? = null,
) : LocationListener {
    private val points = ArrayList<GeoPt>()
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val prefs = Prefs(ctx)
    private var provider = LocationManager.GPS_PROVIDER
    private var current: Pair<Int, Int>? = null
    /** Übergangene alte Ortungen am Anfang; begrenzt, falls ein Gerät das Alter grundsätzlich falsch angibt. */
    private var skipped = 0
    private var powerReceiver: android.content.BroadcastReceiver? = null
    @Volatile private var lastPointAt = 0L
    private val startedAt = SystemClock.elapsedRealtime()

    /** Fährt gerade: Neue Punkte kommen nur, wenn sich das Fahrzeug bewegt. */
    val moving: Boolean get() = lastPointAt > 0 && stillMs < MOVING_MS
    /** So lange kam kein neuer Punkt. */
    val stillMs: Long get() = SystemClock.elapsedRealtime() - maxOf(lastPointAt, startedAt)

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
        request(PowerHelp.powered(ctx))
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
        TrueTime.gps(l)
        val p = l.toPoint()
        synchronized(points) {
            // Ohne Empfang (Parkhaus) meldet Android zuerst gern eine gespeicherte, alte Position
            val old = TripStart.ageMs(l) > TripStart.FRESH_MS || (before != null && before.t > 0 && !TripStart.reachable(before, p, p.t - before.t))
            if (points.isEmpty() && old && skipped < MAX_SKIPPED) {
                skipped++
                DebugLog.info("Strecke: alte Position übergangen (${TripStart.ageMs(l) / 1000} s alt)")
                return
            }
            points += p
            lastPointAt = SystemClock.elapsedRealtime()
        }
        // Dawarich: jeden Punkt in die Warteschlange (nur dieses, das aufzeichnende Gerät sendet)
        Dawarich.onFix(ctx, l)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    /** Bisherige Punkte, ohne die Aufzeichnung zu beenden (zum Sichern der laufenden Fahrt). */
    fun peek(): List<GeoPt> = synchronized(points) { points.toList() }

    private companion object {
        const val MAX_SKIPPED = 5
        const val MOVING_MS = 30_000L
    }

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
    private fun file(ctx: Context, tripId: String, px: Int) = File(dir(ctx), SyncFiles.routeName(tripId) + "_${px}_c2.png")

    fun cached(ctx: Context, tripId: String, px: Int): android.graphics.Bitmap? =
        file(ctx, tripId, px).takeIf { it.isFile }?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() }

    fun delete(ctx: Context, tripId: String) {
        dir(ctx).listFiles()?.filter { it.name.startsWith(SyncFiles.routeName(tripId) + "_") }?.forEach { it.delete() }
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
        // Weißer Rand unter der Linie, damit sie sich vom Kartenhintergrund abhebt
        val casing = android.graphics.Paint(paint).apply { color = android.graphics.Color.WHITE; strokeWidth = 5f * d }
        val path = android.graphics.Path()
        pts.forEachIndexed { i, p ->
            val x = (wx(p.lon, z) - ox).toFloat(); val y = (wy(p.lat, z) - oy).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        c.drawPath(path, casing)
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
