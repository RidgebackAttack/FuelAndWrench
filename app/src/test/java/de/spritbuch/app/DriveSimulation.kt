package de.spritbuch.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * Fahrzeug mit Adapter und GPS im Zeitraffer: Die echte Fahrterkennung ([ObdDriveService]) läuft dagegen, als säße das
 * Gerät im Auto – mit allem, was unterwegs schiefgehen kann.
 */
class DriveSimulation(private val odometerAtStart: Double = 150_000.0) {
    enum class Adapter { OK, /** verbunden, aber das Fahrzeug antwortet nicht */ SILENT, /** außer Reichweite oder stromlos */ GONE }

    val ctx: Context = ApplicationProvider.getApplicationContext()
    private val app = ctx as Application
    @Volatile var adapter = Adapter.OK
    @Volatile var engine = false
    @Volatile var kmh = 0
    @Volatile var odometer = odometerAtStart
    /** Uhr des Geräts; [clockError] = so viel geht sie falsch. */
    @Volatile var clockError = 0L
    /** Meldet der Adapter Kilometerstände? */
    @Volatile var givesKm = true
    /** So oft hat die App das Kühlmittel abgefragt. */
    @Volatile var coolantReads = 0
    /** Kühlmittel in °C; wird mit laufendem Motor je Sekunde um 0,2 °C wärmer, höchstens 90. */
    @Volatile var coolant = 10.0
    /** Ladedruck in kPa: ab 100 km/h 1,9 bar, sonst ein halbes. */
    private val boost get() = if (!engine) 0.0 else if (kmh >= 100) 190.0 else 50.0
    /** Abgas in °C. */
    private val exhaust get() = if (engine) 150.0 + 3 * kmh else 40.0
    val dde = FakeDde { mapOf(DdeValue.OIL to 10.0 + (coolant - 10) * 0.8, DdeValue.PRESSURE_6 to AIR + boost, DdeValue.AMBIENT to AIR, DdeValue.EXHAUST to exhaust) }
    private var lat = 54.0
    private val time = Accelerator()
    private var service = start()

    /** Richtige Uhrzeit in der Simulation. */
    val now: Long get() = T0 + SystemClock.elapsedRealtime()

    private fun start(): org.robolectric.android.controller.ServiceController<ObdDriveService> {
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        TrueTime.reset()
        TrueTime.system = { now + clockError }
        ObdDriveService.io = time
        Elm327.simulated = { if (adapter == Adapter.GONE) throw IOException("Adapter nicht erreichbar") else FakeElm().connection() }
        shadowOf(app).grantPermissions(
            android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        val bt = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        shadowOf(bt).setEnabled(true)
        shadowOf(bt.getRemoteDevice(ADDRESS)).setBondState(android.bluetooth.BluetoothDevice.BOND_BONDED)
        shadowOf(ctx.getSystemService(LocationManager::class.java)).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(ctx.getSystemService(android.os.BatteryManager::class.java)).setIsCharging(true)
        runBlocking { ctx.repo.db.vehicles().upsert(Vehicle(id = CAR, name = "Kombi", manualOdometer = odometerAtStart.toInt())) }
        ObdPrefs.setAdapter(ctx, CAR, ADDRESS)
        ObdPrefs.setWays(ctx, CAR, WAYS)
        Prefs(ctx).run { fixedVehicle = CAR; tripLog = true; tripRoute = true; tripPlaces = false; tripMergeMin = 0; debugLog = true }
        DebugLog.setEnabled(ctx, true)
        return boot()
    }

    private fun boot() = Robolectric.buildService(ObdDriveService::class.java, Intent().setAction(ObdDriveService.ACTION_START).putExtra(ObdDriveService.EXTRA_VEHICLE, CAR))
        .create().startCommand(0, 1).also { time.advance() }

    /** Strom weg und wieder da: Die App verliert alles, was nicht gespeichert ist. */
    fun powerCut(offSeconds: Int) {
        service.destroy()
        time.clear()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(offSeconds.toLong()))
        service = boot()
    }

    /** [seconds] lang mit [speed] fahren bzw. stehen. */
    fun drive(seconds: Int, speed: Int = 0) {
        kmh = speed
        repeat(seconds) { second() }
    }

    /** Losfahren, [km] mit [speed] fahren, abstellen und warten, bis alles gespeichert ist. */
    fun trip(km: Int, speed: Int = 60) {
        engine = true
        drive(5)
        drive(km * 3600 / speed, speed)
        drive(5)
        park()
    }

    fun park(seconds: Int = 60) { engine = false; drive(seconds) }

