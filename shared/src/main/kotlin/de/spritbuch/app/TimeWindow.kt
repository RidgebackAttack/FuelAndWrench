package de.spritbuch.app

/** Ausschnitt [from]–[to] der Zeitachse einer Fahrt, die von [first] bis [last] dauert; anfangs die ganze Fahrt. */
data class TimeWindow(val first: Long, val last: Long, val from: Long = first, val to: Long = last) {
    val span: Long get() = (to - from).coerceAtLeast(1)
    val zoomed: Boolean get() = from > first || to < last
    val whole: TimeWindow get() = TimeWindow(first, last)
    /** So kurz, dass Uhrzeiten ohne Sekunden sich wiederholen würden. */
    val short: Boolean get() = span < SHORT_MS

    operator fun contains(t: Long) = t in from..to

    /**
     * Um [factor] vergrößern und um [shift] Ausschnittbreiten schieben. Was danach an der Stelle [at] (0–1) steht, lag vorher
     * um [shift] daneben – so bleibt beim Ziehen mit zwei Fingern derselbe Zeitpunkt unter ihnen.
     */
    fun zoom(factor: Float, at: Float, shift: Float = 0f): TimeWindow {
        val total = last - first
        val size = (span / factor.toDouble()).toLong().coerceIn(minOf(MIN_MS, total), total)
        val start = (from + (at - shift).toDouble() * span - at.toDouble() * size).toLong().coerceIn(first, last - size)
        return copy(from = start, to = start + size)
    }

    private companion object {
        const val MIN_MS = 30_000L
        const val SHORT_MS = 300_000L
    }
}
