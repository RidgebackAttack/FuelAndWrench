package de.spritbuch.app

/** Messwert der BMW-Dieselsteuerung DDE 7 (F-Reihe): Kennung und Umrechnung des 16-Bit-Rohwerts. */
enum class DdeValue(val did: Int, val convert: (Int) -> Double) {
    /** °C */
    OIL(0x4517, { it / 100.0 - 100 }),
    /** Druck im Saugrohr, absolut, in kPa: Je nach Steuerung reicht der Messbereich bis 6 oder 10 bar. */
    PRESSURE_6(0x4841, { it * 600.0 / 0xFFFF }),
    PRESSURE_10(0x4841, { it * 1000.0 / 0xFFFF }),
    /** Luftdruck in kPa. */
    AMBIENT(0x4CF0, { it * 200.0 / 0xFFFF }),
    /** kPa; ob ein Motor den Druck misst oder nur einen Schalter hat, zeigt erst der Versuch. */
    OIL_PRESSURE(0x4B5E, { it / 10.0 }),
    /** Abgas vor dem Katalysator in °C. */
    EXHAUST(0x44F2, { it * 0.031281 - 50 }),
}

/**
 * Lehnt die DDE eine einfache Leseanfrage ab, werden die Werte erst einer flüchtigen Leseliste (F303) zugeordnet und dann über
 * diese gelesen, wie es auch die Werkstattsoftware macht. Gespeichert oder verstellt wird nichts; mit der Zündung ist die Liste
 * wieder weg.
 */
object Dde {
    const val CLEAR_LIST = "2C03F303"
    const val READ_LIST = "22F303"

    fun read(value: DdeValue) = "22%04X".format(value.did)
    fun define(values: List<DdeValue>) = "2C01F303" + values.joinToString("") { "%04X0102".format(it.did) }
    /** [define] in einem Stück; das können nur Adapter mit OBDLink-Befehlssatz, andere antworten mit „?“. */
    fun defineAtOnce(values: List<DdeValue>) = "STPX h:7E0, d:" + define(values)

    /** Werte aus der Antwort auf [request] ([read] oder [READ_LIST]); null, wenn sie nicht genau zu [values] passt. */
    fun parse(resp: String, request: String, values: List<DdeValue>): Map<DdeValue, Double>? {
        val data = ObdParse.message(resp, "62" + request.drop(2)) ?: return null
        if (data.size != 2 * values.size) return null
        return values.withIndex().associate { (i, v) -> v to v.convert((data[2 * i] shl 8) or data[2 * i + 1]) }
    }
}
