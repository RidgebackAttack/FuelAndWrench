package de.spritbuch.garage

import de.spritbuch.app.SyncData
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Seiten der Stufe 1: Anmeldung und Geräteverwaltung, bewusst schlicht.
 * Die eigentliche Weboberfläche (Seitenleiste mit Fahrzeugen) folgt in Stufe 2.
 */
object Pages {
    fun login(cfg: Config, error: String?): String = page(
        "Anmelden",
        buildString {
            append("<h1>Garage</h1>")
            if (error != null) append("<p class=\"err\">${esc(error)}</p>")
            cfg.oidc?.let { append("<p><a class=\"btn\" href=\"/auth/oidc\">${esc(it.buttonLabel)}</a></p>") }
            if (cfg.localLogin) {
                if (cfg.oidc != null) append("<p class=\"muted\">oder mit eigenem Konto:</p>")
                append(
                    """<form method="post" action="/auth/local">
                    <label>Name<input name="name" autocomplete="username" required></label>
                    <label>Passwort<input name="password" type="password" autocomplete="current-password" required></label>
                    <label>Code aus der Authenticator-App<input name="code" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9 ]{6,7}" required></label>
                    <button>Anmelden</button></form>""",
                )
            }
        },
    )

    fun home(u: User, data: SyncData, devices: List<Device>, newToken: String?): String = page(
        "Garage",
        buildString {
            append("<h1>Garage</h1><p>Angemeldet als <b>${esc(u.name)}</b></p>")
            append("<form method=\"post\" action=\"/logout\"><button class=\"link\">Abmelden</button></form>")
            val vehicles = data.vehicles.filter { !it.deleted }
            append("<h2>Bestand</h2>")
            if (vehicles.isEmpty()) {
                append("<p class=\"muted\">Noch keine Daten. Sie kommen mit dem ersten Abgleich eines Geräts.</p>")
            } else {
                append("<ul>")
                vehicles.sortedBy { it.name }.forEach { v ->
                    val n = data.refuels.count { it.vehicleId == v.id && !it.deleted }
                    append("<li>${esc(v.name.ifBlank { "Fahrzeug" })} – $n Betankungen</li>")
                }
                append("</ul>")
            }
            append("<h2>Geräte</h2>")
            if (newToken != null) {
                append(
                    "<div class=\"note\"><p>Schlüssel für das neue Gerät – er wird nur jetzt angezeigt:</p>" +
                        "<p><code>${esc(newToken)}</code></p></div>",
                )
            }
            if (devices.isEmpty()) append("<p class=\"muted\">Noch kein Gerät verbunden.</p>")
            devices.forEach { d ->
                val seen = if (d.lastSeen > 0) "zuletzt " + fmt(d.lastSeen) else "noch nicht verbunden"
                append(
                    "<div class=\"row\"><span>${esc(d.name)} <span class=\"muted\">· $seen</span></span>" +
                        "<form method=\"post\" action=\"/devices/${esc(d.id)}/delete\"><button class=\"link\">Entfernen</button></form></div>",
                )
            }
            append(
                """<form method="post" action="/devices" class="inline">
                <input name="name" placeholder="Name, z. B. Headunit" required><button>Gerät hinzufügen</button></form>""",
            )
        },
    )

    private fun fmt(ms: Long) = SimpleDateFormat("dd.MM.yyyy HH:mm").format(Date(ms))

    private fun page(title: String, body: String) = """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title>
<style>
body{font-family:system-ui,sans-serif;max-width:32rem;margin:2rem auto;padding:0 1rem;line-height:1.5;color:#222}
label{display:block;margin:.6rem 0}input{display:block;width:100%;box-sizing:border-box;padding:.5rem;margin-top:.2rem;font:inherit}
button,.btn{display:inline-block;padding:.5rem 1rem;font:inherit;border:1px solid #888;border-radius:6px;background:#fff;color:#222;text-decoration:none;cursor:pointer}
button.link{border:none;padding:0;color:#06c;background:none}.muted{color:#777}.err{color:#b00}
.note{background:#fff7d6;padding:.5rem 1rem;border-radius:6px}code{word-break:break-all}
.row{display:flex;justify-content:space-between;align-items:center;padding:.3rem 0;border-bottom:1px solid #eee}
.inline{display:flex;gap:.5rem;margin-top:.8rem}.inline input{margin:0}
@media (prefers-color-scheme:dark){body{background:#1b1b1b;color:#ddd}button,.btn{background:#2a2a2a;color:#ddd}.note{background:#4a3f12}}
</style></head><body>$body</body></html>"""

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
