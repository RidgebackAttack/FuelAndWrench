package de.spritbuch.garage

import jakarta.mail.Authenticator
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.Message as MimeType
import jakarta.mail.MessagingException
import jakarta.mail.PasswordAuthentication
import jakarta.mail.SendFailedException
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kotlinx.serialization.Serializable
import java.util.Properties

/** Zugang zum Mailserver (SMTP). [security]: „starttls“, „ssl“ oder „none“ (nur im eigenen Netz). */
@Serializable
data class MailConfig(
    val host: String, val port: Int = 587, val security: String = "starttls", val username: String = "", val password: String = "",
    val from: String, val fromName: String = "Garage",
)

/** Inhalt einer Mail: Absätze, dazu höchstens ein Knopf und ein Hinweis darunter. */
class Letter(val subject: String, val paragraphs: List<String>, val button: Pair<String, String>? = null, val hint: String = "")

/** Mailversand; die Einstellungen liegen in der Datenbank und gelten sofort. */
class Mailer(private val db: Db) {
    fun config(): MailConfig? = db.readSetting(KEY)?.let { Records.json.decodeFromString(MailConfig.serializer(), it) }
    fun save(c: MailConfig?) = db.writeSetting(KEY, c?.let { Records.json.encodeToString(MailConfig.serializer(), it) })

    /** Verschickt sofort; Fehler kommen als lesbare [IllegalArgumentException]. */
    fun send(to: String, letter: Letter) {
        val c = requireNotNull(config()) { "Der Mailversand ist noch nicht eingerichtet." }
        try {
            Transport.send(message(c, to, letter))
        } catch (e: AuthenticationFailedException) {
            throw IllegalArgumentException("Der Mailserver lehnt die Anmeldung ab. Stimmen Benutzername und Passwort? Bei Konten mit Zwei-Faktor-Anmeldung braucht es ein App-Passwort.")
        } catch (e: SendFailedException) {
            throw IllegalArgumentException("Der Mailserver nimmt die Mail nicht an: ${reason(e)}. Oft passt die Absenderadresse nicht zum Konto.")
        } catch (e: MessagingException) {
            throw IllegalArgumentException("Der Mailserver ist nicht erreichbar oder antwortet nicht wie erwartet: ${reason(e)}. Bitte Server, Port und Verschlüsselung prüfen.")
        }
    }

    private fun reason(e: MessagingException) = (generateSequence(e as Exception) { (it as? MessagingException)?.nextException }.last().message ?: "unbekannter Fehler")
        .lines().first().trim().trimEnd('.').take(200)

    private fun message(c: MailConfig, to: String, letter: Letter): MimeMessage {
        val p = Properties().apply {
            put("mail.smtp.host", c.host)
            put("mail.smtp.port", c.port.toString())
            put("mail.smtp.auth", c.username.isNotEmpty().toString())
            put("mail.smtp.ssl.checkserveridentity", "true")
            if (c.security == "ssl") put("mail.smtp.ssl.enable", "true")
            // Ohne Verschlüsselung lieber gar nicht senden als das Passwort offen übertragen
            if (c.security == "starttls") { put("mail.smtp.starttls.enable", "true"); put("mail.smtp.starttls.required", "true") }
            listOf("connectiontimeout", "timeout", "writetimeout").forEach { put("mail.smtp.$it", "15000") }
        }
        val login = object : Authenticator() { override fun getPasswordAuthentication() = PasswordAuthentication(c.username, c.password) }
        return MimeMessage(Session.getInstance(p, if (c.username.isEmpty()) null else login)).apply {
            setFrom(InternetAddress(c.from, c.fromName, "UTF-8"))
            setRecipient(MimeType.RecipientType.TO, InternetAddress(to, true))
            setSubject(letter.subject, "UTF-8")
            setHeader("Auto-Submitted", "auto-generated")
            setContent(MimeMultipart("alternative").apply {
                addBodyPart(MimeBodyPart().apply { setText(plain(letter), "UTF-8") })
                addBodyPart(MimeBodyPart().apply { setContent(html(letter), "text/html; charset=UTF-8") })
            })
            saveChanges()
        }
    }

    companion object {
        private const val KEY = "mail"

        /** Genau eine gültige Adresse; der Rest entscheidet sich beim Zustellen. */
        fun address(s: String): String {
            val a = s.trim()
            require(a.length <= 254 && Regex("""[^\s@<>,;:"]+@[^\s@<>,;:"]+\.[^\s@<>,;:"]+""").matches(a)) { "Das ist keine gültige Mailadresse." }
            return a
        }

        fun plain(l: Letter): String =
            (l.paragraphs + listOfNotNull(l.button?.let { (text, url) -> "$text:\n$url" }, l.hint.ifEmpty { null }) + "-- \nGarage für Fuel & Wrench").joinToString("\n\n")

        fun html(l: Letter): String {
            val e = Pages::esc
            val body = l.paragraphs.joinToString("") { "<p style=\"margin:0 0 14px\">${e(it)}</p>" }
            val button = l.button?.let { (text, url) ->
                """<p style="margin:22px 0"><a href="${e(url)}" style="display:inline-block;background:#f2b544;color:#1d1500;font-weight:bold;text-decoration:none;padding:12px 22px;border-radius:10px">${e(text)}</a></p>
<p style="margin:0 0 14px;font-size:13px;color:#566781">Falls der Knopf nicht geht, diese Adresse in den Browser kopieren:<br><span style="word-break:break-all">${e(url)}</span></p>"""
            }.orEmpty()
            val hint = if (l.hint.isEmpty()) "" else """<p style="margin:18px 0 0;padding-top:14px;border-top:1px solid #dfe7f1;font-size:13px;color:#566781">${e(l.hint)}</p>"""
            return """<!DOCTYPE html><html lang="de"><head><meta charset="utf-8"></head><body style="margin:0;padding:24px 12px;background:#e9eff7;font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:1.5;color:#13233c">
<div style="max-width:520px;margin:0 auto;background:#ffffff;border-radius:16px;overflow:hidden"><div style="background:#0a1a33;color:#ffffff;padding:18px 26px;font-size:20px;font-weight:bold">Garage</div>
<div style="padding:24px 26px 26px"><h1 style="margin:0 0 16px;font-size:20px">${e(l.subject)}</h1>$body$button$hint</div></div></body></html>"""
        }
    }
}
