package dev.setrelay.app

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

@Composable
internal fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ScreenList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = ContentWidth).fillMaxSize(),
            contentPadding = BodyPadding, verticalArrangement = ItemSpacing, content = content,
        )
    }
}

@Composable
private fun Panel(
    container: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = container)) {
        Column(CardPadding, verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun EmptyPanel(
    icon: Int, @StringRes title: Int, @StringRes description: Int, @StringRes action: Int, open: () -> Unit,
) {
    Panel {
        RelayIcon(icon)
        Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
        Secondary(stringResource(description))
        PrimaryAction(stringResource(action), action = open)
    }
}

@Composable
internal fun PlanScreen(
    snapshot: Snapshot?,
    history: List<SessionRow>,
    draft: LoggedWorkout?,
    busy: Boolean,
    paired: Boolean,
    begin: (Workout, LocalDate) -> Unit,
    resume: () -> Unit,
    showLatest: () -> Unit,
    showConnection: () -> Unit,
) {
    var dateOverride by rememberSaveable { mutableStateOf<String?>(null) }
    val date = dateOverride?.let(LocalDate::parse) ?: LocalDate.now()
    ScreenList {
        if (draft != null) item {
            Panel(MaterialTheme.colorScheme.primaryContainer) {
                RelayStatus(DRAFT)
                Text(draft.workout.name, style = MaterialTheme.typography.headlineSmall)
                Secondary(stringResource(R.string.finish_or_discard_draft))
                PrimaryAction(stringResource(R.string.resume_workout), action = resume)
            }
        }
        if (snapshot == null) item {
            EmptyPanel(
                R.drawable.ic_plan,
                if (paired) R.string.plan_not_downloaded else R.string.no_plan_title,
                if (paired) R.string.sync_to_load_plan else R.string.no_plan,
                R.string.open_connection,
                showConnection,
            )
        } else {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f)) { WorkoutDateButton(date, busy) { dateOverride = it.toString() } }
                    TextButton(
                        onClick = showLatest, modifier = Modifier.weight(1f).heightIn(min = ControlHeight),
                    ) { Text(stringResource(R.string.latest_results)) }
                }
            }
            val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            items(snapshot.workouts, key = { it.id }) { workout ->
                val performed = history.any { it.date == date.toString() && it.workoutId == workout.id }
                PlanWorkoutCard(workout, date, workout.weekday == weekday && !performed, !busy && draft == null) {
                    begin(workout, date)
                }
            }
        }
    }
}

@Composable
private fun PlanWorkoutCard(workout: Workout, date: LocalDate, scheduled: Boolean, enabled: Boolean, begin: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val container = if (scheduled) colors.primaryContainer else colors.surfaceContainerLow
    var expanded by rememberSaveable(workout.id, date) { mutableStateOf(false) }
    val disclosureState = stringResource(if (expanded) R.string.expanded else R.string.collapsed)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = container,
            contentColor = colors.onSurface,
        ),
    ) {
        Column(CardPadding, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (scheduled) StatusLabel(R.string.scheduled, colors.surfaceContainerLowest, colors.onSurface)
            Row(
                Modifier.fillMaxWidth().heightIn(min = ControlHeight)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics(mergeDescendants = true) {
                        stateDescription = disclosureState
                    },
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.plan_workout_name, workout.id, workout.name),
                    Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                )
                RelayIcon(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand)
            }
            val exercises = pluralStringResource(R.plurals.exercise_count, workout.slots.size, workout.slots.size)
            val target = workout.targetSets(date)
            val details = if (workout.optional) stringResource(R.string.optional_label)
                else pluralStringResource(R.plurals.sets_each, target, target)
            Secondary(stringResource(R.string.workout_metadata, exercises, details))
            val visibleSlots = workout.slots.take(if (expanded) workout.slots.size else 3)
            Secondary(visibleSlots.joinToString(" · ") { it.exercise.name })
            if (!expanded && workout.slots.size > visibleSlots.size) {
                Secondary(stringResource(R.string.more_exercises, workout.slots.size - visibleSlots.size))
            }
            if (scheduled) {
                PrimaryAction(stringResource(R.string.start_workout), enabled = enabled, action = begin)
            } else {
                OutlinedButton(
                    onClick = begin, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = ControlHeight),
                    shape = MaterialTheme.shapes.medium,
                ) { Text(stringResource(R.string.start_workout)) }
            }
        }
    }
}

