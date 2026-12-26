package de.spritbuch.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.text.format.DateFormat
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Double.fmt(decimals: Int = 2): String = String.format(appLocale(), "%,.${decimals}f", this)
fun Int.km(): String = String.format(appLocale(), "%,d km", this)
fun Int.dist(unit: String): String = String.format(appLocale(), "%,d %s", this, unit)

/** Einheiten pro Fahrzeug. Werte werden in den Einheiten des Fahrzeugs gespeichert. */
object Units {
    val distanceUnits get() = linkedMapOf("km" to str(R.string.unit_km), "mi" to str(R.string.unit_mi))
    val volumeUnits get() = linkedMapOf("l" to str(R.string.unit_l), "gal_us" to str(R.string.unit_gal_us), "gal_uk" to str(R.string.unit_gal_uk))
    val formats get() = linkedMapOf(
        "per100" to str(R.string.format_per100),
        "perUnit" to str(R.string.format_perunit),
    )
    val currencies = listOf("€", "DKK", "£", "\$", "CHF", "SEK", "NOK", "PLN", "CZK")

    fun distFactorToKm(u: String) = UnitChange.toKm(u)
    fun volFactorToL(u: String) = UnitChange.toLiters(u)
    fun isLiquid(fuel: String) = UnitChange.isLiquid(fuel)
    fun amount(v: Vehicle?, fuel: String): String = when (fuel) {
        "Strom" -> "kWh"
        "CNG" -> "kg"
        else -> if (v?.volumeUnit == "gal_us" || v?.volumeUnit == "gal_uk") "gal" else "l"
    }
    fun dist(v: Vehicle?) = v?.distanceUnit ?: "km"
    fun cur(v: Vehicle?) = v?.currency ?: "€"

    /** per100 = Menge je 100 Strecke in Fahrzeugeinheiten (aus computeStats). */
    fun consumption(v: Vehicle?, fuel: String, per100: Double?): String {
        if (per100 == null || per100 <= 0) return "–"
        val amt = amount(v, fuel)
        val d = dist(v)
        return if (v?.consumptionFormat == "perUnit") {
            val label = if (d == "mi" && amt == "gal") {
                if (v.volumeUnit == "gal_uk") "mpg (UK)" else "mpg (US)"
            } else "$d/$amt"
            "${(100.0 / per100).fmt(1)} $label"
        } else {
            "${per100.fmt()} $amt/100 $d"
        }
    }
}
private fun pattern(skeleton: String) = DateFormat.getBestDateTimePattern(appLocale(), skeleton)
fun Long.time(): String = SimpleDateFormat(pattern("HHmm"), appLocale()).format(Date(this))
fun Long.timeSeconds(): String = SimpleDateFormat(pattern("HHmmss"), appLocale()).format(Date(this))
fun Long.dateTime(): String = SimpleDateFormat(pattern("ddMMyyyyHHmm"), appLocale()).format(Date(this))
fun yearOf(ts: Long): Int = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
fun Long.date(): String = SimpleDateFormat(pattern("ddMMyyyy"), appLocale()).format(Date(this))
/** z. B. „Sep. 2027“ */
fun Long.monthYear(): String = SimpleDateFormat(pattern("MMMyyyy"), appLocale()).format(Date(this))
/** z. B. „Do., 19.11.2026“ */
fun Long.dayDate(): String = SimpleDateFormat(pattern("EEEddMMyyyy"), appLocale()).format(Date(this))

/** Liest Zahlen mit Komma oder Punkt als Dezimaltrenner (auch mit Tausendertrennern). */
fun String.toDoubleDe(): Double? {
    val s = trim().replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
    val lc = s.lastIndexOf(',')
    val ld = s.lastIndexOf('.')
    val norm = when {
        lc >= 0 && ld >= 0 -> if (lc > ld) s.replace(".", "").replace(',', '.') else s.replace(",", "")
        lc >= 0 -> if (Regex("""\d{1,3}(,\d{3})+""").matches(s) &&
            DecimalFormatSymbols.getInstance(appLocale()).decimalSeparator == '.') s.replace(",", "")
        else s.replace(',', '.')
        else -> s
    }
    return norm.toDoubleOrNull()
}
fun String.toIntKm(): Int? = filter { it.isDigit() }.toIntOrNull()

