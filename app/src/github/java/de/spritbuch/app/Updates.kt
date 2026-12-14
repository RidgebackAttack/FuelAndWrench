package de.spritbuch.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * Hinweis auf neue Versionen für direkt (z. B. per Browser) installierte APKs.
 * Wer über F-Droid, Obtainium oder einen anderen Store installiert, bekommt Updates dort – dann prüft die App nicht.
 */
object UpdateChecker {
    private const val API = "https://api.github.com/repos/RidgebackAttack/FuelAndWrench/releases/latest"
    private const val CHANNEL = "updates"
    private val stores = setOf(
        "org.fdroid.fdroid", "org.fdroid.basic", "org.fdroid.fdroid.privileged",
        "dev.imranr.obtainium", "dev.imranr.obtainium.fdroid",
        "com.looker.droidify", "com.machiav3lli.fdroid", "app.accrescent.client",
        "com.aurora.store", "com.android.vending", "in.sunilpaulmathew.izzyondroid",
    )
    val available = MutableStateFlow<UpdateInfo?>(null)

    fun installer(ctx: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
    }.getOrNull()

    /** true, wenn die App nicht über einen App-Store/Updater installiert wurde. */
    fun isDirectInstall(ctx: Context): Boolean = installer(ctx) !in stores

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    /** Vergleicht Versionen wie „1.10.2“ zahlenweise. */
    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val l = local.removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Prüft höchstens alle 20 Stunden (oder sofort mit force). */
    suspend fun check(ctx: Context, force: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        val prefs = Prefs(ctx)
        if (!isDirectInstall(ctx) || !prefs.updateCheck) return@withContext null
        val cached = prefs.latestRelease
        if (!force && now() - prefs.lastUpdateCheck < 20 * 3_600_000L) {
            return@withContext cached?.takeIf { isNewer(it.version, currentVersion(ctx)) }.also { available.value = it }
        }
        val info = runCatching {
            val http = Http.short
            val req = Request.Builder().url(API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "FuelAndWrench-Android")
                .build()
            val body = http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: return@runCatching null
            val o = Json.parseToJsonElement(body).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
            val page = o["html_url"]?.jsonPrimitive?.contentOrNull ?: "$SOURCE_URL/releases"
            val assets = o["assets"]?.jsonArray?.mapNotNull { a ->
                val url = a.jsonObject["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                url to (a.jsonObject["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L)
            }?.filter { it.first.endsWith(".apk") }.orEmpty()
            val apks = assets.map { it.first }
            // Passende APK für den Prozessor, sonst die Universal-APK
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: ""
            val apk = apks.firstOrNull { it.endsWith("-$abi.apk") }
                ?: apks.firstOrNull { a -> listOf("arm64-v8a", "armeabi-v7a").none { a.endsWith("-$it.apk") } }
                ?: apks.firstOrNull()
            UpdateInfo(tag.removePrefix("v"), page, apk, assets.firstOrNull { it.first == apk }?.second ?: 0L)
        }.getOrNull()
        prefs.lastUpdateCheck = now()
        if (info != null) prefs.latestRelease = info
        val newer = (info ?: cached)?.takeIf { isNewer(it.version, currentVersion(ctx)) }
        available.value = newer
        if (newer != null && prefs.notifiedUpdate != newer.version) {
            prefs.notifiedUpdate = newer.version
            notify(ctx, newer)
        }
        newer
    }

    /** Update holen: in der App laden und installieren; ohne passende APK die Release-Seite öffnen. */
    fun open(ctx: Context, info: UpdateInfo) {
        if (info.apkUrl != null) { UpdateInstaller.start(ctx, info); return }
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.apkUrl ?: info.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun notify(ctx: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.update_channel), NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.update_available, info.version))
            .setContentText(ctx.getString(R.string.update_tap))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(4711, n)
        } catch (_: SecurityException) {
        }
    }
}

