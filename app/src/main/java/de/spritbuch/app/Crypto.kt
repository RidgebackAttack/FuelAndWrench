package de.spritbuch.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Geheimnisse auf dem Gerät (Nextcloud-App-Passwort, Sync-Passwort): verschlüsselt mit einem Schlüssel
 * aus dem Android-Schlüsselspeicher. Der Schlüssel verlässt das Gerät nie und lässt sich nicht auslesen.
 */
object Secrets {
    private const val ALIAS = "fw_secrets"
    private const val PREFIX = "ks1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** Leerer Text bleibt leer. Klappt der Schlüsselspeicher nicht (sehr selten), bleibt der Wert lesbar gespeichert. */
    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            PREFIX + Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
        }.getOrElse {
            DebugLog.error("Schlüsselspeicher nicht verfügbar", it)
            plain
        }
    }

    /** Jeder Zugriff auf den Schlüsselspeicher fragt einen Systemdienst; der Schlüssel wird aber bei jedem Streckenpunkt gebraucht. */
    private val opened = ConcurrentHashMap<String, String>()

    fun open(stored: String): String {
        if (!stored.startsWith(PREFIX)) return stored
        opened[stored]?.let { return it }
        return runCatching {
            val all = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
            String(c.doFinal(all, 12, all.size - 12)).also { opened[stored] = it }
        }.getOrElse {
            DebugLog.error("Gespeichertes Passwort nicht lesbar", it)
            ""
        }
    }
}
