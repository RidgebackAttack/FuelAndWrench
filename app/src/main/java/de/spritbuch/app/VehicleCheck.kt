package de.spritbuch.app

import android.content.Context
import de.spritbuch.app.EngineValue.BATTERY
import de.spritbuch.app.EngineValue.BOOST
import de.spritbuch.app.EngineValue.CATALYST
import de.spritbuch.app.EngineValue.COOLANT
import de.spritbuch.app.EngineValue.EXHAUST
import de.spritbuch.app.EngineValue.INTAKE
import de.spritbuch.app.EngineValue.OIL
import de.spritbuch.app.EngineValue.OIL_PRESSURE
import de.spritbuch.app.EngineValue.RAIL
import kotlin.math.abs
import kotlin.math.roundToInt

/** Prüft, welche Werte ein Fahrzeug herausgibt und auf welchem Weg – mit denselben Abfragen wie bei der Fahrt ([ObdSession]). */
class VehicleCheck(private val elm: Elm327, private val log: (String) -> Unit, private val progress: (Float) -> Unit) {
    /** [text]: gelesener Wert; null = gibt das Fahrzeug nicht heraus oder, mit [hint], erst unter anderen Umständen. */
    class Row(val name: Int, val text: String?, val way: ReadWay = ReadWay.STANDARD, private val hint: Int? = null) {
        /** Warum [text] fehlt. */
        val missing get() = hint ?: R.string.vehicle_check_none
    }

    /** Ergebnis; [km] in Kilometern. */
    class Result(val rows: List<Row>, val bmw: Boolean, val km: Int?, val kmMethod: String, val ways: EngineWays)

    /** null = Das Fahrzeug antwortet nicht. [maybeBmw]: gilt, wenn das Fahrzeug seine FIN nicht nennt; [known]: Ergebnis der letzten Prüfung. */
    suspend fun run(v: Vehicle, maybeBmw: Boolean, known: EngineWays = EngineWays()): Result? {
        elm.trace = log
        val s = ObdSession(elm, bmw = false, method = "", ways = EngineWays())
        val rpm = s.rpm() ?: return null
        for (c in listOf("ATI", "AT@1", "ATRV")) elm.cmd(c)
        val standard = supported()
        log("Genormte Werte: " + standard.joinToString(" ") { "%02X".format(it) })
        progress(0.2f)
        val speed = s.speed()
        val coolant = s.readStandard(COOLANT)
        val vin = s.vin()
        val bike = v.vehicleType == "Motorrad"
        s.bmw = !bike && (vin?.let(ObdParse::isBmw) ?: maybeBmw)
        log("Marke: " + (if (s.bmw) "BMW" else "andere") + if (vin == null) " (FIN nicht lesbar)" else "")
        progress(0.3f)
        val search = Search(s, standard, running = rpm > 0, turbo = !bike, known)
        search.run()
        s.ways = search.ways
        log("Wege: " + s.ways.encode())
        progress(0.8f)
        // Zum Schluss so lesen wie bei der Fahrt: Das legt auch die endgültige Leseliste an
        val values = s.read(s.ways.ways.keys - COOLANT)
        progress(0.9f)
        val km = s.km()
        fun row(value: EngineValue, name: Int = value.label) = Row(name, values[value]?.let(value::text), s.ways[value] ?: ReadWay.STANDARD)
        val always = listOf(
            Row(EngineValue.RPM.label, EngineValue.RPM.text(rpm)),
            Row(R.string.vehicle_check_speed, speed?.let { "$it km/h" }),
            Row(R.string.vehicle_check_coolant, coolant?.let(COOLANT::text)),
            row(OIL, R.string.vehicle_check_oil),
        )
        val others = listOf(BOOST, RAIL, OIL_PRESSURE, INTAKE, EXHAUST, CATALYST, BATTERY).mapNotNull { value ->
            if (value in s.ways) row(value)
            else Row(value.label, null, ReadWay.BMW, R.string.vehicle_check_engine_needed).takeIf { value == OIL_PRESSURE && search.oilPressureOpen }
        }
        val odometer = Row(R.string.obd_km_mode, km?.toUnitOf(v)?.dist(v.distanceUnit), if (s.method == "bmw") ReadWay.BMW else ReadWay.STANDARD)
        return Result(always + others + odometer, s.bmw, km, s.method, s.ways)
    }

    /** Nummern der genormten Werte, die das Fahrzeug anbietet, Block für Block. */
    private suspend fun supported(): List<Int> {
        val all = mutableListOf<Int>()
        for (base in 0x00..0xC0 step 0x20) {
            val block = ObdParse.mode01(elm.cmd("01%02X".format(base), 5000), base)?.let { ObdParse.supported(base, it) } ?: break
            all += block
            if (base + 0x20 !in block) break
        }
        return all
    }

