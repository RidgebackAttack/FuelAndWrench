package de.spritbuch.app

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID
import kotlinx.serialization.Serializable

// Datenmodell von Fuel & Wrench – gemeinsam genutzt von der App und vom Garage-Server.
// Die Room-Anmerkungen beschreiben die Tabellen der App; der Server liest sie nicht.

fun newId(): String = UUID.randomUUID().toString()

/** Einmal übersetzt statt bei jedem Aufruf (wird in Listen für jeden Eintrag geprüft). */
private val OIL_CHANGE_TITLE = Regex("""öl\s*-?\s*wechsel|oil\s*change|olieskift""", RegexOption.IGNORE_CASE)

/** Uhr für alle Zeitstempel. Die App setzt hier ihre geprüfte Uhr ein, Tests eine eigene. */
object Clock {
    @Volatile var source: () -> Long = System::currentTimeMillis
}

fun now(): Long = Clock.source()

/** Schlüssel der Energieart „Strom“ (Laden statt Tanken). */
const val ELECTRIC = "Strom"

/** Service-Kategorie „Öl nachgefüllt“ (Menge in [ServiceEntry.oilAmount]). */
const val OIL_TOPUP = "Öl"
/** Service-Kategorie Hauptuntersuchung (Anzeige „HU/TÜV“). */
const val HU_CATEGORY = "HU/AU"
const val HU_OK = "bestanden"
const val HU_MINOR = "geringe Mängel"
const val HU_MAJOR = "erhebliche Mängel"

/** Achsen für „Reifen erneuert“ (beim Motorrad: Vorder- bzw. Hinterrad). */
const val AXLE_FRONT = "front"
const val AXLE_REAR = "rear"
/** Bisherige Hinterreifen nach vorne umgesetzt (bzw. umgekehrt) – Laufleistung, Alter, Profil ziehen mit. */
const val MOVE_REAR_TO_FRONT = "rear>front"
const val MOVE_FRONT_TO_REAR = "front>rear"
/** Vorne und hinten getauscht (ohne neue Reifen). */
const val AXLE_SWAP = "swap"

@Serializable
@Entity(tableName = "vehicles")
data class Vehicle(
    @PrimaryKey val id: String = newId(),
    val name: String = "",
    val plate: String = "",
    val defaultFuelType: String = "Super E10",
    val tankCapacity: Double? = null,
    val initialOdometer: Int = 0,
    val manualOdometer: Int = 0,
    val photoVersion: Long = 0,
    val archived: Boolean = false,
    @ColumnInfo(defaultValue = "km") val distanceUnit: String = "km",
    @ColumnInfo(defaultValue = "l") val volumeUnit: String = "l",
    @ColumnInfo(defaultValue = "per100") val consumptionFormat: String = "per100",
    @ColumnInfo(defaultValue = "€") val currency: String = "€",
    /** Bildausschnitt "x,y,zoom" für Miniatur bzw. große Ansicht. */
    @ColumnInfo(defaultValue = "0,0,1") val photoThumbPos: String = "0,0,1",
    @ColumnInfo(defaultValue = "0,0,1") val photoLargePos: String = "0,0,1",
    /** "Auto" (4 Räder) oder "Motorrad" (2 Räder) – u. a. für die Profiltiefe. */
    @ColumnInfo(defaultValue = "Auto") val vehicleType: String = "Auto",
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Antrieb: "Verbrenner", "Hybrid" (ohne Stecker), "Plug-in-Hybrid" oder "Elektro". */
    @ColumnInfo(defaultValue = "Verbrenner") val driveType: String = "Verbrenner",
    /** Nutzbare Akkukapazität in kWh (Elektro/Plug-in-Hybrid), für den Verbrauch ab Akku. */
    val batteryCapacity: Double? = null,
    /** Weitere Bilder: „Version|Ausschnitt klein|Ausschnitt groß“, getrennt durch „;“ (das erste Bild steht in photoVersion). */
    val extraPhotos: String = "",
    /** Reihenfolge der Bilder beim Öffnen: „random“ (zufällig) oder „sequence“ (nacheinander). */
    val photoOrder: String = "random",
    /** Fahrzeugdokumente (Fahrzeugschein, Versicherungskarte, TÜV-Berichte …) als JSON, siehe [VehicleDoc]. */
    val documents: String = "",
    /** Reifenwechsel-Hinweis dieser Saison als erledigt markiert (z. B. „W2026“); wird synchronisiert. */
    val tireSeasonDone: String = "",
    /** Steckbrief (Ölsorte, Reifendruck, Teilenummern …) als JSON, siehe [SpecField]. */
    val specs: String = "",
    /** Eigene Zeitstempel für Steckbrief und Dokumente: beim Sync werden sie getrennt vom übrigen Fahrzeug
     *  zusammengeführt, damit eine Änderung am Fahrzeug auf Gerät A den Steckbrief von Gerät B nicht verdrängt. */
    val specsUpdatedAt: Long = 0,
    val docsUpdatedAt: Long = 0,
    /** Ebenso getrennt zusammengeführt: Fotos, Kilometerstand von Hand, „Reifenwechsel erledigt“. */
    val photosUpdatedAt: Long = 0,
    val odoUpdatedAt: Long = 0,
    val tireDoneUpdatedAt: Long = 0,
    /** Zulassung: leer = ganzjährig, sonst Saison „MM-MM“ (z. B. „03-10“ = März bis Oktober). */
    val registration: String = "",
    /** Frei gewählter Platz in der Fahrzeugliste ab 1, 0 = nicht eingeordnet (siehe [inOrder]); getrennt zusammengeführt. */
    val position: Int = 0,
    val positionUpdatedAt: Long = 0,
) {
    /** Alle Bilder mit ihren festgelegten Ausschnitten (erstes = Hauptbild). */
    fun images(): List<VehicleImage> =
        (if (photoVersion > 0) listOf(VehicleImage(photoVersion, photoThumbPos, photoLargePos)) else emptyList()) +
            VehicleImage.parseList(extraPhotos)

    val isElectric: Boolean get() = driveType == "Elektro" || (driveType == "Verbrenner" && defaultFuelType == "Strom")
    val isPlugInHybrid: Boolean get() = driveType == "Plug-in-Hybrid"
    /** Fahrzeug wird (auch) geladen. */
    val charges: Boolean get() = isElectric || isPlugInHybrid
}

