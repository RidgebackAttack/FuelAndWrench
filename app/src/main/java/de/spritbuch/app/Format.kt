package de.spritbuch.app

import android.text.format.DateFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

fun Double.fmt(decimals: Int = 2): String = String.format(appLocale(), "%,.${decimals}f", this)
fun Int.km(): String = String.format(appLocale(), "%,d km", this)
fun Int.dist(unit: String): String = String.format(appLocale(), "%,d %s", this, unit)

/** Einheiten pro Fahrzeug. Werte werden in den Einheiten des Fahrzeugs gespeichert. */
object Units {
    val distanceUnits get() = linkedMapOf("km" to str(R.string.unit_km), "mi" to str(R.string.unit_mi))
    val volumeUnits get() = linkedMapOf("l" to str(R.string.unit_l), "gal_us" to str(R.string.unit_gal_us), "gal_uk" to str(R.string.unit_gal_uk))
    val formats get() = linkedMapOf(
        "per100" to str(R.string.format_per100),
        "perUnit" to str(R.string.format_perunit),
    )
    val currencies = listOf("€", "DKK", "£", "\$", "CHF", "SEK", "NOK", "PLN", "CZK")

    fun distFactorToKm(u: String) = UnitChange.toKm(u)
    fun volFactorToL(u: String) = UnitChange.toLiters(u)
    fun isLiquid(fuel: String) = UnitChange.isLiquid(fuel)
    fun amount(v: Vehicle?, fuel: String): String = when (fuel) {
        "Strom" -> "kWh"
        "CNG" -> "kg"
        else -> if (v?.volumeUnit == "gal_us" || v?.volumeUnit == "gal_uk") "gal" else "l"
    }
    fun dist(v: Vehicle?) = v?.distanceUnit ?: "km"
    fun cur(v: Vehicle?) = v?.currency ?: "€"

    /** per100 = Menge je 100 Strecke in Fahrzeugeinheiten (aus computeStats). */
    fun consumption(v: Vehicle?, fuel: String, per100: Double?): String {
        if (per100 == null || per100 <= 0) return "–"
        val amt = amount(v, fuel)
        val d = dist(v)
        return if (v?.consumptionFormat == "perUnit") {
            val label = if (d == "mi" && amt == "gal") {
                if (v.volumeUnit == "gal_uk") "mpg (UK)" else "mpg (US)"
            } else "$d/$amt"
            "${(100.0 / per100).fmt(1)} $label"
        } else {
            "${per100.fmt()} $amt/100 $d"
        }
    }
}
private fun pattern(skeleton: String) = DateFormat.getBestDateTimePattern(appLocale(), skeleton)
fun Long.time(): String = SimpleDateFormat(pattern("HHmm"), appLocale()).format(Date(this))
fun Long.timeSeconds(): String = SimpleDateFormat(pattern("HHmmss"), appLocale()).format(Date(this))
fun Long.dateTime(): String = SimpleDateFormat(pattern("ddMMyyyyHHmm"), appLocale()).format(Date(this))
fun yearOf(ts: Long): Int = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
fun Long.date(): String = SimpleDateFormat(pattern("ddMMyyyy"), appLocale()).format(Date(this))
/** z. B. „Sep. 2027“ */
fun Long.monthYear(): String = SimpleDateFormat(pattern("MMMyyyy"), appLocale()).format(Date(this))
/** z. B. „Do., 19.11.2026“ */
fun Long.dayDate(): String = SimpleDateFormat(pattern("EEEddMMyyyy"), appLocale()).format(Date(this))

/** Liest Zahlen mit Komma oder Punkt als Dezimaltrenner (auch mit Tausendertrennern). */
fun String.toDoubleDe(): Double? {
    val s = trim().replace(" ", "").replace("\u00A0", "").replace("\u202F", "")
    val lc = s.lastIndexOf(',')
    val ld = s.lastIndexOf('.')
    val norm = when {
        lc >= 0 && ld >= 0 -> if (lc > ld) s.replace(".", "").replace(',', '.') else s.replace(",", "")
        lc >= 0 -> if (Regex("""\d{1,3}(,\d{3})+""").matches(s) &&
            DecimalFormatSymbols.getInstance(appLocale()).decimalSeparator == '.') s.replace(",", "")
        else s.replace(',', '.')
        else -> s
    }
    return norm.toDoubleOrNull()
}
fun String.toIntKm(): Int? = filter { it.isDigit() }.toIntOrNull()

/** Kombiniert ein vom DatePicker geliefertes UTC-Datum mit der Uhrzeit eines lokalen Zeitstempels. */
fun combineDate(utcDateMillis: Long, timeOf: Long): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcDateMillis }
    val local = Calendar.getInstance().apply { timeInMillis = timeOf }
    local.set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
    return local.timeInMillis
}

/** Für den DatePicker: lokales Datum als UTC-Mitternacht. */
fun toUtcDate(localMillis: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = localMillis }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}
