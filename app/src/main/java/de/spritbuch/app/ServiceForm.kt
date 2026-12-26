package de.spritbuch.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Eingaben eines Service-Eintrags. */
@Stable
class ServiceForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var timestamp by saved(now())
    var odometer by saved("")
    var title by saved("")
    var category by saved("Wartung")
        private set
    var cost by saved("")
    var workshop by saved("")
    var note by saved("")
    var attachments by saved(listOf<String>())
    var huResult by saved("")
    var oilAmount by saved("")
    var oilChange by saved(false)
    // Reifen ohne angelegte Radsätze
    var tireSeason by saved("")
    var tireBrand by saved("")
    var tireModel by saved("")
    var tireSize by saved("")
    // Radwechsel mit Radsätzen
    var mountedSetId by saved("")
    var removedSetId by saved("")
    /** Profiltiefen je Position: bisherige bzw. eingelagerte und neue bzw. montierte Reifen. */
    val treadOld by savedMap()
    val treadNew by savedMap()

    val tires get() = category == TIRES
    private val withOil get() = category == OIL_TOPUP || oilChange

    fun fill(d: ServiceData) {
        val s = d.base
        loaded = true
        timestamp = s.timestamp
        odometer = if (s.odometer > 0) s.odometer.toString() else ""
        title = s.title
        category = s.category
        cost = if (s.cost > 0) s.cost.fmt(2) else ""
        workshop = s.workshop
        note = s.note
        attachments = s.attachmentList()
        huResult = s.huResult
        oilAmount = s.oilAmount?.fmt(2) ?: ""
        oilChange = s.oilChange || (s.category != OIL_TOPUP && s.countsAsOilChange())
        tireSeason = s.tireSeason
        tireBrand = s.tireBrand
        tireModel = s.tireModel
        tireSize = s.tireSize
        mountedSetId = s.tireSetId
        removedSetId = s.removedTireSetId
        TreadCodec.parse(s.treadDepth).forEach { (k, t) ->
            t.old?.let { treadOld[k] = it.fmt(1) }
            t.new?.let { treadNew[k] = it.fmt(1) }
        }
    }

    /** Kategorie wählen; dazu der passende Titel, solange noch keiner eingetragen ist. */
    fun choose(c: String) {
        category = c
        if (title.isBlank()) when (c) {
            HU_CATEGORY -> title = str(R.string.hu_title)
            OIL_TOPUP -> title = str(R.string.oil_topup_title)
        }
        if (c == HU_CATEGORY && huResult.isBlank()) huResult = HU_OK
    }

    /** Eintrag mit den Eingaben; [mounted] = montierter Radsatz. */
    fun toService(d: ServiceData, mounted: TireSet?): ServiceEntry {
        val entry = d.base.copy(
            timestamp = timestamp, odometer = odometer.toIntKm() ?: 0, title = title.trim(), category = category,
            cost = cost.toDoubleDe() ?: 0.0, workshop = workshop.trim(), note = note.trim(), attachments = attachments.joinToString("|"),
            huResult = if (category == HU_CATEGORY) huResult else "",
            oilAmount = if (withOil) oilAmount.toDoubleDe()?.takeIf { it > 0 } else null,
            oilChange = category != OIL_TOPUP && oilChange,
            tireSetId = if (tires) mountedSetId else "", removedTireSetId = if (tires) removedSetId else "",
            tireSeason = if (tires) tireSeason else "", tireBrand = if (tires) tireBrand.trim() else "",
            tireModel = if (tires) tireModel.trim() else "", tireSize = if (tires) tireSize.trim() else "",
            treadDepth = if (!tires) d.base.treadDepth
            else TreadCodec.encode(d.positions.associate { (k, _) -> k to Tread(treadOld[k]?.toDoubleDe(), treadNew[k]?.toDoubleDe()) }),
        )
        return if (tires && mounted != null) entry.wearing(mounted, mounted.sizes()) else entry
    }

    companion object { const val TIRES = "Reifen" }
}

/** Was das Formular aus der Datenbank braucht: der Eintrag selbst, bei einem neuen vorbelegt. */
class ServiceData(val base: ServiceEntry, val vehicle: Vehicle?) {
    val positions get() = Options.tirePositions(vehicle?.vehicleType)

    companion object {
        /** Kennungen neuer Einträge: gewöhnlich, Radwechsel und Hauptuntersuchung. */
        const val NEW = "new"
        const val NEW_WHEEL = "new-wheel"
        const val NEW_HU = "new-hu"

        /** Liefert null, wenn es den Eintrag nicht mehr gibt. */
        suspend fun load(repo: Repository, vehicleId: String, id: String): ServiceData? {
            val base = if (!id.startsWith(NEW)) repo.getService(id) ?: return null else {
                val s = fresh(repo, vehicleId)
                when (id) {
                    NEW_WHEEL -> s.copy(category = ServiceForm.TIRES, title = str(R.string.wheel_change))
                    NEW_HU -> s.copy(category = HU_CATEGORY, title = str(R.string.hu_title), huResult = HU_OK)
                    else -> s
                }
            }
            return ServiceData(base, repo.getVehicle(vehicleId))
        }

        /** Neuer Eintrag mit dem aktuellen Kilometerstand und den Reifen, die ein Radwechsel beträfe. */
        private suspend fun fresh(repo: Repository, vehicleId: String): ServiceEntry {
            val s = ServiceEntry(vehicleId = vehicleId, odometer = repo.currentOdometer(vehicleId))
            val sets = repo.db.tireSets().forVehicle(vehicleId)
            if (sets.isEmpty()) {
                val last = repo.db.services().lastTireChange(vehicleId) ?: return s
                return s.copy(tireSeason = last.tireSeason, tireBrand = last.tireBrand, tireModel = last.tireModel, tireSize = last.tireSize)
            }
            // Radwechsel: Der bisher montierte Satz kommt runter, der andere drauf – bevorzugt der zur Saison passende („von O bis O“)
            val current = repo.mountedTireSetId(vehicleId)
            val season = TireSeason.period().first
            val others = sets.filter { it.id != current }
            return s.copy(removedTireSetId = current ?: "", tireSetId = (others.firstOrNull { it.season == season } ?: others.firstOrNull())?.id ?: "")
        }
    }
}
