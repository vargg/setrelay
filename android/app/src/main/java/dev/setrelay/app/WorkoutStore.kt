package dev.setrelay.app

import androidx.room.withTransaction
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal data class LoggedExercise(val row: ExerciseRow, val sets: List<SetRow>)
internal data class LoggedWorkout(
    val session: SessionRow,
    val plan: Snapshot,
    val workout: Workout,
    val exercises: List<LoggedExercise>,
) {
    val date: LocalDate get() = LocalDate.parse(session.date)
    val targetSets: Int get() = session.setTarget ?: workout.targetSets(date)
}

internal data class LocalWorkouts(
    val snapshot: Snapshot?,
    val draft: LoggedWorkout?,
    val history: List<SessionRow>,
)

internal data class FrozenUpload(val uuid: String, val body: String)

internal class WorkoutStore(private val db: RelayDatabase, private val clock: Clock = Clock.systemDefaultZone()) {
    private val dao = db.dao()

    suspend fun local(): LocalWorkouts = db.withTransaction {
        LocalWorkouts(
            dao.cache()?.let { Snapshot.read(it.raw) },
            dao.draft()?.let { readWorkout(it) },
            dao.history(),
        )
    }

    suspend fun replaceCache(raw: String) {
        Snapshot.read(raw)
        db.withTransaction { dao.putCache(CacheRow(raw = raw)) }
    }

    suspend fun clearCache() {
        dao.clearCache()
    }

    suspend fun reset() = db.withTransaction {
        dao.clearCache()
        dao.deleteSessions()
    }

    suspend fun begin(workoutId: String, date: LocalDate = LocalDate.now(clock)) = db.withTransaction {
        require(dao.draft() == null) { "Finish or discard the workout in progress first." }
        val cache = checkNotNull(dao.cache()) { "Sync to download your plan first." }
        val workout = Snapshot.read(cache.raw).workouts.first { it.id == workoutId }
        val uuid = UUID.randomUUID().toString()
        dao.insertSession(SessionRow(uuid, date.toString(), workout.id, cache.raw))
        dao.insertExercises(workout.slots.mapIndexed { position, slot ->
            ExerciseRow(sessionId = uuid, position = position, exerciseId = slot.exercise.id,
                name = slot.exercise.name, loadType = slot.exercise.loadType,
                plannedExerciseId = slot.exercise.id, plannedSlot = position)
        })
    }

    suspend fun changeDate(id: String, date: LocalDate) = db.withTransaction {
        val session = checkNotNull(dao.session(id))
        check(session.state == DRAFT || session.state == PENDING) {
            "This workout's date can only be changed before its first upload."
        }
        dao.updateSession(session.copy(date = date.toString()))
    }

    suspend fun changeTarget(id: String, target: Int?) = db.withTransaction {
        require(target == null || target in WORKOUT_SET_TARGETS)
        val session = checkNotNull(dao.session(id))
        check(session.state == DRAFT)
        dao.updateSession(session.copy(setTarget = target))
    }

    suspend fun find(id: String): LoggedWorkout = db.withTransaction {
        readWorkout(checkNotNull(dao.session(id)))
    }

    private suspend fun readWorkout(session: SessionRow): LoggedWorkout {
        val snapshot = Snapshot.read(session.snapshot)
        val workout = snapshot.workouts.first { it.id == session.workoutId }
        val exercises = dao.exercises(session.uuid).map { LoggedExercise(it, dao.sets(it.id)) }
        return LoggedWorkout(session, snapshot, workout, exercises)
    }

    suspend fun addExercise(exercise: Exercise) = db.withTransaction {
        val session = checkNotNull(dao.draft()) { "Start a workout first." }
        val entries = dao.exercises(session.uuid)
        require(entries.size < 200) { "A workout can have up to 200 exercises." }
        val position = (entries.lastOrNull()?.position ?: -1) + 1
        dao.insertExercises(listOf(ExerciseRow(sessionId = session.uuid, position = position,
            exerciseId = exercise.id, name = exercise.name, loadType = exercise.loadType,
            plannedExerciseId = null, plannedSlot = null)))
    }

