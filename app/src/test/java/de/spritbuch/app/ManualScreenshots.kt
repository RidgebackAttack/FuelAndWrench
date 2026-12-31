package de.spritbuch.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Calendar
import java.util.Random
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Erzeugt die Screenshots für das Handbuch (docs/manual) – mit erfundenen Beispieldaten, ohne echte
 * Kennzeichen, Adressen oder Standorte. Läuft nur mit `gradle :app:testReleaseUnitTest -Pmanual
 * --tests '*ManualScreenshots*'`; Bilder landen in app/build/manual/<sprache>/.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManualScreenshots {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val db get() = ctx.repo.db
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var dir: File
    private val failed = mutableListOf<String>()

    @After fun close() {
        scenario?.close()
    }

    @Test @Config(qualifiers = "de-w393dp-h852dp-xhdpi") fun german() = shoot("de")
    @Test @Config(qualifiers = "en-w393dp-h852dp-xhdpi") fun english() = shoot("en")
    @Test @Config(qualifiers = "da-w393dp-h852dp-xhdpi") fun danish() = shoot("da")

    /** Kontrollbild im dunklen Design (nur als Artefakt, nicht im Handbuch). */
    @Test @Config(qualifiers = "de-w393dp-h852dp-night-xhdpi") fun germanDark() {
        assumeTrue(System.getProperty("fw.manual") == "true")
        dir = File(System.getProperty("fw.manualDir") ?: "build/manual", "check-dark").apply { mkdirs() }
        DemoData.seed(db)
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitText(DemoData.CAR_NAME)
        step("05-service-dark") { go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)); click(s(R.string.tab_service)); waitText(s(R.string.tire_sets)) }
    }

    /** Querformat (Telefon quer): Liste nebeneinander, ein Fahrzeug, Übersicht und Listen zweispaltig. */
    @Test @Config(qualifiers = "de-w852dp-h393dp-land-xhdpi") fun germanLandscape() {
        assumeTrue(System.getProperty("fw.manual") == "true")
        dir = File(System.getProperty("fw.manualDir") ?: "build/manual", "de").apply { mkdirs() }
        DemoData.seed(db)
        DemoData.seedDocuments(ctx, db)
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitText(DemoData.CAR_NAME)
        step("25-land-vehicles") { }
        step("25b-land-single") { Prefs(ctx).visibleVehicles = setOf(DemoData.CAR); go("vehicles"); waitText(DemoData.CAR_NAME) }
        step("25c-land-overview") { Prefs(ctx).visibleVehicles = null; go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)) }
        step("25d-land-refuels") { click(s(R.string.tab_refuels_short)); waitText("2026", true) }
        step("25e-land-service") { click(s(R.string.tab_service)); waitText(s(R.string.tire_sets)) }
        step("25f-land-trip") {
            demoTrips()
            Prefs(ctx).tripCurves = (EngineValue.entries.map { it.key } + "speed").toSet()
            go("tripMap/demo-trip-5"); waitText(s(R.string.speed_hint))
            rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        }
        step("27f-live-land") {
            org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
            ObdPrefs.setWays(ctx, DemoData.CAR, DriveSimulation.WAYS)
            Prefs(ctx).run { liveValues = fourValues; liveX = 0.02f; liveY = 0.95f }
            LiveTile(ctx).run { toggle(DemoData.CAR); demoValues(boost = 192); demoValues() }
            overlayShot = true
        }
    }

    /** Tablet quer: zwei Fahrzeuge füllen die Breite (hochkant bleiben sie untereinander). */
    @Test @Config(qualifiers = "de-w1280dp-h800dp-land-hdpi") fun germanTablet() {
        assumeTrue(System.getProperty("fw.manual") == "true")
        dir = File(System.getProperty("fw.manualDir") ?: "build/manual", "de").apply { mkdirs() }
        DemoData.seed(db)
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitText(DemoData.CAR_NAME)
        step("26-tablet-vehicles") { }
    }

    private fun s(id: Int) = ctx.getString(id)

    private fun shoot(lang: String) {
        assumeTrue(System.getProperty("fw.manual") == "true")
        dir = File(System.getProperty("fw.manualDir") ?: "build/manual", lang).apply { mkdirs() }
        DemoData.seed(db)
        DemoData.seedDocuments(ctx, db)
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitText(DemoData.CAR_NAME)

        step("01-vehicles") { }
        // Fahrzeug gedrückt halten und nach oben ziehen; danach wieder zurück, damit die Reihenfolge bleibt
        val bike = rule.onAllNodesWithText(DemoData.BIKE_NAME).onFirst()
        step("01b-vehicles-order") { bike.performTouchInput { down(center); advanceEventTime(1_000); repeat(10) { moveBy(Offset(0f, height * -0.08f)) } } }
        bike.performTouchInput { moveBy(Offset(0f, height * 0.8f)); up() }
        step("02-overview") { go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)) }
        step("03-overview-more") { click(s(R.string.tab_overview)); scrollTo(s(R.string.specs)) }
        step("03b-reminders") { click(s(R.string.tab_overview)); scrollTo(s(R.string.reminders)); runCatching { click(db.reminders().let { kotlinx.coroutines.runBlocking { it.forVehicle(DemoData.CAR) } }.first { it.byKm }.title) }; scrollTo(s(R.string.reminders)) }
        step("03c-documents") { scrollTo(s(R.string.documents)) }
        step("04-refuels") { click(s(R.string.tab_refuels_short)); waitText("2026", true) }
        step("05-service") { click(s(R.string.tab_service)); waitText(s(R.string.filter_all)) }
        step("06-costs") { click(s(R.string.tab_costs)) }
        // Betankung mit digitalem Bon: Belege am Ende des Formulars
        step("07b-refuel-receipt") {
            val r = kotlinx.coroutines.runBlocking {
                val last = db.refuels().forVehicle(DemoData.CAR).filter { !it.deleted }.maxBy { it.timestamp }
                last.copy(attachments = DemoData.receipt(ctx)).also { db.refuels().upsert(it) }
            }
            go("refuelEdit/${DemoData.CAR}/${r.id}"); waitText(s(R.string.scan_receipt)); scrollTo(s(R.string.take_photo))
        }
        step("07c-refuel-list") { go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)); click(s(R.string.tab_refuels_short)); waitText("📎", true) }
        step("07-refuel-new") { go("refuelEdit/${DemoData.CAR}/new"); waitText(s(R.string.scan_receipt)) }
        step("08-odometer-prompt", idle = false) {
            rule.onAllNodes(hasText(s(R.string.scan_receipt), substring = true) and hasClickAction()).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick)
            // Auf das Dialogfenster warten; nicht auf „idle“, das ein blinkender Cursor verhindern kann
            val deadline = System.currentTimeMillis() + 10_000
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            // Compose-Uhr und Hauptschleife abwechselnd weiterdrehen, bis das Dialogfenster steht
            while (org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing != true && System.currentTimeMillis() < deadline) {
                rule.mainClock.advanceTimeBy(100)
                looper.idleFor(java.time.Duration.ofMillis(100))
            }
            repeat(6) { rule.mainClock.advanceTimeBy(100); looper.idleFor(java.time.Duration.ofMillis(100)) }
            dialogShot = true
        }
        // QR-Code gescannt, Seite ohne direktes PDF: das Browserfenster der App (Inhalt bleibt hier leer)
        step("08b-receipt-window", idle = false) {
            org.robolectric.shadows.ShadowDialog.getLatestDialog()?.dismiss()
            DigitalReceipt.calls = okhttp3.OkHttpClient.Builder().addInterceptor { c ->
                okhttp3.Response.Builder().request(c.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(404).message("x")
                    .body("".toResponseBody()).build()
            }.build()
            go("refuelEdit/${DemoData.CAR}/new"); waitText(s(R.string.scan_qr))
            rule.onAllNodes(hasText(s(R.string.scan_qr)) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            scenario?.onActivity { a ->
                val sa = org.robolectric.Shadows.shadowOf(a)
                sa.nextStartedActivityForResult?.let { req ->
                    sa.receiveResult(req.intent, android.app.Activity.RESULT_OK, Intent().putExtra("SCAN_RESULT", "https://bon.example.org/de/4711"))
                }
            }
            val deadline = System.currentTimeMillis() + 10_000
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            while (org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing != true && System.currentTimeMillis() < deadline) {
                Thread.sleep(50); rule.mainClock.advanceTimeBy(100); looper.idleFor(java.time.Duration.ofMillis(100))
            }
            repeat(6) { rule.mainClock.advanceTimeBy(100); looper.idleFor(java.time.Duration.ofMillis(100)) }
            dialogShot = true
        }
        step("09-refuel-foreign") { go("refuelEdit/${DemoData.CAR}/${DemoData.DK_REFUEL}"); waitText(s(R.string.fx_currency)) }
        step("10-service-hu") { go("serviceEdit/${DemoData.CAR}/${DemoData.HU}"); waitText(s(R.string.hu_result)) }
        step("11-tire-set") { go("tireSetEdit/${DemoData.CAR}/${DemoData.SUMMER}"); scrollTo(s(R.string.tire_stints_info)) }
        step("11b-tire-renew") { go("tireRenew/${DemoData.CAR}/demo-winter"); waitText(s(R.string.tire_renew_which)) }
        step("12-stats") { go("stats/${DemoData.CAR}"); waitText("2026", true) }
        step("13-stats-total") { scrollTo(ctx.getString(R.string.forecast_title, "").trim()) }
        step("14-specs") { go("specs/${DemoData.CAR}"); waitText(s(R.string.specs_order)) }
        step("14b-specs-bundles") {
            // erstes Feld nach den Bündeln an den unteren Rand – darüber steht die letzte Bündel-Karte ganz
            rule.waitForIdle()
            rule.onAllNodesWithText(s(R.string.spec_vin)).onLast().performScrollTo()
            rule.waitForIdle()
        }
        step("15-vehicle-bike") { go("vehicle/${DemoData.BIKE}"); waitText(DemoData.BIKE_NAME) }
        step("16-vehicle-edit") { go("vehicleEdit/${DemoData.BIKE}"); waitText(lbl("Motorrad")); scrollTo(s(R.string.reg_title)) }
        step("17-settings") { go("settings"); waitText(s(R.string.set_maintenance)) }
        step("17b-sync") {
            Prefs(ctx).apply {
                url = "https://garage.example.org/dav"; server = "https://garage.example.org"; user = "Alex"; password = "demo"
                isGarage = true; garageCheckedFor = url; lastSyncOk = true; lastSync = "15.06.2026 09:12"
            }
            val min = 60_000L
            de.spritbuch.app.garage.deviceSource = {
                listOf(
                    DeviceInfo("1", "Headunit", now() - 2 * 60 * min, status = DeviceStatus("1.35.0", "13", fixedVehicle = DemoData.CAR, odometerAt = now() - 125 * min, tripAt = now() - 124 * min)),
                    DeviceInfo("2", "Alex", now() - 3 * min, self = true, status = DeviceStatus("1.35.0", "16")),
                    DeviceInfo("3", "Navi", now() - 26 * 60 * min, status = DeviceStatus("1.35.0", "14", fixedVehicle = DemoData.BIKE, exitAt = now() - 27 * 60 * min, exit = "zu wenig Arbeitsspeicher", batteryLimited = true)),
                )
            }
            go("settings/sync"); waitText(s(R.string.sync_disconnect))
            scrollTo(s(R.string.garage_devices))
        }
        step("17c-sync-setup") { Prefs(ctx).disconnect(); go("settings"); waitText(s(R.string.set_maintenance)); go("settings/sync"); waitText(s(R.string.e2e_title)) }
        step("18-maintenance") { go("settings/maintenance"); waitText(plural(R.plurals.pl_check_issues, 1)) }
        step("19-checks") { go("checks"); waitText(s(R.string.check_title)) }
        step("21-obd") { demoObd(); go("settings/obd"); waitText(s(R.string.obd_km_mode)) }
        // Fahrtenbuch mit Streckenaufzeichnung: Genauigkeit, dann „Erweitert“ aufgeklappt
        step("21b-obd-gps") {
            org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(
                android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
                android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            )
            Prefs(ctx).apply { tripLog = true; tripRoute = true }
            go("settings"); waitText(s(R.string.set_maintenance))
            go("settings/obd"); waitText(s(R.string.trip_gps_title)); scrollTo(s(R.string.trip_gps_advanced))
        }
        step("21c-obd-gps-advanced") { click(s(R.string.trip_gps_advanced)); scrollTo(s(R.string.trip_gps_advanced_info)) }
        step("21d-dawarich") {
            Prefs(ctx).apply { dawarichOn = true; dawarichUrl = "https://dawarich.example.org"; dawarichKey = "demo-key-123"; dawarichEvery = 0 }
            go("settings"); waitText(s(R.string.set_maintenance))
            go("settings/obd"); waitText(s(R.string.dw_title)); scrollTo(s(R.string.dw_test))
        }
        step("21e-fixed") {
            Prefs(ctx).fixedVehicle = DemoData.CAR
            go("settings"); waitText(s(R.string.set_maintenance))
            go("settings/obd"); waitText(s(R.string.fixed_switch)); scrollTo(s(R.string.fixed_switch))
        }
        Prefs(ctx).fixedVehicle = ""
        step("21f-check") {
            checkPreview = listOf(
                VehicleCheck.Row(R.string.curve_rpm, "0 " + s(R.string.curve_rpm_unit)), VehicleCheck.Row(R.string.vehicle_check_speed, "0 km/h"),
                VehicleCheck.Row(R.string.vehicle_check_coolant, "10 °C"), VehicleCheck.Row(R.string.vehicle_check_oil, "10 °C", ReadWay.BMW_LIST),
                VehicleCheck.Row(R.string.curve_boost, EngineValue.BOOST.text(0), ReadWay.BMW_LIST), VehicleCheck.Row(R.string.curve_rail, EngineValue.RAIL.text(4)),
                VehicleCheck.Row(R.string.curve_intake, EngineValue.INTAKE.text(8)), VehicleCheck.Row(R.string.curve_exhaust, EngineValue.EXHAUST.text(12), ReadWay.BMW_LIST),
                VehicleCheck.Row(R.string.curve_battery, EngineValue.BATTERY.text(1246)),
                VehicleCheck.Row(R.string.obd_km_mode, 153_973.dist("km"), ReadWay.BMW),
            )
            go("settings"); waitText(s(R.string.set_maintenance)); go("settings/obdtest"); waitText(s(R.string.vehicle_check_run)); scrollTo(s(R.string.vehicle_check_saved)) }
        step("22-refuel-obd") { go("refuelEdit/${DemoData.CAR}/new"); waitText(s(R.string.obd_read_again)) }
        // Einrichtungsassistent: Begrüßung, Steckbrief, Erklärung und Vorlagen der Erinnerungen, Zusatzfunktionen
        step("23-wizard-1") { go("wizard"); waitText(s(R.string.wiz_never)) }
        step("23-wizard-4") { clickExact(s(R.string.wiz_start)); clickExact(s(R.string.wiz_next)); clickExact(s(R.string.wiz_next)); waitText(s(R.string.wiz_specs_open)) }
        step("23-wizard-5") { clickExact(s(R.string.wiz_next)); waitText(s(R.string.wiz_rem_km_title)) }
        step("23-wizard-6") { clickExact(s(R.string.wiz_next)); waitText(s(R.string.wiz_remset_title)) }
        step("23-wizard-7") { clickExact(s(R.string.wiz_next)); waitText(s(R.string.wiz_x_tires)) }
        // Fahrtenbuch: Liste und geöffnete Fahrt
        step("24-trips") { demoTrips(); go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)); click(s(R.string.tab_trips)); waitText("Alex", true)
            // Mini-Karten laden ihre Kacheln im Hintergrund: warten, bis sie da sind, dann neu zeichnen lassen
            val thumbs = java.io.File(ctx.cacheDir, "routethumbs")
            val until = System.currentTimeMillis() + 30_000
            while ((thumbs.listFiles()?.size ?: 0) < 4 && System.currentTimeMillis() < until) {
                Thread.sleep(300); rule.mainClock.advanceTimeBy(300)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            println("Mini-Karten: ${thumbs.listFiles()?.size ?: 0}")
            rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        }
        step("24b-trip-open", idle = false) {
            rule.onAllNodes(hasText("Hafenstraße", substring = true) and hasClickAction()).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick)
            val deadline = System.currentTimeMillis() + 10_000
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            while (org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing != true && System.currentTimeMillis() < deadline) {
                rule.mainClock.advanceTimeBy(100)
                looper.idleFor(java.time.Duration.ofMillis(100))
            }
            repeat(6) { rule.mainClock.advanceTimeBy(100); looper.idleFor(java.time.Duration.ofMillis(100)) }
            dialogShot = true
        }
        step("24c-trips-day") {
            org.robolectric.shadows.ShadowDialog.getLatestDialog()?.dismiss()
            Prefs(ctx).tripDayView = true
            go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)); click(s(R.string.tab_trips))
            rule.mainClock.advanceTimeBy(800); rule.waitForIdle()
        }
        step("24d-trip-day-map") { Prefs(ctx).tripDayView = true
            val y = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
            go("tripDay/${DemoData.CAR}/${dayKey(y)}")
            waitText(ctx.getString(R.string.trip_drive, "").trim(), true)
            rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        }
        step("24f-trip-speed") {
            go("tripMap/demo-trip-5")
            val chart = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(ctx.getString(R.string.curve_chart, s(R.string.curve_speed))))
            rule.waitUntil(10_000) { rule.onAllNodes(chart).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(chart).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.3f, height / 2f)) }
            rule.mainClock.advanceTimeBy(1500); rule.waitForIdle()
        }
        step("24h-trip-curves") {
            listOf(R.string.curve_rpm, R.string.curve_boost, R.string.curve_coolant, R.string.curve_oil).forEach { click(s(it)) }
            rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        }
        step("24i-trip-zoom") {
            zoomCurves()
            rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        }
        step("24j-trip-all") {
            listOf(R.string.curve_rail, R.string.curve_battery).forEach { click(s(it)) }
            rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        }
        liveTile()
        step("24e-gpx-import", idle = false) {
            Prefs(ctx).tripDayView = false
            // Beispiel-GPX (wie ein Dawarich-Export) an einem Tag ohne andere Fahrten
            val base = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -3); set(Calendar.HOUR_OF_DAY, 10); set(Calendar.MINUTE, 5) }.timeInMillis
            val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            val pts = (0..60).joinToString("\n") { k ->
                val f = k / 60.0
                "<trkpt lat=\"${50.0 + 0.12 * f + 0.004 * kotlin.math.sin(f * 8)}\" lon=\"${8.0 + 0.15 * f}\"><time>${iso.format(java.util.Date(base + k * 38_000L))}</time></trkpt>"
            }
            val gpx = File(ctx.cacheDir, "dawarich-export.gpx")
            gpx.writeText("<?xml version=\"1.0\"?><gpx version=\"1.1\" creator=\"Dawarich\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>\n$pts\n</trkseg></trk></gpx>")
            go("vehicle/${DemoData.CAR}"); waitText(s(R.string.tab_overview)); click(s(R.string.tab_trips))
            rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
            rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(s(R.string.trip_import)))).onFirst()
                .performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            // Dateiauswahl beantworten
            scenario?.onActivity { a ->
                val sa = org.robolectric.Shadows.shadowOf(a)
                sa.nextStartedActivityForResult?.let { req ->
                    sa.receiveResult(req.intent, android.app.Activity.RESULT_OK, Intent().setData(android.net.Uri.fromFile(gpx)))
                }
            }
            val deadline = System.currentTimeMillis() + 10_000
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            while (org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing != true && System.currentTimeMillis() < deadline) {
                rule.mainClock.advanceTimeBy(100)
                looper.idleFor(java.time.Duration.ofMillis(100))
            }
            repeat(6) { rule.mainClock.advanceTimeBy(100); looper.idleFor(java.time.Duration.ofMillis(100)) }
            dialogShot = true
        }

        // Beispiel der Fahrzeugakte mit den Testdaten
        runCatching {
            val car = kotlinx.coroutines.runBlocking { db.vehicles().get(DemoData.CAR) }!!
            kotlinx.coroutines.runBlocking { Dossier.render(ctx, car, BitmapPages(dir, "20-fahrzeugakte", 1.4f)) }
        }.onFailure { failed += "fahrzeugakte"; println("Fahrzeugakte: ${it.message}") }

        if (failed.isNotEmpty()) println("Handbuch-Screenshots ohne Ergebnis ($lang): $failed")
    }

    /** Erfundene Fahrten der letzten Tage (Orte und Fahrer ausgedacht). */
    private val H = GeoPt(50.000, 8.000)
    private val W = GeoPt(50.200, 8.220)
    private val B = GeoPt(49.960, 7.910)

    /**
     * Erfundene Strecke von [a] nach [b]: Ortsdurchfahrten, Landstraße und Halte ([stands]: Anteil der Strecke → Sekunden);
     * die Geschwindigkeiten sind so gewählt, dass die Fahrt genau von [start] bis [end] dauert.
     */
    private fun demoRoute(a: GeoPt, b: GeoPt, start: Long, end: Long, stands: Map<Double, Int>): List<GeoPt> {
        val n = 300
        val line = (0..n).map { k ->
            val f = k.toDouble() / n
            GeoPt(a.lat + (b.lat - a.lat) * f + 0.012 * kotlin.math.sin(f * 9) * (1 - f), a.lon + (b.lon - a.lon) * f + 0.010 * kotlin.math.sin(f * 14) * (1 - f))
        }
        val halts = stands.mapKeys { (f, _) -> (f * n).toInt() }
        val v = (0..n).map { k ->
            val road = 72 + 34 * kotlin.math.sin(k / 24.0 - 1.2) + 3 * kotlin.math.sin(k / 2.0)
            // Vor und nach einem Halt, am Anfang und am Ende langsamer
            val near = (halts.keys.map { minOf(kotlin.math.abs(k - it), kotlin.math.abs(k - it - 1)) } + k + (n - k)).min()
            minOf(road, 28.0 + near * 14)
        }
        val drive = (1..n).map { k -> Route.meters(line[k - 1], line[k]) / ((v[k - 1] + v[k]) / 2) * 3600 }
        val faster = drive.sum() / (end - start - stands.values.sum() * 1000L)
        var t = start.toDouble()
        return line.mapIndexed { k, p ->
            if (k > 0) t += drive[k - 1] / faster + (halts[k - 1] ?: 0) * 1000
            p.copy(t = t.toLong(), kmh = (v[k] * faster).toInt())
        }
    }

    /** Motorwerte zur Strecke: Diesel mit Automatikgetriebe, Kaltstart. */
    private fun demoEngine(route: List<GeoPt>): EngineLog {
        val speed = RouteSpeed.of(route)!!
        val start = route.first().t
        return EngineRecorder().apply {
            var gear = 0
            var before = 0
            var boost = 0.0
            var exhaust = 60.0
            for (t in start..route.last().t step 1000) {
                if (speed.points.zipWithNext().any { (a, b) -> b.t - a.t >= Route.PAUSE_MS && t in a.t..b.t }) continue
                val kmh = speed.at(t).kmh ?: 0
                val faster = (kmh - before).coerceAtLeast(0)
                before = kmh
                fun rpm(g: Int) = kmh * listOf(125, 82, 56, 44, 34, 27, 22, 18)[g]
                while (gear < 7 && rpm(gear) > 2100 + faster * 220) gear++
                while (gear > 0 && rpm(gear) < 1250) gear--
                val at = t - start
                val rpm = maxOf(790 + (t / 1000 % 3).toInt() * 15, rpm(gear))
                boost += (minOf(195.0, faster * 30.0 + (rpm - 900).coerceAtLeast(0) * 0.05) - boost) * 0.35
                exhaust += (190 + boost * 1.6 + rpm * 0.03 - exhaust) * 0.03
                add(EngineValue.RPM, at, rpm)
                add(EngineValue.EXHAUST, at, exhaust.toInt())
                add(EngineValue.BOOST, at, boost.toInt())
                add(EngineValue.RAIL, at, 280 + rpm / 6 + (boost * 5).toInt())
                if (at % 10_000 == 0L) {
                    add(EngineValue.COOLANT, at, (89 - 80 * kotlin.math.exp(-at / 330_000.0)).toInt())
                    add(EngineValue.OIL, at, (99 - 90 * kotlin.math.exp(-at / 520_000.0)).toInt())
                    add(EngineValue.INTAKE, at, (9 + 14 * kotlin.math.exp(-kmh / 25.0)).toInt())
                    add(EngineValue.BATTERY, at, if (at == 0L) 1214 else 1448 - (at / 60_000).toInt().coerceAtMost(30))
                }
            }
        }.log { start + it }
    }

    private fun demoTrips() {
        val p = Prefs(ctx)
        p.tripLog = true
        p.setTabShown(Tabs.TRIPS, true)
        kotlinx.coroutines.runBlocking {
            var km = ctx.repo.currentOdometer(DemoData.CAR) - 260
            val day = 24 * 3600_000L
            val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            data class T(val d: Int, val h: Int, val m: Int, val min: Int, val dist: Int, val from: String, val to: String, val driver: String)
            listOf(
                T(3, 7, 10, 28, 31, "Lindenweg, Musterdorf", "Hafenstraße, Musterstadt", "Alex"),
                T(3, 15, 40, 33, 31, "Hafenstraße, Musterstadt", "Lindenweg, Musterdorf", "Alex"),
                T(2, 9, 5, 12, 7, "Lindenweg, Musterdorf", "Marktplatz, Musterdorf", "Sam"),
                T(2, 10, 20, 11, 7, "Marktplatz, Musterdorf", "Lindenweg, Musterdorf", "Sam"),
                T(1, 7, 12, 29, 31, "Lindenweg, Musterdorf", "Hafenstraße, Musterstadt", "Alex"),
                T(1, 16, 2, 41, 38, "Hafenstraße, Musterstadt", "Baumarkt, Musterstadt-Süd", "Alex"),
                T(1, 17, 0, 14, 9, "Baumarkt, Musterstadt-Süd", "Lindenweg, Musterdorf", "Alex"),
            ).forEachIndexed { i, t ->
                val start = today - t.d * day + (t.h * 60 + t.m) * 60_000L
                val n = 12
                val chain = mapOf(4 to (H to W), 5 to (W to B), 6 to (B to H))[i]
                if (chain != null) {
                    // Gestern: drei aneinander anschließende Fahrten mit Uhrzeiten (Tagesansicht mit Pins); in der zweiten
                    // ein 6-min-Halt (wie eine zusammengeführte Fahrt), Ampeln und stockender Verkehr
                    val stands = if (i == 5) mapOf(0.04 to 35, 0.09 to 70, 0.5 to 360, 0.78 to 40, 0.787 to 25, 0.794 to 45, 0.801 to 30, 0.93 to 25) else mapOf(0.05 to 30, 0.95 to 45)
                    val route = demoRoute(chain.first, chain.second, start, start + t.min * 60_000L, stands)
                    Route.save(ctx, "demo-trip-$i", route, demoEngine(route))
                } else Route.save(ctx, "demo-trip-$i", (0..n).map { k -> GeoPt(50.0 + k * 0.004 * (1 + i % 3), 8.0 + k * 0.006 + if (k % 3 == 0) 0.003 else 0.0) })
                ctx.repo.db.trips().upsert(
                    Trip(id = "demo-trip-$i", vehicleId = DemoData.CAR, startTime = start, endTime = start + t.min * 60_000L,
                        startKm = km, endKm = km + t.dist, startPlace = t.from, endPlace = t.to, driver = t.driver, route = i != 2, estimated = i == 3),
                )
                // Zwischen der vierten und fünften Fahrt fehlen Kilometer
                km += t.dist + if (i == 3) 12 else 0
            }
        }
    }

    /** Verlauf mit zwei Fingern vergrößern und darin einen Zeitpunkt wählen. */
    private fun zoomCurves() {
        val chart = rule.onNode(hasContentDescription(s(R.string.curve_speed), substring = true) and hasContentDescription(s(R.string.curve_oil), substring = true))
        fun TouchInjectionScope.at(dx: Float) = Offset(width * 0.72f + dx, centerY)
        chart.performTouchInput { pinch(at(-30f), at(-100f), at(30f), at(100f)) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1000)
        chart.performTouchInput { click(at(20f)) }
    }

    private val fourValues = setOf(LiveValue.OIL, LiveValue.COOLANT, LiveValue.BOOST, LiveValue.BATTERY).map { it.name }.toSet()

    private fun LiveTile.demoValues(coolant: Int = 84, oil: Int = 71, boost: Int = 131) = update(
        mapOf(EngineValue.RPM to 1800, EngineValue.COOLANT to coolant, EngineValue.OIL to oil, EngineValue.BOOST to boost, EngineValue.RAIL to 1240, EngineValue.BATTERY to 1431), 97,
    )

    /** Live-Kachel über einer Karte, Frage beim Motorstart und Einstellungen. */
    private fun liveTile() {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        ObdPrefs.setWays(ctx, DemoData.CAR, DriveSimulation.WAYS)
        Prefs(ctx).run { fixedVehicle = DemoData.CAR; liveStart = LiveTile.Start.ASK; liveX = 0.5f; liveY = 0.2f }
        val tile = LiveTile(ctx)
        step("27-live-question") { tile.tripStarted(DemoData.CAR); overlayShot = true }
        step("27b-live-tile") { tile.toggle(DemoData.CAR); tile.demoValues(); overlayShot = true }
        step("27c-live-hot") { tile.demoValues(coolant = 114, oil = 96); overlayShot = true }
        step("27c-live-close") { tile.demoValues(); (overlays().single() as LiveTileView).closable = true; overlayShot = true }
        step("27g-live-four") {
            (overlays().single() as LiveTileView).closable = false
            Prefs(ctx).run { liveValues = fourValues; liveLayout = LiveLayout.TWO_ROWS; liveX = 0.1f }
            tile.demoValues(boost = 192); tile.demoValues()
            overlayShot = true
        }
        step("27h-live-column") {
            Prefs(ctx).run { liveValues = fourValues + LiveValue.SPEED.name; liveLayout = LiveLayout.COLUMN; liveX = 1f; liveY = 0.5f }
            tile.demoValues()
            overlayShot = true
        }
        tile.close()
        step("27d-live-settings") {
            go("settings"); waitText(s(R.string.set_maintenance))
            go("settings/obd"); waitText(s(R.string.live_title)); scrollTo(s(R.string.obd_pair_hint))
        }
        step("27e-live-button") { go("vehicle/${DemoData.CAR}"); waitText(s(R.string.live_show)) }
        Prefs(ctx).fixedVehicle = ""
    }

    /** Erfundene Bluetooth-Geräte und OBD-Zuordnung für die Bilder. */
    private fun demoObd() {
        org.robolectric.Shadows.shadowOf(ctx as android.app.Application).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        val ad = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        fun dev(addr: String, name: String) = ad.getRemoteDevice(addr).also { org.robolectric.Shadows.shadowOf(it).setName(name) }
        val obd = dev("00:1D:A5:00:00:01", "OBDII")
        val car = dev("00:1D:A5:00:00:02", "Car Multimedia")
        val helmet = dev("00:1D:A5:00:00:03", "Helmet Headset")
        org.robolectric.Shadows.shadowOf(ad).setBondedDevices(setOf(obd, car, helmet))
        ObdPrefs.setAdapter(ctx, DemoData.CAR, obd.address)
        ObdPrefs.setTrigger(ctx, DemoData.CAR, car.address)
        ObdPrefs.setKmMode(ctx, DemoData.CAR, ObdPrefs.KM_READ)
        ObdPrefs.setWays(ctx, DemoData.CAR, DriveSimulation.WAYS)
        ObdPrefs.setUnwanted(ctx, DemoData.CAR, setOf(EngineValue.RAIL, EngineValue.INTAKE, EngineValue.BATTERY))
        ObdPrefs.setTrigger(ctx, DemoData.BIKE, helmet.address)
        val km = kotlinx.coroutines.runBlocking { ctx.repo.currentOdometer(DemoData.CAR) } + 42
        ObdPrefs.setLast(ctx, DemoData.CAR, km, System.currentTimeMillis() - 3 * 60_000L)
    }

    /** Ein Bild; schlägt ein Schritt fehl, fehlt nur dieses Bild. */
    private fun step(name: String, idle: Boolean = true, action: () -> Unit) {
        val ok = runCatching { action(); if (idle) rule.waitForIdle(); capture(name) }
        ok.exceptionOrNull()?.let { failed += name; println("Screenshot $name: ${it.message}") }
    }

    private fun go(route: String) {
        rule.runOnUiThread { NavHook.get()!!.navigate(route) }
        rule.waitForIdle()
        // Übergangsanimationen auslaufen lassen
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
    }

    /** Antippen über die Semantik statt über Touch-Ereignisse (die gehen unter Robolectric bei Tabs daneben). */
    private fun click(text: String) {
        rule.onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        if (rule.mainClock.autoAdvance) rule.waitForIdle()
        rule.mainClock.advanceTimeBy(400)
    }

    /** Antippen mit genau diesem Text (z. B. „Weiter“, ohne „Weiteres …“ zu treffen). */
    private fun clickExact(text: String) {
        rule.onAllNodes(hasText(text, substring = false) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        if (rule.mainClock.autoAdvance) rule.waitForIdle()
        rule.mainClock.advanceTimeBy(400)
    }

    /** Zu einem Text scrollen: in normalen Spalten direkt, in Listen über die Listen-Scrollaktion. */
    private fun scrollTo(text: String) {
        rule.waitForIdle()
        if (runCatching { rule.onAllNodesWithText(text, substring = true).onFirst().performScrollTo() }.isSuccess) return
        // nur senkrechte Listen – sonst blättert die Suche durch die Reiter (HorizontalPager)
        val lists = rule.onAllNodes(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val n = lists.fetchSemanticsNodes().size
        for (i in 0 until n) {
            if (runCatching { lists[i].performScrollToNode(hasText(text, substring = true)) }.isSuccess) { rule.waitForIdle(); return }
        }
        // Letzter Weg: senkrecht scrollbare Listen schrittweise weiterschieben, bis der Text erscheint
        val vertical = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        for (i in 0 until vertical.fetchSemanticsNodes().size) {
            repeat(15) {
                if (rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) {
                    runCatching { rule.onAllNodesWithText(text, substring = true).onFirst().performScrollTo() }
                    rule.waitForIdle()
                    return
                }
                runCatching { vertical[i].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 600f) } }
                rule.waitForIdle()
            }
        }
        val info = vertical.fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let { r -> "${r.value()}/${r.maxValue()}" } }
        val texts = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().take(40)
            .map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }
        error("nicht gefunden: $text – senkrecht: $info, Listen: $n, sichtbar: $texts")
    }

    private fun waitText(text: String, substring: Boolean = false) = rule.waitUntil(10_000) {
        rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    /** Nächste Aufnahme zeigt einen Dialog: Fenster des Dialogs über den abgedunkelten Bildschirm legen. */
    private var dialogShot = false

    private fun captureDialog(): Bitmap? {
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog() ?: return null
        var out: Bitmap? = null
        scenario!!.onActivity { a ->
            val base = a.window.decorView
            val dv = d.window?.decorView ?: return@onActivity
            if (dv.width == 0 || dv.height == 0) return@onActivity
            val b = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            base.draw(c)
            c.drawColor(android.graphics.Color.argb(110, 0, 0, 0))
            c.save()
            c.translate((base.width - dv.width) / 2f, (base.height - dv.height) / 2f)
            dv.draw(c)
            c.restore()
            out = b
        }
        return out
    }

    /** Nächste Aufnahme zeigt auch die Fenster über der App, jedes an seiner Stelle. */
    private var overlayShot = false

    private fun captureOverlays(): Bitmap {
        lateinit var out: Bitmap
        scenario!!.onActivity { a ->
            val base = a.window.decorView
            out = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            base.draw(c)
            for (v in overlays()) {
                val p = v.layoutParams as android.view.WindowManager.LayoutParams
                val any = android.view.View.MeasureSpec.UNSPECIFIED
                v.measure(any, any)
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                c.save()
                if (p.gravity and android.view.Gravity.BOTTOM == android.view.Gravity.BOTTOM) c.translate((out.width - v.width) / 2f, (out.height - v.height - p.y).toFloat())
                else c.translate(p.x.toFloat(), p.y.toFloat())
                v.draw(c)
                c.restore()
            }
        }
        return out
    }

    private fun capture(name: String) {
        if (overlayShot) {
            overlayShot = false
            File(dir, "$name.png").outputStream().use { captureOverlays().compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        }
        if (dialogShot) {
            dialogShot = false
            captureDialog()?.let { bmp -> File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; return }
        }
        val bmp = runCatching { rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap() }.getOrElse {
            // Ersatz: Fensterinhalt direkt zeichnen
            var out: Bitmap? = null
            scenario!!.onActivity { a ->
                val v = a.window.decorView
                out = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)) }
            }
            out!!
        }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Erfundene, aber realistische Beispieldaten: ein Diesel-Kombi und ein Motorrad mit Saisonkennzeichen. */
