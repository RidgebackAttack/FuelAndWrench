package de.spritbuch.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Die Fahrzeugakte entsteht als gültige PDF, auch mit vielen Einträgen über mehrere Seiten. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DossierTest {
    @Test fun buildsPdf() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = ctx.repo
        val v = Vehicle(id = "v1", name = "Testwagen", specs = Specs.encode(listOf(SpecField("vin", "WBA00000000000000"))))
        repo.db.vehicles().upsert(v)
        repeat(80) { i ->
            repo.db.services().upsert(
                ServiceEntry(vehicleId = "v1", timestamp = 1_600_000_000_000L + i * 86_400_000L, odometer = 10_000 + i * 500,
                    title = "Eintrag $i mit etwas längerem Text, der umbrechen muss", cost = 12.5, workshop = "Werkstatt"),
            )
        }
        repo.db.refuels().upsert(Refuel(vehicleId = "v1", odometer = 10_000, amount = 40.0, totalPrice = 70.0))
        val f = Dossier.build(ctx, v)
        val head = f.readBytes().copyOf(5).decodeToString()
        assertTrue("PDF-Kopf", head == "%PDF-")
        assertTrue("Größe ${f.length()}", f.length() > 2_000)
    }
}
