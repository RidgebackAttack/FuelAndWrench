package de.spritbuch.garage

/** Deutsche Texte aus der Tabelle der App (Spalten: Schlüssel, en, de, da). */
object Texts {
    private val german: Map<String, String> by lazy {
        Texts::class.java.getResourceAsStream("/i18n/strings.tsv")!!.bufferedReader().useLines { lines ->
            lines.map { it.split("\t") }.filter { it.size >= 3 }.associate { it[0] to it[2] }
        }
    }

    fun german(key: String): String? = german[key]
}
