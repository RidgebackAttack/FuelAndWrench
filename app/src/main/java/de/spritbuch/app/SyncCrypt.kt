package de.spritbuch.app

import java.io.IOException

/**
 * Ver- und Entschlüsseln für einen Sync-Durchlauf. Ob verschlüsselt wird, entscheidet der Server:
 * Liegt dort [SyncCrypto.KEY_FILE], verschlüsseln alle Geräte. Ein- und ausgeschaltet wird auf einem Gerät;
 * die anderen ziehen beim nächsten Sync nach (und brauchen dafür dasselbe Sync-Passwort).
 */
internal class Crypt(private val dav: Dav, private val prefs: Prefs, private val log: (String) -> Unit = {}) {
    private companion object {
        /** Kleine verschlüsselte Datei, an der sich das Sync-Passwort prüfen lässt (unabhängig von der Datendatei). */
        const val CHECK_FILE = "spritbuch.check"
        const val CHECK_TEXT = "fuel-and-wrench-check-1"
    }
    private var salt: ByteArray? = null
    private var key: javax.crypto.SecretKey? = null
    /** Kennung des in diesem Durchlauf benutzten Schlüssels. */
    var keyId = ""
        private set
    /** Wird beim Hochladen verschlüsselt? */
    var enabled = false
        private set

    private fun readSalt(): ByteArray? {
        val kf = dav.get(SyncCrypto.KEY_FILE)
        return when {
            kf.code in 200..299 -> kf.body?.let { SyncCrypto.saltFrom(it) } ?: throw IOException(str(R.string.e2e_key_file_broken))
            kf.code == 404 -> null
            else -> throw IOException(httpMessage(kf.code))
        }
    }

    /** Zustand vom Server holen bzw. eine hier gewählte Änderung vorbereiten. */
    fun prepare() {
        salt = readSalt()
        if (prefs.syncEncryptChanged) {
            enabled = prefs.syncEncrypt
            if (enabled && salt == null) {
                if (prefs.syncPassphrase.isBlank()) throw IOException(str(R.string.e2e_need_password))
                val s = SyncCrypto.newSalt()
                val code = dav.put(SyncCrypto.KEY_FILE, SyncCrypto.keyFile(s), "application/octet-stream", ifNoneMatch = true)
                salt = if (code == 412) readSalt() else if (code in 200..299) s else throw IOException(httpMessage(code))
                if (code in 200..299) log(str(R.string.e2e_log_created))
            }
            prefs.reuploadFiles = true
        } else {
            enabled = salt != null
            if (enabled != prefs.syncEncrypt) {
                // Ein anderes Gerät hat umgeschaltet → übernehmen und eigene Dateien im neuen Format hochladen
                log(str(if (enabled) R.string.e2e_log_took_on else R.string.e2e_log_took_off))
                prefs.syncEncrypt = enabled
                prefs.reuploadFiles = true
            }
        }
        if (enabled && prefs.syncPassphrase.isBlank()) throw IOException(str(R.string.e2e_need_password))
    }

    /**
     * Ist sicher, dass das Sync-Passwort stimmt? Ja, wenn sich die kleine Prüfdatei entschlüsseln lässt oder –
     * solange es sie noch nicht gibt – wenn dieser Schlüssel beim letzten erfolgreichen Abgleich schon galt.
     * Nur dann darf eine nicht lesbare Datendatei als beschädigt gelten und ersetzt werden.
     */
    fun keyVerified(): Boolean {
        if (!enabled) return false
        val k = runCatching { key() }.getOrNull() ?: return false
        val check = dav.get(CHECK_FILE)
        if (check.code in 200..299) {
            val b = check.body ?: return false
            return SyncCrypto.isEncrypted(b) && runCatching { SyncCrypto.decrypt(k, b).decodeToString() == CHECK_TEXT }.getOrDefault(false)
        }
        return check.code == 404 && keyId.isNotEmpty() && keyId == prefs.syncKeyId
    }

    /** Prüfdatei anlegen, falls sie fehlt (einmal je Schlüssel). */
    fun ensureCheck() {
        if (!enabled || keyId.isEmpty() || prefs.syncCheckFor == keyId) return
        val head = dav.head(CHECK_FILE)
        if (head == 404) dav.put(CHECK_FILE, SyncCrypto.encrypt(key(), CHECK_TEXT.toByteArray()), "application/octet-stream")
        if (head in 200..299 || head == 404) prefs.syncCheckFor = keyId
    }

    /** Nach erfolgreichem Hochladen: beim Ausschalten erst jetzt die Schlüsseldatei entfernen. */
    fun finish() {
        if (prefs.syncEncryptChanged && enabled && salt != null) {
            // Neu eingeschaltet bzw. neues Passwort: alte Prüfdatei passt evtl. nicht mehr
            dav.delete(CHECK_FILE); prefs.syncCheckFor = ""
        }
        if (!prefs.syncEncryptChanged) return
        if (!enabled && salt != null) {
            dav.delete(CHECK_FILE); prefs.syncCheckFor = ""
            val code = dav.delete(SyncCrypto.KEY_FILE)
            if (code !in 200..299 && code != 404) throw IOException(httpMessage(code))
            log(str(R.string.e2e_log_removed))
        }
        prefs.syncEncryptChanged = false
    }

    private fun key(): javax.crypto.SecretKey {
        key?.let { return it }
        val s = salt ?: throw IOException(str(R.string.e2e_key_file_broken))
        val pass = prefs.syncPassphrase.ifBlank { throw IOException(str(R.string.e2e_need_password)) }
        return SyncCrypto.derive(pass, s).also { key = it; keyId = SyncCrypto.keyId(it) }
    }

    fun open(b: ByteArray, name: String = ""): ByteArray = try {
        if (SyncCrypto.isEncrypted(b)) SyncCrypto.decrypt(key(), b) else b
    } catch (e: SyncCrypto.WrongPassword) {
        throw SyncCrypto.WrongPassword(name)
    }
    fun seal(b: ByteArray): ByteArray = if (enabled) SyncCrypto.encrypt(key(), b) else b
    fun type(plain: String) = if (enabled) "application/octet-stream" else plain
}
