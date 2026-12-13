package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SpecGroupsTest {
    private fun e(k: String) = SpecField(k, "x")

    @Test
    fun splitsAtSectionsAndLines() {
        val g = SpecGroups.of(
            listOf(
                e("a"), SpecField(Specs.SECTION, "Motor"), e("b"), e("c"),
                SpecField(Specs.LINE, "—"), e("d"), SpecField(Specs.LINE, "—"),
            ),
        )
        assertEquals(listOf(null, "Motor", null), g.map { it.title })
        assertEquals(listOf(1, 2, 1), g.map { it.fields.size })
    }

    @Test
    fun emptySectionStaysVisible() {
        val g = SpecGroups.of(listOf(SpecField(Specs.SECTION, "Leer"), SpecField(Specs.LINE, "—")))
        assertEquals(listOf("Leer"), g.map { it.title })
    }

    @Test
    fun iconKinds() {
        assertEquals("tire", SpecGroups.kind("Reifen"))
        assertEquals("tire", SpecGroups.kind("Dæk"))
        assertEquals("engine", SpecGroups.kind("Motor"))
        assertEquals("fluid", SpecGroups.kind("Öle & Flüssigkeiten"))
        assertEquals("doc", SpecGroups.kind("Papers"))
        assertEquals("other", SpecGroups.kind("Sonstiges"))
    }

    @Test
    fun subGroupStaysInCard() {
        val g = SpecGroups.of(
            listOf(SpecField(Specs.SECTION, "Diff"), e("a"), SpecField(Specs.SUB, "Öl"), e("b"), SpecField(Specs.LINE, "—"), e("c")),
        )
        assertEquals(listOf("Diff", null), g.map { it.title })
        assertEquals(3, g[0].fields.size)
    }
}
