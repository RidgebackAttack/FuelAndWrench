package de.spritbuch.app

import android.content.Context
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Trägt beendete Fahrten ins Fahrtenbuch ein, eine nach der anderen: Jede baut auf der vorigen auf. */
class TripSaver(private val ctx: Context, private val places: TripPlaces) {
    private val repo = ctx.repo

    suspend fun save(t: TripRecording.Finished) = saving.withLock { store(t) }

    /** Gesicherte, nicht beendete Fahrten übernehmen (Ende = letzte Lesung). */
    suspend fun recover(left: List<TripStore.Saved>) = saving.withLock {
        for (s in left) {
            if (TripStore.isKnown(s, repo.db.trips().getAllRaw())) { TripStore.clear(ctx, s.key); continue }
            DebugLog.info("Fahrtenbuch: unterbrochene Fahrt von ${s.started.dateTime()} wird nachgetragen")
            store(TripRecording.Finished(s, CompletableDeferred(s.startPlace), places.at(s.track.lastOrNull())))
        }
    }

    private suspend fun store(f: TripRecording.Finished) {
        val t = f.trip
        // Fahrtende: Stand als Kilometerstand des Fahrzeugs übernehmen (einmal synchronisieren statt alle 90 s)
        repo.launch(ObdDriveService.io) { runCatching { repo.takeObdOdometer(t.vehicleId) } }
        if (TripLog.on(ctx)) runCatching { enter(f) }.onFailure {
            // Sicherung bleibt liegen: nächster Versuch beim nächsten Start
            DebugLog.error("Fahrtenbuch: Fahrt nicht gespeichert", it)
            return
        }
        TripStore.clear(ctx, t.key)
    }

    private suspend fun enter(f: TripRecording.Finished) {
        val t = f.trip
        val prefs = Prefs(ctx)
        val v = repo.db.vehicles().get(t.vehicleId)
        val previous = repo.tripBefore(t.vehicleId, t.started, v, t.first?.let { TripKm.start(it, t.track) })
        val km = kilometers(t, v, previous)
        if (km == null) { DebugLog.info("Fahrtenbuch: keine Fahrt eingetragen – nicht gefahren oder kein Kilometerstand bekannt"); return }
        if (km.estimated) DebugLog.info("Fahrtenbuch: Adapter lieferte keine oder zu wenige Stände – Kilometer aus der GPS-Strecke geschätzt")
        val (parkedAt, parkedPlace) = parked(v, previous, km.first) ?: (null to "")
        val track = if (parkedAt == null) t.track else TripStart.track(t.track, t.started, parkedAt)
        if (track.firstOrNull() != t.track.firstOrNull()) DebugLog.info("Strecke: beginnt am letzten Abstellort (GPS kam später oder war veraltet)")
        val fix = f.startAt
        val wrong = fix != null && parkedAt != null && !TripStart.reachable(parkedAt, fix, fix.t - t.started)
        val from = (if (wrong) "" else f.startPlace.within(5_000)).ifBlank { parkedPlace }.ifBlank { places.at(track.firstOrNull()).within(10_000) }
        val to = f.endPlace.within(20_000)
        val end = maxOf(t.last?.at ?: 0, if (km.estimated) track.lastOrNull()?.t ?: 0 else 0).takeIf { it > t.started } ?: now()
        val trip = TripLog.build(v, t.started, end, km, from, to, prefs.tripDriver) ?: return
        val withRoute = track.size >= 2
        if (withRoute) Route.save(ctx, trip.id, track, t.engine)
        repo.saveTrip(trip.copy(route = withRoute))
        prefs.lastTripAt = trip.endTime
        repo.db.trips().get(trip.id)?.let { repo.autoMergeTrip(it, prefs.tripMergeMin) }
        DebugLog.info("Fahrtenbuch: Fahrt gespeichert (${trip.distance} km, ${track.size} Streckenpunkte)")
    }

    /** Gefahrene Kilometer; null, wenn sich keine Fahrt ergibt. */
    private suspend fun kilometers(t: TripStore.Saved, v: Vehicle?, previous: Trip?): TripKm.Span? {
        // Ohne zugeordneten Adapter erfasst ein anderes Gerät die Fahrt – hier würde sie doppelt geschätzt
        if (t.first == null && ObdPrefs.adapter(ctx, t.vehicleId).isEmpty()) return null
        val known = previous?.endKm?.toKm(v) ?: 0
        return TripKm.span(t.first, t.last, t.track, if (t.first == null) maxOf(known, repo.currentOdometer(t.vehicleId).toKm(v)) else known)
    }

    /** Ergebnis der Ortssuche; leer, wenn sie nicht rechtzeitig fertig wird oder scheitert. */
    private suspend fun Deferred<String>?.within(ms: Long): String =
        runCatching { withTimeoutOrNull(ms) { this@within?.await() } }.getOrNull().orEmpty()

    /**
     * Wo das Fahrzeug vor dieser Fahrt stand: Ende der vorigen Fahrt, aber nur, wenn der Kilometerstand lückenlos
     * anschließt – sonst wurde es zwischendurch ohne Aufzeichnung bewegt.
     */
    private fun parked(v: Vehicle?, previous: Trip?, firstKm: Int): Pair<GeoPt?, String>? {
        if (previous == null || abs(firstKm.toUnitOf(v) - previous.endKm) > 1) return null
        return Route.load(ctx, previous.id)?.lastOrNull() to previous.endPlace
    }

    private companion object {
        /** Gilt über den Dienst hinaus: Das Speichern läuft weiter, wenn er beendet und neu gestartet wird. */
        val saving = Mutex()
    }
}
