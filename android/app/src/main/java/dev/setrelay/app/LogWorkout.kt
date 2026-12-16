package dev.setrelay.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp

@Composable
internal fun LogWorkout(
    draft: LoggedWorkout,
    active: LoggedExercise,
    latest: Snapshot?,
    state: RelayState,
    model: RelayViewModel,
    select: (Long) -> Unit,
    swap: (Long) -> Unit,
) {
    var editing by rememberSaveable(active.row.id) { mutableStateOf<Int?>(null) }
    val editable = active.sets.firstOrNull { it.position == editing }
    val slot = active.row.plannedSlot?.let { draft.workout.slots.getOrNull(it) }
    val previous = draft.plan.latest[active.row.exerciseId] ?: latest?.latest?.get(active.row.exerciseId)
    val previousLoad = previous?.sets?.firstOrNull()?.takeIf { it.loadType == active.row.loadType }?.kg
    val plannedLoad = slot?.takeIf { it.exercise.id == active.row.exerciseId }?.startKg
    val startingLoad = active.sets.lastOrNull()?.kg ?: previousLoad ?: plannedLoad.orEmpty()
    val (repsState, loadState) = key(active.row.id, active.row.exerciseId, editing) {
        val reps = rememberSaveable { mutableStateOf(editable?.reps?.toString().orEmpty()) }
        val kg = rememberSaveable { mutableStateOf(editable?.kg ?: startingLoad) }
        reps to kg
    }
    var reps by repsState
    var kg by loadState
    val focus = LocalFocusManager.current
    val saved = state.savedSet?.takeIf { it.sessionId == draft.session.uuid }

    LaunchedEffect(state.busy, saved?.id) {
        if (!state.busy && saved != null) {
            if (active.row.id == saved.entryId) {
                focus.clearFocus()
                editing = null
                reps = ""
                kg = startingLoad
                draft.advanceAfter(saved)?.let { select(it.row.id) }
            }
            model.acknowledgeSet(saved.id)
        }
    }
    LaunchedEffect(editing, editable) {
        if (editing != null && editable == null) editing = null
    }

    key(active.row.id) {
        SetEditor(
            entry = active, slot = slot, previous = previous, editing = editable, target = draft.targetSets,
            reps = reps, changeReps = { reps = it }, kg = kg, changeLoad = { kg = it },
            busy = state.busy || saved != null, rest = state.rest?.takeIf { it.sessionId == draft.session.uuid },
            increment = state.loadIncrement,
            save = { id ->
                select(id)
                model.record(id, editing, reps, kg)
            },
            remove = model::removeSet,
            cancelEdit = { focus.clearFocus(); editing = null },
            edit = { focus.clearFocus(); editing = it },
            swap = { swap(active.row.id) },
            toggleSkip = {
                val skipped = !active.row.skipped
                val next = if (skipped) draft.nextUnfinishedExercise(active.row.id)?.row?.id else null
                model.skip(active.row.id, skipped) {
                    next?.takeUnless { it == active.row.id }?.let(select)
                }
            },
        )
    }
}

@Composable
internal fun WorkoutExercises(
    draft: LoggedWorkout,
    active: LoggedExercise?,
    busy: Boolean,
    rest: RestTimer?,
    select: (Long) -> Unit,
    add: () -> Unit,
    details: () -> Unit,
    discard: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenList(Modifier.weight(1f)) {
            items(draft.exercises, key = { it.row.id }) { entry ->
                val current = active?.row?.id == entry.row.id
                ListCard(entry.row.name, { select(entry.row.id) },
                    modifier = Modifier.semantics { selected = current },
                    enabled = !busy, highlighted = current) {
                    Secondary(
                        if (entry.row.skipped) stringResource(R.string.skipped)
                        else pluralStringResource(R.plurals.set_progress, draft.targetSets, entry.sets.size, draft.targetSets),
                    )
                }
            }
            item { ListCard(stringResource(R.string.add_exercise), add, enabled = !busy && draft.exercises.size < 200) }
            item { ListCard(stringResource(R.string.workout_details), details, enabled = !busy) }
            item { ConfirmedDeleteButton(R.string.discard_workout, R.string.discard_details, busy, discard) }
        }
        if (rest != null) Surface(color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                RestBar(rest)
            }
        }
    }
}

@Composable
internal fun WorkoutDetails(draft: LoggedWorkout, busy: Boolean, model: RelayViewModel) {
    ScreenList {
        item {
            Panel {
                WorkoutDateButton(draft.date, busy) { model.changeDate(draft.session.uuid, it) }
                SetTargetButton(draft.targetSets, draft.workout.targetSets(draft.date), busy) {
                    model.changeTarget(draft.session.uuid, it)
                }
                WorkoutInstructions(draft.workout)
            }
        }
    }
}

@Composable
internal fun WorkoutInstructions(workout: Workout) {
    if (workout.warmup.isNotEmpty() || workout.notes != null) {
        Text(stringResource(R.string.instructions), style = MaterialTheme.typography.titleMedium)
        workout.warmup.forEach { Secondary(it) }
        workout.notes?.let { Secondary(it) }
    }
}

@Composable
internal fun PlannedSetDetails(slot: Slot, target: Int) {
    val planned = loadText(slot.exercise.loadType, slot.startKg)
    val sets = pluralStringResource(R.plurals.set_count, target, target)
    Secondary(stringResource(R.string.set_target, sets, slot.minReps, slot.maxReps, planned))
    slot.superset?.let { Secondary(stringResource(R.string.superset, it)) }
}
