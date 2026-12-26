package de.spritbuch.app

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hängende Bluetooth-Aufrufe dürfen die Fahrterkennung nicht anhalten. */
class BtGuardTest {
    @Test fun hangingCallIsAbandonedAndClosed() {
        val never = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val t0 = System.nanoTime()
        assertThrows(BtGuard.HungException::class.java) {
            runBlocking { BtGuard.run(200, { closed.countDown() }) { never.await() } }
        }
        assertTrue("wartet nicht auf den hängenden Aufruf", System.nanoTime() - t0 < 5_000_000_000L)
        assertTrue("Verbindung geschlossen", closed.await(5, TimeUnit.SECONDS))
        // Der nächste Versuch klappt trotzdem
        var ran = 0
        runBlocking { BtGuard.run(5_000, { ran = -1 }) { ran++ } }
        assertEquals(1, ran)
        never.countDown()
    }

    @Test fun errorsPassThrough() {
        val e = assertThrows(IOException::class.java) { runBlocking { BtGuard.run(5_000, {}) { throw IOException("Broken pipe") } } }
        assertEquals("Broken pipe", e.message)
    }
}
