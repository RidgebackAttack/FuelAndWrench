package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** WebDAV-Server im Speicher: hält Dateien und ETags wie eine Nextcloud. */
class MemoryDav : Dav {
    val files = mutableMapOf<String, ByteArray>()
    private val etags = mutableMapOf<String, String>()
    private var counter = 0
    /** So viele der nächsten Uploads kommen nur bis zu dieser Größe an (wie bei einem Funkloch). */
    var truncateNext = 0
    var truncateTo = 32
    /** Gibt der Server Ordnerlisten heraus? */
    var lists = true
    /** Anfragen nach Dateien in Unterordnern, die es nicht gibt. */
    var notFound = 0

    private fun missed(path: String): Int { if ('/' in path) notFound++; return 404 }

    override fun get(path: String) =
        files[path]?.let { WebDavClient.Result(200, it, etags[path]) } ?: WebDavClient.Result(missed(path), null, null)

    override fun head(path: String) = if (path in files) 200 else missed(path)

    override fun delete(path: String): Int = if (files.remove(path) != null) 204 else missed(path)

    override fun listFiles(path: String): List<Pair<String, Long>>? =
        if (!lists) null else files.filterKeys { it.substringBeforeLast('/', "") == path }.map { (k, v) -> k.substringAfterLast('/') to v.size.toLong() }

    override fun put(path: String, data: ByteArray, type: String, ifMatch: String?, ifNoneMatch: Boolean): Int {
        if (ifNoneMatch && path in files) return 412
        if (ifMatch != null && etags[path] != ifMatch) return 412
        files[path] = if (truncateNext > 0) { truncateNext--; data.copyOf(minOf(truncateTo, data.size)) } else data
        etags[path] = "\"${++counter}\""
        return 201
    }

    override fun ensureDir(path: String) = Unit

    override fun size(path: String): Long? = files[path]?.size?.toLong()

    fun text(path: String) = files[path]?.toString(Charsets.ISO_8859_1) ?: ""
}

