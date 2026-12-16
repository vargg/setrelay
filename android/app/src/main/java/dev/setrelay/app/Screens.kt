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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Secondary(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun ScreenList(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = ContentWidth).fillMaxSize(),
            contentPadding = BodyPadding, verticalArrangement = ItemSpacing, content = content,
        )
    }
}

@Composable
internal fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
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
    preview: (Workout) -> Unit,
    resume: () -> Unit,
    showSync: () -> Unit,
) {
    val today = LocalDate.now()
    val completed = remember(history, today) {
        history.filter { it.date == today.toString() }.map { it.workoutId }.toSet()
    }
    val repeatedNames = remember(snapshot) {
        snapshot?.workouts.orEmpty().groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    }
    ScreenList {
        if (draft != null) item {
            Panel {
                RelayStatus(DRAFT)
                Text(draft.workout.name, style = MaterialTheme.typography.headlineSmall)
                PrimaryAction(stringResource(R.string.resume_workout), enabled = !busy, action = resume)
            }
        }
        if (snapshot == null) item {
            EmptyPanel(
                R.drawable.ic_plan,
                if (paired) R.string.plan_not_downloaded else R.string.no_plan_title,
                if (paired) R.string.sync_to_load_plan else R.string.no_plan,
                if (paired) R.string.open_sync else R.string.pair_server,
                showSync,
            )
        } else {
            items(snapshot.workouts, key = { it.id }) { workout ->
                val suggested = workout.scheduledDay() == today.dayOfWeek && workout.id !in completed
                ListCard(
                    workout.name, onClick = { preview(workout) }, highlighted = suggested,
                ) {
                    if (workout.name in repeatedNames) {
                        Secondary(stringResource(R.string.suggested_weekday, workout.localizedWeekday()))
                        Secondary(workout.slots.map { it.exercise.name }.distinct().take(3).joinToString(" · "))
                    }
                    if (suggested) Secondary(stringResource(R.string.scheduled))
                }
            }
        }
    }
}

private fun Workout.scheduledDay(): DayOfWeek = DayOfWeek.valueOf(weekday.uppercase(Locale.ROOT))

private fun Workout.localizedWeekday(): String =
    scheduledDay().getDisplayName(TextStyle.FULL, Locale.getDefault())

@Composable
internal fun WorkoutPreview(
    workout: Workout,
    duplicatedName: Boolean,
    hasDraft: Boolean,
    busy: Boolean,
    begin: (LocalDate) -> Unit,
    resume: () -> Unit,
) {
    var dateOverride by rememberSaveable(workout.id) { mutableStateOf<String?>(null) }
    val date = dateOverride?.let(LocalDate::parse) ?: LocalDate.now()
    val weekday = workout.localizedWeekday()
    val showWeekday = !workout.name.equals(weekday, ignoreCase = true)
    val showMetadata = showWeekday || duplicatedName || workout.optional || !hasDraft ||
        workout.warmup.isNotEmpty() || workout.notes != null
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenList(Modifier.weight(1f)) {
            if (showMetadata) item {
                Panel {
                    if (showWeekday) Secondary(stringResource(R.string.suggested_weekday, weekday))
                    if (duplicatedName) Secondary(stringResource(R.string.workout_id_label, workout.id))
                    if (workout.optional) Secondary(stringResource(R.string.optional_label))
                    if (!hasDraft) {
                        Text(stringResource(R.string.workout_date_label, formatWorkoutDate(date)))
                        WorkoutDateButton(date, busy, chooseAnotherDate = true) { dateOverride = it.toString() }
                    }
                    WorkoutInstructions(workout)
                }
            }
            items(workout.slots) { slot ->
                Panel {
                    Text(slot.exercise.name, style = MaterialTheme.typography.titleLarge)
                    PlannedSetDetails(slot, workout.targetSets(date))
                }
            }
        }
        ScreenAction(
            stringResource(if (hasDraft) R.string.resume_workout else R.string.start_workout),
            enabled = !busy,
        ) {
            if (hasDraft) resume() else begin(dateOverride?.let(LocalDate::parse) ?: LocalDate.now())
        }
    }
}

@Composable
internal fun ScreenAction(label: String, enabled: Boolean, action: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            PrimaryAction(label, enabled, action)
        }
    }
}

@Composable
internal fun ListCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onClick, modifier = modifier, enabled = enabled,
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) colors.primaryContainer else colors.surfaceContainerLow,
        ),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                content()
            }
            RelayIcon(R.drawable.ic_chevron)
        }
    }
}

