package de.spritbuch.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.spritbuch.app.garage.DevicesCard
import de.spritbuch.app.garage.GarageClient
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Womit die App abgleicht; es gilt immer genau ein Ziel. */
enum class SyncTarget(@StringRes val label: Int, @StringRes val info: Int, @StringRes val serverLabel: Int) {
    GARAGE(R.string.garage_name, R.string.garage_info, R.string.garage_server),
    NEXTCLOUD(R.string.nextcloud_name, R.string.nextcloud_info, R.string.nextcloud_server),
    WEBDAV(R.string.webdav_name, R.string.webdav_info, R.string.webdav_server);

    companion object {
        /** Das eingerichtete Ziel; null = noch keines. */
        fun of(prefs: Prefs): SyncTarget? = when {
            !prefs.configured -> null
            prefs.isGarage && prefs.garageCheckedFor == prefs.url -> GARAGE
            "/remote.php/dav/files/" in prefs.url -> NEXTCLOUD
            else -> WEBDAV
        }
    }
}

/** Zugangsdaten, wie sie im Formular stehen. */
private data class SyncAccess(val server: String = "", val user: String = "", val password: String = "", val folder: String = "FuelAndWrench") {
    val complete: Boolean get() = server.isNotBlank() && user.isNotBlank() && password.isNotBlank()

    companion object {
        fun of(prefs: Prefs): SyncAccess {
            // Bisherige Einrichtung (vollständige WebDAV-URL) in Server + Ordner zerlegen
            val marker = "/remote.php/dav/files/"
            return when {
                prefs.server.isNotBlank() -> SyncAccess(prefs.server, prefs.user, prefs.password, prefs.folder)
                marker in prefs.url -> SyncAccess(
                    prefs.url.substringBefore(marker), prefs.user, prefs.password,
                    Uri.decode(prefs.url.substringAfter(marker).substringAfter('/', "")),
                )
                else -> SyncAccess(prefs.url, prefs.user, prefs.password, "")
            }
        }
    }
}

/** Einstellungen → Synchronisation: Ziel wählen, dort anmelden, Zustand der Verbindung. */
@Composable
fun SyncSettings(prefs: Prefs, status: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val running by SyncManager.running.collectAsStateWithLifecycle()
    var connected by remember { mutableStateOf(SyncTarget.of(prefs)) }
    var target by remember { mutableStateOf(connected ?: SyncTarget.NEXTCLOUD) }
    var access by remember { mutableStateOf(if (connected != null) SyncAccess.of(prefs) else SyncAccess()) }
    var editing by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var askDisconnect by remember { mutableStateOf(false) }
    val ensureLan = rememberLanPermission(ctx)

    fun show(t: SyncTarget) {
        target = t
        access = if (t == connected) SyncAccess.of(prefs) else SyncAccess()
        editing = false
        info = null
    }

    suspend fun sync() {
        SyncScheduler.schedulePeriodic(ctx)
        SyncManager.sync(ctx)
        // Erst der Abgleich stellt fest, ob hinter einer von Hand eingetragenen Adresse Garage steckt
        SyncTarget.of(prefs)?.let { if (it != connected) { connected = it; show(it) } }
    }

    suspend fun save(a: SyncAccess) {
        ensureLan(a.server)
        val server = Nextcloud.normalizeServer(a.server)
        if (target == SyncTarget.GARAGE) {
            GarageClient.connect(prefs, server, a.user, a.password)
        } else {
            val root = if (Nextcloud.productName(server) != null) Nextcloud.davRoot(server, a.user) else server
            prefs.server = server
            prefs.folder = a.folder
            prefs.url = if (a.folder.isBlank()) root else root + "/" + encodePath(a.folder)
            prefs.user = a.user
            prefs.password = a.password
            prefs.forgetUploads()
        }
        connected = SyncTarget.of(prefs)
        connected?.let { show(it) }
        sync()
    }

    /** Fehler beim Verbinden als Meldung unter dem Formular. */
    fun attempt(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                info = str(R.string.login_failed, e.message ?: str(R.string.server_unreachable))
            }
        }
    }

    Text(str(R.string.sync_with), style = MaterialTheme.typography.labelLarge)
    SingleChips(SyncTarget.entries.map { str(it.label) }, str(target.label)) { sel ->
        SyncTarget.entries.firstOrNull { str(it.label) == sel }?.let(::show)
    }

    if (target == connected && !editing) {
        ConnectionCard(target, access, status, prefs.lastSyncOk != false)
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        Button(onClick = { attempt { ensureLan(access.server); sync() } }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
            Text(str(R.string.sync_now_button))
        }
        OutlinedButton(onClick = { editing = true }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.sync_edit)) }
        OutlinedButton(onClick = { askDisconnect = true }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
            Text(str(R.string.sync_disconnect), color = MaterialTheme.colorScheme.error)
        }
        Text(str(R.string.sync_auto_info), style = MaterialTheme.typography.bodySmall)
        if (target == SyncTarget.GARAGE) DevicesCard()
    } else {
        Text(str(target.info), style = MaterialTheme.typography.bodySmall)
        connected?.takeIf { it != target }?.let {
            Text(str(R.string.sync_replaces, str(it.label), str(target.label)), style = MaterialTheme.typography.bodyMedium)
        }
        AccessForm(target, access, prefs, running, info, { access = it }, { info = it }, ensureLan, ::attempt, ::save)
        if (editing) TextButton(onClick = { show(target) }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.cancel)) }
    }

    if (askDisconnect) {
        AlertDialog(
            onDismissRequest = { askDisconnect = false },
            title = { Text(str(R.string.sync_disconnect_q, str(target.label))) },
            text = { Text(str(R.string.sync_disconnect_info)) },
            confirmButton = {
                TextButton(onClick = {
                    askDisconnect = false
                    prefs.disconnect()
                    SyncScheduler.cancel(ctx)
                    SyncManager.status.value = ""
                    connected = null
                    show(target)
                }) { Text(str(R.string.sync_disconnect)) }
            },
            dismissButton = { TextButton(onClick = { askDisconnect = false }) { Text(str(R.string.cancel)) } },
        )
    }
}

