package de.spritbuch.app
import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.webkit.WebView
import kotlinx.coroutines.*
import java.io.File
class Check : Activity() {
    private val html = """<html><head><meta name=viewport content="width=device-width"><style>body{font:16px sans-serif;margin:0}.bar{position:fixed;left:0;right:0;bottom:0;background:#c00;color:#fff;padding:20px}.card{margin:16px;padding:16px;border:1px solid #ccc;border-radius:12px}.r{display:flex;justify-content:space-between}</style></head>
      <body><div id=a>Ihr Beleg ist in Kürze verfügbar</div><x-bon></x-bon><div class=bar>Cookies akzeptieren?</div><script>
      customElements.define('x-bon', class extends HTMLElement{ connectedCallback(){ setTimeout(()=>{ this.attachShadow({mode:'open'}).innerHTML='<div style="margin:16px">Schatten: 38,50 l</div>'; },1500)}});
      setTimeout(()=>{document.getElementById('a').innerHTML='<div class=card><h2>NORDOEL</h2><div class=r><span>Super E10</span><b>69,26 €</b></div><div class=r><span>38,50 l</span><span>1,799 €/l</span></div>'+Array.from({length:60},(_,i)=>'<p>Zeile '+(i+1)+'</p>').join('')+'<h2>ENDE DES BONS</h2></div>'},2000)</script></body></html>"""
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        WebView.enableSlowWholeDocumentDraw()
        val web = WebView(this).also { ReceiptPage.setup(it) }
        setContentView(web)
        web.loadDataWithBaseURL("https://bon.example.org/", html, "text/html", "utf-8", null)
        CoroutineScope(Dispatchers.Main).launch {
            delay(1000); Log.i("CHECK", "vorher: " + ReceiptPage.read(web).take(80))
            delay(5000)
            val t = ReceiptPage.read(web)
            Log.i("CHECK", "nachher: " + t.replace('\n', '|').take(120) + " … Schatten=" + ("Schatten: 38,50 l" in t) + " Ende=" + ("ENDE DES BONS" in t))
            runCatching { ReceiptPage.capture(web, File(getExternalFilesDir(null), "bon.pdf")) }.onFailure { Log.i("CHECK", "Fehler $it") }
            Log.i("CHECK", "fertig"); ReceiptPage.forget(web)
        }
    }
}
