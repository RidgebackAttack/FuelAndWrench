package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class KeyIdTest {
    @Test
    fun samePasswordAndSaltGiveSameId() {
        val salt = ByteArray(16) { it.toByte() }
        val a = SyncCrypto.keyId(SyncCrypto.derive("geheim-123", salt))
        assertEquals(4, a.length)
        assertEquals(a, SyncCrypto.keyId(SyncCrypto.derive("geheim-123", salt.copyOf())))
        assertNotEquals(a, SyncCrypto.keyId(SyncCrypto.derive("geheim-124", salt)))
        assertNotEquals(a, SyncCrypto.keyId(SyncCrypto.derive("geheim-123", ByteArray(16) { 7 })))
    }
}
