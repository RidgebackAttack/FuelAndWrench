package de.spritbuch.app

import android.os.Bundle
import android.os.Parcel
import androidx.compose.runtime.saveable.SaverScope
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rechnen, Sichern und Übernehmen im Betankungsformular, ohne Oberfläche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class RefuelFormTest {
    private val car = Vehicle(id = "v1", name = "Kombi", defaultFuelType = "Diesel")

    private fun data(r: Refuel, v: Vehicle = car) = RefuelData(r, v, lastOdometer = null, brands = emptyList(), vehicles = emptyList())
    private fun form(r: Refuel, v: Vehicle = car) = RefuelForm().apply { fill(data(r, v)) }
    private fun review(fuel: String? = null, date: Triple<Int, Int, Int>? = null) = ScanReview(emptyMap(), fuel, date, emptyList())

    /** Wie beim Neuerstellen der Activity: durch ein Paket und zurück. */
    @Test fun everythingSurvivesParceling() {
        val r = Refuel(
            id = "r", vehicleId = "v1", timestamp = 1_780_000_000_000L, odometer = 3000, amount = 50.0, totalPrice = 80.0, fullTank = false, missedPrevious = true,
            fuelType = "Diesel", stationBrand = "Nordoel", latitude = 50.1, longitude = 8.2, extras = "Anhänger|Klimaanlage", drivingStyle = "Sparsam",
            note = "Notiz", obcConsumption = 6.4, attachments = "a.pdf|b.jpg",
        )
        val before = form(r).apply { scanStation = "Aral"; receiptLink = "https://bon.example.org/1" }
        val saved = with(formSaver(::RefuelForm)) { SaverScope { true }.save(before) }!!
        val parcel = Parcel.obtain()
        parcel.writeBundle(Bundle().apply { putSerializable("form", saved) })
        parcel.setDataPosition(0)
        @Suppress("DEPRECATION", "UNCHECKED_CAST")
        val after = formSaver(::RefuelForm).restore(parcel.readBundle(javaClass.classLoader)!!.getSerializable("form") as HashMap<String, Any?>)!!
        assertEquals(r, after.toRefuel(data(r)))
        assertEquals(listOf(true, "Aral", "https://bon.example.org/1", "Diesel"), listOf(after.loaded, after.scanStation, after.receiptLink, after.fuelOnlyType))
    }

    @Test fun missingInputs() {
        val f = form(Refuel(vehicleId = "v1"))
        assertEquals(R.string.err_enter_odometer, f.missing)
        f.odometer = "1.500"
        assertEquals(R.string.err_enter_amount, f.missing)
        f.amount = "40"
        assertNull(f.missing)
        f.payCur = "DKK"
        assertEquals(R.string.fx_need_rate, f.missing)
        f.fxRate = "7,46"
        assertNull(f.missing)
    }

    @Test fun totalFromPriceAndPriceFromTotal() {
        val f = form(Refuel(vehicleId = "v1", odometer = 1500))
        f.amount = "40"
        f.ppu = "1,559"
        f.computeTotal()
        assertEquals("62,36", f.total)
        f.total = "60"
        f.computePrice()
        assertEquals("1,500", f.ppu)
        f.total = ""
        assertEquals("ohne Gesamtbetrag zählt der Preis", 60.0, f.toRefuel(data(Refuel())).totalPrice, 0.001)
    }

    @Test fun receiptFillsTheMissingValue() {
        val f = form(Refuel(vehicleId = "v1", odometer = 1500, fuelType = "Diesel"))
        f.apply(mapOf(ScanTarget.AMOUNT to 40.0, ScanTarget.TOTAL to 62.0), review(), car)
        assertEquals(listOf("40,00", "1,550", "62,00"), listOf(f.amount, f.ppu, f.total))
        f.apply(mapOf(ScanTarget.AMOUNT to 20.0, ScanTarget.PRICE to 1.6), review(), car)
        assertEquals("32,00", f.total)
        // Nur die Menge vom Bon: Preis bleibt, Betrag folgt – beides passt zusammen
        f.apply(mapOf(ScanTarget.AMOUNT to 30.0), review(), car)
        assertEquals(listOf("30,00", "1,600", "48,00"), listOf(f.amount, f.ppu, f.total))
    }

    @Test fun receiptSetsStationCurrencyAndDate() {
        val now = Calendar.getInstance()
        val f = form(Refuel(vehicleId = "v1", stationBrand = "Shell", fuelType = "Diesel"))
        f.scanCurrency = "DKK"; f.scanStation = "Q8"; f.scanAddress = "Havnevej 1"
        f.apply(emptyMap(), review("HVO100", Triple(2026, 3, 5)), car)
        assertEquals(listOf("DKK", "Q8", "Havnevej 1", "HVO100"), listOf(f.payCur, f.brand, f.address, f.fuelType))
        val day = Calendar.getInstance().apply { timeInMillis = f.timestamp }
        assertEquals(listOf(2026, 2, 5), listOf(day[Calendar.YEAR], day[Calendar.MONTH], day[Calendar.DAY_OF_MONTH]))
        val before = f.timestamp
        f.scanCurrency = "EUR"
        f.apply(emptyMap(), review(date = Triple(now[Calendar.YEAR] + 1, 1, 1)), car)
        assertEquals("eigene Währung, kein Datum in der Zukunft", "" to before, f.payCur to f.timestamp)
    }
}
