package de.spritbuch.app.garage

import android.content.Context
import de.spritbuch.app.DeltaState
import de.spritbuch.app.DeviceInfo
import de.spritbuch.app.GarageInfo
import de.spritbuch.app.Http
import de.spritbuch.app.Prefs
import de.spritbuch.app.R
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.SyncResponse
import de.spritbuch.app.httpMessage
import de.spritbuch.app.str
import de.spritbuch.app.writeSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException

// Garage, der eigene Server zu Fuel & Wrench: Einträge gehen einzeln hin und her statt als ganze Datei.
// Fotos, Belege und Strecken laufen wie bei Nextcloud über WebDAV. Angebunden ist das nur in SyncManager.exchange.

/** Austausch geänderter Einträge mit Garage (in Tests durch einen Speicher-Server ersetzbar). */
interface GarageApi {
    fun sync(request: SyncRequest): SyncResponse
}

class GarageClient(private val base: String, private val key: String) : GarageApi {

    override fun sync(request: SyncRequest): SyncResponse {
        val body = json.encodeToString(SyncRequest.serializer(), request).toRequestBody("application/json".toMediaType())
        return Http.sync.newCall(request("sync").post(body).build()).execute().use {
            if (!it.isSuccessful) throw IOException(httpMessage(it.code))
            json.decodeFromString(SyncResponse.serializer(), it.body?.string().orEmpty())
        }
    }

    /** Geräte des Kontos mit ihrem Zustand (ab Garage 0.13). */
    fun devices(): List<DeviceInfo> = Http.short.newCall(request("devices").get().build()).execute().use {
        if (!it.isSuccessful) throw IOException(httpMessage(it.code))
        json.decodeFromString(ListSerializer(DeviceInfo.serializer()), it.body?.string().orEmpty())
    }

    /** Ist das ein Garage-Server? null = nicht feststellbar (Serverfehler, Schlüssel ungültig). Ohne Verbindung: [IOException]. */
    private fun isGarage(): Boolean? = Http.short.newCall(request("me").get().build()).execute().use {
        when {
            it.code >= 500 || it.code == 401 -> null
            !it.isSuccessful -> false
            else -> runCatching { json.decodeFromString(GarageInfo.serializer(), it.body?.string().orEmpty()).garage.isNotEmpty() }.getOrDefault(false)
        }
    }

    private fun request(path: String) = Request.Builder().url("$base/api/v1/$path").header("Authorization", "Bearer $key")

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun of(prefs: Prefs) = GarageClient(serverOf(prefs.url), prefs.password)

        /** Garage zur eingestellten Adresse; null = anderer Server. Das Ergebnis gilt, bis die Adresse sich ändert. */
        fun detect(prefs: Prefs): GarageApi? {
            val client = of(prefs)
            if (prefs.garageCheckedFor != prefs.url) {
                val garage = client.isGarage() ?: return null
                prefs.isGarage = garage
                prefs.garageCheckedFor = prefs.url
            }
            return client.takeIf { prefs.isGarage }
        }

        /** Meldet sich unter status.php ein Garage-Server? */
        fun isProduct(name: String): Boolean = "Garage" in name

        /** Prüft den Geräteschlüssel und stellt den Abgleich auf Garage um; sonst [IOException], alles bleibt beim Alten. */
        suspend fun connect(prefs: Prefs, server: String, user: String, key: String) = withContext(Dispatchers.IO) {
            val base = serverOf(server)
            when (GarageClient(base, key.trim()).isGarage()) {
                true -> Unit
                false -> throw IOException(str(R.string.sync_not_found, str(R.string.garage_name)))
                null -> throw IOException(str(R.string.garage_key_invalid))
            }
            prefs.server = base
            prefs.folder = ""
            prefs.url = "$base/dav"
            prefs.user = user
            prefs.password = key.trim()
            prefs.forgetUploads()
            prefs.isGarage = true
            prefs.garageCheckedFor = prefs.url
        }

        /** Adresse des Servers ohne den WebDAV-Pfad. */
        fun serverOf(url: String): String = url.substringBefore("/remote.php/").substringBefore("/dav").trimEnd('/')
    }
}

/** Gemerkter Stand des Abgleichs mit Garage (siehe [DeltaState]), als Datei neben der Datenbank. */
object GarageState {
    private val json = Json { ignoreUnknownKeys = true }
    private fun file(ctx: Context) = File(ctx.filesDir, "garage_state.json")

    fun load(ctx: Context): DeltaState =
        runCatching { json.decodeFromString(DeltaState.serializer(), file(ctx).readText()) }.getOrDefault(DeltaState())

    fun save(ctx: Context, state: DeltaState) = file(ctx).writeSafely(json.encodeToString(DeltaState.serializer(), state).toByteArray())
}
