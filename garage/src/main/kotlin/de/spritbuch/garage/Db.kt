package de.spritbuch.garage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import javax.sql.DataSource

/** Datenbank (PostgreSQL; in Tests H2). Bewusst einfaches SQL, das auf beiden läuft. */
class Db(val source: DataSource) {

    /** Führt [block] in einer Transaktion aus; bei einem Fehler wird alles zurückgenommen. */
    fun <T> tx(block: (Connection) -> T): T = source.connection.use { c ->
        c.autoCommit = false
        try {
            block(c).also { c.commit() }
        } catch (e: Throwable) {
            c.rollback()
            throw e
        }
    }

    /** Bringt das Schema auf den neuesten Stand. Jede Stufe läuft genau einmal. */
    fun migrate() = tx { c ->
        c.createStatement().use { it.execute("CREATE TABLE IF NOT EXISTS schema_version (version INT NOT NULL)") }
        val current = c.query("SELECT MAX(version) FROM schema_version") { if (it.next()) it.getInt(1) else 0 }
        MIGRATIONS.drop(current).forEachIndexed { i, statements ->
            c.createStatement().use { st -> statements.forEach { st.execute(it) } }
            c.update("INSERT INTO schema_version (version) VALUES (?)", current + i + 1)
        }
    }

    companion object {
        fun connect(cfg: Config) = Db(
            HikariDataSource(
                HikariConfig().apply {
                    jdbcUrl = cfg.dbUrl
                    username = cfg.dbUser
                    password = cfg.dbPassword
                    maximumPoolSize = 5
                },
            ),
        )

        /** Schema-Stufen; nur anhängen, nie ändern. */
        private val MIGRATIONS = listOf(
            listOf(
                """CREATE TABLE users (
                    id VARCHAR(36) PRIMARY KEY,
                    name VARCHAR(100) NOT NULL UNIQUE,
                    oidc_sub VARCHAR(255) UNIQUE,
                    password_hash VARCHAR(100),
                    totp_secret VARCHAR(64),
                    admin BOOLEAN NOT NULL DEFAULT FALSE,
                    seq BIGINT NOT NULL DEFAULT 0,
                    created_at BIGINT NOT NULL
                )""",
                """CREATE TABLE devices (
                    id VARCHAR(36) PRIMARY KEY,
                    user_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    name VARCHAR(100) NOT NULL,
                    token_hash VARCHAR(64) NOT NULL UNIQUE,
                    created_at BIGINT NOT NULL,
                    last_seen BIGINT NOT NULL DEFAULT 0
                )""",
                // Ein Datensatz der App (Fahrzeug, Betankung …) als JSON; seq = Änderungszähler des Kontos
                """CREATE TABLE records (
                    user_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    kind VARCHAR(20) NOT NULL,
                    id VARCHAR(80) NOT NULL,
                    updated_at BIGINT NOT NULL,
                    seq BIGINT NOT NULL,
                    data TEXT NOT NULL,
                    PRIMARY KEY (user_id, kind, id)
                )""",
                "CREATE INDEX records_seq ON records (user_id, seq)",
                "CREATE TABLE settings (setting_name VARCHAR(50) PRIMARY KEY, setting_value TEXT NOT NULL)",
            ),
            listOf(
                // Abgleich mit der Datei der App in Nextcloud (je Konto höchstens eine)
                """CREATE TABLE nextcloud_links (
                    user_id VARCHAR(36) PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
                    url VARCHAR(500) NOT NULL,
                    username VARCHAR(200) NOT NULL,
                    password VARCHAR(500) NOT NULL,
                    e2e_password VARCHAR(500),
                    last_sync BIGINT NOT NULL DEFAULT 0,
                    last_ok BOOLEAN NOT NULL DEFAULT FALSE,
                    last_message TEXT NOT NULL DEFAULT ''
                )""",
            ),
            listOf(
                // Kennungen aus der App können länger sein (z. B. aus Importen) – wie in der App ohne feste Grenze
                "ALTER TABLE records ALTER COLUMN id SET DATA TYPE VARCHAR(1000)",
            ),
            listOf(
                // Mailadresse je Konto; Anmeldungen im Browser vor „sessions_from“ gelten nicht mehr
                "ALTER TABLE users ADD COLUMN email VARCHAR(254)",
                "ALTER TABLE users ADD COLUMN sessions_from BIGINT NOT NULL DEFAULT 0",
                """CREATE TABLE access_links (
                    token_hash VARCHAR(64) PRIMARY KEY,
                    user_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    totp_secret VARCHAR(64),
                    expires_at BIGINT NOT NULL
                )""",
            ),
            listOf(
                // Zustand, den das Gerät beim Abgleich meldet (JSON)
                "ALTER TABLE devices ADD COLUMN status TEXT",
            ),
        )
    }
}

fun Connection.prepare(sql: String, vararg args: Any?): PreparedStatement =
    prepareStatement(sql).apply { args.forEachIndexed { i, a -> setObject(i + 1, a) } }

fun Connection.update(sql: String, vararg args: Any?): Int = prepare(sql, *args).use { it.executeUpdate() }

fun <T> Connection.query(sql: String, vararg args: Any?, read: (ResultSet) -> T): T =
    prepare(sql, *args).use { st -> st.executeQuery().use(read) }

fun <T> Connection.list(sql: String, vararg args: Any?, row: (ResultSet) -> T): List<T> =
    query(sql, *args) { rs -> buildList { while (rs.next()) add(row(rs)) } }

fun Db.readSetting(name: String): String? = tx { c ->
    c.query("SELECT setting_value FROM settings WHERE setting_name = ?", name) { if (it.next()) it.getString(1) else null }
}

/** Einstellung ersetzen; null entfernt sie. */
fun Db.writeSetting(name: String, value: String?) = tx { c ->
    c.update("DELETE FROM settings WHERE setting_name = ?", name)
    if (value != null) c.update("INSERT INTO settings (setting_name, setting_value) VALUES (?, ?)", name, value)
}

/** Einstellung lesen oder beim ersten Mal mit [create] anlegen (z. B. Schlüssel für die Sitzungs-Cookies). */
fun Db.setting(name: String, create: () -> String): String = tx { c ->
    c.query("SELECT setting_value FROM settings WHERE setting_name = ?", name) { if (it.next()) it.getString(1) else null }
        ?: create().also { c.update("INSERT INTO settings (setting_name, setting_value) VALUES (?, ?)", name, it) }
}
