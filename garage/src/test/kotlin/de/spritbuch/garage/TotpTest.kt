package de.spritbuch.garage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TotpTest {
    /** Prüfwerte aus RFC 6238, Anhang B (SHA-1, Schlüssel „12345678901234567890“). */
    private val rfcSecret = Totp.base32("12345678901234567890".toByteArray())

    @Test
    fun rfcVectors() {
        assertEquals("94287082", Totp.codeAt(rfcSecret, 59L / 30, digits = 8))
        assertEquals("07081804", Totp.codeAt(rfcSecret, 1111111109L / 30, digits = 8))
        assertEquals("14050471", Totp.codeAt(rfcSecret, 1111111111L / 30, digits = 8))
    }

    @Test
    fun verifyAllowsOneStepDrift() {
        val s = Totp.newSecret()
        val t = 1_700_000_000_000L
        val code = Totp.codeAt(s, t / 1000 / 30)
        assertTrue(Totp.verify(s, code, t))
        assertTrue(Totp.verify(s, code, t + 30_000))
        assertFalse(Totp.verify(s, code, t + 90_000))
        assertFalse(Totp.verify(s, "12345", t))
    }

    @Test
    fun base32RoundTrip() {
        val b = randomBytes(20)
        assertTrue(b.contentEquals(Totp.unbase32(Totp.base32(b))))
    }

    @Test
    fun throttleBlocksAfterTooManyFailures() {
        var now = 0L
        val t = LoginThrottle { now }
        repeat(LoginThrottle.MAX) { t.fail("ip:x") }
        assertTrue(t.blocked("ip:x"))
        now += LoginThrottle.WINDOW_MS + 1
        assertFalse(t.blocked("ip:x"))
    }
}