@Serializable
@Entity(tableName = "refuels", indices = [Index("vehicleId")])
data class Refuel(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val timestamp: Long = now(),
    val odometer: Int = 0,
    val amount: Double = 0.0,
    val totalPrice: Double = 0.0,
    val fullTank: Boolean = true,
    val missedPrevious: Boolean = false,
    val fuelType: String = "",
    val stationBrand: String = "",
    val stationAddress: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val extras: String = "",
    val drivingStyle: String = "",
    val routeType: String = "",
    val tireType: String = "",
    val note: String = "",
    /** Vom Bordcomputer angezeigter Verbrauch, normiert wie computeStats: Menge je 100 Strecke (Fahrzeugeinheiten). */
    val obcConsumption: Double? = null,
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Nur beim Laden: "Zuhause", "AC" (öffentlich) oder "DC" (Schnelllader). */
    @ColumnInfo(defaultValue = "") val chargeLocation: String = "",
    /** Akkustand in Prozent vor bzw. nach dem Laden (optional). */
    val socStart: Int? = null,
    val socEnd: Int? = null,
    /** Datenprüfung: als „passt so“ markierte Auffälligkeiten (Namen von [DataCheck.Kind], kommagetrennt); wird synchronisiert. */
    val checkOk: String = "",
    /** Bezahlt in Fremdwährung (ISO-Code, z. B. „DKK“); leer = Fahrzeugwährung. [totalPrice] ist immer umgerechnet. */
    val payCurrency: String = "",
    /** Betrag in der Fremdwährung, wie auf dem Bon. */
    val payTotal: Double? = null,
    /** Kurs: Fremdwährung je 1 Fahrzeugwährung (z. B. 7,46 DKK je 1 €). */
    val fxRate: Double? = null,
    /** Belege (Dateinamen, mit | getrennt), z. B. der digitale Kassenbon. */
    val attachments: String = "",
) {
    val isCharge: Boolean get() = fuelType == ELECTRIC
    fun attachmentList(): List<String> = attachments.split("|").filter { it.isNotBlank() }

    val pricePerUnit: Double get() = if (amount > 0) totalPrice / amount else 0.0
    fun extrasList(): List<String> = extras.split("|").filter { it.isNotBlank() }
}

