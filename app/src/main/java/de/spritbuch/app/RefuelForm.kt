package de.spritbuch.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import java.util.Calendar
import kotlin.properties.PropertyDelegateProvider

/**
 * Eingaben im Betankungsformular, Zahlen so, wie sie im Feld stehen. Über den [Saver] überstehen sie das Neuerstellen der
 * Activity (z. B. während Kamera oder Fotoauswahl).
 */
@Stable
class RefuelForm private constructor(private val restored: Map<String, Any?>) {
    constructor() : this(emptyMap())

    private val fields = LinkedHashMap<String, MutableState<*>>()

    /** Feld, das unter seinem Namen gesichert wird. */
    private fun <T> saved(initial: T) = PropertyDelegateProvider<RefuelForm, MutableState<T>> { _, p ->
        @Suppress("UNCHECKED_CAST")
        mutableStateOf(if (p.name in restored) restored[p.name] as T else initial).also { fields[p.name] = it }
    }

    /** Vorbelegt oder aus der Datenbank gefüllt – danach gehören die Felder dem Benutzer. */
    var loaded by saved(false)
        private set
    var timestamp by saved(now())
    var odometer by saved("")
    var amount by saved("")
    var ppu by saved("")
    var total by saved("")
    /** Fremdwährung: Preis und Betrag stehen in [payCur], gespeichert wird zusätzlich umgerechnet. Leer = Fahrzeugwährung. */
    var payCur by saved("")
    var fxRate by saved("")
    /** Währung und Tag, für die [fxRate] geholt wurde. */
    var fxKey by saved("")
    var fullTank by saved(true)
    var missed by saved(false)
    var fuelType by saved("")
    /** Plug-in-Hybride: Kraftstoff beim Umschalten auf „Tanken“. */
    var fuelOnlyType by saved("")
        private set
    var brand by saved("")
    var address by saved("")
    var lat by saved<Double?>(null)
    var lon by saved<Double?>(null)
    var extras by saved(setOf<String>())
    var style by saved("")
    var route by saved("")
    var tires by saved("")
    var note by saved("")
    var attachments by saved(listOf<String>())
    var obc by saved("")
    var chargeLoc by saved("")
    var socStart by saved("")
    var socEnd by saved("")

    // Vom Bon gelesen; gilt ab der Bestätigung
    var scanCurrency by saved<String?>(null)
    var scanStation by saved<String?>(null)
    var scanAddress by saved<String?>(null)
    /** Digitaler Bon: Seite, die im Browserfenster der App offen ist. */
    var receiptLink by saved<String?>(null)

    val charging: Boolean get() = fuelType == ELECTRIC
    private val rate: Double? get() = if (payCur.isBlank()) null else fxRate.toDoubleDe()?.takeIf { it > 0 }

    fun fill(d: RefuelData) {
        val r = d.base
        val v = d.vehicle
        loaded = true
        timestamp = r.timestamp
        odometer = if (r.odometer > 0) r.odometer.toString() else ""
        amount = if (r.amount > 0) r.amount.fmt(2) else ""
        total = if (r.totalPrice > 0) r.totalPrice.fmt(2) else ""
        ppu = if (r.amount > 0) r.pricePerUnit.fmt(3) else ""
        val payTotal = r.payTotal
        if (r.payCurrency.isNotBlank() && payTotal != null) {
            payCur = r.payCurrency
            total = payTotal.fmt(2)
            ppu = if (r.amount > 0) (payTotal / r.amount).fmt(3) else ""
            fxRate = r.fxRate?.fmt(4) ?: ""
            fxKey = rateKey()
        }
        fullTank = r.fullTank
        missed = r.missedPrevious
        fuelType = r.fuelType
        brand = r.stationBrand
        address = r.stationAddress
        lat = r.latitude
        lon = r.longitude
        extras = r.extrasList().toSet()
        style = r.drivingStyle
        route = r.routeType
        tires = r.tireType
        note = r.note
        attachments = r.attachmentList()
        obc = r.obcConsumption?.let { perUnit(it, v).fmt(1) } ?: ""
        chargeLoc = r.chargeLocation
        socStart = r.socStart?.toString() ?: ""
        socEnd = r.socEnd?.toString() ?: ""
        fuelOnlyType = (if (v?.defaultFuelType == ELECTRIC) "" else v?.defaultFuelType) ?: ""
    }

