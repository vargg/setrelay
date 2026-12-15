package dev.setrelay.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
internal fun LogWorkout(
    draft: LoggedWorkout,
    latestSnapshot: Snapshot?,
    state: RelayState,
    model: RelayViewModel,
    addedIndex: Int?,
    acknowledgeAddition: () -> Unit,
    pick: (Long?) -> Unit,
) {
    val target = draft.targetSets
    val exerciseList = draft.exercises
    val busy = state.busy
    var selectedId by rememberSaveable {
        mutableStateOf(draft.nextUnfinishedExercise()?.row?.id ?: exerciseList.firstOrNull()?.row?.id)
    }
    var editing by rememberSaveable(selectedId) { mutableStateOf<Int?>(null) }
    val active = exerciseList.firstOrNull { it.row.id == selectedId }
    val editable = active?.sets?.find { it.position == editing }
    val startingLoad = active?.startingLoad(draft, latestSnapshot).orEmpty()
    val (repsState, loadState) = key(selectedId, active?.row?.exerciseId, editing) {
        val enteredReps = rememberSaveable { mutableStateOf(editable?.reps?.toString().orEmpty()) }
        val enteredLoad = rememberSaveable { mutableStateOf(editable?.kg ?: startingLoad) }
        enteredReps to enteredLoad
    }
    var reps by repsState
    var kg by loadState
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val saved = state.savedSet?.takeIf { it.sessionId == draft.session.uuid }

    LaunchedEffect(busy, saved?.id) {
        if (!busy && saved != null) {
            if (selectedId == saved.entryId && active != null) {
                focus.clearFocus()
                editing = null
                reps = ""
                kg = startingLoad
                draft.advanceAfter(saved)?.let { next ->
                    selectedId = next.row.id
                    listState.requestScrollToItem(exerciseList.indexOf(next) + 1)
                }
            }
            model.acknowledgeSet(saved.id)
        }
    }
    LaunchedEffect(busy, addedIndex) {
        if (!busy && addedIndex != null) {
            exerciseList.getOrNull(addedIndex)?.let {
                selectedId = it.row.id
                listState.requestScrollToItem(addedIndex + 1)
            }
            acknowledgeAddition()
        }
    }
    LaunchedEffect(editing, editable) {
        if (editing != null && editable == null) editing = null
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val editorHeight = if (maxHeight < 320.dp) maxHeight else (maxHeight * 0.74f).coerceAtMost(370.dp)
        Column(Modifier.widthIn(max = ContentWidth).fillMaxSize()) {
            LazyColumn(
                state = listState, contentPadding = BodyPadding, verticalArrangement = ItemSpacing,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                item { WorkoutDetails(draft, busy, model) }
                items(exerciseList, key = { it.row.id }) { entry ->
                    ExerciseCard(
                        entry, target,
                        active = entry.row.id == selectedId, editing = editing.takeIf { entry.row.id == selectedId },
                        busy = busy,
                        select = {
                            if (selectedId != entry.row.id) {
                                focus.clearFocus()
                                selectedId = entry.row.id
                            }
                        },
                        edit = { editing = it },
                        swap = { pick(entry.row.id) },
                        toggleSkip = { model.skip(entry.row.id, !entry.row.skipped) },
                    )
                }
                item {
                    OutlinedButton(
                        onClick = { pick(null) }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = ControlHeight),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RelayIcon(R.drawable.ic_plus)
                            Text(stringResource(R.string.add_exercise))
                        }
                    }
                }
                item {
                    ConfirmedDeleteButton(R.string.discard_workout, R.string.discard_details, busy) {
                        model.discard(draft.session.uuid)
                    }
                }
            }
            val rest = state.rest?.takeIf { it.sessionId == draft.session.uuid }
            SetEditor(
                entry = active?.takeUnless { it.row.skipped },
                slot = active?.let { draft.slotFor(it) },
                previous = active?.let { draft.previousFor(it, latestSnapshot) },
                editing = editable,
                target = target,
                reps = reps, changeReps = { reps = it },
                kg = kg, changeLoad = { kg = it },
                busy = busy || saved != null, rest = rest, maxHeight = editorHeight,
                save = { id -> model.record(id, editing, reps, kg) },
                remove = { id, position -> model.removeSet(id, position) },
                cancelEdit = {
                    focus.clearFocus()
                    editing = null
                },
            )
        }
    }
}

private fun LoggedWorkout.slotFor(entry: LoggedExercise): Slot? =
    entry.row.plannedSlot?.let { workout.slots.getOrNull(it) }

private fun LoggedWorkout.previousFor(entry: LoggedExercise, latest: Snapshot?): PreviousResult? =
    plan.latest[entry.row.exerciseId] ?: latest?.latest?.get(entry.row.exerciseId)

