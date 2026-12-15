package dev.setrelay.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class UiReviewTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun planDisclosureDoesNotStartAndExplicitButtonDoes() {
        val snapshot = snapshot()
        var started: String? = null
        rule.setContent {
            RelayTheme {
                PlanScreen(
                    snapshot, emptyList(), null, busy = false, paired = true,
                    begin = { workout, _ -> started = workout.id },
                    resume = {}, showLatest = {}, showConnection = {},
                )
            }
        }

        rule.onNodeWithText("Front squat").assertDoesNotExist()
        rule.onNodeWithText("A · Full body").performClick()
        assertEquals(null, started)
        rule.onNodeWithText("Front squat", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Start workout").performScrollTo().performClick()
        assertEquals("A", started)
    }

    @Test
    fun activeDraftOffersResumeAndPreventsAnotherStart() {
        val snapshot = snapshot()
        var resumed = false
        rule.setContent {
            RelayTheme {
                PlanScreen(
                    snapshot, emptyList(), draft(snapshot), busy = false, paired = true,
                    begin = { _, _ -> error("A second draft must not start") },
                    resume = { resumed = true }, showLatest = {}, showConnection = {},
                )
            }
        }

        rule.onNodeWithText("Resume this workout before starting another, or open it and choose Discard workout.")
            .assertIsDisplayed()
        rule.onNodeWithText("Start workout").assertIsNotEnabled()
        rule.onNodeWithText("Resume workout").performClick()
        assertTrue(resumed)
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
                    maxHeight = ControlHeight * 10,
                    save = { saved = it },
                    remove = { _, _ -> },
                    cancelEdit = {},
                )
            }
        }

        rule.onNodeWithText("3 sets · 6–10 reps · Planned 50 kg").assertIsDisplayed()
        rule.onNodeWithText("Previous workout", substring = true).assertIsDisplayed()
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
                    maxHeight = ControlHeight * 10, save = {}, remove = { _, _ -> }, cancelEdit = {},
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
                ConnectionScreen(
                    connection = Connection("192.168.1.2", 8443, paired = true),
                    busy = false,
                    syncing = false,
                    pendingCount = 1,
                    error = ConnectionError(ConnectionAction.SYNC, "Could not sync with your Mac."),
                    save = { _, _ -> }, sync = { retries++ }, scan = {}, reset = {}, dismissError = {},
                )
            }
        }

        rule.onNodeWithText("Could not sync with your Mac.").assertIsDisplayed()
        rule.onNodeWithText("Retry sync").performClick()
        assertEquals(1, retries)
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
