package de.spritbuch.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bon zum Betankungsformular lesen: Foto, QR-Code oder geteilte Datei → Text → Vorschlag zur Bestätigung ([review]). */
@Stable
class ReceiptScan(private val ctx: Context, private val scope: CoroutineScope, private val form: RefuelForm, private val vehicle: () -> Vehicle?) {
    var running by mutableStateOf(false)
        private set
    /** Hinweis unter den Knöpfen: Fehler oder was als Nächstes zu tun ist. */
    var info by mutableStateOf<String?>(null)
    /** Gelesene Werte, die noch zu bestätigen sind. */
    var review by mutableStateOf<ScanReview?>(null)
    /** Fotografierter Bon; nur bei ihm lässt sich der Bereich eingrenzen. */
    var photo by mutableStateOf<Bitmap?>(null)
        private set
    /** Der Bereich wird gerade eingegrenzt. */
    var cropping by mutableStateOf(false)
    /** Originalfoto: beim Eingrenzen wird der Ausschnitt in voller Auflösung daraus gelesen. */
    private var original: Uri? = null

    /** Lesen mit Fortschrittsanzeige; Fehler erscheinen unter den Knöpfen. */
    private fun read(block: suspend () -> Unit) {
        scope.launch {
            running = true
            info = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                DebugLog.error("Bon lesen fehlgeschlagen", e)
                info = str(R.string.ocr_failed) + (e.message?.let { " ($it)" } ?: "")
            } finally {
                running = false
            }
        }
    }

    /** Foto: erst selbst auf dem ganzen Bild versuchen; eingrenzen nur, wenn das Ergebnis nicht stimmt. */
    fun fromPhoto(uri: Uri) = read {
        val bmp = withContext(Dispatchers.IO) { Ocr.load(ctx, uri, 2000) }
        photo = bmp
        original = uri
        show(Ocr.recognize(ctx, bmp, WHOLE))
    }

    /** Ausschnitt lesen – aus dem Original statt aus dem verkleinerten Bild: ein kleiner Bon im Foto wird so scharf erkannt. */
    fun fromCrop(area: RectF) {
        cropping = false
        val bmp = photo ?: return
        read {
            val region = original?.let { src ->
                runCatching { withContext(Dispatchers.IO) { Ocr.loadRegion(ctx, src, area, 2400) } }
                    .onFailure { DebugLog.error("Ausschnitt laden fehlgeschlagen", it) }.getOrNull()
            }
            show(if (region != null) Ocr.recognize(ctx, region, WHOLE) else Ocr.recognize(ctx, bmp, area))
        }
    }

    fun fromQr(code: String) {
        val url = ReceiptLink.url(code)
        if (url != null) fetch(url) else info = str(if (ReceiptLink.isFiscal(code)) R.string.qr_fiscal else R.string.qr_no_link)
    }

    /** Digitaler Bon: abrufen, lesen, anhängen; sonst über das Browserfenster, zuletzt über „Teilen“. */
    private fun fetch(url: String) = read {
        photo = null
        val name = DigitalReceipt.fetch(ctx, url)
        // Nur ein PDF mit Menge oder Betrag ist der Bon (auf der Seite kann auch anderes verlinkt sein)
        if (name != null && show(DigitalReceipt.text(ctx, name), needValues = true)) form.attachments += name
        else {
            name?.let { AttachmentStore.file(ctx, it).delete() }
            form.receiptLink = url
        }
    }

    /** Fertige Datei – aus dem Browserfenster oder mit der App geteilt: anhängen und lesen. */
    fun fromFile(name: String, text: String = "") {
        form.receiptLink = null
        photo = null
        form.attachments += name
        read { show(text.ifBlank { DigitalReceipt.text(ctx, name) }) }
    }

    /** Erkannten Text auswerten und zur Bestätigung vorlegen. [needValues]: nur, wenn Menge oder Betrag darin steht. */
    private suspend fun show(text: String, needValues: Boolean = false): Boolean {
        // Eigene Betreiber (aus früheren Betankungen) mit durchsuchen
        val r = ReceiptParser.parse(text, ownStations = ctx.repo.db.refuels().usedBrands())
        if (needValues && r.amount == null && r.total == null) return false
        val values = buildMap {
            r.amount?.let { put(ScanTarget.AMOUNT, it) }
            r.pricePerUnit?.let { put(ScanTarget.PRICE, it) }
            r.total?.let { put(ScanTarget.TOTAL, it) }
        }
        form.scanCurrency = ReceiptParser.currency(text)
        form.scanStation = r.station
        form.scanAddress = r.address
        review = ScanReview(values, r.fuelType?.takeIf(::fits), r.date, ReceiptParser.numbers(text))
        return true
    }

    /** Passt die Sorte vom Bon zum Fahrzeug? */
    private fun fits(fuel: String): Boolean {
        fun diesel(s: String) = s.contains("Diesel") || s == "HVO100"
        val v = vehicle()
        val own = v?.defaultFuelType ?: form.fuelType
        return when {
            fuel == ELECTRIC -> v?.charges != false
            v?.isElectric == true -> false
            else -> own.isBlank() || own == ELECTRIC || diesel(own) == diesel(fuel)
        }
    }

    private companion object { val WHOLE = RectF(0f, 0f, 1f, 1f) }
}

