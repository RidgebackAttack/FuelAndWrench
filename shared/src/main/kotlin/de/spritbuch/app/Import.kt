package de.spritbuch.app

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Spalten, die Spritmonitor als Zahlencode exportiert und die der Nutzer beim Import zuordnet. */
enum class CodeField(val options: List<String>) {
    FUEL(Options.fuelTypes),
    TIRES(listOf("") + Options.tireTypes),
    STYLE(listOf("") + Options.drivingStyles),
    ROUTE(listOf("") + Options.routeTypes),
}

/** Texte, die beim Import in Meldungen oder Notizen landen; die App gibt sie in ihrer Sprache vor. */
interface ImportTexts {
    val date: String get() = "Datum"
    val odometer: String get() = "Kilometerstand"
    val amount: String get() = "Menge"
    val empty: String get() = "Die Datei ist leer."
    val noEntries: String get() = "Keine Einträge gefunden."
    val needDateTitle: String get() = "Die Spalten „Datum“ und „Titel“ fehlen."
    val needDateAmount: String get() = "Die Spalten „Datum“ und „Betrag“ fehlen."
    fun original(amount: Double, currency: String): String = "Original: %.2f %s".format(Locale.GERMANY, amount, currency)
    fun repeat(x: String): String = "Wiederholung: $x"
    fun category(key: String): String = key
    fun distance(x: Int, unit: String): String = "%,d %s".format(Locale.GERMANY, x, unit)

    companion object { val GERMAN = object : ImportTexts {} }
}

data class CodeInfo(val raw: String, val count: Int, val suggestion: String)

