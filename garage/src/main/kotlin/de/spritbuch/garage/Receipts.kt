package de.spritbuch.garage

import de.spritbuch.app.ELECTRIC
import de.spritbuch.app.EcbRates
import de.spritbuch.app.Options
import de.spritbuch.app.ReceiptParser
import de.spritbuch.app.Vehicle
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread

/** Vom Bon gelesene Angaben; [date] als „JJJJ-MM-TT“, [numbers]: alle Zahlen zum Zuordnen von Hand. */
@Serializable
data class ReceiptView(
    val amount: Double?, val price: Double?, val total: Double?, val date: String?, val fuelType: String?,
    val station: String?, val address: String?, val currency: String?, val numbers: List<Double>,
)

@Serializable
data class RateView(val rate: Double, val date: String)

/** Texterkennung auf dem eigenen Server (Tesseract mit den Sprachmodellen der App); das Foto wird nicht gespeichert. */
object Ocr {
    private const val LANGS = "deu+dan"
    private const val TIMEOUT_S = 60L
    private val mutex = Mutex()

    /** Ist Tesseract da? Im Docker-Image ja; sonst fehlt der Knopf in der Oberfläche. */
    val available: Boolean by lazy {
        runCatching { ProcessBuilder("tesseract", "--version").redirectErrorStream(true).start().let { p -> p.inputStream.readBytes(); p.waitFor() == 0 } }.getOrDefault(false)
    }

    /** Digitaler Bon: Text direkt aus dem PDF; besteht es nur aus Bildern, werden die ersten Seiten erkannt. */
    suspend fun readPdf(pdf: ByteArray): String {
        val pages = withContext(Dispatchers.IO) {
            val doc = try { Loader.loadPDF(pdf) } catch (e: java.io.IOException) { throw IllegalArgumentException("Das PDF lässt sich nicht lesen.") }
            doc.use {
                val text = PDFTextStripper().apply { sortByPosition = true }.getText(it)
                if (text.any(Char::isDigit)) return@withContext text to emptyList<BufferedImage>()
                val r = PDFRenderer(it)
                "" to (0 until minOf(it.numberOfPages, 3)).map { i -> r.renderImageWithDPI(i, 200f) }
            }
        }
        return pages.first.ifEmpty { pages.second.map { read(ByteArrayOutputStream().also { o -> ImageIO.write(it, "png", o) }.toByteArray()) }.joinToString("\n") }
    }

    suspend fun read(image: ByteArray): String = mutex.withLock { withContext(Dispatchers.IO) { run(prepare(image)) } }

    private fun run(img: BufferedImage): String {
        val p = ProcessBuilder("tesseract", "stdin", "stdout", "-l", LANGS, "--psm", "3").redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { environment()["OMP_THREAD_LIMIT"] = "2" }.start()
        var text = ""
        val reader = thread { text = p.inputStream.bufferedReader().readText() }
        runCatching { p.outputStream.use { ImageIO.write(img, "png", it) } }
        if (!p.waitFor(TIMEOUT_S, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            throw IllegalArgumentException("Die Texterkennung hat zu lange gedauert – bitte nur den Bon markieren.")
        }
        reader.join()
        require(p.exitValue() == 0) { "Die Texterkennung ist fehlgeschlagen." }
        return text
    }

    /** Wie in der App: Graustufen, kleine Schrift vergrößern, Kontrast strecken (blasses Thermopapier). */
    fun prepare(image: ByteArray): BufferedImage {
        val src = requireNotNull(ImageIO.read(ByteArrayInputStream(image))) { "Das Foto lässt sich nicht lesen." }
        val scale = (1200.0 / maxOf(src.width, src.height)).coerceAtLeast(1.0)
        val out = BufferedImage((src.width * scale).toInt(), (src.height * scale).toInt(), BufferedImage.TYPE_BYTE_GRAY)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(src, 0, 0, out.width, out.height, Color.WHITE, null)
            dispose()
        }
        val px = out.raster.getSamples(0, 0, out.width, out.height, 0, null as IntArray?)
        val hist = IntArray(256).also { h -> px.forEach { h[it]++ } }
        fun percentile(q: Double): Int {
            var sum = 0
            return hist.indices.first { sum += hist[it]; sum >= px.size * q }
        }
        val lo = percentile(0.02)
        val hi = percentile(0.98)
        if (hi - lo in 10..240) {
            for (i in px.indices) px[i] = ((px[i] - lo) * 255 / (hi - lo)).coerceIn(0, 255)
            out.raster.setSamples(0, 0, out.width, out.height, 0, px)
        }
        return out
    }
}

