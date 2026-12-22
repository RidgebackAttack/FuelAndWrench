package de.spritbuch.garage.export

import de.spritbuch.app.SafeName
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.Vehicle
import de.spritbuch.garage.DocumentView
import java.io.File
import java.time.ZoneId

/** Dateiformat eines Exports; [ext] ist zugleich die Dateiendung. */
enum class Format(val ext: String, val mime: String) {
    PDF("pdf", "application/pdf"),
    ODT("odt", OpenDocument.TEXT),
    ODS("ods", OpenDocument.SHEET),
    DOCX("docx", Office.WORD),
    XLSX("xlsx", Office.EXCEL),
    CSV("csv", "text/csv"),
    GPX("gpx", "application/gpx+xml"),
    ZIP("zip", "application/zip");

    companion object {
        fun of(ext: String): Format? = entries.firstOrNull { it.ext == ext }
    }
}

class ExportFile(val name: String, val mime: String, val data: ByteArray)

/** Erzeugt die Datei zu einem Export. [file] liefert eine Datei des Nutzers aus Ordner und Name (muss nicht existieren). */
class Exporter(private val reports: Reports, private val zone: ZoneId, private val year: Int?, private val file: (String, String) -> File) {

    fun vehicle(content: Content, v: Vehicle, format: Format): ExportFile {
        if (format == Format.GPX) return routes(v)
        val photo = v.images().firstOrNull()?.let { file(SyncFiles.PHOTOS, SyncFiles.photoName(v.id, it.version)) }?.takeIf { it.isFile }
        return write(reports.report(content, v, photo), format)
    }

    fun overview(format: Format): ExportFile = write(reports.overview(), format)

    /** Originaldateien der Dokumente, benannt nach Dokument und Datum statt nach der internen Kennung. */
    fun documents(v: Vehicle, documents: List<DocumentView>): ExportFile {
        val zip = Archive()
        val used = mutableSetOf<String>()
        documents.forEach { d ->
            val date = d.date?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() + " " }.orEmpty()
            val pages = d.pages.filter { it.available }
            pages.forEachIndexed { i, p ->
                val base = date + d.title.replace(Regex("""[^\p{L}\p{N} _.-]+"""), "-") + if (pages.size > 1) " Seite ${i + 1}" else ""
                val ext = "." + p.name.substringAfterLast('.', "bin")
                val name = generateSequence(1) { it + 1 }.map { base + (if (it == 1) "" else " ($it)") + ext }.first(used::add)
                zip.add(name, file(SyncFiles.ATTACHMENTS, p.name).readBytes())
            }
        }
        require(used.isNotEmpty()) { "Für dieses Fahrzeug liegen keine Dateien in Garage." }
        return ExportFile(fileName(v.name, "Dokumente", "zip"), Format.ZIP.mime, zip.finish())
    }

    private fun write(r: Report, format: Format): ExportFile {
        val several = format == Format.CSV && r.sections.size > 1
        val data = when (format) {
            Format.PDF -> Pdf.write(r)
            Format.ODT -> OpenDocument.text(r)
            Format.ODS -> OpenDocument.sheet(r)
            Format.DOCX -> Office.word(r)
            Format.XLSX -> Office.excel(r)
            // CSV kennt keine Blätter: mehrere Abschnitte kommen als einzelne Dateien in ein ZIP
            Format.CSV -> if (!several) Plain.csv(r, r.sections.first()).toByteArray()
                else Archive().apply { sheetNames(r.sections).zip(r.sections).forEach { (name, s) -> add("$name.csv", Plain.csv(r, s)) } }.finish()
            Format.GPX, Format.ZIP -> throw IllegalArgumentException("Dieses Format gibt es hier nicht.")
        }
        return ExportFile(fileName(r.subject, r.title, if (several) "zip" else format.ext), if (several) Format.ZIP.mime else format.mime, data)
    }

    private fun routes(v: Vehicle): ExportFile {
        val trips = reports.trips(v).mapNotNull { t ->
            val poly = file(SyncFiles.ROUTES, SyncFiles.routeName(t.id)).takeIf { it.isFile } ?: return@mapNotNull null
            val times = file(SyncFiles.ROUTES, SyncFiles.routeTimeName(t.id)).takeIf { it.isFile }
            (t to Plain.route(poly.readText(), times?.readText())).takeIf { it.second.size > 1 }
        }
        require(trips.isNotEmpty()) { "Im gewählten Zeitraum gibt es keine aufgezeichneten Strecken." }
        return ExportFile(fileName(v.name, "Strecken", "gpx"), Format.GPX.mime, Plain.gpx(trips).toByteArray())
    }

    private fun fileName(subject: String, title: String, ext: String) =
        listOfNotNull(SafeName.forFile(subject), title.replace(' ', '-'), year?.toString()).joinToString("-") + ".$ext"
}
