package de.spritbuch.app

/**
 * Öltemperatur aus der BMW-Dieselsteuerung DDE 7 (F-Reihe), Kennung 4517. Lehnt die Steuerung die einfache Leseanfrage [READ]
 * ab, wird der Wert erst einer flüchtigen Leseliste (F303) zugeordnet und dann über diese gelesen, wie es auch die
 * Werkstattsoftware macht. Gespeichert oder verstellt wird nichts; mit der Zündung ist die Liste wieder weg.
 */
object BmwOil {
    const val READ = "224517"
    const val CLEAR_LIST = "2C03F303"
    const val DEFINE_LIST = "2C01F30345170102"
    const val READ_LIST = "22F303"

    /** Temperatur in °C aus der Antwort auf [READ] oder [READ_LIST]; null bei jeder anderen Antwort. */
    fun celsius(resp: String): Double? {
        val b = ObdParse.lines(resp).firstOrNull { it.startsWith("624517") || it.startsWith("62F303") }?.let { ObdParse.bytes(it) }
        return if (b == null || b.size < 5) null else ((b[3] shl 8) or b[4]) / 100.0 - 100
    }
}
