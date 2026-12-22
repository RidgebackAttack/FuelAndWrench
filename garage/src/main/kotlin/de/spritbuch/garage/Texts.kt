package de.spritbuch.garage

/** Deutsche Texte aus der Tabelle der App (Spalten: Schlüssel, en, de, da). */
object Texts {
    private val german: Map<String, String> by lazy {
        Texts::class.java.getResourceAsStream("/i18n/strings.tsv")!!.bufferedReader().useLines { lines ->
            lines.map { it.split("\t") }.filter { it.size >= 3 }.associate { it[0] to it[2] }
        }
    }

    fun german(key: String): String? = german[key]

    fun list(key: String): List<String> = german.getValue(key).split("|")

    /** Text, den es geben muss, mit eingesetzten Werten (Platzhalter wie in Android: %1$s). */
    fun of(key: String, vararg args: Any): String = german.getValue(key).let { if (args.isEmpty()) it else it.format(*args) }
}
