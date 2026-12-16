package dev.setrelay.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun formatWorkoutDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

internal fun formatLoadIncrement(increment: BigDecimal): String {
    val decimal = DecimalFormatSymbols.getInstance().decimalSeparator
    val plain = increment.toPlainString()
    return if (decimal == ',') plain.replace('.', ',') else plain
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutDateButton(
    date: LocalDate,
    busy: Boolean,
    chooseAnotherDate: Boolean = false,
    change: (LocalDate) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = formatWorkoutDate(date)
    TextButton(onClick = { open = true }, enabled = !busy, modifier = Modifier.heightIn(min = ControlHeight)) {
        Text(if (chooseAnotherDate) stringResource(R.string.log_another_date) else stringResource(R.string.workout_date, label))
    }
    if (open) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                val selected = state.selectedDateMillis
                TextButton(
                    onClick = {
                        selected?.let { change(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                        open = false
                    },
                    enabled = selected != null && !busy,
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.padding(start = 24.dp, top = 16.dp, end = 24.dp)) {
                    Secondary(stringResource(R.string.workout_date_help))
                }
                DatePicker(state)
            }
        }
    }
}

@Composable
internal fun SetTargetButton(target: Int, planDefault: Int, busy: Boolean, change: (Int?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, enabled = !busy, modifier = Modifier.heightIn(min = ControlHeight)) {
        Text(pluralStringResource(R.plurals.sets_each, target, target))
    }
    if (open) {
        var input by rememberSaveable(target) { mutableStateOf(target.toString()) }
        val entered = input.toIntOrNull()
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.sets_per_exercise)) },
            text = {
                Column {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        label = { Text(stringResource(R.string.sets_per_exercise)) },
                        supportingText = { Text(stringResource(R.string.plan_sets_default, planDefault)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    TextButton(onClick = { change(null); open = false }, enabled = !busy) {
                        Text(stringResource(R.string.use_plan_default))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { change(entered); open = false },
                    enabled = entered != null && entered in WORKOUT_SET_TARGETS && !busy,
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