@Serializable
@Entity(tableName = "reminders", indices = [Index("vehicleId")])
data class Reminder(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val title: String = "",
    val intervalKm: Int = 15000,
    val lastDoneKm: Int = 0,
    val warnBeforeKm: Int = 500,
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Zeitintervall in Monaten (0 = nur nach Kilometern). Fällig ist, was zuerst eintritt. */
    @ColumnInfo(defaultValue = "0") val intervalMonths: Int = 0,
    /** Datum der letzten Erledigung (0 = unbekannt). */
    @ColumnInfo(defaultValue = "0") val lastDoneDate: Long = 0,
    /** Festes Ablaufdatum (Verbandskasten, Versicherung, Garantie …) statt Intervall; 0 = keins. */
    @ColumnInfo(defaultValue = "0") val expiresAt: Long = 0,
) {
    val dueKm: Int get() = lastDoneKm + intervalKm
    val byKm: Boolean get() = intervalKm > 0
    val byDate: Boolean get() = intervalMonths > 0 && lastDoneDate > 0
    val byExpiry: Boolean get() = expiresAt > 0

    /** Fälligkeitsdatum (Mitternacht des Tages) oder null. */
    val dueDate: Long?
        get() = if (byExpiry) expiresAt else if (!byDate) null else java.util.Calendar.getInstance().apply {
            timeInMillis = lastDoneDate
            add(java.util.Calendar.MONTH, intervalMonths)
        }.timeInMillis

    /** Zustand bezogen auf Kilometerstand und Datum. */
    fun state(odometer: Int, at: Long = now()): ReminderState {
        val remKm = if (byKm) dueKm - odometer else null
        val due = dueDate
        val remDays = due?.let { Math.floorDiv(it - at, 86_400_000L).toInt() }
        val overdue = (remKm != null && remKm <= 0) || (remDays != null && remDays < 0)
        val warn = !overdue && ((remKm != null && remKm <= warnBeforeKm) || (remDays != null && remDays <= WARN_DAYS))
        return ReminderState(remKm, remDays, overdue, warn)
    }

    /** HU/TÜV-Erinnerung (feste Kennung oder von Hand angelegt mit passendem Titel). */
    val isHu: Boolean
        get() = id == "$vehicleId-hu" || (intervalMonths > 0 && HU_TITLE.containsMatchIn(title.lowercase()))

    companion object {
        const val WARN_DAYS = 30
        private val HU_TITLE = Regex("""\b(hu|tüv|tuv)\b""")
    }
}

data class ReminderState(val remainingKm: Int?, val remainingDays: Int?, val overdue: Boolean, val warn: Boolean) {
    /** Sortierwert: je kleiner, desto dringender (km und Tage grob vergleichbar gemacht). */
    val urgency: Double get() = minOf(remainingKm?.toDouble() ?: Double.MAX_VALUE, remainingDays?.let { it * 50.0 } ?: Double.MAX_VALUE)
    /** Restkilometer, wenn die km-Grenze zuerst erreicht wird (sonst null: Datum zuerst oder keine km-Grenze). */
    val kmFirst: Int?
        get() = remainingKm?.takeIf { remainingDays == null || it * 1.0 <= remainingDays * 50.0 }
}

@Serializable
@Entity(tableName = "services", indices = [Index("vehicleId")])
data class ServiceEntry(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val timestamp: Long = now(),
    val odometer: Int = 0,
    val title: String = "",
    val category: String = "Wartung",
    val cost: Double = 0.0,
    val workshop: String = "",
    val note: String = "",
    /** Profiltiefe in mm je Position, Format "VL:alt:neu;VR:alt:neu;…" (leere Werte erlaubt). */
    @ColumnInfo(defaultValue = "") val treadDepth: String = "",
    // Reifen (nur bei Kategorie „Reifen“)
    @ColumnInfo(defaultValue = "") val tireSeason: String = "",
    @ColumnInfo(defaultValue = "") val tireBrand: String = "",
    @ColumnInfo(defaultValue = "") val tireModel: String = "",
    @ColumnInfo(defaultValue = "") val tireSize: String = "",
    /** Radwechsel: montierter bzw. abmontierter (eingelagerter) Radsatz. */
    @ColumnInfo(defaultValue = "") val tireSetId: String = "",
    @ColumnInfo(defaultValue = "") val removedTireSetId: String = "",
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Belege: Dateinamen im Ordner „attachments“, mit „|“ getrennt. */
    @ColumnInfo(defaultValue = "") val attachments: String = "",
    /** HU/TÜV: Ergebnis ([HU_OK], [HU_MINOR], [HU_MAJOR]) oder leer. */
    val huResult: String = "",
    /** Öl: nachgefüllte bzw. beim Ölwechsel eingefüllte Menge (Volumeneinheit des Fahrzeugs). */
    val oilAmount: Double? = null,
    /** Dieser Eintrag ist ein Ölwechsel (Grundlage für den Ölverbrauch). */
    val oilChange: Boolean = false,
    /** Reifen einer Achse erneuert: betroffener Radsatz (montiert oder eingelagert) … */
    val renewedSetId: String = "",
    /** … und Achsen, durch Komma getrennt ([AXLE_FRONT], [AXLE_REAR]). Laufleistung und Abrieb zählen dort neu. */
    val renewedAxles: String = "",
) {
    fun renewedAxleList(): List<String> = renewedAxles.split(",").filter { it.isNotBlank() }

    fun attachmentList(): List<String> = attachments.split("|").filter { it.isNotBlank() }

    /** Ölwechsel – ausdrücklich markiert oder (ältere Einträge) am Titel erkannt. */
    fun countsAsOilChange(): Boolean = oilChange || OIL_CHANGE_TITLE.containsMatchIn(title.lowercase())

}

