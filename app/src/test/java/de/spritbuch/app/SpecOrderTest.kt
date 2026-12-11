package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpecOrderTest {
    // „S…“ = Abschnitt mit Überschrift, „L…“ = Linie, sonst Einträge; jede Zeile 10 hoch
    private val isSep = { id: String -> id.startsWith("S") || id.startsWith("L") }
    private val isHeader = { id: String -> id.startsWith("S") }
    private val h = { l: List<String> -> l.size * 10 }
    private val list = listOf("a", "S1", "b", "c", "S2", "d", "L1", "e")

    @Test fun blockOfHeaderTakesItsEntries() {
        assertEquals(listOf("S1", "b", "c"), SpecOrder.block(list, "S1", isSep, isHeader))
        assertEquals(listOf("S2", "d"), SpecOrder.block(list, "S2", isSep, isHeader))
        assertEquals(listOf("L1"), SpecOrder.block(list, "L1", isSep, isHeader))
    }

    @Test fun entrySwapsWithNeighbourAndCanLeaveSection() {
        val (l, shift) = SpecOrder.step(list, "c", 6f, h, isSep, isHeader)!!
        assertEquals(listOf("a", "S1", "b", "S2", "c", "d", "L1", "e"), l)
        assertEquals(-10f, shift, 0f)
    }

    @Test fun smallMoveDoesNothing() {
        assertNull(SpecOrder.step(list, "c", 4f, h, isSep, isHeader))
    }

    @Test fun sectionJumpsOverWholeNextSection() {
        // S1-Block ziehen nach unten: Nachbar ist der ganze Abschnitt S2 (Höhe 20) – erst ab 10 tauschen
        assertNull(SpecOrder.step(list, "S1", 9f, h, isSep, isHeader))
        val (l, _) = SpecOrder.step(list, "S1", 11f, h, isSep, isHeader)!!
        assertEquals(listOf("a", "S2", "d", "S1", "b", "c", "L1", "e"), l)
    }

    @Test fun sectionMovesUpOverWholePreviousSection() {
        val (l, _) = SpecOrder.step(list, "S2", -16f, h, isSep, isHeader)!!
        assertEquals(listOf("a", "S2", "d", "S1", "b", "c", "L1", "e"), l)
    }

    @Test fun lineMovesAlone() {
        val (l, _) = SpecOrder.step(list, "L1", -6f, h, isSep, isHeader)!!
        assertEquals(listOf("a", "S1", "b", "c", "S2", "L1", "d", "e"), l)
    }
}