/** Android 17+: Zugriff aufs lokale Netz erst erfragen, wenn der Server wirklich dort liegt. */
@Composable
private fun rememberLanPermission(ctx: Context): suspend (String) -> Unit {
    var answer by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { answer?.complete(it) }
    return { server ->
        if (LocalNet.missing(ctx, server)) {
            val wait = CompletableDeferred<Boolean>()
            answer = wait
            launcher.launch(LocalNet.PERMISSION)
            wait.await()
        }
    }
}

@Composable
private fun ConnectionCard(target: SyncTarget, access: SyncAccess, status: String, ok: Boolean) {
    val color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.Warning, contentDescription = null, tint = color)
                Text(str(R.string.sync_connected, str(target.label)), style = MaterialTheme.typography.titleMedium, color = color)
            }
            Text(access.server.substringAfter("://") + " · " + access.user, style = MaterialTheme.typography.bodyMedium)
            if (target != SyncTarget.GARAGE) Text(str(R.string.folder) + ": /" + access.folder, style = MaterialTheme.typography.bodyMedium)
            if (status.isNotBlank()) Text(str(R.string.last_sync, status), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Formular zum gewählten Ziel; Ordner und Verschlüsselung gibt es bei Garage nicht. */
@Composable
private fun AccessForm(
    target: SyncTarget, access: SyncAccess, prefs: Prefs, running: Boolean, info: String?,
    onChange: (SyncAccess) -> Unit, onInfo: (String?) -> Unit,
    ensureLan: suspend (String) -> Unit, attempt: (suspend () -> Unit) -> Unit, save: suspend (SyncAccess) -> Unit,
) {
    val ctx = LocalContext.current
    val garage = target == SyncTarget.GARAGE
    var manual by remember(target) { mutableStateOf(target == SyncTarget.WEBDAV) }
    var loggingIn by remember(target) { mutableStateOf(false) }
    var pickerDav by remember { mutableStateOf<WebDavClient?>(null) }
    var e2e by remember { mutableStateOf(prefs.syncEncrypt) }
    var e2ePass by remember { mutableStateOf(prefs.syncPassphrase) }
    val e2eOk = garage || !e2e || e2ePass.length >= 8

    OutlinedTextField(
        access.server, { onChange(access.copy(server = it)) }, label = { Text(str(target.serverLabel)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    if (target != SyncTarget.WEBDAV) {
        Button(
            enabled = access.server.isNotBlank() && !loggingIn && !running,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                attempt {
                    loggingIn = true
                    try {
                        val entered = access.copy(server = loginServer(target, access.server, ensureLan))
                        onChange(entered)
                        onInfo(str(R.string.login_browser))
                        val res = browserLogin(ctx, entered.server)
                        if (res == null) {
                            onInfo(str(R.string.login_expired))
                        } else {
                            val done = entered.copy(user = res.loginName, password = res.appPassword)
                            onChange(done)
                            // Garage braucht keine weiteren Angaben: gleich speichern und abgleichen
                            onInfo(if (garage) null else str(R.string.logged_in_as, res.loginName))
                            if (garage) save(done)
                        }
                    } finally {
                        loggingIn = false
                    }
                }
            },
        ) { Text(if (loggingIn) str(R.string.login_waiting) else str(R.string.login_at, str(target.label))) }
    }
    info?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (manual) {
        OutlinedTextField(access.user, { onChange(access.copy(user = it)) }, label = { Text(str(R.string.user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        PasswordField(str(if (garage) R.string.garage_key else R.string.app_password), access.password) { onChange(access.copy(password = it)) }
    } else {
        TextButton(onClick = { manual = true }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.login_manual)) }
    }
    if (!garage) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(str(R.string.folder), style = MaterialTheme.typography.labelMedium)
                Text("/" + access.folder, style = MaterialTheme.typography.bodyLarge)
            }
            OutlinedButton(
                enabled = access.complete,
                onClick = {
                    attempt {
                        ensureLan(access.server)
                        onInfo(str(R.string.connecting))
                        val server = Nextcloud.normalizeServer(access.server)
                        val root = if (Nextcloud.productName(server) != null) Nextcloud.davRoot(server, access.user) else server
                        onInfo(null)
                        pickerDav = WebDavClient(root, access.user, access.password)
                    }
                },
            ) { Text(str(R.string.choose_folder)) }
        }
        LabeledSwitch(str(R.string.e2e_title), e2e) { e2e = it }
        Text(str(R.string.e2e_info), style = MaterialTheme.typography.bodySmall)
        PasswordField(str(R.string.e2e_password), e2ePass, if (e2eOk) null else str(R.string.e2e_too_short)) { e2ePass = it }
        // Zum Vergleichen: alle Geräte müssen dieselbe Kennung zeigen
        if (e2e && prefs.syncKeyId.isNotEmpty()) Text(str(R.string.e2e_key_id, prefs.syncKeyId), style = MaterialTheme.typography.bodySmall)
    }
    if (!garage || manual) {
        Button(
            onClick = {
                attempt {
                    if (!garage) {
                        if (e2e != prefs.syncEncrypt) {
                            prefs.syncEncrypt = e2e
                            prefs.syncEncryptChanged = true
                        }
                        prefs.syncPassphrase = e2ePass
                    }
                    save(access)
                }
            },
            enabled = !running && !loggingIn && e2eOk && access.complete,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(str(R.string.save_and_sync)) }
    }
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())

    pickerDav?.let { dav ->
        FolderPickerDialog(
            dav = dav,
            initial = access.folder,
            onPick = { onChange(access.copy(folder = it)); pickerDav = null },
            onDismiss = { pickerDav = null },
        )
    }
}

@Composable
private fun PasswordField(label: String, value: String, error: String? = null, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Adresse für die Anmeldung; meldet, wenn dort ein anderer Server läuft als gewählt. */
private suspend fun loginServer(target: SyncTarget, entered: String, ensureLan: suspend (String) -> Unit): String {
    // Angemeldet wird am Server selbst, nicht am WebDAV-Pfad von Garage (/dav)
    val server = Nextcloud.normalizeServer(entered).removeSuffix("/dav")
    ensureLan(server)
    val found = Nextcloud.productName(server) ?: throw IOException(str(R.string.sync_not_found, str(target.label)))
    val garage = GarageClient.isProduct(found)
    if (garage != (target == SyncTarget.GARAGE)) {
        throw IOException(str(R.string.sync_other_server, str((if (garage) SyncTarget.GARAGE else SyncTarget.NEXTCLOUD).label)))
    }
    return server
}

/** Anmeldung im Browser (Login Flow v2); null = nicht rechtzeitig bestätigt. */
private suspend fun browserLogin(ctx: Context, server: String): Nextcloud.LoginResult? {
    val start = try {
        Nextcloud.startLogin(server)
    } catch (e: IllegalArgumentException) {
        throw IOException(str(R.string.server_unreachable), e)
    }
    ctx.startActivity(Intent(Intent.ACTION_VIEW, start.loginUrl.toUri()))
    repeat(600) {
        delay(2000)
        Nextcloud.poll(start)?.let { return it }
    }
    return null
}
