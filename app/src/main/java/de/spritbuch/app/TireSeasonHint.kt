package de.spritbuch.app

import android.content.Context
import androidx.core.content.edit

// Hinweis auf den fälligen Radwechsel in der App; wann er fällig ist, entscheidet [TireSeason] (gemeinsam mit Garage).

private fun prefs(ctx: Context) = ctx.getSharedPreferences("tire_season", Context.MODE_PRIVATE)

suspend fun TireSeason.due(ctx: Context, v: Vehicle): TireSeason.Due? {
    if (v.deleted || v.archived || !Registration.isActive(v)) return null
    if (!Prefs(ctx).showTires) return null
    val repo = ctx.repo
    val d = decide(repo.db.tireSets().forVehicle(v.id), repo.mountedTireSetId(v.id)) ?: return null
    return if (v.tireSeasonDone == d.period) null else d
}

/** Am Fahrzeug speichern, damit es über den Sync auf allen Geräten gilt. */
suspend fun TireSeason.markDone(ctx: Context, vehicleId: String, d: TireSeason.Due) {
    val repo = ctx.repo
    val v = repo.getVehicle(vehicleId) ?: return
    repo.saveVehicle(v.copy(tireSeasonDone = d.period))
}

/** Einmal pro Saison benachrichtigen (aus dem täglichen Hintergrundjob bzw. nach dem Sync). */
suspend fun TireSeason.notifyIfDue(ctx: Context, v: Vehicle) {
    if (!Prefs(ctx).shows(v.id)) return
    val d = due(ctx, v) ?: return
    val key = "notified_${v.id}_${d.period}"
    if (prefs(ctx).getBoolean(key, false)) return
    prefs(ctx).edit { putBoolean(key, true) }
    Notifications.show(ctx, ("tires" + v.id).hashCode(), v.name, text(d))
}

fun TireSeason.text(d: TireSeason.Due) = str(if (d.target == TireSeason.WINTER) R.string.tires_due_winter else R.string.tires_due_summer)
