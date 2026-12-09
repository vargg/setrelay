package dev.setrelay.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal val BodyPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = 24.dp)
internal val ItemSpacing = Arrangement.spacedBy(12.dp)
internal val CardPadding = Modifier.fillMaxWidth().padding(16.dp)

@Composable
internal fun PageTitle(@StringRes title: Int, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
        if (subtitle != null) Secondary(subtitle)
    }
}

@Composable
internal fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun PlanScreen(
    snapshot: Snapshot?,
    history: List<SessionRow>,
    busy: Boolean,
    begin: (Workout, LocalDate) -> Unit,
    showLatest: () -> Unit,
) {
    var dateOverride by rememberSaveable { mutableStateOf<String?>(null) }
    val date = dateOverride?.let(LocalDate::parse) ?: LocalDate.now()
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item {
            PageTitle(R.string.training_plan, if (snapshot == null) stringResource(R.string.no_plan) else null)
        }
        if (snapshot != null) {
            item {
                Column {
                    WorkoutDateButton(date, busy) { dateOverride = it.toString() }
                    TextButton(onClick = showLatest) { Text(stringResource(R.string.latest_results)) }
                }
            }
            val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            items(snapshot.workouts, key = { it.id }) { workout ->
                val performed = history.any { it.date == date.toString() && it.workoutId == workout.id }
                val scheduled = workout.weekday == weekday && !performed
                Card(
                    onClick = { begin(workout, date) },
                    enabled = !busy,
                    colors = if (scheduled) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                        else CardDefaults.cardColors(),
                ) {
                    Column(CardPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${workout.id}  ·  ${workout.name}", style = MaterialTheme.typography.titleLarge)
                        val exercises = pluralStringResource(R.plurals.exercise_count, workout.slots.size, workout.slots.size)
                        val target = workout.targetSets(date)
                        val details = if (workout.optional) stringResource(R.string.optional_label)
                            else pluralStringResource(R.plurals.sets_each, target, target)
                        Secondary("$exercises · $details")
                        Secondary(workout.slots.joinToString(" · ") { it.exercise.name })
                    }
                }
            }
        }
    }
}

@Composable
internal fun LatestScreen(snapshot: Snapshot, back: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = snapshot.catalog.filter { it.id in snapshot.latest && it.name.contains(query.trim(), ignoreCase = true) }
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item {
            TextButton(onClick = back) { Text(stringResource(R.string.back)) }
            PageTitle(R.string.latest_results, stringResource(R.string.latest_results_description))
        }
        if (snapshot.latest.isEmpty()) {
            item { Secondary(stringResource(R.string.no_synced_results)) }
        } else {
            item {
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.find_exercise)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            if (results.isEmpty()) item { Secondary(stringResource(R.string.no_results)) }
        }
        items(results, key = { it.id }) { exercise ->
            val result = snapshot.latest.getValue(exercise.id)
            Card {
                Column(CardPadding, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(exercise.name, style = MaterialTheme.typography.titleMedium)
                    Secondary(result.date.toString())
                    SetList(result.sets)
                }
            }
        }
    }
}

@Composable
internal fun ConnectionScreen(
    connection: Connection,
    busy: Boolean,
    syncing: Boolean,
    pendingCount: Int,
    save: (String, String) -> Unit,
    sync: () -> Unit,
    scan: () -> Unit,
    reset: () -> Unit,
) {
    var host by rememberSaveable(connection.host) { mutableStateOf(connection.host) }
    var port by rememberSaveable(connection.port) { mutableStateOf(connection.port.toString()) }
    val addressSaved = host.trim().removeSurrounding("[", "]").equals(connection.host, ignoreCase = true) &&
        port.trim().toIntOrNull() == connection.port
    val pending = if (pendingCount == 0) stringResource(R.string.no_pending_workouts)
        else pluralStringResource(R.plurals.pending_workouts, pendingCount, pendingCount)
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item { PageTitle(R.string.connection, if (!connection.paired) stringResource(R.string.connection_instructions) else null) }
        if (!connection.paired) {
            if (pendingCount > 0) item { Secondary(pending) }
            item {
                Button(onClick = scan, enabled = !busy) { Text(stringResource(R.string.scan_qr)) }
            }
        } else {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val lastSync = connection.lastSyncMillis?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
                    Secondary(if (lastSync == null) stringResource(R.string.never_synced)
                        else stringResource(R.string.last_sync, lastSync))
                    Secondary(pending)
                    if (!addressSaved) Secondary(stringResource(R.string.save_before_sync))
                    Button(onClick = sync, enabled = addressSaved && !busy) {
                        Text(stringResource(if (syncing) R.string.syncing else R.string.sync))
                    }
                }
            }
            item {
                OutlinedTextField(host, { host = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.host)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            }
            item {
                OutlinedTextField(port, { port = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.port)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            item {
                OutlinedButton(onClick = { save(host, port) }, enabled = !addressSaved && !busy) {
                    Text(stringResource(R.string.save_address))
                }
            }
            item {
                TextButton(onClick = scan, enabled = !busy) { Text(stringResource(R.string.scan_qr)) }
            }
        }
        item {
            ConfirmedDeleteButton(R.string.reset_app, R.string.reset_app_details, busy, reset)
        }
    }
}

