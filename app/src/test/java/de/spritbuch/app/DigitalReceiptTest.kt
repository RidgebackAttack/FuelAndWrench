package de.spritbuch.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** Direkter Abruf eines digitalen Bons gegen einen kleinen Server auf dem Testrechner. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DigitalReceiptTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    private fun serve(path: String, type: String, body: ByteArray, status: Int = 200) = server.createContext(path) { x ->
        x.responseHeaders.add("Content-Type", type)
        x.sendResponseHeaders(status, body.size.toLong())
        x.responseBody.use { it.write(body) }
    }

    private fun fetch(path: String) = runBlocking { DigitalReceipt.fetch(ctx, "http://127.0.0.1:${server.address.port}$path") }

    @After fun stop() = server.stop(0)

    @Test fun onlyPdfsAreTaken() {
        val pdf = "%PDF-1.4 Bon".toByteArray()
        serve("/bon", "application/octet-stream", pdf)
        serve("/seite", "text/html", "<html><body><div id=app></div></body></html>".toByteArray())
        serve("/weg", "application/pdf", pdf, 404)
        serve("/riesig", "application/pdf", "%PDF".toByteArray() + ByteArray(11 * 1024 * 1024))
        server.start()
        val name = fetch("/bon")!!
        assertTrue(name.endsWith(".pdf"))
        assertEquals("%PDF-1.4 Bon", AttachmentStore.file(ctx, name).readText())
        assertNull(fetch("/seite"))
        assertNull(fetch("/weg"))
        assertNull(fetch("/riesig"))
    }
}
