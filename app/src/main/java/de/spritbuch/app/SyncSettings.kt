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
import androidx.compose.runtime.Stable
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
import kotlinx.coroutines.CoroutineScope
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

/** Zustand der Seite: gewähltes Ziel, die Angaben dazu und die letzte Meldung. */
@Stable
private class SyncForm(private val ctx: Context, val prefs: Prefs, private val scope: CoroutineScope, private val ensureLan: suspend (String) -> Unit) {
    var connected by mutableStateOf(SyncTarget.of(prefs))
        private set
    var target by mutableStateOf(connected ?: SyncTarget.NEXTCLOUD)
        private set
    var access by mutableStateOf(if (connected != null) SyncAccess.of(prefs) else SyncAccess())
    var editing by mutableStateOf(false)
    var info by mutableStateOf<String?>(null)
        private set
    val garage get() = target == SyncTarget.GARAGE

    fun show(t: SyncTarget) {
        target = t
        access = if (t == connected) SyncAccess.of(prefs) else SyncAccess()
        editing = false
        info = null
    }

    /** Fehler beim Verbinden als Meldung unter dem Formular. */
    private fun attempt(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                info = str(R.string.login_failed, e.message ?: str(R.string.server_unreachable))
            }
        }
    }

    fun syncNow() = attempt { ensureLan(access.server); sync() }

    private suspend fun sync() {
        SyncScheduler.schedulePeriodic(ctx)
        SyncManager.sync(ctx)
        // Erst der Abgleich stellt fest, ob hinter einer von Hand eingetragenen Adresse Garage steckt
        SyncTarget.of(prefs)?.let { if (it != connected) { connected = it; show(it) } }
    }

    /** Im Browser anmelden; [waiting] = Anmeldung läuft. */
    fun login(waiting: (Boolean) -> Unit) = attempt {
        val wanted = target
        waiting(true)
        try {
            access = access.copy(server = loginServer(target, access.server, ensureLan))
            info = str(R.string.login_browser)
            val res = browserLogin(ctx, access.server)
            // Inzwischen ein anderes Ziel gewählt: Die Anmeldung gehört nicht dorthin
            if (target != wanted) return@attempt
            if (res == null) {
                info = str(R.string.login_expired)
            } else {
                access = access.copy(user = res.loginName, password = res.appPassword)
                // Garage braucht keine weiteren Angaben: gleich speichern und abgleichen
                info = if (garage) null else str(R.string.logged_in_as, res.loginName)
                if (garage) store()
            }
        } finally {
            waiting(false)
        }
    }

    fun chooseFolder(open: (WebDavClient) -> Unit) = attempt {
        ensureLan(access.server)
        info = str(R.string.connecting)
        val root = davRoot(Nextcloud.normalizeServer(access.server))
        info = null
        open(WebDavClient(root, access.user, access.password))
    }

    fun save(encryption: Encryption) = attempt {
        if (!garage) encryption.store(prefs)
        store()
    }

    private suspend fun store() {
        val a = access
        ensureLan(a.server)
        val server = Nextcloud.normalizeServer(a.server)
        if (garage) {
            GarageClient.connect(prefs, server, a.user, a.password)
        } else {
            val root = davRoot(server)
            prefs.server = server
            prefs.folder = a.folder
            prefs.url = if (a.folder.isBlank()) root else root + "/" + encodePath(a.folder)
            prefs.user = a.user
            prefs.password = a.password
            prefs.forgetUploads()
        }
        connected = SyncTarget.of(prefs)
        connected?.let(::show)
        sync()
    }

    private suspend fun davRoot(server: String) = if (Nextcloud.productName(server) != null) Nextcloud.davRoot(server, access.user) else server

    fun disconnect() {
        prefs.disconnect()
        SyncScheduler.cancel(ctx)
        SyncManager.status.value = ""
        connected = null
        show(target)
    }
}

/** Eingaben zur Ende-zu-Ende-Verschlüsselung. */
@Stable
private class Encryption(prefs: Prefs) {
    var on by mutableStateOf(prefs.syncEncrypt)
    var password by mutableStateOf(prefs.syncPassphrase)
    val ok get() = !on || password.length >= 8

    fun store(prefs: Prefs) {
        if (on != prefs.syncEncrypt) {
            prefs.syncEncrypt = on
            prefs.syncEncryptChanged = true
        }
        prefs.syncPassphrase = password
    }
}

