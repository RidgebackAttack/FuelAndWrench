package de.spritbuch.app

import android.content.Context
import androidx.core.content.edit

data class ReminderTemplate(val title: String, val km: Int, val months: Int = 0)
fun templateTitle(t: String): String = if (t == OIL_TEMPLATE) str(R.string.default_oil_change) else t

class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("spritbuch", Context.MODE_PRIVATE)

    /** Erinnerungen in der Übersicht aufgeklappt (alle) oder eingeklappt (nur Fälliges, schmal). */
    var remindersExpanded: Boolean
        get() = sp.getBoolean("remindersExpanded", false)
        set(v) = sp.edit { putBoolean("remindersExpanded", v) }

    var url: String
        get() = sp.getString("url", "") ?: ""
        set(v) = sp.edit { putString("url", v.trim()) }
    var user: String
        get() = sp.getString("user", "") ?: ""
        set(v) = sp.edit { putString("user", v.trim()) }
    /** App-Passwort – verschlüsselt mit dem Android-Schlüsselspeicher; ältere Klartext-Werte werden beim Lesen umgestellt. */
    var password: String
        get() {
            val stored = sp.getString("password", "") ?: ""
            if (stored.isNotEmpty() && !stored.startsWith("ks1:")) password = stored
            return Secrets.open(stored)
        }
        set(v) = sp.edit { putString("password", Secrets.seal(v)) }
    /** Persönlicher Tankerkönig-Schlüssel für aktuelle Spritpreise (verschlüsselt gespeichert). */
    var tankerkoenigKey: String
        get() = Secrets.open(sp.getString("tankerkoenigKey", "") ?: "")
        set(v) = sp.edit { putString("tankerkoenigKey", Secrets.seal(v.trim())) }
    /** Suchradius für Spritpreise in km. */
    var priceRadius: Int
        get() = sp.getInt("priceRadius", 5)
        set(v) = sp.edit { putInt("priceRadius", v) }
    /** Ende-zu-Ende-Verschlüsselung für den Sync. */
    var syncEncrypt: Boolean
        get() = sp.getBoolean("syncEncrypt", false)
        set(v) = sp.edit { putBoolean("syncEncrypt", v) }
    /** Sync-Passwort (nur auf den Geräten, nie auf dem Server). Bleibt auch nach dem Ausschalten, um alte Daten zu lesen. */
    var syncPassphrase: String
        get() = Secrets.open(sp.getString("syncPassphrase", "") ?: "")
        set(v) = sp.edit { putString("syncPassphrase", Secrets.seal(v)) }
    /** Schlüssel-Kennung, für die die Prüfdatei auf dem Server angelegt ist. */
    var syncCheckFor: String
        get() = sp.getString("syncCheckFor", "") ?: ""
        set(v) = sp.edit { putString("syncCheckFor", v) }
    /** Kennung des zuletzt benutzten Sync-Schlüssels (zum Vergleichen zwischen Geräten), leer = unverschlüsselt. */
    var syncKeyId: String
        get() = sp.getString("syncKeyId", "") ?: ""
        set(v) = sp.edit { putString("syncKeyId", v) }
    /** Auf diesem Gerät umgeschaltet, beim nächsten Sync auf dem Server umsetzen. */
    var syncEncryptChanged: Boolean
        get() = sp.getBoolean("syncEncryptChanged", false)
        set(v) = sp.edit { putBoolean("syncEncryptChanged", v) }
    /** Beim nächsten Sync Fotos und Belege neu hochladen (nach Ein-/Ausschalten der Verschlüsselung). */
    var reuploadFiles: Boolean
        get() = sp.getBoolean("reuploadFiles", false)
        set(v) = sp.edit { putBoolean("reuploadFiles", v) }
    /** Basisadresse des Servers (z. B. https://cloud.example.de). */
    var server: String
        get() = sp.getString("server", "") ?: ""
        set(v) = sp.edit { putString("server", v.trim()) }
    /** Gewählter Ordner relativ zum WebDAV-Stamm (unkodiert). */
    var folder: String
        get() = sp.getString("folder", "") ?: ""
        set(v) = sp.edit { putString("folder", v.trim('/')) }
    var lastSync: String
        get() = sp.getString("lastSync", "") ?: ""
        set(v) = sp.edit { putString("lastSync", v) }

    /** Ergebnis des letzten Abgleichs (für die Anzeige an der Titelleiste); null = noch keiner. */
    var lastSyncOk: Boolean?
        get() = if (sp.contains("lastSyncOk")) sp.getBoolean("lastSyncOk", false) else null
        set(v) = sp.edit { if (v == null) remove("lastSyncOk") else putBoolean("lastSyncOk", v) }
    var lastSyncError: String
        get() = sp.getString("lastSyncError", "") ?: ""
        set(v) = sp.edit { putString("lastSyncError", v) }
    var uploadedPhotos: Set<String>
        get() = sp.getStringSet("uploadedPhotos", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit { putStringSet("uploadedPhotos", v) }
    var uploadedAttachments: Set<String>
        get() = sp.getStringSet("uploadedAttachments", emptySet())?.toSet() ?: emptySet()
        set(v) = sp.edit { putStringSet("uploadedAttachments", v) }
    /** Für diese Adresse ist geprüft, ob dort Garage läuft ([isGarage]). */
    var garageCheckedFor: String
        get() = sp.getString("garageCheckedFor", "") ?: ""
        set(v) = sp.edit { putString("garageCheckedFor", v) }
    var isGarage: Boolean
        get() = sp.getBoolean("isGarage", false)
        set(v) = sp.edit { putBoolean("isGarage", v) }

    /** Verbindung zum Server vergessen; Daten auf dem Gerät und auf dem Server bleiben. */
    fun disconnect() {
        sp.edit { listOf("url", "server", "folder", "user", "password", "lastSync", "lastSyncOk", "lastSyncError", "isGarage").forEach { remove(it) } }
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
        set(v) = sp.edit { putStringSet("notified", v) }

    /** Vorlagen für automatisch angelegte Erinnerungen (Intervall in km und/oder Monaten). */
    var reminderTemplates: List<ReminderTemplate>
        get() = (sp.getString("reminderTemplates", null) ?: "$OIL_TEMPLATE|$OIL_TEMPLATE_KM")
            .split("\n").mapNotNull { line ->
                val p = line.split("|")
                val km = p.getOrNull(1)?.toIntOrNull() ?: 0
                val months = p.getOrNull(2)?.toIntOrNull() ?: 0
                if (p[0].isBlank() || (km <= 0 && months <= 0)) null else ReminderTemplate(p[0], km, months)
            }
        set(v) = sp.edit {
            putString("reminderTemplates", encodeTemplates(v))
            putLong("templatesUpdatedAt", now())
        }

    private fun encodeTemplates(v: List<ReminderTemplate>) = v.joinToString("\n") { "${it.title}|${it.km}|${it.months}" }

    val templatesUpdatedAt: Long get() = sp.getLong("templatesUpdatedAt", 0L)

    /** Übernahme vom Sync, ohne den Zeitstempel neu zu setzen. */
    fun setTemplatesFromSync(v: List<ReminderTemplate>, ts: Long) {
        sp.edit {
            putString("reminderTemplates", encodeTemplates(v))
            putLong("templatesUpdatedAt", ts)
        }
    }

    /** Datenschutz: Tankstellensuche über OpenStreetMap (Overpass-API). */
    var useOverpass: Boolean
        get() = sp.getBoolean("useOverpass", true)
        set(v) = sp.edit { putBoolean("useOverpass", v) }
    /** Datenschutz: Adresse über den Android-Geocoder (bei Google-Android: Google-Server). */
    var useGeocoder: Boolean
        get() = sp.getBoolean("useGeocoder", false)
        set(v) = sp.edit { putBoolean("useGeocoder", v) }

    /** Datenschutz: Netzwerk-Ortung (WLAN/Mobilfunk – bei Google-Android über Google). Standard: aus = nur GPS. */
    var useNetworkLocation: Boolean
        get() = sp.getBoolean("useNetworkLocation", false)
        set(v) = sp.edit { putBoolean("useNetworkLocation", v) }

    /** Ohne das Passwort zu entschlüsseln (Schlüsselspeicher ist langsam; wird bei jeder Änderung abgefragt). */
    val configured: Boolean get() = url.isNotBlank() && user.isNotBlank() && !sp.getString("password", "").isNullOrEmpty()

    /**
     * Fahrzeuge, die dieses Gerät anzeigt (z. B. Navi im Auto nur das Auto). null = alle.
     * Synchronisiert werden trotzdem alle Daten, damit auf dem Server nichts verloren geht.
     */
    var visibleVehicles: Set<String>?
        get() = if (sp.getBoolean("allVehicles", true)) null else sp.getStringSet("visibleVehicles", emptySet())?.toSet()
        set(v) = sp.edit { putBoolean("allVehicles", v == null); putStringSet("visibleVehicles", v ?: emptySet()) }

    fun shows(vehicleId: String): Boolean = visibleVehicles?.contains(vehicleId) ?: true

    /** Kontextmenü am App-Icon: "generic" (mit Fahrzeugauswahl) oder "perVehicle". */
    var shortcutMode: String
        get() = sp.getString("shortcutMode", "generic") ?: "generic"
        set(v) = sp.edit { putString("shortcutMode", v) }

    /** Update-Hinweis (nur bei direkt installierter APK): fragt GitHub nach der neuesten Version. */
    var debugLog: Boolean
        get() = sp.getBoolean("debugLog", false)
        set(v) = sp.edit { putBoolean("debugLog", v) }
    var updateCheck: Boolean
        get() = sp.getBoolean("updateCheck", true)
        set(v) = sp.edit { putBoolean("updateCheck", v) }
    /** Einrichtungsassistent schon gesehen (abgeschlossen, übersprungen oder „nicht mehr anzeigen“). */
    var wizardSeen: Boolean
        get() = sp.getBoolean("wizardSeen", false)
        set(v) = sp.edit { putBoolean("wizardSeen", v) }
    /** Fahrtenbuch: jede per OBD erkannte Fahrt eintragen (Einstellung je Gerät). */
    var tripLog: Boolean
        get() = sp.getBoolean("tripLog", false)
        set(v) = sp.edit { putBoolean("tripLog", v) }
    /** Fahrtenbuch: Start- und Zielort per GPS speichern (braucht Standort „Immer zulassen“). */
    var tripPlaces: Boolean
        get() = sp.getBoolean("tripPlaces", false)
        set(v) = sp.edit { putBoolean("tripPlaces", v) }
    /** Fahrtenbuch: Streckenverlauf aufzeichnen (alle ~100 m; Standort „Immer zulassen“). */
    var tripRoute: Boolean
        get() = sp.getBoolean("tripRoute", false)
        set(v) = sp.edit { putBoolean("tripRoute", v) }
    /** Ende der letzten Fahrt, die dieses Gerät eingetragen hat. */
    var lastTripAt: Long
        get() = sp.getLong("lastTripAt", 0L)
        set(v) = sp.edit { putLong("lastTripAt", v) }
    /** Festeinbau: Schweigt der Adapter, beginnt und endet die Fahrt nach dem GPS. */
    var tripGpsStart: Boolean
        get() = sp.getBoolean("tripGpsStart", true)
        set(v) = sp.edit { putBoolean("tripGpsStart", v) }
    /** Hochgeladene Streckendateien. */
    var uploadedRoutes: Set<String>
        get() = sp.getStringSet("uploadedRoutes", emptySet()) ?: emptySet()
        set(v) = sp.edit { putStringSet("uploadedRoutes", v) }
    /** Welche Kurven der Verlauf einer Fahrt zeigt ([TripCurves]). */
    var tripCurves: Set<String>
        get() = sp.getStringSet("tripCurves", null)?.toSet() ?: emptySet()
        set(v) = sp.edit { putStringSet("tripCurves", v) }
    /** Kühlmittel und Öl gemeinsam in einem Feld. */
    var tripTempsJoined: Boolean
        get() = sp.getBoolean("tripTempsJoined", true)
        set(v) = sp.edit { putBoolean("tripTempsJoined", v) }
    /** Was die [LiveTile] zeigt, als Namen von [LiveValue]; leer = nichts gewählt. */
    var liveValues: Set<String>
        get() = sp.getStringSet("liveValues", null)?.toSet() ?: emptySet()
        set(v) = sp.edit { putStringSet("liveValues", v) }
    /** Anordnung der [LiveTile], gespeichert als Nummer ab 1. */
    var liveLayout: LiveLayout
        get() = LiveLayout.entries[(sp.getInt("liveRows", 1) - 1).coerceIn(LiveLayout.entries.indices)]
        set(v) = sp.edit { putInt("liveRows", v.ordinal + 1) }
    /** [LiveTile]: Verhalten beim Motorstart, Größe und Lage (Anteil des freien Platzes, 0–1). */
    var liveStart: LiveTile.Start
        get() = LiveTile.Start.entries.firstOrNull { it.name == sp.getString("liveStart", null) } ?: LiveTile.Start.MANUAL
        set(v) = sp.edit { putString("liveStart", v.name) }
    var liveSize: LiveSize
        get() = LiveSize.entries.firstOrNull { it.name == sp.getString("liveSize", null) } ?: LiveSize.MEDIUM
        set(v) = sp.edit { putString("liveSize", v.name) }
    var liveX: Float
        get() = sp.getFloat("liveX", 1f)
        set(v) = sp.edit { putFloat("liveX", v) }
    var liveY: Float
        get() = sp.getFloat("liveY", 0.5f)
        set(v) = sp.edit { putFloat("liveY", v) }
    /** Streckenaufzeichnung: Mindestabstand zwischen zwei Punkten (m). Standard = bisheriges Verhalten. */
    var tripGpsDist: Int
        get() = sp.getInt("tripGpsDist", GpsPreset.BALANCED.distM)
        set(v) = sp.edit { putInt("tripGpsDist", v.coerceIn(GpsPreset.DIST_MIN, GpsPreset.DIST_MAX)) }
    /** Streckenaufzeichnung: Ortungsintervall (s). */
    var tripGpsSec: Int
        get() = sp.getInt("tripGpsSec", GpsPreset.BALANCED.sec)
        set(v) = sp.edit { putInt("tripGpsSec", v.coerceIn(GpsPreset.SEC_MIN, GpsPreset.SEC_MAX)) }
    /** Am Ladekabel immer mit der Stufe „Genau“ aufzeichnen. */
    var tripGpsChargeExact: Boolean
        get() = sp.getBoolean("tripGpsChargeExact", false)
        set(v) = sp.edit { putBoolean("tripGpsChargeExact", v) }
    // Dawarich (selbst betriebener Standortverlauf): Streckenpunkte dieses Geräts senden
    var dawarichOn: Boolean
        get() = sp.getBoolean("dawarichOn", false)
        set(v) = sp.edit { putBoolean("dawarichOn", v) }
    var dawarichUrl: String
        get() = sp.getString("dawarichUrl", "") ?: ""
        set(v) = sp.edit { putString("dawarichUrl", v.trim()) }
    /** API-Schlüssel – verschlüsselt abgelegt, wird nicht synchronisiert. */
    var dawarichKey: String
        get() = Secrets.open(sp.getString("dawarichKey", "") ?: "")
        set(v) = sp.edit { putString("dawarichKey", Secrets.seal(v.trim())) }
    /** Senden: 0 = sofort (live), sonst alle n Sekunden, -1 = nur am Fahrtende. */
    var dawarichEvery: Int
        get() = sp.getInt("dawarichEvery", 0)
        set(v) = sp.edit { putInt("dawarichEvery", v) }
    var dawarichLastSent: Long
        get() = sp.getLong("dawarichLastSent", 0L)
        set(v) = sp.edit { putLong("dawarichLastSent", v) }
    var dawarichLastError: String
        get() = sp.getString("dawarichLastError", "") ?: ""
        set(v) = sp.edit { putString("dawarichLastError", v) }
    /** Fahrtenbuch: alle Fahrten eines Tages als eine anzeigen. */
    var tripDayView: Boolean
        get() = sp.getBoolean("tripDayView", false)
        set(v) = sp.edit { putBoolean("tripDayView", v) }
    /** Festeinbau (z. B. Headunit im Auto): Fahrzeug, in dem dieses Gerät fest verbaut ist; leer = aus. */
    var fixedVehicle: String
        get() = sp.getString("fixedVehicle", "") ?: ""
        set(v) = sp.edit { putString("fixedVehicle", v) }
    /** Fahrtenbuch: beginnt innerhalb so vieler Minuten eine neue Fahrt, wird sie an die vorige angehängt (0 = nie). */
    var tripMergeMin: Int
        get() = sp.getInt("tripMergeMin", 30)
        set(v) = sp.edit { putInt("tripMergeMin", v.coerceIn(0, 24 * 60)) }
    /** Fahrer, der bei neuen Fahrten von diesem Gerät eingetragen wird. */
    var tripDriver: String
        get() = sp.getString("tripDriver", "") ?: ""
        set(v) = sp.edit { putString("tripDriver", v.trim()) }
    /** Ausgeblendete Reiter der Fahrzeugseite (Übersicht ist immer sichtbar). */
    var hiddenTabs: Set<String>
        get() = sp.getStringSet("hiddenTabs", setOf(Tabs.TRIPS)) ?: setOf(Tabs.TRIPS)
        set(v) = sp.edit { putStringSet("hiddenTabs", v - Tabs.OVERVIEW) }
    fun showsTab(key: String) = key == Tabs.OVERVIEW || key !in hiddenTabs
    fun setTabShown(key: String, on: Boolean) { hiddenTabs = if (on) hiddenTabs - key else hiddenTabs + key }

    /** Radsätze anzeigen (im Assistenten abwählbar). */
    var showTires: Boolean
        get() = sp.getBoolean("showTires", true)
        set(v) = sp.edit { putBoolean("showTires", v) }
    /** Spritpreise anzeigen (im Assistenten abwählbar). */
    var showPrices: Boolean
        get() = sp.getBoolean("showPrices", true)
        set(v) = sp.edit { putBoolean("showPrices", v) }
    /** Zeitraum der Verlaufsdiagramme (siehe ChartRange). */
    var chartRange: String
        get() = sp.getString("chartRange", ChartRange.LAST30) ?: ChartRange.LAST30
        set(v) = sp.edit { putString("chartRange", v) }
    var chartFrom: Long
        get() = sp.getLong("chartFrom", 0)
        set(v) = sp.edit { putLong("chartFrom", v) }
    var chartTo: Long
        get() = sp.getLong("chartTo", 0)
        set(v) = sp.edit { putLong("chartTo", v) }
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit { putLong("lastUpdateCheck", v) }
    var latestRelease: UpdateInfo?
        get() = sp.getString("latestRelease", null)?.split("|")?.takeIf { it.size >= 2 }
            ?.let { UpdateInfo(it[0], it[1], it.getOrNull(2)?.ifBlank { null }, it.getOrNull(3)?.toLongOrNull() ?: 0L) }
        set(v) = sp.edit { putString("latestRelease", v?.let { "${it.version}|${it.pageUrl}|${it.apkUrl ?: ""}|${it.size}" }) }
    var notifiedUpdate: String
        get() = sp.getString("notifiedUpdate", "") ?: ""
        set(v) = sp.edit { putString("notifiedUpdate", v) }
    var dismissedUpdate: String
        get() = sp.getString("dismissedUpdate", "") ?: ""
        set(v) = sp.edit { putString("dismissedUpdate", v) }
}
