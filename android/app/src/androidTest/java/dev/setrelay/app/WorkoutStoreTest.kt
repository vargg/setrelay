package dev.setrelay.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WorkoutStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = Clock.fixed(Instant.parse("2026-09-28T12:00:00Z"), ZoneOffset.UTC)
    private val firstRevision = "a".repeat(64)
    private val secondRevision = "b".repeat(64)

    @Test
    fun draftSurvivesDatabaseReopenAndKeepsItsPlan() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, RelayDatabase::class.java, name).build()
        try {
            val id = open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                store.replaceCache(snapshot(firstRevision, "57.5"))
                store.begin("A")
                val draft = requireNotNull(store.local().draft)
                assertEquals(2, draft.workout.targetSets(draft.date))
                assertEquals(3, draft.workout.targetSets(LocalDate.parse("2026-12-09")))
                store.record(draft.exercises[0].row.id, null, "8", "57.5005")
                draft.session.uuid
            }
            open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                store.replaceCache(snapshot(secondRevision, "60"))
                val local = store.local()
                assertEquals(secondRevision, local.snapshot?.revision)
                val draft = requireNotNull(local.draft)
                assertEquals(id, draft.session.uuid)
                assertEquals(firstRevision, draft.plan.revision)
                assertEquals("57.5", draft.workout.slots[0].startKg)
                assertEquals("57.5005", draft.exercises[0].sets.single().kg)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun completedUploadKeepsIdenticalPayloadAfterReopen() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, RelayDatabase::class.java, name).build()
        try {
            val frozen = open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                store.replaceCache(snapshot(firstRevision, "57.5"))
                store.begin("A")
                val draft = requireNotNull(store.local().draft)
                val entry = draft.exercises.single().row
                store.substitute(entry.id, Exercise("raise", "Leg Raise", BODYWEIGHT))
                store.record(entry.id, null, "12", "")
                store.addExercise(Exercise("assist", "Gravitron", ASSISTANCE))
                val second = requireNotNull(store.local().draft).exercises.last()
                store.record(second.row.id, null, "8", "14.25")
                store.finish(draft.session.uuid)
                assertEquals(PENDING, store.queue().single().state)
                store.freeze(draft.session.uuid)
            }
            open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                store.replaceCache(snapshot(secondRevision, "60"))
                val retry = store.freeze(store.queue().single().uuid)
                assertEquals(frozen, retry)
                val entries = JSONObject(retry.body).getJSONArray("exercises")
                val substituted = entries.getJSONObject(0)
                assertEquals("row", substituted.getString("planned_exercise_id"))
                assertEquals(0, substituted.getInt("planned_slot"))
                assertTrue(substituted.getJSONArray("sets").getJSONObject(0).isNull("kg"))
                val additional = entries.getJSONObject(1)
                assertTrue(additional.isNull("planned_slot"))
                assertEquals("14.25", additional.getJSONArray("sets").getJSONObject(0).getString("kg"))
                store.resolve(retry.uuid, conflict = true)
                assertTrue(store.queue().isEmpty())
                assertEquals(CONFLICT, store.local().history.single().state)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun invalidBootstrapLeavesPriorCacheIntact() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, RelayDatabase::class.java).build().withDatabase { db ->
            val store = WorkoutStore(db, clock)
            store.replaceCache(snapshot(firstRevision, "57.5"))
            assertNotEquals(null, runCatching { store.replaceCache("{}") }.exceptionOrNull())
            assertEquals(firstRevision, store.local().snapshot?.revision)
        }
    }

    private suspend inline fun <T> RelayDatabase.withDatabase(block: (RelayDatabase) -> T): T =
        try {
            block(this)
        } finally {
            close()
        }

    private fun snapshot(revision: String, kg: String) = """
        {
          "schema_version": 1, "plan_revision": "$revision",
          "plan": {
            "schema_version": 1, "block": {"start": "2026-09-28", "end": "2026-11-22"},
            "exercises": [{"id": "row", "name": "Low Row", "load_type": "resistance"}],
            "workouts": [{
              "id": "A", "name": "Monday", "weekday": "Monday", "optional": false,
              "warmup": ["Elliptical 5 min"], "default_sets": 3,
              "set_overrides": [{"start": "2026-09-28", "end": "2026-10-04", "sets": 2}],
              "slots": [{"exercise_id": "row", "min_reps": 6, "max_reps": 10, "start_kg": "$kg"}]
            }]
          },
          "catalog": [{"id": "row", "name": "Low Row", "load_type": "resistance"}],
          "latest": []
        }
    """.trimIndent()
}
