package de.spritbuch.garage

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxyUtil
import ch.qos.logback.core.AppenderBase
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.auth.principal
import io.ktor.server.plugins.origin
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

/** Zeile des Protokolls; [level]: INFO, WARN oder ERROR. */
@Serializable
data class LogLine(val id: Long, val at: Long, val level: String, val source: String, val text: String, val details: String? = null)

@Serializable
data class LogView(val lines: List<LogLine>)

/** Die letzten Meldungen im Speicher, für das Protokoll in der Weboberfläche; vollständig steht alles in `docker compose logs`. */
object LiveLog {
    private const val MAX = 2_000
    private val lines = ArrayDeque<LogLine>()
    private var next = 1L

    @Synchronized fun add(at: Long, level: String, source: String, text: String, details: String?) {
        lines += LogLine(next++, at, level, source, text, details)
        if (lines.size > MAX) lines.removeFirst()
    }

    @Synchronized fun after(id: Long): List<LogLine> = lines.takeLastWhile { it.id > id }
}

/** Nimmt alles auf, was auch in den Container-Logs steht (eingetragen in logback.xml). */
class LiveLogAppender : AppenderBase<ILoggingEvent>() {
    override fun append(e: ILoggingEvent) = LiveLog.add(
        e.timeStamp, e.level.toString(), e.loggerName.substringAfterLast('.'), e.formattedMessage, e.throwableProxy?.let(ThrowableProxyUtil::asString),
    )
}

/** Protokoll für Verwalter: Meldungen nach der Nummer [after], damit die Seite nur Neues holt. */
fun Route.logApi(g: Garage) = get("/log") {
    call.admin(g) ?: return@get
    call.respond(LogView(LiveLog.after(call.request.queryParameters["after"]?.toLongOrNull() ?: 0)))
}

private val requests = LoggerFactory.getLogger("anfragen")

/** Änderungen und Fehler protokollieren; bloßes Lesen, Abgleich (eigene Meldung) und Abrufe der Oberfläche nur, wenn etwas schiefgeht. */
fun Application.logRequests() = intercept(ApplicationCallPipeline.Monitoring) {
    val start = System.nanoTime()
    proceed()
    val status = call.response.status() ?: HttpStatusCode.OK
    val path = call.request.path()
    val quiet = call.request.httpMethod in READING || path == "/api/v1/sync" || path.endsWith("/login/poll")
    if (status.value < 400 && quiet) return@intercept
    val text = "${call.request.httpMethod.value} $path → ${status.value} (${(System.nanoTime() - start) / 1_000_000} ms)${call.who()}"
    if (status.value >= 400) requests.warn(text) else requests.info(text)
}

private val READING = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options, HttpMethod("PROPFIND"))

private fun ApplicationCall.who(): String {
    val name = principal<WebPrincipal>()?.user?.name ?: principal<DevicePrincipal>()?.device?.name
    return " · " + listOfNotNull(name, request.origin.remoteHost).joinToString(" · ")
}
