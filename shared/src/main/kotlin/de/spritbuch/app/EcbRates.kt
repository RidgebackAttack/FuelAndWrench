package de.spritbuch.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Referenzkurse der Europäischen Zentralbank: Adresse und Antwort (kostenlos, ohne Anmeldung). */
object EcbRates {
    private const val API = "https://data-api.ecb.europa.eu/service/data/EXR/D.%s.EUR.SP00.A?startPeriod=%s&endPeriod=%s&format=csvdata"

    /** Abfrage der letzten zehn Tage bis [ts], damit auch Wochenenden und Feiertage einen Kurs finden. */
    fun url(code: String, ts: Long): String = API.format(code, day(ts - 10L * 24 * 3600 * 1000), day(ts))

    fun day(ts: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ts))

    /** Währung des Fahrzeugs („€“, „£“ …) als ISO-Code. */
    fun code(cur: String): String = when (cur.trim()) {
        "€", "" -> "EUR"
        "£" -> "GBP"
        "$" -> "USD"
        else -> cur.trim().uppercase()
    }

    /** Letzter Kurs aus einer EZB-CSV-Antwort: (Einheiten je 1 EUR, Datum „yyyy-MM-dd“). */
    fun parse(csv: String): Pair<Double, String>? {
        val lines = csv.lines().filter { it.isNotBlank() }
        if (lines.size < 2) return null
        val head = lines[0].split(',')
        val iDate = head.indexOf("TIME_PERIOD")
        val iVal = head.indexOf("OBS_VALUE")
        if (iDate < 0 || iVal < 0) return null
        return lines.drop(1).mapNotNull { l ->
            val c = l.split(',')
            val v = c.getOrNull(iVal)?.toDoubleOrNull() ?: return@mapNotNull null
            (c.getOrNull(iDate) ?: return@mapNotNull null) to v
        }.maxByOrNull { it.first }?.let { it.second to it.first }
    }
}