    /** Was zum Speichern noch fehlt, oder null. */
    @get:StringRes
    val missing: Int?
        get() = when {
            (odometer.toIntKm() ?: 0) <= 0 -> R.string.err_enter_odometer
            (amount.toDoubleDe() ?: 0.0) <= 0 -> R.string.err_enter_amount
            payCur.isNotBlank() && rate == null -> R.string.fx_need_rate
            else -> null
        }

    /** Betankung mit den Eingaben; nur gültig, wenn nichts fehlt ([missing]). */
    fun toRefuel(d: RefuelData): Refuel {
        val a = amount.toDoubleDe() ?: 0.0
        val t = total.toDoubleDe() ?: ((ppu.toDoubleDe() ?: 0.0) * a)
        val fx = rate
        return d.base.copy(
            timestamp = timestamp, odometer = odometer.toIntKm() ?: 0, amount = a, totalPrice = if (fx != null) t / fx else t,
            payCurrency = payCur, payTotal = if (fx != null) t else null, fxRate = fx,
            fullTank = fullTank, missedPrevious = missed, fuelType = fuelType,
            stationBrand = brand.trim(), stationAddress = address.trim(), attachments = attachments.joinToString("|"),
            latitude = lat, longitude = lon,
            extras = Options.extras.filter { it in extras }.joinToString("|"),
            drivingStyle = style, routeType = route, tireType = tires, note = note.trim(),
            obcConsumption = obc.toDoubleDe()?.takeIf { it > 0 }?.let { perUnit(it, d.vehicle) },
            chargeLocation = if (charging) chargeLoc else "",
            socStart = if (charging) socStart.toIntKm()?.coerceIn(0, 100) else null,
            socEnd = if (charging) socEnd.toIntKm()?.coerceIn(0, 100) else null,
        )
    }

    /** Verbrauch laut Bordcomputer: gespeichert je 100 Strecke, angezeigt auch als Strecke je Einheit. */
    private fun perUnit(value: Double, v: Vehicle?) = if (v?.consumptionFormat == "perUnit") 100.0 / value else value

    /** Menge oder Preis geändert: Gesamtbetrag ausrechnen. */
    fun computeTotal() {
        val a = amount.toDoubleDe()
        val p = ppu.toDoubleDe()
        if (a != null && p != null) total = (a * p).fmt(2)
    }

    /** Gesamtbetrag geändert: Preis je Einheit ausrechnen. */
    fun computePrice() {
        val a = amount.toDoubleDe()
        val t = total.toDoubleDe()
        if (a != null && t != null && a > 0) ppu = (t / a).fmt(3)
    }

    /** Betrag in Fahrzeugwährung, wenn in einer anderen bezahlt wurde. */
    fun converted(): Double? = rate?.let { r -> total.toDoubleDe()?.let { it / r } }

    /** Kennung für den Kurs: Währung und Tag. */
    fun rateKey() = payCur + "|" + day
    val day: Long get() = timestamp / 86_400_000L

    /** Bestätigte Werte vom Bon übernehmen; einen fehlenden aus den anderen beiden berechnen. */
    fun apply(values: Map<ScanTarget, Double>, review: ScanReview, v: Vehicle?) {
        values[ScanTarget.AMOUNT]?.let { amount = it.fmt(2) }
        values[ScanTarget.PRICE]?.let { ppu = it.fmt(3) }
        values[ScanTarget.TOTAL]?.let { total = it.fmt(2) }
        if (values[ScanTarget.TOTAL] == null && values.isNotEmpty()) computeTotal()
        if (values[ScanTarget.PRICE] == null) computePrice()
        // Währung vom Bon (z. B. DKK in Dänemark)
        scanCurrency?.let { payCur = if (it == EcbRates.code(Units.cur(v))) "" else it }
        // Betreiber und Adresse vom Bon haben Vorrang vor den Kartendaten
        scanStation?.let { brand = it }
        scanAddress?.let { address = it }
        review.fuelType?.let { fuelType = it }
        review.date?.let { (y, m, d) ->
            val day = Calendar.getInstance().apply { timeInMillis = timestamp; set(y, m - 1, d) }.timeInMillis
            if (day <= now()) timestamp = day
        }
    }

