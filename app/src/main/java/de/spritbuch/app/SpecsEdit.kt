package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/**
 * Steckbrief bearbeiten: vordefinierte Felder der Fahrzeugart plus beliebig viele eigene, auf Wunsch in Bündeln.
 * Oben lassen sich die ausgefüllten Einträge per Ziehen am Griff frei anordnen.
 */
@Composable
fun SpecsEditScreen(nav: NavController, vehicleId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val form = rememberForm(::SpecsForm)
    var vehicle by remember { mutableStateOf<Vehicle?>(null) }
    LaunchedEffect(vehicleId) {
        val v = repo.getVehicle(vehicleId) ?: return@LaunchedEffect
        vehicle = v
        if (!form.loaded) form.fill(v)
    }

    fun save(v: Vehicle) {
        val specs = Specs.encode(form.toSpecs())
        scope.launch {
            // aktuellen Stand holen, damit parallel synchronisierte Änderungen am Fahrzeug erhalten bleiben
            repo.saveVehicle((repo.getVehicle(vehicleId) ?: v).copy(specs = specs, specsUpdatedAt = now()))
            nav.popBackStack()
        }
    }

    EditScaffold(nav, str(R.string.specs), vehicle, onSave = ::save) { v ->
        Text(str(R.string.specs_info), style = MaterialTheme.typography.bodySmall)
        OrderSection(form)
        HorizontalDivider()
        val bundles = form.bundles
        if (bundles.isNotEmpty()) {
            SectionTitle(str(R.string.specs_bundles))
            bundles.forEach { key(it) { BundleCard(form, it) } }
            HorizontalDivider()
        }
        val bundled = bundles.flatMap(form::members).toSet()
        PredefinedFields(form, v, bundled)
        OwnFields(form, bundled)
    }
}

/** Reihenfolge in der Übersicht, dazu neue Bündel und Linien. */
@Composable
private fun OrderSection(form: SpecsForm) {
    var editing by remember { mutableStateOf<String?>(null) }
    SectionTitle(str(R.string.specs_order))
    Text(str(R.string.specs_order_info), style = MaterialTheme.typography.bodySmall)
    if (form.filled.isNotEmpty()) ReorderList(form) { editing = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = form::addBundle) { Text(str(R.string.specs_add_bundle)) }
        OutlinedButton(onClick = form::addLine) { Text(str(R.string.specs_add_line)) }
    }
    editing?.let { id -> SectionDialog(form, id) { editing = null } }
}

/** Abschnitt umbenennen, zur Linie machen (Überschrift leeren) oder löschen. */
@Composable
private fun SectionDialog(form: SpecsForm, id: String, onClose: () -> Unit) {
    var title by remember(id) { mutableStateOf(form.title(id)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(str(R.string.specs_section)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, singleLine = true, label = { Text(str(R.string.specs_section_title)) }, modifier = Modifier.fillMaxWidth())
                Text(str(R.string.specs_section_info), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { form.setHeading(id, title.trim()); onClose() }) { Text(str(R.string.ok)) } },
        dismissButton = {
            TextButton(onClick = { form.remove(id); onClose() }) { Text(str(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
    )
}

/** Vordefinierte Felder außerhalb der Bündel; Werte der anderen Fahrzeugart (z. B. nach Umstellung) bleiben sichtbar. */
@Composable
private fun PredefinedFields(form: SpecsForm, v: Vehicle, bundled: Set<String>) {
    val keys = Specs.keys(v.vehicleType)
    (keys + form.values.keys.filter { it !in keys }.sorted()).filter { it !in bundled }.forEach { k ->
        val hint = Specs.hint(k)
        OutlinedTextField(
            form.value(k), { form.setValue(k, it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(Specs.name(k)) },
            placeholder = if (hint != null) { { Text(hint) } } else null,
        )
    }
}

/** Eigene Felder außerhalb der Bündel. */
@Composable
private fun OwnFields(form: SpecsForm, bundled: Set<String>) {
    SectionTitle(str(R.string.specs_custom))
    form.own.filter { it.id !in bundled }.forEach { e ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    e.title, { form.setTitle(e.id, it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(str(R.string.specs_custom_label)) },
                )
                OutlinedTextField(
                    e.value, { form.setValue(e.id, it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(str(R.string.specs_value)) },
                )
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { form.remove(e.id) }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
        }
    }
    TextButton(onClick = form::addOwn) { Text(str(R.string.specs_custom_add)) }
}

/** Ein Bündel bearbeiten: Name, Felder mit eigenem Namen und Wert, Unterbündel und Vorschläge für häufige Feldnamen. */
@Composable
private fun BundleCard(form: SpecsForm, bundle: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BundleTitle(form, bundle, R.string.specs_bundle_name, R.string.specs_bundle_example)
            form.direct(bundle).forEach { FieldRow(form, it) }
            form.members(bundle).filter(form::isSub).forEach { key(it) { SubBundle(form, it) } }
            Row {
                TextButton(onClick = { form.addField(bundle, "") }) { Text(str(R.string.specs_field_add)) }
                TextButton(onClick = { form.addSub(bundle) }) { Text(str(R.string.specs_sub_add)) }
            }
            // Vorschläge: legen ein Feld mit diesem Namen an; jeder andere Name geht genauso
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    R.string.spec_sug_designation, R.string.spec_sug_part, R.string.spec_sug_qty, R.string.spec_sug_spec, R.string.spec_sug_maker,
                ).map { str(it) }.forEach { SuggestionChip(onClick = { form.addField(bundle, it) }, label = { Text(it) }) }
            }
        }
    }
}

/** Unterbündel: eingerückt mit Akzentstrich, eigener Name und eigene Felder. */
@Composable
private fun SubBundle(form: SpecsForm, sub: String) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)))
        Column(Modifier.padding(start = 10.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BundleTitle(form, sub, R.string.specs_sub_name, R.string.specs_sub_example)
            form.direct(sub).forEach { FieldRow(form, it) }
            TextButton(onClick = { form.addField(sub, "") }) { Text(str(R.string.specs_field_add)) }
        }
    }
}

/** Name eines Bündels oder Unterbündels mit Knopf zum Löschen. */
@Composable
private fun BundleTitle(form: SpecsForm, id: String, label: Int, example: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            form.title(id), { form.setTitle(id, it) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(str(label)) }, placeholder = { Text(str(example)) },
        )
        IconButton(onClick = { form.removeBundle(id) }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
    }
}

/** Feld in einem Bündel: eigenes mit freiem Namen oder vordefiniertes, bei dem nur der Wert zählt. */
@Composable
private fun FieldRow(form: SpecsForm, id: String) = key(id) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (form.isOwn(id)) {
            // etwas kleinere Schrift, damit „Teilenummer“ und lange Nummern nebeneinander passen
            val style = MaterialTheme.typography.bodyMedium
            OutlinedTextField(form.title(id), { form.setTitle(id, it) }, singleLine = true, modifier = Modifier.weight(1f), textStyle = style, label = { Text(str(R.string.specs_field)) })
            OutlinedTextField(form.value(id), { form.setValue(id, it) }, singleLine = true, modifier = Modifier.weight(1.15f), textStyle = style, label = { Text(str(R.string.specs_value)) })
        } else OutlinedTextField(form.value(id), { form.setValue(id, it) }, singleLine = true, modifier = Modifier.weight(2.3f), label = { Text(Specs.name(id)) })
        IconButton(onClick = { form.remove(id) }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Close, contentDescription = str(R.string.delete), modifier = Modifier.size(18.dp))
        }
    }
}