    suspend fun substitute(entryId: Long, exercise: Exercise) = db.withTransaction {
        val entry = editableExercise(entryId)
        require(dao.sets(entryId).isEmpty()) { "Remove the recorded sets before swapping this exercise." }
        dao.updateExercise(entry.copy(exerciseId = exercise.id, name = exercise.name,
            loadType = exercise.loadType, skipped = false))
    }

    suspend fun skip(entryId: Long, skipped: Boolean) = db.withTransaction {
        val entry = editableExercise(entryId)
        require(!skipped || dao.sets(entryId).isEmpty()) { "Remove the recorded sets before skipping this exercise." }
        dao.updateExercise(entry.copy(skipped = skipped))
    }

    suspend fun record(entryId: Long, position: Int?, repsText: String, kgText: String) = db.withTransaction {
        val entry = editableExercise(entryId)
        require(!entry.skipped) { "Resume this exercise before recording a set." }
        val reps = requireNotNull(repsText.toIntOrNull()) { "Enter the number of reps." }
        val kg = if (entry.loadType == BODYWEIGHT) null else kgText.trim().replace(',', '.')
        val value = WorkingSet(reps, entry.loadType, kg)
        val sets = dao.sets(entryId)
        if (position == null) {
            require(sets.size < 200) { "An exercise can have up to 200 sets." }
            val next = (sets.lastOrNull()?.position ?: -1) + 1
            dao.insertSet(SetRow(entryId, next, value.reps, value.loadType, value.kg))
        } else {
            require(sets.any { it.position == position }) { "This set was removed." }
            dao.updateSet(SetRow(entryId, position, value.reps, value.loadType, value.kg))
        }
    }

    suspend fun removeSet(entryId: Long, position: Int) = db.withTransaction {
        editableExercise(entryId)
        dao.deleteSet(entryId, position)
    }

    private suspend fun editableExercise(entryId: Long): ExerciseRow {
        val entry = checkNotNull(dao.exercise(entryId)) { "Exercise is unavailable." }
        check(dao.session(entry.sessionId)?.state == DRAFT) { "This workout is already finished." }
        return entry
    }

    suspend fun finish(id: String) = db.withTransaction {
        val session = checkNotNull(dao.session(id))
        check(session.state == DRAFT)
        val workout = readWorkout(session)
        require(workout.exercises.any { it.sets.isNotEmpty() }) { "Record at least one set to finish." }
        val completed = session.copy(state = PENDING, completedAt = Instant.now(clock).toString())
        dao.updateSession(completed)
        workout.copy(session = completed)
    }

    suspend fun discard(id: String) = db.withTransaction {
        check(dao.session(id)?.state == DRAFT)
        dao.deleteSession(id)
    }

    suspend fun deletePending(id: String) = db.withTransaction {
        check(dao.session(id)?.state == PENDING) { "Only workouts that have never attempted to upload can be deleted here." }
        dao.deleteSession(id)
    }

    suspend fun queue(): List<SessionRow> = dao.queue()

    suspend fun freeze(id: String): FrozenUpload = db.withTransaction {
        val session = checkNotNull(dao.session(id))
        if (session.state == FROZEN) return@withTransaction FrozenUpload(id, checkNotNull(session.payload))
        check(session.state == PENDING)
        val logged = readWorkout(session)
        val entries = JSONArray()
        for ((exercise, sets) in logged.exercises) {
            if (sets.isEmpty()) continue
            val data = JSONObject()
                .put("exercise_id", exercise.exerciseId)
                .put("name", exercise.name)
                .put("sets", JSONArray(sets.map { it.value().json() }))
            if (exercise.plannedSlot != null) {
                data.put("planned_slot", exercise.plannedSlot)
                data.put("planned_exercise_id", exercise.plannedExerciseId)
            }
            entries.put(data)
        }
        val body = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("uuid", session.uuid)
            .put("date", session.date)
            .put("completed_at", session.completedAt)
            .put("plan_revision", logged.plan.revision)
            .put("workout_id", session.workoutId)
            .put("exercises", entries)
            .toString()
        dao.updateSession(session.copy(state = FROZEN, payload = body))
        FrozenUpload(id, body)
    }

    suspend fun resolve(id: String, conflict: Boolean) = db.withTransaction {
        val row = checkNotNull(dao.session(id))
        check(row.state == FROZEN)
        dao.updateSession(if (conflict) row.copy(state = CONFLICT) else row.copy(state = SYNCED, payload = null))
    }
}
