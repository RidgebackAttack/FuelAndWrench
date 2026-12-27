package de.spritbuch.app

import kotlin.math.roundToInt

/**
 * Nachgebaute BMW-Motorsteuerung: gibt ihre [values] genormt gar nicht und einfach ([plain]) oder nur über die Leseliste heraus.
 * Den Druck im Saugrohr misst sie je nach Wert mit 6 oder 10 bar Messbereich.
 */
class FakeDde(private val plain: Boolean = false, private val values: () -> Map<DdeValue, Double>) {
    private var addressed = false
    /** Mehrteilige Anfrage, soweit sie da ist. */
    private var request = ""
    private var size = 0
    private var list: List<Int> = emptyList()
    /** Folge-Rahmen kommen über eine träge Verbindung zu spät und werden verworfen. */
    @Volatile var framesLate = false
    /** Der Adapter kann lange Anfragen in einem Stück senden (OBDLink). */
    @Volatile var sendsAtOnce = true
    /** Legt keine Leseliste mehr an, bis der Adapter neu startet. */
    @Volatile var stuck = false
    /** So oft wurde die Leseliste angelegt. */
    var defined = 0
        private set

    fun address(c: String) {
        addressed = c == "ATSH7E0"
        if (c == "ATZ") stuck = false
    }

    /** Zündung aus: Die Leseliste ist weg. */
    fun ignitionOff() { list = emptyList() }

    fun reply(c: String): String? = when {
        c.startsWith(AT_ONCE) -> if (sendsAtOnce) define(c.removePrefix(AT_ONCE)) else "?"
        !addressed -> null
        c == Dde.READ_LIST -> if (list.isEmpty()) REFUSED else answer("62F303" + list.joinToString("") { raw(it)!! })
        c == Dde.CLEAR_LIST -> { list = emptyList(); "6C03F303" }
        c.startsWith("22") && c.length == 6 -> raw(c.drop(2).toInt(16))?.takeIf { plain }?.let { answer("62" + c.drop(2) + it) } ?: REFUSED
        c.startsWith("10") -> { size = 2 * c.substring(2, 4).toInt(16); request = c.drop(4); "300002AAAAAAAAAA" }
        c.startsWith("2") && c.length == 16 && framesLate -> { request = ""; null }
        c.startsWith("2") && c.length == 16 && request.isNotEmpty() -> { request += c.drop(2); if (request.length >= size) define(request.take(size)) else "" }
        else -> null
    }

    private fun define(r: String): String {
        request = ""
        check(r.startsWith("2C01F303"))
        val wanted = r.drop(8).chunked(8).map { check(it.endsWith("0102")); it.take(4).toInt(16) }
        if (stuck || wanted.any { raw(it) == null }) return "037F2C31AAAAAAAA"
        list = wanted
        defined++
        return "037F2C78\r046C01F303AAAAAA"
    }

    private fun raw(did: Int): String? = values().entries.firstOrNull { it.key.did == did }?.let { (value, x) ->
        val zero = value.convert(0)
        "%04X".format(((x - zero) / (value.convert(1) - zero)).roundToInt())
    }

    /** Eine Zeile oder, über sieben Bytes, mit Länge und Zeilennummern, wie der Adapter es ausgibt. */
    private fun answer(hex: String): String {
        if (hex.length <= 14) return hex
        val rows = listOf(hex.take(12)) + hex.drop(12).chunked(14).map { it.padEnd(14, 'A') }
        return "%03X".format(hex.length / 2) + rows.withIndex().joinToString("") { (i, row) -> "\r%X:$row".format(i) }
    }

    private companion object {
        const val REFUSED = "7F2231"
        const val AT_ONCE = "STPX h:7E0, d:"
    }
}
