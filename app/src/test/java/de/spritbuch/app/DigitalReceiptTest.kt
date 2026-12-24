package de.spritbuch.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Direkter Abruf eines digitalen Bons mit vorgegebenen Antworten (ohne Netz). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DigitalReceiptTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val before = DigitalReceipt.calls

    @After fun reset() { DigitalReceipt.calls = before }

    private fun fetch(path: String) = runBlocking { DigitalReceipt.fetch(ctx, "https://bon.example.org$path") }

    @Test fun onlyPdfsAreTaken() {
        val pdf = "%PDF-1.4 Bon".toByteArray()
        val pages = mapOf(
            "/bon" to Triple(200, "application/octet-stream", pdf),
            "/seite" to Triple(200, "text/html", "<div id=app></div><a href='/anzeige/pdf'>Prospekt</a>".toByteArray()),
            "/anzeige/pdf" to Triple(200, "text/html", "<p>kein PDF</p>".toByteArray()),
            "/verlinkt" to Triple(200, "text/html", "<a href='bon.pdf'>Herunterladen</a>".toByteArray()),
            "/bon.pdf" to Triple(200, "application/pdf", "%PDF-1.4 verlinkt".toByteArray()),
            "/weg" to Triple(404, "application/pdf", pdf),
            "/riesig" to Triple(200, "application/pdf", "%PDF".toByteArray() + ByteArray(11 * 1024 * 1024)),
        )
        DigitalReceipt.calls = OkHttpClient.Builder().addInterceptor { c ->
            val (code, type, body) = pages.getValue(c.request().url.encodedPath)
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody(type.toMediaType())).build()
        }.build()
        val name = fetch("/bon")!!
        assertTrue(name.endsWith(".pdf"))
        assertEquals("%PDF-1.4 Bon", AttachmentStore.file(ctx, name).readText())
        assertEquals("%PDF-1.4 verlinkt", AttachmentStore.file(ctx, fetch("/verlinkt")!!).readText())
        assertNull(fetch("/seite"))
        assertNull(fetch("/weg"))
        assertNull(fetch("/riesig"))
    }
}
