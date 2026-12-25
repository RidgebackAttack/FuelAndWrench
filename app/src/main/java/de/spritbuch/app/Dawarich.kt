package de.spritbuch.app

import android.content.Context
import android.location.Location
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Dawarich (selbst betriebener Standortverlauf): Streckenpunkte der laufenden Fahrt an den eigenen Server.
 * Nur das Gerät, das aufzeichnet, sendet – per Sync angekommene Strecken nie (keine Doppelten).
 * Punkte gehen erst in eine Warteschlange (Datei) und von dort an die Overland-Schnittstelle; ohne Netz
 * bleiben sie liegen und werden nachgeschickt.
 */
object Dawarich {
    private const val DIR = "dawarich"
    private const val QUEUE = "queue.jsonl"
    private const val BATCH = 500
    private val lock = Any()
    private val sending = Mutex()
    @Volatile private var again = false
    @Volatile private var lastTry = 0L
    /** Nach einem Fehlschlag so lange nicht bei jedem Punkt neu versuchen; die Punkte sammeln sich in der Warteschlange. */
    private const val PAUSE_MS = 30_000L
    @Volatile private var pausedUntil = 0L
    /** Schreibt die Punkte nacheinander, ohne die Ortung (Haupt-Thread) aufzuhalten. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun queue(ctx: Context) = File(File(ctx.filesDir, DIR).apply { mkdirs() }, QUEUE)

    fun enabled(ctx: Context): Boolean {
        val p = Prefs(ctx)
        return p.dawarichOn && p.dawarichUrl.isNotBlank() && p.dawarichKey.isNotBlank()
    }

    /** Server-Adresse vereinheitlichen: https ergänzen, Schrägstrich am Ende weg. */
    fun base(url: String): String {
        val u = url.trim().trimEnd('/')
        return if (u.startsWith("http://") || u.startsWith("https://")) u else "https://$u"
    }

