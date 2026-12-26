package de.spritbuch.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlin.properties.PropertyDelegateProvider
import kotlin.properties.ReadOnlyProperty
import kotlinx.coroutines.launch

/**
 * Eingaben eines Formulars, Zahlen so, wie sie im Feld stehen. Mit [saved] angelegte Felder überstehen das Neuerstellen der
 * Activity (z. B. während Kamera oder Dateiauswahl); siehe [rememberForm].
 */
@Stable
abstract class SavedForm(private val restored: Map<String, Any?>) {
    private val fields = LinkedHashMap<String, () -> Any?>()

    /** Vorbelegt oder aus der Datenbank gefüllt – danach gehören die Felder dem Benutzer. */
    var loaded by saved(false)
        protected set

    /** Feld, das unter seinem Namen gesichert wird. */
    protected fun <T> saved(initial: T) = PropertyDelegateProvider<SavedForm, MutableState<T>> { _, p ->
        @Suppress("UNCHECKED_CAST")
        mutableStateOf(if (p.name in restored) restored[p.name] as T else initial).also { state -> fields[p.name] = { state.value } }
    }

    /** Wie [saved], für beliebig viele Texte unter eigenen Schlüsseln. */
    protected fun savedMap() = PropertyDelegateProvider<SavedForm, ReadOnlyProperty<SavedForm, SnapshotStateMap<String, String>>> { _, p ->
        @Suppress("UNCHECKED_CAST")
        val map = mutableStateMapOf<String, String>().apply { putAll(restored[p.name] as Map<String, String>? ?: emptyMap()) }
        fields[p.name] = { HashMap(map) }
        ReadOnlyProperty { _, _ -> map }
    }

    fun snapshot(): HashMap<String, Any?> = fields.mapValuesTo(HashMap<String, Any?>()) { it.value() }
}

fun <F : SavedForm> formSaver(create: (Map<String, Any?>) -> F) = Saver<F, HashMap<String, Any?>>(save = { it.snapshot() }, restore = { create(it) })

/** Formular, das das Neuerstellen der Activity übersteht. */
@Composable
fun <F : SavedForm> rememberForm(create: (Map<String, Any?>) -> F): F = rememberSaveable(saver = formSaver(create)) { create(emptyMap()) }

/** Rückfrage vor dem Löschen; [run] löscht und verlässt den Bildschirm. */
class Deletion(@param:StringRes val question: Int, @param:StringRes val info: Int? = null, val run: suspend () -> Unit)

/** Bearbeiten-Bildschirm: oben Zurück, Löschen und Speichern, darunter das blätterbare Formular, sobald [data] geladen ist. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T : Any> EditScaffold(nav: NavController, title: String, data: T?, deletion: Deletion? = null, onSave: (T) -> Unit, content: @Composable ColumnScope.(T) -> Unit) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (deletion != null) IconButton(onClick = { confirm = true }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
                    IconButton(onClick = { data?.let(onSave) }) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        if (data != null) Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content(data) }
    }
    if (confirm && deletion != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(str(deletion.question)) },
        text = deletion.info?.let { { Text(str(it)) } },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                scope.launch { deletion.run() }
            }) { Text(str(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(str(R.string.cancel)) } },
    )
}

/** Knopf mit einem Datum, der den Kalender öffnet. Gewählt wird nur der Tag; die Uhrzeit bleibt die von [time]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateButton(text: String, date: Long?, time: Long = date ?: now(), icon: Boolean = true, onPick: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        if (icon) {
            Icon(Icons.Default.CalendarToday, contentDescription = null)
            Spacer(Modifier.width(8.dp))
        }
        Text(text)
    }
    if (!open) return
    val state = rememberDatePickerState(initialSelectedDateMillis = date?.let(::toUtcDate))
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(combineDate(it, time)) }
                open = false
            }) { Text(str(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(str(R.string.cancel)) } },
    ) { DatePicker(state = state) }
}
