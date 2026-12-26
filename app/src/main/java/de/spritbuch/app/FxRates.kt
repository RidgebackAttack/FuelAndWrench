package de.spritbuch.app

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Wechselkurse für Betankungen im Ausland: Referenzkurse der Europäischen Zentralbank (kostenlos, ohne
 * Anmeldung). Abgefragt wird nur, wenn eine Fremdwährung gewählt ist – übertragen werden nur Währung
 * und Datum, keine persönlichen Daten. Der Kurs lässt sich jederzeit von Hand ändern.
 */
object Fx {
    private val http = Http.short

    /** Auswahl für eine Betankung: Fahrzeugwährung zuerst, dann die übrigen europäischen. */
    fun choices(v: Vehicle?): List<String> {
        val own = EcbRates.code(Units.cur(v))
        return listOf(own) + Options.currencies.filter { it != own }
    }

    /** Kurs „Einheiten je 1 EUR“ für den Tag (bzw. den letzten Bankarbeitstag davor). */
    private suspend fun perEuro(ctx: Context, code: String, ts: Long): Pair<Double, String>? {
        if (code == "EUR") return 1.0 to EcbRates.day(ts)
        val sp = ctx.applicationContext.getSharedPreferences("spritbuch", Context.MODE_PRIVATE)
        val key = "fx_${code}_${EcbRates.day(ts)}"
        sp.getString(key, null)?.split('|')?.let { p -> p[0].toDoubleOrNull()?.let { return it to p.getOrElse(1) { EcbRates.day(ts) } } }
        val res = withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(EcbRates.url(code, ts)).header("Accept", "text/csv").build()).execute().use { r ->
                if (!r.isSuccessful) null else r.body.string()
            }
        } ?: return null
        val found = EcbRates.parse(res) ?: return null
        sp.edit { putString(key, "${found.first}|${found.second}") }
        return found
    }

    /**
     * Kurs „Fremdwährung je 1 Fahrzeugwährung“ (z. B. 7,46 DKK je 1 €) und das Datum des Referenzkurses.
     * Über den Euro umgerechnet, falls das Fahrzeug nicht in Euro geführt wird.
     */
    suspend fun rate(ctx: Context, foreign: String, vehicleCur: String, ts: Long): Pair<Double, String>? {
        val f = perEuro(ctx, foreign, ts) ?: return null
        val v = perEuro(ctx, EcbRates.code(vehicleCur), ts) ?: return null
        return f.first / v.first to f.second
    }
}