/** Einstellungen → Synchronisation: Ziel wählen, dort anmelden, Zustand der Verbindung. */
@Composable
fun SyncSettings(prefs: Prefs, status: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ensureLan = rememberLanPermission(ctx)
    val form = remember { SyncForm(ctx, prefs, scope, ensureLan) }
    val running by SyncManager.running.collectAsStateWithLifecycle()

    Text(str(R.string.sync_with), style = MaterialTheme.typography.labelLarge)
    SingleChips(SyncTarget.entries.map { str(it.label) }, str(form.target.label)) { sel ->
        SyncTarget.entries.firstOrNull { str(it.label) == sel }?.let(form::show)
    }
    if (form.target == form.connected && !form.editing) Connected(form, status, running)
    else {
        Text(str(form.target.info), style = MaterialTheme.typography.bodySmall)
        form.connected?.takeIf { it != form.target }?.let {
            Text(str(R.string.sync_replaces, str(it.label), str(form.target.label)), style = MaterialTheme.typography.bodyMedium)
        }
        AccessForm(form, running)
        if (form.editing) TextButton(onClick = { form.show(form.target) }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.cancel)) }
    }
}

/** Eingerichtete Verbindung: Zustand, sofort abgleichen, ändern, trennen. */
@Composable
private fun Connected(form: SyncForm, status: String, running: Boolean) {
    var ask by remember { mutableStateOf(false) }
    ConnectionCard(form.target, form.access, status, form.prefs.lastSyncOk != false)
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
    Button(onClick = form::syncNow, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.sync_now_button)) }
    OutlinedButton(onClick = { form.editing = true }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.sync_edit)) }
    OutlinedButton(onClick = { ask = true }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
        Text(str(R.string.sync_disconnect), color = MaterialTheme.colorScheme.error)
    }
    Text(str(R.string.sync_auto_info), style = MaterialTheme.typography.bodySmall)
    if (form.garage) DevicesCard()
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(str(R.string.sync_disconnect_q, str(form.target.label))) },
        text = { Text(str(R.string.sync_disconnect_info)) },
        confirmButton = { TextButton(onClick = { ask = false; form.disconnect() }) { Text(str(R.string.sync_disconnect)) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(str(R.string.cancel)) } },
    )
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
private fun AccessForm(form: SyncForm, running: Boolean) {
    val access = form.access
    var manual by remember(form.target) { mutableStateOf(form.target == SyncTarget.WEBDAV) }
    var loggingIn by remember(form.target) { mutableStateOf(false) }
    val encryption = remember { Encryption(form.prefs) }

    OutlinedTextField(
        access.server, { form.access = access.copy(server = it) }, label = { Text(str(form.target.serverLabel)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    if (form.target != SyncTarget.WEBDAV) Button(
        onClick = { form.login { loggingIn = it } }, enabled = access.server.isNotBlank() && !loggingIn && !running, modifier = Modifier.fillMaxWidth(),
    ) { Text(if (loggingIn) str(R.string.login_waiting) else str(R.string.login_at, str(form.target.label))) }
    form.info?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (manual) {
        OutlinedTextField(access.user, { form.access = access.copy(user = it) }, label = { Text(str(R.string.user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        PasswordField(str(if (form.garage) R.string.garage_key else R.string.app_password), access.password) { form.access = access.copy(password = it) }
    } else {
        TextButton(onClick = { manual = true }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.login_manual)) }
    }
    if (!form.garage) {
        FolderRow(form)
        EncryptionFields(encryption, form.prefs.syncKeyId)
    }
    if (!form.garage || manual) Button(
        onClick = { form.save(encryption) }, enabled = !running && !loggingIn && (form.garage || encryption.ok) && access.complete, modifier = Modifier.fillMaxWidth(),
    ) { Text(str(R.string.save_and_sync)) }
    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun FolderRow(form: SyncForm) {
    var picker by remember { mutableStateOf<WebDavClient?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(str(R.string.folder), style = MaterialTheme.typography.labelMedium)
            Text("/" + form.access.folder, style = MaterialTheme.typography.bodyLarge)
        }
        OutlinedButton(onClick = { form.chooseFolder { picker = it } }, enabled = form.access.complete) { Text(str(R.string.choose_folder)) }
    }
    picker?.let { dav ->
        FolderPickerDialog(
            dav = dav,
            initial = form.access.folder,
            onPick = { form.access = form.access.copy(folder = it); picker = null },
            onDismiss = { picker = null },
        )
    }
}

/** [keyId]: zum Vergleichen, alle Geräte müssen dieselbe Kennung zeigen. */
@Composable
private fun EncryptionFields(encryption: Encryption, keyId: String) {
    LabeledSwitch(str(R.string.e2e_title), encryption.on) { encryption.on = it }
    Text(str(R.string.e2e_info), style = MaterialTheme.typography.bodySmall)
    PasswordField(str(R.string.e2e_password), encryption.password, if (encryption.ok) null else str(R.string.e2e_too_short)) { encryption.password = it }
    if (encryption.on && keyId.isNotEmpty()) Text(str(R.string.e2e_key_id, keyId), style = MaterialTheme.typography.bodySmall)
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
