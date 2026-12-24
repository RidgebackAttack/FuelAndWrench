package de.spritbuch.app

import java.net.URI

/** QR-Code eines digitalen Kassenbons: Link erkennen und auf der Seite des Anbieters das PDF finden. */
object ReceiptLink {
    /** Link aus dem QR-Code; null, wenn etwas anderes darin steht. Unverschlüsselte Adressen werden auf https gehoben. */
    fun url(qr: String): String? {
        val t = qr.trim()
        val u = runCatching { URI(t) }.getOrNull() ?: return null
        if (u.host.isNullOrBlank() || u.userInfo != null) return null
        return when (u.scheme?.lowercase()) {
            "https" -> t
            "http" -> "https" + t.substring(4)
            else -> null
        }
    }

    /** Prüfcode der Kasse fürs Finanzamt (gedruckte Bons): Beträge je Steuersatz, aber weder Menge noch Sorte. */
    fun isFiscal(qr: String): Boolean = Regex("""^V\d;""").containsMatchIn(qr.trim())

    fun host(url: String): String = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.") ?: url

    private val target = Regex("""["'(]([^"'()<>\s]{1,600})["')]""")
    private val pdf = Regex("""\.pdf($|[?#])|[/=_-]pdf($|[/?&#])""", RegexOption.IGNORE_CASE)
    private val other = Regex("""datenschutz|privacy|impressum|imprint|\bagb\b|terms|bedingung|cookie|flyer|prospekt""", RegexOption.IGNORE_CASE)

    /** Adressen auf der Seite [html], hinter denen der Bon als PDF liegen kann; [base] = Adresse der Seite. */
    fun pdfLinks(html: String, base: String, max: Int = 4): List<String> {
        val text = html.replace("\\/", "/").replace("\\u002F", "/", ignoreCase = true).replace("&amp;", "&")
        return target.findAll(text).map { it.groupValues[1] }
            .filter { pdf.containsMatchIn(it) && !other.containsMatchIn(it) }
            .mapNotNull { l -> runCatching { URI(base).resolve(l).toString() }.getOrNull() }
            .filter { it.startsWith("https://") }
            .distinct().take(max).toList()
    }
}
