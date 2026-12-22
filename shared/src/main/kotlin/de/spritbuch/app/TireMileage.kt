package de.spritbuch.app

/**
 * Laufleistung je Radsatz, rückwirkend aus den Radwechseln berechnet: Jeder Radwechsel hat einen Kilometerstand
 * und weiß, welcher Satz montiert und welcher abmontiert wurde. Zwischen zwei Wechseln fährt der montierte Satz.
 * Werden die Reifen einer Achse erneuert, zählen Laufleistung und Abrieb dort ab diesem Tag neu.
 */
object TireMileage {
    /** Ein Einsatz eines Radsatzes: von der Montage bis zum Abmontieren (oder bis heute, wenn [current]). */
    data class Stint(val fromTs: Long, val toTs: Long?, val fromKm: Int, val toKm: Int, val current: Boolean) {
        val km: Int get() = toKm - fromKm
    }

    /** Profilmessung bei bekannter Laufleistung des Satzes, je Position (VL, VR, HL, HR bzw. V, H). */
    data class Measure(val setKm: Int, val ts: Long, val mm: Map<String, Double>)

    /** Eine Achse: Kilometer seit der letzten Erneuerung (bzw. insgesamt) und Abrieb. */
    data class Axle(val km: Int, val incomplete: Boolean, val renewedTs: Long?, val wearPer1000: Double?)

    data class Result(
        val stints: List<Stint>,
        /** true, wenn Kilometer fehlen (Wechsel ohne Kilometerstand, Satz schon vor dem ersten Eintrag montiert). */
        val incomplete: Boolean,
        val measures: List<Measure>,
        val front: Axle,
        val rear: Axle,
    ) {
        val totalKm: Int get() = stints.sumOf { it.km }
        val currentKm: Int? get() = stints.lastOrNull { it.current }?.km

        /** Wurde an diesem Satz schon eine Achse erneuert? Dann wird je Achse angezeigt. */
        val renewed: Boolean get() = front.renewedTs != null || rear.renewedTs != null

        /** Abrieb in mm je 1.000 km über alle Positionen (nur sinnvoll ohne Erneuerung). */
        val wearPer1000: Double? get() = wear(measures, null)

        /**
         * Restlaufzeit bis [limitMm]: vom schlechtesten Rad der letzten Messung mit dem Abrieb hochgerechnet, abzüglich
         * der seitdem gefahrenen Kilometer. [axle] null = alle Räder. null, wenn Messung oder Abrieb fehlen; ≤ 0 = erreicht.
         */
        fun remainingKm(axle: String?, limitMm: Double): Int? {
            val a = when (axle) { AXLE_FRONT -> front; AXLE_REAR -> rear; else -> null }
            val w = (if (axle == null) wearPer1000 else a?.wearPer1000) ?: return null
            val since = measures.filter { a?.renewedTs == null || it.ts >= a.renewedTs }
            val last = since.lastOrNull { m -> m.mm.keys.any { axle == null || axleOf(it) == axle } } ?: return null
            val mm = last.mm.filterKeys { axle == null || axleOf(it) == axle }.values.min()
            val driven = (totalKm - last.setKm).coerceAtLeast(0)
            return ((mm - limitMm) / w * 1000 - driven).toInt()
        }
    }

    /** Empfohlene Mindestprofiltiefe: Winter/Ganzjahr 4 mm, Sommer 3 mm, Motorrad 2 mm. */
    fun limitMm(season: String, moto: Boolean): Double = when {
        moto -> 2.0
        season == "Sommerreifen" -> 3.0
        else -> 4.0
    }

    fun axleOf(position: String): String = if (position.startsWith("V")) AXLE_FRONT else AXLE_REAR

