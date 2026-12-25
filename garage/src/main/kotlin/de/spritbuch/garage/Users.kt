package de.spritbuch.garage

import de.spritbuch.app.DeviceStatus
import java.sql.ResultSet
import java.util.UUID

data class User(
    val id: String,
    val name: String,
    val oidcSub: String?,
    val passwordHash: String?,
    val totpSecret: String?,
    val admin: Boolean,
    val createdAt: Long = 0,
    val email: String? = null,
    /** Ältere Anmeldungen im Browser gelten nicht mehr (nach einem neuen Passwort). */
    val sessionsFrom: Long = 0,
) {
    /** Hat ein eigenes Passwort mit TOTP (kann sich ohne Authelia anmelden). */
    val hasLocalLogin: Boolean get() = passwordHash != null && totpSecret != null
}

data class Device(val id: String, val userId: String, val name: String, val createdAt: Long, val lastSeen: Long, val status: DeviceStatus? = null)

/** Zugangsdaten für ein neues bzw. zurückgesetztes eigenes Konto – nur einmal anzeigen. */
data class LocalCredentials(val user: User, val password: String, val totpSecret: String)

/** Konten und Geräte. */
class Users(private val db: Db) {

    fun byId(id: String): User? = db.tx { c -> c.list("SELECT * FROM users WHERE id = ?", id, row = ::user).firstOrNull() }

    fun byName(name: String): User? = db.tx { c -> c.list("SELECT * FROM users WHERE name = ?", name.trim(), row = ::user).firstOrNull() }

    /** Konten mit diesem Namen oder dieser Mailadresse (Groß-/Kleinschreibung egal). */
    fun find(nameOrMail: String): List<User> = nameOrMail.trim().let { s ->
        db.tx { c -> c.list("SELECT * FROM users WHERE LOWER(name) = LOWER(?) OR LOWER(email) = LOWER(?)", s, s, row = ::user) }
    }

    fun setEmail(id: String, email: String?) { db.tx { c -> c.update("UPDATE users SET email = ? WHERE id = ?", email, id) } }

    /** Neues eigenes Passwort; alle Anmeldungen im Browser enden damit. */
    fun setPassword(id: String, password: String, totpSecret: String) {
        db.tx { c ->
            c.update("UPDATE users SET password_hash = ?, totp_secret = ?, sessions_from = ? WHERE id = ?", Passwords.hash(password), totpSecret, System.currentTimeMillis(), id)
        }
    }

    fun all(): List<User> = db.tx { c -> c.list("SELECT * FROM users ORDER BY name", row = ::user) }

    private fun freeName(name: String, except: String? = null): String {
        val n = name.trim()
        require(n.isNotEmpty()) { "Name fehlt" }
        require(n.length <= 100) { "Der Name ist zu lang" }
        require(byName(n).let { it == null || it.id == except }) { "Konto „$n“ gibt es schon" }
        return n
    }

    /** Konto ohne eigenes Passwort: Die erste Anmeldung über OIDC mit demselben Namen verknüpft es ([fromOidc]). */
    fun create(name: String, admin: Boolean = false): User {
        val u = User(UUID.randomUUID().toString(), freeName(name), null, null, null, admin, System.currentTimeMillis())
        db.tx { c -> c.update("INSERT INTO users (id, name, admin, created_at) VALUES (?, ?, ?, ?)", u.id, u.name, u.admin, u.createdAt) }
        return u
    }

    fun rename(id: String, name: String) {
        val n = freeName(name, except = id)
        db.tx { c -> c.update("UPDATE users SET name = ? WHERE id = ?", n, id) }
    }

    /** Konto mit eigenem Passwort und TOTP anlegen. */
    fun createLocal(name: String, admin: Boolean = false): LocalCredentials {
        val n = freeName(name)
        val pw = Passwords.generate()
        val secret = Totp.newSecret()
        val u = User(UUID.randomUUID().toString(), n, null, Passwords.hash(pw), secret, admin)
        db.tx { c ->
            c.update(
                "INSERT INTO users (id, name, password_hash, totp_secret, admin, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                u.id, u.name, u.passwordHash, u.totpSecret, u.admin, System.currentTimeMillis(),
            )
        }
        return LocalCredentials(u, pw, secret)
    }

    /** Neues Passwort und neues TOTP für ein Konto (auch für eines, das bisher nur über Authelia kam). */
    fun resetLocal(name: String): LocalCredentials {
        val u = byName(name) ?: error("Konto „$name“ nicht gefunden")
        val pw = Passwords.generate()
        val secret = Totp.newSecret()
        setPassword(u.id, pw, secret)
        return LocalCredentials(u, pw, secret)
    }

    /** Eigenes Passwort entfernen: Anmeldung dann nur noch über Authelia. */
    fun removeLocal(name: String) {
        val u = byName(name) ?: error("Konto „$name“ nicht gefunden")
        db.tx { c -> c.update("UPDATE users SET password_hash = NULL, totp_secret = NULL WHERE id = ?", u.id) }
    }

    fun delete(name: String) {
        val u = byName(name) ?: error("Konto „$name“ nicht gefunden")
        db.tx { c -> c.update("DELETE FROM users WHERE id = ?", u.id) }
    }

    fun setAdmin(name: String, admin: Boolean) {
        val u = byName(name) ?: error("Konto „$name“ nicht gefunden")
        db.tx { c -> c.update("UPDATE users SET admin = ? WHERE id = ?", admin, u.id) }
    }