/**
 * Ende-zu-Ende-Verschlüsselung im Zusammenspiel: einschalten, auf einem „zweiten Gerät“ mit demselben
 * Passwort wiederherstellen, falsches Passwort, ausschalten.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncEncryptionTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val server = MemoryDav()
    private val prefs = Prefs(ctx)
    private val db get() = ctx.repo.db

    @Before fun setUp() {
        SyncManager.connect = { server }
        prefs.url = "https://cloud.example/dav"
        prefs.user = "test"
        prefs.password = "app-passwort"
        runBlocking {
            db.vehicles().upsert(Vehicle(id = "v1", name = "BMW", initialOdometer = 1000))
            db.refuels().upsert(Refuel(id = "r1", vehicleId = "v1", odometer = 1500, amount = 40.0, totalPrice = 70.0))
        }
    }

    @After fun tearDown() {
        SyncManager.connect = { WebDavClient(it.url, it.user, it.password) }
    }

    private fun sync() = runBlocking { SyncManager.sync(ctx) }

    /** Wie ein frisch eingerichtetes zweites Gerät: keine Daten, keine Einstellungen zur Verschlüsselung. */
    private fun newDevice(passphrase: String) {
        kotlin.concurrent.thread { db.clearAllTables() }.join()
        prefs.syncEncrypt = false
        prefs.syncEncryptChanged = false
        prefs.syncPassphrase = passphrase
        prefs.syncKeyId = ""
        prefs.syncCheckFor = ""
    }

    @Test fun plainSyncStaysReadable() {
        assertTrue(sync().ok)
        assertTrue(server.text("spritbuch.json").contains("BMW"))
        assertNull(server.files[SyncCrypto.KEY_FILE])
    }

    @Test fun encryptedOnServerAndRestoredOnSecondDevice() {
        prefs.syncPassphrase = "geheim-geheim"
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        val first = sync()
        assertTrue(first.message, first.ok)
        assertNotNull(server.files[SyncCrypto.KEY_FILE])
        assertTrue(SyncCrypto.isEncrypted(server.files["spritbuch.json"]!!))
        assertFalse("Klartext auf dem Server", server.text("spritbuch.json").contains("BMW"))

        newDevice("geheim-geheim")
        val second = sync()
        assertTrue(second.message, second.ok)
        runBlocking {
            assertEquals(listOf("BMW"), db.vehicles().getAllRaw().map { it.name })
            assertEquals(1500, db.refuels().getAllRaw().single().odometer)
        }
        assertTrue("zweites Gerät übernimmt die Verschlüsselung", prefs.syncEncrypt)
    }

    @Test fun wrongPasswordChangesNothing() {
        prefs.syncPassphrase = "geheim-geheim"
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        assertTrue(sync().ok)
        val before = server.files["spritbuch.json"]!!.copyOf()

        newDevice("falsches-passwort")
        val r = sync()
        assertFalse(r.ok)
        assertTrue(r.message.startsWith(str(R.string.e2e_wrong_password) + " (" + str(R.string.e2e_file_data) + ")"))
        assertTrue("Serverdaten unverändert", before.contentEquals(server.files["spritbuch.json"]!!))
    }

    @Test fun missingPasswordIsReported() {
        prefs.syncPassphrase = "geheim-geheim"
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        assertTrue(sync().ok)

        newDevice("")
        val r = sync()
        assertFalse(r.ok)
        assertTrue(r.message, r.message.contains(str(R.string.e2e_need_password)))
    }

    @Test fun switchingOffWritesPlainTextAndRemovesKey() {
        prefs.syncPassphrase = "geheim-geheim"
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        assertTrue(sync().ok)

        prefs.syncEncrypt = false
        prefs.syncEncryptChanged = true
        val r = sync()
        assertTrue(r.message, r.ok)
        assertTrue(server.text("spritbuch.json").contains("BMW"))
        assertNull(server.files[SyncCrypto.KEY_FILE])
        assertFalse(prefs.syncEncryptChanged)
    }

    private fun encrypted() {
        prefs.syncPassphrase = "geheim-geheim"
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        assertTrue(sync().ok)
        assertNotNull("Prüfdatei angelegt", server.files["spritbuch.check"])
    }

    @Test fun incompleteUploadIsRepeated() {
        encrypted()
        runBlocking { db.refuels().upsert(Refuel(id = "r2", vehicleId = "v1", odometer = 1900, amount = 30.0, totalPrice = 55.0)) }
        server.truncateNext = 1
        val r = sync()
        assertTrue(r.message, r.ok)
        newDevice("geheim-geheim")
        assertTrue(sync().ok)
        runBlocking { assertEquals(2, db.refuels().getAllRaw().size) }
    }

    @Test fun damagedFileIsReplacedAutomatically() {
        encrypted()
        // Bruchstück wie nach einem abgebrochenen Upload
        server.files["spritbuch.json"] = server.files["spritbuch.json"]!!.copyOf(40)
        val r = sync()
        assertTrue(r.message, r.ok)
        newDevice("geheim-geheim")
        assertTrue(sync().ok)
        runBlocking { assertEquals(listOf("BMW"), db.vehicles().getAllRaw().map { it.name }) }
    }

    @Test fun damagedFileRepairedWithoutCheckFileWhenKeyWorkedBefore() {
        encrypted()
        server.files.remove("spritbuch.check")
        server.files["spritbuch.json"] = server.files["spritbuch.json"]!!.copyOf(40)
        assertTrue(sync().ok)
    }

    @Test fun wrongPasswordNeverReplacesServerData() {
        encrypted()
        server.files["spritbuch.json"] = server.files["spritbuch.json"]!!.copyOf(40)
        val broken = server.files["spritbuch.json"]!!.copyOf()
        newDevice("falsches-passwort")
        val r = sync()
        assertFalse(r.ok)
        assertTrue("nichts ersetzt", broken.contentEquals(server.files["spritbuch.json"]!!))
    }

    @Test fun damagedPlainFileIsReplaced() {
        assertTrue(sync().ok)
        server.files["spritbuch.json"] = server.files["spritbuch.json"]!!.copyOf(20)
        val r = sync()
        assertTrue(r.message, r.ok)
        assertTrue(server.text("spritbuch.json").contains("BMW"))
    }

    /** Viele alte Fahrten ohne Geschwindigkeit: Der Server darf keine Serie von „nicht gefunden“ sehen (CrowdSec sperrt sonst). */
    @Test fun oldTripsAreNotAskedForOneByOne() {
        val old = System.currentTimeMillis() - 86_400_000L
        runBlocking {
            for (i in 1..40) {
                Route.save(ctx, "alt$i", listOf(GeoPt(54.0, 9.0, 1_000_000L), GeoPt(54.02, 9.03, 1_060_000L)))
                db.trips().upsert(Trip(id = "alt$i", vehicleId = "v1", startTime = 1, endTime = 2, startKm = 10, endKm = 20, route = true, updatedAt = old))
            }
        }
        assertTrue(sync().ok)
        assertEquals(80, server.files.keys.count { it.startsWith("routes/") })
        assertEquals(0, server.notFound)
        // Zweites Gerät holt alles, ohne ins Leere zu greifen; danach fragt es gar nicht mehr
        (1..40).forEach { Route.delete(ctx, "alt$it") }
        prefs.uploadedRoutes = emptySet()
        assertTrue(sync().ok)
        assertEquals(40, (1..40).count { Route.load(ctx, "alt$it") != null })
        assertEquals(0, server.notFound)
        // Gelöschte Fahrt: nur entfernen, was es gibt
        runBlocking { ctx.repo.deleteTrip("alt1") }
        assertTrue(sync().ok)
        assertNull(server.files["routes/alt1.ptime"])
        assertEquals(0, server.notFound)
        // Server ohne Ordnerlisten: wie bisher einzeln
        server.lists = false
        Route.delete(ctx, "alt2")
        prefs.uploadedRoutes = prefs.uploadedRoutes - setOf("alt2.poly", "alt2.ptime")
        assertTrue(sync().ok)
        assertNotNull(Route.load(ctx, "alt2"))
    }

    @Test fun routeFileIsSyncedAndDeletedWithTrip() {
        encrypted()
        Route.save(ctx, "tr1", listOf(GeoPt(54.0, 9.0), GeoPt(54.02, 9.03)))
        runBlocking { ctx.repo.saveTrip(Trip(id = "tr1", vehicleId = "v1", startTime = 1, endTime = 2, startKm = 10, endKm = 20, route = true)) }
        assertTrue(sync().ok)
        assertNotNull(server.files["routes/tr1.poly"])
        assertTrue("Strecke verschlüsselt", SyncCrypto.isEncrypted(server.files["routes/tr1.poly"]!!))
        newDevice("geheim-geheim")
        Route.delete(ctx, "tr1")
        assertTrue(sync().ok)
        assertEquals(2, Route.load(ctx, "tr1")!!.size)
        runBlocking { ctx.repo.deleteTrip("tr1") }
        prefs.uploadedRoutes = setOf("tr1.poly")
        assertTrue(sync().ok)
        assertNull("auf dem Server entfernt", server.files["routes/tr1.poly"])
    }
}
