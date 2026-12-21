package de.spritbuch.app

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Ende-zu-Ende-Verschlüsselung für den Sync: Alles, was auf den Server geht (Daten, Fotos, Belege),
 * wird auf dem Gerät mit AES-256-GCM verschlüsselt. Der Schlüssel entsteht aus dem Sync-Passwort und
 * einem zufälligen Salz (liegt unverschlüsselt in [KEY_FILE], ist aber ohne Passwort wertlos).
 */
object SyncCrypto {
    const val KEY_FILE = "spritbuch.key"
    private val MAGIC = "FWE1".toByteArray()
    private val KEY_MAGIC = "FWK1".toByteArray()
    private const val ITERATIONS = 210_000

    /** [file]: welche Datei sich nicht öffnen ließ (für Meldung und Protokoll). */
    class WrongPassword(val file: String = "") : Exception(file)

    fun isEncrypted(b: ByteArray) = b.size > MAGIC.size + 12 && b.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
    fun keyFile(salt: ByteArray): ByteArray = KEY_MAGIC + salt
    fun saltFrom(file: ByteArray): ByteArray? =
        if (file.size == KEY_MAGIC.size + 16 && file.copyOfRange(0, KEY_MAGIC.size).contentEquals(KEY_MAGIC)) file.copyOfRange(KEY_MAGIC.size, file.size) else null

    private var cache: Triple<String, String, SecretKey>? = null

    /** Schlüssel ableiten (bewusst langsam gegen Durchprobieren); bleibt im Speicher, solange sich nichts ändert. */
    @Synchronized
    fun derive(password: String, salt: ByteArray): SecretKey {
        val saltId = salt.joinToString("") { "%02x".format(it) }
        cache?.let { (p, s, k) -> if (p == password && s == saltId) return k }
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(raw, "AES").also { cache = Triple(password, saltId, it) }
    }

    /**
     * Kurze Schlüssel-Kennung (4 Zeichen) zum Vergleichen zwischen Geräten. Aus dem fertigen Schlüssel per HMAC
     * abgeleitet – verrät nichts über das Passwort. Gleiches Passwort + gleiche Schlüsseldatei = gleiche Kennung.
     */
    fun keyId(key: SecretKey): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key.encoded, "HmacSHA256"))
        return mac.doFinal("fuel-and-wrench-key-id".toByteArray()).take(2).joinToString("") { "%02X".format(it) }
    }

    fun encrypt(key: SecretKey, plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return MAGIC + iv + c.doFinal(plain)
    }

    fun decrypt(key: SecretKey, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, MAGIC.size, 12))
        return try {
            c.doFinal(data, MAGIC.size + 12, data.size - MAGIC.size - 12)
        } catch (e: AEADBadTagException) {
            throw WrongPassword()
        }
    }
}
