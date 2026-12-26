package de.spritbuch.garage

import at.favre.lib.crypto.bcrypt.BCrypt
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()

fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

/** Zufallswert für URLs und Header (Geräteschlüssel, state, PKCE). */
fun randomToken(bytes: Int = 32): String = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes(bytes))

/** Text für die Angaben in einer Adresse. */
fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")

fun sha256Hex(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

object Passwords {
    private const val COST = 12
    fun hash(pw: String): String = BCrypt.withDefaults().hashToString(COST, pw.toCharArray())
    /** Was gegen ein selbst gewähltes Passwort spricht; null = in Ordnung. bcrypt verarbeitet höchstens 71 Byte. */
    fun problem(pw: String): String? = when {
        pw.length < 10 -> "Das Passwort braucht mindestens 10 Zeichen."
        pw.toByteArray().size > 70 -> "Das Passwort ist zu lang (höchstens 70 Zeichen, Umlaute zählen doppelt)."
        else -> null
    }

    fun verify(pw: String, hash: String): Boolean = BCrypt.verifyer().verify(pw.toCharArray(), hash).verified

    /** Lesbares Zufallspasswort für neue Konten (ohne verwechselbare Zeichen). */
    fun generate(len: Int = 16): String {
        val chars = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..len).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }
}

/** Einmalcodes nach RFC 6238 (30 Sekunden, 6 Ziffern, SHA-1) – passend für jede Authenticator-App. */
object Totp {
    private const val STEP_S = 30L
    private const val B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun newSecret(): String = base32(randomBytes(20))

    fun uri(account: String, secret: String, issuer: String = "Garage"): String =
        "otpauth://totp/${enc(issuer)}:${enc(account)}?secret=$secret&issuer=${enc(issuer)}"

    /** Code prüfen; ein Schritt davor oder danach ist erlaubt (Uhr des Handys geht etwas falsch). */
    fun verify(secret: String, code: String, atMs: Long = System.currentTimeMillis()): Boolean {
        val c = code.filter { it.isDigit() }
        if (c.length != 6) return false
        val step = atMs / 1000 / STEP_S
        return (-1L..1L).any { MessageDigest.isEqual(codeAt(secret, step + it).toByteArray(), c.toByteArray()) }
    }

    fun codeAt(secret: String, step: Long, digits: Int = 6): String {
        val key = unbase32(secret)
        val msg = ByteArray(8) { i -> (step ushr (8 * (7 - i))).toByte() }
        val h = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key, "HmacSHA1")) }.doFinal(msg)
        val o = h.last().toInt() and 0x0f
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or
            ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        var mod = 1
        repeat(digits) { mod *= 10 }
        return (bin % mod).toString().padStart(digits, '0')
    }

    fun base32(b: ByteArray): String {
        val sb = StringBuilder()
        var buf = 0
        var bits = 0
        for (x in b) {
            buf = (buf shl 8) or (x.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                sb.append(B32[(buf shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) sb.append(B32[(buf shl (5 - bits)) and 31])
        return sb.toString()
    }

    fun unbase32(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var buf = 0
        var bits = 0
        for (ch in s.uppercase().filter { it != '=' && !it.isWhitespace() }) {
            val v = B32.indexOf(ch)
            require(v >= 0) { "Ungültiges Zeichen im TOTP-Schlüssel" }
            buf = (buf shl 5) or v
            bits += 5
            if (bits >= 8) {
                out.write((buf shr (bits - 8)) and 0xff)
                bits -= 8
            }
        }
        return out.toByteArray()
    }

    private fun enc(s: String) = urlEncode(s).replace("+", "%20")
}

/**
 * Bremse gegen Passwort-Raten: nach [max] Fehlversuchen je Quelle (IP) oder Konto ist für [WINDOW_MS] Schluss.
 * Fehlversuche stehen außerdem im Protokoll („Anmeldung fehlgeschlagen …“), damit CrowdSec sie lesen kann.
 */
class LoginThrottle(private val max: Int = 10, private val clock: () -> Long = System::currentTimeMillis) {
    private val fails = ConcurrentHashMap<String, MutableList<Long>>()

    fun blocked(vararg keys: String): Boolean = keys.any { k -> recent(k).size >= max }

    fun fail(vararg keys: String) = keys.forEach { k -> fails.computeIfAbsent(k) { mutableListOf() }.let { synchronized(it) { it += clock() } } }

    fun success(vararg keys: String) = keys.forEach { fails.remove(it) }

    private fun recent(k: String): List<Long> {
        val l = fails[k] ?: return emptyList()
        val from = clock() - WINDOW_MS
        return synchronized(l) { l.removeAll { it < from }; l.toList() }
    }

    companion object {
        const val WINDOW_MS = 15 * 60_000L
    }
}
