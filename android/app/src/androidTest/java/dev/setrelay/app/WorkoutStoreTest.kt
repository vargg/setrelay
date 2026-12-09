package dev.setrelay.app

import android.database.sqlite.SQLiteDatabase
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
    fun qrParsesExplicitIpv6PortAndRejectsInvalidCodes() {
        val valid = "setrelay:" + JSONObject()
            .put("v", 1)
            .put("address", "[2001:db8::1]:9443")
            .put("ca_sha256", "a".repeat(64))
            .put("invite", "A".repeat(43))
            .toString()
        assertEquals(ServerAddress("2001:db8::1", 9443), PairingCode.parse(valid).address)
        for (invalid in listOf(
            "https://example.com/",
            valid.replace("\"v\":1", "\"v\":2"),
            valid.replace("[2001:db8::1]:9443", "user@192.0.2.1:9443"),
            valid.replace("a".repeat(64), "g".repeat(64)),
        )) assertTrue(runCatching { PairingCode.parse(invalid) }.isFailure)
    }

    @Test
    fun changingServerCacheKeepsDraftAndFrozenUpload() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, RelayDatabase::class.java).build().withDatabase { db ->
            val store = WorkoutStore(db, clock)
            store.replaceCache(snapshot(firstRevision, "57.5"))
            store.begin("A")
            val completed = requireNotNull(store.local().draft)
            store.record(completed.exercises.single().row.id, null, "8", "57.5")
            store.finish(completed.session.uuid)
            val frozen = store.freeze(completed.session.uuid)
            store.begin("A")
            val draft = requireNotNull(store.local().draft)
            store.clearCache()
            val disconnected = store.local()
            assertEquals(null, disconnected.snapshot)
            assertEquals(draft, disconnected.draft)
            store.replaceCache(snapshot(secondRevision, "60"))
            assertEquals(secondRevision, store.local().snapshot?.revision)
            assertEquals(draft.plan.revision, store.local().draft?.plan?.revision)
            assertEquals(frozen, store.freeze(store.queue().single().uuid))
        }
    }

    @Test
    fun deletingPendingWorkoutRemovesItsSetsAndPreservesAttemptedUploads() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, RelayDatabase::class.java).build().withDatabase { db ->
            val store = WorkoutStore(db, clock)
            store.replaceCache(snapshot(firstRevision, "57.5"))
            val pending = completeWorkout(store)
            val frozen = completeWorkout(store)
            val synced = completeWorkout(store)
            val conflict = completeWorkout(store)
            val upload = store.freeze(frozen.session.uuid)
            store.freeze(synced.session.uuid)
            store.resolve(synced.session.uuid, conflict = false)
            store.freeze(conflict.session.uuid)
            store.resolve(conflict.session.uuid, conflict = true)

            store.deletePending(pending.session.uuid)
            assertTrue(db.dao().exercises(pending.session.uuid).isEmpty())
            assertTrue(db.dao().sets(pending.exercises.single().row.id).isEmpty())
            assertEquals(null, db.dao().session(pending.session.uuid))
            for (workout in listOf(frozen, synced, conflict)) {
                assertTrue(runCatching { store.deletePending(workout.session.uuid) }.exceptionOrNull() is IllegalStateException)
            }
            assertEquals(setOf(FROZEN, SYNCED, CONFLICT), store.local().history.map { it.state }.toSet())
            assertEquals(upload, store.freeze(store.queue().single().uuid))
        }
    }

    @Test
    fun resetRemovesPlanDraftAndAllWorkoutHistory() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, RelayDatabase::class.java).build().withDatabase { db ->
            val store = WorkoutStore(db, clock)
            store.replaceCache(snapshot(firstRevision, "57.5"))
            val synced = completeWorkout(store)
            store.freeze(synced.session.uuid)
            store.resolve(synced.session.uuid, conflict = false)
            val pending = completeWorkout(store)
            store.begin("A")
            val draft = requireNotNull(store.local().draft)

            store.reset()
            store.reset()
            assertEquals(LocalWorkouts(null, null, emptyList()), store.local())
            assertTrue(store.queue().isEmpty())
            for (workout in listOf(draft, pending, synced)) {
                assertTrue(db.dao().exercises(workout.session.uuid).isEmpty())
                assertTrue(db.dao().sets(workout.exercises.single().row.id).isEmpty())
            }
            store.replaceCache(snapshot(secondRevision, "60"))
            store.begin("A")
            assertEquals(secondRevision, store.local().draft?.plan?.revision)
        }
    }

    private suspend fun completeWorkout(store: WorkoutStore): LoggedWorkout {
        store.begin("A")
        val draft = requireNotNull(store.local().draft)
        store.record(draft.exercises.single().row.id, null, "8", "57.5")
        store.finish(draft.session.uuid)
        return store.find(draft.session.uuid)
    }

    @Test
    fun planWithoutBlockStillAppliesDatedSetOverrides() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, RelayDatabase::class.java).build().withDatabase { db ->
            val store = WorkoutStore(db, clock)
            val raw = JSONObject(snapshot(firstRevision, "57.5"))
            raw.getJSONObject("plan").remove("block")
            store.replaceCache(raw.toString())
            store.begin("A", LocalDate.parse("2026-10-01"))
            val draft = requireNotNull(store.local().draft)
            assertEquals(2, draft.targetSets)
            store.changeDate(draft.session.uuid, LocalDate.parse("2026-12-09"))
            assertEquals(3, store.find(draft.session.uuid).targetSets)
        }
    }

    @Test
    fun dateAndSetTargetSurviveUpgradeAndDraftReopen() = runBlocking {
        val name = "test-${UUID.randomUUID()}.db"
        val id = UUID.randomUUID().toString()
        val plannedDate = LocalDate.parse("2026-09-28")
        val actualDate = LocalDate.parse("2026-09-27")
        fun open() = Room.databaseBuilder(context, RelayDatabase::class.java, name).build()
        try {
            val file = context.getDatabasePath(name)
            file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                installVersionOneSchema(db)
                db.execSQL(
                    "INSERT INTO sessions(uuid, date, workoutId, snapshot, state) VALUES (?, ?, ?, ?, ?)",
                    arrayOf(id, plannedDate.toString(), "A", snapshot(firstRevision, "57.5"), DRAFT),
                )
                db.execSQL(
                    """INSERT INTO exercise_entries(id, sessionId, position, exerciseId, name, loadType,
                       plannedExerciseId, plannedSlot, skipped) VALUES (1, ?, 0, 'row', 'Low Row', 'resistance', 'row', 0, 0)""",
                    arrayOf(id),
                )
                db.execSQL("INSERT INTO working_sets(exerciseId, position, reps, loadType, kg) VALUES (1, 0, 8, 'resistance', '57.5')")
            }
            open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                val original = requireNotNull(store.local().draft)
                assertEquals(id, original.session.uuid)
                assertEquals(2, original.targetSets)
                store.changeDate(id, actualDate)
                assertEquals(3, store.find(id).targetSets)
                store.changeTarget(id, 4)
            }
            open().withDatabase { db ->
                val store = WorkoutStore(db, clock)
                val draft = requireNotNull(store.local().draft)
                assertEquals(actualDate, draft.date)
                assertEquals(4, draft.targetSets)
                assertEquals("57.5", draft.exercises.single().sets.single().kg)
                store.changeTarget(id, null)
                assertEquals(3, store.find(id).targetSets)
                store.finish(id)
                store.changeDate(id, plannedDate)
                val upload = store.freeze(id)
                assertEquals(plannedDate.toString(), JSONObject(upload.body).getString("date"))
                assertTrue(runCatching { store.changeDate(id, actualDate) }.isFailure)
                assertEquals(upload, store.freeze(id))
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun installVersionOneSchema(db: SQLiteDatabase) {
        val raw = InstrumentationRegistry.getInstrumentation().context.assets
            .open("dev.setrelay.app.RelayDatabase/1.json").bufferedReader().use { it.readText() }
        val schema = JSONObject(raw).getJSONObject("database")
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val name = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", name))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = schema.getInt("version")
    }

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