    companion object {
        val Saver = Saver<RefuelForm, HashMap<String, Any?>>(
            save = { form -> form.fields.mapValuesTo(HashMap<String, Any?>()) { it.value.value } },
            restore = { RefuelForm(it) },
        )
    }
}

/** Was das Formular aus der Datenbank braucht: die Betankung selbst (bei einer neuen vorbelegt) und Vorschläge. */
class RefuelData(
    val base: Refuel, val vehicle: Vehicle?,
    /** Bisheriger Stand, nur bei neuen Betankungen. */
    val lastOdometer: Int?,
    /** Betreiber: eigene, häufig genutzte zuerst, danach die Standardliste. */
    val brands: List<String>,
    /** Zum Wechseln, falls das falsche Fahrzeug gewählt wurde; nur bei neuen Betankungen. */
    val vehicles: List<Vehicle>,
) {
    companion object {
        /** [refuelId] null = neue Betankung. Liefert null, wenn es die Betankung nicht mehr gibt. */
        suspend fun load(ctx: Context, vehicleId: String, refuelId: String?): RefuelData? {
            val repo = ctx.repo
            val v = repo.getVehicle(vehicleId)
            return RefuelData(
                base = if (refuelId == null) fresh(repo, vehicleId, v) else repo.getRefuel(refuelId) ?: return null,
                vehicle = v,
                lastOdometer = if (refuelId == null) repo.currentOdometer(vehicleId) else null,
                brands = (repo.db.refuels().usedBrands() + Options.brands).distinctBy { it.lowercase() },
                vehicles = if (refuelId == null) repo.db.vehicles().getAllRaw().filter { !it.deleted && !it.archived && Prefs(ctx).shows(it.id) } else emptyList(),
            )
        }

        /** Neue Betankung: Angaben wie beim letzten Mal. */
        private suspend fun fresh(repo: Repository, vehicleId: String, v: Vehicle?): Refuel {
            val last = repo.lastRefuel(vehicleId)
            return Refuel(
                vehicleId = vehicleId,
                fuelType = if (v?.isElectric == true) ELECTRIC else last?.fuelType ?: v?.defaultFuelType ?: "",
                stationBrand = last?.stationBrand ?: "",
                drivingStyle = last?.drivingStyle ?: "Normal",
                routeType = last?.routeType ?: "Gemischt",
                // Reifenart: zuerst der montierte Reifensatz (letzter Radwechsel bzw. einziger Satz), dann ältere Angaben
                tireType = mountedTireType(repo, vehicleId)
                    ?: repo.db.services().lastTireChange(vehicleId)?.takeIf { it.timestamp > (last?.timestamp ?: 0L) }?.tireSeason
                    ?: last?.tireType ?: "",
                chargeLocation = repo.db.refuels().forVehicle(vehicleId).filter { it.isCharge }.maxByOrNull { it.timestamp }?.chargeLocation ?: "",
            )
        }
    }
}

/**
 * Reifenart der montierten Reifen: Satz aus dem letzten Radwechsel, sonst – gibt es nur einen
 * Satz (z. B. Motorrad mit Ganzjahresreifen) – dieser. Null, wenn nichts bekannt ist.
 */
private suspend fun mountedTireType(repo: Repository, vehicleId: String): String? {
    val sets = repo.db.tireSets().forVehicle(vehicleId).filter { !it.deleted }
    val mounted = repo.mountedTireSetId(vehicleId)?.let { id -> sets.firstOrNull { it.id == id } } ?: sets.singleOrNull()
    return mounted?.season?.takeIf { it in Options.tireTypes }
}
