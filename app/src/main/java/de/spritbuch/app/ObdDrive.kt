package de.spritbuch.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Eine offene Verbindung zum Adapter, die den Kilometerstand liest.
 * Zuerst der Standardwert (PID A6), sonst bei Autos BMW-Fußraummodul (Kennung 1700).
 */
class ObdSession(private val elm: Elm327, private val bike: Boolean, var method: String) {
    private var mode = ""
    /** Erkanntes OBD-Protokoll (ATDPN), damit nach dem BMW-Modus nicht jedes Mal neu gesucht wird. */
    private var proto = ""

    /** Letzte Antwort auf die Drehzahl-Abfrage – fürs Protokoll, wenn der Motor nicht erkannt wird. */
    var lastRaw = ""
        private set

    private suspend fun init() {
        if (mode.isNotEmpty()) return
        elm.cmd("ATZ", 3000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0")) elm.cmd(c)
        // Verfahren immer ausdrücklich setzen – nach dem Zurücksetzen gilt sonst, was der Adapter zuletzt gespeichert hat
        elm.cmd(if (proto.isEmpty()) "ATSP0" else "ATSP$proto")
        mode = "std"
    }

    /** Drehzahl (PID 0C); null = Motorsteuergerät antwortet nicht (Zündung aus). */
    suspend fun rpm(): Int? {
        init()
        standard()
        val r = elm.cmd("010C", if (proto.isEmpty()) 8000 else 1500).also { lastRaw = it.replace("\r", " ").trim() }
        val rpm = ObdParse.mode01(r, 0x0C)?.let { ObdParse.rpm(it) }
        if (rpm != null && proto.isEmpty()) proto = elm.cmd("ATDPN").trim().takeLast(1).takeIf { it.isNotBlank() && it != "0" } ?: ""
        return rpm
    }

    /** Geschwindigkeit in km/h (PID 0D); null = keine Antwort. */
    suspend fun speed(): Int? {
        init()
        standard()
        return ObdParse.mode01(elm.cmd("010D", 1500), 0x0D)?.firstOrNull()
    }

    suspend fun km(): Int? {
        init()
        if (method != "bmw") {
            standard()
            val r = elm.cmd("01A6", if (method == "a6") 2000 else 8000)
            ObdParse.mode01(r, 0xA6)?.let { ObdParse.odometer(it) }?.takeIf { it > 0 }?.let { method = "a6"; return it.roundToInt() }
            if (method == "a6") return null
        }
        if (bike) return null
        bmw()
        val km = ObdParse.bmwKm(elm.cmd("7203221700000000", 600), 0x72)
        if (km != null) method = "bmw"
        return km
    }

    private suspend fun standard() {
        if (mode == "std") { if (method.isEmpty() && proto.isEmpty()) elm.cmd("ATSP0"); return }
        // Aus dem BMW-Modus zurück: Kopfzeile, Empfangsfilter und Wartezeit wieder auf Standard
        for (c in listOf("ATCAF1", "ATH0", "ATCRA", "ATSH7DF", "ATST32", if (proto.isEmpty()) "ATSP0" else "ATSP$proto")) elm.cmd(c)
        mode = "std"
    }

    private suspend fun bmw() {
        if (mode == "bmw") return
        for (c in listOf("ATSP6", "ATH1", "ATCAF0", "ATSH6F1", "ATAL", "ATST19", "ATCRA672")) elm.cmd(c)
        mode = "bmw"
    }

    fun close() = elm.close()
}

/** Kilometerstand eines Fahrzeugs einmalig lesen (z. B. beim Anlegen eines Eintrags). */
object ObdReader {
    private val lock = Mutex()

    @SuppressLint("MissingPermission")
    fun device(ctx: Context, vehicleId: String): BluetoothDevice? {
        val addr = ObdPrefs.adapter(ctx, vehicleId).ifEmpty { return null }
        if (!hasBtPermission(ctx)) return null
        return runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(addr) }.getOrNull()
    }

