package de.spritbuch.app

import android.content.Context
import android.location.Location
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/** Orte zu den Punkten einer Fahrt, im Hintergrund ermittelt. */
class TripPlaces(private val ctx: Context, private val scope: CoroutineScope) {
    val on get() = TripLog.placesOn(ctx)

    /** Position jetzt; null statt einer alten, wenn das GPS nichts empfängt. */
    suspend fun locate(): Location? = runCatching { LocationHelper.current(ctx, TripStart.FRESH_MS) }.getOrNull()

    /** Ort eines Punkts; null, wenn Orte ausgeschaltet sind oder der Punkt fehlt. */
    fun at(p: GeoPt?): Deferred<String>? = if (p == null || !on) null else scope.async { TripLog.place(ctx, p.toLocation()) }

    /** Ort, an dem das Fahrzeug jetzt steht; [found] erfährt die Position. */
    fun here(found: (GeoPt) -> Unit): Deferred<String>? = if (!on) null else scope.async {
        val fix = locate() ?: return@async ""
        found(fix.toPoint(now()))
        TripLog.place(ctx, fix)
    }

    private fun GeoPt.toLocation() = Location("store").also { it.latitude = lat; it.longitude = lon }
}

/** Zustand der laufenden Fahrt – Lesungen, Strecke und Motorwerte –, bis sie [TripSaver] ins Fahrtenbuch einträgt. */
class TripRecording(private val ctx: Context, private val places: TripPlaces) {
    /** Abgeschlossene Fahrt; ihre Orte können noch in Arbeit sein. [startAt]: Ortung, aus der [startPlace] entsteht. */
    data class Finished(val trip: TripStore.Saved, val startPlace: Deferred<String>?, val endPlace: Deferred<String>?, val startAt: GeoPt? = null)

    private val lock = Any()
    @Volatile var vehicleId = ""
    /** Fahrt läuft; davor und danach gelesene Stände (Verbindungsprobe im Stand) gehören zu keiner Fahrt. */
    private var open = false
    /** Beginn und Lesungen in Zeit seit dem Hochfahren: Stellt sich die Uhr unterwegs um, bleibt die Fahrt richtig ([TrueTime]). */
    var startedAt = 0L
        private set
    private var first: TripKm.Reading? = null
    private var last: TripKm.Reading? = null
    /** Kennung der Sicherung im [TripStore]. */
    private var key = 0L
    private val track = ArrayList<GeoPt>()
    private val engine = EngineRecorder()
    private var recorder: RouteRecorder? = null
    private var startPlace: Deferred<String>? = null
    @Volatile private var startAt: GeoPt? = null
    private var endPlace: Deferred<String>? = null
    /** Verbindung getrennt, Fahrt wartet noch auf eine mögliche Rückkehr. */
    private var waiting = false

    val recordsRoute get() = recorder != null
    /** Laut GPS in Bewegung. */
    val moving get() = recorder?.moving == true
    /** So lange steht das Fahrzeug laut GPS. */
    val stillMs get() = recorder?.stillMs ?: Long.MAX_VALUE

    /** Neue Fahrt; [points]: schon vor dem Erkennen gefahrenes Stück. */
    fun begin(points: List<GeoPt> = emptyList()) = synchronized(lock) {
        open = true
        key = now()
        startedAt = SystemClock.elapsedRealtime() - (points.firstOrNull()?.let { now() - it.t } ?: 0)
        first = null; last = null
        track.clear()
        track += points
        engine.clear()
        endPlace = null
        startAt = null
        startPlace = places.here { startAt = it }
    }

    /** Streckenaufzeichnung starten, falls eingeschaltet; nach einer Unterbrechung geht es am letzten Punkt weiter. */
    fun startRoute() = synchronized(lock) {
        if (recorder == null && TripLog.routeOn(ctx)) recorder = RouteRecorder(ctx, track.lastOrNull()).takeIf { it.start() }
    }

    fun onKm(km: Int) = synchronized(lock) {
        if (!open) return@synchronized
        val r = TripKm.Reading(km, SystemClock.elapsedRealtime())
        if (first == null) first = r
        last = r
    }

    fun onEngine(at: Long, read: Map<EngineValue, Int>) = synchronized(lock) {
        if (open && recorder != null) read.forEach { (value, reading) -> engine.add(value, at, reading) }
    }

    /** Bisher gefahrene Strecke laut GPS. */
    fun gpsMeters(): Double = synchronized(lock) { (track + recorder?.peek().orEmpty()).zipWithNext().sumOf { (a, b) -> Route.meters(a, b) } }

    /** Stand der laufenden Fahrt mit richtigen Uhrzeiten. */
    private fun current(points: List<GeoPt>, from: String = ""): TripStore.Saved {
        fun TripKm.Reading.timed() = copy(at = TrueTime.at(at))
        return TripStore.Saved(key, vehicleId, TrueTime.at(startedAt), first?.timed(), last?.timed(), points, from, engine.log(TrueTime::at))
    }

    /** Laufende Fahrt sichern – übersteht so das Beenden der App und hartes Abschalten (Headunit). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun persist() = synchronized(lock) {
        if (!open) return@synchronized
        val from = startPlace?.takeIf { it.isCompleted }?.let { runCatching { it.getCompleted() }.getOrNull() }.orEmpty()
        TripStore.save(ctx, current(track + recorder?.peek().orEmpty(), from))
    }

    /** Fahrt abschließen: Was danach gelesen wird, zählt nicht mehr dazu. */
    fun finish(): Finished = synchronized(lock) {
        val points = track.toList() + recorder?.stop().orEmpty()
        recorder = null
        Finished(current(points), startPlace, endPlace, startAt).also {
            open = false
            first = null; last = null
            track.clear()
            engine.clear()
        }
    }

    /** Noch offene Fahrt abschließen (Gerät kurz aus und wieder an). */
    fun finishOpen(): Finished? = synchronized(lock) { if (open) finish() else null }

    fun disconnected() = synchronized(lock) { waiting = true }

    /** Strecke am Abstellort beenden; [fix] = letzte Ortung. */
    fun endRoute(fix: Location?) {
        synchronized(lock) {
            recorder?.let { r ->
                track += r.stop()
                fix?.takeIf { !it.hasAccuracy() || it.accuracy <= 60f }?.let {
                    track += it.toPoint(now())
                    Dawarich.onFix(ctx, it, now())
                }
            }
            recorder = null
        }
        endPlace = places.at(fix?.toPoint() ?: synchronized(lock) { track.lastOrNull() })
    }

    /** Wartezeit abgelaufen: Fahrt abschließen; null, wenn die Verbindung inzwischen wieder da ist. */
    fun finishWaiting(): Finished? = synchronized(lock) { if (!waiting) null else { waiting = false; finish() } }

    /** Verbindung wieder da, bevor die Wartezeit um war: Mit [same] Fahrzeug geht die Fahrt weiter (true), sonst ist sie zu Ende. */
    fun reconnected(same: Boolean): Pair<Boolean, Finished?> = synchronized(lock) {
        if (!waiting) return@synchronized false to null
        waiting = false
        if (!same) return@synchronized false to finish()
        true to null
    }

    /** Die Fahrt geht weiter: Der Abstellort war keiner. */
    fun forgetEnd() { endPlace?.cancel(); endPlace = null }

    fun close() { recorder?.stop(); recorder = null }
}