data class ImportResult(
    val refuels: List<Refuel>,
    val skipped: Int,
    val missingColumns: List<String>,
    val codes: Map<CodeField, List<CodeInfo>> = emptyMap(),
    /** Einträge, deren Betrag in einer anderen Währung als der des Fahrzeugs vorliegt. */
    val rowCurrency: Map<String, String> = emptyMap(),
    val correctedPrices: Int = 0,
    val missingPrices: Int = 0,
    val derivedOdometers: Int = 0,
    val fileDuplicates: Int = 0,
) {
    val foreignCurrencies: Map<String, Int> get() = rowCurrency.values.groupingBy { it }.eachCount()

    /** Ersetzt Zahlencodes, rechnet Fremdwährungen um und setzt optional Verbraucher für alle Einträge. */
    fun finalize(
        mapping: Map<CodeField, Map<String, String>>,
        rates: Map<String, Double?>,
        extrasForAll: Set<String>,
        texts: ImportTexts = ImportTexts.GERMAN,
    ): List<Refuel> = refuels.map { r ->
        fun m(f: CodeField, raw: String) = if (raw.isNotEmpty() && raw.all { it.isDigit() }) mapping[f]?.get(raw) ?: raw else raw
        var total = r.totalPrice
        var note = r.note
        val cur = rowCurrency[r.id]
        if (cur != null) {
            val rate = rates[cur]
            val original = texts.original(r.totalPrice, cur)
            if (rate != null && rate > 0) total = r.totalPrice / rate
            note = listOf(note, original).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val extras = (r.extrasList() + extrasForAll).toSet()
        r.copy(
            fuelType = m(CodeField.FUEL, r.fuelType),
            tireType = m(CodeField.TIRES, r.tireType),
            drivingStyle = m(CodeField.STYLE, r.drivingStyle),
            routeType = m(CodeField.ROUTE, r.routeType),
            totalPrice = total,
            note = note,
            extras = Options.extras.filter { it in extras }.joinToString("|"),
        )
    }
}

/**
 * Import von CSV-Exporten (Spritmonitor.de, aber auch andere Apps).
 * Die Spalten werden anhand der Kopfzeile erkannt (deutsch und englisch), Trennzeichen,
 * Zeichensatz, Zahlen- und Datumsformat automatisch bestimmt.
 */
object CsvImport {

    fun decode(bytes: ByteArray): String {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1252"))
        }
        return text.removePrefix("\uFEFF")
    }

    /** Trennzeichen, das in der Zeile [header] am häufigsten vorkommt. */
    fun separator(header: String): Char = listOf(';', '\t', ',').maxBy { c -> header.count { it == c } }

    /** CSV nach RFC 4180 (Zeilenumbrüche in Anführungszeichen erlaubt); leere Zeilen fehlen. */
    fun rows(text: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == sep -> { row += sb.toString(); sb.clear() }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += sb.toString(); sb.clear()
                    if (row.any { it.isNotBlank() }) rows += row
                    row = mutableListOf()
                }
                else -> sb.append(ch)
            }
            i++
        }
        row += sb.toString()
        if (row.any { it.isNotBlank() }) rows += row
        return rows
    }

    /** Betankungen; ohne brauchbare Kopfzeile nennt das Ergebnis die fehlenden Spalten. */
    fun parse(text: String, vehicle: Vehicle, texts: ImportTexts = ImportTexts.GERMAN, zone: TimeZone = TimeZone.getDefault()): ImportResult =
        RefuelCsv(vehicle, texts, zone).read(text)

    /** Spritmonitor-Strecken als Bitmaske: 2 = Autobahn, 4 = Stadt, 8 = Landstraße (Reihenfolge der Symbole). */
    fun routeFromBits(bits: Int): String {
        val parts = buildList {
            if (bits and 2 != 0) add("Autobahn")
            if (bits and 4 != 0) add("Stadt")
            if (bits and 8 != 0) add("Landstraße")
        }
        return when (parts.size) { 0 -> ""; 1 -> parts[0]; else -> "Gemischt" }
    }

    fun normCurrency(raw: String): String = when (raw.trim().uppercase()) {
        "", "-" -> ""
        "EUR", "€", "EURO" -> "€"
        "GBP", "£" -> "£"
        "USD", "\$" -> "\$"
        else -> raw.trim().uppercase()
    }

    /** Vorschlag für Umrechnungskurse (1 Fahrzeugwährung = x Fremdwährung). DKK ist fest an den Euro gekoppelt. */
    fun suggestedRate(vehicleCur: String, foreign: String): String =
        if (normCurrency(vehicleCur) == "€" && foreign == "DKK") "7,46" else ""

    internal fun isCode(s: String) = s.isNotEmpty() && s.all { it.isDigit() }

    /** Erkennt "1.234,56", "1234.56", "1234,5" sowie (bei km) "212.511" als Tausenderpunkt. */
    fun parseNum(raw: String, dotIsThousands: Boolean): Double? {
        var s = raw.filter { it.isDigit() || it == '.' || it == ',' || it == '-' }
        if (s.isEmpty()) return null
        val lastComma = s.lastIndexOf(',')
        val lastDot = s.lastIndexOf('.')
        s = when {
            lastComma >= 0 && lastDot >= 0 ->
                if (lastComma > lastDot) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            lastComma >= 0 -> s.replace(',', '.')
            lastDot >= 0 && dotIsThousands && Regex("""-?\d{1,3}(\.\d{3})+""").matches(s) -> s.replace(".", "")
            else -> s
        }
        return s.toDoubleOrNull()
    }

    private val dateFormats = listOf(
        "dd.MM.yyyy HH:mm:ss", "dd.MM.yyyy HH:mm", "dd.MM.yyyy", "dd.MM.yy",
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd",
        "MM/dd/yyyy", "dd/MM/yyyy",
    )

    fun parseDate(date: String, time: String, zone: TimeZone = TimeZone.getDefault()): Long? {
        val s = listOf(date, time).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (s.isEmpty()) return null
        // „02.01.26“ läse „yyyy“ sonst als Jahr 26
        val shortYear = Regex("""\d{1,2}\.\d{1,2}\.\d{2}(\D.*)?""").matches(s)
        for (p in dateFormats) {
            if (shortYear && "yyyy" in p) continue
            val fmt = SimpleDateFormat(p, Locale.GERMANY).apply { isLenient = false; timeZone = zone }
            val pos = java.text.ParsePosition(0)
            val d = fmt.parse(s, pos)
            if (d != null && pos.index > 0) return d.time
        }
        return null
    }

    internal fun isTruthy(v: String): Boolean {
        val s = v.trim().lowercase()
        return s.isNotEmpty() && s !in listOf("0", "nein", "no", "false", "-", "n")
    }

    fun mapBrand(raw: String): String = Options.matchBrand(raw)

    internal fun mapFuel(raw: String): String? {
        val s = raw.lowercase()
        return when {
            s.isBlank() -> null
            s.contains("hvo") -> "HVO100"
            s.contains("diesel") && (s.contains("premium") || s.contains("ultimate") || s.contains("v-power") || s.contains("excellium")) -> "Premium-Diesel"
            s.contains("diesel") -> "Diesel"
            s.contains("e10") -> "Super E10"
            s.contains("ultimate") || s.contains("v-power") || s.contains("excellium") || s.contains("100") || s.contains("102") -> "Premium"
            s.contains("plus") || s.contains("98") -> "Super Plus"
            s.contains("super") || s.contains("e5") || s.contains("95") || s.contains("benzin") || s.contains("gasoline") || s.contains("petrol") -> "Super E5"
            s.contains("lpg") || s.contains("autogas") -> "LPG"
            s.contains("cng") || s.contains("erdgas") -> "CNG"
            s.contains("strom") || s.contains("elect") || s.contains("kwh") -> "Strom"
            else -> raw.trim()
        }
    }

    internal fun mapTires(raw: String): String {
        val s = raw.lowercase()
        return when {
            s.contains("winter") -> "Winterreifen"
            s.contains("ganz") || s.contains("all") -> "Ganzjahresreifen"
            s.contains("sommer") || s.contains("summer") -> "Sommerreifen"
            else -> ""
        }
    }

    internal fun mapStyle(raw: String): String {
        val s = raw.lowercase()
        return when {
            s.isBlank() -> ""
            s.contains("spar") || s.contains("eco") || s.contains("moderat") || s.contains("ruhig") -> "Sparsam"
            s.contains("zügig") -> "Zügig"
            s.contains("schnell") || s.contains("fast") || s.contains("sport") || s.contains("dynam") -> "Sportlich"
            else -> "Normal"
        }
    }

    internal fun mapRoute(raw: String): String {
        val s = raw.lowercase()
        val city = s.contains("stadt") || s.contains("city") || s.contains("urban")
        val land = s.contains("land") || s.contains("country") || s.contains("überland")
        val motorway = s.contains("autobahn") || s.contains("motorway") || s.contains("highway") || s.contains("freeway")
        return when (listOf(city, land, motorway).count { it }) {
            0 -> ""
            1 -> if (city) "Stadt" else if (land) "Landstraße" else "Autobahn"
            else -> "Gemischt"
        }
    }
}
