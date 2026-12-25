package de.spritbuch.garage

import java.io.File

/**
 * Einstellungen aus Umgebungsvariablen (Docker). Geheimnisse können statt direkt auch als Datei kommen:
 * `GARAGE_OIDC_CLIENT_SECRET_FILE=/run/secrets/oidc` statt `GARAGE_OIDC_CLIENT_SECRET=…`.
 */
data class Config(
    val port: Int,
    /** Adresse, unter der Garage von außen erreichbar ist, z. B. https://garage.oaktrail.de (ohne / am Ende). */
    val publicUrl: String,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: String,
    /** Anmeldung über OpenID Connect (Authelia); null = aus. */
    val oidc: Oidc?,
    /** Eigene Konten mit Passwort und TOTP (Notzugang, Nutzer ohne Authelia). */
    val localLogin: Boolean,
    /** Fotos, Belege und Strecken (Volume im Container). */
    val dataDir: File = File("/data"),
    /** Alle sechs Stunden nachsehen, ob es ein neueres Image gibt. */
    val updateCheck: Boolean = true,
) {
    data class Oidc(
        val issuer: String,
        val clientId: String,
        val clientSecret: String,
        /** Unbekannte Nutzer beim ersten Login anlegen (sonst nur vorhandene Konten). */
        val autoCreate: Boolean,
    )

    /** Cookies nur über HTTPS – außer bei Tests auf http://localhost. */
    val secureCookies: Boolean get() = publicUrl.startsWith("https://")

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config {
            fun get(name: String): String? =
                env[name]?.takeIf { it.isNotBlank() } ?: env[name + "_FILE"]?.takeIf { it.isNotBlank() }?.let { File(it).readText().trim() }
            fun need(name: String) = get(name) ?: error("$name fehlt")
            val issuer = get("GARAGE_OIDC_ISSUER")
            val oidc = issuer?.let {
                Oidc(
                    issuer = it.trimEnd('/'),
                    clientId = need("GARAGE_OIDC_CLIENT_ID"),
                    clientSecret = need("GARAGE_OIDC_CLIENT_SECRET"),
                    autoCreate = get("GARAGE_OIDC_AUTO_CREATE")?.toBooleanStrictOrNull() ?: true,
                )
            }
            val local = get("GARAGE_LOCAL_LOGIN")?.toBooleanStrictOrNull() ?: true
            require(oidc != null || local) { "Weder OIDC noch eigene Konten aktiv – niemand könnte sich anmelden" }
            return Config(
                port = get("GARAGE_PORT")?.toInt() ?: 8080,
                publicUrl = need("GARAGE_PUBLIC_URL").trimEnd('/'),
                dbUrl = get("GARAGE_DB_URL") ?: "jdbc:postgresql://db:5432/garage",
                dbUser = get("GARAGE_DB_USER") ?: "garage",
                dbPassword = need("GARAGE_DB_PASSWORD"),
                oidc = oidc,
                localLogin = local,
                dataDir = File(get("GARAGE_DATA_DIR") ?: "/data"),
                updateCheck = get("GARAGE_UPDATE_CHECK")?.toBooleanStrictOrNull() ?: true,
            )
        }
    }
}
