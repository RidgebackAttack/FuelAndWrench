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

    suspend fun km(): Int? {
        if (mode.isEmpty()) {
            elm.cmd("ATZ", 3000)
            for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0")) elm.cmd(c)
            mode = "std"
        }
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
        if (mode == "std") { if (method.isEmpty()) elm.cmd("ATSP0"); return }
        for (c in listOf("ATCAF1", "ATH0", "ATSP0")) elm.cmd(c)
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
                if (loop == null) { stopSelf(); return START_NOT_STICKY }
                scope.launch {
                    loop?.cancel()
                    // Letzte Lesung kurz nach dem Abstellen: die Steuergeräte sind meist noch wach
                    withTimeoutOrNull(10_000) {
                        session?.let { s -> lock.withLock { s.km() }?.let { ObdReader.remember(this@ObdDriveService, vehicleId, it, s.method); lastKm = it } }
                    }
                    finish()
                }
            }
            else -> {
                if (id.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                startInForeground(id)
                if (loop?.isActive == true && id == vehicleId) return START_NOT_STICKY
                loop?.cancel()
                vehicleId = id
                running = this
                loop = scope.launch { drive() }
            }
        }
        return START_NOT_STICKY
    }

    private var session: ObdSession? = null
    private val lock = Mutex()

    // Fahrtenbuch: erster und letzter Stand dieser Fahrt, Startort
    private var started = 0L
    private var firstKm: Int? = null
    private var lastKm: Int? = null
    private var startPlace: kotlinx.coroutines.Deferred<String>? = null
    private var recorder: RouteRecorder? = null

    private suspend fun drive() {
        started = System.currentTimeMillis()
        firstKm = null; lastKm = null
        val v = repo.db.vehicles().get(vehicleId)
        val bike = v?.vehicleType == "Motorrad"
        name = v?.name ?: ""
        startPlace = if (TripLog.placesOn(this)) scope.async { TripLog.place(this@ObdDriveService) } else null
        recorder?.stop()
        recorder = if (TripLog.routeOn(this)) RouteRecorder(this).takeIf { it.start() } else null
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(name, null)) }
        while (scope.isActive && System.currentTimeMillis() - started < MAX_MS) {
            val km = lock.withLock {
                runCatching {
                    val s = session ?: ObdReader.device(this, vehicleId)?.let {
                        ObdSession(Elm327.connect(it), bike, ObdPrefs.method(this, vehicleId))
                    }?.also { session = it }
                    s?.km()?.also { ObdReader.remember(this, vehicleId, it, s.method) }
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    session?.close(); session = null
                }.getOrNull()
            }
            if (km != null) onRead(km)
            delay(if (km != null) INTERVAL_MS else RETRY_MS)
        }
        finish()
    }

    private var name = ""

    /** Neuer Stand: Mitteilung zeigt ihn, fällige Erinnerungen (z. B. Radschrauben) melden sich gleich. */
    private suspend fun onRead(km: Int) {
        if (firstKm == null) firstKm = km
        lastKm = km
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

    private suspend fun finish() {
        session?.close(); session = null
        // Fahrtende: Stand als Kilometerstand des Fahrzeugs übernehmen (einmal synchronisieren statt alle 90 s)
        val id = vehicleId
        CoroutineScope(Dispatchers.IO).launch { runCatching { repo.takeObdOdometer(id) } }
        // Fahrtenbuch: Zielort noch vor dem Beenden holen (Dienst läuft dafür höchstens ~20 s länger)
        val a = firstKm; val b = lastKm
        val track = recorder?.stop().orEmpty()
        recorder = null
        if (TripLog.on(this) && a != null && b != null && b > a) runCatching {
            val from = withTimeoutOrNull(5_000) { startPlace?.await() } ?: ""
            val to = if (TripLog.placesOn(this)) withTimeoutOrNull(20_000) { TripLog.place(this@ObdDriveService) } ?: "" else ""
            val v = repo.db.vehicles().get(id)
            TripLog.build(v, started, System.currentTimeMillis(), a, b, from, to, Prefs(this).tripDriver)?.let { t ->
                val withRoute = track.size >= 2
                if (withRoute) Route.save(this, t.id, track)
                repo.saveTrip(t.copy(route = withRoute))
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; DebugLog.info("Fahrtenbuch: ${it.javaClass.simpleName}") }
        firstKm = null; lastKm = null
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

    private fun notification(name: String, km: String?): android.app.Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            android.app.PendingIntent.getActivity(this, 7, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Fuel & Wrench")
            .setContentText(
                when {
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
        private const val CHANNEL = "obd"
        private const val NOTIF_ID = 4812
        private const val INTERVAL_MS = 90_000L
        private const val RETRY_MS = 30_000L
        private const val MAX_MS = 8 * 3_600_000L

        @Volatile private var running: ObdDriveService? = null

        suspend fun readNow(vehicleId: String): Int? = running?.readVia(vehicleId)
        fun runningFor(vehicleId: String) = running?.vehicleId == vehicleId

        fun start(ctx: Context, vehicleId: String) = runCatching {
            ContextCompat.startForegroundService(
                ctx, Intent(ctx, ObdDriveService::class.java).setAction(ACTION_START).putExtra(EXTRA_VEHICLE, vehicleId),
            )
        }.onFailure { DebugLog.info("OBD: Dienst nicht gestartet: ${it.javaClass.simpleName}") }

        fun stop(ctx: Context) {
            if (running == null) return
            runCatching { ctx.startService(Intent(ctx, ObdDriveService::class.java).setAction(ACTION_STOP)) }
        }
    }
}

/** Erkennt Fahrtbeginn und -ende an der Bluetooth-Verbindung zur Freisprecheinrichtung bzw. zum Helm-Headset. */
class ObdTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val ids = ObdPrefs.vehiclesForTrigger(ctx, dev.address)
        if (ids.isEmpty()) return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> ObdDriveService.start(ctx, ids.first())
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> ObdDriveService.stop(ctx)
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

    /** Aktueller Ort als Adresse (mit Geocoder) oder sonst als Koordinaten; leer, wenn keine Ortung. */
    suspend fun place(ctx: Context): String {
        val loc = runCatching { LocationHelper.current(ctx) }.getOrNull() ?: return ""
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