/** Ein Radsatz (z. B. Sommer- oder Winterräder), der im Wechsel montiert und eingelagert wird. */
@Serializable
@Entity(tableName = "tire_sets", indices = [Index("vehicleId")])
data class TireSet(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val season: String = "",
    /** Angaben je Achse – Hersteller, Reifenname und Größe können vorne und hinten verschieden sein. */
    val brandFront: String = "",
    val modelFront: String = "",
    val sizeFront: String = "",
    val brandRear: String = "",
    val modelRear: String = "",
    val sizeRear: String = "",
    val note: String = "",
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Herstellungsdatum aus der DOT-Nummer („WWJJ“, z. B. 2321 = Woche 23/2021), je Achse bzw. Rad. */
    val dotFront: String = "",
    val dotRear: String = "",
) {
    private fun tire(b: String, m: String) = listOf(b, m).filter { it.isNotBlank() }.joinToString(" ")
    val frontTire: String get() = tire(brandFront, modelFront)
    val rearTire: String get() = tire(brandRear, modelRear)
    val sameAxles: Boolean get() = frontTire == rearTire && sizeFront == sizeRear
}

/** Sonstige Kosten (Versicherung, Steuer, Parken …). */
@Serializable
@Entity(tableName = "expenses", indices = [Index("vehicleId")])
data class Expense(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val timestamp: Long = now(),
    val category: String = "Sonstiges",
    val title: String = "",
    val amount: Double = 0.0,
    val note: String = "",
    val attachments: String = "",
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
) {
    fun attachmentList(): List<String> = attachments.split("|").filter { it.isNotBlank() }
}

/** Fahrt im Fahrtenbuch – automatisch aus der OBD-Fahrterkennung; Kilometer in der Einheit des Fahrzeugs. */
@Serializable
@Entity(tableName = "trips", indices = [Index("vehicleId")])
data class Trip(
    @PrimaryKey val id: String = newId(),
    val vehicleId: String = "",
    val startTime: Long = 0,
    val endTime: Long = 0,
    val startKm: Int = 0,
    val endKm: Int = 0,
    val startPlace: String = "",
    val endPlace: String = "",
    val driver: String = "",
    val updatedAt: Long = now(),
    val deleted: Boolean = false,
    /** Streckenverlauf liegt als eigene Datei vor ([Route]). */
    @ColumnInfo(defaultValue = "0") val route: Boolean = false,
    /** Pausen innerhalb der Fahrt (zusammengeführte Fahrten), ms. */
    @ColumnInfo(defaultValue = "0") val pauseMs: Long = 0,
    /** Kilometer teilweise aus der GPS-Strecke geschätzt, weil der Adapter keinen Stand lieferte ([TripKm]). */
    @ColumnInfo(defaultValue = "0") val estimated: Boolean = false,
) {
    val distance: Int get() = (endKm - startKm).coerceAtLeast(0)
    val minutes: Long get() = ((endTime - startTime) / 60_000L).coerceAtLeast(0)
    val pauseMinutes: Long get() = (pauseMs / 60_000L).coerceAtLeast(0)
    /** Reine Fahrzeit ohne Pausen. */
    val driveMinutes: Long get() = (minutes - pauseMinutes).coerceAtLeast(0)
}

/**
 * Aktueller Kilometerstand – überall dieselbe Rechnung: höchster bekannter Wert aus Startstand,
 * eingetragenem Stand (auch aus Service-Einträgen übernommen), Tankvorgängen und OBD.
 */
fun Vehicle.odometer(maxRefuelKm: Int, obdKm: Int = 0): Int = maxOf(initialOdometer, manualOdometer, maxRefuelKm, obdKm)

/** Ein Fahrzeugbild mit festem Ausschnitt für Miniatur und große Ansicht. */
data class VehicleImage(val version: Long, val thumbPos: String = "0,0,1", val largePos: String = "0,0,1") {
    fun encode() = "$version|$thumbPos|$largePos"

    companion object {
        fun parse(s: String): VehicleImage? {
            val p = s.split('|')
            val v = p.getOrNull(0)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            return VehicleImage(v, p.getOrNull(1) ?: "0,0,1", p.getOrNull(2) ?: "0,0,1")
        }
        fun parseList(s: String): List<VehicleImage> = s.split(';').filter { it.isNotBlank() }.mapNotNull { parse(it) }
        fun encodeList(l: List<VehicleImage>) = l.joinToString(";") { it.encode() }
    }
}
