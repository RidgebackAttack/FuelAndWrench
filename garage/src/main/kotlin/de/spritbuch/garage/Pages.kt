package de.spritbuch.garage

/** Anmelden und Gerät verbinden (vom Server erzeugt, damit es ohne JavaScript funktioniert). Aussehen aus /static/app.css. */
object Pages {
    fun login(cfg: Config, mail: Boolean, error: String?): String = page(
        "Anmelden",
        listOfNotNull(
            error?.let { "<p class=\"err\">${esc(it)}</p>" },
            cfg.oidc?.let { "<a class=\"btn primary wide\" href=\"/auth/oidc\">Anmelden</a>" },
            if (cfg.localLogin) localForm(cfg.oidc != null) + (if (mail) "<p class=\"forgot\"><a href=\"/vergessen\">Passwort vergessen?</a></p>" else "") else null,
        ).joinToString("\n"),
    )

    fun forgotten(): String = page(
        "Passwort vergessen",
        """<p>Garage schickt Ihnen einen Link, über den Sie ein neues Passwort festlegen.</p>
<form method="post"><label>Name oder Mailadresse<input name="name" autocomplete="username" required autofocus maxlength="254"></label>
<button class="btn primary wide">Link anfordern</button></form>
<p class="forgot"><a href="/login">Zurück zur Anmeldung</a></p>""",
    )

    fun forgottenSent(): String = page(
        "Link unterwegs",
        """<p>Gibt es ein Konto mit diesen Angaben und einer Mailadresse, ist die Mail in wenigen Minuten da. Bitte sehen Sie auch im Spam-Ordner nach.</p>
<p class="muted">Kommt nichts an, hilft Ihnen der Verwalter Ihrer Garage weiter.</p><p class="forgot"><a href="/login">Zurück zur Anmeldung</a></p>""",
    )

    /** Passwort festlegen: nach „vergessen“ mit dem bisherigen Code, nach einer Einladung mit neuem QR-Code. */
    fun setPassword(link: AccessLink, error: String?): String {
        val setup = link.secret?.let { s ->
            val qr = Qr.of(Totp.uri(link.user.name, s))
            """<p>Ihr Benutzername: <b>${esc(link.user.name)}</b></p><p><b>1.</b> Diesen Code mit einer Authenticator-App scannen:</p>
<svg class="qr" viewBox="0 0 ${qr.size} ${qr.size}" role="img" aria-label="QR-Code für die Authenticator-App" shape-rendering="crispEdges"><rect width="${qr.size}" height="${qr.size}" fill="#fff"/><path d="${qr.path}" fill="#000"/></svg>
<p class="muted">Am Handy geöffnet? Dann <a href="${esc(Totp.uri(link.user.name, s))}">direkt in die App übernehmen</a> oder diesen Schlüssel eintippen:<br><code>${s.chunked(4).joinToString(" ")}</code></p>
<p><b>2.</b> Passwort wählen und mit dem Code aus der App bestätigen:</p>"""
        } ?: "<p>Neues Passwort für <b>${esc(link.user.name)}</b></p>"
        return page(
            if (link.secret != null) "Zugang einrichten" else "Neues Passwort",
            """${error?.let { "<p class=\"err\">${esc(it)}</p>" }.orEmpty()}$setup
<form method="post"><input type="hidden" autocomplete="username" value="${esc(link.user.name)}">
<label>Neues Passwort <span class="muted">(mindestens 10 Zeichen)</span><input name="password" type="password" autocomplete="new-password" required minlength="10"></label>
<label>Passwort wiederholen<input name="repeat" type="password" autocomplete="new-password" required></label>
<label>Code aus der Authenticator-App<input name="code" inputmode="numeric" autocomplete="one-time-code" pattern="[0-9 ]{6,7}" required></label>
<button class="btn primary wide">Speichern</button></form>
${if (link.secret == null) "<p class=\"muted\">Haben Sie die Authenticator-App nicht mehr, kann Ihnen der Verwalter eine neue Einladung schicken.</p>" else ""}""",
        )
    }

    fun passwordSet(): String = page("Geschafft", "<p class=\"ok\">Ihr Passwort ist gespeichert.</p><a class=\"btn primary wide\" href=\"/login\">Zur Anmeldung</a>")

    fun linkExpired(): String = page(
        "Link abgelaufen",
        "<p class=\"err\">Dieser Link ist abgelaufen oder schon benutzt.</p><p>Auf der Anmeldeseite können Sie einen neuen anfordern, bei einer Einladung hilft der Verwalter.</p><a class=\"btn wide\" href=\"/login\">Zur Anmeldung</a>",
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
