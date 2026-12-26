package de.spritbuch.app

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Datei als Ganzes schreiben: Wird die App dabei beendet oder der Strom abgeschaltet, bleibt der alte Inhalt stehen
 * statt einer halben Datei.
 */
fun File.writeSafely(data: ByteArray) = writeSafely { it.write(data) }

fun File.writeSafely(write: (OutputStream) -> Unit) {
    parentFile?.mkdirs()
    val tmp = File(parentFile, "$name.tmp")
    try {
        FileOutputStream(tmp).use { write(it); it.fd.sync() }
    } catch (e: Exception) {
        tmp.delete()
        throw e
    }
    if (!tmp.renameTo(this)) { delete(); if (!tmp.renameTo(this)) throw IOException("$name nicht geschrieben") }
}

/** „VL 5,0 → 7,5 mm · …“ in der Sprache der App. */
fun TreadCodec.summary(s: String): String = parse(s).entries.joinToString(" · ") { (k, t) ->
    val o = t.old?.fmt(1)
    val n = t.new?.fmt(1)
    lbl(k) + " " + when {
        o != null && n != null -> "$o → $n mm"
        n != null -> "$n mm"
        else -> str(R.string.tread_old_only, o ?: "")
    }
}

/**
 * Statistik je Fahrzeug zwischenspeichern: Ändert sich nur ein Fahrzeug, rechnet die Liste nicht alle neu.
 * Der Fingerabdruck ändert sich, sobald eine Betankung dazukommt, geändert oder gelöscht wird.
 */
object StatsCache {
    private val cache = HashMap<String, Pair<Long, Stats>>()

    private fun fingerprint(refuels: List<Refuel>, battery: Double?): Long {
        var h = refuels.size.toLong() * 31 + (battery?.hashCode() ?: 0)
        for (r in refuels) h = h * 31 + r.id.hashCode() + r.updatedAt + if (r.deleted) 1 else 0
        return h
    }

    fun get(vehicleId: String, refuels: List<Refuel>, battery: Double?): Stats {
        val fp = fingerprint(refuels, battery)
        synchronized(cache) { cache[vehicleId]?.let { if (it.first == fp) return it.second } }
        val s = computeStats(refuels, battery)
        synchronized(cache) { cache[vehicleId] = fp to s }
        return s
    }
}
