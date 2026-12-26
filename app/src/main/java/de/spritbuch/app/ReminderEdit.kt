package de.spritbuch.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Eingaben einer Erinnerung: nach Kilometern und Monaten oder zu einem festen Ablaufdatum ([expiry]). */
@Stable
class ReminderForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var title by saved("")
    var expiry by saved(false)
    var expiresAt by saved(0L)
    var interval by saved("")
    var lastKm by saved("")
    var warn by saved("")
    var months by saved("")
    var lastDate by saved(0L)

    fun fill(r: Reminder) {
        loaded = true
        title = r.title
        expiry = r.byExpiry
        expiresAt = r.expiresAt
        interval = if (r.intervalKm > 0) r.intervalKm.toString() else ""
        lastKm = r.lastDoneKm.toString()
        warn = r.warnBeforeKm.toString()
        months = if (r.intervalMonths > 0) r.intervalMonths.toString() else ""
        lastDate = if (r.lastDoneDate > 0) r.lastDoneDate else now()
    }

    /** Vorlage HU/TÜV: alle 24 Monate, nur nach Datum. */
    fun useInspection() {
        title = str(R.string.hu_title)
        interval = ""
        warn = ""
        months = "24"
    }

    /** Was zum Speichern noch fehlt, oder null. */
    @get:StringRes
    val missing: Int?
        get() = when {
            title.isBlank() -> R.string.err_enter_title
            expiry -> if (expiresAt <= 0) R.string.err_enter_expiry else null
            else -> toReminder(Reminder()).let { if (it.intervalKm <= 0 && it.intervalMonths <= 0) R.string.err_enter_interval else null }
        }

    fun toReminder(base: Reminder): Reminder {
        // Ablaufdatum: kein Intervall; „zuletzt“ = heute, damit der Fortschrittsbalken passt
        if (expiry) return base.copy(title = title.trim(), intervalKm = 0, intervalMonths = 0, expiresAt = expiresAt, lastDoneDate = now(), warnBeforeKm = 0)
        val m = months.toIntKm() ?: 0
        return base.copy(
            title = title.trim(), intervalKm = interval.toIntKm() ?: 0, lastDoneKm = lastKm.toIntKm() ?: 0, warnBeforeKm = warn.toIntKm() ?: 0,
            intervalMonths = m, lastDoneDate = if (m > 0) lastDate else base.lastDoneDate, expiresAt = 0,
        )
    }
}

/** Erinnerung anlegen und bearbeiten. */
@Composable
fun ReminderEditScreen(nav: NavController, vehicleId: String, reminderId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val isNew = reminderId == "new"
    val form = rememberForm(::ReminderForm)
    var base by remember { mutableStateOf<Reminder?>(null) }
    var du by remember { mutableStateOf("km") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reminderId) {
        du = Units.dist(repo.getVehicle(vehicleId))
        val r = if (isNew) Reminder(vehicleId = vehicleId, lastDoneKm = repo.currentOdometer(vehicleId), lastDoneDate = now())
        else repo.getReminder(reminderId) ?: return@LaunchedEffect
        base = r
        if (!form.loaded) form.fill(r)
    }

    fun save(r: Reminder) {
        form.missing?.let { error = str(it); return }
        scope.launch { repo.saveReminder(form.toReminder(r)); nav.popBackStack() }
    }

    EditScaffold(
        nav, str(if (isNew) R.string.reminder_new else R.string.reminder), base,
        if (isNew) null else Deletion(R.string.reminder_delete_q) { repo.deleteReminder(reminderId); nav.popBackStack() }, ::save,
    ) {
        val byExpiry = str(R.string.rem_kind_expiry)
        val byInterval = str(R.string.rem_kind_interval)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        SegmentedChoice(listOf(byInterval, byExpiry), if (form.expiry) byExpiry else byInterval) { if (it.isNotEmpty()) form.expiry = it == byExpiry }
        if (form.expiry) ExpiryFields(form, isNew) else IntervalFields(form, isNew, du)
    }
}

/** Festes Ablaufdatum, z. B. Verbandskasten oder Versicherung. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpiryFields(form: ReminderForm, isNew: Boolean) {
    SuggestField(str(R.string.title), form.title, Options.expirySuggestions) { form.title = it }
    if (isNew) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Options.expirySuggestions.forEach { s -> SuggestionChip(onClick = { form.title = s }, label = { Text(s) }) }
    }
    val chosen = form.expiresAt.takeIf { it > 0 }
    DateButton(chosen?.let { str(R.string.expires_on, it.date()) } ?: str(R.string.expires_pick), chosen ?: now()) { form.expiresAt = it }
    Text(str(R.string.expiry_info), style = MaterialTheme.typography.bodySmall)
}

/** Intervall nach Kilometern und Monaten mit der nächsten Fälligkeit; es gilt, was zuerst eintritt. */
@Composable
private fun IntervalFields(form: ReminderForm, isNew: Boolean, du: String) {
    SuggestField(str(R.string.title), form.title, Options.reminderSuggestions) { form.title = it }
    if (isNew) TextButton(onClick = form::useInspection) { Text(str(R.string.hu_preset)) }
    Text(str(R.string.reminder_either_info), style = MaterialTheme.typography.bodySmall)
    SectionTitle(str(R.string.by_distance))
    NumberField(str(R.string.interval), form.interval, { form.interval = it }, suffix = du, decimal = false)
    NumberField(str(R.string.last_done_at), form.lastKm, { form.lastKm = it }, suffix = du, decimal = false)
    NumberField(str(R.string.warn_before), form.warn, { form.warn = it }, suffix = str(R.string.unit_before, du), decimal = false)
    SectionTitle(str(R.string.by_time))
    NumberField(str(R.string.interval), form.months, { form.months = it }, suffix = str(R.string.months), decimal = false)
    DateButton(str(R.string.last_done_on, form.lastDate.date()), form.lastDate) { form.lastDate = it }
    val r = form.toReminder(Reminder(lastDoneDate = form.lastDate))
    val due = listOfNotNull(if (r.byKm) r.dueKm.dist(du) else null, r.dueDate?.date())
    if (due.isNotEmpty()) Text(str(R.string.next_due, due.joinToString(str(R.string.or_sep))), style = MaterialTheme.typography.bodyMedium)
}
