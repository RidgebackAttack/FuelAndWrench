package de.spritbuch.garage

import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.forms.submitForm
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder

/** Neues Konto [name] und ein Browser, in dem es angemeldet ist. */
suspend fun ApplicationTestBuilder.browser(g: Garage, name: String, admin: Boolean = false): Pair<User, HttpClient> {
    val c = g.users.createLocal(name, admin)
    val web = createClient { install(HttpCookies) }
    val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
    web.submitForm("/auth/local", parameters { append("name", name); append("password", c.password); append("code", code) })
    return c.user to web
}
