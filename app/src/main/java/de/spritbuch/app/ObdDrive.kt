package de.spritbuch.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Läuft, solange das Handy mit der Freisprecheinrichtung bzw. dem Helm-Headset verbunden ist,
 * und liest alle 90 Sekunden den Kilometerstand. Beim Trennen wird ein letztes Mal gelesen.
 */
class ObdDriveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private var loop: Job? = null
    private var vehicleId = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_VEHICLE) ?: vehicleId
        when (intent?.action) {
            ACTION_LIVE -> {
                if (running == null) stopSelf() else live.toggle(vehicleId)
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                // Festeinbau: Gerät geht gleich schlafen – sofort speichern, ohne Wartezeit (Pausen führt das Zusammenführen zusammen)
                val now = intent.getBooleanExtra(EXTRA_NOW, false)
                if (loop == null && pendingStop?.isActive != true) { stopSelf(); return START_NOT_STICKY }
                if (pendingStop?.isActive == true) return START_NOT_STICKY
                DebugLog.info("OBD: Verbindung getrennt")
                live.tripEnded()
                val myGen = gen
                synchronized(tripLock) { inGrace = true }
                // Festeinbau: wach bleiben, bis Stand und Fahrt gespeichert und abgeglichen sind
                val wake = if (now) wakeLock() else null
                pendingStop = scope.launch {
                  try {
                    loop?.cancel(); loop = null
                    // Letzte Position beim Abstellen – gleichzeitig mit der letzten Lesung, das GPS ist noch warm.
                    // Sonst fehlt bei der Strecke das Stück seit dem letzten Punkt (Punktabstand) bis zum Ziel.
                    val ctx = this@ObdDriveService
                    val needFix = recorder != null || TripLog.placesOn(ctx)
                    val endFix = if (needFix) scope.async { locate() } else null
                    // Letzte Lesung kurz nach dem Abstellen: die Steuergeräte sind meist noch wach
                    withTimeoutOrNull(10_000) {
                        session?.let { s -> lock.withLock { s.km() }?.let { ObdReader.remember(ctx, vehicleId, it, s.method); onKm(it) } }
                    }
                    // Stand gleich übernehmen und abgleichen – nicht erst nach der Wartezeit (z. B. Tanken mit dem Handy)
                    runCatching { repo.takeObdOdometer(vehicleId) }
                    val fix = withTimeoutOrNull(if (now) 10_000 else 30_000) { endFix?.await() }
                    synchronized(tripLock) {
                        recorder?.let { r ->
                            track += r.stop()
                            fix?.takeIf { !it.hasAccuracy() || it.accuracy <= 60f }?.let {
                                track += it.toPoint(now())
                                Dawarich.onFix(ctx, it, now())
                            }
                        }
                        recorder = null
                    }
                    DebugLog.info("Strecke: Endpunkt " + if (fix != null) "erfasst" else "nicht erfasst")
                    Dawarich.tripEnded(ctx)
                    endPlace = placeAt(fix?.toPoint() ?: synchronized(tripLock) { track.lastOrNull() })
                    // Kurze Aussetzer der Bluetooth-Verbindung sollen die Fahrt nicht teilen: erst nach der Wartezeit beenden
                    if (!now) delay(GRACE_MS)
                    val snap = synchronized(tripLock) { if (!inGrace) null else { inGrace = false; snapshot() } } ?: return@launch
                    withContext(NonCancellable) {
                        saveTrip(snap)
                        // Festeinbau: Kilometerstand und Fahrt sofort zum Server – getankt wird mit dem Handy
                        if (now) syncOrLater("Fahrt")
                    }
                    // Nur beenden, wenn inzwischen keine neue Fahrt begonnen hat
                    if (gen == myGen) stopService()
                  } finally {
                    wake.free()
                  }
                }
            }
            else -> {
                if (id.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                try {
                    startInForeground(id)
                } catch (e: Exception) {
                    DebugLog.info("OBD: Vordergrund-Dienst abgelehnt: ${e.javaClass.simpleName} ${e.message}")
                    stopSelf(); return START_NOT_STICKY
                }
                gen++
                val (resume, old) = synchronized(tripLock) {
                    if (!inGrace) false to null
                    else { inGrace = false; if (id == vehicleId) true to null else false to snapshot() }
                }
                pendingStop?.cancel(); pendingStop = null
                if (resume) {
                    DebugLog.info("OBD: Verbindung wieder da – Fahrt geht weiter")
                    endPlace?.cancel(); endPlace = null
                    running = this
                    loop = scope.launch { drive(resume = true) }
                    return START_NOT_STICKY
                }
                if (loop?.isActive == true && id == vehicleId) return START_NOT_STICKY
                DebugLog.info("OBD: Fahrt beginnt")
                loop?.cancel()
                vehicleId = id
                running = this
                loop = scope.launch {
                    // Anderes Fahrzeug innerhalb der Wartezeit: vorige Fahrt zuerst speichern
                    old?.let { withContext(NonCancellable) { saveTrip(it) } }
                    drive(resume = false)
                }
            }
        }
        return START_NOT_STICKY
    }

    private var session: ObdSession? = null
    private val lock = Mutex()
    private val live by lazy { LiveTile(this) }

    /** Die Testseite benutzt den Adapter (er erlaubt nur eine Verbindung): Fahrterkennung pausiert, Fahrt bleibt offen. */
    @Volatile private var paused = false

    private suspend fun pauseSession() {
        paused = true
        dropSession()
    }

    /** Hält das Gerät wach, bis Stand und Fahrt gespeichert und abgeglichen sind – höchstens zwei Minuten. */
    private fun wakeLock() = runCatching {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fuelwrench:tripend")
            .apply { setReferenceCounted(false); acquire(120_000L) }
    }.getOrNull()

    private fun PowerManager.WakeLock?.free() { runCatching { if (this?.isHeld == true) release() } }

    private suspend fun dropSession() = lock.withLock { session?.close(); session = null }

    // Fahrtenbuch: Zustand der laufenden Fahrt (geschützt durch tripLock)
    private val tripLock = Any()
    /** Fahrt läuft; davor und danach gelesene Stände (Verbindungsprobe im Stand) gehören zu keiner Fahrt. */
    private var tripOpen = false
    /** Beginn und Lesungen in Zeit seit dem Hochfahren: Stellt sich die Uhr unterwegs um, bleibt die Fahrt richtig ([TrueTime]). */
    private var startedAt = 0L
    private var first: TripKm.Reading? = null
    private var last: TripKm.Reading? = null
    /** Kennung der Sicherung im [TripStore]. */
    private var tripKey = 0L
    private val track = ArrayList<GeoPt>()
    private val engineValues = EngineRecorder()
    private var lastSlowAt = 0L
    private var startPlace: Deferred<String>? = null
    /** Ortung, aus der [startPlace] entsteht – beim Speichern auf Plausibilität geprüft. */
    @Volatile private var startAt: GeoPt? = null
    private var endPlace: Deferred<String>? = null
    private var recorder: RouteRecorder? = null
    /** Verbindung getrennt, Fahrt wartet noch auf eine mögliche Rückkehr. */
    private var inGrace = false
    private var pendingStop: Job? = null
    /** Zählt jeden Start; ein später beendeter Stopp darf eine neuere Fahrt nicht beenden. */
    @Volatile private var gen = 0

    private data class TripSnap(
        val trip: TripStore.Saved, val startPlace: Deferred<String>?, val endPlace: Deferred<String>?,
        val startAt: GeoPt? = null,
    )

    /** Stand der laufenden Fahrt mit richtigen Uhrzeiten. */
    private fun current(points: List<GeoPt>, from: String = ""): TripStore.Saved {
        fun TripKm.Reading.timed() = copy(at = TrueTime.at(at))
        return TripStore.Saved(tripKey, vehicleId, TrueTime.at(startedAt), first?.timed(), last?.timed(), points, from, engineValues.log(TrueTime::at))
    }

    /** Fahrt abschließen: Was danach gelesen wird, zählt nicht mehr dazu. */
    private fun snapshot(): TripSnap {
        val pts = track.toList() + (recorder?.stop().orEmpty())
        recorder = null
        return TripSnap(current(pts), startPlace, endPlace, startAt).also {
            tripOpen = false
            first = null; last = null
            track.clear()
            engineValues.clear()
        }
    }

    /** Neue Fahrt; [points]: schon vor dem Erkennen gefahrenes Stück. */
    private fun resetTrip(points: List<GeoPt> = emptyList()) = synchronized(tripLock) {
        tripOpen = true
        tripKey = now()
        startedAt = SystemClock.elapsedRealtime() - (points.firstOrNull()?.let { now() - it.t } ?: 0)
        first = null; last = null
        track.clear()
        track += points
        engineValues.clear()
        lastSlowAt = 0
        endPlace = null
        startAt = null
        startPlace = if (TripLog.placesOn(this)) scope.async {
            val fix = locate() ?: return@async ""
            startAt = fix.toPoint(now())
            TripLog.place(this@ObdDriveService, fix)
        } else null
    }

    /** Position jetzt; null statt einer alten, wenn das GPS nichts empfängt. */
    private suspend fun locate(): Location? =
        runCatching { LocationHelper.current(this, TripStart.FRESH_MS) }.getOrNull()

    /** Ort eines Punkts, im Hintergrund ermittelt; null, wenn Orte ausgeschaltet sind oder der Punkt fehlt. */
    private fun placeAt(p: GeoPt?): Deferred<String>? =
        if (p == null || !TripLog.placesOn(this)) null else scope.async { TripLog.place(this@ObdDriveService, p.toLocation()) }

    private fun GeoPt.toLocation() = Location("store").also { it.latitude = lat; it.longitude = lon }

    /** Streckenaufzeichnung starten, falls eingeschaltet; nach einer Unterbrechung geht es am letzten Punkt weiter. */
    private fun startRecorder() = synchronized(tripLock) {
        if (recorder == null && TripLog.routeOn(this)) recorder = RouteRecorder(this, track.lastOrNull()).takeIf { it.start() }
    }

    /** Laufende Fahrt sichern – übersteht so das Beenden der App und hartes Abschalten (Headunit). */
    private fun persist() = synchronized(tripLock) {
        if (!tripOpen) return@synchronized
        val from = startPlace?.let { d -> if (d.isCompleted) runCatching { @OptIn(ExperimentalCoroutinesApi::class) d.getCompleted() }.getOrNull() else null } ?: ""
        TripStore.save(this, current(track + recorder?.peek().orEmpty(), from))
    }

    /** Gesicherte, nicht beendete Fahrten ins Fahrtenbuch übernehmen (Ende = letzte Lesung). */
    private suspend fun recover(left: List<TripStore.Saved>) = saving.withLock {
        for (s in left) {
            if (TripStore.isKnown(s, repo.db.trips().getAllRaw())) { TripStore.clear(this, s.key); continue }
            DebugLog.info("Fahrtenbuch: unterbrochene Fahrt von ${s.started.dateTime()} wird nachgetragen")
            store(TripSnap(s, CompletableDeferred(s.startPlace), placeAt(s.track.lastOrNull())))
        }
    }

    /**
     * Festeinbau (Headunit): Motor an (Drehzahl > 0) = Fahrt beginnt, Motor aus bzw. keine Antwort = Fahrt endet
     * sofort – letzte Lesung, speichern, abgleichen. Ob es weitergeht, entscheidet das Zusammenführen (Pausengrenze).
     * Schweigt der Adapter, beginnt und endet die Fahrt nach dem GPS ([MotionWatch]).
     */
    private suspend fun driveFixed() {
        val v = repo.db.vehicles().get(vehicleId)
        name = v?.name ?: ""
        live.miles = Units.dist(v) == "mi"
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        if (ObdReader.device(this, vehicleId) == null) DebugLog.info("OBD: kein Adapter zugeordnet oder keine Bluetooth-Berechtigung")
        val counting = ObdPrefs.counting(this, vehicleId)
        val motion = MotionWatch(this).also { watch = it }
        var engine = false
        /** Fahrt vom GPS erkannt; der Adapter schweigt noch. */
        var byGps = false
        var lastKmAt = 0L
        var fails = 0
        var silentSince = SystemClock.elapsedRealtime()
        var lastRpmAt = silentSince
        var renewals = 0
        var missing = 0
        var asleep = deepSleepMs()
        DebugLog.info("Festeinbau: Akku-Optimierung " + if (PowerHelp.exempt(this)) "ausgenommen" else "AKTIV – Android kann die App beenden")
        DebugLog.info("Festeinbau: warte auf laufenden Motor")
        // Lesepunkt: richtet den Adapter auf bewährtem Weg ein (wie „jetzt lesen“) und liefert gleich einen Stand
        if (!counting) readKm()
        while (scope.isActive) {
            // Pause für die Testseite: keine Abfrage – fehlende Drehzahl hieße sonst „Motor aus“
            if (paused) { delay(PAUSE_POLL_MS); continue }
            // Nach dem Tiefschlaf des Geräts ist die alte Verbindung wertlos
            val slept = deepSleepMs() - asleep
            if (slept > SLEPT_MS) {
                asleep += slept
                DebugLog.info("Festeinbau: Gerät hat ${slept / 60_000} min geschlafen – verbinde neu")
                dropSession()
            }
            // Bluetooth aus oder Adapter nicht gekoppelt: melden statt still weiterzuversuchen; läuft eine Fahrt, bleibt sie offen
            if (!bluetoothOk()) { dropSession(); delay(RPM_MS); continue }
            val read = lock.withLock {
                runCatching { connect()?.rpm() }.onFailure {
                    if (it is CancellationException) throw it
                    if (fails++ < 3 || fails % 20 == 0) DebugLog.info("OBD: Drehzahl nicht lesbar ($fails. Versuch): ${it.javaClass.simpleName} ${it.message}")
                    session?.close(); session = null
                }
            }
            val rpm = read.getOrNull()
            if (rpm != null) fails = 0
            missing = if (rpm == null) missing + 1 else 0
            // Lange keine Drehzahl, obwohl verbunden: Adapter neu einrichten (verhakter Zustand, falsches Verfahren)
            val nowMs = SystemClock.elapsedRealtime()
            if (rpm != null) {
                lastRpmAt = nowMs
                if (byGps) { byGps = false; DebugLog.info("Festeinbau: Adapter antwortet wieder") }
            }
            if (rpm != null || (engine && !byGps)) { silentSince = nowMs; renewals = 0 }
            else if (nowMs - silentSince >= renewAfter(renewals)) {
                if (renewals < 3) DebugLog.info("Festeinbau: keine Drehzahl seit ${renewAfter(renewals) / 1000} s (${session?.lastRaw ?: "keine Verbindung"}) – Adapter neu eingerichtet")
                dropSession()
                // Der Adapter braucht einen Moment, bis er die nächste Verbindung annimmt (sonst „Broken pipe“)
                delay(REOPEN_MS)
                renewals++
                if (!counting) readKm()
                silentSince = SystemClock.elapsedRealtime()
            }
            motion.set(!engine && nowMs - lastRpmAt >= SILENT_MS && gpsMayHelp())
            if (!engine && rpm == null && motion.driving) byGps = true
            val on = if (byGps) !engine || (recorder?.stillMs ?: Long.MAX_VALUE) < GPS_STOP_MS
            else engineOn(rpm, engine, missing, lost = read.isFailure, moving = recorder?.moving == true)
            if (on && !engine) {
                engine = true
                DebugLog.info("Festeinbau: " + (if (byGps) "fährt laut GPS, Adapter antwortet nicht" else "Motor an ($rpm 1/min)") + " – Fahrt beginnt")
                // Offene Fahrt (Gerät kurz aus und wieder an) sichern
                synchronized(tripLock) { if (tripOpen) snapshot() else null }?.let { repo.launch(io) { saveTrip(it) } }
                resetTrip(motion.take())
                motion.set(false)
                startRecorder()
                live.tripStarted(vehicleId)
                if (counting) countStart()
                lastKmAt = 0L
            }
            if (engine && on && rpm != null) recordEngine(rpm)
            if (engine && on && counting) countStep()
            if (engine && on && SystemClock.elapsedRealtime() - lastKmAt >= FIXED_KM_MS) {
                if (counting) countDeliver() else readKm()
                persist()
                lastKmAt = SystemClock.elapsedRealtime()
            }
            if (engine && !on) {
                engine = false
                live.tripEnded()
                DebugLog.info("Festeinbau: " + (if (byGps) "steht laut GPS" else "Motor aus") + " – Fahrt endet")
                if (counting) countEnd() else readKm()
                endFixedTrip(ended = byGps)
                byGps = false
            }
            delay(RPM_MS)
        }
    }

    private suspend fun connect(): ObdSession? =
        session ?: ObdReader.device(this, vehicleId)?.let { ObdSession.open(this, vehicleId, it) }?.also { session = it }

    /** Beobachtet das Losfahren, solange der Adapter schweigt. */
    private var watch: MotionWatch? = null
    private fun gpsMayHelp() = Prefs(this).tripGpsStart && TripLog.routeOn(this) && PowerHelp.powered(this)

    /** Zeit im Tiefschlaf seit dem Hochfahren. */
    private fun deepSleepMs() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()

    private suspend fun readKm() {
        val km = lock.withLock {
            runCatching { connect()?.let { s -> s.km()?.also { ObdReader.remember(this, vehicleId, it, s.method) } } }
                .onFailure {
                    if (it is CancellationException) throw it
                    DebugLog.info("OBD: Lesen fehlgeschlagen: ${it.javaClass.simpleName} ${it.message}")
                    session?.close(); session = null
                }.getOrNull()
        }
        if (km != null) onRead(km)
    }

    /**
     * Festeinbau: Fahrt sofort beenden. Gespeichert und abgeglichen wird im Hintergrund, damit eine neue Fahrt gleich
     * erkannt wird: der Kilometerstand sofort (getankt wird mit dem Handy), die Fahrt, sobald der Endpunkt feststeht.
     * Beendet das Headunit die App vorher, wird die Fahrt beim nächsten Start aus der Sicherung nachgetragen.
     * [ended]: Das Fahrzeug steht schon eine Weile – der letzte Streckenpunkt ist das Ziel.
     */
    private fun endFixedTrip(ended: Boolean) {
        persist()
        val recorded = recorder != null
        val snap = synchronized(tripLock) { snapshot() }
        val wake = wakeLock()
        repo.launch(io) {
            try {
                val km = launch {
                    runCatching { repo.takeObdOdometer(snap.trip.vehicleId) }
                    syncOrLater("Kilometerstand")
                }
                val fix = if (!ended && (recorded || TripLog.placesOn(this@ObdDriveService))) withTimeoutOrNull(15_000) { locate() } else null
                val end = fix?.toPoint(now())
                val track = if (end == null || !recorded || (fix.hasAccuracy() && fix.accuracy > 60f)) snap.trip.track else {
                    Dawarich.onFix(this@ObdDriveService, fix, end.t)
                    snap.trip.track + end
                }
                Dawarich.tripEnded(this@ObdDriveService)
                saveTrip(snap.copy(trip = snap.trip.copy(track = track), endPlace = placeAt(end ?: track.lastOrNull())))
                km.join()
                syncOrLater("Fahrt")
            } finally {
                wake.free()
            }
        }
    }

    private fun onKm(km: Int) = synchronized(tripLock) {
        if (!tripOpen) return@synchronized
        val r = TripKm.Reading(km, SystemClock.elapsedRealtime())
        if (first == null) first = r
        last = r
    }

    /** Motorwerte zur Strecke aufzeichnen: [rpm] und die schnellen Werte jedes Mal, die trägen alle paar Sekunden; die Live-Kachel zeigt sie an. */
    private suspend fun recordEngine(rpm: Int) {
        val tile = live.takeIf { it.visible }
        if (recorder == null && tile == null) return
        val at = SystemClock.elapsedRealtime()
        val slow = at - lastSlowAt >= (if (tile != null) LIVE_MS else SLOW_MS)
        if (slow) lastSlowAt = at
        val wanted = (if (recorder != null) EngineValue.entries else tile?.values.orEmpty().mapNotNull { it.engine }).filter { slow || it in FAST }.toSet() - EngineValue.RPM
        val read = lock.withLock { runCatching { connect()?.read(wanted) }.getOrNull() }.orEmpty() + (EngineValue.RPM to rpm)
        if (tile != null) tile.update(read, if (LiveValue.SPEED in tile.values) lock.withLock { runCatching { connect()?.speed() }.getOrNull() } else null)
        synchronized(tripLock) { if (tripOpen && recorder != null) read.forEach { (value, reading) -> engineValues.add(value, at, reading) } }
    }

    private suspend fun drive(resume: Boolean) {
        // Unterbrochene Fahrt (App beendet, Gerät hart abgeschaltet) zuerst nachtragen
        if (!resume) TripStore.all(this).takeIf { it.isNotEmpty() }?.let { left -> repo.launch(io) { recover(left) } }
        if (FixedInstall.vehicle(this) == vehicleId) { driveFixed(); return }
        if (!resume) resetTrip()
        startRecorder()
        val v = repo.db.vehicles().get(vehicleId)
        name = v?.name ?: ""
        live.miles = Units.dist(v) == "mi"
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        var fails = 0
        if (ObdReader.device(this, vehicleId) == null) DebugLog.info("OBD: kein Adapter zugeordnet oder keine Bluetooth-Berechtigung")
        val counting = ObdPrefs.counting(this, vehicleId)
        if (counting) { countStart(); live.tripStarted(vehicleId) }
        var lastKmAt = 0L
        while (scope.isActive && SystemClock.elapsedRealtime() - startedAt < MAX_MS) {
            if (paused) { delay(PAUSE_POLL_MS); continue }
            // Mitzählen: jede Sekunde die Geschwindigkeit, alle 30 s den Stand weitergeben
            if (counting) {
                countStep()
                lock.withLock { runCatching { connect()?.rpm() }.getOrNull() }?.let { recordEngine(it) }
                if (SystemClock.elapsedRealtime() - lastKmAt >= FIXED_KM_MS) { countDeliver(); lastKmAt = SystemClock.elapsedRealtime() }
                delay(RPM_MS)
                continue
            }
            val km = lock.withLock {
                runCatching {
                    val s = connect()
                    s?.km()?.also { ObdReader.remember(this, vehicleId, it, s.method) }
                }.onFailure {
                    if (it is CancellationException) throw it
                    if (fails++ < 3) DebugLog.info("OBD: Lesen fehlgeschlagen: ${it.javaClass.simpleName} ${it.message}")
                    session?.close(); session = null
                }.getOrNull()
            }
            if (km != null && fails > 0) { DebugLog.info("OBD: Lesen klappt wieder"); fails = 0 }
            if (km != null) onRead(km) else persist()
            delay(if (km != null) INTERVAL_MS else RETRY_MS)
        }
        // Höchstdauer erreicht
        val snap = synchronized(tripLock) { snapshot() }
        val myGen = gen
        withContext(NonCancellable) { saveTrip(snap) }
        if (gen == myGen) stopService()
    }

    private var name = ""

    // Kilometer mitzählen (Fahrzeuge ohne lesbaren Stand)
    private var count = KmCount()
    private var countMetersAtStart = 0.0
    private var lastSpeedAt = 0L

    /** Fahrtbeginn: neuesten echten Stand übernehmen, Zählung fortsetzen. */
    private suspend fun countStart() {
        KmCounter.rebase(this, vehicleId)
        count = KmCounter.get(this, vehicleId)
        countMetersAtStart = count.meters
        lastSpeedAt = 0L
    }

    /** Eine Geschwindigkeit lesen und die Strecke seit der letzten Messung aufsummieren. */
    private suspend fun countStep() {
        val kmh = lock.withLock { runCatching { connect()?.speed() }.getOrNull() }
        val at = SystemClock.elapsedRealtime()
        if (kmh != null && lastSpeedAt > 0) count = count.add(kmh, minOf(at - lastSpeedAt, KmCount.MAX_STEP_MS), now())
        lastSpeedAt = if (kmh != null) at else 0L
    }

    /** Zählstand sichern und wie einen gelesenen Stand weitergeben (Fahrtenbuch, Fahrzeug, Abgleich). */
    private suspend fun countDeliver() {
        if (count.baseAt > 0) count = count.copy(delivered = count.estimate)
        KmCounter.put(this, vehicleId, count)
        if (count.baseAt == 0L) return
        ObdReader.remember(this, vehicleId, count.estimate, "")
        onRead(count.estimate)
    }

    /** Fahrtende: Fehlte die Geschwindigkeit großteils, zählt die GPS-Strecke der Fahrt. */
    private suspend fun countEnd() {
        val counted = count.meters - countMetersAtStart
        val gps = synchronized(tripLock) { (track + recorder?.peek().orEmpty()).zipWithNext().sumOf { (a, b) -> Route.meters(a, b) } }
        if (gps > 1000 && counted < gps / 2) {
            DebugLog.info("Kilometer mitzählen: Geschwindigkeit lückenhaft – GPS-Strecke übernommen")
            count = count.copy(meters = countMetersAtStart + gps, countedAt = now())
        }
        countDeliver()
    }

    /** Neuer Stand: Mitteilung zeigt ihn, fällige Erinnerungen (z. B. Radschrauben) melden sich gleich. */
    private suspend fun onRead(km: Int) {
        onKm(km)
        persist()
        val v = repo.db.vehicles().get(vehicleId)
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, km.toUnitOf(v).dist(v?.distanceUnit ?: "km"))) }
        runCatching { ReminderChecker.check(this, vehicleId) }
    }

    /** Für ObdReader: über die bestehende Verbindung lesen. */
    private suspend fun readVia(id: String): Int? {
        if (id != vehicleId) return null
        val s = session ?: return null
        return withTimeoutOrNull(8_000) { lock.withLock { runCatching { s.km() }.getOrNull() } }
            ?.also { ObdReader.remember(this, vehicleId, it, s.method) }
    }

    /**
     * Sofort abgleichen; klappt es nicht (beim Abstellen ist das Netz oft schon weg), wird es nachgeholt,
     * sobald wieder Netz da ist – auch wenn die App bis dahin beendet wurde.
     */
    private suspend fun syncOrLater(what: String) {
        val r = runCatching { SyncManager.sync(this) }.getOrNull()
        if (r?.ok == true) DebugLog.info("Festeinbau: $what abgeglichen")
        else {
            DebugLog.info("Festeinbau: $what nicht abgeglichen (${r?.message ?: "Fehler"}) – wird nachgeholt, sobald Netz da ist")
            SyncScheduler.syncSoon(this, 30)
        }
    }

    /** Fahrt ins Fahrtenbuch und Kilometerstand übernehmen – eine nach der anderen, jede baut auf der vorigen auf. */
    private suspend fun saveTrip(st: TripSnap) = saving.withLock { store(st) }

    private suspend fun store(st: TripSnap) {
        val t = st.trip
        // Fahrtende: Stand als Kilometerstand des Fahrzeugs übernehmen (einmal synchronisieren statt alle 90 s)
        repo.launch(io) { runCatching { repo.takeObdOdometer(t.vehicleId) } }
        if (TripLog.on(this)) runCatching {
            val v = repo.db.vehicles().get(t.vehicleId)
            val prev = repo.tripBefore(t.vehicleId, t.started, v, t.first?.let { TripKm.start(it, t.track) })
            val known = prev?.endKm?.toKm(v) ?: 0
            // Ohne zugeordneten Adapter erfasst ein anderes Gerät die Fahrt – hier würde sie doppelt geschätzt
            val km = if (t.first == null && ObdPrefs.adapter(this, t.vehicleId).isEmpty()) null
            else TripKm.span(t.first, t.last, t.track, if (t.first == null) maxOf(known, repo.currentOdometer(t.vehicleId).toKm(v)) else known)
            if (km == null) { DebugLog.info("Fahrtenbuch: keine Fahrt eingetragen – nicht gefahren oder kein Kilometerstand bekannt"); return@runCatching }
            if (km.estimated) DebugLog.info("Fahrtenbuch: Adapter lieferte keine oder zu wenige Stände – Kilometer aus der GPS-Strecke geschätzt")
            val (parkedAt, parkedPlace) = parked(v, prev, km.first) ?: (null to "")
            val track = if (parkedAt == null) t.track else TripStart.track(t.track, t.started, parkedAt)
            if (track.firstOrNull() != t.track.firstOrNull()) DebugLog.info("Strecke: beginnt am letzten Abstellort (GPS kam später oder war veraltet)")
            val fix = st.startAt
            val wrong = fix != null && parkedAt != null && !TripStart.reachable(parkedAt, fix, fix.t - t.started)
            val from = (if (wrong) "" else st.startPlace.within(5_000)).ifBlank { parkedPlace }.ifBlank { placeAt(track.firstOrNull()).within(10_000) }
            val to = st.endPlace.within(20_000)
            val end = maxOf(t.last?.at ?: 0, if (km.estimated) track.lastOrNull()?.t ?: 0 else 0).takeIf { it > t.started } ?: now()
            TripLog.build(v, t.started, end, km, from, to, Prefs(this).tripDriver)?.let { trip ->
                val withRoute = track.size >= 2
                if (withRoute) Route.save(this, trip.id, track, t.engine)
                repo.saveTrip(trip.copy(route = withRoute))
                Prefs(this).lastTripAt = trip.endTime
                repo.db.trips().get(trip.id)?.let { repo.autoMergeTrip(it, Prefs(this).tripMergeMin) }
                DebugLog.info("Fahrtenbuch: Fahrt gespeichert (${trip.distance} km, ${track.size} Streckenpunkte)")
            }
        }.onFailure {
            // Sicherung bleibt liegen: nächster Versuch beim nächsten Start
            DebugLog.error("Fahrtenbuch: Fahrt nicht gespeichert", it)
            return
        }
        TripStore.clear(this, t.key)
    }

    /** Ergebnis der Ortssuche; leer, wenn sie nicht rechtzeitig fertig wird oder scheitert. */
    private suspend fun Deferred<String>?.within(ms: Long): String =
        runCatching { withTimeoutOrNull(ms) { this@within?.await() } }.getOrNull().orEmpty()

    /**
     * Wo das Fahrzeug vor dieser Fahrt stand: Ende der vorigen Fahrt, aber nur, wenn der Kilometerstand lückenlos
     * anschließt – sonst wurde es zwischendurch ohne Aufzeichnung bewegt.
     */
    private fun parked(v: Vehicle?, prev: Trip?, firstKm: Int): Pair<GeoPt?, String>? {
        if (prev == null || abs(firstKm.toUnitOf(v) - prev.endKm) > 1) return null
        return Route.load(this, prev.id)?.lastOrNull() to prev.endPlace
    }

    private fun stopService() {
        session?.close(); session = null
        running = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        live.screenTurned()
    }

    override fun onDestroy() {
        recorder?.stop(); recorder = null
        watch?.set(false)
        live.close()
        session?.close()
        if (running === this) running = null
        scope.cancel()
        super.onDestroy()
    }

    private fun startInForeground(id: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.obd_channel), NotificationManager.IMPORTANCE_LOW))
        // Standort nur mit Fahrtenbuch-Orten/-Strecke und Freigabe „Immer zulassen“ (sonst verweigert Android den Start)
        val loc = TripLog.placesOn(this) || TripLog.routeOn(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or (if (loc) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification("", null), type)
    }

    /** Bluetooth-Problem, das die Benachrichtigung anzeigt (null = alles in Ordnung). */
    @Volatile private var btProblem: String? = null

    /** Warum der Adapter gerade nicht erreichbar ist – oder null. */
    @SuppressLint("MissingPermission")
    private fun bluetoothProblem(): String? {
        val bt = getSystemService(BluetoothManager::class.java)?.adapter ?: return getString(R.string.obd_bt_none)
        if (!bt.isEnabled) return getString(R.string.obd_bt_off)
        val dev = ObdReader.device(this, vehicleId) ?: return getString(R.string.obd_bt_unassigned)
        if (runCatching { dev.bondState }.getOrNull() != BluetoothDevice.BOND_BONDED) return getString(R.string.obd_bt_unpaired)
        return null
    }

    /** Bluetooth prüfen; ändert sich der Zustand, ins Protokoll und in die Benachrichtigung. true = Adapter erreichbar. */
    private fun bluetoothOk(): Boolean {
        val p = bluetoothProblem()
        if (p != btProblem) {
            DebugLog.info(if (p != null) "OBD: $p" else "OBD: Bluetooth wieder bereit – verbinde neu")
            btProblem = p
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        }
        return p == null
    }

    private fun notification(name: String, km: String?): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 7, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Fuel & Wrench")
            .setContentText(
                when {
                    btProblem != null -> getString(R.string.obd_notif_problem, btProblem)
                    km != null -> listOf(name, km).filter { it.isNotBlank() }.joinToString(" · ")
                    name.isEmpty() -> getString(R.string.obd_notif_plain)
                    else -> getString(R.string.obd_notif_text, name)
                },
            )
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .apply {
                if (LiveTile.possible(this@ObdDriveService, vehicleId) && LiveTile.allowed(this@ObdDriveService)) addAction(
                    0, getString(R.string.live_title),
                    PendingIntent.getService(this@ObdDriveService, 8, Intent(this@ObdDriveService, ObdDriveService::class.java).setAction(ACTION_LIVE), PendingIntent.FLAG_IMMUTABLE),
                )
            }
            .build()
    }

    companion object {
        const val ACTION_START = "de.spritbuch.app.OBD_START"
        const val ACTION_STOP = "de.spritbuch.app.OBD_STOP"
        /** Live-Kachel ein- oder ausblenden. */
        const val ACTION_LIVE = "de.spritbuch.app.LIVE"
        const val EXTRA_VEHICLE = "vehicle"
        const val EXTRA_NOW = "now"
        private const val CHANNEL = "obd"
        private const val NOTIF_ID = 4812
        private const val INTERVAL_MS = 90_000L
        // Festeinbau: Drehzahl jede Sekunde (Fahrtbeginn und -ende), Kilometerstand alle 30 s
        private const val RPM_MS = 1_000L
        private const val FIXED_KM_MS = 30_000L
        // Motorwerte: Drücke springen und werden jede Sekunde gelesen, die trägen seltener, mit Live-Kachel öfter
        private val FAST = setOf(EngineValue.BOOST, EngineValue.RAIL)
        private const val SLOW_MS = 10_000L
        private const val LIVE_MS = 3_000L
        private const val RETRY_MS = 30_000L
        private const val REOPEN_MS = 1_500L
        /** Ab dieser Dauer gilt das Gerät als eingeschlafen (kurze Aussetzer schaden der Verbindung nicht). */
        private const val SLEPT_MS = 60_000L
        private const val MAX_MS = 8 * 3_600_000L
        /** So lange darf die Bluetooth-Verbindung weg sein, ohne dass die Fahrt endet. */
        private const val GRACE_MS = 120_000L
        private const val PAUSE_POLL_MS = 2_000L
        /** So lange ohne Antwort des Adapters, dann achtet das GPS auf den Fahrtbeginn. */
        private const val SILENT_MS = 20_000L
        /** So lange Stillstand beendet eine Fahrt, die nur das GPS kennt (länger als jede Ampel). */
        private const val GPS_STOP_MS = 180_000L
        /**
         * Läuft der Motor? Drehzahl 0 = aus (sofort); fehlt nur die Antwort, erst nach [MISSING_END] Abfragen hintereinander.
         * Ist die Verbindung zum Adapter abgerissen ([lost]), läuft die Fahrt weiter, solange sich das Fahrzeug bewegt.
         */
        fun engineOn(rpm: Int?, before: Boolean, missing: Int, lost: Boolean, moving: Boolean): Boolean = when {
            rpm != null -> rpm > 0
            !before -> false
            else -> missing < MISSING_END || (lost && moving)
        }

        /** So viele Abfragen ohne Antwort hintereinander gelten als „Motor aus“ (eine einzelne kann verloren gehen). */
        private const val MISSING_END = 3
        /**
         * So lange ohne Drehzahl, dann wird die Verbindung zum Adapter neu eingerichtet: erst nach 15 s (eine
         * Verfahrenssuche des Adapters braucht bis zu 8 s), dann nach 30 s, danach jede Minute.
         */
        private fun renewAfter(done: Int) = when (done) { 0 -> 15_000L; 1 -> 30_000L; else -> 60_000L }

        @Volatile private var running: ObdDriveService? = null
        /** Hintergrundarbeit; die Testfahrten setzen hier einen Zeitraffer ein. */
        @Volatile internal var io: CoroutineDispatcher = Dispatchers.IO
        /** Gilt über den Dienst hinaus: Das Speichern läuft weiter, wenn er beendet und neu gestartet wird. */
        private val saving = Mutex()

        /** Fahrterkennung gibt den Adapter frei (für die Testseite); true, wenn sie lief. */
        suspend fun pause(): Boolean = running?.pauseSession()?.let { true } ?: false

        /** Fahrterkennung darf den Adapter wieder benutzen und verbindet sich beim nächsten Durchlauf neu. */
        fun resume() { running?.paused = false }

        /** Live-Kachel von Hand ein- oder ausblenden; false, wenn dieses Fahrzeug gerade nicht verbunden ist. */
        fun toggleLive(vehicleId: String): Boolean = running?.takeIf { it.vehicleId == vehicleId }?.let { it.live.toggle(vehicleId); true } ?: false

        suspend fun readNow(vehicleId: String): Int? = running?.readVia(vehicleId)
        fun runningFor(vehicleId: String) = running?.vehicleId == vehicleId

        fun start(ctx: Context, vehicleId: String) = runCatching {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, ObdDriveService::class.java).setAction(ACTION_START).putExtra(EXTRA_VEHICLE, vehicleId),
            )
        }.onFailure { DebugLog.info("OBD: Dienst nicht gestartet: ${it.javaClass.simpleName}") }

        fun stop(ctx: Context, now: Boolean = false) {
            if (running == null) return
            runCatching { ctx.startService(Intent(ctx, ObdDriveService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_NOW, now)) }
        }
    }
}

/** Erkennt Fahrtbeginn und -ende an der Bluetooth-Verbindung zur Freisprecheinrichtung bzw. zum Helm-Headset. */
class ObdTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val ids = ObdPrefs.vehiclesForTrigger(ctx, dev.address)
        if (ids.isEmpty()) return
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            // Profil-Meldungen (Freisprechen, Audio): nur „verbunden“/„getrennt“, keine Zwischenstände
            else -> when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                BluetoothProfile.STATE_CONNECTED -> true
                BluetoothProfile.STATE_DISCONNECTED -> false
                else -> return
            }
        }
        val via = intent.action?.substringAfterLast('.') ?: ""
        DebugLog.info("OBD: Auslöser ${if (connected) "verbunden" else "getrennt"} ($via)")
        // Mehrere Meldungen je Verbinden schaden nicht: ein laufender Dienst ignoriert den zweiten Start.
        // Beendet wird nur, wenn die ganze Verbindung weg ist – Audio allein trennt sich auch während der Fahrt.
        when {
            connected -> ObdDriveService.start(ctx, ids.first())
            intent.action == BluetoothDevice.ACTION_ACL_DISCONNECTED -> ObdDriveService.stop(ctx)
        }
    }
}