object DemoData {
    const val CAR = "demo-car"
    const val BIKE = "demo-bike"
    const val CAR_NAME = "Kombi"
    const val BIKE_NAME = "Naked Bike"
    const val DK_REFUEL = "demo-dk"
    const val HU = "demo-hu"
    const val SUMMER = "demo-summer"

    private fun ts(y: Int, m: Int, d: Int) = Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }.timeInMillis

    /** Erfundener Tankbon als Bild. */
    fun receipt(ctx: android.content.Context): String {
        val b = android.graphics.Bitmap.createBitmap(420, 560, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        c.drawColor(0xFFFFFFFF.toInt())
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF222222.toInt(); textSize = 30f }
        listOf("Tankstelle Musterstadt", "Musterweg 4", "", "Diesel", "52,10 l   1,659 €/l", "", "Summe   86,43 €").forEachIndexed { i, l -> c.drawText(l, 40f, 70f + i * 56, p) }
        AttachmentStore.file(ctx, "demo-bon.jpg").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        return "demo-bon.jpg"
    }

    /** Beispieldokumente mit gezeichneten Vorschaubildern (keine echten Papiere). */
    fun seedDocuments(ctx: android.content.Context, db: AppDatabase) = runBlocking {
        fun card(name: String, bg: Int, paper: Int, accent: Int) {
            val b = android.graphics.Bitmap.createBitmap(640, 420, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            c.drawColor(bg)
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.color = paper; c.drawRoundRect(60f, 50f, 580f, 370f, 18f, 18f, p)
            p.color = accent; c.drawRect(90f, 80f, 330f, 104f, p)
            p.color = 0xFFB8BEC6.toInt()
            for (i in 0 until 6) c.drawRect(90f, 130f + i * 34f, 90f + 420f - (i % 3) * 90f, 146f + i * 34f, p)
            AttachmentStore.file(ctx, name).apply { parentFile?.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        }
        card("demo-schein.jpg", 0xFF7D8A6A.toInt(), 0xFFE9E4D2.toInt(), 0xFF6F7F92.toInt())
        card("demo-versicherung.jpg", 0xFF5B6F8F.toInt(), 0xFFF3F6FB.toInt(), 0xFF2B5AA8.toInt())
        val v = db.vehicles().get(CAR) ?: return@runBlocking
        val docs = listOf(
            VehicleDoc(type = VehicleDoc.TYPE_REGISTRATION, files = listOf("demo-schein.jpg")),
            VehicleDoc(type = VehicleDoc.TYPE_INSURANCE, date = ts(2026, 1, 1), files = listOf("demo-versicherung.jpg")),
        )
        db.vehicles().upsert(v.copy(documents = VehicleDoc.encodeList(docs)))
    }

    fun seed(db: AppDatabase) = runBlocking {
        val rnd = Random(42)
        val specs = Specs.encode(
            listOf(
                SpecField(Specs.SECTION, "Motor"),
                SpecField("oil_spec", "5W-30, Longlife-04"),
                SpecField("oil_capacity", "6,5 l"),
                SpecField("oil_filter", "OX 123 D"),
                SpecField(Specs.SECTION, "Reifen"),
                SpecField("tire_size_front", "225/55 R17"),
                SpecField("tire_pressure_front", "2,4 bar"),
                SpecField("tire_pressure_rear", "2,6 bar"),
                SpecField(Specs.LINE, "—"),
                SpecField("vin", "WDEMO0000X0000000"),
                SpecField(Specs.CUSTOM, "Box 14", "Reserverad-Schloss"),
                SpecField(Specs.SECTION, "Hinterachsdifferential"),
                SpecField(Specs.CUSTOM, "Diff. 3,08", "Bezeichnung"),
                SpecField(Specs.CUSTOM, "33 10 0 000 001", "Teilenummer"),
                SpecField(Specs.SUB, "Öl"),
                SpecField(Specs.CUSTOM, "Getriebeöl XY", "Bezeichnung"),
                SpecField(Specs.CUSTOM, "83 22 0 000 002", "Teilenummer"),
            ),
        )
        db.vehicles().upsert(
            Vehicle(
                id = CAR, name = CAR_NAME, defaultFuelType = "Diesel", tankCapacity = 70.0, initialOdometer = 118_000,
                specs = specs, specsUpdatedAt = 1,
            ),
        )
        db.vehicles().upsert(
            Vehicle(
                id = BIKE, name = BIKE_NAME, vehicleType = "Motorrad", defaultFuelType = "Premium", tankCapacity = 17.4,
                initialOdometer = 21_000, registration = "03-10",
            ),
        )

        // Kombi: etwa alle drei Wochen tanken, gut 6 l/100 km
        val brands = listOf("Aral", "Shell", "Esso", "JET", "TotalEnergies")
        var odo = 118_000
        var t = ts(2024, 6, 3)
        var n = 0
        while (t < ts(2026, 11, 20)) {
            val amount = 48.0 + rnd.nextInt(120) / 10.0
            odo += (amount / (6.1 + rnd.nextInt(8) / 10.0) * 100).toInt()
            val price = 1.55 + rnd.nextInt(30) / 100.0
            val id = if (n == 36) DK_REFUEL else "car-$n"
            val r = if (n == 36) {
                // Urlaubsfahrt: in Dänemark getankt, in DKK bezahlt
                val dkk = (amount * 13.39).let { Math.round(it * 100) / 100.0 }
                Refuel(
                    id = id, vehicleId = CAR, timestamp = t, odometer = odo, amount = amount, totalPrice = dkk / 7.4601,
                    fuelType = "Diesel", stationBrand = "Q8", payCurrency = "DKK", payTotal = dkk, fxRate = 7.4601,
                )
            } else {
                Refuel(
                    id = id, vehicleId = CAR, timestamp = t, odometer = odo, amount = amount,
                    totalPrice = Math.round(amount * price * 100) / 100.0, fuelType = "Diesel", stationBrand = brands[n % brands.size],
                    // Bedingungen wie im Alltag: Fahrstil, Strecke, im Winter Standheizung
                    drivingStyle = Options.drivingStyles[(n * 7 + 1) % Options.drivingStyles.size],
                    routeType = Options.routeTypes[n % Options.routeTypes.size],
                    extras = if (Calendar.getInstance().apply { timeInMillis = t }.get(Calendar.MONTH) in listOf(0, 1, 10, 11)) "Standheizung" else "",
                )
            }
            db.refuels().upsert(r)
            t += (17 + rnd.nextInt(10)) * 24L * 3600 * 1000
            n++
        }

        // Motorrad: nur in der Saison März–Oktober
        var bodo = 21_000
        n = 0
        for (year in 2025..2026) {
            var bt = ts(year, 3, 20)
            while (bt < ts(year, 10, 20)) {
                val amount = 11.0 + rnd.nextInt(40) / 10.0
                bodo += (amount / (5.2 + rnd.nextInt(8) / 10.0) * 100).toInt()
                // Ein Tippfehler für die Datenprüfung: mehr getankt als in den Tank passt
                val typo = n == 5
                db.refuels().upsert(
                    Refuel(
                        id = "bike-$n", vehicleId = BIKE, timestamp = bt, odometer = bodo, amount = if (typo) 21.4 else amount,
                        totalPrice = Math.round(amount * (1.92 + rnd.nextInt(15) / 100.0) * 100) / 100.0,
                        fuelType = if (n % 4 == 3) "Super E5" else "Premium", stationBrand = brands[(n + 1) % brands.size],
                    ),
                )
                bt += (9 + rnd.nextInt(12)) * 24L * 3600 * 1000
                n++
            }
        }

        // Service
        fun svc(id: String, v: String, at: Long, km: Int, title: String, cat: String, cost: Double, block: (ServiceEntry) -> ServiceEntry = { it }) =
            runBlocking { db.services().upsert(block(ServiceEntry(id = id, vehicleId = v, timestamp = at, odometer = km, title = title, category = cat, cost = cost, workshop = "Freie Werkstatt"))) }
        svc("s1", CAR, ts(2025, 5, 12), 131_000, "Ölwechsel", "Wartung", 189.0) { it.copy(oilChange = true, oilAmount = 6.5) }
        svc(HU, CAR, ts(2025, 9, 8), 136_000, "HU/TÜV", HU_CATEGORY, 145.5) { it.copy(huResult = HU_OK, workshop = "Prüfstelle") }
        svc("s3", CAR, ts(2026, 3, 18), 143_800, "Bremsbeläge vorne", "Reparatur", 318.0)
        svc("s0", CAR, ts(2025, 10, 20), 137_800, "Radwechsel", "Reifen", 40.0) { it.copy(tireSetId = "demo-winter", removedTireSetId = SUMMER, treadDepth = "VL:7.0:6.1;VR:7.0:6.1;HL:6.9:6.0;HR:6.9:6.0") }
        svc("s4", CAR, ts(2026, 4, 2), 144_400, "Radwechsel", "Reifen", 40.0) { it.copy(tireSetId = SUMMER, removedTireSetId = "demo-winter", treadDepth = "VL:5.6:6.6;VR:5.6:6.6;HL:5.5:6.5;HR:5.5:6.5") }
        svc("s5", CAR, ts(2026, 6, 20), 147_400, "Öl nachgefüllt", OIL_TOPUP, 14.9) { it.copy(oilAmount = 0.5, workshop = "") }
        svc("s6", CAR, ts(2026, 9, 1), 150_600, "Öl nachgefüllt", OIL_TOPUP, 0.0) { it.copy(oilAmount = 0.4, workshop = "") }
        svc("s7", CAR, ts(2026, 7, 4), 148_000, "Wäsche & Pflege", "Pflege", 24.0) { it.copy(workshop = "") }
        svc("b1", BIKE, ts(2026, 3, 22), bodo - 4200, "Ölwechsel", "Wartung", 95.0) { it.copy(oilChange = true, oilAmount = 3.2) }
        svc("b2", BIKE, ts(2026, 4, 15), bodo - 3800, "HU/TÜV", HU_CATEGORY, 98.0) { it.copy(huResult = HU_MINOR, workshop = "Prüfstelle", note = "Kennzeichenbeleuchtung") }
        svc("b3", BIKE, ts(2026, 5, 30), bodo - 2500, "Kettensatz", "Reparatur", 265.0)

        // Reifen mit Herstellungsdatum (DOT)
        db.tireSets().upsert(TireSet(id = SUMMER, vehicleId = CAR, season = TireSeason.SUMMER, brandFront = "Michelin", modelFront = "Primacy 4", sizeFront = "225/55 R17", brandRear = "Michelin", modelRear = "Primacy 4", sizeRear = "225/55 R17", dotFront = "1223", dotRear = "1223"))
        db.tireSets().upsert(TireSet(id = "demo-winter", vehicleId = CAR, season = TireSeason.WINTER, brandFront = "Continental", modelFront = "WinterContact", sizeFront = "225/55 R17", brandRear = "Continental", modelRear = "WinterContact", sizeRear = "225/55 R17", dotFront = "3818", dotRear = "4019"))
        db.tireSets().upsert(TireSet(id = "demo-bike-tires", vehicleId = BIKE, season = "Ganzjahresreifen", brandFront = "Pirelli", modelFront = "Diablo Rosso IV", sizeFront = "120/70 ZR17", brandRear = "Pirelli", modelRear = "Diablo Rosso IV", sizeRear = "180/55 ZR17", dotFront = "0825", dotRear = "2224"))

        // Erinnerungen und Kosten
        db.reminders().upsert(Reminder(id = "rm1", vehicleId = CAR, title = "Ölwechsel", intervalKm = 23_000, lastDoneKm = 131_000, intervalMonths = 24, lastDoneDate = ts(2025, 5, 12)))
        db.reminders().upsert(Reminder(id = "rm-kit", vehicleId = CAR, title = "Verbandskasten", intervalKm = 0, lastDoneDate = ts(2026, 1, 10), expiresAt = ts(2027, 3, 31)))
        db.reminders().upsert(Reminder(id = "$CAR-hu", vehicleId = CAR, title = "HU/TÜV", intervalKm = 0, intervalMonths = 24, lastDoneDate = ts(2025, 9, 8)))
        db.reminders().upsert(Reminder(id = "rm3", vehicleId = BIKE, title = "Kette schmieren", intervalKm = 800, lastDoneKm = bodo - 300, warnBeforeKm = 100))
        for (y in 2025..2026) {
            db.expenses().upsert(Expense(id = "ins-$y", vehicleId = CAR, timestamp = ts(y, 1, 2), category = "Versicherung", title = "Kfz-Versicherung", amount = 612.0))
            db.expenses().upsert(Expense(id = "tax-$y", vehicleId = CAR, timestamp = ts(y, 2, 10), category = "Steuer", title = "Kfz-Steuer", amount = 296.0))
            db.expenses().upsert(Expense(id = "bins-$y", vehicleId = BIKE, timestamp = ts(y, 3, 1), category = "Versicherung", title = "Saisonversicherung", amount = 148.0))
        }
        db.expenses().upsert(Expense(id = "park", vehicleId = CAR, timestamp = ts(2026, 7, 6), category = "Parken", title = "Parkhaus Flughafen", amount = 63.0))
    }
}