@Composable
internal fun HistoryScreen(history: List<SessionRow>, busy: Boolean, open: (String) -> Unit) {
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item { PageTitle(R.string.workouts, if (history.isEmpty()) stringResource(R.string.no_workouts) else null) }
        items(history, key = { it.uuid }) { workout ->
            Card(onClick = { open(workout.uuid) }, enabled = !busy) {
                Row(CardPadding, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.workout_id, workout.workoutId), style = MaterialTheme.typography.titleMedium)
                        Secondary(workout.date)
                    }
                    Text(stringResource(statusLabel(workout.state)), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@StringRes
private fun statusLabel(state: String): Int = when (state) {
    CONFLICT -> R.string.conflict
    SYNCED -> R.string.synced
    DRAFT -> R.string.workout_in_progress
    else -> R.string.pending
}

@Composable
internal fun ReviewWorkout(
    record: LoggedWorkout,
    draft: Boolean,
    busy: Boolean,
    back: () -> Unit,
    changeDate: ((LocalDate) -> Unit)? = null,
    delete: (() -> Unit)? = null,
    finish: () -> Unit,
) {
    val recorded = record.exercises.filter { it.sets.isNotEmpty() }
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item {
            TextButton(onClick = back) { Text(stringResource(R.string.back)) }
            PageTitle(if (draft) R.string.review_workout else R.string.workout_summary)
            Secondary("${record.workout.id}  ·  ${record.workout.name}")
            if (changeDate == null) Secondary(record.date.toString())
            else WorkoutDateButton(record.date, busy, changeDate)
            if (!draft) Secondary(stringResource(statusLabel(record.session.state)))
            if (record.session.state == CONFLICT) Text(stringResource(R.string.conflict_details))
            if (record.session.state == FROZEN) Secondary(stringResource(R.string.unconfirmed_upload))
        }
        if (recorded.isEmpty()) item { Secondary(stringResource(R.string.record_first)) }
        items(recorded, key = { it.row.id }) { exercise ->
            Card {
                Column(CardPadding, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(exercise.row.name, style = MaterialTheme.typography.titleMedium)
                    val planned = exercise.row.plannedSlot?.let { record.workout.slots.getOrNull(it)?.exercise?.name }
                    if (planned != null && exercise.row.name != planned) {
                        Secondary(stringResource(R.string.substituted_for, planned))
                    }
                    SetList(exercise.sets.map { it.value() })
                }
            }
        }
        val unrecorded = record.exercises.filter { it.sets.isEmpty() }
        if (unrecorded.isNotEmpty()) item {
            Secondary(stringResource(R.string.not_recorded, unrecorded.joinToString(", ") { it.row.name }))
        }
        if (draft) item {
            Button(onClick = finish, enabled = !busy && recorded.isNotEmpty()) { Text(stringResource(R.string.finish_workout)) }
        }
        if (delete != null) item {
            ConfirmedDeleteButton(R.string.delete_workout, R.string.delete_workout_details, busy, delete)
        }
    }
}

@Composable
private fun ConfirmedDeleteButton(@StringRes label: Int, @StringRes details: Int, busy: Boolean, delete: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    TextButton(onClick = { confirming = true }, enabled = !busy, colors = colors) {
        Text(stringResource(label))
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(label)) },
        text = { Text(stringResource(details)) },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                delete()
            }, enabled = !busy, colors = colors) {
                Text(stringResource(label))
            }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SetList(sets: List<WorkingSet>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        sets.forEachIndexed { index, set ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Secondary(stringResource(R.string.set_number, index + 1))
                Text(setText(set), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
internal fun ResultLine(sets: List<WorkingSet>) {
    Text(sets.map { setText(it) }.joinToString("   ·   "), style = MaterialTheme.typography.bodyLarge)
}

@Composable
internal fun setText(set: WorkingSet): String =
    stringResource(R.string.reps_load, set.reps, loadText(set.loadType, set.kg))

@Composable
internal fun loadText(type: String, kg: String?): String = when {
    type == BODYWEIGHT -> stringResource(R.string.bodyweight)
    kg == null -> stringResource(R.string.no_load)
    type == ASSISTANCE -> stringResource(R.string.assistance_kg, kg)
    else -> stringResource(R.string.resistance_kg, kg)
}