@Composable
internal fun LatestScreen(snapshot: Snapshot) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(snapshot, query) {
        snapshot.catalog.filter { it.id in snapshot.latest && it.name.contains(query.trim(), ignoreCase = true) }
    }
    ScreenList {
        item { Secondary(stringResource(R.string.latest_results_description)) }
        if (snapshot.latest.isEmpty()) {
            item { Panel { Secondary(stringResource(R.string.no_synced_results)) } }
        } else {
            item { ExerciseSearch(query, { query = it }) }
            if (results.isEmpty()) item { Panel { Secondary(stringResource(R.string.no_results)) } }
        }
        items(results, key = { it.id }) { exercise ->
            val result = snapshot.latest.getValue(exercise.id)
            Panel {
                Text(exercise.name, style = MaterialTheme.typography.titleLarge)
                Secondary(formatWorkoutDate(result.date))
                SetList(result.sets)
            }
        }
    }
}

@Composable
internal fun ExercisePicker(catalog: List<Exercise>, busy: Boolean, choose: (Exercise) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(catalog, query) { catalog.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(BodyPadding)) {
            ExerciseSearch(query, { query = it }, enabled = !busy)
        }
        ScreenList(Modifier.weight(1f)) {
            if (matches.isEmpty()) item { Panel { Secondary(stringResource(R.string.no_results)) } }
            items(matches, key = { it.id }) { exercise ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .clickable(enabled = !busy, role = Role.Button) { choose(exercise) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(exercise.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        RelayIcon(R.drawable.ic_chevron)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseSearch(query: String, change: (String) -> Unit, enabled: Boolean = true) {
    OutlinedTextField(
        query, change, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.find_exercise)) },
        leadingIcon = { RelayIcon(R.drawable.ic_search) }, singleLine = true, enabled = enabled,
        trailingIcon = if (query.isNotEmpty()) {
            { IconButton(onClick = { change("") }, enabled = enabled) {
                RelayIcon(R.drawable.ic_close, stringResource(R.string.clear_search))
            } }
        } else null,
        shape = MaterialTheme.shapes.medium,
    )
}

@Composable
internal fun ConnectionScreen(
    connection: Connection,
    busy: Boolean,
    syncing: Boolean,
    pendingCount: Int,
    error: ConnectionError?,
    save: (String, String) -> Unit,
    sync: () -> Unit,
    scan: () -> Unit,
    reset: () -> Unit,
    dismissError: () -> Unit,
) {
    var host by rememberSaveable(connection.host) { mutableStateOf(connection.host) }
    var port by rememberSaveable(connection.port) { mutableStateOf(connection.port.toString()) }
    val addressSaved = host.trim().removeSurrounding("[", "]").equals(connection.host, ignoreCase = true) &&
        port.trim().toIntOrNull() == connection.port
    val pending = if (pendingCount == 0) stringResource(R.string.no_pending_workouts)
        else pluralStringResource(R.plurals.pending_workouts, pendingCount, pendingCount)
    ScreenList {
        item {
            Panel {
                val colors = MaterialTheme.colorScheme
                StatusLabel(
                    if (connection.paired) R.string.paired else R.string.unpaired,
                    colors.secondaryContainer, colors.onSecondaryContainer,
                )
                if (connection.paired) {
                    val lastSync = connection.lastSyncMillis?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
                    Secondary(if (lastSync == null) stringResource(R.string.never_synced) else stringResource(R.string.last_sync, lastSync))
                    Secondary(pending)
                    if (!addressSaved) Secondary(stringResource(R.string.save_before_sync))
                    if (error != null && error.action != ConnectionAction.ADDRESS) {
                        ErrorMessage(error.message)
                    }
                    if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    PrimaryAction(
                        stringResource(when {
                            syncing -> R.string.syncing
                            error?.action == ConnectionAction.SYNC -> R.string.retry_sync
                            else -> R.string.sync
                        }),
                        enabled = addressSaved && !busy, action = sync,
                    )
                } else {
                    Secondary(stringResource(R.string.connection_instructions))
                    if (pendingCount > 0) Secondary(pending)
                    if (error != null) ErrorMessage(error.message)
                    if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    PrimaryAction(stringResource(R.string.scan_qr), enabled = !busy, action = scan)
                }
            }
        }
        if (connection.paired) item {
            Panel {
                Text(stringResource(R.string.server_address), style = MaterialTheme.typography.titleLarge)
                if (error?.action == ConnectionAction.ADDRESS) ErrorMessage(error.message)
                OutlinedTextField(
                    host, { host = it; dismissError() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.host)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    port, { port = it; dismissError() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.port)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedButton(
                    onClick = { save(host, port) }, enabled = !addressSaved && !busy,
                    modifier = Modifier.heightIn(min = ControlHeight),
                ) { Text(stringResource(R.string.save_address)) }
                TextButton(onClick = scan, enabled = !busy, modifier = Modifier.heightIn(min = ControlHeight)) {
                    Text(stringResource(R.string.scan_qr))
                }
            }
        }
        item { ConfirmedDeleteButton(R.string.reset_app, R.string.reset_app_details, busy, reset) }
    }
}

@Composable
internal fun HistoryScreen(history: List<SessionRow>, busy: Boolean, open: (String) -> Unit, showPlan: () -> Unit) {
    ScreenList {
        if (history.isEmpty()) item {
            EmptyPanel(R.drawable.ic_history, R.string.no_workouts_title, R.string.no_workouts, R.string.view_plan, showPlan)
        }
        items(history, key = { it.uuid }) { workout ->
            Card(
                onClick = { open(workout.uuid) }, enabled = !busy,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Row(CardPadding, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.workout_id, workout.workoutId), style = MaterialTheme.typography.titleLarge)
                        Secondary(formatWorkoutDate(LocalDate.parse(workout.date)))
                        RelayStatus(workout.state)
                    }
                    RelayIcon(R.drawable.ic_chevron)
                }
            }
        }
    }
}