    private fun second() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        odometer += kmh / 3600.0
        if (engine) coolant = minOf(90.0, coolant + 0.2)
        lat += kmh / 3.6 / 111_195
        shadowOf(ctx.getSystemService(LocationManager::class.java)).simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = lat; longitude = 9.0; accuracy = 5f; speed = kmh / 3.6f
                time = this@DriveSimulation.now; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        shadowOf(Looper.getMainLooper()).idle()
        time.advance()
    }

    fun trips(): List<Trip> {
        // Gespeichert wird im Hintergrund
        repeat(400) {
            if (TripStore.all(ctx).isEmpty() || it == 399) return runBlocking { ctx.repo.db.trips().forVehicle(CAR) }.sortedBy { t -> t.startTime }
            time.advance()
            Thread.sleep(5)
        }
        error("nicht erreichbar")
    }

    fun log() = DebugLog.file(ctx).takeIf { it.exists() }?.readText().orEmpty()

    fun end() {
        service.destroy()
        Elm327.simulated = null
        ObdDriveService.io = Dispatchers.IO
        TrueTime.reset()
    }

    /** Adapter mit der Sprache eines ELM327. */
    private inner class FakeElm {
        private val answer = StringBuilder()
        private val command = StringBuilder()

        fun connection() = Elm327(
            object : InputStream() {
                override fun available() = synchronized(answer) { check(); answer.length }
                override fun read() = synchronized(answer) { check(); answer[0].code.also { answer.deleteCharAt(0) } }
            },
            object : OutputStream() {
                override fun write(b: Int) = synchronized(answer) {
                    check()
                    if (b.toChar() != '\r') command.append(b.toChar())
                    else { answer.append(reply(command.toString())).append("\r\r>"); command.clear() }
                    Unit
                }
            },
        ) {}

        private fun check() { if (adapter == Adapter.GONE) throw IOException("Verbindung abgerissen") }

        private fun reply(c: String): String = when {
            c == "ATDPN" -> "A6"
            c == "ATZ" || c.startsWith("ATSH") -> { dde.address(c); "OK" }
            c.startsWith("AT") -> "OK"
            adapter == Adapter.SILENT -> "NO DATA"
            c == "010C" -> "410C%04X".format(if (engine) (900 + kmh * 20) * 4 else 0)
            c == "010D" -> "410D%02X".format(kmh)
            c == "0105" -> { coolantReads++; "4105%02X".format(coolant.toInt() + 40) }
            c == "0123" -> "4123%04X".format(if (engine) 6000 + kmh * 100 else 0)
            c == "010F" -> "410F3A"
            c == "0142" -> "4142%04X".format(if (engine) 14_300 else 12_500)
            c == "01A6" && givesKm -> "41A6%08X".format((odometer * 10).roundToInt())
            else -> dde.reply(c) ?: "NO DATA"
        }
    }

    companion object {
        const val CAR = "sim-car"
        /** Wie ein BMW-Diesel: Öl, Ladedruck und Abgas über die Leseliste, alles andere genormt. */
        val WAYS = EngineWays(
            mapOf(
                EngineValue.COOLANT to ReadWay.STANDARD, EngineValue.OIL to ReadWay.BMW_LIST, EngineValue.BOOST to ReadWay.BMW_LIST,
                EngineValue.EXHAUST to ReadWay.BMW_LIST, EngineValue.RAIL to ReadWay.STANDARD, EngineValue.INTAKE to ReadWay.STANDARD,
                EngineValue.BATTERY to ReadWay.STANDARD,
            ),
        )
        /** Luftdruck in kPa. */
        private const val AIR = 101.0
        private const val ADDRESS = "00:1D:A5:00:00:09"
        private const val T0 = 1_800_000_000_000L
    }
}

/**
 * Zeitraffer für die Fahrterkennung: Wartezeiten zählen in der simulierten Zeit. Weiter geht es erst, wenn die geweckten
 * Aufgaben wieder warten oder fertig sind.
 */
@OptIn(InternalCoroutinesApi::class)
private class Accelerator : CoroutineDispatcher(), Delay {
    private class Entry(val at: Long, val job: Job?, val run: () -> Unit)

    private val waiting = ArrayList<Entry>()
    private val busy = HashSet<Job>()

    /** Eine Aufgabe gilt als beschäftigt, bis sie wieder wartet oder fertig ist – auch während sie auf den Adapter oder die Datenbank wartet. */
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        context[Job]?.let { synchronized(this) { busy += it } }
        Dispatchers.IO.dispatch(context, block)
    }

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        val job = continuation.context[Job]
        val e = Entry(SystemClock.elapsedRealtime() + timeMillis, job) { dispatch(continuation.context) { continuation.resumeWith(Result.success(Unit)) } }
        add(e)
        continuation.invokeOnCancellation { remove(e) }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
        val e = Entry(SystemClock.elapsedRealtime() + timeMillis, null) { block.run() }
        add(e)
        return DisposableHandle { remove(e) }
    }

    @Synchronized private fun add(e: Entry) { waiting += e; busy -= e.job ?: return }
    @Synchronized private fun remove(e: Entry) { waiting -= e }
    @Synchronized fun clear() { waiting.clear(); busy.clear() }
    @Synchronized private fun idle(): Boolean { busy.removeAll { !it.isActive }; return busy.isEmpty() }

    /** Alles Fällige ausführen und abwarten – höchstens kurz, falls eine Aufgabe auf den Adapter wartet. */
    fun advance() {
        val due = synchronized(this) {
            waiting.filter { it.at <= SystemClock.elapsedRealtime() }.also { waiting -= it.toSet() }
        }
        due.forEach { it.run() }
        val until = System.nanoTime() + 60_000_000
        while (!idle() && System.nanoTime() < until) Thread.sleep(0, 200_000)
    }
}
