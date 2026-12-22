package de.spritbuch.garage

/** Anmeldeseite (vom Server erzeugt, damit sie ohne JavaScript funktioniert). Aussehen aus /static/app.css. */
object Pages {
    fun login(cfg: Config, error: String?): String = """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Garage – Anmelden</title>
<link rel="icon" href="/static/icon.svg" type="image/svg+xml">
<link rel="icon" href="/static/icon-32.png" sizes="32x32" type="image/png">
<link rel="apple-touch-icon" href="/static/icon-180.png">
<link rel="stylesheet" href="/static/app.css"></head>
<body class="login"><main class="login-box">
<h1><img class="brand-mark" src="/static/icon.svg" alt="">Garage</h1>
${if (error != null) "<p class=\"err\">${esc(error)}</p>" else ""}
${cfg.oidc?.let { "<a class=\"btn primary wide\" href=\"/auth/oidc\">${esc(it.buttonLabel)}</a>" } ?: ""}
${if (cfg.localLogin) localForm(cfg.oidc != null) else ""}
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
