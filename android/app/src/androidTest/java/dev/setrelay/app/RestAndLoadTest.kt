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
    fun restSecondsIsOptionalAndBoundedInSnapshot() {
        assertNull(snapshotWithRest(null).workouts.single().restSeconds)
        assertEquals(90, snapshotWithRest("90").workouts.single().restSeconds)
        for (invalid in listOf("0", "601")) {
            assertTrue(runCatching { snapshotWithRest(invalid) }.isFailure)
        }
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