    /**
     * Sucht zu jedem Motorwert den Weg, den schonendsten zuerst: genormt, einfache Leseanfrage, Leseliste. Nur beim Ladedruck geht
     * der BMW-Wert vor, weil der genormte bei 2,55 bar absolut endet. [running]: Motor läuft; [turbo]: Ladedruck ist möglich; [known]: von früher bekannt.
     */
    private class Search(
        private val s: ObdSession, private val standard: List<Int>, private val running: Boolean, private val turbo: Boolean, private val known: EngineWays,
    ) {
        var ways = EngineWays()
            private set
        /** Die Motorsteuerung kennt einen Öldruck; ob er echt ist, zeigt sich nur bei laufendem Motor. */
        var oilPressureOpen = false
            private set

        suspend fun run() {
            for (value in listOf(OIL, RAIL, INTAKE, BATTERY)) if (s.readStandard(value) != null) found(value, ReadWay.STANDARD)
            if (OIL !in ways && s.bmw) ask(DdeValue.OIL)?.let { (_, way) -> found(OIL, way) }
            if (turbo) boost()
            exhaust()
            if (s.bmw) oilPressure()
        }

        private fun found(value: EngineValue, way: ReadWay, wide: Boolean = ways.wideBoost) { ways = EngineWays(ways.ways + (value to way), wide) }

        /** Wert der BMW-Motorsteuerung mit dem Weg, auf dem sie ihn herausgibt. */
        private suspend fun ask(value: DdeValue): Pair<Double, ReadWay>? = s.atEngine {
            s.readPlain(value)?.let { it to ReadWay.BMW } ?: s.defineList(listOf(value))?.let { it.getValue(value) to ReadWay.BMW_LIST }
        }

        /** Der Messbereich des BMW-Werts zeigt sich im Vergleich mit dem genormten: Im Stand müssen beide übereinstimmen. */
        private suspend fun boost() {
            val normal = if (0x0B in standard) s.manifold() else null
            if (normal != null && 0x33 in standard) found(BOOST, ReadWay.STANDARD)
            if (!s.bmw || normal == null) return
            val (six, way) = ask(DdeValue.PRESSURE_6) ?: return
            val ten = six / DdeValue.PRESSURE_6.convert(1) * DdeValue.PRESSURE_10.convert(1)
            val (air, airWay) = ask(DdeValue.AMBIENT) ?: return
            if (airWay != way || air !in 60.0..110.0) return
            val wide = abs(ten - normal) < abs(six - normal)
            if (abs((if (wide) ten else six) - normal) <= SAME_KPA) found(BOOST, way, wide)
        }

        /** Die genormte Temperatur am Katalysator gilt nur, wo es keine vor ihm gibt; im Protokoll stehen zum Vergleich beide. */
        private suspend fun exhaust() {
            val catalyst = s.readStandard(CATALYST)
            val before = if (s.bmw) ask(DdeValue.EXHAUST)?.takeIf { (celsius) -> celsius.roundToInt() in EXHAUST.real } else null
            if (before != null) found(EXHAUST, before.second) else if (catalyst != null) found(CATALYST, ReadWay.STANDARD)
        }

        private suspend fun oilPressure() {
            val (kpa, way) = ask(DdeValue.OIL_PRESSURE) ?: return
            when {
                kpa.roundToInt() !in OIL_PRESSURE.real -> return
                running -> if (kpa >= LEAST_OIL_KPA) found(OIL_PRESSURE, way)
                OIL_PRESSURE in known -> found(OIL_PRESSURE, way)
                else -> oilPressureOpen = true
            }
        }
    }

    companion object {
        /** So genau müssen zwei Messungen desselben Drucks übereinstimmen. */
        private const val SAME_KPA = 10.0
        /** Weniger hat kein laufender Motor. */
        private const val LEAST_OIL_KPA = 50.0

        /** Bekannt aus einer früheren Lesung oder am Namen zu erkennen. */
        fun maybeBmw(ctx: Context, v: Vehicle) =
            ObdPrefs.method(ctx, v.id) == "bmw" || Regex("\\b(bmw|mini)\\b", RegexOption.IGNORE_CASE).containsMatchIn(v.name)

        /** Für Fahrten und neue Einträge merken. */
        fun remember(ctx: Context, vehicleId: String, r: Result) {
            ObdPrefs.setNotBmw(ctx, vehicleId, !r.bmw)
            ObdPrefs.setWays(ctx, vehicleId, r.ways)
            r.km?.let { ObdReader.remember(ctx, vehicleId, it, r.kmMethod) }
        }
    }
}
