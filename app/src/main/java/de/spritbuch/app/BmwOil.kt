package de.spritbuch.app

/**
 * Öltemperatur aus der BMW-Dieselsteuerung DDE 7 (F-Reihe). Messwerte gibt sie auf eine einfache Leseanfrage nicht heraus:
 * Der Wert (Kennung 4517) wird erst einer flüchtigen Leseliste (F303) zugeordnet und dann über diese gelesen, wie es auch die
 * Werkstattsoftware macht. Gespeichert oder verstellt wird nichts, danach ist die Liste wieder leer.
 */
object BmwOil {
    const val ECU = 0x12
    const val PRESENT = "3E00"
    const val IDENTIFY = "22F150"
    const val CLEAR = "2C03F303"
    const val DEFINE = "2C01F30345170102"
    const val READ = "22F303"
    /** Ältere Steuerungen (E-Reihe) geben den Wert mit einer einzigen Anfrage heraus. */
    const val READ_OLD = "2C100458"

    /** Temperatur in °C aus den Nutzdaten der Antwort auf [READ] oder [READ_OLD]; null bei jeder anderen Antwort. */
    fun celsius(reply: IntArray): Double? {
        val data = when {
            reply.size >= 5 && reply[0] == 0x62 && reply[1] == 0xF3 && reply[2] == 0x03 -> reply.drop(3)
            reply.size >= 4 && reply[0] == 0x6C && reply[1] == 0x10 -> reply.drop(2)
            else -> return null
        }
        return ((data[0] shl 8) or data[1]) / 100.0 - 100
    }
}