    private val iso = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }

    /** Ein Punkt im Overland-Format (GeoJSON-Feature). */
    fun feature(lat: Double, lon: Double, time: Long, acc: Float?, alt: Double?, speed: Float?, vAcc: Float? = null): JSONObject =
        JSONObject().apply {
            put("type", "Feature")
            put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(lon).put(lat)))
            put("properties", JSONObject().apply {
                put("timestamp", iso.get()!!.format(java.util.Date(time)))
                acc?.let { put("horizontal_accuracy", it.toDouble()) }
                vAcc?.let { put("vertical_accuracy", it.toDouble()) }
                alt?.let { put("altitude", it) }
                speed?.let { put("speed", it.toDouble()) }
                put("device_id", "fuel-and-wrench")
            })
        }

    /** Neuer Punkt der laufenden Fahrt (vom aufzeichnenden Gerät). */
    fun onFix(ctx: Context, l: Location, time: Long = l.takenAt()) {
        if (!Prefs(ctx).dawarichOn) return
        scope.launch(writer) { if (enabled(ctx)) queue(ctx, l, time) }
    }

    private fun queue(ctx: Context, l: Location, time: Long) {
        val f = feature(
            l.latitude, l.longitude, time,
            if (l.hasAccuracy()) l.accuracy else null,
            if (l.hasAltitude()) l.altitude else null,
            if (l.hasSpeed()) l.speed else null,
            if (android.os.Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) l.verticalAccuracyMeters else null,
        )
        synchronized(lock) { runCatching { queue(ctx).appendText(f.toString() + "\n") } }
        val every = Prefs(ctx).dawarichEvery
        val now = System.currentTimeMillis()
        if (now in pausedUntil - PAUSE_MS until pausedUntil) return
        when {
            every == 0 -> kick(ctx)
            every > 0 && now - lastTry >= every * 1000L -> kick(ctx)
        }
    }

    /** Fahrt vorbei: Rest senden; ohne Netz übernimmt Android das später. */
    fun tripEnded(ctx: Context) {
        scope.launch(writer) {
            if (!enabled(ctx) || pending(ctx) == 0) return@launch
            kick(ctx)
            schedule(ctx, delaySec = 60)
        }
    }

    fun pending(ctx: Context): Int = synchronized(lock) {
        val q = queue(ctx)
        if (!q.isFile) 0 else q.useLines { seq -> seq.count { it.isNotBlank() } }
    }

    /** Senden anstoßen; läuft schon eine Übertragung, nimmt die die neuen Punkte gleich mit. */
    fun kick(ctx: Context) {
        lastTry = System.currentTimeMillis()
        again = true
        if (sending.isLocked) return
        scope.launch { flush(ctx.applicationContext) }
    }

    /** Warteschlange leeren; false = (noch) nicht alles gesendet. */
    suspend fun flush(ctx: Context, fromWorker: Boolean = false): Boolean {
        if (!sending.tryLock()) { again = true; return true }
        try {
            do {
                again = false
                while (true) {
                    val lines = synchronized(lock) {
                        val q = queue(ctx)
                        if (!q.isFile) emptyList() else q.useLines { it.filter { l -> l.isNotBlank() }.take(BATCH).toList() }
                    }
                    if (lines.isEmpty()) break
                    val code = post(ctx, lines)
                    if (code !in 200..299) {
                        val p = Prefs(ctx)
                        p.dawarichLastError = if (code < 0) str(R.string.dw_err_network) else str(R.string.dw_err_http, code)
                        DebugLog.info("Dawarich: Senden fehlgeschlagen ($code), ${lines.size} Punkte warten")
                        pausedUntil = System.currentTimeMillis() + PAUSE_MS
                        if (!fromWorker) schedule(ctx)
                        return false
                    }
                    // Gesendete Zeilen entfernen – neue, inzwischen angehängte bleiben stehen
                    synchronized(lock) {
                        val q = queue(ctx)
                        val all = q.readLines().filter { it.isNotBlank() }
                        val rest = all.drop(lines.size)
                        if (rest.isEmpty()) q.delete() else q.writeSafely(rest.joinToString("\n", postfix = "\n").toByteArray())
                    }
                    Prefs(ctx).apply { dawarichLastSent = System.currentTimeMillis(); dawarichLastError = "" }
                }
            } while (again)
            return true
        } finally {
            sending.unlock()
        }
    }

    /** -1 = keine Verbindung, sonst HTTP-Status. */
    private fun post(ctx: Context, lines: List<String>): Int {
        val p = Prefs(ctx)
        val body = JSONObject().put("locations", JSONArray().apply { lines.forEach { put(JSONObject(it)) } })
        val req = Request.Builder()
            .url(base(p.dawarichUrl) + "/api/v1/overland/batches")
            .header("Authorization", "Bearer " + p.dawarichKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return runCatching { Http.short.newCall(req).execute().use { it.code } }.getOrDefault(-1)
    }

    /** Verbindung prüfen (Einstellungen): Text für die Anzeige. */
    suspend fun test(url: String, key: String): String = withContext(Dispatchers.IO) {
        if (url.isBlank() || key.isBlank()) return@withContext str(R.string.dw_test_missing)
        val req = Request.Builder().url(base(url) + "/api/v1/users/me").header("Authorization", "Bearer " + key.trim()).get().build()
        val code = runCatching { Http.short.newCall(req).execute().use { it.code } }.getOrDefault(-1)
        when {
            code in 200..299 -> str(R.string.dw_test_ok)
            code == 401 -> str(R.string.dw_test_key)
            // Ältere Dawarich-Versionen ohne diese Abfrage: Server erreichbar, Schlüssel erst beim Senden geprüft
            code == 404 -> str(R.string.dw_test_reachable)
            code < 0 -> str(R.string.dw_err_network)
            else -> str(R.string.dw_err_http, code)
        }
    }

    /** Nachsenden, sobald Netz da ist (auch nach Neustart). */
    fun schedule(ctx: Context, delaySec: Long = 0) {
        val req = OneTimeWorkRequestBuilder<DawarichWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delaySec, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        runCatching { WorkManager.getInstance(ctx).enqueueUniqueWork("dawarich", ExistingWorkPolicy.REPLACE, req) }
    }
}

class DawarichWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!Dawarich.enabled(applicationContext)) return Result.success()
        return if (Dawarich.flush(applicationContext, fromWorker = true)) Result.success() else Result.retry()
    }
}