/** Kombiniert ein vom DatePicker geliefertes UTC-Datum mit der Uhrzeit eines lokalen Zeitstempels. */
fun combineDate(utcDateMillis: Long, timeOf: Long): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcDateMillis }
    val local = Calendar.getInstance().apply { timeInMillis = timeOf }
    local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
    return local.timeInMillis
}

/** Für den DatePicker: lokales Datum als UTC-Mitternacht. */
fun toUtcDate(localMillis: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = localMillis }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

/**
 * Datei als Ganzes schreiben: Wird die App dabei beendet oder der Strom abgeschaltet, bleibt der alte Inhalt stehen
 * statt einer halben Datei.
 */
fun File.writeSafely(data: ByteArray) = writeSafely { it.write(data) }

fun File.writeSafely(write: (OutputStream) -> Unit) {
    parentFile?.mkdirs()
    val tmp = File(parentFile, "$name.tmp")
    try {
        FileOutputStream(tmp).use { write(it); it.fd.sync() }
    } catch (e: Exception) {
        tmp.delete()
        throw e
    }
    if (!tmp.renameTo(this)) { delete(); if (!tmp.renameTo(this)) throw IOException("$name nicht geschrieben") }
}

object PhotoStore {
    fun name(vehicleId: String, version: Long) = SyncFiles.photoName(vehicleId, version)
    fun file(ctx: Context, vehicleId: String, version: Long) =
        File(File(ctx.filesDir, "photos"), name(vehicleId, version))

    /** Liest ein Bild ein, verkleinert es auf max. 1280 px, korrigiert die Drehung und speichert es als JPEG. */
    suspend fun import(ctx: Context, uri: Uri, vehicleId: String): Long = withContext(Dispatchers.IO) {
        val version = now()
        val resolver = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1280) sample *= 2
        val bmp = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error(str(R.string.err_image_read))
        val rotation = runCatching {
            resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        }.getOrDefault(0)
        val finalBmp = if (rotation != 0) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        } else bmp
        file(ctx, vehicleId, version).writeSafely { finalBmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        version
    }
}

