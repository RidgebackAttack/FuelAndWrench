package de.spritbuch.app

import android.content.Context

/** Prüft, welche Werte ein Fahrzeug herausgibt und auf welchem Weg – mit denselben Abfragen wie bei der Fahrt ([ObdSession]). */
class VehicleCheck(private val elm: Elm327, private val log: (String) -> Unit, private val progress: (Float) -> Unit) {
    enum class Way { STANDARD, BMW }

    /** [text]: gelesener Wert; null = gibt das Fahrzeug nicht heraus. */
    class Row(val name: Int, val text: String?, val way: Way = Way.STANDARD)

    /** Ergebnis; [km] in Kilometern. */
    class Result(val rows: List<Row>, val bmw: Boolean, val km: Int?, val kmMethod: String, val oilWay: String)

    /** null = Das Fahrzeug antwortet nicht. [maybeBmw]: gilt, wenn das Fahrzeug seine FIN nicht nennt. */
    suspend fun run(v: Vehicle, maybeBmw: Boolean): Result? {
        elm.trace = log
        val s = ObdSession(elm, bmw = false, method = "", oilWay = "")
        val rpm = s.rpm() ?: return null
        for (c in listOf("ATI", "AT@1", "ATRV")) elm.cmd(c)
        log("Genormte Werte: " + supported().joinToString(" ") { "%02X".format(it) })
        progress(0.3f)
        val speed = s.speed()
        val coolant = s.coolant()
        val vin = s.vin()
        s.bmw = v.vehicleType != "Motorrad" && (vin?.let(ObdParse::isBmw) ?: maybeBmw)
        log("Marke: " + (if (s.bmw) "BMW" else "andere") + if (vin == null) " (FIN nicht lesbar)" else "")
        progress(0.5f)
        val oil = s.findOil()
        log("Weg zur Öltemperatur: " + s.oilWay.ifEmpty { "keiner" })
        progress(0.8f)
        val km = s.km()
        fun celsius(t: Int?) = t?.let { "$it °C" }
        return Result(
            listOf(
                Row(R.string.curve_rpm, "%,d %s".format(rpm, str(R.string.curve_rpm_unit))),
                Row(R.string.vehicle_check_speed, speed?.let { "$it km/h" }),
                Row(R.string.vehicle_check_coolant, celsius(coolant)),
                Row(R.string.vehicle_check_oil, celsius(oil), if (s.oilWay == ObdSession.OIL_STANDARD) Way.STANDARD else Way.BMW),
                Row(R.string.obd_km_mode, km?.toUnitOf(v)?.dist(v.distanceUnit), if (s.method == "bmw") Way.BMW else Way.STANDARD),
            ),
            s.bmw, km, s.method, s.oilWay,
        )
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

    companion object {
        /** Bekannt aus einer früheren Lesung oder am Namen zu erkennen. */
        fun maybeBmw(ctx: Context, v: Vehicle) =
            ObdPrefs.method(ctx, v.id) == "bmw" || Regex("\\b(bmw|mini)\\b", RegexOption.IGNORE_CASE).containsMatchIn(v.name)

        /** Für Fahrten und neue Einträge merken. */
        fun remember(ctx: Context, vehicleId: String, r: Result) {
            ObdPrefs.setNotBmw(ctx, vehicleId, !r.bmw)
            ObdPrefs.setOilWay(ctx, vehicleId, r.oilWay)
            r.km?.let { ObdReader.remember(ctx, vehicleId, it, r.kmMethod) }
        }
    }
}
