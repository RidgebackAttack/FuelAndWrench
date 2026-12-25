package de.spritbuch.app

/** Nachgebaute BMW-Motorsteuerung: gibt die Öltemperatur genormt gar nicht und einfach ([plain]) oder nur über die Leseliste heraus. */
class FakeDde(private val plain: Boolean = false, private val celsius: () -> Double) {
    private var addressed = false
    private var asked = ""
    /** So oft wurde die Leseliste angelegt. */
    var defined = 0
        private set
    private var list = false

    fun address(c: String) { addressed = c == "ATSH7E0" }

    fun reply(c: String): String? {
        if (!addressed) return null
        val value = "%04X".format(((celsius() + 100) * 100).toInt())
        return when {
            c == BmwOil.READ -> if (plain) "624517$value" else "7F2231"
            c == BmwOil.READ_LIST -> if (list) "62F303$value" else "7F2231"
            c == BmwOil.CLEAR_LIST -> { list = false; "6C03F303" }
            c.startsWith("1008") -> { asked = c.drop(4); "300002AAAAAAAAAA" }
            c.startsWith("21") && asked + c.substring(2, 6) == BmwOil.DEFINE_LIST -> { list = true; defined++; "037F2C78\r046C01F303AAAAAA" }
            else -> null
        }
    }
}
