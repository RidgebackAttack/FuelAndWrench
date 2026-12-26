package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Lädt die Bon-Seite in [web], liest sie laufend mit und übernimmt den Bon, sobald er vollständig ist. */
@Stable
private class ReceiptReader(private val ctx: Context, val web: WebView, private val scope: CoroutineScope, private val onReceipt: (file: String, text: String) -> Unit) {
    /** Hinweis unter der Seite. */
    var status by mutableIntStateOf(R.string.bon_searching)
        private set
    var busy by mutableStateOf(false)
        private set
    /** Der Nutzer bedient die Seite: nicht mehr neu laden. */
    private var touched = false

    @SuppressLint("ClickableViewAccessibility")
    fun open(url: String) {
        web.webViewClient = object : WebViewClient() {
            // Nur verschlüsselte Seiten, keine Sprünge in andere Apps
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) status = R.string.bon_offline
            }
        }
        web.setDownloadListener { link, agent, _, _, _ -> scope.launch { if (!busy) download(link, agent) } }
        web.setOnTouchListener { _, _ -> touched = true; false }
        web.loadUrl(url)
    }

    private suspend fun download(link: String, agent: String) {
        val name = if (link.startsWith("https://")) DigitalReceipt.download(ctx, link, CookieManager.getInstance().getCookie(link), agent) else null
        // Von der Seite selbst erzeugte Dateien (blob:) sind von außen nicht lesbar – dann die Seite festhalten
        if (name != null) { busy = true; onReceipt(name, "") } else take(ReceiptPage.read(web))
    }

    /** Seite, wie sie gerade ist, von Hand übernehmen. */
    fun takeNow() { scope.launch { take(ReceiptPage.read(web)) } }

    private suspend fun take(text: String) {
        if (busy) return
        busy = true
        val name = newId() + ".pdf"
        runCatching { ReceiptPage.capture(web, AttachmentStore.file(ctx, name)) }
            .onSuccess {
                val values = ReceiptParser.parse(text)
                onReceipt(name, if (values.amount != null || values.total != null) text else "")
            }
            .onFailure { DebugLog.error("Bon-Seite nicht übernommen", it); status = R.string.bon_failed; busy = false }
    }

    fun reload() { status = R.string.bon_searching; web.reload() }

    suspend fun watch() {
        var last = ""
        var since = System.currentTimeMillis()
        var reloads = 0
        while (!busy) {
            delay(700)
            val text = ReceiptPage.read(web)
            val r = ReceiptParser.parse(text)
            // Zweimal derselbe Text: die Seite ist fertig aufgebaut
            if (r.amount != null && r.total != null && text == last) { take(text); break }
            if (text != last) { last = text; since = System.currentTimeMillis() }
            else if (!touched && reloads < RELOADS && System.currentTimeMillis() - since > RELOAD_MS) {
                reloads++
                since = System.currentTimeMillis()
                web.reload()
            }
            if (touched || reloads >= RELOADS) status = R.string.bon_manual
        }
    }

    private companion object {
        /** So lange auf einen Bon warten, bevor die unveränderte Seite neu geladen wird (er entsteht erst nach der Zahlung). */
        const val RELOAD_MS = 10_000L
        const val RELOADS = 9
    }
}

/**
 * Browserfenster für den digitalen Bon. Es liest die Seite laufend mit und übernimmt den Bon von selbst, sobald Menge
 * und Betrag darauf stehen (anybill bei Team, Spritbon bei Nordoel). Sonst: „Übernehmen“, ein PDF auf der Seite
 * antippen oder den normalen Browser öffnen. [onReceipt] bekommt Dateinamen und Text (leer = aus der Datei lesen).
 */
@Composable
fun ReceiptWindow(url: String, onReceipt: (file: String, text: String) -> Unit, onBrowser: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val receipt by rememberUpdatedState(onReceipt)
    val reader = remember {
        runCatching {
            WebView.enableSlowWholeDocumentDraw() // sonst käme nur der sichtbare Teil ins PDF
            ReceiptReader(ctx, WebView(ctx).also { ReceiptPage.setup(it) }, scope) { file, text -> receipt(file, text) }
        }.onFailure { DebugLog.error("Browserfenster nicht verfügbar", it) }.getOrNull()
    }
    if (reader == null) {
        LaunchedEffect(Unit) { onBrowser() }
        return
    }
    DisposableEffect(reader) {
        reader.open(url)
        onDispose { ReceiptPage.forget(reader.web) }
    }
    LaunchedEffect(reader) { reader.watch() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = str(R.string.close)) }
                    Column(Modifier.weight(1f)) {
                        Text(str(R.string.bon_title), style = MaterialTheme.typography.titleMedium)
                        Text(ReceiptLink.host(url), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = reader::reload) { Icon(Icons.Default.Refresh, contentDescription = str(R.string.bon_reload)) }
                    IconButton(onClick = onBrowser) { Icon(Icons.Default.OpenInBrowser, contentDescription = str(R.string.qr_browser_open)) }
                }
                if (reader.status == R.string.bon_searching || reader.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                AndroidView({ reader.web }, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(str(reader.status), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 12.dp))
                    Button(onClick = reader::takeNow, enabled = !reader.busy) { Text(str(R.string.scan_apply)) }
                }
            }
        }
    }
}
