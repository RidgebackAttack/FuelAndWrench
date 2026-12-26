package de.spritbuch.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// CSV-Import auf der Fahrzeugseite. Jede Funktion liefert den Start: Datei wählen, Ergebnis zeigen, nach Bestätigung übernehmen.

/** CSV-Datei auswählen und einlesen; [onResult] bekommt das Ergebnis. */
@Composable
private fun <T> rememberCsvPicker(
    vehicle: Vehicle?, snackbar: SnackbarHostState, parse: (String, Vehicle) -> T, onResult: (T) -> Unit,
): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || vehicle == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    parse(CsvImport.decode(bytes), vehicle)
                }
            }.onSuccess(onResult).onFailure { snackbar.showSnackbar(str(R.string.import_failed, it.message ?: "")) }
        }
    }
    return { launcher.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }
}

/** Betankungen, z. B. aus Spritmonitor; Codes, Währungen und Verbraucher werden vorher abgefragt. */
@Composable
fun rememberRefuelImporter(vehicle: Vehicle?, snackbar: SnackbarHostState): () -> Unit {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<ImportResult?>(null) }
    pending?.let { imp ->
        if (vehicle != null) RefuelImportDialog(vehicle, imp, onClose = { pending = null }) { refuels ->
            scope.launch {
                val (added, dups) = repo.importRefuels(vehicle.id, refuels)
                val skipped = if (dups > 0) str(R.string.dups_skipped, plural(R.plurals.pl_duplicates, dups)) else ""
                snackbar.showSnackbar(str(R.string.imported_n, added) + skipped)
            }
        }
    }
    return rememberCsvPicker(vehicle, snackbar, { text, v -> CsvImport.parse(text, v, ImportText) }) { pending = it }
}

/** Service-Einträge. */
@Composable
fun rememberServiceImporter(vehicle: Vehicle?, snackbar: SnackbarHostState): () -> Unit {
    val repo = LocalContext.current.repo
    return rememberEntryImporter(
        vehicle, snackbar, R.string.service_import, { text, v -> ServiceImport.parse(text, v, ImportText) },
        summary = { imp, v ->
            imp.error ?: (
                str(R.string.svc_import_found, plural(R.plurals.pl_entries, imp.entries.size)) + skippedRows(imp.skipped) +
                    " (${imp.entries.sumOf { it.cost }.fmt()} ${v.currency}).\n\n" + str(R.string.svc_import_info)
                )
        },
        isEmpty = { it.entries.isEmpty() },
    ) { imp, v -> repo.importServices(v.id, imp.entries) }
}

/** Kosten, z. B. aus Spritmonitor; Wartung und Reparatur landen dabei im Service. */
@Composable
fun rememberCostImporter(vehicle: Vehicle?, snackbar: SnackbarHostState): () -> Unit {
    val repo = LocalContext.current.repo
    return rememberEntryImporter(
        vehicle, snackbar, R.string.cost_import, { text, v -> CostImport.parse(text, v, ImportText) },
        summary = { imp, v ->
            val found = str(R.string.cost_import_found, plural(R.plurals.pl_costs, imp.expenses.size), plural(R.plurals.pl_service_entries, imp.services.size))
            imp.error ?: (found + skippedRows(imp.skipped) + " (${imp.total.fmt()} ${v.currency}).\n\n" + str(R.string.cost_import_info))
        },
        isEmpty = { it.expenses.isEmpty() && it.services.isEmpty() },
    ) { imp, v ->
        val (costs, costDups) = repo.importExpenses(v.id, imp.expenses)
        val (services, serviceDups) = repo.importServices(v.id, imp.services)
        costs + services to costDups + serviceDups
    }
}

private fun skippedRows(n: Int) = if (n > 0) str(R.string.svc_import_skipped, plural(R.plurals.pl_rows, n)) else ""

/** Import, der nur eine Bestätigung braucht; [save] liefert die Zahl der neuen und der schon vorhandenen Einträge. */
@Composable
private fun <T : Any> rememberEntryImporter(
    vehicle: Vehicle?, snackbar: SnackbarHostState, @StringRes title: Int, parse: (String, Vehicle) -> T,
    summary: (T, Vehicle) -> String, isEmpty: (T) -> Boolean, save: suspend (T, Vehicle) -> Pair<Int, Int>,
): () -> Unit {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<T?>(null) }
    val imp = pending
    if (imp != null && vehicle != null) AlertDialog(
        onDismissRequest = { pending = null },
        title = { Text(str(title)) },
        text = { Text(summary(imp, vehicle)) },
        confirmButton = {
            if (!isEmpty(imp)) TextButton(onClick = {
                pending = null
                scope.launch {
                    val (added, dups) = save(imp, vehicle)
                    snackbar.showSnackbar(str(R.string.imported_n, added) + if (dups > 0) str(R.string.already_present, dups) else "")
                }
            }) { Text(str(R.string.do_import)) }
        },
        dismissButton = { TextButton(onClick = { pending = null }) { Text(str(R.string.cancel)) } },
    )
    return rememberCsvPicker(vehicle, snackbar, parse) { pending = it }
}

