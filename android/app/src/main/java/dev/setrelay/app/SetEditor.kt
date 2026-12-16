package dev.setrelay.app

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.math.BigDecimal

@Composable
internal fun SetEditor(
    entry: LoggedExercise,
    slot: Slot?,
    previous: PreviousResult?,
    editing: SetRow?,
    target: Int,
    reps: String,
    changeReps: (String) -> Unit,
    kg: String,
    changeLoad: (String) -> Unit,
    busy: Boolean,
    rest: RestTimer?,
    increment: BigDecimal,
    save: (Long) -> Unit,
    remove: (Long, Int) -> Unit,
    cancelEdit: () -> Unit,
    edit: (Int) -> Unit = {},
    swap: () -> Unit = {},
    toggleSkip: () -> Unit = {},
) {
    val row = entry.row
    val last = entry.sets.lastOrNull()
    val bodyweight = row.loadType == BODYWEIGHT
    val validReps = (reps.toIntOrNull() ?: 0) in 1..1000
    val validKg = validLoad(row.loadType, if (bodyweight) null else kg.trim().replace(',', '.'))
    val context = when {
        row.skipped -> stringResource(R.string.skipped)
        editing != null -> stringResource(R.string.editing_set, entry.sets.indexOf(editing) + 1)
        entry.sets.size >= target -> stringResource(R.string.extra_set_number, entry.sets.size + 1)
        else -> stringResource(R.string.set_number, entry.sets.size + 1)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ScreenList(Modifier.weight(1f)) {
            item {
                Panel {
                    Text(row.name, style = MaterialTheme.typography.headlineSmall)
                    Secondary(context)
                    if (slot != null) {
                        PlannedSetDetails(slot, target)
                        if (slot.exercise.id != row.exerciseId) {
                            Secondary(stringResource(R.string.substituted_for, slot.exercise.name))
                        }
                    }
                    if (row.skipped) {
                        PrimaryAction(stringResource(R.string.resume_exercise), enabled = !busy, action = toggleSkip)
                        TextButton(onClick = swap, enabled = !busy) { Text(stringResource(R.string.swap_exercise)) }
                    } else {
                        SetSteppers(row, reps, changeReps, validReps, kg, changeLoad, validKg, busy, increment)
                        when {
                            editing != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ConfirmedDeleteButton(R.string.remove_set, R.string.remove_set_details, busy) {
                                    remove(row.id, editing.position)
                                }
                                TextButton(onClick = cancelEdit, enabled = !busy) { Text(stringResource(R.string.cancel)) }
                            }
                            last != null -> TextButton(
                                onClick = { changeReps(last.reps.toString()); if (!bodyweight) changeLoad(last.kg.orEmpty()) },
                                enabled = !busy,
                            ) { Text(stringResource(R.string.fill_from_last_set)) }
                            else -> ExerciseOptions(busy, swap, toggleSkip)
                        }
                    }
                }
            }
            if (previous != null) item {
                Panel {
                    Secondary(stringResource(R.string.previous_result, formatWorkoutDate(previous.date)))
                    ResultLine(previous.sets)
                }
            }
            if (entry.sets.isNotEmpty()) {
                item { Text(stringResource(R.string.saved_sets), style = MaterialTheme.typography.titleMedium) }
                itemsIndexed(entry.sets, key = { _, set -> set.position }) { index, set ->
                    TextButton(
                        onClick = { edit(set.position) }, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = ControlHeight).semantics {
                            selected = editing?.position == set.position
                        },
                    ) {
                        Text(stringResource(R.string.logged_set, index + 1, setText(set.value())), Modifier.weight(1f))
                        Text(stringResource(R.string.edit))
                    }
                }
            }
        }
        if (!row.skipped || rest != null) Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier.widthIn(max = ContentWidth).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (rest != null) RestBar(rest)
                if (!row.skipped) {
                    val label = when {
                        editing != null -> R.string.save_set
                        entry.sets.size >= target -> R.string.add_extra_set
                        else -> R.string.log_set
                    }
                    PrimaryAction(
                        stringResource(label), enabled = !busy && validReps && validKg &&
                            (editing != null || entry.sets.size < 200),
                    ) { save(row.id) }
                }
            }
        }
    }
}

@Composable
private fun ExerciseOptions(busy: Boolean, swap: () -> Unit, skip: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = !busy) { Text(stringResource(R.string.exercise_options)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.swap_exercise)) },
                leadingIcon = { RelayIcon(R.drawable.ic_swap) },
                onClick = { open = false; swap() },
            )
            DropdownMenuItem(text = { Text(stringResource(R.string.skip_exercise)) }, onClick = { open = false; skip() })
        }
    }
}

