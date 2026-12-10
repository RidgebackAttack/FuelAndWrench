package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Ein Fahrzeugdokument mit einer oder mehreren Seiten (Fotos oder PDF), z. B. Fahrzeugschein in Einzelseiten. */
@Serializable
data class VehicleDoc(
    val id: String = newId(),
    val type: String = TYPE_REGISTRATION,
    val title: String = "",
    /** Datum des Dokuments (bei TÜV-Berichten das Prüfdatum – daraus entsteht die Historie). */
    val date: Long? = null,
    val files: List<String> = emptyList(),
) {
    companion object {
        const val TYPE_REGISTRATION = "Fahrzeugschein"
        /** Zulassungsbescheinigung Teil II – sicher aufbewahren, nicht im Fahrzeug. */
        const val TYPE_TITLE = "Fahrzeugbrief"
        const val TYPE_INSURANCE = "Versicherungskarte"
        const val TYPE_INSPECTION = "TÜV-Bericht"
        const val TYPE_OTHER = "Sonstiges"
        val types = listOf(TYPE_REGISTRATION, TYPE_TITLE, TYPE_INSURANCE, TYPE_INSPECTION, TYPE_OTHER)
        /** Neu anlegbar – TÜV-Berichte gehören seit 1.12 zum Service-Eintrag „HU/TÜV“. */
        val selectable = types - TYPE_INSPECTION

        private val json = Json { ignoreUnknownKeys = true }

        fun parseList(s: String): List<VehicleDoc> =
            if (s.isBlank()) emptyList() else runCatching { json.decodeFromString<List<VehicleDoc>>(s) }.getOrDefault(emptyList())

        fun encodeList(l: List<VehicleDoc>): String = if (l.isEmpty()) "" else json.encodeToString(l)
    }

    fun label(): String = when (type) {
        TYPE_OTHER -> title.ifBlank { lbl(type) }
        else -> lbl(type) + if (title.isNotBlank()) " – $title" else ""
    }
}

/** Dokumente sortiert: feste Dokumente zuerst, TÜV-Berichte als Historie (neueste oben). */
fun Vehicle.documentList(): List<VehicleDoc> =
    VehicleDoc.parseList(documents).sortedWith(compareBy({ VehicleDoc.types.indexOf(it.type) }, { -(it.date ?: 0L) }))

suspend fun Repository.saveDocument(vehicleId: String, doc: VehicleDoc) {
    val v = getVehicle(vehicleId) ?: return
    val list = VehicleDoc.parseList(v.documents).filter { it.id != doc.id } + doc
    saveVehicle(v.copy(documents = VehicleDoc.encodeList(list), docsUpdatedAt = now()))
}

suspend fun Repository.deleteDocument(vehicleId: String, docId: String) {
    val v = getVehicle(vehicleId) ?: return
    saveVehicle(v.copy(documents = VehicleDoc.encodeList(VehicleDoc.parseList(v.documents).filter { it.id != docId }), docsUpdatedAt = now()))
}

private fun docIcon(type: String): ImageVector = when (type) {
    VehicleDoc.TYPE_REGISTRATION, VehicleDoc.TYPE_TITLE -> Icons.Default.Badge
    VehicleDoc.TYPE_INSURANCE -> Icons.Default.Security
    VehicleDoc.TYPE_INSPECTION -> Icons.Default.FactCheck
    else -> Icons.Default.Description
}

