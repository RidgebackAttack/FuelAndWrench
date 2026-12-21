package de.spritbuch.garage

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64

/**
 * Anmeldung über OpenID Connect (Authorization Code mit PKCE), z. B. gegen Authelia.
 * Die Identität kommt vom userinfo-Endpunkt – Garage fragt ihn selbst über HTTPS ab, deshalb muss das
 * ID-Token nicht zusätzlich geprüft werden.
 */
class Oidc(private val cfg: Config.Oidc, private val redirectUri: String) {

    @Serializable
    private data class Discovery(
        @SerialName("authorization_endpoint") val authorization: String,
        @SerialName("token_endpoint") val token: String,
        @SerialName("userinfo_endpoint") val userinfo: String,
    )

    @Serializable
    private data class TokenResponse(@SerialName("access_token") val accessToken: String)

    @Serializable
    data class UserInfo(
        val sub: String,
        @SerialName("preferred_username") val preferredUsername: String? = null,
        val name: String? = null,
        val email: String? = null,
    ) {
        /** Kontoname in Garage: Benutzername bei Authelia, sonst Mail oder Kennung. */
        val accountName: String get() = preferredUsername ?: email ?: sub
    }

    /** Was zwischen Weiterleitung und Rückkehr im Cookie liegt. */
    @Serializable
    data class Pending(val state: String, val verifier: String)

    private val http = HttpClient(CIO) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }

    @Volatile private var discovery: Discovery? = null

    private suspend fun discovery(): Discovery =
        discovery ?: http.get(cfg.issuer + "/.well-known/openid-configuration").body<Discovery>().also { discovery = it }

    /** Adresse beim Anbieter, zu der der Browser geschickt wird. */
    suspend fun start(): Pair<String, Pending> {
        val p = Pending(randomToken(), randomToken(48))
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(p.verifier.toByteArray()))
        val url = URLBuilder(discovery().authorization).apply {
            parameters.append("response_type", "code")
            parameters.append("client_id", cfg.clientId)
            parameters.append("redirect_uri", redirectUri)
            parameters.append("scope", "openid profile email")
            parameters.append("state", p.state)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
        }.buildString()
        return url to p
    }

    /** Rückkehr vom Anbieter: Code gegen Token tauschen und die Identität abfragen. */
    suspend fun finish(code: String, pending: Pending): UserInfo {
        val d = discovery()
        val basic = Base64.getEncoder().encodeToString("${enc(cfg.clientId)}:${enc(cfg.clientSecret)}".toByteArray())
        val tokenResp = http.submitForm(
            d.token,
            parameters {
                append("grant_type", "authorization_code")
                append("code", code)
                append("redirect_uri", redirectUri)
                append("code_verifier", pending.verifier)
            },
        ) { header(HttpHeaders.Authorization, "Basic $basic") }
        check(tokenResp.status.isSuccess()) { "Token-Abfrage abgelehnt (${tokenResp.status.value})" }
        val token = tokenResp.body<TokenResponse>()
        val info = http.get(d.userinfo) { bearerAuth(token.accessToken) }
        check(info.status.isSuccess()) { "Benutzerdaten abgelehnt (${info.status.value})" }
        return info.body()
    }

    /** RFC 6749 verlangt für Basic-Anmeldung URL-kodierte Kennung und Geheimnis. */
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}