private fun LoggedExercise.startingLoad(draft: LoggedWorkout, latest: Snapshot?): String {
    val planned = draft.slotFor(this)?.takeIf { it.exercise.id == row.exerciseId }?.startKg
    val previous = draft.previousFor(this, latest)?.sets?.firstOrNull()?.takeIf { it.loadType == row.loadType }?.kg
    return sets.lastOrNull()?.kg ?: previous ?: planned.orEmpty()
}

@Composable
private fun WorkoutDetails(draft: LoggedWorkout, busy: Boolean, model: RelayViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val disclosureState = stringResource(if (expanded) R.string.expanded else R.string.collapsed)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = ControlHeight)
                .clickable(role = Role.Button) { expanded = !expanded }
                .semantics { stateDescription = disclosureState }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.workout_details), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            RelayIcon(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand)
        }
        AnimatedVisibility(
            expanded, enter = fadeIn(shortMotion()) + expandVertically(shortMotion()),
            exit = fadeOut(shortMotion()) + shrinkVertically(shortMotion()),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WorkoutDateButton(draft.date, busy) { model.changeDate(draft.session.uuid, it) }
                SetTargetButton(draft.targetSets, draft.workout.targetSets(draft.date), busy) {
                    model.changeTarget(draft.session.uuid, it)
                }
                if (draft.workout.warmup.isNotEmpty() || draft.workout.notes != null) {
                    Text(stringResource(R.string.instructions), style = MaterialTheme.typography.titleMedium)
                    draft.workout.warmup.forEach { Secondary(it) }
                    draft.workout.notes?.let { Secondary(it) }
                }
            }
        }
    }
}

@Composable
private fun ExerciseCard(
    entry: LoggedExercise,
    target: Int,
    active: Boolean,
    editing: Int?,
    busy: Boolean,
    select: () -> Unit,
    edit: (Int) -> Unit,
    swap: () -> Unit,
    toggleSkip: () -> Unit,
) {
    val row = entry.row
    val colors = MaterialTheme.colorScheme
    Card(colors = CardDefaults.cardColors(containerColor = if (active) colors.surfaceContainer else colors.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .then(if (active) Modifier else Modifier.clickable(enabled = !busy, role = Role.Button, onClick = select))
                .semantics(mergeDescendants = true) { selected = active }.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleLarge)
                val count = entry.sets.size
                val progress = if (row.skipped) stringResource(R.string.skipped)
                    else pluralStringResource(R.plurals.set_progress, target, count, target)
                Text(progress, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            }
            val icon = when {
                !row.skipped && entry.sets.size >= target -> R.drawable.ic_check
                !active -> R.drawable.ic_chevron
                else -> null
            }
            if (icon != null) RelayIcon(icon)
        }
        AnimatedVisibility(
            active, enter = expandVertically(shortMotion()) + fadeIn(shortMotion()),
            exit = shrinkVertically(shortMotion()) + fadeOut(shortMotion()),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.sets.isEmpty()) {
                    MoveExerciseActions(row.skipped, busy || !active, swap, toggleSkip)
                } else {
                    HorizontalDivider()
                    entry.sets.forEachIndexed { index, saved ->
                        TextButton(
                            onClick = { edit(saved.position) }, enabled = active && !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = ControlHeight).semantics {
                                selected = saved.position == editing
                            },
                        ) {
                            Text(stringResource(R.string.logged_set, index + 1, setText(saved.value())), Modifier.weight(1f))
                            Text(stringResource(R.string.edit))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveExerciseActions(skipped: Boolean, busy: Boolean, swap: () -> Unit, toggleSkip: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = swap, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = ControlHeight)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                RelayIcon(R.drawable.ic_swap)
                Text(stringResource(R.string.swap_exercise))
            }
        }
        TextButton(onClick = toggleSkip, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = ControlHeight)) {
            Text(stringResource(if (skipped) R.string.resume_exercise else R.string.skip_exercise))
        }
    }
}

@Composable
internal fun ExerciseContext(slot: Slot?, previous: PreviousResult?, row: ExerciseRow, target: Int) {
    if (slot != null) {
        val planned = loadText(slot.exercise.loadType, slot.startKg)
        val sets = pluralStringResource(R.plurals.set_count, target, target)
        Secondary(stringResource(R.string.set_target, sets, slot.minReps, slot.maxReps, planned))
        slot.superset?.let { Secondary(stringResource(R.string.superset, it)) }
        if (slot.exercise.id != row.exerciseId) Secondary(stringResource(R.string.substituted_for, slot.exercise.name))
    }
    if (previous != null) {
        Secondary(stringResource(R.string.previous_result, formatWorkoutDate(previous.date)))
        ResultLine(previous.sets)
    }
}
