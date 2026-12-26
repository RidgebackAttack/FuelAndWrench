package de.spritbuch.app

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import kotlin.math.roundToInt

/**
 * Zählstand für Fahrzeuge, die ihren Kilometerstand nicht herausgeben: echter Ausgangswert (letzte Eingabe beim
 * Tanken) plus aus der Geschwindigkeit summierte Strecke mal gelerntem Abgleich. Reine Rechnung, gut testbar.
 */
data class KmCount(
    /** Letzter echter Stand (km) und wann er galt. */
    val baseKm: Int = 0,
    val baseAt: Long = 0L,
    /** Seitdem gezählte Strecke in Metern (roh, ohne Abgleich). */
    val meters: Double = 0.0,
    /** Zuletzt gezählt (für die Frage, ob eine neue Eingabe nach der letzten Fahrt lag). */
    val countedAt: Long = 0L,
    /** Gelernter Abgleich: echte Strecke ÷ gezählte Strecke. */
    val factor: Double = 1.0,
    /** Zuletzt weitergegebener Zählstand – taucht er als Fahrzeugstand wieder auf, ist das keine neue Eingabe. */
    val delivered: Int = 0,
) {
    val estimate: Int get() = baseKm + (meters / 1000.0 * factor).roundToInt()

    /** Geschwindigkeit [kmh] über [ms] Millisekunden aufsummieren. */
    fun add(kmh: Int, ms: Long, now: Long): KmCount = copy(meters = meters + kmh / 3.6 * ms / 1000.0, countedAt = now)

    /**
     * Neuer echter Stand [km] von [at]. Lag er nach der letzten Zählung, ist die gezählte Strecke genau die Strecke
     * seit dem alten Ausgangswert – daraus wird der Abgleich gelernt (behutsam, in Grenzen). Sonst nur neu ansetzen.
     */
    fun rebase(km: Int, at: Long): KmCount {
        if (at <= baseAt) return this
        val real = km - baseKm
        val counted = meters / 1000.0
        val learn = baseAt > 0 && at >= countedAt && real >= MIN_LEARN_KM && counted >= MIN_LEARN_KM / 2
        val f = if (learn) ((factor + real / counted) / 2).coerceIn(0.8, 1.2) else factor
        return KmCount(km, at, 0.0, at, f, delivered)
    }

    companion object {
        /** Erst ab dieser Strecke wird der Abgleich gelernt – kurze Strecken sind zu ungenau. */
        const val MIN_LEARN_KM = 50
        /** Längere Lücken zwischen zwei Messungen nicht überbrücken (Verbindung weg). */
        const val MAX_STEP_MS = 3_000L
    }
}

/** Zählstand je Fahrzeug auf dem Gerät (nicht synchronisiert – synchronisiert wird der daraus übernommene Stand). */
object KmCounter {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("kmcount", Context.MODE_PRIVATE)

    fun get(ctx: Context, vehicleId: String): KmCount = sp(ctx).run {
        KmCount(getInt("base.$vehicleId", 0), getLong("baseAt.$vehicleId", 0L), getFloat("m.$vehicleId", 0f).toDouble(),
            getLong("at.$vehicleId", 0L), getFloat("f.$vehicleId", 1f).toDouble(), getInt("d.$vehicleId", 0))
    }

    fun put(ctx: Context, vehicleId: String, c: KmCount) = sp(ctx).edit {
        putInt("base.$vehicleId", c.baseKm)
        putLong("baseAt.$vehicleId", c.baseAt)
        putFloat("m.$vehicleId", c.meters.toFloat())
        putLong("at.$vehicleId", c.countedAt)
        putFloat("f.$vehicleId", c.factor.toFloat())
        putInt("d.$vehicleId", c.delivered)
    }

    /** Zählstand, sofern es einen Ausgangswert gibt. */
    fun estimate(ctx: Context, vehicleId: String): Int? = get(ctx, vehicleId).takeIf { it.baseAt > 0 }?.estimate

    /**
     * Neueste echte Eingabe als Ausgangswert übernehmen: Betankung oder von Hand eingetragener Fahrzeugstand (der
     * eigene weitergegebene Zählstand zählt nicht). Gibt es noch keinen Ausgangswert, gilt der aktuelle Fahrzeugstand.
     * Beim Einschalten des Mitzählens und vor jeder Fahrt.
     */
    suspend fun rebase(ctx: Context, vehicleId: String) {
        val v = ctx.repo.db.vehicles().get(vehicleId) ?: return
        fun km(unit: Int) = (unit * Units.distFactorToKm(v.distanceUnit)).roundToInt()
        val old = get(ctx, vehicleId)
        val refuel = ctx.repo.db.refuels().last(vehicleId)?.takeIf { it.odometer > 0 }?.let { km(it.odometer) to it.timestamp }
        val manual = v.manualOdometer.takeIf { it > 0 && km(it) != old.delivered }?.let { km(it) to v.odoUpdatedAt }
        var new = listOfNotNull(refuel, manual).sortedBy { it.second }.fold(old) { c, (k, at) -> c.rebase(k, at) }
        if (new.baseAt == 0L) ctx.repo.currentOdometer(vehicleId).takeIf { it > 0 }?.let { new = new.rebase(km(it), System.currentTimeMillis()) }
        if (new != old) {
            put(ctx, vehicleId, new)
            DebugLog.info("Kilometer mitzählen: Ausgangswert ${new.baseKm} km, Abgleich %.3f".format(new.factor))
        }
    }
}

/** Zählt während einer Fahrt mit, was die gelesene Geschwindigkeit ergibt. */
class DriveCounter(private val ctx: Context) {
    private var count = KmCount()
    private var metersAtStart = 0.0
    private var lastSpeedAt = 0L

    /** Fahrtbeginn: neuesten echten Stand übernehmen, Zählung fortsetzen. */
    suspend fun start(vehicleId: String) {
        KmCounter.rebase(ctx, vehicleId)
        count = KmCounter.get(ctx, vehicleId)
        metersAtStart = count.meters
        lastSpeedAt = 0L
    }

    /** Strecke seit der letzten Messung aufsummieren; [kmh] = null: keine Antwort. */
    fun add(kmh: Int?) {
        val at = SystemClock.elapsedRealtime()
        if (kmh != null && lastSpeedAt > 0) count = count.add(kmh, minOf(at - lastSpeedAt, KmCount.MAX_STEP_MS), now())
        lastSpeedAt = if (kmh != null) at else 0L
    }

    /** Fahrtende: Fehlte die Geschwindigkeit großteils, zählt die GPS-Strecke der Fahrt. */
    fun end(gpsMeters: Double) {
        if (gpsMeters <= 1000 || count.meters - metersAtStart >= gpsMeters / 2) return
        DebugLog.info("Kilometer mitzählen: Geschwindigkeit lückenhaft – GPS-Strecke übernommen")
        count = count.copy(meters = metersAtStart + gpsMeters, countedAt = now())
    }

    /** Zählstand sichern; liefert den Stand zum Weitergeben, null ohne Ausgangswert. */
    fun deliver(vehicleId: String): Int? {
        if (count.baseAt > 0) count = count.copy(delivered = count.estimate)
        KmCounter.put(ctx, vehicleId, count)
        return count.estimate.takeIf { count.baseAt > 0 }
    }
}
