package de.spritbuch.garage

import de.spritbuch.app.BackupZip
import de.spritbuch.app.SyncData
import de.spritbuch.app.bringBack
import de.spritbuch.app.count
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.IsoFields
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

/** Aufgehobener Stand; [name] = Tag und Änderungszähler. */
@Serializable
data class BackupView(val name: String, val at: Long, val bytes: Long)

/**
 * Nächtliche Sicherung je Konto unter `<dataDir>/backups/<Konto>`, im selben Format wie die Sicherung von Hand. Der
 * Abgleich ersetzt sie nicht: Er verteilt auch ein Versehen auf alle Geräte.
 */
class Backups(private val users: Users, private val records: Records, private val files: FileStore) {
    private val log = LoggerFactory.getLogger("sicherung")
    private var lastRun: LocalDate? = null

    private fun all(userId: String): List<File> = files.backupDir(userId).listFiles { f -> NAME.matches(f.nameWithoutExtension) && f.extension == "zip" }.orEmpty().sortedByDescending { it.lastModified() }

    fun list(userId: String) = all(userId).map { BackupView(it.nameWithoutExtension, it.lastModified(), it.length()) }

    fun file(userId: String, name: String): File =
        requireNotNull(all(userId).firstOrNull { it.nameWithoutExtension == name }) { "Diesen Stand gibt es nicht mehr." }

    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) = scope.launch {
        while (isActive) {
            runCatching { tick(LocalDateTime.now()) }.onFailure { log.error("Nächtliche Sicherung fehlgeschlagen", it) }
            delay(CHECK_MS)
        }
    }

    /** Einmal je Nacht; war der Server aus, gleich nach dem Start. */
    fun tick(now: LocalDateTime) {
        if (now.hour < HOUR || lastRun == now.toLocalDate()) return
        lastRun = now.toLocalDate()
        for (u in users.all()) runCatching { save(u, now.toLocalDate()) }.onFailure { log.error("Sicherung für ${u.name} fehlgeschlagen", it) }
    }

    /** Stand sichern, falls sich seit dem letzten etwas geändert hat, und überzählige entfernen. */
    fun save(u: User, today: LocalDate = LocalDate.now()) {
        val seq = records.seq(u.id)
        val have = all(u.id)
        if (seq == 0L || have.any { it.nameWithoutExtension.substringAfter('_') == "$seq" }) return
        val dir = files.backupDir(u.id).apply { mkdirs() }
        val need = (have.firstOrNull()?.length() ?: 0) * 2 + SPARE_BYTES
        if (dir.usableSpace < need) return log.warn("Keine Sicherung für ${u.name}: zu wenig Platz im Datenordner")
        val tmp = File(dir, ".neu.tmp")
        val count = tmp.outputStream().buffered().use { BackupZip.write(it, records.all(u.id)) { d, name -> files.file(u.id, d, name) } }
        val f = File(dir, "${today}_$seq.zip")
        check(tmp.renameTo(f)) { "Sicherung konnte nicht abgelegt werden" }
        log.info("Sicherung für ${u.name}: ${f.length() / 1024} KB, $count Dateien")
        val dates = all(u.id).associateWith { LocalDate.parse(it.name.substringBefore('_')) }
        dates.filterValues { it in expired(dates.values.toSet(), today) }.keys.forEach { it.delete() }
    }

    /** Einträge eines Stands zurückholen; der jetzige wird vorher gesichert. Liefert die Zahl der Einträge. */
    fun bringBack(u: User, name: String): Int {
        val f = file(u.id, name)
        save(u)
        val data: SyncData = requireNotNull(f.inputStream().use { input ->
            BackupZip.read(input) { dir, n, content -> if (!files.file(u.id, dir, n).exists()) files.write(u.id, dir, n, content.readBytes()) }
        }) { "Diese Sicherung lässt sich nicht lesen." }
        val back = bringBack(data, records.all(u.id), System.currentTimeMillis())
        if (back.count() > 0) records.save(u.id, back)
        log.info("${u.name} hat den Stand $name zurückgeholt: ${back.count()} Einträge")
        return back.count()
    }

    companion object {
        private val NAME = Regex("""\d{4}-\d{2}-\d{2}_\d+""")
        private const val HOUR = 3
        private const val CHECK_MS = 10 * 60_000L
        private const val SPARE_BYTES = 200_000_000L
        private const val DAYS = 7
        private const val WEEKS = 5

        /** Aufgehoben werden die letzten sieben Tage, davor je Woche der jüngste Stand, insgesamt fünf Wochen. */
        fun expired(dates: Set<LocalDate>, today: LocalDate): Set<LocalDate> {
            val recent = dates.filter { it > today.minusDays(DAYS.toLong()) }
            val weekly = dates.filter { it !in recent && it > today.minusWeeks(WEEKS.toLong()) }
                .groupBy { it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }.map { (_, days) -> days.max() }
            return dates - recent.toSet() - weekly.toSet()
        }
    }
}
