package de.spritbuch.app

/** Auswahllisten für die Eingabemasken. */
object Options {
    val fuelTypes = listOf(
        "Super E5", "Super E10", "Super Plus", "Premium", "Diesel", "Premium-Diesel",
        "HVO100", "LPG", "CNG", "Strom"
    )
    /** „Premium“ = Markenkraftstoffe mit 100+ Oktan wie Shell V-Power oder Aral Ultimate. */
    private val petrol = listOf("Super E5", "Super E10", "Super Plus", "Premium")
    private val diesel = listOf("Diesel", "Premium-Diesel", "HVO100")

    /**
     * Sinnvolle Kraftstoffe für ein Fahrzeug: Benziner nur Benzinsorten, Diesel nur Dieselsorten,
     * Gasfahrzeuge (bivalent) Gas plus Benzin, Elektro nur Strom. Der aktuelle Wert bleibt immer wählbar.
     */
    fun fuelsFor(v: Vehicle?, current: String = ""): List<String> {
        val d = v?.defaultFuelType ?: return fuelTypes
        val list = when {
            v.isElectric -> listOf(ELECTRIC)
            d in diesel -> diesel
            d == "LPG" -> listOf("LPG") + petrol
            d == "CNG" -> listOf("CNG") + petrol
            d in petrol -> petrol
            else -> fuelTypes.filter { it != ELECTRIC }
        }
        return if (current.isNotBlank() && current !in list && current != ELECTRIC) list + current else list
    }
    val brands = listOf(
        "Agip/Eni", "Aral", "Avia", "bft", "BP", "Calpam", "Circle K", "Classic", "ED", "Elan", "Esso",
        "F24", "famila", "Globus", "HEM", "Hoyer", "Ingo", "JET", "Kaufland", "Marktkauf", "Mundorf",
        "Nordoel", "OIL!", "OK", "OMV", "Orlen", "Pinoil", "Q1", "Q8", "Raiffeisen", "Score", "Shell",
        "Sprint", "Star", "Tamoil", "Team", "TotalEnergies", "Uno-X", "Westfalen", "Freie Tankstelle",
    )
    private val brandAliases = mapOf(
        "TotalEnergies" to listOf("total"),
        "OIL!" to listOf("oil"),
        "Star" to listOf("orlen star"),
        "Freie Tankstelle" to listOf("freie"),
    )

    /** Ordnet einen frei geschriebenen Betreibernamen (OSM, CSV) einer bekannten Marke zu – nur ganze Wörter. */
    fun matchBrand(raw: String): String {
        val b = raw.trim().trim('"')
        if (b.isEmpty()) return ""
        val low = b.lowercase()
        fun hit(alias: String) = Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(alias.lowercase()) + "($|[^\\p{L}\\p{N}])").containsMatchIn(low)
        // Exakte Treffer zuerst, damit z. B. "Orlen" nicht als "Star" erkannt wird
        brands.firstOrNull { it.equals(b, ignoreCase = true) }?.let { return it }
        return brands.firstOrNull { o -> (o.split("/") + brandAliases[o].orEmpty()).any { hit(it) } } ?: b
    }
    val extras = listOf("Standheizung", "Anhänger", "Dachbox/Fahrradträger", "Klimaanlage")
    val drivingStyles = listOf("Sparsam", "Normal", "Zügig", "Sportlich")
    val routeTypes = listOf("Stadt", "Landstraße", "Autobahn", "Gemischt")
    val tireTypes = listOf("Sommerreifen", "Winterreifen", "Ganzjahresreifen")
    val vehicleTypes = listOf("Auto", "Motorrad")
    /** Kennungen der Radpositionen für die Profiltiefe. */
    fun tirePositionKeys(vehicleType: String?) = if (vehicleType == "Motorrad") listOf("V", "H") else listOf("VL", "VR", "HL", "HR")
    val tireBrands = listOf(
        "Michelin", "Continental", "Bridgestone", "Pirelli", "Goodyear", "Dunlop", "Metzeler",
        "Hankook", "Nokian", "Vredestein", "Falken", "Kumho", "Toyo", "Yokohama", "Uniroyal", "Firestone",
    )
    val expenseCategories = listOf("Versicherung", "Steuer", "Parken", "Maut", "Wäsche", "Finanzierung", "Gebühren", "Sonstiges")
    val driveTypes = listOf("Verbrenner", "Hybrid", "Plug-in-Hybrid", "Elektro")
    /** Europäische Währungen mit EZB-Referenzkurs (Euro-Länder zahlen in EUR). */
    val currencies = listOf("EUR", "DKK", "SEK", "NOK", "CHF", "GBP", "PLN", "CZK", "HUF", "RON", "ISK", "TRY")
    val chargeLocations = listOf("Zuhause", "AC", "DC")
    val chargeNetworks = listOf(
        "Zuhause", "EnBW", "Ionity", "Tesla Supercharger", "Aral pulse", "Shell Recharge", "EWE Go", "E.ON Drive",
        "Allego", "Fastned", "Maingau", "Clever", "Circle K", "Arbeitgeber",
    )
    val serviceCategories = listOf("Wartung", "Reparatur", "Reifen", "HU/AU", OIL_TOPUP, "Pflege", "Zubehör", "Sonstiges")
    /** Ergebnis der Hauptuntersuchung: ohne/geringe Mängel (Plakette) oder erhebliche Mängel (Nachprüfung). */
    val huResults = listOf(HU_OK, HU_MINOR, HU_MAJOR)
    fun unit(fuelType: String): String = when (fuelType) {
        "Strom" -> "kWh"
        "CNG" -> "kg"
        else -> "l"
    }
}