@Composable
private fun RelayStatus(state: String) {
    val colors = MaterialTheme.colorScheme
    when (state) {
        CONFLICT -> StatusLabel(R.string.conflict, colors.errorContainer, colors.onErrorContainer, R.drawable.ic_warning)
        FROZEN -> StatusLabel(R.string.upload_unconfirmed, colors.tertiaryContainer, colors.onTertiaryContainer, R.drawable.ic_warning)
        SYNCED -> StatusLabel(R.string.synced, colors.primaryContainer, colors.onPrimaryContainer, R.drawable.ic_check)
        DRAFT -> StatusLabel(R.string.workout_in_progress, colors.secondaryContainer, colors.onSecondaryContainer)
        else -> StatusLabel(R.string.pending, colors.secondaryContainer, colors.onSecondaryContainer)
    }
}

@Composable
private fun ErrorMessage(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RelayIcon(R.drawable.ic_warning)
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun StatusLabel(@StringRes label: Int, color: Color, content: Color, icon: Int? = null) {
    Surface(color = color, contentColor = content, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) RelayIcon(icon)
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun ReviewWorkout(
    record: LoggedWorkout,
    draft: Boolean,
    busy: Boolean,
    changeDate: ((LocalDate) -> Unit)? = null,
    delete: (() -> Unit)? = null,
    finish: () -> Unit = {},
) {
    val recorded = record.exercises.filter { it.sets.isNotEmpty() }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenList(Modifier.weight(1f)) {
            item {
                Panel {
                    Text(record.workout.name, style = MaterialTheme.typography.headlineMedium)
                    if (changeDate == null) Secondary(formatWorkoutDate(record.date))
                    else WorkoutDateButton(record.date, busy, changeDate)
                    if (!draft) RelayStatus(record.session.state)
                    if (record.session.state == CONFLICT) Text(stringResource(R.string.conflict_details))
                    if (record.session.state == FROZEN) Secondary(stringResource(R.string.unconfirmed_upload))
                }
            }
            if (recorded.isEmpty()) item { Secondary(stringResource(R.string.record_first)) }
            items(recorded, key = { it.row.id }) { exercise ->
                Panel {
                    Text(exercise.row.name, style = MaterialTheme.typography.titleLarge)
                    val planned = exercise.row.plannedSlot?.let { record.workout.slots.getOrNull(it)?.exercise?.name }
                    if (planned != null && exercise.row.name != planned) {
                        Secondary(stringResource(R.string.substituted_for, planned))
                    }
                    SetList(exercise.sets.map { it.value() })
                }
            }
            val unrecorded = record.exercises.filter { it.sets.isEmpty() }
            if (unrecorded.isNotEmpty()) item {
                Panel { Secondary(stringResource(R.string.not_recorded, unrecorded.joinToString(", ") { it.row.name })) }
            }
            if (delete != null) item {
                ConfirmedDeleteButton(R.string.delete_workout, R.string.delete_workout_details, busy, delete)
            }
        }
        if (draft) Surface(color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                PrimaryAction(stringResource(R.string.finish_workout), !busy && recorded.isNotEmpty(), finish)
            }
        }
    }
}

@Composable
internal fun ConfirmedDeleteButton(@StringRes label: Int, @StringRes details: Int, busy: Boolean, delete: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    TextButton(onClick = { confirming = true }, enabled = !busy, colors = colors, modifier = Modifier.heightIn(min = ControlHeight)) {
        Text(stringResource(label))
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(label)) },
        text = { Text(stringResource(details)) },
        confirmButton = {
            TextButton(onClick = { confirming = false; delete() }, enabled = !busy, colors = colors) {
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
