package de.spritbuch.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SyncOk = Color(0xFF2E7D32)

/** Zustand des letzten Abgleichs: aus diesem Lauf der App, sonst der gespeicherte; null = noch nie / nicht eingerichtet. */
@Composable
private fun lastSyncOk(): Boolean? {
    val ctx = LocalContext.current
    val last by SyncManager.last.collectAsStateWithLifecycle()
    val prefs = remember { Prefs(ctx) }
    return if (!prefs.configured) null else last?.ok ?: prefs.lastSyncOk
}

/**
 * Abgleich-Symbol für die Titelleiste: Pfeile, die sich während des Abgleichs drehen; davor ein grüner Haken, solange
 * der letzte Abgleich geklappt hat, oder ein rotes Dreieck nach einem Fehler (Antippen zeigt den Grund).
 */
@Composable
fun SyncAction(snackbar: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val running by SyncManager.running.collectAsStateWithLifecycle()
    val ok = lastSyncOk()
    fun syncNow() = scope.launch {
        val r = SyncManager.sync(ctx)
        if (!r.ok && snackbar.showSnackbar(r.message, str(R.string.sync_retry)) == SnackbarResult.ActionPerformed) SyncManager.sync(ctx)
    }
    IconButton(
        onClick = {
            val error = Prefs(ctx).lastSyncError
            if (ok == false && error.isNotEmpty()) scope.launch {
                if (snackbar.showSnackbar(error, str(R.string.sync_retry)) == SnackbarResult.ActionPerformed) syncNow()
            } else syncNow()
        },
        enabled = !running,
    ) {
        Box {
            Icon(
                Icons.Default.Sync, contentDescription = str(R.string.sync_now),
                modifier = (if (running) Modifier.spinning() else Modifier).alpha(if (ok == false && !running) 0.45f else 1f),
            )
            val badge = when {
                running -> null
                ok == true -> Icons.Default.CheckCircle to SyncOk
                ok == false -> Icons.Default.Warning to MaterialTheme.colorScheme.error
                else -> null
            }
            badge?.let { (icon, tint) ->
                Icon(
                    icon, contentDescription = str(if (ok == true) R.string.sync_state_ok else R.string.sync_state_failed), tint = tint,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(start = 12.dp, top = 12.dp).size(13.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
        }
    }
}

/** Dreht sich, solange es angezeigt wird – nur dann läuft die Animation (sonst zeichnete die App pausenlos neu). */
@Composable
private fun Modifier.spinning(): Modifier {
    val angle = rememberInfiniteTransition(label = "sync").animateFloat(
        0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    )
    return graphicsLayer { rotationZ = -angle.value }
}

/**
 * Schmale Zeile unter der Titelleiste: was der Abgleich gerade tut, danach kurz das Ergebnis (5 Sekunden).
 * Antippen einer Fehlermeldung blendet sie aus; der Grund bleibt über das rote Dreieck erreichbar.
 */
@Composable
fun SyncStatusLine() {
    val phase by SyncManager.phase.collectAsStateWithLifecycle()
    val last by SyncManager.last.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf<SyncResult?>(null) }
    LaunchedEffect(last) { last?.let { shown = it; delay(5000); shown = null } }
    val result = shown
    val (text, bg, fg) = when {
        phase.isNotEmpty() -> Triple(str(R.string.sync_phase, phase), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        result?.ok == true -> Triple(str(R.string.sync_done_at, now().time()), SyncOk.copy(alpha = 0.15f), SyncOk)
        result != null -> Triple(str(R.string.sync_failed_line, result.message), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        else -> Triple("", Color.Transparent, Color.Transparent)
    }
    AnimatedVisibility(text.isNotEmpty()) {
        Text(
            text, color = fg, style = MaterialTheme.typography.bodySmall, maxLines = 2,
            modifier = Modifier.fillMaxWidth().background(bg).clickable { shown = null }.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}
