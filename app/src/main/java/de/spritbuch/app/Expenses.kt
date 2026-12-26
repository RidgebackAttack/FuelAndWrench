package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.LocalCarWash
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Toll
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import java.util.Calendar
import kotlinx.coroutines.launch

fun expenseIcon(category: String): ImageVector = when (category) {
    "Versicherung" -> Icons.Default.Security
    "Steuer" -> Icons.Default.AccountBalance
    "Parken" -> Icons.Default.LocalParking
    "Maut" -> Icons.Default.Toll
    "Wäsche" -> Icons.Default.LocalCarWash
    "Finanzierung" -> Icons.Default.Payments
    "Gebühren" -> Icons.AutoMirrored.Filled.ReceiptLong
    else -> Icons.Default.MoreHoriz
}

private fun yearOf(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)

fun Rows.expenseItems(nav: NavController, v: Vehicle, all: List<Expense>, query: String) {
    if (all.isEmpty()) {
        item {
            EmptyState(
                Icons.Default.Payments, str(R.string.empty_expenses_title), str(R.string.empty_expenses_text),
                action = str(R.string.empty_add_expense) to { nav.navigate("expenseEdit/${v.id}/new") },
            )
        }
        return
    }
    val expenses = all.filter { Search.expense(it, query, v.currency) }
    if (expenses.isEmpty()) {
        item(key = "exp-none") { Text(str(R.string.search_none), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    item {
        Text(
            str(R.string.services_summary, plural(R.plurals.pl_entries, expenses.size), expenses.sumOf { it.amount }.fmt() + " " + v.currency),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    expenses.groupBy { yearOf(it.timestamp) }.forEach { (year, list) ->
        item(key = "ey-$year") {
            Row(Modifier.padding(start = 4.dp, top = 8.dp)) {
                Text(year.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f))
                Text("${list.sumOf { it.amount }.fmt()} ${v.currency}", style = MaterialTheme.typography.titleSmall)
            }
        }
        list.forEach { e ->
            item(key = "e-" + e.id, cell = true) { ExpenseCard(v, e) { nav.navigate("expenseEdit/${v.id}/${e.id}") } }
        }
    }
}

@Composable
fun ExpenseCard(v: Vehicle, e: Expense, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(expenseIcon(e.category), contentDescription = lbl(e.category), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row {
                    Text(e.title.ifBlank { lbl(e.category) }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text("${e.amount.fmt()} ${v.currency}", fontWeight = FontWeight.SemiBold)
                }
                Text(listOf(e.timestamp.date(), lbl(e.category)).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall)
                ReceiptCount(e.attachmentList())
            }
        }
    }
}

/** Eingaben für sonstige Kosten. */
@Stable
class ExpenseForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var timestamp by saved(now())
    var category by saved("Versicherung")
    var title by saved("")
    var amount by saved("")
    var note by saved("")
    var attachments by saved(listOf<String>())

    fun fill(e: Expense) {
        loaded = true
        timestamp = e.timestamp
        category = e.category
        title = e.title
        amount = if (e.amount > 0) e.amount.fmt(2) else ""
        note = e.note
        attachments = e.attachmentList()
    }

    /** null, solange der Betrag fehlt. */
    fun toExpense(base: Expense): Expense? {
        val a = amount.toDoubleDe()?.takeIf { it > 0 } ?: return null
        return base.copy(timestamp = timestamp, category = category, title = title.trim(), amount = a, note = note.trim(), attachments = attachments.joinToString("|"))
    }
}

/** Sonstige Kosten eintragen und bearbeiten. */
@Composable
fun ExpenseEditScreen(nav: NavController, vehicleId: String, expenseId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val isNew = expenseId == "new"
    val form = rememberForm(::ExpenseForm)
    var base by remember { mutableStateOf<Expense?>(null) }
    var vehicle by remember { mutableStateOf<Vehicle?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(expenseId) {
        vehicle = repo.getVehicle(vehicleId)
        val e = if (isNew) Expense(vehicleId = vehicleId, category = "Versicherung") else repo.getExpense(expenseId) ?: return@LaunchedEffect
        base = e
        if (!form.loaded) form.fill(e)
    }

    fun save(b: Expense) {
        val e = form.toExpense(b) ?: run { error = str(R.string.err_enter_amount_money); return }
        scope.launch { repo.saveExpense(e); nav.popBackStack() }
    }

    EditScaffold(
        nav, str(if (isNew) R.string.expense_new else R.string.expense), base,
        if (isNew) null else Deletion(R.string.expense_delete_q) { repo.deleteExpense(expenseId); nav.popBackStack() }, ::save,
    ) {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        DateButton(form.timestamp.date(), form.timestamp) { form.timestamp = it }
        SingleChips(Options.expenseCategories, form.category) { if (it.isNotEmpty()) form.category = it }
        OutlinedTextField(form.title, { form.title = it }, label = { Text(str(R.string.expense_title_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        NumberField(str(R.string.cost), form.amount, { form.amount = it }, suffix = Units.cur(vehicle))
        OutlinedTextField(form.note, { form.note = it }, label = { Text(str(R.string.note)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
        AttachmentSection(form.attachments) { form.attachments = it }
    }
}