    fun compute(setId: String, history: List<ServiceEntry>, currentOdo: Int): Result {
        val events = history
            .filter { !it.deleted && (it.tireSetId.isNotBlank() || it.removedTireSetId.isNotBlank() || it.renewedSetId == setId) }
            .sortedBy { it.timestamp }
        val stints = mutableListOf<Stint>()
        val measures = mutableListOf<Measure>()
        val gapsAt = mutableListOf<Long>() // Zeitpunkte, an denen Kilometer verloren gingen
        val renewedKm = mutableMapOf<String, Int>()
        val renewedTs = mutableMapOf<String, Long>()
        var mounted: String? = null
        var mountKm: Int? = null
        var mountTs = 0L
        fun doneKm() = stints.sumOf { it.km }

        for (e in events) {
            val odo = e.odometer.takeIf { it > 0 }
            val isChange = e.tireSetId.isNotBlank() || e.removedTireSetId.isNotBlank()
            if (isChange) {
                // Abmontieren: Einsatz des bisher montierten Satzes abschließen
                if (mounted == setId) {
                    if (mountKm != null && odo != null && odo >= mountKm) stints += Stint(mountTs, e.timestamp, mountKm, odo, false)
                    else gapsAt += e.timestamp
                } else if (e.removedTireSetId == setId) {
                    // War schon vor dem ersten Eintrag drauf (oder ein Wechsel fehlt) – davor gefahrene km unbekannt
                    gapsAt += e.timestamp
                }
                // Profil beim Einlagern gehört zum abmontierten Satz
                if (e.removedTireSetId == setId) tread(e, old = true)?.let { measures += Measure(doneKm(), e.timestamp, it) }
                mounted = e.tireSetId.ifBlank { null }
                mountKm = odo
                mountTs = e.timestamp
                if (mounted == setId) tread(e, old = false)?.let { measures += Measure(doneKm(), e.timestamp, it) }
            }
            if (e.renewedSetId == setId) {
                val list = e.renewedAxleList() // leer = nur Profil gemessen
                // Stand des Satzes zum Zeitpunkt des Eintrags
                val km = if (mounted == setId) {
                    val mk = mountKm
                    if (mk != null && odo != null && odo >= mk) doneKm() + (odo - mk)
                    else { if (list.isEmpty()) continue; gapsAt += e.timestamp; doneKm() }
                } else doneKm()
                // Erst umsetzen/tauschen (Reifen samt Laufleistung und Profilverlauf), dann erneuern
                for (mv in list) moveAxles(mv, renewedKm, renewedTs, measures)
                list.filter { it == AXLE_FRONT || it == AXLE_REAR }.forEach { renewedKm[it] = km; renewedTs[it] = e.timestamp }
                // Neues Profil der erneuerten Achse(n) als Startwert (bei einem Radwechsel schon oben erfasst)
                if (!isChange) tread(e, old = false)?.let { measures += Measure(km, e.timestamp, it) }
            }
        }
        if (mounted == setId) {
            val km = mountKm
            if (km != null && currentOdo >= km) stints += Stint(mountTs, null, km, currentOdo, true)
            else gapsAt += Long.MAX_VALUE
        }
        val total = stints.sumOf { it.km }
        fun axle(a: String): Axle {
            val ts = renewedTs[a]
            val since = measures.filter { ts == null || it.ts >= ts }
            return Axle(
                km = total - (renewedKm[a] ?: 0),
                incomplete = gapsAt.any { ts == null || it > ts },
                renewedTs = ts,
                wearPer1000 = wear(since, a),
            )
        }
        return Result(stints, gapsAt.isNotEmpty(), measures, axle(AXLE_FRONT), axle(AXLE_REAR))
    }

    /** Positionsname auf der anderen Achse (gleiche Seite): HL ↔ VL, HR ↔ VR, H ↔ V. */
    fun otherAxlePos(p: String): String = when {
        p.startsWith("V") -> "H" + p.drop(1)
        p.startsWith("H") -> "V" + p.drop(1)
        else -> p
    }

    /**
     * Reifen wandern zwischen den Achsen: Der Stand (seit wann gezählt wird) und die bisherigen Profilmessungen
     * gehen mit. Beim Umsetzen fallen die Reifen der Zielachse weg, beim Tauschen wechseln beide.
     */
    private fun moveAxles(mv: String, km: MutableMap<String, Int>, ts: MutableMap<String, Long>, measures: MutableList<Measure>) {
        fun <T> move(m: MutableMap<String, T>, from: String, to: String) { val v = m[from]; if (v == null) m.remove(to) else m[to] = v }
        fun <T> swap(m: MutableMap<String, T>) {
            val f = m.remove(AXLE_FRONT)
            val r = m.remove(AXLE_REAR)
            if (r != null) m[AXLE_FRONT] = r
            if (f != null) m[AXLE_REAR] = f
        }
        val (from, to) = when (mv) {
            MOVE_REAR_TO_FRONT -> AXLE_REAR to AXLE_FRONT
            MOVE_FRONT_TO_REAR -> AXLE_FRONT to AXLE_REAR
            AXLE_SWAP -> { swap(km); swap(ts); measures.replaceAll { m -> m.copy(mm = m.mm.mapKeys { (k, _) -> otherAxlePos(k) }) }; return }
            else -> return
        }
        move(km, from, to); move(ts, from, to)
        measures.replaceAll { m ->
            val keep = m.mm.filterKeys { axleOf(it) != to }
            val moved = m.mm.filterKeys { axleOf(it) == from }.mapKeys { (k, _) -> otherAxlePos(k) }
            m.copy(mm = keep + moved)
        }
        measures.removeAll { it.mm.isEmpty() }
    }

    /** Abrieb aus erster und letzter Messung (gemittelt über die Positionen der Achse bzw. alle). */
    private fun wear(measures: List<Measure>, axle: String?): Double? {
        val vals = measures.mapNotNull { m ->
            val v = m.mm.filterKeys { axle == null || axleOf(it) == axle }.values
            if (v.isEmpty()) null else m.setKm to v.average()
        }
        if (vals.size < 2) return null
        val (km0, mm0) = vals.first()
        val (km1, mm1) = vals.last()
        val km = km1 - km0
        val mm = mm0 - mm1
        return if (km >= 1000 && mm > 0) mm / km * 1000 else null
    }

    private fun tread(e: ServiceEntry, old: Boolean): Map<String, Double>? =
        TreadCodec.parse(e.treadDepth).mapNotNull { (k, v) -> (if (old) v.old else v.new)?.let { k to it } }.toMap()
            .takeIf { it.isNotEmpty() }
}