data class ReminderTemplate(val title: String, val km: Int, val months: Int = 0)
fun templateTitle(t: String): String = if (t == OIL_TEMPLATE) str(R.string.default_oil_change) else t

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("spritbuch", Context.MODE_PRIVATE)

    /** Erinnerungen in der Übersicht aufgeklappt (alle) oder eingeklappt (nur Fälliges, schmal). */
    var remindersExpanded: Boolean
        get() = sp.getBoolean("remindersExpanded", false)
        set(v) = sp.edit().putBoolean("remindersExpanded", v).apply()

    var url: String
        get() = sp.getString("url", "") ?: ""
        set(v) = sp.edit().putString("url", v.trim()).apply()
    var user: String
        get() = sp.getString("user", "") ?: ""
        set(v) = sp.edit().putString("user", v.trim()).apply()
    /** App-Passwort – verschlüsselt mit dem Android-Schlüsselspeicher; ältere Klartext-Werte werden beim Lesen umgestellt. */
    var password: String
        get() {
            val stored = sp.getString("password", "") ?: ""
            if (stored.isNotEmpty() && !stored.startsWith("ks1:")) password = stored
            return Secrets.open(stored)
        }
        set(v) = sp.edit().putString("password", Secrets.seal(v)).apply()
    /** Persönlicher Tankerkönig-Schlüssel für aktuelle Spritpreise (verschlüsselt gespeichert). */
    var tankerkoenigKey: String
        get() = Secrets.open(sp.getString("tankerkoenigKey", "") ?: "")
        set(v) = sp.edit().putString("tankerkoenigKey", Secrets.seal(v.trim())).apply()
    /** Suchradius für Spritpreise in km. */
    var priceRadius: Int
        get() = sp.getInt("priceRadius", 5)
        set(v) = sp.edit().putInt("priceRadius", v).apply()
    /** Ende-zu-Ende-Verschlüsselung für den Sync. */
    var syncEncrypt: Boolean
        get() = sp.getBoolean("syncEncrypt", false)
        set(v) = sp.edit().putBoolean("syncEncrypt", v).apply()
    /** Sync-Passwort (nur auf den Geräten, nie auf dem Server). Bleibt auch nach dem Ausschalten, um alte Daten zu lesen. */
    var syncPassphrase: String
        get() = Secrets.open(sp.getString("syncPassphrase", "") ?: "")
        set(v) = sp.edit().putString("syncPassphrase", Secrets.seal(v)).apply()
    /** Schlüssel-Kennung, für die die Prüfdatei auf dem Server angelegt ist. */
    var syncCheckFor: String
        get() = sp.getString("syncCheckFor", "") ?: ""
        set(v) = sp.edit().putString("syncCheckFor", v).apply()
    /** Kennung des zuletzt benutzten Sync-Schlüssels (zum Vergleichen zwischen Geräten), leer = unverschlüsselt. */
    var syncKeyId: String
        get() = sp.getString("syncKeyId", "") ?: ""
        set(v) = sp.edit().putString("syncKeyId", v).apply()
    /** Auf diesem Gerät umgeschaltet, beim nächsten Sync auf dem Server umsetzen. */
    var syncEncryptChanged: Boolean
        get() = sp.getBoolean("syncEncryptChanged", false)
        set(v) = sp.edit().putBoolean("syncEncryptChanged", v).apply()
    /** Beim nächsten Sync Fotos und Belege neu hochladen (nach Ein-/Ausschalten der Verschlüsselung). */
    var reuploadFiles: Boolean
        get() = sp.getBoolean("reuploadFiles", false)
        set(v) = sp.edit().putBoolean("reuploadFiles", v).apply()
    /** Basisadresse des Servers (z. B. https://cloud.example.de). */
    var server: String
        get() = sp.getString("server", "") ?: ""
        set(v) = sp.edit().putString("server", v.trim()).apply()
    /** Gewählter Ordner relativ zum WebDAV-Stamm (unkodiert). */
    var folder: String
        get() = sp.getString("folder", "") ?: ""
        set(v) = sp.edit().putString("folder", v.trim('/')).apply()
    var lastSync: String
        get() = sp.getString("lastSync", "") ?: ""
        set(v) = sp.edit().putString("lastSync", v).apply()

    /** Ergebnis des letzten Abgleichs (für die Anzeige an der Titelleiste); null = noch keiner. */
    var lastSyncOk: Boolean?
        get() = if (sp.contains("lastSyncOk")) sp.getBoolean("lastSyncOk", false) else null
        set(v) = sp.edit().apply { if (v == null) remove("lastSyncOk") else putBoolean("lastSyncOk", v) }.apply()
    var lastSyncError: String
        get() = sp.getString("lastSyncError", "") ?: ""
        set(v) = sp.edit().putString("lastSyncError", v).apply()
    var uploadedPhotos: Set<String>
        get() = sp.getStringSet("uploadedPhotos", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("uploadedPhotos", v).apply()
    var uploadedAttachments: Set<String>
        get() = sp.getStringSet("uploadedAttachments", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("uploadedAttachments", v).apply()
    /** Für diese Adresse ist geprüft, ob dort Garage läuft ([isGarage]). */
    var garageCheckedFor: String
        get() = sp.getString("garageCheckedFor", "") ?: ""
        set(v) = sp.edit().putString("garageCheckedFor", v).apply()
    var isGarage: Boolean
        get() = sp.getBoolean("isGarage", false)
        set(v) = sp.edit().putBoolean("isGarage", v).apply()

    /** Verbindung zum Server vergessen; Daten auf dem Gerät und auf dem Server bleiben. */
    fun disconnect() {
        listOf("url", "server", "folder", "user", "password", "lastSync", "lastSyncOk", "lastSyncError", "isGarage")
            .fold(sp.edit()) { e, key -> e.remove(key) }.apply()
        forgetUploads()
    }

    /** Nach einem Wechsel des Servers oder Ordners: beim nächsten Abgleich jede Datei dort neu prüfen und Fehlendes hochladen. */
    fun forgetUploads() {
        uploadedPhotos = emptySet()
        uploadedAttachments = emptySet()
        uploadedRoutes = emptySet()
        garageCheckedFor = ""
    }
    var notified: Set<String>
        get() = sp.getStringSet("notified", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("notified", v).apply()

    /** Vorlagen für automatisch angelegte Erinnerungen (Intervall in km und/oder Monaten). */
    var reminderTemplates: List<ReminderTemplate>
        get() = (sp.getString("reminderTemplates", null) ?: "$OIL_TEMPLATE|$OIL_TEMPLATE_KM")
            .split("\n").mapNotNull { line ->
                val p = line.split("|")
                val km = p.getOrNull(1)?.toIntOrNull() ?: 0
                val months = p.getOrNull(2)?.toIntOrNull() ?: 0
                if (p[0].isBlank() || (km <= 0 && months <= 0)) null else ReminderTemplate(p[0], km, months)
            }
        set(v) = sp.edit()
            .putString("reminderTemplates", encodeTemplates(v))
            .putLong("templatesUpdatedAt", now())
            .apply()

    private fun encodeTemplates(v: List<ReminderTemplate>) = v.joinToString("\n") { "${it.title}|${it.km}|${it.months}" }

    val templatesUpdatedAt: Long get() = sp.getLong("templatesUpdatedAt", 0L)

    /** Übernahme vom Sync, ohne den Zeitstempel neu zu setzen. */
    fun setTemplatesFromSync(v: List<ReminderTemplate>, ts: Long) {
        sp.edit()
            .putString("reminderTemplates", encodeTemplates(v))
            .putLong("templatesUpdatedAt", ts)
            .apply()
    }

    /** Datenschutz: Tankstellensuche über OpenStreetMap (Overpass-API). */
    var useOverpass: Boolean
        get() = sp.getBoolean("useOverpass", true)
        set(v) = sp.edit().putBoolean("useOverpass", v).apply()
    /** Datenschutz: Adresse über den Android-Geocoder (bei Google-Android: Google-Server). */
    var useGeocoder: Boolean
        get() = sp.getBoolean("useGeocoder", false)
        set(v) = sp.edit().putBoolean("useGeocoder", v).apply()

    /** Datenschutz: Netzwerk-Ortung (WLAN/Mobilfunk – bei Google-Android über Google). Standard: aus = nur GPS. */
    var useNetworkLocation: Boolean
        get() = sp.getBoolean("useNetworkLocation", false)
        set(v) = sp.edit().putBoolean("useNetworkLocation", v).apply()

    /** Ohne das Passwort zu entschlüsseln (Schlüsselspeicher ist langsam; wird bei jeder Änderung abgefragt). */
    val configured: Boolean get() = url.isNotBlank() && user.isNotBlank() && !sp.getString("password", "").isNullOrEmpty()

    /**
     * Fahrzeuge, die dieses Gerät anzeigt (z. B. Navi im Auto nur das Auto). null = alle.
     * Synchronisiert werden trotzdem alle Daten, damit auf dem Server nichts verloren geht.
     */
    var visibleVehicles: Set<String>?
        get() = if (sp.getBoolean("allVehicles", true)) null else sp.getStringSet("visibleVehicles", emptySet())?.toSet()
        set(v) = sp.edit().putBoolean("allVehicles", v == null).putStringSet("visibleVehicles", v ?: emptySet()).apply()

    fun shows(vehicleId: String): Boolean = visibleVehicles?.contains(vehicleId) ?: true

    /** Kontextmenü am App-Icon: "generic" (mit Fahrzeugauswahl) oder "perVehicle". */
    var shortcutMode: String
        get() = sp.getString("shortcutMode", "generic") ?: "generic"
        set(v) = sp.edit().putString("shortcutMode", v).apply()

    /** Update-Hinweis (nur bei direkt installierter APK): fragt GitHub nach der neuesten Version. */
    var debugLog: Boolean
        get() = sp.getBoolean("debugLog", false)
        set(v) = sp.edit().putBoolean("debugLog", v).apply()
    var updateCheck: Boolean
        get() = sp.getBoolean("updateCheck", true)
        set(v) = sp.edit().putBoolean("updateCheck", v).apply()
    /** Einrichtungsassistent schon gesehen (abgeschlossen, übersprungen oder „nicht mehr anzeigen“). */
    var wizardSeen: Boolean
        get() = sp.getBoolean("wizardSeen", false)
        set(v) = sp.edit().putBoolean("wizardSeen", v).apply()
    /** Fahrtenbuch: jede per OBD erkannte Fahrt eintragen (Einstellung je Gerät). */
    var tripLog: Boolean
        get() = sp.getBoolean("tripLog", false)
        set(v) = sp.edit().putBoolean("tripLog", v).apply()
    /** Fahrtenbuch: Start- und Zielort per GPS speichern (braucht Standort „Immer zulassen“). */
    var tripPlaces: Boolean
        get() = sp.getBoolean("tripPlaces", false)
        set(v) = sp.edit().putBoolean("tripPlaces", v).apply()
    /** Fahrtenbuch: Streckenverlauf aufzeichnen (alle ~100 m; Standort „Immer zulassen“). */
    var tripRoute: Boolean
        get() = sp.getBoolean("tripRoute", false)
        set(v) = sp.edit().putBoolean("tripRoute", v).apply()
    /** Ende der letzten Fahrt, die dieses Gerät eingetragen hat. */
    var lastTripAt: Long
        get() = sp.getLong("lastTripAt", 0L)
        set(v) = sp.edit().putLong("lastTripAt", v).apply()
    /** Festeinbau: Schweigt der Adapter, beginnt und endet die Fahrt nach dem GPS. */
    var tripGpsStart: Boolean
        get() = sp.getBoolean("tripGpsStart", true)
        set(v) = sp.edit().putBoolean("tripGpsStart", v).apply()
    /** Hochgeladene Streckendateien. */
    var uploadedRoutes: Set<String>
        get() = sp.getStringSet("uploadedRoutes", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("uploadedRoutes", v).apply()
    /** Welche Kurven der Verlauf einer Fahrt zeigt ([TripCurves]). */
    var tripCurves: Set<String>
        get() = sp.getStringSet("tripCurves", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("tripCurves", v).apply()
    /** Kühlmittel und Öl gemeinsam in einem Feld. */
    var tripTempsJoined: Boolean
        get() = sp.getBoolean("tripTempsJoined", true)
        set(v) = sp.edit().putBoolean("tripTempsJoined", v).apply()
    /** Was die [LiveTile] zeigt, als Namen von [LiveValue]; leer = nichts gewählt. */
    var liveValues: Set<String>
        get() = sp.getStringSet("liveValues", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("liveValues", v).apply()
    /** Reihen der [LiveTile]: 1 oder 2. */
    var liveRows: Int
        get() = sp.getInt("liveRows", 1).coerceIn(1, 2)
        set(v) = sp.edit().putInt("liveRows", v).apply()
    /** [LiveTile]: Verhalten beim Motorstart, Größe und Lage (Anteil des freien Platzes, 0–1). */
    var liveStart: LiveTile.Start
        get() = LiveTile.Start.entries.firstOrNull { it.name == sp.getString("liveStart", null) } ?: LiveTile.Start.MANUAL
        set(v) = sp.edit().putString("liveStart", v.name).apply()
    var liveSize: LiveSize
        get() = LiveSize.entries.firstOrNull { it.name == sp.getString("liveSize", null) } ?: LiveSize.MEDIUM
        set(v) = sp.edit().putString("liveSize", v.name).apply()
    var liveX: Float
        get() = sp.getFloat("liveX", 1f)
        set(v) = sp.edit().putFloat("liveX", v).apply()
    var liveY: Float
        get() = sp.getFloat("liveY", 0.5f)
        set(v) = sp.edit().putFloat("liveY", v).apply()
    /** Streckenaufzeichnung: Mindestabstand zwischen zwei Punkten (m). Standard = bisheriges Verhalten. */
    var tripGpsDist: Int
        get() = sp.getInt("tripGpsDist", GpsPreset.BALANCED.distM)
        set(v) = sp.edit().putInt("tripGpsDist", v.coerceIn(GpsPreset.DIST_MIN, GpsPreset.DIST_MAX)).apply()
    /** Streckenaufzeichnung: Ortungsintervall (s). */
    var tripGpsSec: Int
        get() = sp.getInt("tripGpsSec", GpsPreset.BALANCED.sec)
        set(v) = sp.edit().putInt("tripGpsSec", v.coerceIn(GpsPreset.SEC_MIN, GpsPreset.SEC_MAX)).apply()
    /** Am Ladekabel immer mit der Stufe „Genau“ aufzeichnen. */
    var tripGpsChargeExact: Boolean
        get() = sp.getBoolean("tripGpsChargeExact", false)
        set(v) = sp.edit().putBoolean("tripGpsChargeExact", v).apply()
    // Dawarich (selbst betriebener Standortverlauf): Streckenpunkte dieses Geräts senden
    var dawarichOn: Boolean
        get() = sp.getBoolean("dawarichOn", false)
        set(v) = sp.edit().putBoolean("dawarichOn", v).apply()
    var dawarichUrl: String
        get() = sp.getString("dawarichUrl", "") ?: ""
        set(v) = sp.edit().putString("dawarichUrl", v.trim()).apply()
    /** API-Schlüssel – verschlüsselt abgelegt, wird nicht synchronisiert. */
    var dawarichKey: String
        get() = Secrets.open(sp.getString("dawarichKey", "") ?: "")
        set(v) = sp.edit().putString("dawarichKey", Secrets.seal(v.trim())).apply()
    /** Senden: 0 = sofort (live), sonst alle n Sekunden, -1 = nur am Fahrtende. */
    var dawarichEvery: Int
        get() = sp.getInt("dawarichEvery", 0)
        set(v) = sp.edit().putInt("dawarichEvery", v).apply()
    var dawarichLastSent: Long
        get() = sp.getLong("dawarichLastSent", 0L)
        set(v) = sp.edit().putLong("dawarichLastSent", v).apply()
    var dawarichLastError: String
        get() = sp.getString("dawarichLastError", "") ?: ""
        set(v) = sp.edit().putString("dawarichLastError", v).apply()
    /** Fahrtenbuch: alle Fahrten eines Tages als eine anzeigen. */
    var tripDayView: Boolean
        get() = sp.getBoolean("tripDayView", false)
        set(v) = sp.edit().putBoolean("tripDayView", v).apply()
    /** Festeinbau (z. B. Headunit im Auto): Fahrzeug, in dem dieses Gerät fest verbaut ist; leer = aus. */
    var fixedVehicle: String
        get() = sp.getString("fixedVehicle", "") ?: ""
        set(v) = sp.edit().putString("fixedVehicle", v).apply()
    /** Fahrtenbuch: beginnt innerhalb so vieler Minuten eine neue Fahrt, wird sie an die vorige angehängt (0 = nie). */
    var tripMergeMin: Int
        get() = sp.getInt("tripMergeMin", 30)
        set(v) = sp.edit().putInt("tripMergeMin", v.coerceIn(0, 24 * 60)).apply()
    /** Fahrer, der bei neuen Fahrten von diesem Gerät eingetragen wird. */
    var tripDriver: String
        get() = sp.getString("tripDriver", "") ?: ""
        set(v) = sp.edit().putString("tripDriver", v.trim()).apply()
    /** Ausgeblendete Reiter der Fahrzeugseite (Übersicht ist immer sichtbar). */
    var hiddenTabs: Set<String>
        get() = sp.getStringSet("hiddenTabs", setOf(Tabs.TRIPS)) ?: setOf(Tabs.TRIPS)
        set(v) = sp.edit().putStringSet("hiddenTabs", v - Tabs.OVERVIEW).apply()
    fun showsTab(key: String) = key == Tabs.OVERVIEW || key !in hiddenTabs
    fun setTabShown(key: String, on: Boolean) { hiddenTabs = if (on) hiddenTabs - key else hiddenTabs + key }

    /** Radsätze anzeigen (im Assistenten abwählbar). */
    var showTires: Boolean
        get() = sp.getBoolean("showTires", true)
        set(v) = sp.edit().putBoolean("showTires", v).apply()
    /** Spritpreise anzeigen (im Assistenten abwählbar). */
    var showPrices: Boolean
        get() = sp.getBoolean("showPrices", true)
        set(v) = sp.edit().putBoolean("showPrices", v).apply()
    /** Zeitraum der Verlaufsdiagramme (siehe ChartRange). */
    var chartRange: String
        get() = sp.getString("chartRange", ChartRange.LAST30) ?: ChartRange.LAST30
        set(v) = sp.edit().putString("chartRange", v).apply()
    var chartFrom: Long
        get() = sp.getLong("chartFrom", 0)
        set(v) = sp.edit().putLong("chartFrom", v).apply()
    var chartTo: Long
        get() = sp.getLong("chartTo", 0)
        set(v) = sp.edit().putLong("chartTo", v).apply()
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()
    var latestRelease: UpdateInfo?
        get() = sp.getString("latestRelease", null)?.split("|")?.takeIf { it.size >= 2 }
            ?.let { UpdateInfo(it[0], it[1], it.getOrNull(2)?.ifBlank { null }, it.getOrNull(3)?.toLongOrNull() ?: 0L) }
        set(v) = sp.edit().putString("latestRelease", v?.let { "${it.version}|${it.pageUrl}|${it.apkUrl ?: ""}|${it.size}" }).apply()
    var notifiedUpdate: String
        get() = sp.getString("notifiedUpdate", "") ?: ""
        set(v) = sp.edit().putString("notifiedUpdate", v).apply()
    var dismissedUpdate: String
        get() = sp.getString("dismissedUpdate", "") ?: ""
        set(v) = sp.edit().putString("dismissedUpdate", v).apply()
}

/** „VL 5,0 → 7,5 mm · …“ in der Sprache der App. */
fun TreadCodec.summary(s: String): String = parse(s).entries.joinToString(" · ") { (k, t) ->
    val o = t.old?.fmt(1)
    val n = t.new?.fmt(1)
    lbl(k) + " " + when {
        o != null && n != null -> "$o → $n mm"
        n != null -> "$n mm"
        else -> str(R.string.tread_old_only, o ?: "")
    }
}

/**
 * Statistik je Fahrzeug zwischenspeichern: Ändert sich nur ein Fahrzeug, rechnet die Liste nicht alle neu.
 * Der Fingerabdruck ändert sich, sobald eine Betankung dazukommt, geändert oder gelöscht wird.
 */
object StatsCache {
    private val cache = HashMap<String, Pair<Long, Stats>>()

    private fun fingerprint(refuels: List<Refuel>, battery: Double?): Long {
        var h = refuels.size.toLong() * 31 + (battery?.hashCode() ?: 0)
        for (r in refuels) h = h * 31 + r.id.hashCode() + r.updatedAt + if (r.deleted) 1 else 0
        return h
    }

    fun get(vehicleId: String, refuels: List<Refuel>, battery: Double?): Stats {
        val fp = fingerprint(refuels, battery)
        synchronized(cache) { cache[vehicleId]?.let { if (it.first == fp) return it.second } }
        val s = computeStats(refuels, battery)
        synchronized(cache) { cache[vehicleId] = fp to s }
        return s
    }
}
