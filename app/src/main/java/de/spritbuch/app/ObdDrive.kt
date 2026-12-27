package de.spritbuch.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Fahrterkennung. Auf Handy und Navi läuft sie, solange die Freisprecheinrichtung bzw. das Helm-Headset verbunden ist, und
 * liest alle 90 Sekunden den Kilometerstand; beim Trennen ein letztes Mal. Im Festeinbau läuft sie dauernd ([FixedDrive]).
 */
class ObdDriveService : Service() {
    /** Für Aufrufe aus Coroutinen. */
    private val ctx: Context = this
    private val scope = CoroutineScope(SupervisorJob() + io)
    private var loop: Job? = null

    private val places = TripPlaces(this, scope)
    private val trip = TripRecording(this, places)
    private val saver by lazy { TripSaver(this, places) }
    private val counter = DriveCounter(this)
    private val live by lazy { LiveTile(this) }
    private val notice by lazy { DriveNotification(this) }
    private var vehicleId by trip::vehicleId

    private var session: ObdSession? = null
    private val lock = Mutex()
    /** Die Testseite benutzt den Adapter (er erlaubt nur eine Verbindung): Fahrterkennung pausiert, Fahrt bleibt offen. */
    @Volatile private var paused = false
    private var pendingStop: Job? = null
    /** Zählt jeden Start; ein später beendeter Stopp darf eine neuere Fahrt nicht beenden. */
    @Volatile private var gen = 0
    /** Beobachtet das Losfahren, solange der Adapter schweigt. */
    private var watch: MotionWatch? = null
    private var lastSlowAt = 0L
    /** Verbindung auf dieser Fahrt schon erneuert, weil Werte der Motorsteuerung ausblieben. */
    private var listRenewed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LIVE -> if (running == null) stopSelf() else live.toggle(vehicleId)
            ACTION_STOP -> onStop(now = intent.getBooleanExtra(EXTRA_NOW, false))
            else -> onStart(intent?.getStringExtra(EXTRA_VEHICLE) ?: vehicleId)
        }
        return START_NOT_STICKY
    }

    private fun onStart(id: String) {
        if (id.isEmpty()) { stopSelf(); return }
        try {
            startInForeground()
        } catch (e: Exception) {
            DebugLog.info("OBD: Vordergrund-Dienst abgelehnt: ${e.javaClass.simpleName} ${e.message}")
            stopSelf()
            return
        }
        gen++
        val (resume, old) = trip.reconnected(same = id == vehicleId)
        pendingStop?.cancel(); pendingStop = null
        if (resume) {
            DebugLog.info("OBD: Verbindung wieder da – Fahrt geht weiter")
            trip.forgetEnd()
            running = this
            loop = scope.launch { drive(resume = true) }
            return
        }
        if (loop?.isActive == true && id == vehicleId) return
        DebugLog.info("OBD: Fahrt beginnt")
        loop?.cancel()
        vehicleId = id
        running = this
        loop = scope.launch {
            // Anderes Fahrzeug innerhalb der Wartezeit: vorige Fahrt zuerst speichern
            old?.let { withContext(NonCancellable) { saver.save(it) } }
            drive(resume = false)
        }
    }

    /** Verbindung getrennt. [now]: Festeinbau, das Gerät geht gleich schlafen – sofort speichern (Pausen führt das Zusammenführen zusammen). */
    private fun onStop(now: Boolean) {
        if (pendingStop?.isActive == true) return
        if (loop == null) { stopSelf(); return }
        DebugLog.info("OBD: Verbindung getrennt")
        live.tripEnded()
        val myGen = gen
        trip.disconnected()
        // Festeinbau: wach bleiben, bis Stand und Fahrt gespeichert und abgeglichen sind
        val wake = if (now) wakeLock() else null
        pendingStop = scope.launch {
            try {
                loop?.cancel(); loop = null
                // Nur beenden, wenn inzwischen keine neue Fahrt begonnen hat
                if (endTrip(now) && gen == myGen) stopService()
            } finally {
                wake.free()
            }
        }
    }

    /** Fahrt am Abstellort beenden und speichern; false, wenn die Verbindung vorher wieder da ist. */
    private suspend fun endTrip(now: Boolean): Boolean {
        // Letzte Position beim Abstellen – gleichzeitig mit der letzten Lesung, das GPS ist noch warm.
        // Sonst fehlt bei der Strecke das Stück seit dem letzten Punkt (Punktabstand) bis zum Ziel.
        val position = if (trip.recordsRoute || places.on) scope.async { places.locate() } else null
        // Letzte Lesung kurz nach dem Abstellen: die Steuergeräte sind meist noch wach
        withTimeoutOrNull(10_000) {
            session?.let { s -> lock.withLock { s.km() }?.let { ObdReader.remember(ctx, vehicleId, it, s.method); trip.onKm(it) } }
        }
        // Stand gleich übernehmen und abgleichen – nicht erst nach der Wartezeit (z. B. Tanken mit dem Handy)
        runCatching { repo.takeObdOdometer(vehicleId) }
        val fix = withTimeoutOrNull(if (now) 10_000 else 30_000) { position?.await() }
        trip.endRoute(fix)
        DebugLog.info("Strecke: Endpunkt " + if (fix != null) "erfasst" else "nicht erfasst")
        Dawarich.tripEnded(ctx)
        // Kurze Aussetzer der Bluetooth-Verbindung sollen die Fahrt nicht teilen: erst nach der Wartezeit beenden
        if (!now) delay(GRACE_MS)
        val done = trip.finishWaiting() ?: return false
        withContext(NonCancellable) {
            saver.save(done)
            // Festeinbau: Kilometerstand und Fahrt sofort zum Server – getankt wird mit dem Handy
            if (now) syncOrLater("Fahrt")
        }
        return true
    }

    private suspend fun drive(resume: Boolean) {
        // Unterbrochene Fahrt (App beendet, Gerät hart abgeschaltet) zuerst nachtragen
        if (!resume) TripStore.all(this).takeIf { it.isNotEmpty() }?.let { left -> repo.launch(io) { saver.recover(left) } }
        val fixed = FixedInstall.vehicle(this) == vehicleId
        if (!fixed) {
            if (!resume) beginTrip()
            trip.startRoute()
        }
        val v = repo.db.vehicles().get(vehicleId)
        notice.name = v?.name.orEmpty()
        notice.show(vehicleId)
        live.miles = Units.dist(v) == "mi"
        if (ObdReader.device(this, vehicleId) == null) DebugLog.info("OBD: kein Adapter zugeordnet oder keine Bluetooth-Berechtigung")
        if (fixed) { FixedDrive().watchEngine(); return }
        if (ObdPrefs.counting(this, vehicleId)) countAlong() else readAlong()
        // Höchstdauer erreicht
        val done = trip.finish()
        val myGen = gen
        withContext(NonCancellable) { saver.save(done) }
        if (gen == myGen) stopService()
    }

    private fun beginTrip(before: List<GeoPt> = emptyList()) {
        trip.begin(before)
        lastSlowAt = 0
        listRenewed = false
    }

    private val inTime get() = scope.isActive && SystemClock.elapsedRealtime() - trip.startedAt < MAX_MS

    /** Mitzählen: jede Sekunde die Geschwindigkeit, alle 30 s den Stand weitergeben. */
    private suspend fun countAlong() {
        counter.start(vehicleId)
        live.tripStarted(vehicleId)
        var deliveredAt = 0L
        while (inTime) {
            if (paused) { delay(PAUSE_POLL_MS); continue }
            countSpeed()
            ask { rpm() }?.let { recordEngine(it) }
            if (SystemClock.elapsedRealtime() - deliveredAt >= FIXED_KM_MS) { deliverCount(); deliveredAt = SystemClock.elapsedRealtime() }
            delay(RPM_MS)
        }
    }

    /** Alle 90 s den Kilometerstand lesen. */
    private suspend fun readAlong() {
        var fails = 0
        while (inTime) {
            if (paused) { delay(PAUSE_POLL_MS); continue }
            val km = readKm(quiet = fails >= 3) { fails++ }
            if (km != null && fails > 0) { DebugLog.info("OBD: Lesen klappt wieder"); fails = 0 }
            if (km != null) onRead(km) else trip.persist()
            delay(if (km != null) INTERVAL_MS else RETRY_MS)
        }
    }

    // ---- Verbindung zum Adapter ----

    private suspend fun connect(): ObdSession? =
        session ?: ObdReader.device(this, vehicleId)?.let { ObdSession.open(this, vehicleId, it) }?.also { session = it }

    /** Einen Wert lesen; null, wenn der Adapter nicht antwortet. */
    private suspend fun <T> ask(question: suspend ObdSession.() -> T?): T? = lock.withLock { runCatching { connect()?.question() }.getOrNull() }

    private suspend fun dropSession() = lock.withLock { closeSession() }

    private fun closeSession() { session?.close(); session = null }

    private suspend fun pauseSession() {
        paused = true
        dropSession()
    }

    /** Kilometerstand lesen und merken; nach einem Fehler wird die Verbindung neu aufgebaut. */
    private suspend fun readKm(quiet: Boolean = false, failed: () -> Unit = {}): Int? = lock.withLock {
        runCatching { connect()?.let { s -> s.km()?.also { ObdReader.remember(ctx, vehicleId, it, s.method) } } }.onFailure {
            if (it is CancellationException) throw it
            if (!quiet) DebugLog.info("OBD: Lesen fehlgeschlagen: ${it.javaClass.simpleName} ${it.message}")
            failed()
            closeSession()
        }.getOrNull()
    }

    /** Für ObdReader: über die bestehende Verbindung lesen. */
    private suspend fun readVia(id: String): Int? {
        if (id != vehicleId) return null
        val s = session ?: return null
        return withTimeoutOrNull(8_000) { lock.withLock { runCatching { s.km() }.getOrNull() } }
            ?.also { ObdReader.remember(this, vehicleId, it, s.method) }
    }

    // ---- Gelesene Werte ----

    /** Neuer Stand: Mitteilung zeigt ihn, fällige Erinnerungen (z. B. Radschrauben) melden sich gleich. */
    private suspend fun onRead(km: Int) {
        trip.onKm(km)
        trip.persist()
        val v = repo.db.vehicles().get(vehicleId)
        notice.show(vehicleId, km.toUnitOf(v).dist(v?.distanceUnit ?: "km"))
        runCatching { ReminderChecker.check(this, vehicleId) }
    }

    private suspend fun countSpeed() = counter.add(ask { speed() })

    /** Zählstand wie einen gelesenen Stand weitergeben (Fahrtenbuch, Fahrzeug, Abgleich). */
    private suspend fun deliverCount() {
        val km = counter.deliver(vehicleId) ?: return
        ObdReader.remember(this, vehicleId, km, "")
        onRead(km)
    }

    /** Motorwerte zur Strecke aufzeichnen: [rpm] und die schnellen Werte jedes Mal, die trägen alle paar Sekunden; die Live-Kachel zeigt sie an. */
    private suspend fun recordEngine(rpm: Int) {
        val shown = live.takeIf { it.visible }?.values
        val all = trip.recordsRoute
        if (!all && shown == null) return
        val at = SystemClock.elapsedRealtime()
        val slow = at - lastSlowAt >= (if (shown != null) LIVE_MS else SLOW_MS)
        if (slow) lastSlowAt = at
        val wanted = (if (all) EngineValue.entries else shown.orEmpty().mapNotNull { it.engine }).filter { slow || it in FAST }.toSet() - EngineValue.RPM
        val values = ask { read(wanted) }.orEmpty() + (EngineValue.RPM to rpm)
        if (shown != null) live.update(values, if (LiveValue.SPEED in shown) ask { speed() } else null)
        trip.onEngine(at, values)
        renewIfListLost()
    }

    /** Antwortet das Fahrzeug, kommen aber Werte der Motorsteuerung nicht zustande: Adapter einmal je Fahrt neu verbinden. */
    private suspend fun renewIfListLost() {
        if (listRenewed || session?.listLost != true) return
        listRenewed = true
        DebugLog.info("BMW-Abfrage: verbinde den Adapter neu")
        dropSession()
        delay(REOPEN_MS)
    }

    // ---- Festeinbau ----

    /**
     * Festeinbau (Headunit): Motor an (Drehzahl > 0) = Fahrt beginnt, Motor aus bzw. keine Antwort = Fahrt endet
     * sofort – letzte Lesung, speichern, abgleichen. Ob es weitergeht, entscheidet das Zusammenführen (Pausengrenze).
     * Schweigt der Adapter, beginnt und endet die Fahrt nach dem GPS ([MotionWatch]).
     */
    private inner class FixedDrive {
        private val counting = ObdPrefs.counting(ctx, vehicleId)
        private val motion = MotionWatch(ctx).also { watch = it }
        private var engine = false
        /** Fahrt vom GPS erkannt; der Adapter schweigt noch. */
        private var byGps = false
        private var lastKmAt = 0L
        private var fails = 0
        private var silentSince = SystemClock.elapsedRealtime()
        private var lastRpmAt = silentSince
        private var renewals = 0
        private var missing = 0
        private var asleep = deepSleepMs()

        suspend fun watchEngine() {
            DebugLog.info("Festeinbau: Akku-Optimierung " + if (PowerHelp.exempt(ctx)) "ausgenommen" else "AKTIV – Android kann die App beenden")
            DebugLog.info("Festeinbau: warte auf laufenden Motor")
            // Lesepunkt: richtet den Adapter auf bewährtem Weg ein (wie „jetzt lesen“) und liefert gleich einen Stand
            if (!counting) readKm()?.let { onRead(it) }
            while (scope.isActive) {
                // Pause für die Testseite: keine Abfrage – fehlende Drehzahl hieße sonst „Motor aus“
                if (paused) { delay(PAUSE_POLL_MS); continue }
                reconnectAfterSleep()
                // Bluetooth aus oder Adapter nicht gekoppelt: melden statt still weiterzuversuchen; läuft eine Fahrt, bleibt sie offen
                if (notice.bluetoothOk(vehicleId)) step() else dropSession()
                delay(RPM_MS)
            }
        }

        private suspend fun step() {
            val read = readRpm()
            val rpm = read.getOrNull()
            val at = SystemClock.elapsedRealtime()
            renewIfSilent(rpm, at)
            motion.set(!engine && at - lastRpmAt >= SILENT_MS && gpsMayHelp())
            if (!engine && rpm == null && motion.driving) byGps = true
            val on = if (byGps) !engine || trip.stillMs < GPS_STOP_MS
            else engineOn(rpm, engine, missing, lost = read.isFailure, moving = trip.moving)
            if (on && !engine) begin(rpm)
            if (on) {
                if (rpm != null) recordEngine(rpm)
                if (counting) countSpeed()
                if (SystemClock.elapsedRealtime() - lastKmAt >= FIXED_KM_MS) {
                    deliverKm()
                    trip.persist()
                    lastKmAt = SystemClock.elapsedRealtime()
                }
            } else if (engine) end()
        }

        private suspend fun deliverKm() { if (counting) deliverCount() else readKm()?.let { onRead(it) } }

        /** Nach dem Tiefschlaf des Geräts ist die alte Verbindung wertlos. */
        private suspend fun reconnectAfterSleep() {
            val slept = deepSleepMs() - asleep
            if (slept <= SLEPT_MS) return
            asleep += slept
            DebugLog.info("Festeinbau: Gerät hat ${slept / 60_000} min geschlafen – verbinde neu")
            dropSession()
        }

        private suspend fun readRpm(): Result<Int?> {
            val read = lock.withLock {
                runCatching { connect()?.rpm() }.onFailure {
                    if (it is CancellationException) throw it
                    if (fails++ < 3 || fails % 20 == 0) DebugLog.info("OBD: Drehzahl nicht lesbar ($fails. Versuch): ${it.javaClass.simpleName} ${it.message}")
                    closeSession()
                }
            }
            if (read.getOrNull() == null) { missing++; return read }
            missing = 0
            fails = 0
            lastRpmAt = SystemClock.elapsedRealtime()
            if (byGps) { byGps = false; DebugLog.info("Festeinbau: Adapter antwortet wieder") }
            return read
        }

        /** Lange keine Drehzahl, obwohl verbunden: Adapter neu einrichten (verhakter Zustand, falsches Verfahren). */
        private suspend fun renewIfSilent(rpm: Int?, at: Long) {
            if (rpm != null || (engine && !byGps)) { silentSince = at; renewals = 0; return }
            if (at - silentSince < renewAfter(renewals)) return
            if (renewals < 3) DebugLog.info("Festeinbau: keine Drehzahl seit ${renewAfter(renewals) / 1000} s (${session?.lastRaw ?: "keine Verbindung"}) – Adapter neu eingerichtet")
            dropSession()
            // Der Adapter braucht einen Moment, bis er die nächste Verbindung annimmt (sonst „Broken pipe“)
            delay(REOPEN_MS)
            renewals++
            if (!counting) readKm()?.let { onRead(it) }
            silentSince = SystemClock.elapsedRealtime()
        }

        private suspend fun begin(rpm: Int?) {
            engine = true
            DebugLog.info("Festeinbau: " + (if (byGps) "fährt laut GPS, Adapter antwortet nicht" else "Motor an ($rpm 1/min)") + " – Fahrt beginnt")
            // Offene Fahrt (Gerät kurz aus und wieder an) sichern
            trip.finishOpen()?.let { repo.launch(io) { saver.save(it) } }
            beginTrip(motion.take())
            motion.set(false)
            trip.startRoute()
            live.tripStarted(vehicleId)
            if (counting) counter.start(vehicleId)
            lastKmAt = 0L
        }

        private suspend fun end() {
            engine = false
            live.tripEnded()
            DebugLog.info("Festeinbau: " + (if (byGps) "steht laut GPS" else "Motor aus") + " – Fahrt endet")
            if (counting) counter.end(trip.gpsMeters())
            deliverKm()
            store(parked = byGps)
            byGps = false
        }

        /**
         * Gespeichert und abgeglichen wird im Hintergrund, damit eine neue Fahrt gleich erkannt wird: der Kilometerstand
         * sofort (getankt wird mit dem Handy), die Fahrt, sobald der Endpunkt feststeht. Beendet das Headunit die App
         * vorher, wird die Fahrt beim nächsten Start aus der Sicherung nachgetragen.
         * [parked]: Das Fahrzeug steht schon eine Weile – der letzte Streckenpunkt ist das Ziel.
         */
        private fun store(parked: Boolean) {
            trip.persist()
            val recorded = trip.recordsRoute
            val done = trip.finish()
            val wake = wakeLock()
            repo.launch(io) {
                try {
                    val km = launch {
                        runCatching { repo.takeObdOdometer(done.trip.vehicleId) }
                        syncOrLater("Kilometerstand")
                    }
                    val fix = if (!parked && (recorded || places.on)) withTimeoutOrNull(15_000) { places.locate() } else null
                    val end = fix?.toPoint(now())
                    val track = if (end == null || !recorded || (fix.hasAccuracy() && fix.accuracy > 60f)) done.trip.track else {
                        Dawarich.onFix(ctx, fix, end.t)
                        done.trip.track + end
                    }
                    Dawarich.tripEnded(ctx)
                    saver.save(done.copy(trip = done.trip.copy(track = track), endPlace = places.at(end ?: track.lastOrNull())))
                    km.join()
                    syncOrLater("Fahrt")
                } finally {
                    wake.free()
                }
            }
        }
    }

    private fun gpsMayHelp() = Prefs(this).tripGpsStart && TripLog.routeOn(this) && PowerHelp.powered(this)

    /** Zeit im Tiefschlaf seit dem Hochfahren. */
    private fun deepSleepMs() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()

    /** Hält das Gerät wach, bis Stand und Fahrt gespeichert und abgeglichen sind – höchstens zwei Minuten. */
    private fun wakeLock() = runCatching {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fuelwrench:tripend")
            .apply { setReferenceCounted(false); acquire(120_000L) }
    }.getOrNull()

    private fun PowerManager.WakeLock?.free() { runCatching { if (this?.isHeld == true) release() } }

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

    // ---- Dienst ----

    private fun startInForeground() {
        notice.createChannel()
        // Standort nur mit Fahrtenbuch-Orten/-Strecke und Freigabe „Immer zulassen“ (sonst verweigert Android den Start)
        val location = places.on || TripLog.routeOn(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or (if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        } else 0
        ServiceCompat.startForeground(this, DriveNotification.ID, notice.build(vehicleId, name = ""), type)
    }

    private fun stopService() {
        closeSession()
        running = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        live.screenTurned()
    }

    override fun onDestroy() {
        trip.close()
        watch?.set(false)
        live.close()
        session?.close()
        if (running === this) running = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "de.spritbuch.app.OBD_START"
        const val ACTION_STOP = "de.spritbuch.app.OBD_STOP"
        /** Live-Kachel ein- oder ausblenden. */
        const val ACTION_LIVE = "de.spritbuch.app.LIVE"
        const val EXTRA_VEHICLE = "vehicle"
        const val EXTRA_NOW = "now"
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