/**
 * Update in der App: APK laden (Fortschritt in [state]), prüfen und den Android-Installationsdialog öffnen.
 * Nur in der GitHub-Fassung; F-Droid aktualisiert selbst.
 */
object UpdateInstaller {
    sealed interface State {
        data object Idle : State
        data class Loading(val info: UpdateInfo, val done: Long, val total: Long) : State
        data class Ready(val info: UpdateInfo) : State
        data class Failed(val info: UpdateInfo, val message: String) : State
    }

    val state = kotlinx.coroutines.flow.MutableStateFlow<State>(State.Idle)
    private var job: kotlinx.coroutines.Job? = null

    private fun dir(ctx: Context) = java.io.File(ctx.cacheDir, "update").apply { mkdirs() }
    private fun file(ctx: Context) = java.io.File(dir(ctx), "update.apk")

    fun start(ctx: Context, info: UpdateInfo) {
        val app = ctx.applicationContext
        val url = info.apkUrl ?: return
        if (state.value is State.Loading) return
        job = app.repo.launch {
            val part = java.io.File(dir(app), "update.apk.part")
            try {
                state.value = State.Loading(info, 0, info.size)
                Http.sync.newCall(Request.Builder().url(url).header("User-Agent", "FuelAndWrench-Android").build()).execute().use { r ->
                    if (!r.isSuccessful) throw java.io.IOException(httpMessage(r.code))
                    val body = r.body ?: throw java.io.IOException(str(R.string.update_failed))
                    val total = body.contentLength().takeIf { it > 0 } ?: info.size
                    var done = 0L
                    var shown = 0L
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (done - shown > 128 * 1024) { shown = done; state.value = State.Loading(info, done, total) }
                            }
                        }
                    }
                }
                if (!fits(app, part)) {
                    part.delete()
                    state.value = State.Failed(info, str(R.string.update_bad_file))
                    return@launch
                }
                file(app).delete()
                part.renameTo(file(app))
                state.value = State.Ready(info)
                install(app)
            } catch (e: kotlinx.coroutines.CancellationException) {
                part.delete()
                state.value = State.Idle
                throw e
            } catch (e: Exception) {
                DebugLog.info("Update: ${e.javaClass.simpleName} ${e.message}")
                part.delete()
                state.value = State.Failed(info, str(R.string.update_failed))
            }
        }
    }

    fun cancel() {
        job?.cancel()
        state.value = State.Idle
    }

    /** Gleiche App, neuere Version und dieselbe Signatur – sonst wird die Datei verworfen. */
    @Suppress("DEPRECATION")
    internal fun fits(ctx: Context, apk: java.io.File): Boolean {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return false
        val cur = runCatching { pm.getPackageInfo(ctx.packageName, flags) }.getOrNull() ?: return false
        if (new.packageName != ctx.packageName) return false
        if (androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(new) <= androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(cur)) return false
        fun sigs(p: android.content.pm.PackageInfo): Set<String> =
            (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures)
                .orEmpty().map { it.toCharsString() }.toSet()
        val a = sigs(new)
        return a.isNotEmpty() && a == sigs(cur)
    }

    /** Installationsdialog öffnen; beim ersten Mal erst die Android-Freigabe „Apps installieren“. */
    fun install(ctx: Context) {
        val f = file(ctx)
        if (!f.isFile) { state.value = State.Idle; return }
        val pm = ctx.packageManager
        val intent = if (!pm.canRequestPackageInstalls()) {
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
        } else {
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(AttachmentStore.uri(ctx, f), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { DebugLog.info("Update: Installation nicht gestartet: ${it.javaClass.simpleName}") }
    }

    /** Nach erfolgreichem Update aufräumen (beim Start der neuen Version). */
    fun cleanup(ctx: Context) {
        if (state.value is State.Idle) runCatching { dir(ctx).listFiles()?.forEach { it.delete() } }
    }
}
