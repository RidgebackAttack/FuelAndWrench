package de.spritbuch.app

import android.content.Context
import android.os.SystemClock
import androidx.annotation.StringRes
import java.util.EnumMap

/** Was die Live-Kachel zeigen kann, in der Reihenfolge der Felder; [engine] = null: die Geschwindigkeit. */
enum class LiveValue(val engine: EngineValue?) {
    OIL(EngineValue.OIL), COOLANT(EngineValue.COOLANT), BOOST(EngineValue.BOOST), RAIL(EngineValue.RAIL), OIL_PRESSURE(EngineValue.OIL_PRESSURE),
    INTAKE(EngineValue.INTAKE), EXHAUST(EngineValue.EXHAUST), CATALYST(EngineValue.CATALYST), BATTERY(EngineValue.BATTERY), RPM(EngineValue.RPM), SPEED(null);

    @get:StringRes
    val label: Int get() = engine?.label ?: R.string.curve_speed

    companion object {
        /** Was die App von [vehicleId] liest. */
        fun available(ctx: Context, vehicleId: String): List<LiveValue> {
            val read = ObdPrefs.available(ctx, vehicleId) - ObdPrefs.unwanted(ctx, vehicleId)
            return entries.filter { it.engine == null || it.engine in read }
        }

        /** In den Einstellungen gewählt; ohne Auswahl die Temperaturen oder, wo es keine Öltemperatur gibt, Kühlmittel und Drehzahl. */
        fun chosen(ctx: Context, vehicleId: String): Set<LiveValue> {
            val available = available(ctx, vehicleId)
            val keys = Prefs(ctx).liveValues
            return available.filter { it.name in keys }
                .ifEmpty { listOf(COOLANT, if (OIL in available) OIL else RPM).filter { it in available } }
                .ifEmpty { listOf(SPEED) }.toSet()
        }
    }
}

/** Merkt sich die letzten Messwerte eines Fahrzeugs und macht daraus die Felder der Live-Kachel. */
class LiveCells(private val ctx: Context) {
    private class Reading(val value: Int, val at: Long)

    private val readings = EnumMap<LiveValue, Reading>(LiveValue::class.java)
    /** Höchster Ladedruck seit dem Motorstart. */
    private var topBoost = 0
    /** Geschwindigkeit in Meilen je Stunde anzeigen. */
    var miles = false

    fun put(value: LiveValue, reading: Int) {
        readings[value] = Reading(reading, SystemClock.elapsedRealtime())
        if (value == LiveValue.BOOST) topBoost = maxOf(topBoost, reading)
    }

    fun engineStarted() { topBoost = 0 }
    fun clear() { readings.clear(); topBoost = 0 }

    fun cells(vehicleId: String): List<LiveTileView.Cell> = LiveValue.chosen(ctx, vehicleId).sorted().map { cell(it, vehicleId) }

    private fun cell(value: LiveValue, vehicleId: String): LiveTileView.Cell {
        val reading = readings[value]?.takeIf { SystemClock.elapsedRealtime() - it.at < STALE_MS }?.value
        val name = ctx.getString(value.label)
        val cell = when {
            reading == null -> LiveTileView.Cell(name, "–")
            value.engine == null -> LiveTileView.Cell(name, RouteSpeed.shown(reading, miles).toString(), speedUnit(miles))
            else -> LiveTileView.Cell(name, number(value.engine, reading), value.engine.unitText())
        }
        return when (value) {
            LiveValue.OIL -> temperature(cell, reading, ObdPrefs.oilLimits(ctx, vehicleId))
            LiveValue.COOLANT -> temperature(cell, reading, ObdPrefs.coolantLimits(ctx, vehicleId))
            LiveValue.BOOST -> cell.copy(
                scale = LiveTileView.Level(part(reading ?: 0, BOOST_SCALE), part(topBoost, BOOST_SCALE)),
                word = reading?.let { ctx.getString(R.string.live_max, "${number(EngineValue.BOOST, topBoost)} ${cell.unit}") },
            )
            LiveValue.BATTERY -> battery(cell, reading, ObdPrefs.batteryLimit(ctx, vehicleId))
            else -> cell
        }
    }

    /** Auf der Kachel höchstens eine Nachkommastelle: Mehr liest beim Fahren niemand. */
    private fun number(value: EngineValue, reading: Int) = value.line(reading, ctx.resources.configuration.locales[0])

    private fun part(value: Int, whole: Int) = (value.toFloat() / whole).coerceIn(0f, 1f)

    private fun temperature(cell: LiveTileView.Cell, t: Int?, limits: TempLimits): LiveTileView.Cell {
        val zone = t?.let(limits::zone)
        val word = when (zone) {
            TempLimits.Zone.COLD -> R.string.live_cold
            TempLimits.Zone.WARM -> R.string.live_warm
            TempLimits.Zone.HOT -> R.string.live_hot
            null -> null
        }
        val (cold, ok, hot) = TempLimits.PARTS
        return cell.copy(
            scale = LiveTileView.Zones(listOf(LiveTileView.COLD to cold, LiveTileView.OK to ok, LiveTileView.BAD to hot), t?.let(limits::position)),
            word = word?.let(ctx::getString), alarm = zone == TempLimits.Zone.HOT,
        )
    }

    /** Unter [limit] rot; darüber heißt es „lädt“, sobald die Lichtmaschine arbeitet. */
    private fun battery(cell: LiveTileView.Cell, reading: Int?, limit: Int): LiveTileView.Cell {
        val low = reading != null && reading < limit
        val word = when {
            reading == null -> null
            low -> R.string.live_low
            reading >= CHARGING -> R.string.live_charging
            else -> R.string.live_fine
        }
        val mark = reading?.let { if (low) LOW_PART * part(it - (limit - 150), 150) else LOW_PART + (1 - LOW_PART) * part(it - limit, FULL_VOLTAGE - limit) }
        return cell.copy(
            scale = LiveTileView.Zones(listOf(LiveTileView.BAD to LOW_PART, LiveTileView.OK to 1 - LOW_PART), mark),
            word = word?.let(ctx::getString), alarm = low,
        )
    }

    private companion object {
        /** Ältere Werte gelten nicht mehr als „live“. */
        const val STALE_MS = 30_000L
        /** Volle Länge des Balkens: 2,5 bar */
        const val BOOST_SCALE = 250
        /** Ab hier lädt die Lichtmaschine, in Hundertstel Volt. */
        const val CHARGING = 1320
        const val FULL_VOLTAGE = 1500
        /** Anteil des roten Bereichs. */
        const val LOW_PART = 0.25f
    }
}
