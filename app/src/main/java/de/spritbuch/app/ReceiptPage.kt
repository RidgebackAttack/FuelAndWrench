package de.spritbuch.app

import android.annotation.SuppressLint
import android.graphics.pdf.PdfDocument
import android.view.View.MeasureSpec
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import kotlinx.coroutines.delay
import org.json.JSONTokener
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Bon-Seite im eingebauten Browserfenster: Text lesen und als PDF festhalten. Alle Aufrufe auf dem Hauptthread. */
object ReceiptPage {
    /** Sichtbarer Text samt Web-Komponenten (Shadow DOM) und eingebetteten Seiten derselben Adresse. */
    private const val READ = """(function(){
        function text(r){
            var t = r.body ? r.body.innerText : Array.from(r.children || []).map(function(e){ return e.innerText || ''; }).join('\n');
            r.querySelectorAll('*').forEach(function(e){
                if (e.shadowRoot) t += '\n' + text(e.shadowRoot);
                if (e.tagName === 'IFRAME') try { if (e.contentDocument) t += '\n' + text(e.contentDocument); } catch (x) {}
            });
            return t;
        }
        return document.body ? text(document) : '';
    })()"""

    /** Schwebende Leisten und Hinweise würden im PDF über dem Bon liegen. */
    private const val HIDE_FLOATING = """(function(){
        document.querySelectorAll('body *').forEach(function(e){
            var p = getComputedStyle(e).position;
            if (p === 'fixed' || p === 'sticky') e.style.setProperty('visibility', 'hidden', 'important');
        });
    })()"""

    /** [web] für fremde Seiten einrichten: Skripte ja (ohne sie zeigt anybill nichts an), Zugriff auf Dateien nein. */
    @SuppressLint("SetJavaScriptEnabled")
    fun setup(web: WebView) = web.settings.run {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
    }

    private suspend fun WebView.run(script: String): String = suspendCoroutine { c -> evaluateJavascript(script) { c.resume(it ?: "null") } }

    suspend fun read(web: WebView): String = runCatching { JSONTokener(web.run(READ)).nextValue() as? String }.getOrNull() ?: ""

    /** Ganze Seite als einseitiges PDF nach [file] schreiben. */
    suspend fun capture(web: WebView, file: File) {
        web.run(HIDE_FLOATING)
        web.scrollTo(0, 0)
        val density = web.resources.displayMetrics.density
        // Bildpunkte → Punkte (1/72 Zoll) in natürlicher Größe
        val k = 0.75f / density
        @Suppress("DEPRECATION")
        val height = (web.contentHeight * web.scale).coerceIn(1f, 14_000f / k)
        // Gezeichnet wird nur, was im Fenster liegt: Fenster auf die ganze Seite vergrößern und das Neuzeichnen abwarten
        val width = web.width
        web.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height.toInt(), MeasureSpec.EXACTLY))
        web.layout(0, 0, width, height.toInt())
        delay(600)
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder((width * k).toInt().coerceAtLeast(1), (height * k).toInt().coerceAtLeast(1), 1).create())
            page.canvas.scale(k, k)
            web.draw(page.canvas)
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    /** Nichts von der Seite behalten: Cookies, Speicher und Verlauf löschen. */
    fun forget(web: WebView) {
        web.stopLoading()
        web.clearCache(true)
        web.destroy()
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
    }
}