    /** Liest und merkt sich den Stand; null, wenn Adapter oder Fahrzeug nicht antworten. */
    suspend fun read(ctx: Context, vehicleId: String, timeoutMs: Long = 20_000): Int? {
        // Läuft gerade die Fahrt-Erkennung, deren Verbindung nutzen (der Adapter erlaubt nur eine)
        // Mitzählen: kein Lesen am Fahrzeug, der Zählstand ist der Stand
        if (ObdPrefs.counting(ctx, vehicleId)) return KmCounter.estimate(ctx, vehicleId)
        if (ObdDriveService.runningFor(vehicleId)) return ObdDriveService.readNow(vehicleId)
        val dev = device(ctx, vehicleId) ?: return null
        val bike = ctx.repo.db.vehicles().get(vehicleId)?.vehicleType == "Motorrad"
        return lock.withLock {
            withTimeoutOrNull(timeoutMs) {
                var s: ObdSession? = null
                try {
                    s = ObdSession(Elm327.connect(dev), bike, ObdPrefs.method(ctx, vehicleId))
                    s.km()?.also { remember(ctx, vehicleId, it, s.method) }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    DebugLog.info("OBD: ${e.javaClass.simpleName} ${e.message}")
                    null
                } finally {
                    s?.close()
                }
            }
        }
    }

    fun remember(ctx: Context, vehicleId: String, km: Int, method: String) {
        ObdPrefs.setLast(ctx, vehicleId, km, System.currentTimeMillis())
        if (method.isNotEmpty() && method != ObdPrefs.method(ctx, vehicleId)) ObdPrefs.setMethod(ctx, vehicleId, method)
    }
}

/**
 * Läuft, solange das Handy mit der Freisprecheinrichtung bzw. dem Helm-Headset verbunden ist,
 * und liest alle 90 Sekunden den Kilometerstand. Beim Trennen wird ein letztes Mal gelesen.
 */
class ObdDriveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private var vehicleId = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_VEHICLE) ?: vehicleId
        when (intent?.action) {
            ACTION_STOP -> {
                // Festeinbau: Gerät geht gleich schlafen – sofort speichern, ohne Wartezeit (Pausen führt das Zusammenführen zusammen)
                val now = intent?.getBooleanExtra(EXTRA_NOW, false) == true
                if (loop == null && pendingStop?.isActive != true) { stopSelf(); return START_NOT_STICKY }
                if (pendingStop?.isActive == true) return START_NOT_STICKY
                DebugLog.info("OBD: Verbindung getrennt")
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
                                track += it.toPoint(System.currentTimeMillis())
                                Dawarich.onFix(ctx, it, System.currentTimeMillis())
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
    private var started = 0L
    private var firstKm: Int? = null
    private var lastKm: Int? = null
    private var lastAt = 0L
    private val track = ArrayList<GeoPt>()
    private var startPlace: kotlinx.coroutines.Deferred<String>? = null
    /** Ortung, aus der [startPlace] entsteht – beim Speichern auf Plausibilität geprüft. */
    @Volatile private var startAt: GeoPt? = null
    private var endPlace: kotlinx.coroutines.Deferred<String>? = null
    private var recorder: RouteRecorder? = null
    /** Verbindung getrennt, Fahrt wartet noch auf eine mögliche Rückkehr. */
    private var inGrace = false
    private var pendingStop: Job? = null
    /** Zählt jeden Start; ein später beendeter Stopp darf eine neuere Fahrt nicht beenden. */
    @Volatile private var gen = 0

    private data class TripSnap(
        val vehicleId: String, val started: Long, val firstKm: Int?, val lastKm: Int?, val lastAt: Long,
        val track: List<GeoPt>, val startPlace: kotlinx.coroutines.Deferred<String>?, val endPlace: kotlinx.coroutines.Deferred<String>?,
        val startAt: GeoPt? = null,
    )

    /** Fahrt abschließen: Was danach gelesen wird, zählt nicht mehr dazu. */
    private fun snapshot(): TripSnap {
        val pts = track.toList() + (recorder?.stop().orEmpty())
        recorder = null
        return TripSnap(vehicleId, started, firstKm, lastKm, lastAt, pts, startPlace, endPlace, startAt).also {
            tripOpen = false
            firstKm = null; lastKm = null
            track.clear()
        }
    }

    private fun resetTrip() = synchronized(tripLock) {
        tripOpen = true
        started = System.currentTimeMillis()
        firstKm = null; lastKm = null; lastAt = 0L
        track.clear()
        endPlace = null
        startAt = null
        startPlace = if (TripLog.placesOn(this)) scope.async {
            val fix = locate() ?: return@async ""
            startAt = fix.toPoint(System.currentTimeMillis())
            TripLog.place(this@ObdDriveService, fix)
        } else null
    }

    /** Position jetzt; null statt einer alten, wenn das GPS nichts empfängt. */
    private suspend fun locate(): android.location.Location? =
        runCatching { LocationHelper.current(this, TripStart.FRESH_MS) }.getOrNull()

    /** Ort eines Punkts, im Hintergrund ermittelt; null, wenn Orte ausgeschaltet sind oder der Punkt fehlt. */
    private fun placeAt(p: GeoPt?): kotlinx.coroutines.Deferred<String>? =
        if (p == null || !TripLog.placesOn(this)) null else scope.async { TripLog.place(this@ObdDriveService, p.toLocation()) }

    private fun GeoPt.toLocation() = android.location.Location("store").also { it.latitude = lat; it.longitude = lon }

    /** Streckenaufzeichnung starten, falls eingeschaltet; nach einer Unterbrechung geht es am letzten Punkt weiter. */
    private fun startRecorder() = synchronized(tripLock) {
        if (recorder == null && TripLog.routeOn(this)) recorder = RouteRecorder(this, track.lastOrNull()).takeIf { it.start() }
    }

    /** Laufende Fahrt sichern – übersteht so das Beenden der App und hartes Abschalten (Headunit). */
    private fun persist() = synchronized(tripLock) {
        val a = firstKm ?: return@synchronized
        val from = startPlace?.let { d -> if (d.isCompleted) runCatching { @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class) d.getCompleted() }.getOrNull() else null } ?: ""
        TripStore.save(this, TripStore.Saved(vehicleId, started, a, lastKm ?: a, lastAt, track + recorder?.peek().orEmpty(), from))
    }

    /** Gesicherte, nicht beendete Fahrten ins Fahrtenbuch übernehmen (Ende = letzte Lesung). */
    private suspend fun recover(left: List<TripStore.Saved>) = saving.withLock {
        for (s in left) {
            if (TripStore.isKnown(s, repo.db.trips().getAllRaw())) { TripStore.clear(this, s.started); continue }
            DebugLog.info("Fahrtenbuch: unterbrochene Fahrt von ${s.started.dateTime()} wird nachgetragen")
            store(
                TripSnap(
                    s.vehicleId, s.started, s.firstKm, s.lastKm, s.lastAt, s.track,
                    kotlinx.coroutines.CompletableDeferred(s.startPlace), placeAt(s.track.lastOrNull()),
                ),
            )
        }
    }

    /**
     * Festeinbau (Headunit): Motor an (Drehzahl > 0) = Fahrt beginnt, Motor aus bzw. keine Antwort = Fahrt endet
     * sofort – letzte Lesung, speichern, abgleichen. Ob es weitergeht, entscheidet das Zusammenführen (Pausengrenze).
     */
    private suspend fun driveFixed() {
        val v = repo.db.vehicles().get(vehicleId)
        val bike = v?.vehicleType == "Motorrad"
        name = v?.name ?: ""
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        if (ObdReader.device(this, vehicleId) == null) DebugLog.info("OBD: kein Adapter zugeordnet oder keine Bluetooth-Berechtigung")
        val counting = ObdPrefs.counting(this, vehicleId)
        var engine = false
        var lastKmAt = 0L
        var fails = 0
        var silentSince = android.os.SystemClock.elapsedRealtime()
        var renewals = 0
        var missing = 0
        var asleep = deepSleepMs()
        DebugLog.info("Festeinbau: Akku-Optimierung " + if (PowerHelp.exempt(this)) "ausgenommen" else "AKTIV – Android kann die App beenden")
        DebugLog.info("Festeinbau: warte auf laufenden Motor")
        // Lesepunkt: richtet den Adapter auf bewährtem Weg ein (wie „jetzt lesen“) und liefert gleich einen Stand
        if (!counting) readKm(bike)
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
                runCatching { connect(bike)?.rpm() }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    if (fails++ < 3 || fails % 20 == 0) DebugLog.info("OBD: Drehzahl nicht lesbar ($fails. Versuch): ${it.javaClass.simpleName} ${it.message}")
                    session?.close(); session = null
                }
            }
            val rpm = read.getOrNull()
            if (rpm != null) fails = 0
            missing = if (rpm == null) missing + 1 else 0
            // Lange keine Drehzahl, obwohl verbunden: Adapter neu einrichten (verhakter Zustand, falsches Verfahren)
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (rpm != null || engine) { silentSince = nowMs; renewals = 0 }
            else if (nowMs - silentSince >= renewAfter(renewals)) {
                if (renewals < 3) DebugLog.info("Festeinbau: keine Drehzahl seit ${renewAfter(renewals) / 1000} s (${session?.lastRaw ?: "keine Verbindung"}) – Adapter neu eingerichtet")
                dropSession()
                // Der Adapter braucht einen Moment, bis er die nächste Verbindung annimmt (sonst „Broken pipe“)
                delay(REOPEN_MS)
                renewals++
                if (!counting) readKm(bike)
                silentSince = android.os.SystemClock.elapsedRealtime()
            }
            val on = engineOn(rpm, engine, missing, lost = read.isFailure, moving = recorder?.moving == true)
            if (on && !engine) {
                engine = true
                DebugLog.info("Festeinbau: Motor an ($rpm 1/min) – Fahrt beginnt")
                // Offene Fahrt (Gerät kurz aus und wieder an) sichern
                synchronized(tripLock) { if (tripOpen) snapshot() else null }?.let { repo.launch { saveTrip(it) } }
                resetTrip()
                startRecorder()
                if (counting) countStart()
                lastKmAt = 0L
            }
            if (engine && on && counting) countStep(bike)
            if (engine && on && android.os.SystemClock.elapsedRealtime() - lastKmAt >= FIXED_KM_MS) {
                if (counting) countDeliver() else readKm(bike)
                lastKmAt = android.os.SystemClock.elapsedRealtime()
            }
            if (engine && !on) {
                engine = false
                DebugLog.info("Festeinbau: Motor aus – Fahrt endet")
                if (counting) countEnd() else readKm(bike)
                endFixedTrip()
            }
            delay(RPM_MS)
        }
    }

    private suspend fun connect(bike: Boolean): ObdSession? =
        session ?: ObdReader.device(this, vehicleId)?.let { ObdSession(Elm327.connect(it), bike, ObdPrefs.method(this, vehicleId)) }?.also { session = it }

    /** Zeit im Tiefschlaf seit dem Hochfahren. */
    private fun deepSleepMs() = android.os.SystemClock.elapsedRealtime() - android.os.SystemClock.uptimeMillis()

    private suspend fun readKm(bike: Boolean) {
        val km = lock.withLock {
            runCatching { connect(bike)?.let { s -> s.km()?.also { ObdReader.remember(this, vehicleId, it, s.method) } } }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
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
     */
    private fun endFixedTrip() {
        persist()
        val recorded = recorder != null
        val snap = synchronized(tripLock) { snapshot() }
        val wake = wakeLock()
        repo.launch {
            try {
                val km = launch {
                    runCatching { repo.takeObdOdometer(snap.vehicleId) }
                    syncOrLater("Kilometerstand")
                }
                val fix = if (recorded || TripLog.placesOn(this@ObdDriveService)) withTimeoutOrNull(15_000) { locate() } else null
                val end = fix?.toPoint(System.currentTimeMillis())
                val track = if (end == null || !recorded || (fix.hasAccuracy() && fix.accuracy > 60f)) snap.track else {
                    Dawarich.onFix(this@ObdDriveService, fix, end.t)
                    snap.track + end
                }
                Dawarich.tripEnded(this@ObdDriveService)
                saveTrip(snap.copy(track = track, endPlace = placeAt(end ?: track.lastOrNull())))
                km.join()
                syncOrLater("Fahrt")
            } finally {
                wake.free()
            }
        }
    }

    private fun onKm(km: Int) = synchronized(tripLock) {
        if (!tripOpen) return@synchronized
        if (firstKm == null) firstKm = km
        lastKm = km
        lastAt = System.currentTimeMillis()
    }

    private suspend fun drive(resume: Boolean) {
        // Unterbrochene Fahrt (App beendet, Gerät hart abgeschaltet) zuerst nachtragen
        if (!resume) TripStore.all(this).takeIf { it.isNotEmpty() }?.let { left -> repo.launch { recover(left) } }
        if (FixedInstall.vehicle(this) == vehicleId) { driveFixed(); return }
        if (!resume) resetTrip()
        startRecorder()
        val v = repo.db.vehicles().get(vehicleId)
        val bike = v?.vehicleType == "Motorrad"
        name = v?.name ?: ""
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        var fails = 0
        if (ObdReader.device(this, vehicleId) == null) DebugLog.info("OBD: kein Adapter zugeordnet oder keine Bluetooth-Berechtigung")
        val counting = ObdPrefs.counting(this, vehicleId)
        if (counting) countStart()
        var lastKmAt = 0L
        while (scope.isActive && System.currentTimeMillis() - started < MAX_MS) {
            if (paused) { delay(PAUSE_POLL_MS); continue }
            // Mitzählen: jede Sekunde die Geschwindigkeit, alle 30 s den Stand weitergeben
            if (counting) {
                countStep(bike)
                if (android.os.SystemClock.elapsedRealtime() - lastKmAt >= FIXED_KM_MS) { countDeliver(); lastKmAt = android.os.SystemClock.elapsedRealtime() }
                delay(RPM_MS)
                continue
            }
            val km = lock.withLock {
                runCatching {
                    val s = connect(bike)
                    s?.km()?.also { ObdReader.remember(this, vehicleId, it, s.method) }
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    if (fails++ < 3) DebugLog.info("OBD: Lesen fehlgeschlagen: ${it.javaClass.simpleName} ${it.message}")
                    session?.close(); session = null
                }.getOrNull()
            }
            if (km != null && fails > 0) { DebugLog.info("OBD: Lesen klappt wieder"); fails = 0 }
            if (km != null) onRead(km)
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
    private suspend fun countStep(bike: Boolean) {
        val kmh = lock.withLock { runCatching { connect(bike)?.speed() }.getOrNull() }
        val now = android.os.SystemClock.elapsedRealtime()
        if (kmh != null && lastSpeedAt > 0) count = count.add(kmh, minOf(now - lastSpeedAt, KmCount.MAX_STEP_MS), System.currentTimeMillis())
        lastSpeedAt = if (kmh != null) now else 0L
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
            count = count.copy(meters = countMetersAtStart + gps, countedAt = System.currentTimeMillis())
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
        // Fahrtende: Stand als Kilometerstand des Fahrzeugs übernehmen (einmal synchronisieren statt alle 90 s)
        repo.launch { runCatching { repo.takeObdOdometer(st.vehicleId) } }
        val a = st.firstKm; val b = st.lastKm
        if (TripLog.on(this) && a != null && b != null && b > a) runCatching {
            val v = repo.db.vehicles().get(st.vehicleId)
            val (parkedAt, parkedPlace) = parked(v, st, a) ?: (null to "")
            val track = if (parkedAt == null) st.track else TripStart.track(st.track, st.started, parkedAt)
            if (track.firstOrNull() != st.track.firstOrNull()) DebugLog.info("Strecke: beginnt am letzten Abstellort (GPS kam später oder war veraltet)")
            val fix = st.startAt
            val wrong = fix != null && parkedAt != null && !TripStart.reachable(parkedAt, fix, fix.t - st.started)
            val from = (if (wrong) "" else st.startPlace.within(5_000)).ifBlank { parkedPlace }.ifBlank { placeAt(track.firstOrNull()).within(10_000) }
            val to = st.endPlace.within(20_000)
            val end = if (st.lastAt > st.started) st.lastAt else System.currentTimeMillis()
            TripLog.build(v, st.started, end, a, b, from, to, Prefs(this).tripDriver)?.let { t ->
                val withRoute = track.size >= 2
                if (withRoute) Route.save(this, t.id, track)
                repo.saveTrip(t.copy(route = withRoute))
                repo.db.trips().get(t.id)?.let { repo.autoMergeTrip(it, Prefs(this).tripMergeMin) }
                DebugLog.info("Fahrtenbuch: Fahrt gespeichert (${t.distance} km, ${track.size} Streckenpunkte)")
            }
        }.onFailure {
            // Sicherung bleibt liegen: nächster Versuch beim nächsten Start
            DebugLog.error("Fahrtenbuch: Fahrt nicht gespeichert", it)
            return
        }
        TripStore.clear(this, st.started)
    }

    /** Ergebnis der Ortssuche; leer, wenn sie nicht rechtzeitig fertig wird oder scheitert. */
    private suspend fun kotlinx.coroutines.Deferred<String>?.within(ms: Long): String =
        runCatching { withTimeoutOrNull(ms) { this@within?.await() } }.getOrNull().orEmpty()

    /**
     * Wo das Fahrzeug vor dieser Fahrt stand: Ende der vorigen Fahrt, aber nur, wenn der Kilometerstand lückenlos
     * anschließt – sonst wurde es zwischendurch ohne Aufzeichnung bewegt.
     */
    private suspend fun parked(v: Vehicle?, st: TripSnap, firstKm: Int): Pair<GeoPt?, String>? {
        val prev = v?.let { repo.db.trips().forVehicle(it.id) }?.lastOrNull { it.startTime < st.started } ?: return null
        if (kotlin.math.abs(firstKm.toUnitOf(v) - prev.endKm) > 1) return null
        return Route.load(this, prev.id)?.lastOrNull() to prev.endPlace
    }

    private fun stopService() {
        session?.close(); session = null
        running = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        recorder?.stop(); recorder = null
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

    private fun notification(name: String, km: String?): android.app.Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(this, 7, it, android.app.PendingIntent.FLAG_IMMUTABLE)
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
            .build()
    }

    companion object {
        const val ACTION_START = "de.spritbuch.app.OBD_START"
        const val ACTION_STOP = "de.spritbuch.app.OBD_STOP"
        const val EXTRA_VEHICLE = "vehicle"
        const val EXTRA_NOW = "now"
        private const val CHANNEL = "obd"
        private const val NOTIF_ID = 4812
        private const val INTERVAL_MS = 90_000L
        // Festeinbau: Drehzahl jede Sekunde (Fahrtbeginn und -ende), Kilometerstand alle 30 s
        private const val RPM_MS = 1_000L
        private const val FIXED_KM_MS = 30_000L
        private const val RETRY_MS = 30_000L
        private const val REOPEN_MS = 1_500L
        /** Ab dieser Dauer gilt das Gerät als eingeschlafen (kurze Aussetzer schaden der Verbindung nicht). */
        private const val SLEPT_MS = 60_000L
        private const val MAX_MS = 8 * 3_600_000L
        /** So lange darf die Bluetooth-Verbindung weg sein, ohne dass die Fahrt endet. */
        private const val GRACE_MS = 120_000L
        private const val PAUSE_POLL_MS = 2_000L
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
        /** Gilt über den Dienst hinaus: Das Speichern läuft weiter, wenn er beendet und neu gestartet wird. */
        private val saving = Mutex()

        /** Fahrterkennung gibt den Adapter frei (für die Testseite); true, wenn sie lief. */
        suspend fun pause(): Boolean = running?.pauseSession()?.let { true } ?: false

        /** Fahrterkennung darf den Adapter wieder benutzen und verbindet sich beim nächsten Durchlauf neu. */
        fun resume() { running?.paused = false }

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
            else -> when (intent.getIntExtra(android.bluetooth.BluetoothProfile.EXTRA_STATE, -1)) {
                android.bluetooth.BluetoothProfile.STATE_CONNECTED -> true
                android.bluetooth.BluetoothProfile.STATE_DISCONNECTED -> false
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

/** Fahrtenbuch aus der OBD-Fahrterkennung. */
object TripLog {
    fun on(ctx: Context) = Prefs(ctx).tripLog

    fun hasBackgroundLocation(ctx: Context) = LocationHelper.hasPermission(ctx) &&
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Orte nur mit Fahrtenbuch, eingeschalteter Option und Standort „Immer zulassen“ (Dienst startet im Hintergrund). */
    fun placesOn(ctx: Context) = on(ctx) && Prefs(ctx).tripPlaces && hasBackgroundLocation(ctx)

    /** Streckenverlauf: wie Orte, eigener Schalter. */
    fun routeOn(ctx: Context) = on(ctx) && Prefs(ctx).tripRoute && hasBackgroundLocation(ctx)

    /** Ort als Adresse (mit Geocoder) oder sonst als Koordinaten. */
    suspend fun place(ctx: Context, loc: android.location.Location): String {
        // Wie beim Tanken: OpenStreetMap, sonst Android-Geocoder – je nach Einstellung unter „Standort“
        val p = Prefs(ctx)
        val addr = (if (p.useOverpass) LocationHelper.osmAddress(loc.latitude, loc.longitude) else null)
            ?: (if (p.useGeocoder) LocationHelper.address(ctx, loc.latitude, loc.longitude) else null)
        return addr ?: String.format(java.util.Locale.ROOT, "%.5f, %.5f", loc.latitude, loc.longitude)
    }

    /** Fahrt aus zwei OBD-Ständen (km); null, wenn sich nichts bewegt hat. */
    fun build(v: Vehicle?, start: Long, end: Long, firstKm: Int, lastKm: Int, from: String, to: String, driver: String): Trip? {
        if (v == null || lastKm <= firstKm || end <= start) return null
        return Trip(
            vehicleId = v.id, startTime = start, endTime = end,
            startKm = firstKm.toUnitOf(v), endKm = lastKm.toUnitOf(v),
            startPlace = from, endPlace = to, driver = driver,
        ).takeIf { it.distance > 0 }
    }
}

/** Sicherung der laufenden Fahrt, je Fahrt eine Datei: bleibt liegen, bis die Fahrt im Fahrtenbuch steht. */
object TripStore {
    class Saved(
        val vehicleId: String, val started: Long, val firstKm: Int, val lastKm: Int, val lastAt: Long,
        val track: List<GeoPt>, val startPlace: String,
    )

    private const val PREFIX = "running_trip"
    private fun file(ctx: Context, started: Long) = java.io.File(ctx.filesDir, "${PREFIX}_$started.json")

    fun save(ctx: Context, s: Saved) {
        runCatching {
            val route = Route.pack(s.track)
            val o = org.json.JSONObject()
                .put("v", s.vehicleId).put("start", s.started).put("a", s.firstKm).put("b", s.lastKm).put("at", s.lastAt)
                .put("from", s.startPlace)
                .put("poly", route.line).put("times", route.times).put("speeds", route.speeds)
            file(ctx, s.started).writeSafely(o.toString().toByteArray())
        }
    }

    /** Alle Sicherungen, älteste zuerst; unlesbare werden entfernt. */
    fun all(ctx: Context): List<Saved> = ctx.filesDir.listFiles().orEmpty()
        .filter { it.name.startsWith(PREFIX) && it.name.endsWith(".json") }
        .mapNotNull { f ->
            val s = read(f)
            // Unlesbar oder unter dem früheren Namen gesichert (bis 1.32)
            if (s == null || f != file(ctx, s.started)) { f.delete(); s?.let { save(ctx, it) } }
            s
        }
        .sortedBy { it.started }

    private fun read(f: java.io.File): Saved? = runCatching {
        val o = org.json.JSONObject(f.readText())
        val track = Route.unpack(o.optString("poly"), o.optString("times"), o.optString("speeds"))
        Saved(o.getString("v"), o.getLong("start"), o.getInt("a"), o.getInt("b"), o.getLong("at"), track, o.optString("from"))
    }.getOrNull()

    fun clear(ctx: Context, started: Long) { file(ctx, started).delete() }

    /** Schon im Fahrtenbuch (auch zusammengeführt oder gelöscht) oder gar keine Fahrt (ohne Beginn gesichert). */
    fun isKnown(s: Saved, trips: List<Trip>) =
        s.started <= 0 || trips.any { it.vehicleId == s.vehicleId && s.started >= it.startTime && s.started < it.endTime }
}
