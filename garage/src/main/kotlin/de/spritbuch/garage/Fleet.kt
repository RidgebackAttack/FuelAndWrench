package de.spritbuch.garage

import de.spritbuch.app.OIL_TEMPLATE
import de.spritbuch.app.OIL_TEMPLATE_KM
import de.spritbuch.app.Reminder
import de.spritbuch.app.ServiceRules
import de.spritbuch.app.SpecField
import de.spritbuch.app.Specs
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.TemplateItem
import de.spritbuch.app.UnitChange
import de.spritbuch.app.Vehicle
import de.spritbuch.app.VehicleDoc
import de.spritbuch.app.arranged
import de.spritbuch.app.defaultReminders
import de.spritbuch.app.odometer
import de.spritbuch.app.stampVehicleParts
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Fahrzeug aus dem Formular. [huDue]: neue HU-Fälligkeit; [fuels]: unbekannte Kraftstoffsorten in Betankungen ersetzen. */
@Serializable
data class VehicleForm(val vehicle: Vehicle, val huDue: Long? = null, val fuels: Map<String, String> = emptyMap())

@Serializable
data class SpecsForm(val fields: List<SpecField>)

/** Neue Reihenfolge der Fahrzeuge (Kennungen). */
@Serializable
data class OrderForm(val ids: List<String>)

@Serializable
data class PhotoSaved(val version: Long)

/** Fahrzeuge, Steckbrief und Dokumente auf dem Bestand [data] eines Kontos; liefert jeweils, was zu speichern ist. */
class Fleet(private val data: SyncData) {
    fun vehicle(id: String): Vehicle = requireNotNull(data.vehicles.firstOrNull { it.id == id && !it.deleted }) { "Unbekanntes Fahrzeug." }
    private fun <T> List<T>.of(id: String, vehicleId: (T) -> String, deleted: (T) -> Boolean) = filter { vehicleId(it) == id && !deleted(it) }
    private fun remindersOf(id: String) = data.reminders.filter { it.vehicleId == id }

    /** Neues oder geändertes Fahrzeug; Steckbrief, Dokumente und alles Übrige behalten ihren Stand. */
    fun save(f: VehicleForm, now: Long): SyncData {
        val x = f.vehicle
        require(x.name.isNotBlank()) { "Bitte einen Namen eintragen." }
        require(FileStore.okName(x.id)) { "Ungültige Kennung." }
        val old = data.vehicles.firstOrNull { it.id == x.id }
        require(old?.deleted != true) { "Dieses Fahrzeug wurde gelöscht." }
        var v = (old ?: Vehicle(id = x.id)).copy(
            name = x.name.trim(), plate = x.plate.trim(), vehicleType = x.vehicleType, registration = x.registration, driveType = x.driveType,
            defaultFuelType = x.defaultFuelType, tankCapacity = x.tankCapacity, batteryCapacity = x.batteryCapacity.takeIf { x.charges },
            initialOdometer = x.initialOdometer, distanceUnit = x.distanceUnit, volumeUnit = x.volumeUnit, consumptionFormat = x.consumptionFormat,
            currency = x.currency, archived = x.archived, photoVersion = x.photoVersion, photoThumbPos = x.photoThumbPos,
            photoLargePos = x.photoLargePos, extraPhotos = x.extraPhotos, photoOrder = x.photoOrder,
        )
        var refuels = data.refuels.of(v.id, { it.vehicleId }, { it.deleted })
        val renamed = refuels.map { r -> f.fuels[r.fuelType]?.let { r.copy(fuelType = it) } ?: r }
        var reminders = remindersOf(v.id)
        val out = SyncData()
        val change = old?.let { UnitChange(it, v) }?.takeIf { it.needed }
        val converted = if (change == null) out else {
            v = change.vehicle(v)
            reminders = reminders.map { if (it.deleted) it else change.reminder(it).copy(updatedAt = now) }
            out.copy(
                services = data.services.of(v.id, { it.vehicleId }, { it.deleted }).map { change.service(it).copy(updatedAt = now) },
                trips = data.trips.of(v.id, { it.vehicleId }, { it.deleted }).map { change.trip(it).copy(updatedAt = now) },
            )
        }
        val newRefuels = renamed.map { if (change == null) it else change.refuel(it) }
        f.huDue?.let { due ->
            val r = ServiceRules.huDueOn(ServiceRules.huReminder(v.id, reminders.filter { !it.deleted }), v.id, due, Texts.of("hu_title"), now)
            reminders = reminders.filter { it.id != r.id } + r
        }
        val changedRefuels = newRefuels.zip(refuels).filter { (a, b) -> a != b }.map { it.first.copy(updatedAt = now) }
        refuels = newRefuels
        v = stampVehicleParts(v, old, now).copy(updatedAt = now)
        reminders = merge(reminders, defaults(v, v.odometer(refuels.maxOfOrNull { it.odometer } ?: 0), reminders, now))
        val before = remindersOf(v.id).toSet()
        return converted.copy(vehicles = listOf(v), refuels = changedRefuels, reminders = reminders.filter { it !in before })
    }

    private fun merge(a: List<Reminder>, b: List<Reminder>) = a.filter { x -> b.none { it.id == x.id } } + b

