package de.spritbuch.garage

import java.util.UUID
import org.h2.jdbcx.JdbcDataSource

/** Frische Datenbank im Speicher (H2 im PostgreSQL-Modus) für jeden Test. */
fun testDb(): Db = Db(
    JdbcDataSource().apply { setURL("jdbc:h2:mem:${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE") },
).apply { migrate() }

fun testConfig(localLogin: Boolean = true) = Config(
    port = 0, publicUrl = "http://localhost", dbUrl = "", dbUser = "", dbPassword = "", oidc = null, localLogin = localLogin,
    dataDir = kotlin.io.path.createTempDirectory("garage").toFile(),
)
