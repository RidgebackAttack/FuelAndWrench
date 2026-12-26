package de.spritbuch.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request

/**
 * Digitaler Kassenbon: Der QR-Code am Terminal enthält einen Link. Liegt dahinter ein PDF oder Bild – direkt oder
 * auf der Seite verlinkt –, wird es geladen. Sonst öffnet sich das Browserfenster der App ([ReceiptWindow]); als
 * letzter Weg bleibt der normale Browser, aus dem der Bon über „Teilen“ zurückkommt ([ShareReceiptActivity]).
 */
object DigitalReceipt {
    private const val MAX_BYTES = 10L * 1024 * 1024

    /** In Tests durch feste Antworten ersetzt. */
    internal var calls: Call.Factory = Call.Factory { Http.short.newCall(it) }

    private class Page(val url: String, val type: String, val data: ByteArray) {
        val isPdf get() = data.size > 4 && String(data, 0, 4, Charsets.ISO_8859_1) == "%PDF"
    }

    private fun load(url: String, cookie: String? = null, agent: String? = null): Page? {
        val req = Request.Builder().url(url).header("Accept", "application/pdf,text/html;q=0.9,*/*;q=0.5")
            .header("Accept-Language", appLocale().toLanguageTag())
            .apply { cookie?.let { header("Cookie", it) }; agent?.let { header("User-Agent", it) } }.build()
        return calls.newCall(req).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body.contentLength() > MAX_BYTES) return null
            // Größe auch ohne Angabe des Servers begrenzen
            if (body.source().request(MAX_BYTES + 1)) return null
            Page(r.request.url.toString(), body.contentType()?.let { "${it.type}/${it.subtype}" } ?: "", body.bytes())
        }
    }

    /** Bon hinter [url] als Beleg ablegen; Dateiname oder null, wenn er sich nicht direkt abrufen lässt. */
    suspend fun fetch(ctx: Context, url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val page = load(url) ?: return@runCatching null
            when {
                page.isPdf -> page
                page.type.startsWith("image/") -> page
                page.type == "text/html" -> ReceiptLink.pdfLinks(String(page.data), page.url)
                    .firstNotNullOfOrNull { l -> runCatching { load(l) }.getOrNull()?.takeIf { it.isPdf } }
                else -> null
            }?.let { store(ctx, it) }
        }.onFailure { DebugLog.error("Digitaler Bon: Abruf fehlgeschlagen", it) }.getOrNull()
    }

    /** PDF, das im Browserfenster angetippt wurde, mit dessen Anmeldung ([cookie]) laden. */
    suspend fun download(ctx: Context, url: String, cookie: String?, agent: String?): String? = withContext(Dispatchers.IO) {
        runCatching { load(url, cookie, agent)?.takeIf { it.isPdf }?.let { store(ctx, it) } }.getOrNull()
    }

    private suspend fun store(ctx: Context, p: Page): String {
        if (!p.isPdf) {
            // Bilder wie jeder andere Beleg verkleinert ablegen
            val tmp = AttachmentStore.cameraTarget(ctx).apply { writeBytes(p.data) }
            return AttachmentStore.import(ctx, Uri.fromFile(tmp))
        }
        return (newId() + ".pdf").also { AttachmentStore.file(ctx, it).writeSafely(p.data) }
    }

    /** Text eines abgelegten Belegs: jede Seite zeichnen und mit der Texterkennung lesen. */
    suspend fun text(ctx: Context, name: String): String {
        val pages = PageRenderer.forReading(AttachmentStore.file(ctx, name))
        if (pages.isEmpty()) error(str(R.string.err_image_read))
        return pages.map { Ocr.recognize(ctx, it, null).also { _ -> it.recycle() } }.joinToString("\n")
    }

    fun openInBrowser(ctx: Context, url: String): Boolean = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
    }.isSuccess

    /** Aus einer anderen App geteilter Bon (Dateiname), der auf das Betankungsformular wartet. */
    val shared = MutableStateFlow<String?>(null)
}

/** Ziel im Teilen-Menü: legt PDF oder Bild ab und holt die App nach vorn; ein offenes Formular bleibt dabei erhalten. */
class ShareReceiptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val uri = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        // Nur Dateien, die eine andere App freigegeben hat
        if (savedInstanceState != null || uri?.scheme != "content" || uri.authority == "$packageName.files") return finish()
        lifecycleScope.launch {
            runCatching { AttachmentStore.import(this@ShareReceiptActivity, uri) }
                .onSuccess {
                    DigitalReceipt.shared.value = it
                    startActivity(
                        Intent(this@ShareReceiptActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra(Shortcuts.EXTRA_ACTION, Shortcuts.RECEIPT),
                    )
                }
                .onFailure {
                    DebugLog.error("Geteilter Bon nicht lesbar", it)
                    Toast.makeText(this@ShareReceiptActivity, str(R.string.err_image_read), Toast.LENGTH_LONG).show()
                }
            finish()
        }
    }
}