    /** Anmeldung mit Name, Passwort und TOTP-Code; null = falsch. */
    fun checkLocal(name: String, password: String, code: String): User? {
        val u = byName(name) ?: return null
        if (!u.hasLocalLogin) return null
        if (!Passwords.verify(password, u.passwordHash!!)) return null
        return u.takeIf { Totp.verify(u.totpSecret!!, code) }
    }

    /**
     * Anmeldung über OIDC: Konto über die Kennung des Anbieters finden; beim ersten Mal ein gleichnamiges
     * eigenes Konto verknüpfen oder (wenn erlaubt) ein neues anlegen.
     */
    fun fromOidc(sub: String, name: String, autoCreate: Boolean, email: String? = null): User? = linked(sub, name, autoCreate)?.let { u ->
        // Mailadresse vom Anmeldedienst übernehmen, solange keine eigene eingetragen ist
        if (u.email != null || email.isNullOrBlank()) u else u.copy(email = email).also { setEmail(u.id, email) }
    }

    private fun linked(sub: String, name: String, autoCreate: Boolean): User? = db.tx { c ->
        c.list("SELECT * FROM users WHERE oidc_sub = ?", sub, row = ::user).firstOrNull()?.let { return@tx it }
        val same = c.list("SELECT * FROM users WHERE name = ? AND oidc_sub IS NULL", name, row = ::user).firstOrNull()
        when {
            same != null -> {
                c.update("UPDATE users SET oidc_sub = ? WHERE id = ?", sub, same.id)
                same.copy(oidcSub = sub)
            }
            autoCreate -> {
                // Erstes Konto überhaupt wird Verwalter
                val first = c.query("SELECT COUNT(*) FROM users") { it.next(); it.getLong(1) } == 0L
                val u = User(UUID.randomUUID().toString(), name, sub, null, null, first)
                c.update(
                    "INSERT INTO users (id, name, oidc_sub, admin, created_at) VALUES (?, ?, ?, ?, ?)",
                    u.id, u.name, u.oidcSub, u.admin, System.currentTimeMillis(),
                )
                u
            }
            else -> null
        }
    }

    // ---- Geräte ----

    /** Neues Gerät; liefert den Schlüssel, der nur dieses eine Mal im Klartext existiert. */
    fun addDevice(userId: String, name: String): Pair<Device, String> {
        val token = deviceKey()
        val d = Device(UUID.randomUUID().toString(), userId, name.trim().ifEmpty { "Gerät" }.take(100), System.currentTimeMillis(), 0)
        db.tx { c ->
            c.update(
                "INSERT INTO devices (id, user_id, name, token_hash, created_at) VALUES (?, ?, ?, ?, ?)",
                d.id, d.userId, d.name, sha256Hex(normalizeKey(token)), d.createdAt,
            )
        }
        return d to token
    }

    fun devices(userId: String): List<Device> =
        db.tx { c -> c.list("SELECT * FROM devices WHERE user_id = ? ORDER BY created_at", userId, row = ::device) }

    fun removeDevice(userId: String, deviceId: String): Boolean =
        db.tx { c -> c.update("DELETE FROM devices WHERE id = ? AND user_id = ?", deviceId, userId) > 0 }

    /** Gerät zu einem Schlüssel; merkt sich dabei, wann es zuletzt da war. */
    fun deviceByToken(token: String): Device? = db.tx { c ->
        val d = c.list("SELECT * FROM devices WHERE token_hash = ?", sha256Hex(normalizeKey(token)), row = ::device).firstOrNull() ?: return@tx null
        val now = System.currentTimeMillis()
        if (now - d.lastSeen > 60_000) c.update("UPDATE devices SET last_seen = ? WHERE id = ?", now, d.id)
        d
    }

    fun setDeviceStatus(deviceId: String, s: DeviceStatus) = db.tx { c ->
        c.update("UPDATE devices SET status = ? WHERE id = ?", Records.json.encodeToString(DeviceStatus.serializer(), s), deviceId)
    }

    private fun user(r: ResultSet) = User(
        r.getString("id"), r.getString("name"), r.getString("oidc_sub"),
        r.getString("password_hash"), r.getString("totp_secret"), r.getBoolean("admin"), r.getLong("created_at"),
        r.getString("email"), r.getLong("sessions_from"),
    )

    private fun device(r: ResultSet) = Device(
        r.getString("id"), r.getString("user_id"), r.getString("name"), r.getLong("created_at"), r.getLong("last_seen"),
        r.getString("status")?.let { runCatching { Records.json.decodeFromString(DeviceStatus.serializer(), it) }.getOrNull() },
    )
}

/**
 * Geräteschlüssel zum Abtippen (z. B. am Headunit): 20 Zeichen in Fünfergruppen, ohne verwechselbare Zeichen,
 * gut 98 Bit Zufall. Groß-/Kleinschreibung, Leer- und Bindestriche spielen beim Prüfen keine Rolle.
 */
fun deviceKey(): String {
    val chars = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    val r = java.security.SecureRandom()
    return (1..20).map { chars[r.nextInt(chars.length)] }.chunked(5).joinToString("-") { it.joinToString("") }
}

fun normalizeKey(k: String) = k.uppercase().filter { it.isLetterOrDigit() }