/** Wege zum Bon. */
class ReceiptSources(val photo: () -> Unit, val qr: () -> Unit)

@Composable
fun rememberReceiptSources(scan: ReceiptScan): ReceiptSources {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) scan.fromPhoto(uri) }
    val camera = rememberPhotoCapture(onUnavailable = { picker.launch("image/*") }) { scan.fromPhoto(it) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result -> result.contents?.let(scan::fromQr) }
    return ReceiptSources(photo = camera) {
        scanner.launch(
            ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(str(R.string.qr_prompt))
                .setBeepEnabled(false).setOrientationLocked(false),
        )
    }
}

/** Mit der App geteilter Bon: Das offene Formular übernimmt ihn, sobald es gefüllt ist. */
@Composable
fun SharedReceipt(scan: ReceiptScan, loaded: Boolean) {
    val shared by DigitalReceipt.shared.collectAsStateWithLifecycle()
    LaunchedEffect(shared, loaded) {
        val name = shared ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        DigitalReceipt.shared.value = null
        scan.fromFile(name)
    }
}

/** Fenster rund um den Bon: Bereich eingrenzen, „Stimmt das?“ und Seite des digitalen Bons. */
@Composable
fun ReceiptDialogs(scan: ReceiptScan, form: RefuelForm, v: Vehicle?, onApplied: () -> Unit) {
    val ctx = LocalContext.current
    val photo = scan.photo
    if (scan.cropping && photo != null) CropDialog(
        photo, RectF(0.03f, 0.03f, 0.97f, 0.97f), str(R.string.crop_hint_receipt),
        onCancel = { scan.cropping = false },
    ) { scan.fromCrop(it) }

    scan.review?.let { found ->
        val unit = Units.amount(v, form.fuelType)
        val cur = form.scanCurrency ?: form.payCur.ifBlank { Units.cur(v) }
        ScanReviewDialog(
            found,
            label = { t ->
                when (t) {
                    ScanTarget.AMOUNT -> str(if (form.charging) R.string.energy else R.string.amount)
                    ScanTarget.PRICE -> str(R.string.price_per_unit, unit)
                    ScanTarget.TOTAL -> str(R.string.total)
                }
            },
            format = { t, n ->
                when (t) {
                    ScanTarget.AMOUNT -> "${n.fmt(2)} $unit"
                    ScanTarget.PRICE -> "${n.fmt(3)} $cur"
                    ScanTarget.TOTAL -> "${n.fmt(2)} $cur"
                }
            },
            extras = listOfNotNull(
                form.scanStation?.let { lbl(it) },
                form.scanAddress,
                found.fuelType?.let { lbl(it) },
                found.date?.let { (y, m, d) -> String.format(appLocale(), "%02d.%02d.%d", d, m, y) },
            ).joinToString(" · ").ifBlank { null },
            onDismiss = { scan.review = null },
            onCrop = if (photo == null) null else { { scan.review = null; scan.cropping = true } },
        ) { values ->
            scan.review = null
            form.apply(values, found, v)
            scan.info = str(R.string.scan_applied)
            onApplied()
        }
    }

    form.receiptLink?.let { url ->
        ReceiptWindow(
            url,
            onReceipt = { name, text -> scan.fromFile(name, text) },
            onBrowser = {
                form.receiptLink = null
                scan.info = str(if (DigitalReceipt.openInBrowser(ctx, url)) R.string.qr_browser_hint else R.string.qr_no_browser)
            },
            onClose = { form.receiptLink = null },
        )
    }
}