@Composable
internal fun PreviousSetsScreen(snapshot: Snapshot?, showSync: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(snapshot, query) {
        if (snapshot == null) emptyList() else snapshot.catalog.filter {
            it.id in snapshot.latest && it.name.contains(query.trim(), ignoreCase = true)
        }
    }
    ScreenList {
        when {
            snapshot == null -> item {
                Panel {
                    Secondary(stringResource(R.string.no_downloaded_results))
                    PrimaryAction(stringResource(R.string.open_sync), action = showSync)
                }
            }
            snapshot.latest.isEmpty() -> item { Panel { Secondary(stringResource(R.string.empty_previous_sets)) } }
            else -> {
                item { Secondary(stringResource(R.string.previous_sets_description)) }
                item { ExerciseSearch(query, { query = it }) }
                if (results.isEmpty()) item { Panel { Secondary(stringResource(R.string.no_results)) } }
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
internal fun SyncScreen(
    connection: Connection,
    busy: Boolean,
    active: ConnectionAction?,
    pendingCount: Int?,
    error: ConnectionError?,
    editAddress: () -> Unit,
    sync: () -> Unit,
    scan: () -> Unit,
) {
    ScreenList {
        item {
            Panel {
                val colors = MaterialTheme.colorScheme
                StatusLabel(
                    if (connection.paired) R.string.paired else R.string.unpaired,
                    colors.secondaryContainer, colors.onSecondaryContainer,
                )
                if (connection.paired) {
                    val host = if (':' in connection.host) "[${connection.host}]" else connection.host
                    Secondary(stringResource(R.string.server_endpoint, "$host:${connection.port}"))
                    val lastSync = connection.lastSyncMillis?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
                    Secondary(if (lastSync == null) stringResource(R.string.never_synced) else stringResource(R.string.last_sync, lastSync))
                } else {
                    Secondary(stringResource(R.string.connection_instructions))
                }
                if (pendingCount != null && (connection.paired || pendingCount > 0)) {
                    Secondary(if (pendingCount == 0) stringResource(R.string.no_pending_workouts)
                        else pluralStringResource(R.plurals.pending_workouts, pendingCount, pendingCount))
                }
                if (error != null && error.action != ConnectionAction.ADDRESS) ErrorMessage(error.message)
                if (active == ConnectionAction.PAIR || active == ConnectionAction.SYNC) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val action = when {
                    active == ConnectionAction.PAIR -> R.string.pairing
                    active == ConnectionAction.SYNC -> R.string.syncing
                    error?.action == ConnectionAction.SYNC -> R.string.retry_sync
                    connection.paired -> R.string.sync
                    else -> R.string.scan_qr
                }
                PrimaryAction(stringResource(action), enabled = !busy, action = if (connection.paired) sync else scan)
            }
        }
        if (connection.paired) {
            item { ListCard(stringResource(R.string.edit_address), editAddress, enabled = !busy) }
            item { ListCard(stringResource(R.string.scan_pairing_code), scan, enabled = !busy) }
        }
    }
}

@Composable
internal fun ServerAddressScreen(
    connection: Connection,
    busy: Boolean,
    error: ConnectionError?,
    save: (String, String) -> Unit,
    dismissError: () -> Unit,
) {
    var host by rememberSaveable(connection.host) { mutableStateOf(connection.host) }
    var port by rememberSaveable(connection.port) { mutableStateOf(connection.port.toString()) }
    val unchanged = host.trim().removeSurrounding("[", "]").equals(connection.host, ignoreCase = true) &&
        port.trim().toIntOrNull() == connection.port
    ScreenList {
        item {
            Panel {
                if (error?.action == ConnectionAction.ADDRESS) ErrorMessage(error.message)
                OutlinedTextField(
                    host, { host = it; dismissError() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.host)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    port, { port = it; dismissError() }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.port)) },
                    enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                PrimaryAction(stringResource(R.string.save_address), enabled = !unchanged && !busy) { save(host, port) }
            }
        }
    }
}

@Composable
internal fun SettingsScreen(
    increment: BigDecimal,
    busy: Boolean,
    saveIncrement: (BigDecimal) -> Unit,
    reset: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val displayed = formatLoadIncrement(increment)
    ScreenList {
        item {
            ListCard(stringResource(R.string.load_increment_value, displayed), { editing = true }, enabled = !busy)
        }
        item {
            Panel {
                Text(stringResource(R.string.phone_data), style = MaterialTheme.typography.titleLarge)
                ConfirmedDeleteButton(R.string.reset_app, R.string.reset_app_details, busy, reset)
            }
        }
    }
    if (editing) {
        var input by rememberSaveable { mutableStateOf(displayed) }
        val parsed = parseLoadIncrement(input)
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.load_increment)) },
            text = {
                OutlinedTextField(
                    input, { input = it }, label = { Text(stringResource(R.string.load)) },
                    supportingText = {
                        Text(stringResource(if (parsed == null) R.string.invalid_load_increment else R.string.load_increment_hint))
                    },
                    isError = parsed == null, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    parsed?.let(saveIncrement)
                    editing = false
                }, enabled = parsed != null && !busy) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun HistoryScreen(
    history: List<SessionRow>,
    busy: Boolean,
    open: (String) -> Unit,
    showPlan: () -> Unit,
    showPrevious: () -> Unit,
) {
    val names by produceState<Map<String, String>?>(null, history) {
        value = withContext(Dispatchers.Default) {
            val namesBySnapshot = mutableMapOf<String, Map<String, String>>()
            buildMap {
                for (session in history) {
                    val workoutNames = namesBySnapshot.getOrPut(session.snapshot) {
                        runCatching { Snapshot.read(session.snapshot).workouts.associate { it.id to it.name } }
                            .getOrDefault(emptyMap())
                    }
                    workoutNames[session.workoutId]?.let { put(session.uuid, it) }
                }
            }
        }
    }
    ScreenList {
        item { ListCard(stringResource(R.string.previous_sets), showPrevious) }
        if (history.isEmpty()) item {
            EmptyPanel(R.drawable.ic_history, R.string.no_workouts_title, R.string.no_workouts, R.string.view_plan, showPlan)
        } else if (names == null) item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            items(history, key = { it.uuid }) { workout ->
                ListCard(names?.get(workout.uuid) ?: stringResource(R.string.workout_id, workout.workoutId),
                    { open(workout.uuid) }, enabled = !busy) {
                    Secondary(formatWorkoutDate(LocalDate.parse(workout.date)))
                    RelayStatus(workout.state)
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
                    else WorkoutDateButton(record.date, busy, change = changeDate)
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
        if (draft) ScreenAction(stringResource(R.string.finish_workout), !busy && recorded.isNotEmpty(), finish)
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
