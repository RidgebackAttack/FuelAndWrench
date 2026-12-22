package de.spritbuch.garage

/** Anmelden und Gerät verbinden (vom Server erzeugt, damit es ohne JavaScript funktioniert). Aussehen aus /static/app.css. */
object Pages {
    fun login(cfg: Config, error: String?): String = page(
        "Anmelden",
        listOfNotNull(
            error?.let { "<p class=\"err\">${esc(it)}</p>" },
            cfg.oidc?.let { "<a class=\"btn primary wide\" href=\"/auth/oidc\">${esc(it.buttonLabel)}</a>" },
            if (cfg.localLogin) localForm(cfg.oidc != null) else null,
        ).joinToString("\n"),
    )

    /** Die App bittet um Zugriff (siehe [DeviceLogins]). */
    fun connect(u: User, f: DeviceLogins.Flow): String = page(
        "Gerät verbinden",
        """<p>„${esc(f.client.ifBlank { "Fuel & Wrench" })}“ möchte mit dem Konto <b>${esc(u.name)}</b> abgleichen.</p>
<p class="muted">Erlauben Sie das nur, wenn Sie die Anmeldung gerade selbst in der App gestartet haben.</p>
<form method="post">
<label>Name des Geräts<input name="name" value="" placeholder="z. B. Headunit" required autofocus maxlength="60"></label>
<button class="btn primary wide">Zugriff erlauben</button>
</form>""",
    )

    fun connected(device: String): String =
        page("Gerät verbunden", "<p class=\"ok\">„${esc(device)}“ ist verbunden.</p><p>Sie können zur App zurückkehren und dort speichern.</p>")

    fun connectExpired(): String =
        page("Gerät verbinden", "<p class=\"err\">Diese Anmeldung ist abgelaufen oder schon erledigt.</p><p>Bitte in der App neu beginnen.</p>")

    private fun page(title: String, body: String) = """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Garage – ${esc(title)}</title>
<link rel="icon" href="/static/icon.svg" type="image/svg+xml">
<link rel="icon" href="/static/icon-32.png" sizes="32x32" type="image/png">
<link rel="apple-touch-icon" href="/static/icon-180.png">
<link rel="stylesheet" href="/static/app.css"></head>
<body class="login"><main class="login-box">
<h1><img class="brand-mark" src="/static/icon.svg" alt="">${if (title == "Anmelden") "Garage" else esc(title)}</h1>
$body
</main></body></html>"""

    private fun localForm(withOidc: Boolean) = """
${if (withOidc) "<p class=\"or\">oder mit eigenem Konto</p>" else ""}
<form method="post" action="/auth/local">
<label>Name<input name="name" autocomplete="username" required></label>
<label>Passwort<input name="password" type="password" autocomplete="current-password" required></label>
<label>Code aus der Authenticator-App<input name="code" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9 ]{6,7}" required></label>
<button class="btn wide">Anmelden</button>
</form>"""

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