// ---- Betankungen ----
/** Antworten zum Import der Betankungen: Bedeutung der Codes, Wechselkurse und Verbraucher für alle Einträge. */
@Stable
internal class RefuelImportAnswers(private val v: Vehicle, private val imp: ImportResult) {
    private val codes = mutableStateMapOf<String, String>().apply {
        imp.codes.forEach { (f, list) -> list.forEach { put(key(f, it), it.suggestion) } }
    }
    val rates = mutableStateMapOf<String, String>().apply {
        imp.foreignCurrencies.keys.forEach { put(it, CsvImport.suggestedRate(v.currency, it)) }
    }
    var extras by mutableStateOf(setOf<String>())

    private fun key(field: CodeField, code: CodeInfo) = "${field.name}:${code.raw}"
    fun meaning(field: CodeField, code: CodeInfo) = codes[key(field, code)].orEmpty()
    fun setMeaning(field: CodeField, code: CodeInfo, value: String) { codes[key(field, code)] = value }

    fun refuels(): List<Refuel> {
        val meanings = CodeField.entries.associateWith { f -> imp.codes[f].orEmpty().associate { it.raw to meaning(f, it) } }
        return imp.finalize(meanings, rates.mapValues { (_, text) -> text.toDoubleDe() }, extras, ImportText)
    }
}

@Composable
private fun RefuelImportDialog(v: Vehicle, imp: ImportResult, onClose: () -> Unit, onImport: (List<Refuel>) -> Unit) {
    val answers = remember(imp) { RefuelImportAnswers(v, imp) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(str(R.string.import_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ImportSummary(v, imp)
                if (imp.refuels.isNotEmpty()) ImportQuestions(v, imp, answers)
            }
        },
        confirmButton = {
            if (imp.refuels.isNotEmpty()) TextButton(onClick = { onClose(); onImport(answers.refuels()) }) { Text(str(R.string.do_import)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(str(R.string.cancel)) } },
    )
}

/** Was in der Datei steckt und was beim Einlesen aufgefallen ist. */
@Composable
private fun ImportSummary(v: Vehicle, imp: ImportResult) {
    if (imp.missingColumns.isNotEmpty()) Text(str(R.string.import_missing_cols, imp.missingColumns.joinToString()))
    else {
        val first = imp.refuels.minOfOrNull { it.timestamp }?.date() ?: "–"
        val last = imp.refuels.maxOfOrNull { it.timestamp }?.date() ?: "–"
        val skipped = if (imp.skipped > 0) str(R.string.import_skipped, plural(R.plurals.pl_rows, imp.skipped)) else ""
        Text(str(R.string.import_found, plural(R.plurals.pl_refuels, imp.refuels.size), first, last) + skipped + ".\n\n" + str(R.string.import_confirm, v.name))
    }
    val hints = buildList {
        if (imp.fileDuplicates > 0) add(plural(R.plurals.pl_import_hint_dups, imp.fileDuplicates))
        if (imp.derivedOdometers > 0) add(str(R.string.import_hint_derived, imp.derivedOdometers))
        if (imp.correctedPrices > 0) add(str(R.string.import_hint_corrected, imp.correctedPrices))
        if (imp.missingPrices > 0) add(str(R.string.import_hint_noprice, plural(R.plurals.pl_refuels, imp.missingPrices)))
    }
    if (hints.isNotEmpty()) Text(hints.joinToString("\n") { "• $it" }, style = MaterialTheme.typography.bodySmall)
}

/** Was die Datei offen lässt; landet in [answers]. */
@Composable
internal fun ImportQuestions(v: Vehicle, imp: ImportResult, answers: RefuelImportAnswers) {
    if (imp.codes.isNotEmpty()) CodeQuestions(imp, answers)
    if (imp.foreignCurrencies.isNotEmpty()) RateQuestions(v, imp, answers)
    SectionTitle(str(R.string.import_extras_all))
    Text(str(R.string.import_extras_info), style = MaterialTheme.typography.bodySmall)
    MultiChips(Options.extras, answers.extras) { answers.extras = it }
}

/** Zahlencodes aus der Datei: was bedeutet z. B. Reifenart „2“? */
@Composable
private fun CodeQuestions(imp: ImportResult, answers: RefuelImportAnswers) {
    val none = str(R.string.not_specified)
    Text(str(R.string.import_codes_info), style = MaterialTheme.typography.bodySmall)
    imp.codes.forEach { (field, codes) ->
        SectionTitle(field.label)
        codes.forEach { c ->
            ChoiceField(
                str(R.string.import_code, c.raw, c.count), answers.meaning(field, c).ifEmpty { none }, field.options.map { it.ifEmpty { none } },
            ) { answers.setMeaning(field, c, if (it == none) "" else it) }
        }
    }
}

@Composable
private fun RateQuestions(v: Vehicle, imp: ImportResult, answers: RefuelImportAnswers) {
    SectionTitle(str(R.string.foreign_currency))
    imp.foreignCurrencies.forEach { (code, n) ->
        NumberField("1 ${v.currency} = … $code ($n×)", answers.rates[code].orEmpty(), { answers.rates[code] = it }, suffix = code)
    }
    Text(str(R.string.foreign_currency_info), style = MaterialTheme.typography.bodySmall)
}
