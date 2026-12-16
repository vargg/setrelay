package dev.setrelay.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal

@RunWith(AndroidJUnit4::class)
class RestAndLoadTest {
    private val step = BigDecimal("2.5")

    @Test
    fun stepLoadMovesByStepAndClampsAtZero() {
        assertEquals("60", stepLoad("57.5", step))
        assertEquals("2.5", stepLoad("", step))
        assertEquals("2.5", stepLoad("abc", step))
        assertEquals("60", stepLoad("57,5", step))
        assertEquals("0", stepLoad("2.5", step.negate()))
        assertEquals("0", stepLoad("0", step.negate()))
        assertEquals("55", stepLoad("57.5", step.negate()))
    }

    @Test
    fun stepLoadLeavesOverflowingLoadUnchanged() {
        assertEquals("999999999", stepLoad("999999999", step))
    }

    @Test
    fun customIncrementUsesSupportedPositiveDecimals() {
        assertEquals(BigDecimal("1.25"), parseLoadIncrement(" 1,250 "))
        assertEquals("58.75", stepLoad("57.5", requireNotNull(parseLoadIncrement("1.25"))))
        for (invalid in listOf("", "0", "-1", "1e2", "0.0000000001", "1000000000")) {
            assertNull(parseLoadIncrement(invalid))
        }
    }

    @Test
    fun restSecondsIsOptionalAndBoundedInSnapshot() {
        assertNull(snapshotWithRest(null).workouts.single().restSeconds)
        assertEquals(90, snapshotWithRest("90").workouts.single().restSeconds)
        for (invalid in listOf("0", "601")) {
            assertTrue(runCatching { snapshotWithRest(invalid) }.isFailure)
        }
    }

    @Test
    fun repsStepFromBlankAndStayInRange() {
        assertEquals("", stepReps("", false))
        assertEquals("1", stepReps("", true))
        assertEquals("1", stepReps("garbled", true))
        assertEquals("1", stepReps("1", false))
        assertEquals("7", stepReps("8", false))
        assertEquals("9", stepReps("8", true))
        assertEquals("1000", stepReps("1000", true))
    }

    @Test
    fun progressCapsExtraSetsAndExcludesSkippedExercises() {
        val draft = draftWith(entry(1, 4), entry(2, 0, skipped = true), entry(3, 1))
        assertEquals(TargetProgress(4, 6), draft.targetProgress())
        assertEquals(TargetProgress(0, 0), draftWith(entry(1, 0, skipped = true)).targetProgress())
    }

    @Test
    fun advanceOnlyWhenACommittedNewSetMeetsTheTarget() {
        val draft = draftWith(entry(1, 2), entry(2, 3), entry(3, 0, skipped = true), entry(4, 1))
        val save = SavedSet("save", draft.session.uuid, 2, added = true, previousCount = 2)
        assertEquals(4L, draft.advanceAfter(save)?.row?.id)
        assertNull(draft.advanceAfter(save.copy(added = false)))
        assertNull(draft.advanceAfter(save.copy(previousCount = 3)))
        assertNull(draft.advanceAfter(save.copy(entryId = 4, previousCount = 0)))
        val wrap = draftWith(entry(1, 1), entry(2, 3), entry(3, 3))
        assertEquals(1L, wrap.advanceAfter(save)?.row?.id)
        assertNull(draftWith(entry(1, 3), entry(2, 3)).advanceAfter(save))
    }

    private fun draftWith(vararg entries: LoggedExercise): LoggedWorkout {
        val snapshot = snapshotWithRest(null)
        val workout = snapshot.workouts.single()
        return LoggedWorkout(SessionRow("draft", "2026-12-15", workout.id, ""), snapshot, workout, entries.toList())
    }

    private fun entry(id: Long, count: Int, skipped: Boolean = false): LoggedExercise {
        val row = ExerciseRow(id, "draft", id.toInt(), "row", "Low Row", RESISTANCE, null, null, skipped)
        return LoggedExercise(row, List(count) { SetRow(id, it, 8, RESISTANCE, "57.5") })
    }

    private fun snapshotWithRest(rest: String?): Snapshot {
        val restField = if (rest == null) "" else "\"rest_seconds\": $rest,"
        val revision = "a".repeat(64)
        return Snapshot.read("""
            {
              "schema_version": 1, "plan_revision": "$revision",
              "plan": {
                "schema_version": 1,
                "exercises": [{"id": "row", "name": "Low Row", "load_type": "resistance"}],
                "workouts": [{
                  "id": "A", "name": "Monday", "weekday": "Monday", "optional": false,
                  "warmup": [], $restField "default_sets": 3, "set_overrides": [],
                  "slots": [{"exercise_id": "row", "min_reps": 6, "max_reps": 10, "start_kg": "57.5"}]
                }]
              },
              "catalog": [{"id": "row", "name": "Low Row", "load_type": "resistance"}],
              "latest": []
            }
        """.trimIndent())
    }
}