    private fun defaults(v: Vehicle, km: Int, existing: List<Reminder>, now: Long): List<Reminder> {
        val templates = if (data.templatesUpdatedAt == 0L && data.reminderTemplates.isEmpty()) listOf(TemplateItem(OIL_TEMPLATE, OIL_TEMPLATE_KM)) else data.reminderTemplates
        return defaultReminders(v, km, existing, templates, Texts.of("default_oil_change"), now)
    }

    /** Standard-Erinnerungen, falls sie nach neuen Betankungen fällig sind (erster bekannter Kilometerstand). */
    fun defaultsAfter(refuels: List<de.spritbuch.app.Refuel>, now: Long): List<Reminder> = refuels.filter { !it.deleted }.groupBy { it.vehicleId }.flatMap { (id, list) ->
        val v = vehicle(id)
        val km = (data.refuels.of(id, { it.vehicleId }, { it.deleted }) + list).maxOf { it.odometer }
        defaults(v, v.odometer(km), remindersOf(id), now)
    }

    /** Löschen nimmt alles mit, was zum Fahrzeug gehört (Löschvermerke, damit es alle Geräte erfahren). */
    fun delete(id: String, now: Long): SyncData {
        val v = vehicle(id)
        return SyncData(
            vehicles = listOf(v.copy(deleted = true, updatedAt = now)),
            refuels = data.refuels.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
            reminders = data.reminders.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
            services = data.services.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
            tireSets = data.tireSets.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
            expenses = data.expenses.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
            trips = data.trips.of(id, { it.vehicleId }, { it.deleted }).map { it.copy(deleted = true, updatedAt = now) },
        )
    }

    private fun changed(id: String, now: Long, edit: (Vehicle) -> Vehicle): SyncData {
        val v = vehicle(id)
        return SyncData(vehicles = listOf(stampVehicleParts(edit(v), v, now).copy(updatedAt = now)))
    }

    fun arrange(ids: List<String>, now: Long) = SyncData(vehicles = data.vehicles.arranged(ids, now))

    fun specs(id: String, fields: List<SpecField>, now: Long) = changed(id, now) { it.copy(specs = Specs.encode(fields)) }

    fun document(id: String, doc: VehicleDoc, now: Long): SyncData {
        require(doc.files.isNotEmpty()) { Texts.of("document_need_page") }
        require(doc.type in VehicleDoc.types) { "Unbekannte Dokumentart." }
        return changed(id, now) { v -> v.copy(documents = VehicleDoc.encodeList(VehicleDoc.parseList(v.documents).filter { it.id != doc.id } + doc)) }
    }

    fun deleteDocument(id: String, doc: String, now: Long) =
        changed(id, now) { v -> v.copy(documents = VehicleDoc.encodeList(VehicleDoc.parseList(v.documents).filter { it.id != doc })) }
}

/** Änderung auf dem Bestand des angemeldeten Kontos berechnen, speichern und an Nextcloud weitergeben. */
suspend fun ApplicationCall.change(g: Garage, message: String = "Gespeichert.", action: (SyncData, Long) -> SyncData) {
    val u = webUser()
    withContext(Dispatchers.IO) {
        g.records.save(u.id, action(g.records.all(u.id), System.currentTimeMillis()))
        g.nextcloud.changed(u.id)
    }
    respond(Message(true, message))
}

fun Route.fleetApi(g: Garage) = route("/vehicles") {
    fun ApplicationCall.id(name: String = "id") = parameters[name].orEmpty()
    post { val f = call.receive<VehicleForm>(); call.change(g) { d, now -> Fleet(d).save(f, now) } }
    post("/order") { val f = call.receive<OrderForm>(); call.change(g) { d, now -> Fleet(d).arrange(f.ids, now) } }
    delete("/{id}") { call.change(g, "Fahrzeug gelöscht.") { d, now -> Fleet(d).delete(call.id(), now) } }
    post("/{id}/specs") { val f = call.receive<SpecsForm>(); call.change(g) { d, now -> Fleet(d).specs(call.id(), f.fields, now) } }
    post("/{id}/documents") { val doc = call.receive<VehicleDoc>(); call.change(g) { d, now -> Fleet(d).document(call.id(), doc, now) } }
    delete("/{id}/documents/{doc}") { call.change(g) { d, now -> Fleet(d).deleteDocument(call.id(), call.id("doc"), now) } }

    // Foto ablegen, noch ehe das Fahrzeug gespeichert ist; die Kennung (Zeitpunkt) kommt danach ins Fahrzeug
    post("/{id}/photos") {
        val u = call.webUser()
        val version = withContext(Dispatchers.IO) {
            val data = call.upload()
            require(fileType(data) == "jpg") { "Bitte ein Foto wählen." }
            require(FileStore.okName(call.id())) { "Ungültige Kennung." }
            generateSequence(System.currentTimeMillis()) { it + 1 }.first { !g.files.file(u.id, SyncFiles.PHOTOS, SyncFiles.photoName(call.id(), it)).exists() }
                .also { g.files.write(u.id, SyncFiles.PHOTOS, SyncFiles.photoName(call.id(), it), data) }
        }
        call.respond(PhotoSaved(version))
    }
}
