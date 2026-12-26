package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Anzeigename eines Dokuments (übersetzter Typ, ggf. mit Titel). */
fun VehicleDoc.label(): String = when (type) {
    VehicleDoc.TYPE_OTHER -> title.ifBlank { lbl(type) }
    else -> lbl(type) + if (title.isNotBlank()) " – $title" else ""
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
    VehicleDoc.TYPE_INSPECTION -> Icons.AutoMirrored.Filled.FactCheck
    else -> Icons.Default.Description
}

/** Dokumente in der Fahrzeugübersicht; der aktuelle TÜV-Bericht kommt aus dem neuesten HU/TÜV-Service-Eintrag. */
fun Rows.documentItems(nav: NavController, v: Vehicle, services: List<ServiceEntry>) {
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

/** Eingaben zu einem Dokument; [date] 0 = ohne Datum. */
@Stable
class DocForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var type by saved(VehicleDoc.TYPE_REGISTRATION)
    var title by saved("")
    var date by saved(0L)
    var files by saved(listOf<String>())

    fun fill(d: VehicleDoc) {
        loaded = true
        type = d.type
        title = d.title
        date = d.date ?: 0L
        files = d.files
    }

    fun toDoc(base: VehicleDoc) = base.copy(type = type, title = title.trim(), date = date.takeIf { it > 0 }, files = files)
}

/** Dokument anlegen/bearbeiten: Art, Bezeichnung, Datum und beliebig viele Seiten. */
@Composable
fun DocEditScreen(nav: NavController, vehicleId: String, docId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val isNew = docId == "new"
    val form = rememberForm(::DocForm)
    var base by remember { mutableStateOf<VehicleDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(docId) {
        val d = if (isNew) VehicleDoc() else repo.getVehicle(vehicleId)?.documentList()?.firstOrNull { it.id == docId } ?: return@LaunchedEffect
        base = d
        if (!form.loaded) form.fill(d)
    }

    fun save(b: VehicleDoc) {
        if (form.files.isEmpty()) { error = str(R.string.document_need_page); return }
        scope.launch { repo.saveDocument(vehicleId, form.toDoc(b)); nav.popBackStack() }
    }

    EditScaffold(
        nav, str(if (isNew) R.string.document_new else R.string.document), base,
        if (isNew) null else Deletion(R.string.document_delete_q) { repo.deleteDocument(vehicleId, docId); nav.popBackStack() }, ::save,
    ) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        SingleChips((VehicleDoc.selectable + form.type).distinct().map { lbl(it) }, lbl(form.type)) { s ->
            VehicleDoc.types.firstOrNull { lbl(it) == s }?.let { form.type = it }
        }
        OutlinedTextField(
            form.title, { form.title = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(str(if (form.type == VehicleDoc.TYPE_OTHER) R.string.document_title else R.string.document_title_optional)) },
        )
        val chosen = form.date.takeIf { it > 0 }
        DateButton(chosen?.date() ?: str(R.string.document_date), chosen ?: now()) { form.date = it }
        Text(str(R.string.document_pages_info), style = MaterialTheme.typography.bodySmall)
        AttachmentSection(form.files, str(R.string.pages)) { form.files = it; error = null }
    }
}