@Composable
private fun SetSteppers(
    row: ExerciseRow,
    reps: String,
    changeReps: (String) -> Unit,
    validReps: Boolean,
    kg: String,
    changeLoad: (String) -> Unit,
    validKg: Boolean,
    busy: Boolean,
    increment: BigDecimal,
) {
    val hasLoad = row.loadType != BODYWEIGHT
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val sideBySide = hasLoad && maxWidth >= 460.dp && LocalDensity.current.fontScale <= 1.2f
        val repsControl: @Composable (Modifier) -> Unit = { modifier ->
            NumberStepper(
                label = stringResource(R.string.reps), value = reps, onChange = changeReps, decimal = false,
                decreaseLabel = stringResource(R.string.reps_decrease),
                increaseLabel = stringResource(R.string.reps_increase),
                decrease = { changeReps(stepReps(reps, false)) },
                increase = { changeReps(stepReps(reps, true)) },
                canDecrease = validReps && reps.toInt() > 1, canIncrease = !validReps || reps.toInt() < 1000,
                busy = busy, errorMessage = stringResource(R.string.invalid_reps).takeIf { reps.isNotEmpty() && !validReps },
                modifier = modifier,
            )
        }
        val loadControl: @Composable (Modifier) -> Unit = { modifier ->
            val assisted = row.loadType == ASSISTANCE
            val lower = stepLoad(kg, increment.negate())
            val higher = stepLoad(kg, increment)
            val step = formatLoadIncrement(increment)
            NumberStepper(
                label = stringResource(if (assisted) R.string.assist_load else R.string.load),
                value = kg, onChange = changeLoad, decimal = true,
                decreaseLabel = stringResource(if (assisted) R.string.assistance_decrease else R.string.load_decrease, step),
                increaseLabel = stringResource(if (assisted) R.string.assistance_increase else R.string.load_increase, step),
                decrease = { changeLoad(lower) }, increase = { changeLoad(higher) },
                canDecrease = kg != lower, canIncrease = kg != higher,
                busy = busy, errorMessage = stringResource(R.string.invalid_load).takeIf { kg.isNotEmpty() && !validKg },
                modifier = modifier, supportingText = stringResource(R.string.load_step_value, step),
            )
        }
        if (sideBySide) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repsControl(Modifier.weight(1f))
                loadControl(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                repsControl(Modifier.fillMaxWidth())
                if (hasLoad) loadControl(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun NumberStepper(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    decimal: Boolean,
    decreaseLabel: String,
    increaseLabel: String,
    decrease: () -> Unit,
    increase: () -> Unit,
    canDecrease: Boolean,
    canIncrease: Boolean,
    busy: Boolean,
    errorMessage: String?,
    modifier: Modifier,
    supportingText: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            label, Modifier.clearAndSetSemantics { },
            color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(
                onClick = decrease, enabled = !busy && canDecrease, modifier = Modifier.size(ControlHeight),
                shape = MaterialTheme.shapes.small,
            ) { RelayIcon(R.drawable.ic_minus, decreaseLabel) }
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = true, enabled = !busy,
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused }.semantics {
                    contentDescription = label
                    if (errorMessage != null) error(errorMessage)
                },
                keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
                textStyle = MaterialTheme.typography.titleLarge.copy(
                    color = colors.onSurface, textAlign = TextAlign.Center, fontFamily = null,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { inner ->
                    val border = when {
                        errorMessage != null -> colors.error
                        focused -> colors.primary
                        else -> colors.outline
                    }
                    Surface(
                        color = colors.surfaceContainerLowest, shape = MaterialTheme.shapes.small,
                        border = BorderStroke(if (focused) 2.dp else 1.dp, border),
                    ) {
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = ControlHeight).padding(horizontal = 6.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (value.isEmpty() && !focused) {
                                Text("—", color = colors.onSurfaceVariant, modifier = Modifier.clearAndSetSemantics { })
                            }
                            Box(Modifier.fillMaxWidth(), propagateMinConstraints = true) { inner() }
                        }
                    }
                },
            )
            FilledTonalIconButton(
                onClick = increase, enabled = !busy && canIncrease, modifier = Modifier.size(ControlHeight),
                shape = MaterialTheme.shapes.small,
            ) { RelayIcon(R.drawable.ic_plus, increaseLabel) }
        }
        supportingText?.let { Secondary(it) }
        if (errorMessage != null) Text(
            errorMessage, Modifier.clearAndSetSemantics { },
            color = colors.error, style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
internal fun RestBar(rest: RestTimer) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val seconds by produceState(remainingSeconds(rest), rest, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            value = remainingSeconds(rest)
            while (value > 0) {
                val remainingMillis = rest.deadlineMillis - SystemClock.elapsedRealtime()
                delay(((remainingMillis - 1) % 1000 + 1).coerceAtLeast(1))
                value = remainingSeconds(rest)
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val ending = seconds in 1L..10L
    val container by animateColorAsState(
        if (ending) colors.tertiaryContainer else colors.surfaceContainerHighest,
        shortMotion(), label = "Rest cue",
    )
    val content = if (ending) colors.onTertiaryContainer else colors.onSurface
    val label = when {
        seconds == 0L -> R.string.rest_complete
        ending -> R.string.rest_ending
        else -> R.string.rest
    }
    Surface(
        color = container, contentColor = content, shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            RelayIcon(if (seconds == 0L) R.drawable.ic_check else R.drawable.ic_timer)
            Text(
                stringResource(label), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge,
            )
            if (seconds > 0) {
                val time = DateUtils.formatElapsedTime(seconds)
                val description = stringResource(R.string.rest_remaining, time)
                Text(
                    time, Modifier.clearAndSetSemantics { contentDescription = description },
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

private fun remainingSeconds(rest: RestTimer): Long =
    (rest.deadlineMillis - SystemClock.elapsedRealtime() + 999).coerceAtLeast(0) / 1000