fun readReceipt(text: String, v: Vehicle, ownStations: List<String>): ReceiptView {
    val r = ReceiptParser.parse(text, ownStations = ownStations)
    val allowed = Options.fuelsFor(v) + if (v.isPlugInHybrid) listOf(ELECTRIC) else emptyList()
    return ReceiptView(
        r.amount, r.pricePerUnit, r.total, r.date?.let { (y, m, d) -> "%04d-%02d-%02d".format(y, m, d) },
        // Sorte nur, wenn sie zum Fahrzeug passt
        r.fuelType?.takeIf { it in allowed }, r.station, r.address, ReceiptParser.currency(text), ReceiptParser.numbers(text, 16).map { it.second },
    )
}

/** Referenzkurse der EZB, je Währung und Tag nur einmal abgefragt. Übertragen werden nur Währung und Datum. */
object Rates {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()
    private val known = ConcurrentHashMap<String, Pair<Double, String>>()

    private fun perEuro(code: String, ts: Long): Pair<Double, String>? {
        if (code == "EUR") return 1.0 to EcbRates.day(ts)
        return known["$code|${EcbRates.day(ts)}"] ?: run {
            val req = HttpRequest.newBuilder(URI(EcbRates.url(code, ts))).header("Accept", "text/csv").timeout(Duration.ofSeconds(15)).build()
            val res = http.send(req, HttpResponse.BodyHandlers.ofString())
            (if (res.statusCode() == 200) EcbRates.parse(res.body()) else null)?.also { known["$code|${EcbRates.day(ts)}"] = it }
        }
    }

    /** [foreign] je 1 [own], über den Euro umgerechnet; null = kein Kurs zu bekommen. */
    fun of(foreign: String, own: String, ts: Long): RateView? {
        require(foreign in Options.currencies) { "Unbekannte Währung." }
        val f = perEuro(foreign, ts) ?: return null
        val o = perEuro(EcbRates.code(own).also { require(it.length == 3 && it.all(Char::isLetter)) { "Unbekannte Währung." } }, ts) ?: return null
        return RateView(f.first / o.first, f.second)
    }
}

fun Route.receiptApi(g: Garage) {
    post("/receipt/{vehicle}") {
        val u = call.webUser(g)
        val (data, image) = withContext(Dispatchers.IO) { g.records.all(u.id) to call.upload() }
        val pdf = fileType(image) == "pdf"
        val v = Fleet(data).vehicle(call.parameters["vehicle"].orEmpty())
        call.respond(readReceipt(if (pdf) Ocr.readPdf(image) else Ocr.read(image), v, data.refuels.filter { !it.deleted }.map { it.stationBrand }.distinct()))
    }
    get("/rate") {
        call.webUser(g)
        val q = call.request.queryParameters
        val r = withContext(Dispatchers.IO) {
            try { Rates.of(q["of"].orEmpty(), q["own"].orEmpty(), minOf(q["at"]?.toLongOrNull() ?: 0, System.currentTimeMillis())) }
            catch (e: java.io.IOException) { null }
        }
        if (r == null) call.respond(HttpStatusCode.BadGateway, Message(false, "Der Kurs ist gerade nicht abrufbar – bitte von Hand eintragen.")) else call.respond(r)
    }
}
