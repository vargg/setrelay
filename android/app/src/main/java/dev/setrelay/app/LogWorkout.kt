package dev.setrelay.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.math.BigDecimal

@Composable
internal fun LogWorkout(
    draft: LoggedWorkout,
    latestSnapshot: Snapshot?,
    busy: Boolean,
    rest: RestTimer?,
    model: RelayViewModel,
    review: () -> Unit,
) {
    val target = draft.targetSets
    var expanded by rememberSaveable(draft.session.uuid) { mutableStateOf<Long?>(null) }
    var collapsed by rememberSaveable(draft.session.uuid) { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var swapId by rememberSaveable { mutableStateOf<Long?>(null) }
    var discard by rememberSaveable { mutableStateOf(false) }
    var showWarmup by rememberSaveable(draft.session.uuid) { mutableStateOf(false) }
    val open = if (collapsed) null else expanded
        ?: draft.exercises.firstOrNull { !it.row.skipped && it.sets.size < target }?.row?.id
    if (choosing) ExercisePicker(
        pickerCatalog(latestSnapshot?.catalog.orEmpty(), draft.plan.catalog),
        close = { choosing = false },
        choose = {
            model.choose(swapId, it)
            if (swapId != null) expanded = swapId
            choosing = false
        },
    )
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.discard_workout)) },
        text = { Text(stringResource(R.string.discard_details)) },
        confirmButton = {
            TextButton(onClick = { model.discard(draft.session.uuid); discard = false }, enabled = !busy) {
                Text(stringResource(R.string.discard_workout))
            }
        },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.cancel)) } },
    )
    LazyColumn(contentPadding = BodyPadding, verticalArrangement = ItemSpacing) {
        item {
            PageTitle(R.string.log_workout, "${draft.workout.id}  ·  ${draft.workout.name}")
            WorkoutDateButton(draft.date, busy) { model.changeDate(draft.session.uuid, it) }
            SetTargetButton(target, draft.workout.targetSets(draft.date), busy) { model.changeTarget(draft.session.uuid, it) }
            TextButton(onClick = { showWarmup = !showWarmup }) {
                Text(stringResource(if (showWarmup) R.string.hide_instructions else R.string.instructions))
            }
            if (showWarmup) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                draft.workout.warmup.forEach { Secondary(it) }
                draft.workout.notes?.let { Secondary(it) }
            }
        }
        items(draft.exercises, key = { it.row.id }) { entry ->
            val slot = entry.row.plannedSlot?.let { draft.workout.slots.getOrNull(it) }
            val previous = draft.plan.latest[entry.row.exerciseId] ?: latestSnapshot?.latest?.get(entry.row.exerciseId)
            ExerciseCard(
                entry, slot, previous, target, open == entry.row.id, busy, model,
                restEndsAt = rest?.takeIf { it.sessionId == draft.session.uuid && it.entryId == entry.row.id }?.endsAtMillis,
                toggle = {
                    collapsed = open == entry.row.id
                    expanded = entry.row.id
                },
                swap = { swapId = entry.row.id; choosing = true },
            )
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { swapId = null; choosing = true }, enabled = !busy) {
                    Text(stringResource(R.string.add_exercise))
                }
                Button(onClick = review, enabled = !busy) { Text(stringResource(R.string.review_workout)) }
            }
        }
        item {
            TextButton(onClick = { discard = true }, enabled = !busy) { Text(stringResource(R.string.discard_workout)) }
        }
    }
}

