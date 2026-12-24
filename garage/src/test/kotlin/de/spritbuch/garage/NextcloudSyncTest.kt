package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncCrypto
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nextcloud im Speicher: Dateien mit ETag, If-Match wie beim echten Server. */
class FakeDav : DavFiles {
    val files = mutableMapOf<String, ByteArray>()
    val etags = mutableMapOf<String, String>()
    var puts = 0
    /** Vor dem nächsten Hochladen schreibt „ein anderes Gerät“ dazwischen. */
    var interfere: (() -> Unit)? = null

    override fun get(name: String) = files[name]?.let { DavFiles.Response(200, it, etags[name]) } ?: DavFiles.Response(404, null, null)

    override fun put(name: String, data: ByteArray, type: String, ifMatch: String?, ifNoneMatch: Boolean): Int {
        interfere?.let { interfere = null; it() }
        if (ifNoneMatch && name in files) return 412
        if (ifMatch != null && etags[name] != ifMatch) return 412
        write(name, data)
        puts++
        return 201
    }

    fun write(name: String, data: ByteArray) {
        files[name] = data
        etags[name] = "\"${System.nanoTime()}\""
    }

    override fun list(dir: String): List<String>? =
        files.keys.filter { it.startsWith("$dir/") }.map { it.removePrefix("$dir/") }.takeIf { it.isNotEmpty() || dir in dirs }

    val dirs = mutableSetOf<String>()
    override fun mkdir(dir: String) { dirs += dir }
    override fun delete(name: String) = if (files.remove(name) != null) 204 else 404

    fun data(): SyncData = Records.json.decodeFromString(SyncData.serializer(), files.getValue(NextcloudSync.FILE).decodeToString())
    fun put(d: SyncData) = write(NextcloudSync.FILE, Records.json.encodeToString(SyncData.serializer(), d).toByteArray())
}

class NextcloudSyncTest {
    private val db = testDb()
    private val users = Users(db)
    private val records = Records(db)
    private val links = NextcloudLinks(db)
    private val dav = FakeDav()
    private val store = FileStore(testConfig().dataDir)
    private val sync = NextcloudSync(links, records, store) { dav }
    private val uid = users.createLocal("martin").user.id

    private fun link(e2e: String? = null) = links.save(NextcloudLink(uid, "https://cloud.example/dav", "martin", "pw", e2e))

    @Test
    fun bringsBothSidesTogether() {
        link()
        dav.put(SyncData(refuels = listOf(Refuel(id = "aus-der-app", updatedAt = 1))))
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "vom-headunit", updatedAt = 2)))))
        val (ok, _) = sync.run(uid)
        assertTrue(ok)
        assertEquals(setOf("aus-der-app", "vom-headunit"), dav.data().refuels.map { it.id }.toSet())
        assertEquals(setOf("aus-der-app", "vom-headunit"), records.all(uid).refuels.map { it.id }.toSet())
        assertTrue(links.get(uid)!!.lastOk)
    }

    @Test
    fun noUploadWithoutChanges() {
        link()
        dav.put(SyncData(refuels = listOf(Refuel(id = "r", updatedAt = 1))))
        sync.run(uid)
        assertEquals(0, dav.puts)
        sync.run(uid)
        assertEquals(0, dav.puts)
    }

    @Test
    fun createsFileWhenMissing() {
        link()
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "r", updatedAt = 1)))))
        assertTrue(sync.run(uid).first)
        assertEquals("r", dav.data().refuels.single().id)
    }

    @Test
    fun conflictIsMergedAgain() {
        link()
        dav.put(SyncData(refuels = listOf(Refuel(id = "a", updatedAt = 1))))
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "b", updatedAt = 1)))))
        // Während Garage hochlädt, schreibt die App eine neue Betankung in die Datei
        dav.interfere = { dav.put(SyncData(refuels = listOf(Refuel(id = "a", updatedAt = 1), Refuel(id = "c", updatedAt = 3)))) }
        assertTrue(sync.run(uid).first)
        assertEquals(setOf("a", "b", "c"), dav.data().refuels.map { it.id }.toSet())
    }

    @Test
    fun encryptedFileNeedsPassword() {
        val salt = SyncCrypto.newSalt()
        dav.write(SyncCrypto.KEY_FILE, SyncCrypto.keyFile(salt))
        val key = SyncCrypto.derive("geheim", salt)
        val plain = Records.json.encodeToString(SyncData.serializer(), SyncData(refuels = listOf(Refuel(id = "x", updatedAt = 1))))
        dav.write(NextcloudSync.FILE, SyncCrypto.encrypt(key, plain.toByteArray()))

        link()
        val (ok, msg) = sync.run(uid)
        assertFalse(ok)
        assertTrue("Passwort" in msg)

        link("falsch")
        assertFalse(sync.run(uid).first)

        link("geheim")
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "y", updatedAt = 2)))))
        assertTrue(sync.run(uid).first)
        val back = SyncCrypto.decrypt(key, dav.files.getValue(NextcloudSync.FILE)).decodeToString()
        assertEquals(setOf("x", "y"), Records.json.decodeFromString(SyncData.serializer(), back).refuels.map { it.id }.toSet())
    }

    @Test
    fun oldTombstonesArePurged() {
        link()
        val old = System.currentTimeMillis() - 400L * 24 * 3600 * 1000
        dav.put(SyncData(refuels = listOf(Refuel(id = "alt", deleted = true, updatedAt = old), Refuel(id = "neu", updatedAt = 5))))
        sync.run(uid)
        assertEquals(listOf("neu"), dav.data().refuels.map { it.id })
        assertNull(records.all(uid).refuels.find { it.id == "alt" })
    }

    @Test
    fun filesGoBothWays() {
        link()
        // In Nextcloud: Foto des Fahrzeugs; in Garage: Beleg eines Service-Eintrags
        val v = Vehicle(id = "v1", photoVersion = 7, updatedAt = 1)
        val s = ServiceEntry(id = "s1", vehicleId = "v1", attachments = "beleg.pdf", updatedAt = 1)
        dav.put(SyncData(vehicles = listOf(v), services = listOf(s)))
        dav.write("photos/v1_7.jpg", byteArrayOf(1, 2, 3))
        store.write(uid, "attachments", "beleg.pdf", byteArrayOf(9))
        store.write(uid, "attachments", "verwaist.pdf", byteArrayOf(8))
        assertTrue(sync.run(uid).first)
        assertTrue(store.file(uid, "photos", "v1_7.jpg").readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        assertTrue(dav.files.getValue("attachments/beleg.pdf").contentEquals(byteArrayOf(9)))
        assertFalse("attachments/verwaist.pdf" in dav.files)
    }

    @Test
    fun routesOfDeletedTripsAreRemovedOnBothSides() {
        link()
        dav.put(SyncData(trips = listOf(Trip(id = "weg", route = true, deleted = true, updatedAt = System.currentTimeMillis()), Trip(id = "bleibt", route = true, updatedAt = 1))))
        for (n in listOf("weg.poly", "weg.ptime", "weg.pspeed", "bleibt.poly")) {
            dav.write("routes/$n", byteArrayOf(1))
            store.write(uid, "routes", n, byteArrayOf(1))
        }
        assertTrue(sync.run(uid).first)
        assertEquals(setOf("routes/bleibt.poly"), dav.files.keys.filter { it.startsWith("routes/") }.toSet())
        assertEquals(listOf("bleibt.poly"), store.list(uid, "routes").map { it.name })
    }
}