/** Dokumente in der Fahrzeugübersicht; der aktuelle TÜV-Bericht kommt aus dem neuesten HU/TÜV-Service-Eintrag. */
fun LazyListScope.documentItems(nav: NavController, v: Vehicle, services: List<ServiceEntry>) {
    val docs = v.documentList()
    val hu = services.filter { it.category == HU_CATEGORY && it.attachments.isNotBlank() }.maxByOrNull { it.timestamp }
    item(key = "docs-head") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(str(R.string.documents)) }
            TextButton(onClick = { nav.navigate("docEdit/${v.id}/new") }) { Text(str(R.string.plus_new)) }
        }
    }
    if (docs.isEmpty() && hu == null) {
        item(key = "docs-empty") { Text(str(R.string.documents_empty), style = MaterialTheme.typography.bodySmall) }
        return
    }
    // Kacheln, zwei nebeneinander: Vorschau (Foto bzw. erste PDF-Seite), darunter Bezeichnung und Datum
    val tiles = buildList {
        hu?.let { add(DocTile("hu", lbl(VehicleDoc.TYPE_INSPECTION), listOf(it.timestamp.date(), plural(R.plurals.pl_files, it.attachmentList().size)).joinToString(" · "), it.attachmentList(), VehicleDoc.TYPE_INSPECTION, "serviceEdit/${v.id}/${it.id}")) }
        docs.forEach { d -> add(DocTile(d.id, d.label(), listOfNotNull(d.date?.date(), plural(R.plurals.pl_pages, d.files.size)).joinToString(" · "), d.files, d.type, "docEdit/${v.id}/${d.id}")) }
    }
    tiles.chunked(2).forEachIndexed { i, row ->
        item(key = "doc-row-$i-" + row.joinToString { it.id }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { t -> DocTileCard(nav, t, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private class DocTile(val id: String, val title: String, val sub: String, val files: List<String>, val type: String, val editRoute: String)

/** Eine Dokument-Kachel: Antippen zeigt das Dokument groß, der Stift öffnet die Bearbeitung. */
@Composable
private fun DocTileCard(nav: NavController, t: DocTile, modifier: Modifier) {
    var viewing by remember { mutableStateOf(false) }
    Card(modifier.clickable { if (t.files.isNotEmpty()) viewing = true else nav.navigate(t.editRoute) }) {
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            val first = t.files.firstOrNull()
            if (first != null) PageThumbnail(first, Modifier.fillMaxSize(), Alignment.TopCenter)
            else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(docIcon(t.type), contentDescription = null)
            }
            if (first != null && first.endsWith(".pdf", ignoreCase = true)) {
                Text(
                    "PDF", style = MaterialTheme.typography.labelSmall, color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFFB3261E)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { nav.navigate(t.editRoute) }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Edit, contentDescription = str(R.string.edit), modifier = Modifier.size(18.dp))
            }
        }
    }
    if (viewing) PageViewer(t.files, 0) { viewing = false }
}

/** Dokument anlegen/bearbeiten: Art, Bezeichnung, Datum und beliebig viele Seiten. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocEditScreen(nav: NavController, vehicleId: String, docId: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val isNew = docId == "new"
    // Eingaben überstehen das Neuerstellen der Activity (z. B. während Kamera/Dateiauswahl)
    var loaded by rememberSaveable { mutableStateOf(false) }
    var base by remember { mutableStateOf<VehicleDoc?>(null) }
    var type by rememberSaveable { mutableStateOf(VehicleDoc.TYPE_REGISTRATION) }
    var title by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableLongStateOf(0L) }
    var files by rememberSaveable { mutableStateOf(listOf<String>()) }
    var showDate by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(docId) {
        val d = if (isNew) VehicleDoc() else repo.getVehicle(vehicleId)?.documentList()?.firstOrNull { it.id == docId } ?: return@LaunchedEffect
        base = d
        if (loaded) return@LaunchedEffect
        loaded = true
        type = d.type
        title = d.title
        date = d.date ?: 0L
        files = d.files
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(if (isNew) R.string.document_new else R.string.document)) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (!isNew) IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = str(R.string.delete))
                    }
                    IconButton(onClick = {
                        val b = base ?: return@IconButton
                        if (files.isEmpty()) { error = str(R.string.document_need_page); return@IconButton }
                        scope.launch {
                            repo.saveDocument(vehicleId, b.copy(type = type, title = title.trim(), date = date.takeIf { it > 0 }, files = files))
                            nav.popBackStack()
                        }
                    }) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        if (base == null) return@Scaffold
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            SingleChips((VehicleDoc.selectable + listOf(type).filter { it !in VehicleDoc.selectable }).map { lbl(it) }, lbl(type)) { s ->
                VehicleDoc.types.firstOrNull { lbl(it) == s }?.let { type = it }
            }
            OutlinedTextField(
                title, { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(str(if (type == VehicleDoc.TYPE_OTHER) R.string.document_title else R.string.document_title_optional)) },
            )
            OutlinedButton(onClick = { showDate = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.CalendarToday, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (date > 0) date.date() else str(R.string.document_date))
            }
            Text(str(R.string.document_pages_info), style = MaterialTheme.typography.bodySmall)
            AttachmentSection(files, str(R.string.pages)) { files = it; error = null }
        }
    }
    if (showDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = toUtcDate(if (date > 0) date else now()))
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { date = combineDate(it, if (date > 0) date else now()) }
                    showDate = false
                }) { Text(str(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text(str(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(str(R.string.document_delete_q)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { repo.deleteDocument(vehicleId, docId); nav.popBackStack() }
                }) { Text(str(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(str(R.string.cancel)) } },
        )
    }
}