@Composable
private fun ExerciseCard(
    entry: LoggedExercise,
    slot: Slot?,
    previous: PreviousResult?,
    target: Int,
    expanded: Boolean,
    busy: Boolean,
    model: RelayViewModel,
    restEndsAt: Long?,
    toggle: () -> Unit,
    swap: () -> Unit,
) {
    val row = entry.row
    var editing by rememberSaveable(row.id, row.exerciseId) { mutableStateOf<Int?>(null) }
    val editable = entry.sets.find { it.position == editing }
    val plannedKg = slot?.takeIf { it.exercise.id == row.exerciseId }?.startKg
    val previousKg = previous?.sets?.firstOrNull()?.takeIf { it.loadType == row.loadType }?.kg
    val lastSet = entry.sets.lastOrNull()
    val initialKg = editable?.kg ?: lastSet?.kg ?: previousKg ?: plannedKg.orEmpty()
    val count = entry.sets.size
    var reps by rememberSaveable(row.id, row.exerciseId, count, editing) { mutableStateOf(editable?.reps?.toString().orEmpty()) }
    var kg by rememberSaveable(row.id, row.exerciseId, count, editing) { mutableStateOf(initialKg) }
    var confirmRemoval by rememberSaveable(row.id) { mutableStateOf(false) }

    Card(
        colors = if (expanded) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            else CardDefaults.cardColors(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = toggle).padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(row.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    row.skipped -> stringResource(R.string.skipped)
                    else -> pluralStringResource(R.plurals.set_progress, target, count, target)
                },
                style = MaterialTheme.typography.labelMedium,
            )
        }
        if (expanded) Column(CardPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (slot != null) {
                val planned = loadText(slot.exercise.loadType, slot.startKg)
                val sets = pluralStringResource(R.plurals.set_count, target, target)
                Secondary(stringResource(R.string.set_target, sets, slot.minReps, slot.maxReps, planned))
                slot.superset?.let { Secondary(stringResource(R.string.superset, it)) }
                if (slot.exercise.id != row.exerciseId) Secondary(stringResource(R.string.substituted_for, slot.exercise.name))
            }
            if (previous != null) {
                Secondary(stringResource(R.string.previous_result, previous.date.toString()))
                ResultLine(previous.sets)
            }
            if (!row.skipped) {
                HorizontalDivider()
                entry.sets.forEachIndexed { index, saved ->
                    TextButton(
                        onClick = { editing = saved.position },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.logged_set, index + 1, setText(saved.value())), Modifier.weight(1f))
                        Text(stringResource(R.string.edit))
                    }
                }
                SetFields(row, reps, { reps = it }, kg, { kg = it }, busy)
                if (editing == null && lastSet != null) {
                    TextButton(
                        onClick = {
                            reps = lastSet.reps.toString()
                            if (row.loadType != BODYWEIGHT) kg = lastSet.kg.orEmpty()
                        },
                        enabled = !busy,
                    ) {
                        Text(stringResource(R.string.fill_from_last_set))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val valid = (reps.toIntOrNull()?.let { it in 1..1000 } == true) &&
                        validLoad(row.loadType, if (row.loadType == BODYWEIGHT) null else kg.trim().replace(',', '.'))
                    Button(
                        onClick = {
                            model.record(row.id, editing, reps, kg)
                            editing = null
                        },
                        enabled = !busy && valid,
                    ) {
                        Text(stringResource(if (editing != null) R.string.save_set
                            else if (count >= target) R.string.add_extra_set else R.string.log_set))
                    }
                    if (editing != null) {
                        TextButton(onClick = { confirmRemoval = true }, enabled = !busy) { Text(stringResource(R.string.remove_set)) }
                        TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
                    }
                }
                restEndsAt?.let { RestCountdown(it) }
            }
            if (entry.sets.isEmpty()) Row {
                TextButton(onClick = swap, enabled = !busy) { Text(stringResource(R.string.swap_exercise)) }
                TextButton(onClick = { model.skip(row.id, !row.skipped) }, enabled = !busy) {
                    Text(stringResource(if (row.skipped) R.string.resume_exercise else R.string.skip_exercise))
                }
            }
        }
    }
    if (confirmRemoval) AlertDialog(
        onDismissRequest = { confirmRemoval = false },
        title = { Text(stringResource(R.string.remove_set)) },
        confirmButton = {
            TextButton(onClick = {
                editing?.let { model.removeSet(row.id, it) }
                editing = null
                confirmRemoval = false
            }, enabled = !busy) { Text(stringResource(R.string.remove_set)) }
        },
        dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SetFields(
    row: ExerciseRow,
    reps: String,
    onReps: (String) -> Unit,
    kg: String,
    onLoad: (String) -> Unit,
    busy: Boolean,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(reps, onReps, Modifier.weight(1f), label = { Text(stringResource(R.string.reps)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, enabled = !busy)
        if (row.loadType != BODYWEIGHT) {
            Column(Modifier.weight(1f)) {
                OutlinedTextField(kg, onLoad, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (row.loadType == ASSISTANCE) R.string.assist_load else R.string.load)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, enabled = !busy)
                Row {
                    val step = BigDecimal(STEP_KG)
                    TextButton(onClick = { onLoad(stepLoad(kg, step.negate())) }, enabled = !busy) {
                        Text(stringResource(R.string.load_decrease, STEP_KG))
                    }
                    TextButton(onClick = { onLoad(stepLoad(kg, step)) }, enabled = !busy) {
                        Text(stringResource(R.string.load_increase, STEP_KG))
                    }
                }
            }
        }
    }
}

@Composable
private fun RestCountdown(endsAtMillis: Long) {
    val remaining by produceState(endsAtMillis - System.currentTimeMillis(), endsAtMillis) {
        while (value > 0) {
            delay(1_000)
            value = endsAtMillis - System.currentTimeMillis()
        }
    }
    if (remaining > 0) {
        // Round up so the display does not reach 0:00 before the rest is actually over.
        val seconds = (remaining + 999) / 1000
        Text(
            stringResource(R.string.rest_remaining, "%d:%02d".format(seconds / 60, seconds % 60)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ExercisePicker(catalog: List<Exercise>, close: () -> Unit, choose: (Exercise) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = catalog.filter { it.name.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.choose_exercise)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.find_exercise)) }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(matches, key = { it.id }) { exercise ->
                        TextButton(onClick = { choose(exercise) }, modifier = Modifier.fillMaxWidth()) {
                            Text(exercise.name, Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}
