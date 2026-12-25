package de.spritbuch.garage

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import kotlin.system.exitProcess

/**
 * Ohne Argumente startet der Server. Kontoverwaltung über die Kommandozeile, z. B.
 * `docker compose exec garage garage user add martin`.
 */
fun main(args: Array<String>) {
    val cfg = Config.fromEnv()
    val db = Db.connect(cfg).apply { migrate() }
    if (args.isNotEmpty()) exitProcess(Cli(Users(db), FileStore(cfg.dataDir)).run(args.toList()))
    val g = Garage(cfg, db)
    if (!g.files.writable()) LoggerFactory.getLogger("garage").error(FileStore.NOT_WRITABLE)
    g.nextcloud.start()
    g.backups.start()
    if (cfg.updateCheck) g.updates.start()
    embeddedServer(Netty, port = cfg.port, host = "0.0.0.0") { garage(g) }.start(wait = true)
}

/** Kontoverwaltung ohne Weboberfläche. */
class Cli(private val users: Users, private val files: FileStore, private val out: (String) -> Unit = ::println) {
    fun run(args: List<String>): Int = try {
        dispatch(args)
    } catch (e: IllegalStateException) {
        out("Fehler: ${e.message}"); 1
    } catch (e: IllegalArgumentException) {
        out("Fehler: ${e.message}"); 1
    }

    private fun dispatch(a: List<String>): Int {
        val name = a.getOrNull(2)
        when {
            a.size >= 3 && a[0] == "user" && a[1] == "add" -> show(users.createLocal(name!!, admin = "--admin" in a), "Konto angelegt")
            a.size == 3 && a[0] == "user" && a[1] == "reset" -> show(users.resetLocal(name!!), "Neue Zugangsdaten")
            a.size == 3 && a[0] == "user" && a[1] == "nolocal" -> { users.removeLocal(name!!); out("Eigenes Passwort von „$name“ entfernt – Anmeldung nur noch über OIDC.") }
            a.size == 3 && a[0] == "user" && a[1] == "admin" -> { users.setAdmin(name!!, true); out("„$name“ ist jetzt Verwalter.") }
            a.size == 3 && a[0] == "user" && a[1] == "delete" -> { users.byName(name!!)?.let { files.deleteAll(it.id) }; users.delete(name); out("Konto „$name“ mit allen Daten gelöscht.") }
            a.size == 2 && a[0] == "user" && a[1] == "list" -> users.all().forEach { u ->
                val how = listOfNotNull("OIDC".takeIf { u.oidcSub != null }, "eigenes Konto".takeIf { u.hasLocalLogin }).joinToString(", ")
                out("${u.name}${if (u.admin) " (Verwalter)" else ""} – ${how.ifEmpty { "keine Anmeldung" }}")
            }
            else -> { out(USAGE); return 2 }
        }
        return 0
    }

    private fun show(c: LocalCredentials, title: String) {
        out("$title: ${c.user.name}")
        out("Passwort:      ${c.password}")
        out("TOTP-Schlüssel: ${c.totpSecret}")
        out("Für die Authenticator-App: ${Totp.uri(c.user.name, c.totpSecret)}")
        out("Diese Angaben werden nur jetzt angezeigt.")
    }

    companion object {
        val USAGE = """
            Aufruf: garage user <Befehl>
              user add <Name> [--admin]   Konto mit Passwort und TOTP anlegen
              user reset <Name>           neues Passwort und neues TOTP
              user nolocal <Name>         eigenes Passwort entfernen (nur noch OIDC)
              user admin <Name>           zum Verwalter machen
              user delete <Name>          Konto samt Daten löschen
              user list                   alle Konten
        """.trimIndent()
    }
}
