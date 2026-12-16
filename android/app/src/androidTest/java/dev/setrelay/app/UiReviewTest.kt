package dev.setrelay.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class UiReviewTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun planRowsOpenPreviewWithoutStarting() {
        var preview: Workout? = null
        rule.setContent {
            RelayTheme {
                PlanScreen(snapshot(), emptyList(), null, busy = false, paired = true,
                    preview = { preview = it }, resume = {}, showSync = {})
            }
        }

        rule.onNodeWithText("Front squat", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Start workout").assertDoesNotExist()
        rule.onNodeWithText("Log for another date").assertDoesNotExist()
        rule.onNodeWithText("Full body").performClick()
        assertEquals("A", preview?.id)
    }

    @Test
    fun duplicateWorkoutNamesShowScheduleWithoutRawIds() {
        val snapshot = snapshot()
        val first = snapshot.workouts.single()
        val second = first.copy(id = "B", weekday = "Friday")
        rule.setContent {
            RelayTheme {
                PlanScreen(snapshot.copy(workouts = listOf(first, second)), emptyList(), null, false, true,
                    preview = {}, resume = {}, showSync = {})
            }
        }

        rule.onAllNodesWithText("Full body").assertCountEquals(2)
        rule.onNodeWithText("Suggested day: Monday").assertIsDisplayed()
        rule.onNodeWithText("Suggested day: Friday").assertIsDisplayed()
        rule.onNodeWithText("A").assertDoesNotExist()
        rule.onNodeWithText("B").assertDoesNotExist()
    }

    @Test
    fun previewShowsExercisesAndStartsFromTodayByDefault() {
        val workout = snapshot().workouts.single()
        var date: LocalDate? = null
        rule.setContent {
            RelayTheme {
                WorkoutPreview(workout, false, hasDraft = false, busy = false, begin = { date = it }, resume = {})
            }
        }

        rule.onNodeWithText("Log for another date").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(null, date)
        rule.onNodeWithText("Start workout").assertIsEnabled().performClick()
        assertEquals(LocalDate.now(), date)
    }

    @Test
    fun activeDraftOffersResumeFromPlanAndPreview() {
        val snapshot = snapshot()
        var resumed = 0
        var opened by mutableStateOf(false)
        rule.setContent {
            RelayTheme {
                if (opened) WorkoutPreview(snapshot.workouts.single(), false, hasDraft = true, busy = false,
                    begin = { error("A second draft must not start") }, resume = { resumed++ })
                else PlanScreen(snapshot, emptyList(), draft(snapshot), busy = false, paired = true,
                    preview = { opened = true }, resume = { resumed++ }, showSync = {})
            }
        }

        rule.onNodeWithText("Resume workout").performClick()
        rule.onNode(hasText("Full body") and hasClickAction()).performScrollTo().performClick()
        rule.onNodeWithText("Start workout").assertDoesNotExist()
        rule.onNodeWithText("Resume workout").performClick()
        assertEquals(2, resumed)
    }

    @Test
    fun editorKeepsContextAndSavesEnteredReps() {
        val snapshot = snapshot()
        val entry = LoggedExercise(exerciseRow(), emptyList())
        val reps = mutableStateOf("")
        val load = mutableStateOf("50")
        var saved: Long? = null
        rule.setContent {
            RelayTheme {
                SetEditor(
                    entry = entry,
                    slot = snapshot.workouts.single().slots.first(),
                    previous = PreviousResult(LocalDate.parse("2026-12-14"), listOf(WorkingSet(8, RESISTANCE, "50"))),
                    editing = null,
                    target = 3,
                    reps = reps.value,
                    changeReps = { reps.value = it },
                    kg = load.value,
                    changeLoad = { load.value = it },
                    busy = false,
                    rest = null,
                    increment = BigDecimal(DEFAULT_LOAD_INCREMENT),
                    save = { saved = it },
                    remove = { _, _ -> },
                    cancelEdit = {},
                )
            }
        }

        rule.onNodeWithText("3 sets · 6–10 reps · Planned 50 kg").assertIsDisplayed()
        rule.onNodeWithText("Previous sets", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Save set").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Reps").performTextInput("8")
        rule.onNodeWithText("Save set").assertIsEnabled().performClick()
        assertEquals(1L, saved)
    }

    @Test
    fun editorShowsValidationAndEditActions() {
        val savedSet = SetRow(1, 0, 7, RESISTANCE, "55")
        val entry = LoggedExercise(exerciseRow(), listOf(savedSet))
        rule.setContent {
            RelayTheme {
                SetEditor(
                    entry = entry, slot = null, previous = null, editing = savedSet, target = 3,
                    reps = "0", changeReps = {}, kg = "55", changeLoad = {}, busy = false, rest = null,
                    increment = BigDecimal(DEFAULT_LOAD_INCREMENT), save = {}, remove = { _, _ -> }, cancelEdit = {},
                )
            }
        }

        rule.onNodeWithContentDescription("Reps").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "Enter reps between 1 and 1000."),
        )
        rule.onNodeWithText("Save changes").assertIsNotEnabled()
        rule.onNodeWithText("Remove set").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Cancel").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun syncErrorStaysVisibleAndOffersRetry() {
        var retries = 0
        rule.setContent {
            RelayTheme {
                SyncScreen(
                    connection = Connection("192.168.1.2", 8443, paired = true),
                    busy = false, active = null, pendingCount = 1,
                    error = ConnectionError(ConnectionAction.SYNC, "Could not sync with the SetRelay server."),
                    editAddress = {}, sync = { retries++ }, scan = {},
                )
            }
        }

        rule.onNodeWithText("Could not sync with the SetRelay server.").assertIsDisplayed()
        rule.onNodeWithText("Retry sync").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun customIncrementIsVisibleAndChangesAssistanceExactly() {
        var load by mutableStateOf("12.5")
        rule.setContent {
            RelayTheme {
                SetEditor(
                    entry = LoggedExercise(exerciseRow().copy(loadType = ASSISTANCE), emptyList()),
                    slot = null, previous = null, editing = null, target = 3,
                    reps = "8", changeReps = {}, kg = load, changeLoad = { load = it },
                    busy = false, rest = null, increment = BigDecimal("1.25"),
                    save = {}, remove = { _, _ -> }, cancelEdit = {},
                )
            }
        }

        val step = formatLoadIncrement(BigDecimal("1.25"))
        rule.onNodeWithText("Step: $step kg").assertIsDisplayed()
        rule.onNodeWithContentDescription("Increase assistance by $step kg").performClick()
        rule.onNodeWithContentDescription("Assistance (kg)").assertTextContains("13.75")
        rule.onNodeWithContentDescription("Decrease assistance by $step kg").performClick()
        assertEquals("12.5", load)
    }

    @Test
    fun settingsValidatesIncrementAndConfirmsReset() {
        var increment by mutableStateOf(BigDecimal(DEFAULT_LOAD_INCREMENT))
        var resets = 0
        rule.setContent {
            RelayTheme { SettingsScreen(increment, false, { increment = it }, { resets++ }) }
        }

        rule.onNodeWithText("Load increment · ${formatLoadIncrement(increment)} kg").performClick()
        rule.onNodeWithText(formatLoadIncrement(increment)).performTextReplacement("0")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("0").performTextReplacement("1,25")
        rule.onNodeWithText("Save").performClick()
        assertEquals(BigDecimal("1.25"), increment)

        rule.onNodeWithText("Clear phone data").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, resets)
        rule.onNodeWithText("Clear phone data").performClick()
        rule.onAllNodesWithText("Clear phone data").fetchSemanticsNodes().also { assertEquals(3, it.size) }
        rule.onAllNodesWithText("Clear phone data")[2].performClick()
        assertEquals(1, resets)
    }

    @Test
    fun workoutDatesUseTheDeviceLocale() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("Dec 15, 2026", formatWorkoutDate(LocalDate.parse("2026-12-15")))
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun snapshot(): Snapshot {
        val exercises = listOf(
            Exercise("row", "Low Row", RESISTANCE),
            Exercise("bench", "Bench Press", RESISTANCE),
            Exercise("rdl", "Romanian Deadlift", RESISTANCE),
            Exercise("squat", "Front squat", RESISTANCE),
        )
        val workout = Workout(
            id = "A", name = "Full body", weekday = "Monday", optional = false,
            warmup = emptyList(), notes = null, defaultSets = 3, overrides = emptyList(),
            slots = exercises.map { Slot(it, 6, 10, "50", null) },
        )
        return Snapshot("a".repeat(64), listOf(workout), exercises, emptyMap())
    }

    private fun draft(snapshot: Snapshot) = LoggedWorkout(
        SessionRow("draft", "2026-12-15", "A", ""),
        snapshot,
        snapshot.workouts.single(),
        listOf(LoggedExercise(exerciseRow(), emptyList())),
    )

    private fun exerciseRow() = ExerciseRow(
        id = 1, sessionId = "draft", position = 0, exerciseId = "row", name = "Low Row",
        loadType = RESISTANCE, plannedExerciseId = "row", plannedSlot = 0,
    )
}
