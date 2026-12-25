package de.spritbuch.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Dateien neben der Datendatei (Fotos, Belege, Strecken) – Namen und Zugehörigkeit, gemeinsam für App und Garage.

/**
 * Dateinamen aus Sync-Daten oder Sicherungen kommen von außen: Sie dürfen nie aus dem App-Ordner herausführen.
 * Eigene Namen (UUIDs, Zeitstempel) sind immer [ok].
 */
object SafeName {
    fun ok(name: String) = name.isNotEmpty() && name.length <= 200 && !name.startsWith(".") &&
        name.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }

    /** Fahrzeugname als Teil eines Exportdateinamens. */
    fun forFile(name: String) = name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').ifBlank { "fahrzeug" }

    /** Unbedenklicher Name: Pfadanteile und führende Punkte werden entschärft. */
    fun part(name: String): String = if (ok(name)) name else
        "_" + name.map { if (it.isLetterOrDigit() || it == '.' || it == '_' || it == '-') it else '_' }.joinToString("").take(200)
}

/** Ein Fahrzeugdokument mit einer oder mehreren Seiten (Fotos oder PDF), z. B. Fahrzeugschein in Einzelseiten. */
@Serializable
data class VehicleDoc(
    val id: String = newId(),
    val type: String = TYPE_REGISTRATION,
    val title: String = "",
    /** Datum des Dokuments (bei TÜV-Berichten das Prüfdatum – daraus entsteht die Historie). */
    val date: Long? = null,
    val files: List<String> = emptyList(),
) {
    companion object {
        const val TYPE_REGISTRATION = "Fahrzeugschein"
        /** Zulassungsbescheinigung Teil II – sicher aufbewahren, nicht im Fahrzeug. */
        const val TYPE_TITLE = "Fahrzeugbrief"
        const val TYPE_INSURANCE = "Versicherungskarte"
        const val TYPE_INSPECTION = "TÜV-Bericht"
        const val TYPE_OTHER = "Sonstiges"
        val types = listOf(TYPE_REGISTRATION, TYPE_TITLE, TYPE_INSURANCE, TYPE_INSPECTION, TYPE_OTHER)
        /** Neu anlegbar – TÜV-Berichte gehören seit 1.12 zum Service-Eintrag „HU/TÜV“. */
        val selectable = types - TYPE_INSPECTION

        private val json = Json { ignoreUnknownKeys = true }

        fun parseList(s: String): List<VehicleDoc> =
            if (s.isBlank()) emptyList() else runCatching { json.decodeFromString<List<VehicleDoc>>(s) }.getOrDefault(emptyList())

        fun encodeList(l: List<VehicleDoc>): String = if (l.isEmpty()) "" else json.encodeToString(l)
    }
}

object SyncFiles {
    const val PHOTOS = "photos"
    const val ATTACHMENTS = "attachments"
    const val ROUTES = "routes"

    fun photoName(vehicleId: String, version: Long) = "${SafeName.part(vehicleId)}_$version.jpg"
    fun routeName(tripId: String) = SafeName.part(tripId) + ".poly"
    /** Uhrzeiten der Punkte in eigener Datei – ältere App-Versionen lesen die .poly-Datei unverändert. */
    fun routeTimeName(tripId: String) = SafeName.part(tripId) + ".ptime"
    /** Geschwindigkeiten der Punkte, ebenso. */
    fun routeSpeedName(tripId: String) = SafeName.part(tripId) + ".pspeed"
    /** Motorwerte der Fahrt ([EngineLog]). */
    fun routeEngineName(tripId: String) = SafeName.part(tripId) + ".pengine"
    /** Alle Dateien einer Strecke. */
    fun routeNames(tripId: String) = listOf(routeName(tripId), routeTimeName(tripId), routeSpeedName(tripId), routeEngineName(tripId))
    /** Alles außer der Linie darf fehlen: bei älteren Fahrten, die Motorwerte auch bei Fahrten ohne Adapter. */
    fun routeOptional(name: String) = !name.endsWith(".poly")

    /** Belege und Dokumente aller nicht gelöschten Einträge der Fahrzeuge, für die [shown] gilt. */
    fun attachments(d: SyncData, shown: (String) -> Boolean = { true }): Set<String> = (
        d.refuels.filter { !it.deleted && shown(it.vehicleId) }.flatMap { it.attachmentList() } +
            d.services.filter { !it.deleted && shown(it.vehicleId) }.flatMap { it.attachmentList() } +
            d.expenses.filter { !it.deleted && shown(it.vehicleId) }.flatMap { it.attachmentList() } +
            d.vehicles.filter { !it.deleted && shown(it.id) }.flatMap { v -> VehicleDoc.parseList(v.documents).flatMap { it.files } }
        ).toSet()

    /** Welche Dateien der Bestand braucht, je Ordner (gelöschte Einträge zählen nicht). */
    fun referenced(d: SyncData): Map<String, Set<String>> {
        val vehicles = d.vehicles.filter { !it.deleted }
        return mapOf(
            PHOTOS to vehicles.flatMap { v -> v.images().map { photoName(v.id, it.version) } }.toSet(),
            ATTACHMENTS to attachments(d).filter { SafeName.ok(it) }.toSet(),
            ROUTES to d.trips.filter { !it.deleted && it.route }.flatMap { routeNames(it.id) }.toSet(),
        )
    }
}
