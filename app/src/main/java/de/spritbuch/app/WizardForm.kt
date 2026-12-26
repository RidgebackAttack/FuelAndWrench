package de.spritbuch.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.Serializable

/** Vorlage für Erinnerungen im Assistenten; nur eingeschaltete werden übernommen. */
data class WizardTemplate(val title: String, val on: Boolean, val km: String, val months: String) : Serializable

/** Eingaben im Einrichtungsassistenten. Gespeichert wird seitenweise mit „Weiter“, siehe [savePage]. */
@Stable
class WizardForm(private val prefs: Prefs, restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var page by saved(0)
    var never by saved(false)

    /** Fahrzeug, um das es bei Steckbrief und Erinnerungen geht (neu angelegt oder das erste vorhandene). */
    private var vehicleId by saved("")
    /** Neues Fahrzeug, obwohl es schon welche gibt. */
    var addVehicle by saved(false)
    var type by saved("Auto")
    var name by saved("")
    var fuel by saved("Super E10")
    var odometer by saved("")

    val specs by savedMap()
    /** Fahrzeug und Stand, aus dem [specs] stammt. */
    private var specsFrom by saved("")

    var templates by saved(suggestedTemplates())
        private set
    var huDue by saved(0L)
    var firstAid by saved(0L)

    var showTires by saved(prefs.showTires)
    var showPrices by saved(prefs.showPrices && prefs.tankerkoenigKey.isNotBlank())
    var priceKey by saved(prefs.tankerkoenigKey)
    var useObd by saved(false)
    var useSync by saved(prefs.url.isNotBlank())
    var updates by saved(prefs.updateCheck)

    /** Vorhandene Vorlagen sind eingeschaltet, die übrigen Vorschläge aus. */
    private fun suggestedTemplates(): List<WizardTemplate> {
        val existing = prefs.reminderTemplates
        val new = Wizard.suggestions().filter { s -> existing.none { templateIdKey(it.title) == templateIdKey(s.title) } }
        return (existing + new)
            .map { t -> WizardTemplate(t.title, t in existing, t.km.positive(), t.months.positive()) }
            .sortedWith(compareBy({ it.title != OIL_TEMPLATE }, { it.title }))
    }

    private fun Int.positive() = takeIf { it > 0 }?.toString().orEmpty()

    fun changeTemplate(t: WizardTemplate) { templates = templates.map { if (it.title == t.title) t else it } }

    fun vehicle(vehicles: List<Vehicle>) = vehicles.firstOrNull { it.id == vehicleId } ?: vehicles.firstOrNull()
    fun pick(v: Vehicle) { vehicleId = v.id }

    /** Kurzfelder aus dem Steckbrief übernehmen, auch erneut, wenn er inzwischen an anderer Stelle geändert wurde. */
    fun loadSpecs(v: Vehicle) {
        val from = "${v.id} ${v.specsUpdatedAt}"
        if (specsFrom == from) return
        specsFrom = from
        specs.clear()
        Specs.of(v).filter { it.k in Wizard.specKeys(v.vehicleType) }.forEach { specs[it.k] = it.v }
    }

    /** Eingaben der aktuellen Seite speichern. */
    suspend fun savePage(repo: Repository, vehicles: List<Vehicle>) {
        val vehicle = vehicle(vehicles)
        when (page) {
            2 -> if ((vehicles.isEmpty() || addVehicle) && name.isNotBlank()) saveVehicle(repo)
            3 -> if (vehicle != null) saveSpecs(repo, vehicle)
            5 -> saveReminders(repo, vehicles, vehicle)
            6 -> saveExtras()
        }
    }

    private suspend fun saveVehicle(repo: Repository) {
        val v = Vehicle(name = name.trim(), vehicleType = type, defaultFuelType = fuel, initialOdometer = odometer.toIntKm() ?: 0)
        repo.saveVehicle(v)
        repo.ensureDefaultReminders(v.id)
        vehicleId = v.id
        addVehicle = false
        name = ""
        odometer = ""
    }

    /** Nur die Kurzfelder ändern, alles andere (Reihenfolge, Bündel, eigene Felder) bleibt. */
    suspend fun saveSpecs(repo: Repository, v: Vehicle) {
        val keys = Wizard.specKeys(v.vehicleType)
        val old = Specs.of(v)
        val kept = old.map { f -> if (f.k in keys) f.copy(v = specs[f.k].orEmpty().trim()) else f }
        val added = keys.filter { k -> old.none { it.k == k } && !specs[k].isNullOrBlank() }.map { SpecField(it, specs[it].orEmpty().trim()) }
        val new = Specs.encode(kept + added)
        if (new != v.specs) repo.saveVehicle(v.copy(specs = new, specsUpdatedAt = now()))
    }

    private suspend fun saveReminders(repo: Repository, vehicles: List<Vehicle>, vehicle: Vehicle?) {
        prefs.reminderTemplates = templates.filter { it.on }
            .map { ReminderTemplate(it.title, it.km.toIntOrNull() ?: 0, it.months.toIntOrNull() ?: 0) }
            .filter { it.km > 0 || it.months > 0 }
        vehicles.forEach { repo.ensureDefaultReminders(it.id) }
        if (vehicle != null && huDue > 0) repo.setHuDue(vehicle.id, huDue)
        if (vehicle != null && firstAid > 0) repo.saveReminder(
            Reminder(
                vehicleId = vehicle.id, title = str(R.string.wiz_first_aid), intervalKm = 0, intervalMonths = 0,
                warnBeforeKm = 0, expiresAt = firstAid, lastDoneDate = now(), updatedAt = now(),
            ),
        )
        huDue = 0
        firstAid = 0
    }

    private fun saveExtras() {
        prefs.showTires = showTires
        prefs.showPrices = showPrices
        if (showPrices) prefs.tankerkoenigKey = priceKey.trim()
        prefs.updateCheck = updates
    }
}
