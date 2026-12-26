package de.spritbuch.app

import android.os.Bundle
import android.os.Parcel
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Felder, Bündel und Reihenfolge im Steckbrief-Formular, ohne Oberfläche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class SpecsFormTest {
    private val specs = listOf(
        SpecField("oil_spec", "5W-30"), SpecField(Specs.LINE, "—"), SpecField(Specs.CUSTOM, "Rot", "Farbe"),
        SpecField(Specs.SECTION, "Bremsen"), SpecField("battery", "70 Ah"), SpecField(Specs.CUSTOM, "12345", "Beläge"),
        SpecField(Specs.SUB, "hinten"), SpecField(Specs.CUSTOM, "67890", "Scheiben"),
    )
    private val form = form(specs)
    private fun form(specs: List<SpecField>) = SpecsForm().apply { fill(Vehicle(name = "Kombi", specs = Specs.encode(specs))) }

    /** Kurzform: Überschriften in Klammern, sonst „Name=Wert“. */
    private fun SpecsForm.text() = toSpecs().joinToString(" ") { f ->
        when {
            f.k == Specs.LINE -> "—"
            f.isSection -> "[${f.v}]"
            f.isSub -> "(${f.v})"
            else -> "${if (f.k == Specs.CUSTOM) f.label else f.k}=${f.v}"
        }
    }
    private fun SpecsForm.id(label: String) = sequence.first { label(it) == label || title(it) == label }

    @Test fun unchanged() = assertEquals(specs, form.toSpecs())

    @Test fun survivesParceling() {
        form.addBundle()
        val saved = with(formSaver(::SpecsForm)) { SaverScope { true }.save(form) }!!
        val parcel = Parcel.obtain()
        parcel.writeBundle(Bundle().apply { putSerializable("form", saved) })
        parcel.setDataPosition(0)
        @Suppress("DEPRECATION", "UNCHECKED_CAST")
        val after = formSaver(::SpecsForm).restore(parcel.readBundle(javaClass.classLoader)!!.getSerializable("form") as HashMap<String, Any?>)!!
        assertEquals(form.sequence, after.sequence)
        assertEquals(form.bundles, after.bundles)
        assertEquals(specs, after.toSpecs())
    }

    @Test fun newFieldsStayOutsideTheBundles() {
        form.setValue("tire_size_front", "225/50 R17")
        form.addOwn()
        val own = form.own.last().id
        form.setTitle(own, "Lack")
        form.setValue(own, "Blau")
        assertEquals("oil_spec=5W-30 — Farbe=Rot tire_size_front=225/50 R17 Lack=Blau [Bremsen] battery=70 Ah Beläge=12345 (hinten) Scheiben=67890", form.text())
    }

    @Test fun withoutBundlesNewFieldsComeLast() {
        val form = form(specs.take(3))
        form.setValue("battery", "70 Ah")
        assertEquals("oil_spec=5W-30 — Farbe=Rot battery=70 Ah", form.text())
    }

    @Test fun fieldsAndSubBundlesGoWhereTheyWereAdded() {
        val brakes = form.id("Bremsen")
        form.addField(brakes, "Flüssigkeit")
        form.setValue(form.own.last().id, "DOT 4")
        form.addField(form.id("hinten"), "Sättel")
        form.setValue(form.own.last().id, "111")
        form.addSub(brakes)
        val sub = form.sequence.last()
        form.setTitle(sub, "vorne")
        form.addField(sub, "Scheiben")
        assertFalse("ohne Wert erscheint das Unterbündel nicht", "(vorne)" in form.text())
        form.setValue(form.own.last().id, "222")
        assertEquals("oil_spec=5W-30 — Farbe=Rot [Bremsen] battery=70 Ah Beläge=12345 Flüssigkeit=DOT 4 (hinten) Scheiben=67890 Sättel=111 (vorne) Scheiben=222", form.text())
    }

    @Test fun newBundleNeedsContentButNoName() {
        form.addBundle()
        val bundle = form.bundles.last()
        assertEquals(specs, form.toSpecs())
        form.addField(bundle, "Birne")
        form.setValue(form.own.last().id, "H7")
        assertTrue(form.text().endsWith("[${str(R.string.specs_bundle_unnamed)}] Birne=H7"))
        form.addLine()
        assertTrue(form.text().endsWith("Birne=H7 —"))
    }

    /** Beim Umtippen ist der Name kurz leer; erst „Überschrift leeren“ in der Reihenfolge macht eine Linie daraus. */
    @Test fun emptyNameKeepsTheBundle() {
        val brakes = form.id("Bremsen")
        form.setTitle(brakes, "")
        assertEquals(listOf(brakes), form.bundles)
        form.setTitle(brakes, "Bremse")
        assertTrue("[Bremse]" in form.text())
        form.setHeading(brakes, "")
        assertEquals(emptyList<String>(), form.bundles)
        assertTrue("Farbe=Rot — battery=70 Ah" in form.text())
        form.setHeading(brakes, "Bremsen")
        assertEquals(specs, form.toSpecs())
    }

    @Test fun removing() {
        form.remove(form.id("Beläge"))
        assertEquals("oil_spec=5W-30 — Farbe=Rot [Bremsen] battery=70 Ah (hinten) Scheiben=67890", form.text())
        form.removeBundle(form.id("hinten"))
        assertEquals("oil_spec=5W-30 — Farbe=Rot [Bremsen] battery=70 Ah", form.text())
        form.removeBundle(form.id("Bremsen"))
        assertEquals("vordefinierte Felder bleiben ausgefüllt", "oil_spec=5W-30 — Farbe=Rot battery=70 Ah", form.text())
        form.remove("battery")
        assertEquals("oil_spec=5W-30 — Farbe=Rot", form.text())
    }

    @Test fun removingAHeadingKeepsItsFields() {
        form.remove(form.id("Bremsen"))
        assertEquals("oil_spec=5W-30 — Farbe=Rot battery=70 Ah Beläge=12345 (hinten) Scheiben=67890", form.text())
    }

    @Test fun emptyFieldsStayInTheirBundleWhenReordering() {
        form.addField(form.id("Bremsen"), "Teilenummer")
        val empty = form.own.last().id
        form.addBundle()
        form.addField(form.bundles.last(), "Birne")
        val bulb = form.own.last().id
        form.reorder(form.filled.toMutableList().also { it.add(0, it.removeAt(2)) })
        assertTrue(empty in form.members(form.id("Bremsen")))
        assertEquals(listOf(bulb), form.members(form.bundles.last()))
        form.setValue(empty, "999")
        assertEquals("Farbe=Rot oil_spec=5W-30 — [Bremsen] battery=70 Ah Beläge=12345 Teilenummer=999 (hinten) Scheiben=67890", form.text())
    }
}
