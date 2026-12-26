package de.spritbuch.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Eingaben unter „Fahrzeug bearbeiten“. */
@Stable
class VehicleForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    /** Kennung eines neuen Fahrzeugs; Fotos liegen schon vor dem Speichern darunter. */
    val newId by saved(newId())
    var name by saved("")
    var plate by saved("")
    var type by saved("Auto")
    /** Saisonkennzeichen: Monate von–bis; 0 = ganzjährig. */
    var seasonFrom by saved(0)
    var seasonTo by saved(10)
    var drive by saved("Verbrenner")
        private set
    var fuel by saved("Super E10")
    var tank by saved("")
    var battery by saved("")
    var odometer by saved("")
    var distanceUnit by saved("km")
    var volumeUnit by saved("l")
    var consumptionFormat by saved("per100")
    var currency by saved("€")
    var archived by saved(false)
    /** Wann und in welcher Reihenfolge die Bilder wechseln ([PhotoShow]). */
    var photoOrder by saved("random")
    private var encodedImages by saved("")
    private var imageIndex by saved(0)

    /** Alle Bilder mit festen Ausschnitten; das erste ist das Hauptbild. */
    var images: List<VehicleImage>
        get() = VehicleImage.parseList(encodedImages)
        private set(v) { encodedImages = VehicleImage.encodeList(v) }
    /** Das Bild, das gerade bearbeitet wird. */
    var selected: Int
        get() = imageIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0))
        set(v) { imageIndex = v }

    val electric get() = drive == "Elektro"
    val hasBattery get() = electric || drive == "Plug-in-Hybrid"

    fun fill(v: Vehicle) {
        loaded = true
        name = v.name
        plate = v.plate
        type = v.vehicleType
        Registration.parse(v.registration)?.let { (from, to) -> seasonFrom = from; seasonTo = to }
        drive = if (v.driveType == "Verbrenner" && v.defaultFuelType == ELECTRIC) "Elektro" else v.driveType
        fuel = v.defaultFuelType
        tank = v.tankCapacity?.plain() ?: ""
        battery = v.batteryCapacity?.plain() ?: ""
        odometer = if (v.initialOdometer > 0) v.initialOdometer.toString() else ""
        distanceUnit = v.distanceUnit
        volumeUnit = v.volumeUnit
        consumptionFormat = v.consumptionFormat
        currency = v.currency
        archived = v.archived
        photoOrder = v.photoOrder
        images = v.images()
    }

    fun toVehicle(base: Vehicle): Vehicle {
        val main = images.firstOrNull() ?: VehicleImage(0)
        return base.copy(
            name = name.trim(), plate = plate.trim(), vehicleType = type,
            registration = if (seasonFrom == 0) "" else Registration.format(seasonFrom, seasonTo),
            driveType = drive, defaultFuelType = fuel, tankCapacity = tank.toDoubleDe(), batteryCapacity = if (hasBattery) battery.toDoubleDe() else null,
            initialOdometer = odometer.toIntKm() ?: 0, archived = archived,
            distanceUnit = distanceUnit, volumeUnit = volumeUnit, consumptionFormat = consumptionFormat, currency = currency,
            photoVersion = main.version, photoThumbPos = main.thumbPos, photoLargePos = main.largePos,
            extraPhotos = VehicleImage.encodeList(images.drop(1)), photoOrder = photoOrder,
        )
    }

    /** Antrieb wählen; der Kraftstoff muss dazu passen. */
    fun chooseDrive(d: String) {
        drive = d
        if (d == "Elektro") fuel = ELECTRIC
        else if (fuel == ELECTRIC) fuel = "Super E10"
    }

    fun addImage(version: Long) {
        images = images + VehicleImage(version)
        selected = images.lastIndex
    }

    fun changeImage(change: VehicleImage.() -> VehicleImage) {
        images = images.toMutableList().also { it[selected] = it[selected].change() }
    }

    fun makeMainImage() {
        images = listOf(images[selected]) + images.filterIndexed { i, _ -> i != selected }
        selected = 0
    }

    fun removeImage() {
        val at = selected
        images = images.filterIndexed { i, _ -> i != at }
        selected = (at - 1).coerceAtLeast(0)
    }

    /** 70 statt 70,0. */
    private fun Double.plain() = if (this % 1.0 == 0.0) toInt().toString() else fmt(1)
}
