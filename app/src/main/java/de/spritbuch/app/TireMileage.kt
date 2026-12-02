package de.spritbuch.app

/**
 * Laufleistung je Radsatz, rückwirkend aus den Radwechseln berechnet: Jeder Radwechsel hat einen Kilometerstand
 * und weiß, welcher Satz montiert und welcher abmontiert wurde. Zwischen zwei Wechseln fährt der montierte Satz.
 */
object TireMileage {
    /** Ein Einsatz eines Radsatzes: von der Montage bis zum Abmontieren (oder bis heute, wenn [current]). */
    data class Stint(val fromTs: Long, val toTs: Long?, val fromKm: Int, val toKm: Int, val current: Boolean) {
        val km: Int get() = toKm - fromKm
    }

    /** Profilmessung eines Satzes bei bekannter Laufleistung (Mittel über alle gemessenen Positionen). */
    data class Measure(val setKm: Int, val mm: Double)

    data class Result(
        val stints: List<Stint>,
        /** true, wenn Kilometer fehlen (Wechsel ohne Kilometerstand, Satz schon vor dem ersten Eintrag montiert). */
        val incomplete: Boolean,
        val measures: List<Measure>,
    ) {
        val totalKm: Int get() = stints.sumOf { it.km }
        val currentKm: Int? get() = stints.lastOrNull { it.current }?.km

        /** Abrieb in mm je 1.000 km aus erster und letzter Messung; null bei zu wenig Daten. */
        val wearPer1000: Double?
            get() {
                if (measures.size < 2) return null
                val a = measures.first()
                val b = measures.last()
                val km = b.setKm - a.setKm
                val mm = a.mm - b.mm
                return if (km >= 1000 && mm > 0) mm / km * 1000 else null
            }
    }

    fun compute(setId: String, history: List<ServiceEntry>, currentOdo: Int): Result {
        val changes = history
            .filter { !it.deleted && (it.tireSetId.isNotBlank() || it.removedTireSetId.isNotBlank()) }
            .sortedBy { it.timestamp }
        val stints = mutableListOf<Stint>()
        val measures = mutableListOf<Measure>()
        var incomplete = false
        var mounted: String? = null
        var mountKm: Int? = null
        var mountTs = 0L
        for (e in changes) {
            val odo = e.odometer.takeIf { it > 0 }
            // Abmontieren: Einsatz des bisher montierten Satzes abschließen
            if (mounted == setId) {
                if (mountKm != null && odo != null && odo >= mountKm) stints += Stint(mountTs, e.timestamp, mountKm, odo, false)
                else incomplete = true
            } else if (e.removedTireSetId == setId) {
                // War schon vor dem ersten Eintrag drauf (oder ein Wechsel fehlt) – davor gefahrene km unbekannt
                incomplete = true
            }
            // Profil beim Einlagern gehört zum abmontierten Satz
            if (e.removedTireSetId == setId) avgTread(e, old = true)?.let { measures += Measure(stints.sumOf { it.km }, it) }
            // Montieren
            mounted = e.tireSetId.ifBlank { null }
            mountKm = odo
            mountTs = e.timestamp
            if (mounted == setId) avgTread(e, old = false)?.let { measures += Measure(stints.sumOf { it.km }, it) }
        }
        if (mounted == setId) {
            val km = mountKm
            if (km != null && currentOdo >= km) stints += Stint(mountTs, null, km, currentOdo, true)
            else incomplete = true
        }
        return Result(stints, incomplete, measures)
    }

    private fun avgTread(e: ServiceEntry, old: Boolean): Double? {
        val vals = TreadCodec.parse(e.treadDepth).values.mapNotNull { if (old) it.old else it.new }
        return vals.takeIf { it.isNotEmpty() }?.average()
    }
}
