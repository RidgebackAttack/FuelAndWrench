package de.spritbuch.app

import androidx.annotation.StringRes

/** Weg, auf dem ein Motorwert aus dem Fahrzeug kommt: genormt, als einfache Leseanfrage an BMW-Diesel oder dort über eine Leseliste ([Dde]). */
enum class ReadWay(val key: String) { STANDARD("pid"), BMW("bmw"), BMW_LIST("bmw-list") }

/**
 * Motorwerte, die ein Fahrzeug herausgibt, jeweils mit dem Weg; ermittelt von „Fahrzeug prüfen“. Die Drehzahl gehört nicht dazu:
 * Ohne sie erkennt die App keine Fahrt. [wideBoost]: Der BMW-Wert für den Ladedruck reicht bis 10 statt 6 bar.
 */
data class EngineWays(val ways: Map<EngineValue, ReadWay> = mapOf(EngineValue.COOLANT to ReadWay.STANDARD), val wideBoost: Boolean = false) {
    operator fun get(value: EngineValue): ReadWay? = ways[value]
    operator fun contains(value: EngineValue) = value in ways
    operator fun minus(values: Set<EngineValue>) = copy(ways = ways - values)

    /** Werte der Motorsteuerung, aus denen [value] entsteht; leer, wenn er genormt oder gar nicht gelesen wird. */
    fun dde(value: EngineValue): List<DdeValue> = if (this[value].let { it == null || it == ReadWay.STANDARD }) emptyList() else when (value) {
        EngineValue.OIL -> listOf(DdeValue.OIL)
        EngineValue.OIL_PRESSURE -> listOf(DdeValue.OIL_PRESSURE)
        EngineValue.EXHAUST -> listOf(DdeValue.EXHAUST)
        EngineValue.BOOST -> listOf(if (wideBoost) DdeValue.PRESSURE_10 else DdeValue.PRESSURE_6, DdeValue.AMBIENT)
        else -> emptyList()
    }

    /** Inhalt der Leseliste. */
    val list: List<DdeValue> get() = ways.filterValues { it == ReadWay.BMW_LIST }.keys.sorted().flatMap(::dde)

    fun encode() = (ways.map { (value, way) -> "${value.key}=${way.key}" } + if (wideBoost) listOf(WIDE) else emptyList()).joinToString(";")

    companion object {
        private const val WIDE = "wide"

        fun decode(s: String): EngineWays {
            val parts = s.split(';')
            return EngineWays(
                parts.mapNotNull { part ->
                    val value = EngineValue.of(part.substringBefore('=')) ?: return@mapNotNull null
                    ReadWay.entries.firstOrNull { it.key == part.substringAfter('=') }?.let { value to it }
                }.toMap(),
                WIDE in parts,
            )
        }
    }
}

@get:StringRes
val EngineValue.label: Int
    get() = when (this) {
        EngineValue.RPM -> R.string.curve_rpm
        EngineValue.BOOST -> R.string.curve_boost
        EngineValue.RAIL -> R.string.curve_rail
        EngineValue.COOLANT -> R.string.curve_coolant
        EngineValue.OIL -> R.string.curve_oil
        EngineValue.OIL_PRESSURE -> R.string.curve_oil_pressure
        EngineValue.INTAKE -> R.string.curve_intake
        EngineValue.EXHAUST -> R.string.curve_exhaust
        EngineValue.CATALYST -> R.string.curve_catalyst
        EngineValue.BATTERY -> R.string.curve_battery
    }

fun EngineValue.unitText(): String = unit ?: str(R.string.curve_rpm_unit)
fun EngineValue.text(value: Int): String = "${number(value, appLocale())} ${unitText()}"
